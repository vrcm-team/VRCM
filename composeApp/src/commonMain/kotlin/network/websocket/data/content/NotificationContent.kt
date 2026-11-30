package io.github.vrcmteam.vrcm.network.websocket.data.content

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

/** Shared subset of legacy `notification` and current `notification-v2` Pipeline payloads. */
@Serializable
data class NotificationContent(
    val id: String,
    val groupId: String? = null,
    val version: Int = 0,
    val type: String,
    val senderUserId: String? = null,
    val senderUsername: String? = null,
    val relatedNotificationsId: String? = null,
    val message: String = "",
    val title: String? = null,
    val link: String? = null,
    val imageUrl: String? = null,
    val data: Data = Data(),
    val details: Data? = null,
) {
    @Serializable
    data class Data(
        val announcementTitle: String? = null,
        val boopingUserDisplayName: String? = null,
        val groupName: String? = null,
        val groupId: String? = null,
        val ownerId: String? = null,
        val imageUrl: String? = null,
        val emojiImageUrl: String? = null,
        val thumbnailImageUrl: String? = null,
        val emojiId: String? = null,
        val emoji: String? = null,
        val fileId: String? = null,
        val emojiFileId: String? = null,
        val emojiVersion: Int? = null,
        val inventoryItemId: String? = null,
        val inventoryTemplateId: String? = null,
        val templateId: String? = null,
    )
}

/** Partial update emitted for an existing `notification-v2` item. */
@Serializable
data class NotificationV2UpdateContent(
    val id: String,
    val version: Int,
    val updates: JsonObject = JsonObject(emptyMap()),
)
