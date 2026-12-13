package io.github.vrcmteam.vrcm.network.api.notification.data

import io.github.vrcmteam.vrcm.network.api.files.FileApi
import io.github.vrcmteam.vrcm.network.api.files.data.EmojiSpriteSpec
import io.github.vrcmteam.vrcm.network.api.inventory.data.InventoryItemData
import io.github.vrcmteam.vrcm.network.api.inventory.data.InventoryTemplateAsset
import io.github.vrcmteam.vrcm.network.api.inventory.data.InventoryTemplateData
import io.github.vrcmteam.vrcm.network.websocket.data.content.NotificationContent
import io.ktor.http.URLProtocol
import io.ktor.http.Url

private val BARE_FILE_ID_REGEX = Regex("^file_[\\w-]+$")
private val INVENTORY_ITEM_ID_REGEX = Regex("^inv_[A-Za-z0-9_-]+$", RegexOption.IGNORE_CASE)
private val INVENTORY_TEMPLATE_ID_REGEX = Regex("^invt_[A-Za-z0-9_-]+$", RegexOption.IGNORE_CASE)
private val VRCHAT_FILE_API_URL_REGEX = Regex(
    "^https://api\\.vrchat\\.cloud/api/1/(?:image|file)/(file_[\\w-]+)(?:/([0-9]+))?(?:/.*)?$",
    RegexOption.IGNORE_CASE,
)

/** Resolved custom or inventory-backed image attached to an incoming VRChat Boop notification. */
data class BoopImageReference(
    val thumbnailUrl: String,
    val previewUrl: String,
    val notificationPictureUrl: String = previewUrl,
    val fileId: String? = null,
    val fileVersion: Int? = null,
    val label: String? = null,
    /** Grid dimension (`2`, `4`, or `8`) when this image is a VRChat animated emoji sprite sheet; `1` for regular images. */
    val spriteGridSize: Int = 1,
    /** Full playback specification when animated emoji metadata is available. */
    val spriteSpec: EmojiSpriteSpec? = null,
) {
    /** File extension inferred from [previewUrl] for saving/sharing; VRChat image endpoints return PNG. */
    val inferredFileExtension: String
        get() {
            val path = runCatching { Url(previewUrl).encodedPath }.getOrNull().orEmpty()
            val lastSegment = path.substringAfterLast('/')
            val ext = lastSegment.substringAfterLast('.', missingDelimiterValue = "").lowercase()
            return when (ext) {
                "png", "jpg", "jpeg", "webp", "gif" -> ".$ext"
                else -> ".png"
            }
        }

    /** Returns a copy updated with [gridSize], upgrading VRChat file image URLs so the cropped first frame stays sharp. */
    fun withSpriteGridSize(gridSize: Int): BoopImageReference {
        val normalized = normalizeSpriteGridSize(gridSize)
        if (normalized == spriteGridSize) return this
        val resolvedFileId = fileId
        val resolvedVersion = fileVersion?.takeIf { it >= 1 }
        if (resolvedFileId != null && resolvedVersion != null) {
            return copy(
                thumbnailUrl = FileApi.imageUrl(resolvedFileId, resolvedVersion, boopThumbnailSize(normalized)),
                notificationPictureUrl = FileApi.imageUrl(resolvedFileId, resolvedVersion, boopNotificationPictureSize(normalized)),
                spriteGridSize = normalized,
            )
        }
        return copy(spriteGridSize = normalized)
    }

    /** Returns a copy updated with [spec] and matching grid size / CDN image resolution. */
    fun withSpriteSpec(spec: EmojiSpriteSpec?): BoopImageReference {
        if (spec == null) return this
        return withSpriteGridSize(spec.gridSize).copy(spriteSpec = spec)
    }

    /** Returns true when this image matches any of the sender's known avatar or icon URLs. */
    fun matchesAnyAvatarUrl(avatarUrls: Iterable<String>): Boolean {
        val candidateUrls = setOf(thumbnailUrl.trim(), previewUrl.trim(), notificationPictureUrl.trim())
        val ownFileId = fileId ?: FileApi.findFileId(previewUrl).takeIf(String::isNotEmpty)
        return avatarUrls.any { rawAvatarUrl ->
            val avatarUrl = rawAvatarUrl.trim()
            if (avatarUrl.isEmpty()) return@any false
            if (avatarUrl in candidateUrls) return@any true
            val avatarFileId = FileApi.findFileId(avatarUrl)
            ownFileId != null && avatarFileId.isNotEmpty() && ownFileId == avatarFileId
        }
    }
}

