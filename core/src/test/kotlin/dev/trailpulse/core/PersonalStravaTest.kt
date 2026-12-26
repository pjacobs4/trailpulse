package dev.trailpulse.core

import java.io.IOException
import java.net.URI
import java.net.URLDecoder
import java.util.concurrent.Executors
import kotlinx.serialization.encodeToString
import kotlin.test.*

class PersonalStravaTest {
    private var clock = 1_000_000L
    private class Store: StravaStorage {
        var value = StravaPrivateState()
        var reject: (StravaPrivateState) -> Boolean = { false }
        override fun read() = wire.decodeFromString<StravaPrivateState>(wire.encodeToString(value))
        override fun write(state: StravaPrivateState) {
            if(reject(state)) throw IOException("Disk full")
            value = wire.decodeFromString<StravaPrivateState>(wire.encodeToString(state))
        }
    }
    private class Api: StravaTransport {
        var exchanges = 0; var refreshes = 0; var posts = 0; var polls = 0
        var exchangeReply = StravaTokenReply("access", "refresh", 5000, "123", "Test Rider")
        var refreshReply = StravaTokenReply("access-new", "refresh-new", 6000)
        var uploadReply = StravaUploadReply("456")
        var statusReply = StravaUploadReply("456", "789")
        var postFailure: Exception? = null; var refreshFailure: Exception? = null
        var beforePost: (String) -> Unit = {}
        override fun exchange(credentials: StravaCredentials, code: String): StravaTokenReply { exchanges++; return exchangeReply }
        override fun refresh(credentials: StravaCredentials, refreshToken: String): StravaTokenReply {
            refreshes++; refreshFailure?.let { throw it }; return refreshReply
        }
        override fun upload(accessToken: String, rideId: String, title: String, tcx: String): StravaUploadReply {
            posts++; beforePost(accessToken); postFailure?.let { throw it }; return uploadReply
        }
        override fun uploadStatus(accessToken: String, uploadId: String): StravaUploadReply { polls++; return statusReply }
    }
    private val store = Store(); private val api = Api()
    private fun engine() = PersonalStrava(store, api, { clock }, { "test-nonce" })
    private val ride = Ride("saved", "My ride", 100, 200)
    private val tcx = "<TrainingCenterDatabase><Trackpoint></Trackpoint></TrainingCenterDatabase>"
    private fun callback(scope: String = "activity%3Awrite", state: String = "test-nonce") =
        "${PersonalStrava.REDIRECT_URI}?state=$state&code=code&scope=$scope"
    private fun connected(): PersonalStrava = engine().also {
        it.configure("123456", "private-test-secret"); it.authorizationUrl(); it.authorize(callback())
    }

