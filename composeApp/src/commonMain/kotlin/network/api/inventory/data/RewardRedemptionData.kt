package io.github.vrcmteam.vrcm.network.api.inventory.data

import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject

@Serializable
internal data class RewardRedemptionRequestData(
    val code: String,
)

/** 兼容文档中的数组和单个兑换结果，直接解析同一份响应，避免重复提交一次性奖励码。 */
@Serializable(with = RewardRedemptionResponseSerializer::class)
internal class RewardRedemptionResponse(val results: List<RewardRedemptionResult>)

internal object RewardRedemptionResponseSerializer : KSerializer<RewardRedemptionResponse> {
    private val delegate = ListSerializer(RewardRedemptionResult.serializer())
    override val descriptor = delegate.descriptor

    override fun deserialize(decoder: Decoder): RewardRedemptionResponse {
        val input = decoder as? JsonDecoder ?: throw SerializationException("Expected JSON for reward redemption")
        val entries = when (val root = input.decodeJsonElement()) {
            is JsonArray -> root
            is JsonObject -> JsonArray(listOf(root))
            else -> throw SerializationException("Expected a reward redemption object or array")
        }
        for (entry in entries) {
            if (entry !is JsonObject) throw SerializationException("Invalid reward redemption entry")
            val errors = entry["errors"]
            if ((entry["error"] ?: JsonNull) != JsonNull ||
                (errors != null && errors != JsonNull && (errors !is JsonArray || errors.isNotEmpty()))
            ) {
                throw SerializationException("Reward redemption returned an error")
            }
        }
        return RewardRedemptionResponse(input.json.decodeFromJsonElement(delegate, entries))
    }

    override fun serialize(encoder: Encoder, value: RewardRedemptionResponse) =
        delegate.serialize(encoder, value.results)
}

/** One response entry returned when a reward code is redeemed. */
@Serializable
data class RewardRedemptionResult(
    val redeemedRewards: List<RewardRedemption>,
    val redemptionCode: String? = null,
)

/** A typed reward. Unknown future types remain available through [type]. */
@Serializable
data class RewardRedemption(
    val data: RewardRedemptionPayload = RewardRedemptionPayload(),
    val type: String = "",
)

/** The type-specific payload nested inside a redeemed reward. */
@Serializable
data class RewardRedemptionPayload(
    val badge: RewardBadge? = null,
    val item: RewardInventoryItem? = null,
)

/** Badge fields currently returned by the reward endpoint. */
@Serializable
data class RewardBadge(
    val id: String = "",
    val name: String = "",
    val description: String = "",
    val imageUrl: String = "",
    val type: String = "",
    val createdAt: String? = null,
    val createdBy: String? = null,
    val fileName: String? = null,
    val hidden: Boolean? = null,
    val isLocalizationEnabled: Boolean? = null,
    val machineName: String? = null,
    val updatedAt: String? = null,
)

/** Inventory template fields currently returned for item rewards. */
@Serializable
data class RewardInventoryItem(
    val id: String = "",
    val name: String = "",
    val description: String = "",
    val imageUrl: String = "",
    val itemType: String = "",
    val itemTypeLabel: String = "",
    val attribution: JsonElement? = null,
    val authorId: String? = null,
    val collections: List<String> = emptyList(),
    @SerialName("created_at")
    val createdAt: String? = null,
    val defaultAttributes: JsonElement? = null,
    val dropStatus: String? = null,
    val equipSlots: List<String> = emptyList(),
    val flags: List<String> = emptyList(),
    val metadata: JsonElement? = null,
    val notificationDetails: JsonElement? = null,
    val status: String? = null,
    val tags: List<String> = emptyList(),
    @SerialName("updated_at")
    val updatedAt: String? = null,
    val validateUserAttributes: Boolean? = null,
)
