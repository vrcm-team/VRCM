package io.github.vrcmteam.vrcm.network.api.groups.data

import kotlinx.serialization.Serializable

/** 当前账号的群组日历。部分活动只带群组 ID，不带名称和图片。 */
@Serializable
internal data class GroupCalendarEvent(
    val id: String,
    val title: String,
    val startsAt: String,
    val endsAt: String,
    val ownerId: String? = null,
    val ownerName: String? = null,
    val imageUrl: String? = null,
    val ownerIconUrl: String? = null,
    val accessType: String? = null,
    val description: String? = null,
    val deletedAt: String? = null,
    val isDraft: Boolean? = null,
)

@Serializable
internal data class GroupCalendarPage(
    val results: List<GroupCalendarEvent>,
    val hasNext: Boolean? = null,
    val totalCount: Int? = null,
)
