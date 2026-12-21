package io.github.vrcmteam.vrcm.network.supports

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.get
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.fail

class ApiParseErrorReportingTest {
    @Serializable
    private data class Profile(val id: String, val displayName: String, val friendCount: Int)

    private fun client(body: String, status: HttpStatusCode, reports: MutableList<Throwable>) = HttpClient(
        MockEngine {
            respond(body, status, headersOf(HttpHeaders.ContentType, "application/json"))
        }
    ) {
        configureApiClient(ApiNoticeCenter(), onResponseParseError = { sanitized, _ -> reports += sanitized })
        install(ContentNegotiation) { json() }
    }

    @Test
    fun parseFailuresAreReportedWithoutPersonalData() = runTest {
        val reports = mutableListOf<Throwable>()
        // VRChat changed friendCount to a string; the body also carries a user ID and a display name.
        val client = client(
            """{"id":"usr_0123abcd-4567","displayName":"Secret Name","friendCount":"many"}""",
            HttpStatusCode.OK,
            reports,
        )

        try {
            client.get("users/usr_0123abcd-4567").body<Profile>()
            fail("The malformed response should not parse")
        } catch (_: Exception) {
        }

        val message = reports.single().message.orEmpty()
        assertEquals("/api/1/users/:id: JsonDecodingException at \$.friendCount", message)
        assertFalse("usr_0123abcd" in message, message)
        assertFalse("Secret Name" in message, message)
        assertFalse("many" in message, message)
        assertFalse("JSON input" in message, message)
        client.close()
    }

    @Test
    fun onlyFixedEndpointWordsSurviveInTheEndpoint() {
        val cases = mapOf(
            // Old VRChat accounts use a 10-character user ID with no `usr_` prefix.
            "/api/1/users/8JoV9XEdpo/groups" to "/api/1/users/:id/groups",
            "/api/1/message/8JoV9XEdpo/message/3" to "/api/1/message/:id/message/:id",
            "/api/1/groups/grp_0123abcd-4567/members/8JoV9XEdpo" to "/api/1/groups/:id/members/:id",
            // An instance ID carries the room number and the private-instance nonce.
            "/api/1/worlds/wrld_0123abcd-4567/12345~private(usr_0123abcd-4567)~region(jp)~nonce(8f1c2d3e-0000-4a5b-9c8d-123456789abc)"
                to "/api/1/worlds/:id/:id",
            "/api/1/auth/user/favoritelimits?search=Secret" to "/api/1/auth/user/favoritelimits",
        )
        cases.forEach { (path, expected) ->
            val (sanitized, _) = apiResponseParseError(SerializationException("broken"), path)
                ?: fail("A serialization error should be reported")
            assertEquals("$expected: SerializationException", sanitized.message, path)
        }
    }

    @Test
    fun quotedValuesInTheErrorDescriptionAreNeverReported() {
        // A value that itself contains a quote used to leave its tail behind.
        val error = SerializationException(
            "Unexpected JSON token at offset 9: Expected numeric literal but had 'it's Secret Name' instead " +
                "at path: \$.friends[3].stats['usr_0123abcd-4567']\nJSON input: {\"friendCount\":\"it's Secret Name\"}"
        )
        val (sanitized, _) = apiResponseParseError(error, "/api/1/users/usr_0123abcd-4567")
            ?: fail("A serialization error should be reported")
        assertEquals("/api/1/users/:id: SerializationException at \$.friends[*].stats[*]", sanitized.message)
    }

    @Test
    fun ordinaryRequestFailuresAreNotReported() = runTest {
        val reports = mutableListOf<Throwable>()
        val client = client("""{"error":"not found"}""", HttpStatusCode.NotFound, reports)
        val response = client.get("users/usr_missing")
        assertEquals(HttpStatusCode.NotFound, response.status)

        val failing = HttpClient(MockEngine { throw IllegalStateException("offline") }) {
            configureApiClient(ApiNoticeCenter(), onResponseParseError = { sanitized, _ -> reports += sanitized })
        }
        try {
            failing.get("users/usr_missing")
        } catch (_: IllegalStateException) {
        }

        assertTrue(reports.isEmpty())
        client.close()
        failing.close()
    }
}
