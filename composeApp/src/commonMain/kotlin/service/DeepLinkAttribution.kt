package io.github.vrcmteam.vrcm.service

import io.ktor.http.Url

/**
 * Analytics event for every way the app is opened onto specific content from outside: links,
 * QR scans, clipboard links, notification taps and home-screen shortcuts. The `entry` parameter
 * names the way in; the other parameters depend on it. None of them carries a content ID.
 * It goes through Firebase Analytics, so it stops when the user leaves the experience program.
 */
internal const val DEEP_LINK_OPEN_EVENT = "deep_link_open"

/** How an official link reached VRCM. */
internal enum class OfficialLinkEntry(internal val param: String) {
    /** Opened from another app or a browser, directly or through the share landing page. */
    Link("link"),

    /** Scanned with VRCM's QR scanner. */
    Scan("scan"),

    /** Found in the clipboard and confirmed by the user. */
    Clipboard("clipboard"),
}

/**
 * Parameters for opening an official link.
 *
 * - `via` (only for [OfficialLinkEntry.Link]): `app_link` when an https link opened the app
 *   directly, `landing_page` when the landing page's button handed it over as `vrcm://`.
 * - `host`: `vrcm` for VRCM's own share host, `vrchat` for vrchat.com, `none` without a URL.
 * - `src`: the [ShareLinkSource] written into VRCM share links. Only known values pass through;
 *   a missing value becomes `none` and anything else `other`, so a hand-edited link cannot put
 *   arbitrary text into analytics.
 */
internal fun officialLinkOpenParams(
    target: OfficialLinkTarget,
    entry: OfficialLinkEntry,
    url: String?,
): Map<String, String> {
    val parsed = url?.let { runCatching { Url(it.trim()) }.getOrNull() }
    val host = when {
        parsed == null -> "none"
        parsed.host == VRCM_LINK_HOST -> "vrcm"
        else -> "vrchat"
    }
    val rawSource = parsed?.parameters?.get(SHARE_SOURCE_PARAM)
    val source = when {
        rawSource == null -> "none"
        ShareLinkSource.entries.any { it.param == rawSource } -> rawSource
        else -> "other"
    }
    return buildMap {
        put("entry", entry.param)
        if (entry == OfficialLinkEntry.Link && parsed != null) {
            put("via", if (parsed.protocol.name == VRCM_LINK_SCHEME) "landing_page" else "app_link")
        }
        put("host", host)
        put("src", source)
        put("content_type", target.type.pathSegment)
    }
}

/** Parameters for opening the app from a system notification. */
internal fun notificationOpenParams(destination: NotificationLaunchDestination): Map<String, String> = mapOf(
    "entry" to "notification",
    "destination" to when (destination) {
        NotificationLaunchDestination.UserProfile -> "user_profile"
        NotificationLaunchDestination.NotificationCenter -> "notification_center"
    },
)

/** Parameters for the home-screen "scan" shortcut. */
internal fun scanShortcutOpenParams(): Map<String, String> = mapOf("entry" to "shortcut", "action" to "scan")
