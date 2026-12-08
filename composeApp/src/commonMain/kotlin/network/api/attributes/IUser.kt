package io.github.vrcmteam.vrcm.network.api.attributes


import io.github.vrcmteam.vrcm.network.api.files.FileApi
import io.github.vrcmteam.vrcm.network.api.users.data.UserBadge
import kotlinx.serialization.SerialName

/**
 * 用户持有属性的抽象
 */
interface IUser {
    val id: String
    val displayName: String
    val pronouns: String?
    val bio: String?
    val bioLinks: List<String>
    val badges: List<UserBadge>? get() = null
    val tags: List<String>
    val currentAvatarImageUrl: String
    val currentAvatarThumbnailImageUrl: String?
    val currentAvatarTags: List<String>
    val userIcon:String
    val isFriend: Boolean
    val profilePicOverride: String
    @SerialName("last_login")
    val lastLogin: String?
    @SerialName("last_activity")
    val lastActivity: String? get() = null
    @SerialName("last_platform")
    val lastPlatform: String
    val status: UserStatus
    val statusDescription: String
    val developerType: String
    val location: String get() = LocationType.Offline.value
    val bannerType: String? get() = null
    val bannerUrl: String? get() = null
    val bannerCustomUrl: String? get() = null
    val bannerColor: String? get() = null
    val iconFrame: String? get() = null
    val profileEffect: String? get() = null
    val nameplateEffect: String? get() = null

    val speakLanguages:List<String>
        get() = tags.filter { it.startsWith("language_") }.map { it.removePrefix("language_") }

    val profileImageUrl:String
        get() = profilePicOverride.ifBlank { currentAvatarImageUrl.ifBlank { userIcon } }
            .let { FileApi.convertFileUrl(it) }

    val iconUrl:String
        get() = userIcon.ifBlank { profileImageUrl }

    val isSupporter: Boolean
        get() = tags.contains("system_supporter")

    val trustRank: TrustRank
        get() = TrustRank.fromValue(tags)
}