/** Visual metadata for a built-in VRChat `default_*` Boop emoji when no image URL is supplied. */
data class DefaultBoopEmoji(
    val id: String,
    val glyph: String,
)

/** Unified Boop-specific fields extracted from REST or WebSocket notification payloads. */
internal data class BoopNotificationMetadata(
    val emojiId: String? = null,
    val directImage: BoopImageReference? = null,
    val inventoryItemIds: List<String> = emptyList(),
    val inventoryTemplateIds: List<String> = emptyList(),
)

internal fun NotificationData.extractBoopMetadata(): BoopNotificationMetadata =
    extractBoopNotificationMetadata(
        type = type,
        detailsEmojiId = details?.emojiId,
        dataEmojiId = data.emojiId,
        emojiVersion = details?.emojiVersion ?: data.emojiVersion,
        detailsInventoryItemId = details?.inventoryItemId,
        dataInventoryItemId = data.inventoryItemId,
        detailsInventoryTemplateId = details?.inventoryTemplateId,
        dataInventoryTemplateId = data.inventoryTemplateId,
    )

internal fun NotificationContent.extractBoopMetadata(): BoopNotificationMetadata =
    extractBoopNotificationMetadata(
        type = type,
        detailsEmojiId = details?.emojiId,
        dataEmojiId = data.emojiId,
        emojiVersion = details?.emojiVersion ?: data.emojiVersion,
        detailsInventoryItemId = details?.inventoryItemId,
        dataInventoryItemId = data.inventoryItemId,
        detailsInventoryTemplateId = details?.inventoryTemplateId,
        dataInventoryTemplateId = data.inventoryTemplateId,
    )

private fun extractBoopNotificationMetadata(
    type: String,
    detailsEmojiId: String?,
    dataEmojiId: String?,
    emojiVersion: Int?,
    detailsInventoryItemId: String?,
    dataInventoryItemId: String?,
    detailsInventoryTemplateId: String?,
    dataInventoryTemplateId: String?,
): BoopNotificationMetadata {
    if (!type.equals("boop", ignoreCase = true)) return BoopNotificationMetadata()
    val emojiId = sequenceOf(detailsEmojiId, dataEmojiId)
        .mapNotNull { it?.trim()?.takeIf(String::isNotEmpty) }
        .firstOrNull()
    val inventoryItemIds = sequenceOf(
        detailsInventoryItemId,
        dataInventoryItemId,
        emojiId,
    )
        .mapNotNull { it?.trim()?.takeIf(String::isNotEmpty) }
        .filter { INVENTORY_ITEM_ID_REGEX.matches(it) }
        .distinct()
        .toList()
    val inventoryTemplateIds = sequenceOf(
        detailsInventoryTemplateId,
        dataInventoryTemplateId,
        emojiId,
    )
        .mapNotNull { it?.trim()?.takeIf(String::isNotEmpty) }
        .filter { INVENTORY_TEMPLATE_ID_REGEX.matches(it) }
        .distinct()
        .toList()
    // Top-level notification imageUrl carries the sender's avatar on plain Boops, so never treat it as a Boop image.
    val directImage = resolveBoopImageCandidate(
        candidate = emojiId,
        explicitVersion = emojiVersion,
    )
    return BoopNotificationMetadata(
        emojiId = emojiId,
        directImage = directImage,
        inventoryItemIds = inventoryItemIds,
        inventoryTemplateIds = inventoryTemplateIds,
    )
}

/** Extracts a valid `invt_*` template ID from an inventory item when present. */
internal fun InventoryItemData.normalizedInventoryTemplateId(): String? =
    templateId?.trim()?.takeIf { INVENTORY_TEMPLATE_ID_REGEX.matches(it) }

