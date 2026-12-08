package io.github.vrcmteam.vrcm.network.api.economy.data

import io.github.vrcmteam.vrcm.network.api.files.FileApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** Official VRChat store shelf containing hydrated product listings. */
@Serializable
data class StoreShelfData(
    val id: String = "",
    val shelfTitle: String = "",
    val shelfDescription: String = "",
    val listings: List<ProductListingData> = emptyList(),
)

/**
 * Store listing entry returned from official store shelves.
 *
 * [priceTokens] is intentionally nullable without a zero default so missing price fields are never
 * mistaken for a free listing.
 */
@Serializable
data class ProductListingData(
    val id: String = "",
    val displayName: String = "",
    val subtitle: String? = null,
    val description: String = "",
    val imageUrl: String? = null,
    val imageId: String? = null,
    val active: Boolean = false,
    val priceTokens: Int? = null,
    val vrcPlusDiscountPrice: Int? = null,
    val productIds: List<String> = emptyList(),
    val products: List<JsonElement> = emptyList(),
    val listingType: String? = null,
    val productType: String? = null,
) {
    val effectiveProductIds: List<String>
        get() = productIds.filter(String::isNotBlank).ifEmpty {
            products.mapNotNull { element ->
                when (element) {
                    is JsonPrimitive -> element.takeIf { it.isString }?.contentOrNull?.takeIf(String::isNotBlank)
                    is JsonObject -> (element["id"] as? JsonPrimitive)
                        ?.takeIf { it.isString }
                        ?.contentOrNull
                        ?.takeIf(String::isNotBlank)
                    else -> null
                }
            }
        }

    val resolvedImageUrl: String?
        get() = imageUrl?.takeIf(String::isNotBlank)
            ?: imageId?.takeIf(String::isNotBlank)?.let { FileApi.imageUrl(it, 1, 512).takeIf(String::isNotBlank) }
}

/** Purchase record returned by `/economy/purchases` or `/economy/purchase/listing`. */
@Serializable
data class ProductPurchaseData(
    val purchaseId: String = "",
    val buyerId: String = "",
    val receiverId: String = "",
    val listingId: String = "",
    val purchaseActive: Boolean = false,
    val products: List<PurchasedProductData> = emptyList(),
)

@Serializable
data class PurchasedProductData(
    val id: String = "",
    val displayName: String = "",
    val productType: String? = null,
)

@Serializable
internal data class PurchaseListingRequestData(
    val listingId: String,
    val totalPrice: Int,
    val quantity: Int,
)
