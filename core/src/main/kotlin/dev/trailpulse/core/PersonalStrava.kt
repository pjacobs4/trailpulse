package dev.trailpulse.core

import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import kotlinx.serialization.Serializable

@Serializable data class StravaCredentials(val clientId: String = "", val clientSecret: String = "")
@Serializable data class StravaTokens(
    val accessToken: String, val refreshToken: String, val expiresAt: Long,
    val athleteId: String, val athleteName: String = ""
)
data class StravaTokenReply(
    val accessToken: String, val refreshToken: String, val expiresAt: Long,
    val athleteId: String? = null, val athleteName: String? = null, val scope: String? = null
)
@Serializable data class StravaAuthorization(val state: String, val expiresAt: Long)
@Serializable enum class StravaUploadPhase { SUBMITTING, PROCESSING, COMPLETE, FAILED, UNCERTAIN }
@Serializable data class StravaUpload(
    val phase: StravaUploadPhase, val message: String,
    val uploadId: String? = null, val activityId: String? = null, val retryable: Boolean = false
) {
    val done: Boolean get() = phase !in setOf(StravaUploadPhase.SUBMITTING, StravaUploadPhase.PROCESSING)
}
data class StravaUploadReply(val uploadId: String?, val activityId: String? = null, val error: String? = null)
@Serializable data class StravaPrivateState(
    val credentials: StravaCredentials = StravaCredentials(), val tokens: StravaTokens? = null,
    val authorization: StravaAuthorization? = null, val uploads: Map<String, StravaUpload> = emptyMap()
)
data class StravaConnection(val clientId: String, val hasSecret: Boolean, val connected: Boolean, val athleteName: String)

interface StravaStorage {
    fun read(): StravaPrivateState
    /** Must durably replace the entire state or throw. */
    fun write(state: StravaPrivateState)
}
interface StravaTransport {
    fun exchange(credentials: StravaCredentials, code: String): StravaTokenReply
    fun refresh(credentials: StravaCredentials, refreshToken: String): StravaTokenReply
    fun upload(accessToken: String, rideId: String, title: String, tcx: String): StravaUploadReply
    fun uploadStatus(accessToken: String, uploadId: String): StravaUploadReply
}
class StravaHttpException(val status: Int, message: String): Exception(message)

