package io.github.vrcmteam.vrcm.network.api.inventory

import io.github.vrcmteam.vrcm.network.api.inventory.data.InventoryConsumeResultData
import io.github.vrcmteam.vrcm.network.api.inventory.data.InventoryData
import io.github.vrcmteam.vrcm.network.api.inventory.data.InventoryItemData
import io.github.vrcmteam.vrcm.network.api.inventory.data.InventoryTemplateData
import io.github.vrcmteam.vrcm.network.api.inventory.data.RewardRedemptionRequestData
import io.github.vrcmteam.vrcm.network.api.inventory.data.RewardRedemptionResponse
import io.github.vrcmteam.vrcm.network.api.inventory.data.RewardRedemptionResult
import io.github.vrcmteam.vrcm.network.extensions.checkSuccess
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.contentType

enum class InventoryItemType(val value: String) {
    Bundle("bundle"),
    DroneSkin("droneskin"),
    Emoji("emoji"),
    PortalSkin("portalskin"),
    Prop("prop"),
    Sticker("sticker"),
    WarpEffect("warpeffect"),
}

enum class InventorySortOrder(val value: String) {
    NewestUpdated("newest"),
    NewestCreated("newest_created"),
    OldestUpdated("oldest"),
    OldestCreated("oldest_created"),
}

/** Retrieves inventory entries and template definitions, and redeems reward codes. */
class InventoryApi(private val client: HttpClient) {
    suspend fun getInventory(
        n: Int = DEFAULT_PAGE_SIZE,
        offset: Int = 0,
        type: InventoryItemType? = null,
        archived: Boolean? = null,
        order: InventorySortOrder = InventorySortOrder.NewestUpdated,
        excludeUgc: Boolean = false,
    ): InventoryData {
        require(n in 1..MAX_PAGE_SIZE) { "Inventory page size must be between 1 and 100" }
        require(offset >= 0) { "Inventory offset must not be negative" }

        return client.get("inventory") {
            parameter("n", n)
            parameter("offset", offset)
            parameter("order", order.value)
            type?.let { parameter("types", it.value) }
            archived?.let { parameter("archived", it) }
            if (excludeUgc) parameter("notFlags", "ugc")
        }.checkSuccess()
    }

    suspend fun getTemplate(templateId: String): InventoryTemplateData {
        require(ID_PATTERN.matches(templateId)) { "Invalid inventory template ID" }

        return client.get("inventory/template/$templateId").checkSuccess()
    }

    /** Returns an inventory item held by [userId], used to resolve incoming inventory Boop emojis. */
    suspend fun getUserInventoryItem(userId: String, inventoryItemId: String): InventoryItemData {
        require(ID_PATTERN.matches(userId)) { "Invalid user ID" }
        require(ID_PATTERN.matches(inventoryItemId)) { "Invalid inventory item ID" }

        return client.get("user/$userId/inventory/$inventoryItemId").checkSuccess()
    }

    suspend fun redeemReward(code: String): List<RewardRedemptionResult> =
        client.post("reward/redeem") {
            contentType(ContentType.Application.Json)
            setBody(RewardRedemptionRequestData(code))
        }.checkSuccess<RewardRedemptionResponse>().results

    /** Opens an unopened inventory bundle (`PUT /inventory/{id}/consume`) so its contents enter usable inventory. */
    suspend fun consumeBundle(inventoryItemId: String): InventoryConsumeResultData {
        require(ID_PATTERN.matches(inventoryItemId)) { "Invalid inventory item ID" }

        return client.put("inventory/$inventoryItemId/consume").checkSuccess()
    }

    private companion object {
        const val DEFAULT_PAGE_SIZE = 60
        const val MAX_PAGE_SIZE = 100
        val ID_PATTERN = Regex("[A-Za-z0-9_-]+")
    }
}