/** Extracts a displayable Boop image from a user's VRChat inventory item definition. */
internal fun InventoryItemData.toBoopImageReference(): BoopImageReference? =
    resolveInventoryBoopImage(
        name = name,
        imageUrl = imageUrl,
        metadataImageUrl = metadata?.imageUrl,
        metadataFileId = metadata?.fileId,
        metadataAssets = metadata?.assets.orEmpty(),
        metadataAnimated = metadata?.animated == true,
        metadataFrames = metadata?.frames,
        metadataFramesOverTime = metadata?.framesOverTime,
        metadataLoopStyle = metadata?.loopStyle,
        tags = tags,
    )

/** Extracts a displayable Boop image from a VRChat inventory template definition. */
internal fun InventoryTemplateData.toBoopImageReference(): BoopImageReference? =
    resolveInventoryBoopImage(
        name = name,
        imageUrl = imageUrl,
        metadataImageUrl = metadata.imageUrl,
        metadataFileId = metadata.fileId,
        metadataAssets = metadata.assets,
        metadataAnimated = metadata.animated == true,
        metadataFrames = metadata.frames,
        metadataFramesOverTime = metadata.framesOverTime,
        metadataLoopStyle = metadata.loopStyle,
    )

private fun resolveInventoryBoopImage(
    name: String?,
    imageUrl: String?,
    metadataImageUrl: String?,
    metadataFileId: String?,
    metadataAssets: List<InventoryTemplateAsset>,
    metadataAnimated: Boolean = false,
    metadataFrames: Int?,
    metadataFramesOverTime: Int? = null,
    metadataLoopStyle: String? = null,
    tags: List<String> = emptyList(),
): BoopImageReference? {
    val label = name?.trim()?.takeIf(String::isNotEmpty)
    val effectiveTags = if (metadataAnimated) tags + EmojiSpriteSpec.ANIMATED_TAG else tags
    val spriteSpec = EmojiSpriteSpec.fromFileMetadata(
        frames = metadataFrames,
        framesOverTime = metadataFramesOverTime,
        loopStyle = metadataLoopStyle,
        tags = effectiveTags,
        name = name,
    )
    val gridSize = spriteSpec?.gridSize ?: resolveSpriteGridSize(
        frames = metadataFrames,
        tags = effectiveTags,
        name = name,
    )
    fun BoopImageReference.applySpriteMetadata(): BoopImageReference =
        spriteSpec?.let(::withSpriteSpec) ?: withSpriteGridSize(gridSize)

    sequenceOf(imageUrl, metadataImageUrl, metadataFileId)
        .mapNotNull { candidate ->
            resolveBoopImageCandidate(
                candidate = candidate,
                explicitVersion = null,
                label = label,
            )
        }
        .firstOrNull()
        ?.let { return it.applySpriteMetadata() }

    val preferredAssets = metadataAssets.sortedBy { asset ->
        when (asset.type.trim().lowercase()) {
            "image", "emoji", "sticker", "icon", "thumbnail", "preview", "base", "main", "" -> 0
            else -> 1
        }
    }
    preferredAssets.forEach { asset ->
        resolveBoopImageCandidate(
            candidate = asset.url,
            explicitVersion = null,
            label = label,
        )?.let { return it.applySpriteMetadata() }
        resolveBoopImageCandidate(
            candidate = asset.fileId,
            explicitVersion = null,
            label = label,
        )?.let { return it.applySpriteMetadata() }
    }
    return null
}

/** Resolves a built-in VRChat `default_*` emoji ID to a display glyph. */
internal fun resolveDefaultBoopEmoji(emojiId: String?): DefaultBoopEmoji? {
    val normalized = emojiId?.trim()?.lowercase()?.takeIf { it.startsWith(DEFAULT_EMOJI_PREFIX) }
        ?: return null
    val slug = normalized.removePrefix(DEFAULT_EMOJI_PREFIX).trim('_')
    if (slug.isEmpty()) return null
    val glyph = DEFAULT_BOOP_EMOJI_GLYPHS[normalized] ?: "✦"
    return DefaultBoopEmoji(
        id = normalized,
        glyph = glyph,
    )
}

