package io.github.vrcmteam.vrcm.service

import io.github.vrcmteam.vrcm.network.api.avatars.AvatarsApi
import io.github.vrcmteam.vrcm.network.api.avatars.data.AvatarData
import io.github.vrcmteam.vrcm.network.api.groups.GroupsApi
import io.github.vrcmteam.vrcm.network.api.groups.data.GroupData
import io.github.vrcmteam.vrcm.network.api.users.UsersApi
import io.github.vrcmteam.vrcm.network.api.users.data.UserData
import io.github.vrcmteam.vrcm.network.api.worlds.WorldsApi
import io.github.vrcmteam.vrcm.network.api.worlds.data.WorldData
import io.ktor.http.URLProtocol
import io.ktor.http.Url
import kotlinx.coroutines.CancellationException

internal enum class OfficialLinkType(
    internal val pathSegment: String,
    internal val idPrefix: String,
) {
    User("user", "usr_"),
    World("world", "wrld_"),
    Group("group", "grp_"),
    Avatar("avatar", "avtr_"),
}

internal data class OfficialLinkTarget(
    val type: OfficialLinkType,
    val id: String,
)

internal sealed interface OfficialLinkContent {
    data class User(val data: UserData) : OfficialLinkContent
    data class World(val data: WorldData) : OfficialLinkContent
    data class Group(val data: GroupData) : OfficialLinkContent
    data class Avatar(val data: AvatarData) : OfficialLinkContent
}

/**
 * Host of VRCM's own share links, served by the `vrcm-team/vrcm-team.github.io` Pages repository.
 * With VRCM installed, App Links / Universal Links open the app directly. Otherwise the site's 404
 * page serves the link: on phones it offers to open VRCM through `vrcm://` or vrchat.com, and on
 * other platforms it redirects the same path to vrchat.com. Paths mirror vrchat.com so one parser
 * handles both.
 */
internal const val VRCM_LINK_HOST = "vrcm-team.github.io"

private const val VRCHAT_LINK_HOST = "vrchat.com"

private val officialLinkHosts = setOf(VRCHAT_LINK_HOST, "www.vrchat.com", VRCM_LINK_HOST)

/**
 * Custom scheme for sideloaded iOS builds, which are re-signed under another team and cannot use
 * Universal Links. The share site's landing page swaps `https` for this scheme and keeps host and path.
 */
internal const val VRCM_LINK_SCHEME = "vrcm"

/** Query parameter that records where a VRCM share link was created; the landing page keeps it. */
internal const val SHARE_SOURCE_PARAM = "src"

/** Where a share link was created. [param] is written into VRCM-host links for attribution. */
internal enum class ShareLinkSource(internal val param: String) {
    /** Share or copy button on a profile page. */
    ShareButton("share"),

    /** The "My QR code" screen. */
    MyQrCode("qr"),

    /** The QR code printed on a meetup card. */
    MeetupCard("card"),
}

/**
 * Builds the share link for a piece of content.
 *
 * [useVrcmHost] follows the user's setting: VRCM's own host lets another phone with VRCM open the
 * content directly, and still falls back to vrchat.com without it; the vrchat.com host is the
 * plain official page. Both paths are identical, so [parseOfficialLink] reads either one.
 * Only VRCM-host links carry the [source] parameter; vrchat.com links stay the plain official URL.
 */
internal fun contentShareUrl(
    type: OfficialLinkType,
    id: String,
    useVrcmHost: Boolean,
    source: ShareLinkSource,
): String {
    val path = "/home/${type.pathSegment}/$id"
    return if (useVrcmHost) {
        "https://$VRCM_LINK_HOST$path?$SHARE_SOURCE_PARAM=${source.param}"
    } else {
        "https://$VRCHAT_LINK_HOST$path"
    }
}

private const val LEGACY_USER_ID_PATTERN = "[A-Za-z0-9]{10}"
private val legacyUserIdPattern = Regex(LEGACY_USER_ID_PATTERN)

