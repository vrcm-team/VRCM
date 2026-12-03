package io.github.vrcmteam.vrcm.network.api.users

import io.github.vrcmteam.vrcm.network.supports.VRCApiException
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class UsersApiBadgeTest {
    @Test
    fun badgeUpdatesAcceptAnEmptyResponseAndOnlyUnhideWhenShowcasing() = runTest {
        val requests = mutableListOf<HttpRequestData>()
        val client = HttpClient(MockEngine) {
            engine {
                addHandler { request ->
                    requests += request
                    respond(
                        content = "",
                        status = if (requests.size < 3) HttpStatusCode.OK else HttpStatusCode.Forbidden,
                    )
                }
            }
            install(ContentNegotiation) { json() }
        }

        try {
            val api = UsersApi(client)
            api.updateBadgeShowcase("usr_self", "bdg_old", showcased = false)
            api.updateBadgeShowcase("usr_self", "bdg_new", showcased = true)
            val error = assertFailsWith<VRCApiException> {
                api.updateBadgeShowcase("usr_self", "bdg_forbidden", showcased = true)
            }

            assertEquals(HttpStatusCode.Forbidden.value, error.code)
            assertEquals(List(3) { HttpMethod.Put }, requests.map { it.method })
            assertEquals(
                listOf("/users/usr_self/badges/bdg_old", "/users/usr_self/badges/bdg_new"),
                requests.take(2).map { it.url.encodedPath },
            )
            val payloads = requests.take(2).map {
                Json.parseToJsonElement((it.body as OutgoingContent.ByteArrayContent).bytes().decodeToString())
            }
            assertEquals(Json.parseToJsonElement("""{"showcased":false}"""), payloads[0])
            assertEquals(Json.parseToJsonElement("""{"showcased":true,"hidden":false}"""), payloads[1])
        } finally {
            client.close()
        }
    }
}
