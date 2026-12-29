package io.github.vrcmteam.vrcm.storage.data

import io.github.vrcmteam.vrcm.network.api.groups.data.GroupData
import kotlinx.serialization.Serializable

@Serializable
data class GroupProfileCache(
    val group: GroupData,
    val cachedAtEpochMilliseconds: Long,
    /** 旧缓存只在 myMember 能明确归属时可复用。 */
    val viewerId: String? = group.myMember?.userId,
) {
    fun isExpired(
        nowEpochMilliseconds: Long,
        maxAgeMilliseconds: Long = MAX_AGE_MILLISECONDS,
    ): Boolean = nowEpochMilliseconds - cachedAtEpochMilliseconds >= maxAgeMilliseconds

    companion object {
        const val MAX_AGE_MILLISECONDS: Long = 2L * 60L * 60L * 1_000L
    }
}
