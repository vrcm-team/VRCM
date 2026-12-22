package io.github.vrcmteam.vrcm.network.supports

import io.github.vrcmteam.vrcm.core.shared.SharedFlowCentre
import io.github.vrcmteam.vrcm.network.api.attributes.FavoriteType
import io.github.vrcmteam.vrcm.network.api.favorite.FavoriteApi
import io.github.vrcmteam.vrcm.network.api.feedback.FeedbackApi
import io.github.vrcmteam.vrcm.network.api.github.GitHubApi
import io.github.vrcmteam.vrcm.network.extensions.checkSuccess
import io.github.vrcmteam.vrcm.service.data.AccountDto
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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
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
        client(
            """{"id":"usr_0123abcd-4567","displayName":"Secret Name","friendCount":"many"}""",
            HttpStatusCode.OK,
            reports,
        ).use { client ->
            assertFails { client.get("users/usr_0123abcd-4567").body<Profile>() }
        }

        assertNull(reports.single().cause)
        val message = reports.single().message.orEmpty()
        assertEquals("/api/1/users/:id: JsonDecodingException", message)
        assertFalse("usr_0123abcd" in message, message)
        assertFalse("Secret Name" in message, message)
        assertFalse("many" in message, message)
        assertFalse("JSON input" in message, message)
    }

    @Test
    fun dynamicMapKeysNeverReachTheReport() = runTest {
        for (key in listOf("SensitiveName Other", "name]SensitiveTail")) {
            val reports = mutableListOf<Throwable>()
            client(
                """{"reportCategories":{"$key":{"order":"not-int"}}}""",
                HttpStatusCode.OK,
                reports,
            ).use { client ->
                assertFails { FeedbackApi(client).reportConfig() }
            }
            assertEquals("/api/1/config: JsonDecodingException", reports.single().message)
        }
    }

    @Test
    fun decodingAnHttpErrorAsFavoritesDoesNotReportASchemaChange() = runTest {
        val reports = mutableListOf<Throwable>()
        client("""{"error":"unauthorized"}""", HttpStatusCode.Unauthorized, reports).use { client ->
            assertFails { FavoriteApi(client).fetchFavorite(FavoriteType.World).first() }
        }
        assertTrue(reports.isEmpty(), reports.toString())
    }

    @Test
    fun onlyVrchatApiResponsesAreReportedOnTheSharedClient() = runTest {
        val reports = mutableListOf<Throwable>()
        client("{}", HttpStatusCode.OK, reports).use { client ->
            val release = GitHubApi(client).latestRelease("https://api.github.com/repos/vrcm-team/VRCM/releases/latest")
            assertTrue(release.isFailure)
            assertFails { client.get("https://api.vrchat.cloud/other").body<Profile>() }
            assertTrue(reports.isEmpty(), reports.toString())
            assertFails { client.get("users/usr_example").body<Profile>() }
            assertEquals("/api/1/users/:id: MissingFieldException", reports.single().message)
        }
    }

    @Test
    fun errorDetailsAreVisibleOnlyToTheSessionThatSentTheRequest() = runTest {
        val reports = mutableListOf<Throwable>()
        SharedFlowCentre.emitAuthenticated(AccountDto(userId = "usr_first", username = "first"))
        try {
            client("private reason", HttpStatusCode.Forbidden, reports).use { client ->
                val first = assertFailsWith<VRCApiException> { client.get("worlds").checkSuccess<Unit>() }
                assertEquals("private reason", first.displayMessage)
                assertFalse("private reason" in first.toString())

                val pending = client.get("users")
                SharedFlowCentre.emitAuthenticated(AccountDto(userId = "usr_next", username = "next"))
                val late = assertFailsWith<VRCApiException> { pending.checkSuccess<Unit>() }
                assertEquals(late.message, late.displayMessage)
                assertEquals(first.message, first.displayMessage)

                val current = assertFailsWith<VRCApiException> { client.get("worlds").checkSuccess<Unit>() }
                assertEquals("private reason", current.displayMessage)
                SharedFlowCentre.emitLogout()
                assertEquals(current.message, current.displayMessage)
            }
        } finally {
            SharedFlowCentre.emitLogout()
        }
    }

    @Test
    fun onlyFixedEndpointWordsSurviveInTheEndpoint() {
        val cases = mapOf(
            // Old VRChat accounts use a 10-character user ID with no `usr_` prefix.
            "/api/1/users/8JoV9XEdpo/groups" to "/api/1/users/:id/groups",
            "/api/1/users/removeTags" to "/api/1/users/:id",
            "/api/1/users/removeTags/removeTags" to "/api/1/users/:id/removeTags",
            "/api/1/worlds/wrld_example/1" to "/api/1/worlds/:id/:id",
            "/api/1/groups/grp_example/members/removeTags" to "/api/1/groups/:id/members/:id",
            "/api/1/auth/user/notifications/removeTags/hide" to "/api/1/auth/user/notifications/:id/hide",
            "/api/1/notifications" to "/api/1/notifications",
            "/api/1/message/8JoV9XEdpo/requestResponse/1" to "/api/1/message/:id/requestResponse/:id",
            "/api/1/unknown/PrivateName" to "/api/1/:unknown",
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
        assertEquals("/api/1/users/:id: SerializationException", sanitized.message)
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
        failing.use {
            assertFails { it.get("users/usr_missing") }
        }

        assertTrue(reports.isEmpty())
        client.close()
    }
}
