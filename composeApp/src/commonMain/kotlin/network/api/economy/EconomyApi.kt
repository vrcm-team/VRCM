package io.github.vrcmteam.vrcm.network.api.economy

import io.github.vrcmteam.vrcm.network.api.economy.data.CreditsBalanceData
import io.github.vrcmteam.vrcm.network.api.economy.data.ProductPurchaseData
import io.github.vrcmteam.vrcm.network.api.economy.data.PurchaseListingRequestData
import io.github.vrcmteam.vrcm.network.api.economy.data.StoreShelfData
import io.github.vrcmteam.vrcm.network.extensions.checkSuccess
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.contentType

/** Retrieves the authenticated user's VRChat economy data, store shelves, and free listing claims. */
class EconomyApi(private val client: HttpClient) {
    suspend fun getCreditsBalance(userId: String): CreditsBalanceData {
        require(ID_PATTERN.matches(userId)) { "Invalid user ID" }

        return client.get("user/$userId/economy/balance").checkSuccess()
    }

    suspend fun getStoreShelves(
        storeId: String,
        fetch: String = "public",
        hydrateListings: Boolean = true,
    ): List<StoreShelfData> {
        require(ID_PATTERN.matches(storeId)) { "Invalid store ID" }
        require(fetch.isNotBlank()) { "Store fetch view must not be blank" }

        return client.get("economy/store/shelves") {
            parameter("storeId", storeId)
            parameter("fetch", fetch)
            parameter("hydrateListings", hydrateListings)
        }.checkSuccess()
    }

    suspend fun getProductPurchases(
        buyerId: String,
        n: Int = DEFAULT_PURCHASE_PAGE_SIZE,
        offset: Int = 0,
        sort: String = "purchaseDate",
        order: String = "desc",
    ): List<ProductPurchaseData> {
        require(ID_PATTERN.matches(buyerId)) { "Invalid buyer ID" }
        require(n in 1..MAX_PURCHASE_PAGE_SIZE) { "Purchases page size must be between 1 and 100" }
        require(offset >= 0) { "Purchases offset must not be negative" }

        return client.get("economy/purchases") {
            parameter("buyerId", buyerId)
            parameter("n", n)
            parameter("offset", offset)
            parameter("sort", sort)
            parameter("order", order)
        }.checkSuccess()
    }

    /** Claims a zero-cost store listing; hardcodes `totalPrice = 0` so credits can never be spent. */
    suspend fun claimFreeListing(listingId: String): ProductPurchaseData {
        require(ID_PATTERN.matches(listingId)) { "Invalid listing ID" }

        return client.post("economy/purchase/listing") {
            contentType(ContentType.Application.Json)
            setBody(PurchaseListingRequestData(listingId = listingId, totalPrice = 0, quantity = 1))
        }.checkSuccess()
    }

    companion object {
        const val DEFAULT_PURCHASE_PAGE_SIZE = 50
        const val MAX_PURCHASE_PAGE_SIZE = 100
        val OFFICIAL_STORE_IDS = listOf(
            "esto_00000000-0000-0000-0000-000000000000",
            "esto_00000000-0000-0000-0000-000000000001",
            "esto_00000000-0000-0000-0000-000000000002",
        )
        private val ID_PATTERN = Regex("[A-Za-z0-9_-]+")
    }
}
