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
        assertTrue(message.startsWith("/api/1/users/:id: "), message)
        assertFalse("usr_0123abcd" in message, message)
        assertFalse("Secret Name" in message, message)
        assertFalse("many" in message, message)
        assertFalse("JSON input" in message, message)
        client.close()
    }

    @Test
    fun legacyUserIdsWithoutPrefixAreRemovedFromTheEndpoint() {
        // Old VRChat accounts use a 10-character ID with no `usr_` prefix.
        val cases = mapOf(
            "/api/1/users/8JoV9XEdpo/groups" to "/api/1/users/:id/groups",
            "/api/1/profile/8JoV9XEdpo" to "/api/1/profile/:id",
            "/api/1/message/8JoV9XEdpo/message/3" to "/api/1/message/:id/message/3",
            "/api/1/user/8JoV9XEdpo/economy/balance" to "/api/1/user/:id/economy/balance",
            "/api/1/prints/user/8JoV9XEdpo" to "/api/1/prints/user/:id",
            "/api/1/invite/8JoV9XEdpo" to "/api/1/invite/:id",
            "/api/1/requestInvite/8JoV9XEdpo" to "/api/1/requestInvite/:id",
            "/api/1/groups/grp_0123abcd-4567/members/8JoV9XEdpo" to "/api/1/groups/:id/members/:id",
            // Fixed endpoints under the same words keep their name.
            "/api/1/auth/user/favoritelimits" to "/api/1/auth/user/favoritelimits",
        )
        cases.forEach { (path, expected) ->
            val (sanitized, _) = apiResponseParseError(SerializationException("broken"), path)
                ?: fail("A serialization error should be reported")
            assertEquals("$expected: broken", sanitized.message, path)
        }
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
