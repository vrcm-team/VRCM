package io.github.vrcmteam.vrcm.network.api.favorite

import io.github.vrcmteam.vrcm.network.api.attributes.FavoriteGroupVisibility
import io.github.vrcmteam.vrcm.network.api.attributes.FavoriteType
import io.github.vrcmteam.vrcm.network.api.favorite.data.FavoriteGroupData
import io.github.vrcmteam.vrcm.network.supports.VRCApiException
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.headersOf
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class FavoriteApiTest {
    @Test
    fun profileWorldGroupsIncludeOnlyVisibleWorldTypesAcrossMixedPages() = runBlocking {
        val pages = listOf(group("avatar", "avatars1"), group("world", "worlds1"), group("vrcPlusWorld", "vrcPlusWorlds1"))
        val client = HttpClient(MockEngine) {
            engine {
                addHandler { request ->
                    val params = request.url.parameters
                    assertEquals("usr_owner", params["ownerId"])
                    val offset = params["offset"]!!.toInt()
                    val page = pages.filter { params["type"] == null || it.type == params["type"] }.drop(offset).take(1)
                    respond(
                        Json.encodeToString(page),
                        headers = headersOf(HttpHeaders.ContentType, "application/json"),
                    )
                }
            }
            install(ContentNegotiation) { json(Json) }
        }
        try {
            val groups = FavoriteApi(client).getFavoriteGroupsByType(FavoriteType.World, n = 1, ownerId = "usr_owner")
            assertEquals(listOf("worlds1", "vrcPlusWorlds1"), groups.map { it.name })
        } finally {
            client.close()
        }
    }

    @Test
    fun clearGroupUsesDeleteWithOfficialGroupCoordinates() = runBlocking {
        val client = HttpClient(MockEngine) {
            engine {
                addHandler { request ->
                    assertEquals(HttpMethod.Delete, request.method)
                    assertEquals(
                        "/favorite/group/world/worlds1/usr_owner",
                        request.url.encodedPath,
                    )
                    respond("", HttpStatusCode.OK)
                }
            }
        }
        try {
            FavoriteApi(client).clearFavoriteGroup(group("world", "worlds1"))
        } finally {
            client.close()
        }
    }

    @Test
    fun clearGroupRejectsNonSuccessResponse() = runBlocking {
        val client = HttpClient(MockEngine) {
            engine { addHandler { respond("denied", HttpStatusCode.Forbidden) } }
        }
        try {
            val error = assertFailsWith<VRCApiException> {
                FavoriteApi(client).clearFavoriteGroup(group("friend", "group_1"))
            }
            assertEquals(HttpStatusCode.Forbidden.value, error.code)
        } finally {
            client.close()
        }
    }

    @Test
    fun updateFavoriteGroupUsesOwnerScopedEndpointAndExactPayload() = runBlocking {
        var requestMethod: HttpMethod? = null
        var requestPath = ""
        var requestBody = ""
        val client = HttpClient(MockEngine) {
            engine {
                addHandler { request ->
                    requestMethod = request.method
                    requestPath = request.url.encodedPath
                    requestBody = request.bodyText()
                    respond("", HttpStatusCode.OK)
                }
            }
            install(ContentNegotiation) { json(Json) }
        }

        try {
            FavoriteApi(client).updateFavoriteGroup(
                group = group("avatar", "avatars1"),
                displayName = "Favorites",
                visibility = FavoriteGroupVisibility.Friends,
            )

            assertEquals(HttpMethod.Put, requestMethod)
            assertEquals("/favorite/group/avatar/avatars1/usr_owner", requestPath)
            assertEquals(
                "{\"displayName\":\"Favorites\",\"visibility\":\"friends\"}",
                requestBody,
            )
        } finally {
            client.close()
        }
    }

    private fun group(type: String, name: String) = FavoriteGroupData(
        id = "grp_$name", ownerId = "usr_owner", type = type, visibility = "private",
        displayName = name, name = name, ownerDisplayName = "Owner", tags = emptyList(),
    )

    private fun HttpRequestData.bodyText(): String =
        (body as OutgoingContent.ByteArrayContent).bytes().decodeToString()
}
