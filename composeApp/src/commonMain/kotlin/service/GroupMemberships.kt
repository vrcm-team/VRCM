package io.github.vrcmteam.vrcm.service

import io.github.vrcmteam.vrcm.core.shared.SharedFlowCentre
import io.github.vrcmteam.vrcm.network.api.users.UsersApi
import io.github.vrcmteam.vrcm.network.api.users.data.LimitedUserGroup
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** 一次登录内共享的群组身份提示。只决定展示状态，开关和权限仍以详情里的本人记录为准。 */
internal class GroupMemberships {
    private val statuses = MutableStateFlow<Map<String, String>>(emptyMap())
    val state = statuses.asStateFlow()

    fun record(groupId: String, status: String) {
        if (groupId.isBlank() || status.isBlank()) return
        statuses.update { it + (groupId to status) }
    }

    /** 列表请求期间可能发生加入、退出或详情刷新，晚到的列表不能覆盖这些变更。 */
    fun reconcile(before: Map<String, String>, joinedIds: Set<String>) {
        statuses.update { current ->
            buildMap {
                putAll(current)
                for ((id, status) in before) {
                    if (status == "member" && id !in joinedIds && current[id] == status) put(id, "inactive")
                }
                for (id in joinedIds) {
                    if (current[id] == before[id]) put(id, "member")
                }
            }
        }
    }
}

/** 复用各入口已有的本人群组请求。别人的公开群组列表不能用来判断我的成员身份。 */
internal suspend fun UsersApi.loadUserGroupsWithMemberships(userId: String): List<LimitedUserGroup> {
    val memberships = SharedFlowCentre.currentSession.value
        ?.takeIf { it.token.userId == userId }
        ?.groupMemberships ?: return getUserGroups(userId)
    val before = memberships.state.value
    val groups = getUserGroups(userId)
    val joinedIds = groups.mapNotNullTo(mutableSetOf()) { it.groupId.takeIf(String::isNotBlank) }
    memberships.reconcile(before, joinedIds)
    return groups
}
