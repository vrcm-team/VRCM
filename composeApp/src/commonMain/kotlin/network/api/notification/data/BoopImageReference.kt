package io.github.vrcmteam.vrcm.network.api.notification.data

import io.github.vrcmteam.vrcm.network.api.files.FileApi
import io.github.vrcmteam.vrcm.network.api.inventory.data.InventoryTemplateData
import io.ktor.http.URLProtocol
import io.ktor.http.Url

private val BARE_FILE_ID_REGEX = Regex("^file_[\\w-]+$")
private val INVENTORY_TEMPLATE_ID_REGEX = Regex("^(?:invt|inv)_[A-Za-z0-9_-]+$", RegexOption.IGNORE_CASE)
private val VRCHAT_FILE_API_URL_REGEX = Regex(
    "^https://api\\.vrchat\\.cloud/api/1/(?:image|file)/(file_[\\w-]+)(?:/([0-9]+))?(?:/.*)?$",
    RegexOption.IGNORE_CASE,
)

/** Resolved custom or inventory-backed image attached to an incoming VRChat Boop notification. */
data class BoopImageReference(
    val thumbnailUrl: String,
    val previewUrl: String,
    val fileId: String? = null,
    val fileVersion: Int? = null,
    val isFromTopLevelImageUrl: Boolean = false,
    val label: String? = null,
) {
    /** Returns true when this image matches any of the sender's known avatar or icon URLs. */
    fun matchesAnyAvatarUrl(avatarUrls: Iterable<String>): Boolean {
        val candidateUrls = setOf(thumbnailUrl.trim(), previewUrl.trim())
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
    val fallbackTitle: String,
)

/**
 * Resolves a custom or direct image from a Boop notification payload.
 *
 * Returns null for non-Boop notifications or when no image/file reference is present.
 * Top-level `imageUrl` values are marked with [BoopImageReference.isFromTopLevelImageUrl]
 * so callers can discard them if they merely echo the sender's avatar.
 */
internal fun resolveNotificationBoopImage(
    type: String,
    emojiId: String?,
    emojiVersion: Int? = null,
    metadataImageUrl: String? = null,
    topLevelImageUrl: String? = null,
): BoopImageReference? {
    if (!type.equals("boop", ignoreCase = true)) return null

    resolveBoopImageCandidate(
        candidate = emojiId,
        explicitVersion = emojiVersion,
        isFromTopLevelImageUrl = false,
    )?.let { return it }

    metadataImageUrl?.trim()?.takeIf(String::isNotEmpty)?.let { url ->
        resolveFromHttpsUrl(
            candidate = url,
            explicitVersion = emojiVersion,
            isFromTopLevelImageUrl = false,
        )?.let { return it }
    }

    return topLevelImageUrl?.trim()?.takeIf(String::isNotEmpty)?.let { url ->
        resolveFromHttpsUrl(
            candidate = url,
            explicitVersion = emojiVersion,
            isFromTopLevelImageUrl = true,
        )
    }
}

/** Collects ordered, deduplicated inventory template/item IDs (`invt_...` / `inv_...`) for a Boop. */
internal fun resolveNotificationBoopInventoryTemplateIds(
    type: String,
    vararg candidates: String?,
): List<String> {
    if (!type.equals("boop", ignoreCase = true)) return emptyList()
    return candidates.asSequence()
        .mapNotNull { it?.trim()?.takeIf(String::isNotEmpty) }
        .filter { INVENTORY_TEMPLATE_ID_REGEX.matches(it) }
        .distinct()
        .toList()
}

/** Extracts a displayable Boop image from a VRChat inventory template definition. */
internal fun InventoryTemplateData.toBoopImageReference(): BoopImageReference? {
    val label = name?.trim()?.takeIf(String::isNotEmpty)
    sequenceOf(imageUrl, metadata.imageUrl)
        .mapNotNull { candidate ->
            resolveBoopImageCandidate(
                candidate = candidate,
                explicitVersion = null,
                isFromTopLevelImageUrl = false,
                label = label,
            )
        }
        .firstOrNull()
        ?.let { return it }

    val preferredAssets = metadata.assets.sortedBy { asset ->
        when (asset.type.trim().lowercase()) {
            "image", "emoji", "sticker", "icon", "thumbnail", "preview", "base", "main", "" -> 0
            else -> 1
        }
    }
    preferredAssets.forEach { asset ->
        resolveBoopImageCandidate(
            candidate = asset.url,
            explicitVersion = null,
            isFromTopLevelImageUrl = false,
            label = label,
        )?.let { return it }
        resolveBoopImageCandidate(
            candidate = asset.fileId,
            explicitVersion = null,
            isFromTopLevelImageUrl = false,
            label = label,
        )?.let { return it }
    }
    return null
}

/** Resolves a built-in VRChat `default_*` emoji ID to a display glyph and readable fallback name. */
internal fun resolveDefaultBoopEmoji(emojiId: String?): DefaultBoopEmoji? {
    val normalized = emojiId?.trim()?.lowercase()?.takeIf { it.startsWith(DEFAULT_EMOJI_PREFIX) }
        ?: return null
    val slug = normalized.removePrefix(DEFAULT_EMOJI_PREFIX).trim('_')
    if (slug.isEmpty()) return null
    val glyph = DEFAULT_BOOP_EMOJI_GLYPHS[normalized] ?: "✦"
    val fallbackTitle = slug
        .split('_', '-')
        .filter(String::isNotEmpty)
        .joinToString(" ") { part ->
            part.replaceFirstChar { ch -> ch.uppercaseChar() }
        }
    return DefaultBoopEmoji(
        id = normalized,
        glyph = glyph,
        fallbackTitle = fallbackTitle,
    )
}

internal fun isDefaultBoopEmojiId(emojiId: String?): Boolean =
    emojiId?.trim()?.startsWith(DEFAULT_EMOJI_PREFIX, ignoreCase = true) == true

private fun resolveBoopImageCandidate(
    candidate: String?,
    explicitVersion: Int?,
    isFromTopLevelImageUrl: Boolean,
    label: String? = null,
): BoopImageReference? {
    val value = candidate?.trim()?.takeIf(String::isNotEmpty) ?: return null
    if (BARE_FILE_ID_REGEX.matches(value)) {
        val version = explicitVersion?.takeIf { it >= 1 } ?: 1
        return BoopImageReference(
            thumbnailUrl = FileApi.imageUrl(value, version, BOOP_THUMBNAIL_SIZE),
            previewUrl = FileApi.imageUrl(value, version, BOOP_PREVIEW_SIZE),
            fileId = value,
            fileVersion = version,
            isFromTopLevelImageUrl = isFromTopLevelImageUrl,
            label = label,
        )
    }
    return resolveFromHttpsUrl(
        candidate = value,
        explicitVersion = explicitVersion,
        isFromTopLevelImageUrl = isFromTopLevelImageUrl,
        label = label,
    )
}

private fun resolveFromHttpsUrl(
    candidate: String,
    explicitVersion: Int?,
    isFromTopLevelImageUrl: Boolean,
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
            fileId = fileId,
            fileVersion = version,
            isFromTopLevelImageUrl = isFromTopLevelImageUrl,
            label = label,
        )
    }
    return BoopImageReference(
        thumbnailUrl = safeUrl,
        previewUrl = safeUrl,
        fileId = null,
        fileVersion = null,
        isFromTopLevelImageUrl = isFromTopLevelImageUrl,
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
private const val BOOP_PREVIEW_SIZE = 2048

private val DEFAULT_BOOP_EMOJI_GLYPHS = mapOf(
    "default_heart" to "❤️",
    "default_hand_wave" to "👋",
    "default_wave" to "👋",
    "default_laugh" to "😂",
    "default_thumbs_up" to "👍",
    "default_thumbsup" to "👍",
    "default_thumbs_down" to "👎",
    "default_thinking" to "🤔",
    "default_wow" to "😮",
    "default_angry" to "😠",
    "default_arrowpoint" to "👉",
    "default_bats" to "🦇",
    "default_beachball" to "🏖️",
    "default_beer" to "🍺",
    "default_blush" to "😊",
    "default_blushing" to "😊",
    "default_boo" to "👻",
    "default_broken_heart" to "💔",
    "default_candy" to "🍬",
    "default_candy_cane" to "🍬",
    "default_candy_corn" to "🍬",
    "default_cantsee" to "🙈",
    "default_cat" to "🐱",
    "default_champagne" to "🍾",
    "default_check" to "✅",
    "default_cheer" to "🙌",
    "default_clap" to "👏",
    "default_cloud" to "☁️",
    "default_coal" to "🪨",
    "default_confetti" to "🎉",
    "default_cross" to "❌",
    "default_cry" to "😢",
    "default_crying" to "😢",
    "default_drink" to "🍹",
    "default_exclamation" to "❗",
    "default_fire" to "🔥",
    "default_frown" to "☹️",
    "default_ghost" to "👻",
    "default_gift" to "🎁",
    "default_gifts" to "🎁",
    "default_gingerbread" to "🍪",
    "default_glasses" to "👓",
    "default_go" to "🟢",
    "default_hang_ten" to "🤙",
    "default_headphones" to "🎧",
    "default_hourglass" to "⏳",
    "default_ice_cream" to "🍦",
    "default_idea" to "💡",
    "default_in_love" to "😍",
    "default_jack_o_lantern" to "🎃",
    "default_keyboard" to "⌨️",
    "default_kiss" to "😘",
    "default_life_ring" to "🛟",
    "default_mistletoe" to "🌿",
    "default_money" to "💸",
    "default_music" to "🎵",
    "default_music_note" to "🎵",
    "default_no" to "🙅",
    "default_ok" to "👌",
    "default_party" to "🥳",
    "default_peace" to "✌️",
    "default_pineapple" to "🍍",
    "default_pizza" to "🍕",
    "default_present" to "🎁",
    "default_question" to "❓",
    "default_rainbow" to "🌈",
    "default_rose" to "🌹",
    "default_sad" to "😔",
    "default_skull" to "💀",
    "default_sleep" to "😴",
    "default_smile" to "😄",
    "default_sparkle" to "✨",
    "default_star" to "⭐",
    "default_stop" to "✋",
    "default_sunglasses" to "😎",
    "default_sweat" to "😅",
    "default_tomato" to "🍅",
    "default_tongue_out" to "😛",
    "default_web" to "🕸️",
    "default_yes" to "🙆",
    "default_zzz" to "💤",
)