    @Test fun authorizationSurvivesRestartAndNeverPutsSecretInUrl() {
        val first = engine(); first.configure("123456", "private-test-secret")
        val url = first.authorizationUrl()
        assertFalse(url.contains("private-test-secret"))
        val params = URI(url).rawQuery.split('&').associate { it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='), "UTF-8") }
        assertEquals(PersonalStrava.REDIRECT_URI, params["redirect_uri"])
        assertEquals("activity:write", params["scope"])
        val restarted = engine(); restarted.authorize(callback())
        assertTrue(restarted.connection().connected)
        assertEquals("Test Rider", restarted.connection().athleteName)
        assertFails { restarted.authorize(callback()) }
        assertEquals(1, api.exchanges)
    }
    @Test fun invalidCallbackDoesNotConsumeGoodAuthorizationOrExchangeCode() {
        val e = engine(); e.configure("123456", "secret"); e.authorizationUrl()
        assertFails { e.authorize(callback(state = "wrong")) }
        assertFails { e.authorize(callback() + "&state=test-nonce") }
        assertFails { e.authorize(callback().replace("localhost", "attacker.example")) }
        assertFails { e.authorize(callback() + "#fragment") }
        assertEquals(0, api.exchanges)
        e.authorize(callback()); assertEquals(1, api.exchanges)
    }
    @Test fun expiredAndFutureDatedAuthorizationAreRejected() {
        val e = engine(); e.configure("123456", "secret"); e.authorizationUrl()
        clock += 600_001; assertFails { e.authorize(callback()) }
        clock -= 1_200_002; assertFails { e.authorize(callback()) }
        assertEquals(0, api.exchanges)
    }
    @Test fun missingPermissionAndDeniedConsentNeverConnect() {
        val e = engine(); e.configure("123456", "secret"); e.authorizationUrl()
        assertFails { e.authorize(callback("read")) }
        e.authorizationUrl()
        assertFails { e.authorize("${PersonalStrava.REDIRECT_URI}?state=test-nonce&error=access_denied") }
        assertFalse(e.connection().connected); assertEquals(0, api.exchanges)
    }
    @Test fun spaceAndCommaSeparatedScopesAreAcceptedButTokenScopeMustAgree() {
        val e = engine(); e.configure("123456", "secret")
        for(scope in listOf("read,activity:write", "read%20activity:write")) {
            e.authorizationUrl(); e.authorize(callback(scope))
        }
        e.disconnect(); e.configure("123456", "secret"); e.authorizationUrl()
        api.exchangeReply = api.exchangeReply.copy(scope = "read")
        assertFails { e.authorize(callback()) }; assertFalse(e.connection().connected)
    }
    @Test fun rotatedTokensAreDurableBeforeUploadAndCanBeReloaded() {
        val e = connected(); clock = 5_000_000
        api.beforePost = { token ->
            assertEquals("access-new", token)
            assertEquals("refresh-new", store.read().tokens?.refreshToken)
        }
        e.upload(ride, tcx); assertEquals(1, api.refreshes)
        assertEquals(StravaUploadPhase.COMPLETE, engine().poll(ride.id).phase)
        assertEquals(1, api.posts)
    }
    @Test fun networkFailureDuringRefreshRetainsConnectionAndDoesNotUpload() {
        val e = connected(); clock = 5_000_000; api.refreshFailure = IOException("Offline")
        assertFails { e.upload(ride, tcx) }
        assertEquals("refresh", store.value.tokens?.refreshToken)
        assertTrue(e.connection().connected); assertEquals(0, api.posts)
    }
    @Test fun revokedRefreshTokenRequiresReconnection() {
        val e = connected(); clock = 5_000_000; api.refreshFailure = StravaHttpException(400, "Rejected")
        assertFails { e.upload(ride, tcx) }
        assertFalse(e.connection().connected); assertEquals(0, api.posts)
    }
    @Test fun interruptedOrServerFailedPostsNeverAutomaticallyResend() {
        for(failure in listOf(IOException("Lost response"), StravaHttpException(503, "Unavailable"))) {
            store.value = StravaPrivateState(); api.posts = 0
            val e = connected(); api.postFailure = failure
            assertEquals(StravaUploadPhase.UNCERTAIN, e.upload(ride, tcx).phase)
            assertEquals(StravaUploadPhase.UNCERTAIN, engine().upload(ride, tcx).phase)
            assertEquals(1, api.posts)
        }
    }
    @Test fun knownRateLimitRejectionMayBeRetriedByUser() {
        val e = connected(); api.postFailure = StravaHttpException(429, "Rate limited")
        assertTrue(e.upload(ride, tcx).retryable)
        api.postFailure = null
        assertEquals(StravaUploadPhase.PROCESSING, e.upload(ride, tcx).phase)
        assertEquals(2, api.posts)
    }
    @Test fun crashAfterPostBeforeReceiptPersistsBlocksResubmission() {
        val e = connected(); store.reject = { it.uploads.values.any { job -> job.phase == StravaUploadPhase.PROCESSING } }
        assertFails { e.upload(ride, tcx) }
        store.reject = { false }
        assertEquals(StravaUploadPhase.UNCERTAIN, engine().upload(ride, tcx).phase)
        assertEquals(1, api.posts)
    }
    @Test fun storageFailureBeforePostPreventsExternalWrite() {
        val e = connected(); store.reject = { it.uploads.isNotEmpty() }
        assertFails { e.upload(ride, tcx) }; assertEquals(0, api.posts)
    }
    @Test fun duplicateTapsAndReconnectKeepSameReceipt() {
        val e = connected()
        val executor = Executors.newFixedThreadPool(2)
        try { executor.invokeAll(List(2) { java.util.concurrent.Callable { e.upload(ride, tcx) } }).forEach { it.get() } }
        finally { executor.shutdownNow() }
        assertEquals(1, api.posts)
        e.disconnect(); assertFalse(e.connection().hasSecret)
        e.configure("123456", "secret"); e.authorizationUrl(); e.authorize(callback())
        assertEquals(StravaUploadPhase.COMPLETE, e.upload(ride, tcx).phase)
        assertEquals(1, api.posts)
    }
    @Test fun demoUnfinishedAndEmptyRecordingsCannotUpload() {
        val e = connected()
        assertFails { e.upload(ride.copy(demo = true), tcx) }
        assertFails { e.upload(ride.copy(endedAt = null), tcx) }
        assertFails { e.upload(ride, "empty") }
        assertEquals(0, api.posts)
    }
}
