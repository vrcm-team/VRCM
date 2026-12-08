package io.github.vrcmteam.vrcm.presentation.screens.user

import io.github.vrcmteam.vrcm.network.api.attributes.IUser
import io.github.vrcmteam.vrcm.network.api.files.FileApi
import io.github.vrcmteam.vrcm.network.api.files.resolveOriginalImageUrl
import io.github.vrcmteam.vrcm.presentation.screens.user.data.UserProfileVo

/** Resolved visual representation for the top banner of a user profile header. */
sealed interface ProfileBannerVisual {
    data class Image(
        val displayUrl: String,
        val previewUrl: String,
    ) : ProfileBannerVisual

    data class SolidColor(val argb: Long) : ProfileBannerVisual

    data object Default : ProfileBannerVisual
}

/**
 * Resolves the profile header banner strictly from VRChat's `bannerType` contract.
 * Color banners never fall back to the legacy avatar cover image.
 */
internal fun resolveProfileBanner(user: UserProfileVo): ProfileBannerVisual = resolveProfileBanner(
    bannerType = user.bannerType,
    bannerUrl = user.bannerUrl,
    bannerCustomUrl = user.bannerCustomUrl,
    bannerColor = user.bannerColor,
    currentAvatarImageUrl = user.currentAvatarImageUrl,
)

/** Resolves the profile header banner for any [IUser] (including [CurrentUserData] in the drawer). */
internal fun resolveProfileBanner(user: IUser): ProfileBannerVisual = resolveProfileBanner(
    bannerType = user.bannerType,
    bannerUrl = user.bannerUrl,
    bannerCustomUrl = user.bannerCustomUrl,
    bannerColor = user.bannerColor,
    currentAvatarImageUrl = user.currentAvatarImageUrl,
)

private fun resolveProfileBanner(
    bannerType: String?,
    bannerUrl: String?,
    bannerCustomUrl: String?,
    bannerColor: String?,
    currentAvatarImageUrl: String?,
): ProfileBannerVisual {
    return when (bannerType?.trim()) {
        "color" -> parseHexRgbColor(bannerColor)
            ?.let(ProfileBannerVisual::SolidColor)
            ?: ProfileBannerVisual.Default
        "avatarBanner" -> {
            val rawUrl = bannerUrl.normalizedNonBlank()
                ?: currentAvatarImageUrl.normalizedNonBlank()
            rawUrl.toBannerImageOrDefault()
        }
        "customImage" -> {
            val rawUrl = bannerUrl.normalizedNonBlank()
                ?: bannerCustomUrl.normalizedNonBlank()
            rawUrl.toBannerImageOrDefault()
        }
        else -> {
            val rawUrl = bannerUrl.normalizedNonBlank()
                ?: bannerCustomUrl.normalizedNonBlank()
            rawUrl.toBannerImageOrDefault()
        }
    }
}

/** Resolves the circular profile icon URL shown in the profile header. */
internal fun resolveProfileAvatarDisplayUrl(user: UserProfileVo): String =
    resolveProfileAvatarDisplayUrl(
        iconUrl = user.iconUrl,
        userIcon = user.userIcon,
        profilePicOverride = user.profilePicOverride,
        currentAvatarThumbnailImageUrl = user.currentAvatarThumbnailImageUrl,
        currentAvatarImageUrl = user.currentAvatarImageUrl,
    )

/** Resolves the circular profile icon URL for any [IUser] so drawer and profile share identical cache URLs. */
internal fun resolveProfileAvatarDisplayUrl(user: IUser): String =
    resolveProfileAvatarDisplayUrl(
        iconUrl = user.iconUrl,
        userIcon = user.userIcon,
        profilePicOverride = user.profilePicOverride,
        currentAvatarThumbnailImageUrl = user.currentAvatarThumbnailImageUrl,
        currentAvatarImageUrl = user.currentAvatarImageUrl,
    )

private fun resolveProfileAvatarDisplayUrl(
    iconUrl: String?,
    userIcon: String?,
    profilePicOverride: String?,
    currentAvatarThumbnailImageUrl: String?,
    currentAvatarImageUrl: String?,
): String = iconUrl.normalizedNonBlank()
    ?: userIcon.normalizedNonBlank()
    ?: profilePicOverride.normalizedNonBlank()
    ?: currentAvatarThumbnailImageUrl.normalizedNonBlank()
    ?: currentAvatarImageUrl.normalizedNonBlank()
    ?: ""

/** Resolves the highest-resolution avatar URL available for fullscreen preview. */
internal fun resolveProfileAvatarPreviewUrl(user: UserProfileVo): String {
    val preferredOriginal = user.userIcon.normalizedNonBlank()
        ?.let { resolveOriginalImageUrl(it, user.iconUrl) }
        ?.normalizedNonBlank()
    if (preferredOriginal != null) return preferredOriginal

    val displayUrl = resolveProfileAvatarDisplayUrl(user)
    if (displayUrl.isBlank()) return ""
    return resolveOriginalImageUrl(displayUrl, user.currentAvatarThumbnailImageUrl)
        .normalizedNonBlank()
        ?: displayUrl
}

/** Parses a 6-digit RGB hex color (with or without leading `#`) into opaque ARGB. */
internal fun parseHexRgbColor(raw: String?): Long? {
    val cleaned = raw?.trim()?.removePrefix("#") ?: return null
    if (cleaned.length != 6) return null
    val rgb = cleaned.toLongOrNull(16) ?: return null
    if (rgb < 0L) return null
    return 0xFF000000L or rgb
}

private fun String?.toBannerImageOrDefault(): ProfileBannerVisual {
    val rawUrl = this ?: return ProfileBannerVisual.Default
    val displayUrl = if (FileApi.findFileId(rawUrl).isNotBlank()) {
        FileApi.convertFileUrl(rawUrl).ifBlank { rawUrl }
    } else {
        rawUrl
    }
    val previewUrl = resolveOriginalImageUrl(rawUrl, displayUrl).normalizedNonBlank() ?: displayUrl
    return ProfileBannerVisual.Image(
        displayUrl = displayUrl,
        previewUrl = previewUrl,
    )
}

/** Shared Coil memory cache key for handoff of a user's header banner across shared transitions. */
internal fun profileBannerMemoryCacheKey(userId: String, displayUrl: String): String =
    "profile-banner:$userId:$displayUrl"

/** Shared Coil memory cache key for handoff of a user's circular avatar across shared transitions. */
internal fun profileAvatarMemoryCacheKey(userId: String, displayUrl: String): String =
    "profile-avatar:$userId:$displayUrl"

private fun String?.normalizedNonBlank(): String? = this?.trim()?.takeIf(String::isNotEmpty)