private fun resolveBoopImageCandidate(
    candidate: String?,
    explicitVersion: Int?,
    label: String? = null,
): BoopImageReference? {
    val value = candidate?.trim()?.takeIf(String::isNotEmpty) ?: return null
    if (BARE_FILE_ID_REGEX.matches(value)) {
        val version = explicitVersion?.takeIf { it >= 1 } ?: 1
        return BoopImageReference(
            thumbnailUrl = FileApi.imageUrl(value, version, BOOP_THUMBNAIL_SIZE),
            previewUrl = FileApi.imageUrl(value, version, BOOP_PREVIEW_SIZE),
            notificationPictureUrl = FileApi.imageUrl(value, version, BOOP_NOTIFICATION_PICTURE_SIZE),
            fileId = value,
            fileVersion = version,
            label = label,
        )
    }
    return resolveFromHttpsUrl(
        candidate = value,
        explicitVersion = explicitVersion,
        label = label,
    )
}

private fun resolveFromHttpsUrl(
    candidate: String,
    explicitVersion: Int?,
    label: String? = null,
): BoopImageReference? {
    val safeUrl = safeHttpsUrl(candidate) ?: return null
    val apiMatch = VRCHAT_FILE_API_URL_REGEX.matchEntire(safeUrl)
    if (apiMatch != null) {
        val fileId = apiMatch.groupValues[1]
        val urlVersion = apiMatch.groupValues[2].toIntOrNull()?.takeIf { it >= 1 }
        val version = urlVersion ?: explicitVersion?.takeIf { it >= 1 } ?: 1
        return BoopImageReference(
            thumbnailUrl = FileApi.imageUrl(fileId, version, BOOP_THUMBNAIL_SIZE),
            previewUrl = FileApi.imageUrl(fileId, version, BOOP_PREVIEW_SIZE),
            notificationPictureUrl = FileApi.imageUrl(fileId, version, BOOP_NOTIFICATION_PICTURE_SIZE),
            fileId = fileId,
            fileVersion = version,
            label = label,
        )
    }
    return BoopImageReference(
        thumbnailUrl = safeUrl,
        previewUrl = safeUrl,
        notificationPictureUrl = safeUrl,
        fileId = FileApi.findFileId(safeUrl).takeIf(String::isNotEmpty),
        fileVersion = null,
        label = label,
    )
}

private fun safeHttpsUrl(value: String): String? {
    if (value.any(Char::isISOControl)) return null
    val url = runCatching { Url(value) }.getOrNull() ?: return null
    if (url.protocol != URLProtocol.HTTPS || url.host.isBlank()) return null
    if (url.user != null || url.password != null) return null
    if (url.specifiedPort != 0 && url.specifiedPort != URLProtocol.HTTPS.defaultPort) return null
    if (!isAllowedVrchatImageHost(url.host)) return null
    return url.toString()
}

private fun isAllowedVrchatImageHost(rawHost: String): Boolean {
    val host = rawHost.trim().lowercase().trimEnd('.')
    if (host in ALLOWED_VRCHAT_IMAGE_EXACT_HOSTS) return true
    return ALLOWED_VRCHAT_IMAGE_DOMAINS.any { domain ->
        host == domain || host.endsWith(".$domain")
    }
}

private val ALLOWED_VRCHAT_IMAGE_DOMAINS = setOf(
    "vrchat.com",
    "vrchat.cloud",
    "vrchat.net",
)

// VRChat's dedicated CloudFront distribution used by legacy inventory/avatar image URLs.
private val ALLOWED_VRCHAT_IMAGE_EXACT_HOSTS = setOf(
    "d348imysud55la.cloudfront.net",
)

private const val DEFAULT_EMOJI_PREFIX = "default_"
private const val BOOP_THUMBNAIL_SIZE = 256
private const val BOOP_NOTIFICATION_PICTURE_SIZE = 512
private const val BOOP_SPRITE_MEDIUM_SIZE = 512
private const val BOOP_SPRITE_LARGE_SIZE = 1024
private const val BOOP_PREVIEW_SIZE = 2048
private val FILE_NAME_FRAMES_REGEX = Regex("(?:^|_)([0-9]+)frames(?:$|_)", RegexOption.IGNORE_CASE)

/**
 * Resolves the uniform square grid size (`2`, `4`, or `8`) for a VRChat animated emoji sprite sheet,
 * or `1` when the asset is a regular single-frame image.
 */
