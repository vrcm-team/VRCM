package io.github.vrcmteam.vrcm.network.api.economy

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
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EconomyApiTest {
    @Test
    fun getCreditsBalanceUsesEconomyBalanceEndpointAndDecodesRequiredBalance() = runBlocking {
        var method: HttpMethod? = null
        var path: String? = null
        val client = testClient { request ->
            method = request.method
            path = request.url.encodedPath
            """{"balance":42,"noTransactions":false,"tiliaResponse":true}"""
        }

        try {
            val result = EconomyApi(client).getCreditsBalance("usr_123")

            assertEquals(HttpMethod.Get, method)
            assertEquals("/api/1/user/usr_123/economy/balance", path)
            assertEquals(42L, result.balance)
        } finally {
            client.close()
        }
    }

    @Test
    fun getCreditsBalanceRejectsResponseWithoutBalanceInsteadOfShowingZero() = runBlocking {
        val client = testClient { """{"noTransactions":true}""" }

        try {
            assertFails {
                EconomyApi(client).getCreditsBalance("usr_123")
            }
        } finally {
            client.close()
        }
        Unit
    }

    @Test
    fun getCreditsBalanceRejectsInvalidUserIdBeforeSendingRequest() = runBlocking {
        var requestCount = 0
        val client = testClient {
            requestCount++
            """{"balance":42}"""
        }

        try {
            assertFailsWith<IllegalArgumentException> {
                EconomyApi(client).getCreditsBalance("usr_123/balance")
            }
            assertEquals(0, requestCount)
        } finally {
            client.close()
        }
    }

    @Test
    fun getCreditsBalancePreservesUnauthorizedStatusForSessionRecovery() = runBlocking {
        val client = testClient(status = HttpStatusCode.Unauthorized) {
            """{"error":{"message":"Unauthorized","status_code":401}}"""
        }

        try {
            val error = assertFailsWith<VRCApiException> {
                EconomyApi(client).getCreditsBalance("usr_123")
            }

            assertEquals(401, error.code)
        } finally {
            client.close()
        }
    }

    @Test
    fun getStoreShelvesSendsOfficialQueryParametersAndKeepsMissingPriceNull() = runBlocking {
        var captured: io.ktor.client.request.HttpRequestData? = null
        val client = testClient { request ->
            captured = request
            """[
                {
                    "id":"shelf_1",
                    "shelfTitle":"Featured",
                    "listings":[
                        {
                            "id":"prod_free",
                            "displayName":"Free Hat",
                            "subtitle":"Seasonal drop",
                            "imageId":"file_img_1",
                            "active":true,
                            "priceTokens":0,
                            "productIds":["prod_item_1"]
                        },
                        {
                            "id":"prod_missing_price",
                            "displayName":"Malformed Listing",
                            "active":true
                        },
                        {
                            "id":"prod_object_products",
                            "displayName":"Hydrated Bundle",
                            "active":true,
                            "priceTokens":0,
                            "products":[{"id":"prod_obj_1","displayName":"Sticker"},{"id":"prod_obj_2"}]
                        },
                        {
                            "id":"prod_string_products",
                            "displayName":"String Products Listing",
                            "active":true,
                            "priceTokens":0,
                            "products":["prod_str_1"]
                        }
                    ]
                }
            ]"""
        }

        try {
            val shelves = EconomyApi(client).getStoreShelves(EconomyApi.OFFICIAL_STORE_IDS.first())
            val request = requireNotNull(captured)

            assertEquals(HttpMethod.Get, request.method)
            assertEquals("/api/1/economy/store/shelves", request.url.encodedPath)
            assertEquals(EconomyApi.OFFICIAL_STORE_IDS.first(), request.url.parameters["storeId"])
            assertEquals("public", request.url.parameters["fetch"])
            assertEquals("true", request.url.parameters["hydrateListings"])

            val listings = shelves.single().listings
            assertEquals(0, listings[0].priceTokens)
            assertEquals("https://api.vrchat.cloud/api/1/image/file_img_1/1/512", listings[0].resolvedImageUrl)
            assertNull(listings[1].priceTokens)
            assertEquals(listOf("prod_obj_1", "prod_obj_2"), listings[2].effectiveProductIds)
            assertEquals(listOf("prod_str_1"), listings[3].effectiveProductIds)
        } finally {
            client.close()
        }
    }

    @Test
    fun getProductPurchasesSendsPagingParametersAndRejectsInvalidArguments() = runBlocking {
        var captured: io.ktor.client.request.HttpRequestData? = null
        var requestCount = 0
        val client = testClient { request ->
            requestCount++
            captured = request
            """[
                {
                    "purchaseId":"pur_1",
                    "buyerId":"usr_123",
                    "listingId":"prod_free",
                    "purchaseActive":true,
                    "products":[{"id":"prod_item_1","displayName":"Free Hat","productType":"inventory"}]
                }
            ]"""
        }

        try {
            val purchases = EconomyApi(client).getProductPurchases(buyerId = "usr_123", n = 50, offset = 50)
            val request = requireNotNull(captured)

            assertEquals(HttpMethod.Get, request.method)
            assertEquals("/api/1/economy/purchases", request.url.encodedPath)
            assertEquals("usr_123", request.url.parameters["buyerId"])
            assertEquals("50", request.url.parameters["n"])
            assertEquals("50", request.url.parameters["offset"])
            assertEquals("purchaseDate", request.url.parameters["sort"])
            assertEquals("desc", request.url.parameters["order"])
            assertEquals("prod_item_1", purchases.single().products.single().id)

            assertFailsWith<IllegalArgumentException> {
                EconomyApi(client).getProductPurchases(buyerId = "usr_123/evil")
            }
            assertFailsWith<IllegalArgumentException> {
                EconomyApi(client).getProductPurchases(buyerId = "usr_123", n = 0)
            }
            assertFailsWith<IllegalArgumentException> {
                EconomyApi(client).getProductPurchases(buyerId = "usr_123", offset = -1)
            }
            assertEquals(1, requestCount)
        } finally {
            client.close()
        }
    }

    @Test
    fun claimFreeListingHardcodesZeroTotalPriceAndRejectsInvalidIds() = runBlocking {
        var method: HttpMethod? = null
        var path: String? = null
        var contentType: ContentType? = null
        var body = ""
        var requestCount = 0
        val client = testClient { request ->
            requestCount++
            method = request.method
            path = request.url.encodedPath
            val outgoing = request.body as OutgoingContent.ByteArrayContent
            contentType = outgoing.contentType
            body = outgoing.bytes().decodeToString()
            """{"purchaseId":"pur_new","buyerId":"usr_123","listingId":"prod_free","purchaseActive":true}"""
        }

        try {
            val purchase = EconomyApi(client).claimFreeListing("prod_free")

            assertEquals(HttpMethod.Post, method)
            assertEquals("/api/1/economy/purchase/listing", path)
            assertTrue(requireNotNull(contentType).match(ContentType.Application.Json))
            assertEquals("""{"listingId":"prod_free","totalPrice":0,"quantity":1}""", body)
            assertEquals("pur_new", purchase.purchaseId)

            assertFailsWith<IllegalArgumentException> {
                EconomyApi(client).claimFreeListing("prod_free/../paid")
            }
            assertEquals(1, requestCount)
        } finally {
            client.close()
        }
    }

    private fun testClient(
        status: HttpStatusCode = HttpStatusCode.OK,
        responseBody: (io.ktor.client.request.HttpRequestData) -> String,
    ) = HttpClient(MockEngine) {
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
