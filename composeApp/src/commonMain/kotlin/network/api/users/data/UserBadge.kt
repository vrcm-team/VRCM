package io.github.vrcmteam.vrcm.network.api.users.data

import kotlinx.serialization.Serializable

/** VRChat 勋章及其在用户资料页上的展示设置。 */
@Serializable
data class UserBadge(
    val badgeId: String = "",
    val badgeName: String = "",
    val badgeImageUrl: String = "",
    val hidden: Boolean = false,
    val showcased: Boolean = false,
) {
    val isShowcased: Boolean get() = showcased && !hidden
}