internal fun resolveSpriteGridSize(
    frames: Int?,
    tags: List<String> = emptyList(),
    name: String? = null,
): Int {
    val frameCount = frames?.takeIf { it > 1 }
        ?: if (tags.any { it.equals("emojianimated", ignoreCase = true) }) {
            parseFramesFromFileName(name)
        } else {
            null
        }
    return when {
        frameCount == null || frameCount <= 1 -> 1
        frameCount <= 4 -> 2
        frameCount <= 16 -> 4
        else -> 8
    }
}

internal fun normalizeSpriteGridSize(gridSize: Int): Int = when {
    gridSize <= 1 -> 1
    gridSize <= 2 -> 2
    gridSize <= 4 -> 4
    else -> 8
}

/** Picks a VRChat file image resolution large enough that the cropped first frame stays sharp. */
internal fun boopThumbnailSize(spriteGridSize: Int): Int = when (normalizeSpriteGridSize(spriteGridSize)) {
    1 -> BOOP_THUMBNAIL_SIZE
    2 -> BOOP_SPRITE_MEDIUM_SIZE
    else -> BOOP_SPRITE_LARGE_SIZE
}

internal fun boopNotificationPictureSize(spriteGridSize: Int): Int =
    if (normalizeSpriteGridSize(spriteGridSize) > 1) BOOP_SPRITE_LARGE_SIZE else BOOP_NOTIFICATION_PICTURE_SIZE

private fun parseFramesFromFileName(name: String?): Int? {
    val stem = name?.trim()?.substringBeforeLast('.')?.takeIf(String::isNotEmpty) ?: return null
    return FILE_NAME_FRAMES_REGEX.find(stem)?.groupValues?.getOrNull(1)?.toIntOrNull()?.takeIf { it > 1 }
}

// Source: vrchatapi/specification openapi/components/schemas/DefaultEmojiID.yaml
// Entries without an exact Unicode match use the closest visual approximation.
private val DEFAULT_BOOP_EMOJI_GLYPHS = mapOf(
    "default_angry" to "😠",
    "default_arrowpoint" to "👉",
    "default_bats" to "🦇",
    "default_beachball" to "🏖️",
    "default_beer" to "🍺",
    "default_blushing" to "😊",
    "default_boo" to "👻",
    "default_broken_heart" to "💔",
    "default_candy" to "🍬",
    "default_candy_cane" to "🍬",
    "default_candy_corn" to "🍬",
    "default_cantsee" to "🙈",
    "default_champagne" to "🍾",
    "default_cloud" to "☁️",
    "default_coal" to "🪨",
    "default_confetti" to "🎉",
    "default_crying" to "😢",
    "default_drink" to "🍹",
    "default_exclamation" to "❗",
    "default_fire" to "🔥",
    "default_frown" to "☹️",
    "default_gift" to "🎁",
    "default_gifts" to "🎁",
    "default_gingerbread" to "🍪",
    "default_go" to "🟢",
    "default_hand_wave" to "👋",
    "default_hang_ten" to "🤙",
    "default_heart" to "❤️",
    "default_hourglass" to "⏳",
    "default_ice_cream" to "🍦",
    "default_in_love" to "😍",
    "default_jack_o_lantern" to "🎃",
    "default_keyboard" to "⌨️",
    "default_kiss" to "😘",
    "default_laugh" to "😂",
    "default_life_ring" to "🛟",
    "default_mistletoe" to "🌿",
    "default_money" to "💸",
    "default_music_note" to "🎵",
    "default_neon_shades" to "🕶️",
    "default_noheadphones" to "🔇",
    "default_nomic" to "🔇",
    "default_pineapple" to "🍍",
    "default_pizza" to "🍕",
    "default_portal" to "🌀",
    "default_question" to "❓",
    "default_shush" to "🤫",
    "default_skull" to "💀",
    "default_smile" to "😄",
    "default_snow_fall" to "❄️",
    "default_snowball" to "⛄",
    "default_splash" to "💦",
    "default_spooky_ghost" to "👻",
    "default_stoic" to "😐",
    "default_stop" to "✋",
    "default_sun_lotion" to "🧴",
    "default_sunglasses" to "😎",
    "default_thinking" to "🤔",
    "default_thumbs_down" to "👎",
    "default_thumbs_up" to "👍",
    "default_tomato" to "🍅",
    "default_tongue_out" to "😛",
    "default_web" to "🕸️",
    "default_wow" to "😮",
    "default_zzz" to "💤",
)