private val clipboardContentIdPattern = run {
    val prefixes = OfficialLinkType.entries.joinToString("|") { it.idPrefix }
    Regex("""(?:^|[^A-Za-z0-9_-])((?:$prefixes)[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12})(?![A-Za-z0-9_-])""")
}

private val clipboardLegacyUserLinkPattern = run {
    val hosts = officialLinkHosts.joinToString("|") { Regex.escape(it) }
    Regex("""(?:^|[^A-Za-z0-9_+./?=&%#@-])(?i:https\\?://(?:$hosts))/home/user/($LEGACY_USER_ID_PATTERN)/?(?![A-Za-z0-9_/%-])""")
}

/** Finds the first prefixed UUID, with legacy user IDs accepted in trusted profile links. */
internal fun parseOfficialClipboardTarget(value: String): OfficialLinkTarget? {
    clipboardContentIdPattern.find(value)?.let { return parseOfficialId(it.groupValues[1]) }
    return clipboardLegacyUserLinkPattern.find(value)
        ?.let { OfficialLinkTarget(OfficialLinkType.User, it.groupValues[1]) }
}

/** Parses a standalone ID for a VRChat content type that VRCM can open. */
internal fun parseOfficialId(value: String): OfficialLinkTarget? {
    val id = value.trim()
    val type = OfficialLinkType.entries.firstOrNull { id.startsWith(it.idPrefix) }
        ?: return null
    return type.targetFor(id)
}

/** Parses public VRChat profile and world launch URLs, or VRCM share links, checking the host and content ID. */
internal fun parseOfficialLink(value: String): OfficialLinkTarget? {
    val url = runCatching { Url(value.trim()) }.getOrNull() ?: return null
    val trusted = when (url.protocol.name) {
        URLProtocol.HTTPS.name -> url.host in officialLinkHosts
        VRCM_LINK_SCHEME -> url.host == VRCM_LINK_HOST
        else -> false
    }
    if (!trusted) return null

    val path = url.encodedPath
    if (path == "/home/launch") {
        val worldId = url.parameters.getAll("worldId")?.singleOrNull() ?: return null
        return OfficialLinkType.World.targetFor(worldId)
    }

    val segments = path.split('/').filter(String::isNotEmpty)
    if (segments.size != 3 || segments[0] != "home") return null
    val type = OfficialLinkType.entries.firstOrNull { it.pathSegment == segments[1] }
        ?: return null
    return type.targetFor(segments[2])
}

private fun OfficialLinkType.targetFor(id: String): OfficialLinkTarget? =
    id.takeIf {
        Regex("$idPrefix[A-Za-z0-9-]+").matches(it) ||
            (this == OfficialLinkType.User && legacyUserIdPattern.matches(it))
    }?.let { OfficialLinkTarget(type = this, id = it) }

internal class OfficialLinkService(
    private val usersApi: UsersApi,
    private val worldsApi: WorldsApi,
    private val groupsApi: GroupsApi,
    private val avatarsApi: AvatarsApi,
    private val authService: AuthService,
) {
    suspend fun resolve(target: OfficialLinkTarget): Result<OfficialLinkContent> {
        val result = authService.reTryAuthCatching {
            when (target.type) {
                OfficialLinkType.User -> OfficialLinkContent.User(usersApi.fetchUser(target.id))
                OfficialLinkType.World -> OfficialLinkContent.World(worldsApi.getWorldById(target.id))
                OfficialLinkType.Group -> OfficialLinkContent.Group(
                    groupsApi.fetchGroup(target.id, includeRoles = true)
                )
                OfficialLinkType.Avatar -> OfficialLinkContent.Avatar(
                    avatarsApi.getAvatarById(target.id)
                )
            }
        }
        result.exceptionOrNull()?.let { if (it is CancellationException) throw it }
        return result
    }
}