/** Synchronous, serialized protocol. Android calls it on an IO dispatcher and encrypts storage. */
class PersonalStrava(
    private val storage: StravaStorage,
    private val api: StravaTransport,
    private val now: () -> Long = System::currentTimeMillis,
    private val nonce: () -> String = {
        ByteArray(32).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
    }
) {
    private var state = storage.read()
    private fun save(next: StravaPrivateState) { storage.write(next); state = next }

    @Synchronized fun connection(): StravaConnection = StravaConnection(
        state.credentials.clientId, state.credentials.clientSecret.isNotBlank(),
        state.tokens != null, state.tokens?.athleteName.orEmpty()
    )

    @Synchronized fun configure(clientId: String, clientSecret: String) {
        val id = clientId.trim()
        require(id.matches(Regex("[0-9]{1,20}"))) { "Enter the numeric Client ID from Strava API settings." }
        val secret = clientSecret.trim().ifBlank {
            state.credentials.clientSecret.takeIf { id == state.credentials.clientId }.orEmpty()
        }
        require(secret.isNotEmpty() && secret.length <= 512) { "Enter your Strava Client Secret." }
        val credentials = StravaCredentials(id, secret)
        if(credentials != state.credentials) save(state.copy(credentials = credentials, tokens = null, authorization = null))
    }

    @Synchronized fun authorizationUrl(): String {
        check(state.credentials.clientSecret.isNotBlank()) { "Enter your Client Secret first." }
        val pending = StravaAuthorization(nonce(), now() + 10 * 60_000)
        save(state.copy(authorization = pending))
        val params = linkedMapOf(
            "client_id" to state.credentials.clientId, "redirect_uri" to REDIRECT_URI,
            "response_type" to "code", "approval_prompt" to "force", "scope" to "activity:write", "state" to pending.state
        )
        return "https://www.strava.com/oauth/mobile/authorize?" + params.entries.joinToString("&") {
            "${it.key}=${URLEncoder.encode(it.value, Charsets.UTF_8)}"
        }
    }

    @Synchronized fun authorize(callback: String) {
        require(isCallback(callback) && callback.length <= 8192) { "This is not a TrailPulse Strava callback." }
        val query = URI(callback).rawQuery.orEmpty().split('&').filter { it.isNotEmpty() }.map {
            val pair = it.split('=', limit = 2)
            URLDecoder.decode(pair[0], Charsets.UTF_8) to URLDecoder.decode(pair.getOrElse(1) { "" }, Charsets.UTF_8)
        }.groupBy({ it.first }, { it.second })
        require(query.values.all { it.size == 1 }) { "Invalid Strava callback. Start Connect with Strava again." }
        fun value(key: String) = query[key]?.single().orEmpty()
        val pending = state.authorization ?: error("This sign-in was already used. Start Connect with Strava again.")
        require(MessageDigest.isEqual(pending.state.toByteArray(), value("state").toByteArray())) { "Sign-in could not be verified. Start Connect with Strava again." }
        val remaining = pending.expiresAt - now()
        require(remaining in 1..600_000) { "Strava sign-in expired. Start Connect with Strava again." }
        // Consume a verified callback before any network request; it cannot be replayed.
        save(state.copy(authorization = null))
        require(value("error").isEmpty()) { "Strava sign-in was cancelled. Your recordings are still saved." }
        require(hasUploadScope(value("scope"))) { "Allow activity uploads on Strava's authorization screen, then connect again." }
        require(value("code").isNotBlank()) { "Strava did not return an authorization code. Connect again." }
        val reply = api.exchange(state.credentials, value("code"))
        require(reply.scope == null || hasUploadScope(reply.scope)) { "Strava did not grant activity upload permission. Connect again." }
        save(state.copy(tokens = tokens(reply, null)))
    }

    @Synchronized fun disconnect() {
        // Keep upload receipts, including uncertain results, across reconnections.
        save(state.copy(credentials = StravaCredentials(state.credentials.clientId), tokens = null, authorization = null))
    }

    private fun tokens(reply: StravaTokenReply, previous: StravaTokens?): StravaTokens {
        val athleteId = reply.athleteId ?: previous?.athleteId
        check(reply.accessToken.isNotBlank() && reply.refreshToken.isNotBlank() && reply.expiresAt > 0 && !athleteId.isNullOrBlank()) {
            "Strava returned incomplete credentials. Connect with Strava again."
        }
        return StravaTokens(reply.accessToken, reply.refreshToken, reply.expiresAt, athleteId,
            reply.athleteName ?: previous?.athleteName.orEmpty())
    }

    private fun accessToken(): String {
        val previous = state.tokens ?: error("Connect with Strava in Settings before uploading.")
        if(previous.expiresAt > now() / 1000 + 60) return previous.accessToken
        val reply = try { api.refresh(state.credentials, previous.refreshToken) } catch(e: StravaHttpException) {
            if(e.status in setOf(400, 401, 403)) {
                save(state.copy(tokens = null, authorization = null))
                error("Strava authorization expired or was revoked. Connect with Strava again in Settings.")
            }
            throw e
        }
        if(reply.scope != null && !hasUploadScope(reply.scope)) {
            save(state.copy(tokens = null, authorization = null))
            error("Strava upload permission is missing. Connect with Strava again in Settings.")
        }
        val refreshed = tokens(reply, previous)
        // Persist the rotated refresh token before using the new access token.
        save(state.copy(tokens = refreshed))
        return refreshed.accessToken
    }

    private fun key(rideId: String): String = "${state.tokens?.athleteId ?: error("Connect with Strava first.")}:$rideId"
    private fun put(key: String, upload: StravaUpload): StravaUpload {
        save(state.copy(uploads = state.uploads + (key to upload)))
        return upload
    }
    private fun restored(key: String): StravaUpload? {
        val job = state.uploads[key] ?: return null
        return if(job.phase == StravaUploadPhase.SUBMITTING) put(key, StravaUpload(StravaUploadPhase.UNCERTAIN,
            "The previous upload was interrupted. Check Strava before uploading this ride manually; TrailPulse will not send it twice.")) else job
    }
    private fun result(reply: StravaUploadReply, previousId: String? = null): StravaUpload {
        val id = reply.uploadId ?: previousId
        return when {
            !reply.error.isNullOrBlank() -> StravaUpload(StravaUploadPhase.FAILED, reply.error.take(350), id)
            !reply.activityId.isNullOrBlank() -> StravaUpload(StravaUploadPhase.COMPLETE,
                "Uploaded to Strava. Activity ${reply.activityId}", id, reply.activityId)
            !id.isNullOrBlank() -> StravaUpload(StravaUploadPhase.PROCESSING, "Strava is processing the ride.", id)
            else -> error("Strava did not return an upload receipt.")
        }
    }
    private fun expireAccessToken() {
        state.tokens?.let { save(state.copy(tokens = it.copy(expiresAt = 0))) }
    }

    @Synchronized fun upload(ride: Ride, tcx: String): StravaUpload {
        require(!ride.demo && ride.endedAt != null) { "Only saved, real recordings can be uploaded." }
        val key = key(ride.id)
        val existing = restored(key)
        if(existing != null && !(existing.phase == StravaUploadPhase.FAILED && existing.retryable)) {
            return if(existing.phase == StravaUploadPhase.PROCESSING) poll(ride.id) else existing
        }
        require(tcx.contains("<TrainingCenterDatabase") && tcx.contains("<Trackpoint>")) { "This recording has no GPS trackpoints to upload." }
        require(tcx.toByteArray().size <= 20 * 1024 * 1024) { "This recording exceeds the 20 MB upload limit. Export it for manual upload." }
        val token = accessToken()
        put(key, StravaUpload(StravaUploadPhase.SUBMITTING, "Sending recording to Strava…"))
        val reply = try { api.upload(token, ride.id, ride.title, tcx) } catch(e: Exception) {
            val rejected = e is StravaHttpException && e.status in setOf(400, 401, 403, 404, 413, 415, 422, 429)
            if(e is StravaHttpException && e.status == 401) expireAccessToken()
            return put(key, if(rejected) StravaUpload(StravaUploadPhase.FAILED,
                e.message.orEmpty() + " Tap Upload to try again after resolving this.", retryable = true)
            else StravaUpload(StravaUploadPhase.UNCERTAIN,
                "Strava may have received this ride, but its receipt was lost. Check Strava; TrailPulse will not send it twice."))
        }
        // Malformed successful responses are also ambiguous: preserve the submission marker.
        val job = runCatching { result(reply) }.getOrElse {
            StravaUpload(StravaUploadPhase.UNCERTAIN, "Strava did not return a usable receipt. Check Strava before uploading manually.")
        }
        return put(key, job)
    }

    @Synchronized fun poll(rideId: String): StravaUpload {
        val key = key(rideId)
        val existing = restored(key) ?: error("No upload exists for this recording.")
        if(existing.phase != StravaUploadPhase.PROCESSING) return existing
        val token = accessToken()
        val reply = try { api.uploadStatus(token, checkNotNull(existing.uploadId)) } catch(e: StravaHttpException) {
            if(e.status == 401) expireAccessToken()
            throw e // Receipt stays persisted. A later tap checks this same upload.
        }
        return put(key, result(reply, existing.uploadId))
    }

    companion object {
        const val REDIRECT_URI = "trailpulse://localhost/strava/callback"
        fun isCallback(value: String): Boolean = runCatching {
            val uri = URI(value)
            uri.scheme == "trailpulse" && uri.host == "localhost" && uri.path == "/strava/callback" &&
                uri.port == -1 && uri.userInfo == null && uri.fragment == null
        }.getOrDefault(false)
        fun hasUploadScope(value: String): Boolean = "activity:write" in value.split(Regex("[\\s,]+"))
    }
}
