package io.github.vrcmteam.vrcm.network.api.inventory

import io.github.vrcmteam.vrcm.network.supports.VRCApiException
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.defaultRequest
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.http.headersOf
import io.ktor.serialization.JsonConvertException
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class InventoryApiTest {
    @Test
    fun redeemRewardUsesJsonEndpointAndDecodesCurrentRewardShapes() = runBlocking {
        var method: HttpMethod? = null
        var path: String? = null
        var contentType: ContentType? = null
        var body = ""
        val client = testClient { request ->
            method = request.method
            path = request.url.encodedPath
            val outgoing = request.body as OutgoingContent.ByteArrayContent
            contentType = outgoing.contentType
            body = outgoing.bytes().decodeToString()
            """[
                {
                    "redeemedRewards":[
                        {
                            "data":{"badge":{
                                "createdAt":"2026-08-01T00:00:00Z",
                                "createdBy":"usr_creator",
                                "description":"Launch reward",
                                "fileName":"launch.png",
                                "hidden":false,
                                "id":"bdg_launch",
                                "imageUrl":"https://example.com/badge.png",
                                "isLocalizationEnabled":true,
                                "machineName":"launch_reward",
                                "name":"Launch Badge",
                                "type":"badge",
                                "updatedAt":"2026-08-02T00:00:00Z"
                            }},
                            "type":"badge"
                        },
                        {
                            "data":{"item":{
                                "attribution":{},
                                "authorId":"usr_creator",
                                "collections":["launch"],
                                "created_at":"2026-08-01T00:00:00Z",
                                "defaultAttributes":{},
                                "description":"A portable light",
                                "dropStatus":"active",
                                "equipSlots":["hand"],
                                "flags":["unique"],
                                "id":"invt_lantern",
                                "imageUrl":"https://example.com/item.png",
                                "itemType":"prop",
                                "itemTypeLabel":"Prop",
                                "metadata":{"futureField":true},
                                "name":"Lantern",
                                "notificationDetails":{},
                                "status":"live",
                                "tags":["featured"],
                                "updated_at":"2026-08-02T00:00:00Z",
                                "validateUserAttributes":true
                            }},
                            "type":"item"
                        },
                        {
                            "data":{"futureReward":{"name":"Future reward"}},
                            "type":"future-reward"
                        }
                    ],
                    "redemptionCode":"reward-code-123",
                    "futureResponseField":true
                }
            ]"""
        }

        try {
            val result = InventoryApi(client).redeemReward("reward-code-123")

            assertEquals(HttpMethod.Post, method)
            assertEquals("/api/1/reward/redeem", path)
            assertTrue(requireNotNull(contentType).match(ContentType.Application.Json))
            assertEquals("{\"code\":\"reward-code-123\"}", body)
            assertEquals(1, result.size)
            assertEquals("reward-code-123", result.single().redemptionCode)
            val rewards = result.single().redeemedRewards
            assertEquals(listOf("badge", "item", "future-reward"), rewards.map { it.type })
            assertEquals("Launch Badge", rewards[0].data.badge?.name)
            assertEquals("https://example.com/badge.png", rewards[0].data.badge?.imageUrl)
            assertEquals("Lantern", rewards[1].data.item?.name)
            assertEquals("prop", rewards[1].data.item?.itemType)
            assertEquals(listOf("hand"), rewards[1].data.item?.equipSlots)
            assertNull(rewards[2].data.badge)
            assertNull(rewards[2].data.item)
        } finally {
            client.close()
        }
    }

    @Test
    fun redeemRewardAcceptsASingleRedemptionWithoutResubmittingTheCode() = runBlocking {
        var requests = 0
        val client = testClient {
            requests++
            """{
                "redeemedRewards":[
                    {"type":"item","data":{"item":{"name":"Launch pack","itemType":"bundle"}}},
                    {"type":"badge","data":{"badge":{"name":"Explorer"}}}
                ],
                "redemptionCode":"test-code",
                "errors":[]
            }"""
        }

        try {
            val rewards = InventoryApi(client).redeemReward("test-code").single().redeemedRewards
            assertEquals("Launch pack", rewards[0].data.item?.name)
            assertEquals("Explorer", rewards[1].data.badge?.name)
            assertEquals(1, requests)
        } finally {
            client.close()
        }
    }

    @Test
    fun redeemRewardDoesNotTreatAnErrorOrUnknownResponseAsSuccess() = runBlocking {
        for (body in listOf(
            """{"error":{"message":"Invalid code"}}""",
            """{"redeemedRewards":[],"errors":[{"message":"Already used"}]}""",
            """[{"unexpected":true}]""",
        )) {
            val client = testClient { body }
            try {
                assertFailsWith<JsonConvertException> { InventoryApi(client).redeemReward("test-code") }
            } finally {
                client.close()
            }
        }
    }

    @Test
    fun getInventorySendsPagingFiltersAndSortThenDecodesCurrentResponse() = runBlocking {
        var request: io.ktor.client.request.HttpRequestData? = null
        val client = testClient { captured ->
            request = captured
            """{
                "data":[{
                    "acquisition":"unknown",
                    "attribution":null,
                    "collections":[],
                    "created_at":"2025-12-09T22:21:49.336Z",
                    "description":"Get toasty.",
                    "expiryDate":null,
                    "holderId":"usr_holder",
                    "id":"inv_campfire",
                    "imageUrl":"https://example.com/campfire.png",
                    "isArchived":true,
                    "itemType":"prop",
                    "itemTypeLabel":"Item",
                    "last_equipped":{},
                    "metadata":{
                        "animated":false,
                        "imageUrl":"https://example.com/campfire-source.png",
                        "propKind":0
                    },
                    "name":"Campfire",
                    "quantifiable":false,
                    "updated_at":"2025-12-10T01:00:00.000Z"
                }],
                "totalCount":73
            }"""
        }

        try {
            val result = InventoryApi(client).getInventory(
                n = 25,
                offset = 50,
                type = InventoryItemType.Prop,
                archived = true,
                order = InventorySortOrder.OldestCreated,
                excludeUgc = true,
            )

            val captured = requireNotNull(request)
            assertEquals(HttpMethod.Get, captured.method)
            assertEquals("/api/1/inventory", captured.url.encodedPath)
            assertEquals("25", captured.url.parameters["n"])
            assertEquals("50", captured.url.parameters["offset"])
            assertEquals("prop", captured.url.parameters["types"])
            assertEquals("true", captured.url.parameters["archived"])
            assertEquals("oldest_created", captured.url.parameters["order"])
            assertEquals("ugc", captured.url.parameters["notFlags"])
            assertNull(captured.url.parameters["holderId"])
            assertEquals(73, result.totalCount)
            assertEquals("inv_campfire", result.data.single().id)
            assertEquals("Campfire", result.data.single().name)
            assertEquals("prop", result.data.single().itemType)
            assertEquals(true, result.data.single().isArchived)
            assertNull(result.data.single().expiryDate)
            assertEquals("https://example.com/campfire.png", result.data.single().displayImageUrl)
        } finally {
            client.close()
        }
    }

    @Test
    fun getInventoryOmitsOptionalFiltersAndToleratesMissingItemFields() = runBlocking {
        var request: io.ktor.client.request.HttpRequestData? = null
        val client = testClient { captured ->
            request = captured
            """{"data":[{"id":"inv_minimal"}]}"""
        }

        try {
            val result = InventoryApi(client).getInventory()

            val captured = requireNotNull(request)
            assertNull(captured.url.parameters["types"])
            assertNull(captured.url.parameters["archived"])
            assertNull(captured.url.parameters["notFlags"])
            assertEquals("newest", captured.url.parameters["order"])
            assertEquals("inv_minimal", result.data.single().id)
            assertNull(result.data.single().name)
            assertNull(result.data.single().metadata)
            assertNull(result.totalCount)
        } finally {
            client.close()
        }
    }

    @Test
    fun getInventoryRejectsInvalidPagingBeforeSendingRequest() = runBlocking {
        var requestCount = 0
        val client = testClient {
            requestCount++
            """{"data":[],"totalCount":0}"""
        }

        try {
            listOf(0, 101).forEach { pageSize ->
                assertFailsWith<IllegalArgumentException> {
                    InventoryApi(client).getInventory(n = pageSize)
                }
            }
            assertFailsWith<IllegalArgumentException> {
                InventoryApi(client).getInventory(offset = -1)
            }
            assertEquals(0, requestCount)
        } finally {
            client.close()
        }
    }

    @Test
    fun getInventoryRejectsUnauthorizedResponse() = runBlocking {
        val client = testClient(status = HttpStatusCode.Unauthorized) {
            """{"error":{"message":"Unauthorized","status_code":401}}"""
        }

        try {
            val error = assertFailsWith<VRCApiException> {
                InventoryApi(client).getInventory()
            }

            assertEquals(401, error.code)
        } finally {
            client.close()
        }
    }

    @Test
    fun getTemplateUsesInventoryEndpointAndDecodesMetadata() = runBlocking {
        var method: HttpMethod? = null
        var path: String? = null
        val client = testClient { request ->
            method = request.method
            path = request.url.encodedPath
            """{
                "id":"inv_123",
                "metadata":{
                    "assets":[
                        {"type":"image","url":"https://example.com/frame.png"}
                    ],
                    "gradientStart":"#112233",
                    "gradientEnd":"#445566"
                }
            }"""
        }

        try {
            val result = InventoryApi(client).getTemplate("inv_123")

            assertEquals(HttpMethod.Get, method)
            assertEquals("/api/1/inventory/template/inv_123", path)
            assertEquals("inv_123", result.id)
            assertEquals(1, result.metadata.assets.size)
            assertEquals("image", result.metadata.assets.single().type)
            assertEquals("https://example.com/frame.png", result.metadata.assets.single().url)
            assertEquals("#112233", result.metadata.gradientStart)
            assertEquals("#445566", result.metadata.gradientEnd)
        } finally {
            client.close()
        }
    }

    @Test
    fun getTemplateUsesDefaultsWhenMetadataFieldsAreMissing() = runBlocking {
        val client = testClient { """{"id":"inv_123","metadata":{}}""" }

        try {
            val result = InventoryApi(client).getTemplate("inv_123")

            assertEquals(emptyList(), result.metadata.assets)
            assertNull(result.metadata.gradientStart)
            assertNull(result.metadata.gradientEnd)
        } finally {
            client.close()
        }
    }

    @Test
    fun getTemplateRejectsInvalidTemplateIdsBeforeSendingRequest() = runBlocking {
        var requestCount = 0
        val client = testClient {
            requestCount++
            """{"id":"inv_123"}"""
        }

        try {
            listOf("", "   ", "inv_123/asset").forEach { templateId ->
                assertFailsWith<IllegalArgumentException> {
                    InventoryApi(client).getTemplate(templateId)
                }
            }
            assertEquals(0, requestCount)
        } finally {
            client.close()
        }
    }

    @Test
    fun getTemplateRejectsUnauthorizedResponseInsteadOfDecodingDtoDefaults() = runBlocking {
        val client = testClient(status = HttpStatusCode.Unauthorized) {
            """{"error":{"message":"Unauthorized","status_code":401}}"""
        }

        try {
            val error = assertFailsWith<VRCApiException> {
                InventoryApi(client).getTemplate("inv_123")
            }

            assertEquals(401, error.code)
        } finally {
            client.close()
        }
    }

    @Test
    fun getUserInventoryItemUsesOfficialEndpointAndRejectsInvalidIds() = runBlocking {
        var method: HttpMethod? = null
        var path: String? = null
        var requestCount = 0
        val client = testClient { request ->
            requestCount++
            method = request.method
            path = request.url.encodedPath
            """{
                "id":"inv_10bce5b0-2d2b-44e0-900d-db6534615162",
                "templateId":"invt_b80ce14b-038b-4f56-b970-d232771d62e3",
                "name":"Sparkle Heart",
                "imageUrl":"https://api.vrchat.cloud/api/1/file/file_item_img/1/file",
                "metadata":{"fileId":"file_meta_emoji"}
            }"""
        }

        try {
            val result = InventoryApi(client).getUserInventoryItem(
                userId = "usr_sender",
                inventoryItemId = "inv_10bce5b0-2d2b-44e0-900d-db6534615162",
            )

            assertEquals(HttpMethod.Get, method)
            assertEquals("/api/1/user/usr_sender/inventory/inv_10bce5b0-2d2b-44e0-900d-db6534615162", path)
            assertEquals("invt_b80ce14b-038b-4f56-b970-d232771d62e3", result.templateId)
            assertEquals("file_meta_emoji", result.metadata?.fileId)

            assertFailsWith<IllegalArgumentException> {
                InventoryApi(client).getUserInventoryItem("usr_sender/evil", "inv_123")
            }
            assertFailsWith<IllegalArgumentException> {
                InventoryApi(client).getUserInventoryItem("usr_sender", "../inv_123")
            }
            assertEquals(1, requestCount)
        } finally {
            client.close()
        }
    }

    @Test
    fun consumeBundleUsesOfficialPutEndpointAndRejectsInvalidIds() = runBlocking {
        var method: HttpMethod? = null
        var path: String? = null
        var requestCount = 0
        val client = testClient { request ->
            requestCount++
            method = request.method
            path = request.url.encodedPath
            """{
                "errors":[],
                "inventoryItems":[{"id":"inv_prop_1","name":"VRC+ Sticker","itemType":"sticker"}],
                "inventoryItemsCreated":1
            }"""
        }

        try {
            val result = InventoryApi(client).consumeBundle("inv_bundle_1")

            assertEquals(HttpMethod.Put, method)
            assertEquals("/api/1/inventory/inv_bundle_1/consume", path)
            assertEquals(1, result.inventoryItemsCreated)
            assertEquals("inv_prop_1", result.inventoryItems.single().id)

            assertFailsWith<IllegalArgumentException> {
                InventoryApi(client).consumeBundle("inv_bundle/evil")
            }
            assertEquals(1, requestCount)
        } finally {
            client.close()
        }
    }

    private fun testClient(
        status: HttpStatusCode = HttpStatusCode.OK,
        responseBody: (io.ktor.client.request.HttpRequestData) -> String,
    ) =
        HttpClient(MockEngine) {
            engine {
                addHandler { request ->
                    respond(
                        content = responseBody(request),
                        status = status,
                        headers = headersOf(HttpHeaders.ContentType, "application/json"),
                    )
                }
            }
            defaultRequest { url("https://api.vrchat.cloud/api/1/") }
            install(ContentNegotiation) {
                json(Json { ignoreUnknownKeys = true })
            }
        }
}
