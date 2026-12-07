package io.github.vrcmteam.vrcm.presentation.screens.user

import io.github.vrcmteam.vrcm.network.api.files.FileApi
import io.github.vrcmteam.vrcm.network.api.files.resolveOriginalImageUrl
import io.github.vrcmteam.vrcm.presentation.screens.user.data.UserProfileVo

/** Resolved visual representation for the top banner of a user profile header. */
internal sealed interface ProfileBannerVisual {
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
internal fun resolveProfileBanner(user: UserProfileVo): ProfileBannerVisual {
    return when (user.bannerType?.trim()) {
        "color" -> parseHexRgbColor(user.bannerColor)
            ?.let(ProfileBannerVisual::SolidColor)
            ?: ProfileBannerVisual.Default
        "avatarBanner" -> {
            val rawUrl = user.bannerUrl.normalizedNonBlank()
                ?: user.currentAvatarImageUrl.normalizedNonBlank()
            rawUrl.toBannerImageOrDefault()
        }
        "customImage" -> {
            val rawUrl = user.bannerUrl.normalizedNonBlank()
                ?: user.bannerCustomUrl.normalizedNonBlank()
            rawUrl.toBannerImageOrDefault()
        }
        else -> {
            val rawUrl = user.bannerUrl.normalizedNonBlank()
                ?: user.bannerCustomUrl.normalizedNonBlank()
            rawUrl.toBannerImageOrDefault()
        }
    }
}

/** Resolves the circular profile icon URL shown in the profile header. */
internal fun resolveProfileAvatarDisplayUrl(user: UserProfileVo): String =
    user.iconUrl.normalizedNonBlank()
        ?: user.userIcon.normalizedNonBlank()
        ?: user.profilePicOverride.normalizedNonBlank()
        ?: user.currentAvatarThumbnailImageUrl.normalizedNonBlank()
        ?: user.currentAvatarImageUrl.normalizedNonBlank()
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

private fun String?.normalizedNonBlank(): String? = this?.trim()?.takeIf(String::isNotEmpty)
