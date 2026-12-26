package dev.trailpulse.phone

import dev.trailpulse.core.*
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Test
import org.junit.Assert.*

class StravaHttpApiTest {
    private fun client(reply: String, status: Int = 200, inspect: (Request) -> Unit = {}): OkHttpClient =
        OkHttpClient.Builder().addInterceptor { chain ->
            inspect(chain.request())
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(status).message("Fixture")
                .body(reply.toResponseBody("application/json".toMediaType())).build()
        }.build()
    @Test fun exchangeKeepsSecretOutOfUrlAndParsesLargeAthleteId() {
        val api = StravaHttpApi(client("""{"access_token":"a","refresh_token":"r","expires_at":9000,"scope":"activity:write","athlete":{"id":9876543210123,"firstname":"Test","lastname":"Rider"}}""") { request ->
            assertEquals("https://www.strava.com/oauth/token", request.url.toString())
            val body = request.body as FormBody
            assertEquals("test-secret", body.value((0 until body.size).first { body.name(it) == "client_secret" }))
            assertEquals("authorization_code", body.value((0 until body.size).first { body.name(it) == "grant_type" }))
        })
        val tokens = api.exchange(StravaCredentials("123456", "test-secret"), "test-code")
        assertEquals("9876543210123", tokens.athleteId)
        assertEquals("Test Rider", tokens.athleteName)
    }
    @Test fun multipartUploadPreservesRideTitleAndForcesElectricMountainBikeType() {
        val api = StravaHttpApi(client("""{"id_str":"9007199254740993","activity_id":null,"error":null}""") { request ->
            assertEquals("Bearer access", request.header("Authorization"))
            val form = (request.body as MultipartBody).parts.associate { part ->
                val name = Regex("name=\"([^\"]+)\"").find(part.headers!!["Content-Disposition"].orEmpty())!!.groupValues[1]
                name to Buffer().also { part.body.writeTo(it) }.readUtf8()
            }
            assertEquals("EMountainBikeRide", form["sport_type"])
            assertEquals("Morning & evening", form["name"])
            assertEquals("trailpulse-ride-id.tcx", form["external_id"])
            assertEquals("tcx", form["data_type"])
            assertEquals("<TrainingCenterDatabase/>", form["file"])
        })
        val reply = api.upload("access", "ride-id", "Morning & evening", "<TrainingCenterDatabase/>")
        assertEquals("9007199254740993", reply.uploadId)
        assertNull(reply.error); assertNull(reply.activityId)
    }
    @Test fun httpErrorsDoNotExposeResponseSecretsAndBadIdsNeverMakeRequests() {
        var requests = 0
        val api = StravaHttpApi(client("""{"client_secret":"must-not-appear"}""", 401) { requests++ })
        val error = assertThrows(StravaHttpException::class.java) { api.refresh(StravaCredentials("1", "secret"), "refresh") }
        assertFalse(error.message.orEmpty().contains("must-not-appear"))
        assertThrows(IllegalArgumentException::class.java) { api.uploadStatus("token", "../../oauth/token") }
        assertEquals(1, requests)
    }
}
