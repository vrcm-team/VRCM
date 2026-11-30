package io.github.vrcmteam.vrcm.network.api.notification.data

import io.github.vrcmteam.vrcm.network.api.files.FileApi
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
) {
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
        topLevelImageUrl = imageUrl,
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
        topLevelImageUrl = imageUrl,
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
    topLevelImageUrl: String?,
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
    val isDefaultEmoji = resolveDefaultBoopEmoji(emojiId) != null
    val directImage = resolveBoopImageCandidate(
        candidate = emojiId,
        explicitVersion = emojiVersion,
    ) ?: topLevelImageUrl
        ?.takeUnless { isDefaultEmoji || inventoryItemIds.isNotEmpty() || inventoryTemplateIds.isNotEmpty() }
        ?.trim()
        ?.takeIf(String::isNotEmpty)
        ?.let { url ->
            resolveFromHttpsUrl(candidate = url, explicitVersion = emojiVersion)
        }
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
    )

/** Extracts a displayable Boop image from a VRChat inventory template definition. */
internal fun InventoryTemplateData.toBoopImageReference(): BoopImageReference? =
    resolveInventoryBoopImage(
        name = name,
        imageUrl = imageUrl,
        metadataImageUrl = metadata.imageUrl,
        metadataFileId = metadata.fileId,
        metadataAssets = metadata.assets,
    )

private fun resolveInventoryBoopImage(
    name: String?,
    imageUrl: String?,
    metadataImageUrl: String?,
    metadataFileId: String?,
    metadataAssets: List<InventoryTemplateAsset>,
): BoopImageReference? {
    val label = name?.trim()?.takeIf(String::isNotEmpty)
    sequenceOf(imageUrl, metadataImageUrl, metadataFileId)
        .mapNotNull { candidate ->
            resolveBoopImageCandidate(
                candidate = candidate,
                explicitVersion = null,
                label = label,
            )
        }
        .firstOrNull()
        ?.let { return it }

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
        )?.let { return it }
        resolveBoopImageCandidate(
            candidate = asset.fileId,
            explicitVersion = null,
            label = label,
        )?.let { return it }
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
        fileId = null,
        fileVersion = null,
        label = label,
    )
}

private fun safeHttpsUrl(value: String): String? {
    if (value.any(Char::isISOControl)) return null
    val url = runCatching { Url(value) }.getOrNull() ?: return null
    if (url.protocol != URLProtocol.HTTPS || url.host.isBlank()) return null
    if (url.user != null || url.password != null) return null
    return url.toString()
}

private const val DEFAULT_EMOJI_PREFIX = "default_"
private const val BOOP_THUMBNAIL_SIZE = 256
private const val BOOP_NOTIFICATION_PICTURE_SIZE = 512
private const val BOOP_PREVIEW_SIZE = 2048

// Source: vrchatapi/specification openapi/components/schemas/DefaultEmojiID.yaml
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
