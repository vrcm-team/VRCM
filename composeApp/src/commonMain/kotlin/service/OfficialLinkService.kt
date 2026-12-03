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

private const val CLIPBOARD_CONTENT_ID_PATTERN = "(?:avtr|wrld)_[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}"

private val clipboardTargetPattern = Regex(
    """(?:^|[^A-Za-z0-9_+./-])(?:(https?)\\?://([^\s<>"“”‘’《》〈〉【】「」『』（）。，、；：！？]+)|($CLIPBOARD_CONTENT_ID_PATTERN)(?![A-Za-z0-9_/-]))""",
    RegexOption.IGNORE_CASE,
)

/** Parses a standalone ID, then prefers a supported URL over an embedded avatar or world ID. */
internal fun parseOfficialClipboardTarget(value: String): OfficialLinkTarget? {
    parseOfficialId(value)?.let { return it }

    var firstEmbeddedId: OfficialLinkTarget? = null
    for (match in clipboardTargetPattern.findAll(value)) {
        val (scheme, address, id) = match.destructured
        if (id.isNotEmpty()) {
            if (firstEmbeddedId == null) firstEmbeddedId = parseOfficialId(id)
            continue
        }

        val trimmedAddress = address.trimEnd('.', ',', '!', ';', ':', '?', ')', ']', '}', '\'')
        parseOfficialLink("$scheme://$trimmedAddress")?.let { return it }
    }
    return firstEmbeddedId
}

/** Parses a standalone ID for a VRChat content type that VRCM can open. */
internal fun parseOfficialId(value: String): OfficialLinkTarget? {
    val id = value.trim()
    val type = OfficialLinkType.entries.firstOrNull { id.startsWith(it.idPrefix) }
        ?: return null
    return type.targetFor(id)
}

/** Parses public VRChat profile and world launch URLs, checking the host and content ID. */
internal fun parseOfficialLink(value: String): OfficialLinkTarget? {
    val url = runCatching { Url(value.trim()) }.getOrNull() ?: return null
    if (url.protocol != URLProtocol.HTTPS) return null
    if (url.host != "vrchat.com" && url.host != "www.vrchat.com") return null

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
    id.takeIf { Regex("$idPrefix[A-Za-z0-9-]+").matches(it) }
        ?.let { OfficialLinkTarget(type = this, id = it) }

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
