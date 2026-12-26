package dev.trailpulse.phone

import dev.trailpulse.core.*
import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.time.Duration

/** No automatic HTTP retries: an upload POST with a lost reply may already have created a ride. */
internal class StravaHttpApi(private val client: OkHttpClient = OkHttpClient.Builder()
    .retryOnConnectionFailure(false).followRedirects(false).followSslRedirects(false)
    .callTimeout(Duration.ofSeconds(45)).build()): StravaTransport {
    private fun JsonObject.text(key: String): String? = this[key]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
    private fun request(request: Request): JsonObject = client.newCall(request).execute().use { response ->
        if(!response.isSuccessful) {
            val reason = when(response.code) {
                400 -> "Strava rejected the request. Check your credentials or whether the ride already exists."
                401 -> "Strava authorization needs refreshing."
                403 -> "Strava denied access. Connect again and allow activity uploads."
                429 -> "Strava's request limit was reached. Try again later."
                in 500..599 -> "Strava is temporarily unavailable."
                else -> "Strava returned HTTP ${response.code}."
            }
            throw StravaHttpException(response.code, reason)
        }
        // Do not put raw server responses (which may include tokens) in errors or logs.
        runCatching { wire.parseToJsonElement(response.body?.string().orEmpty()).jsonObject }.getOrNull()
            ?: error("Strava returned an unreadable response.")
    }
    private fun token(credentials: StravaCredentials, grant: String, field: String, value: String): StravaTokenReply {
        val body = FormBody.Builder().add("client_id", credentials.clientId).add("client_secret", credentials.clientSecret)
            .add("grant_type", grant).add(field, value).build()
        val json = request(Request.Builder().url("https://www.strava.com/oauth/token").post(body).build())
        val athlete = json["athlete"] as? JsonObject
        val name = athlete?.let { listOfNotNull(it.text("firstname"), it.text("lastname")).joinToString(" ") }
        return StravaTokenReply(json.text("access_token").orEmpty(), json.text("refresh_token").orEmpty(),
            json["expires_at"]?.jsonPrimitive?.longOrNull ?: 0, athlete?.text("id"), name, json.text("scope"))
    }
    override fun exchange(credentials: StravaCredentials, code: String) = token(credentials, "authorization_code", "code", code)
    override fun refresh(credentials: StravaCredentials, refreshToken: String) = token(credentials, "refresh_token", "refresh_token", refreshToken)
    private fun uploadReply(json: JsonObject) = StravaUploadReply(json.text("id_str") ?: json.text("id"),
        json.text("activity_id"), json.text("error")?.replace(Regex("<[^>]*>"), ""))
    override fun upload(accessToken: String, rideId: String, title: String, tcx: String): StravaUploadReply {
        val body = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("sport_type", "EMountainBikeRide").addFormDataPart("data_type", "tcx")
            .addFormDataPart("name", title).addFormDataPart("external_id", "trailpulse-$rideId.tcx")
            .addFormDataPart("trainer", "0").addFormDataPart("commute", "0")
            .addFormDataPart("file", "trailpulse-$rideId.tcx", tcx.toRequestBody("application/xml".toMediaType())).build()
        return uploadReply(request(Request.Builder().url("https://www.strava.com/api/v3/uploads")
            .header("Authorization", "Bearer $accessToken").post(body).build()))
    }
    override fun uploadStatus(accessToken: String, uploadId: String): StravaUploadReply {
        require(uploadId.matches(Regex("[0-9]+"))) { "Strava returned an invalid upload identifier." }
        return uploadReply(request(Request.Builder().url("https://www.strava.com/api/v3/uploads/$uploadId")
            .header("Authorization", "Bearer $accessToken").build()))
    }
}
