package io.github.vrcmteam.vrcm.network.supports

import io.github.vrcmteam.vrcm.network.api.attributes.VRC_API_BASE
import io.ktor.http.encodedPath
import kotlinx.serialization.SerializationException

/**
 * VRChat 接口响应解析失败时上报给 Crashlytics 的异常。解析失败通常说明 VRChat 改了接口格式。
 * 消息只含接口模板与异常类别，原始异常仅提供堆栈。
 */
internal class ApiResponseParseException(message: String) : Exception(message)

/**
 * JSON 路径也可能包含响应里的动态键，无法从异常文本可靠地分离。不要读取解析异常的消息，
 * 也不要把原始异常作为 cause 附到上报的异常上。
 */
internal fun apiResponseParseError(cause: Throwable, path: String): Pair<ApiResponseParseException, Throwable>? {
    val serializationError = cause.findSerializationError() ?: return null
    val category = serializationError::class.simpleName ?: "SerializationException"
    return ApiResponseParseException("${endpointTemplate(path)}: $category") to serializationError
}

private fun endpointTemplate(path: String): String {
    val prefix = VRC_API_BASE.encodedPath
    val parts = path.substringBefore('?').removePrefix(prefix).split('/')
    val template = ENDPOINT_TEMPLATES.entries.firstOrNull { (_, pattern) ->
        pattern.size == parts.size && pattern.indices.all { i ->
            pattern[i] == ":id" || pattern[i] == parts[i]
        }
    }
    return prefix + (template?.key ?: ":unknown")
}

private fun Throwable.findSerializationError(): SerializationException? {
    var current: Throwable? = this
    var depth = 0
    while (current != null && depth < MAX_CAUSE_DEPTH) {
        if (current is SerializationException) return current
        current = current.cause
        depth++
    }
    return null
}

/**
 * 只发送预定义的完整模板。即使旧用户 ID 与接口词相同，或房间号恰好是版本号，
 * 参数位置也只会输出 :id。未识别的接口不回传原路径。
 */
private val ENDPOINT_TEMPLATES = listOf(
    "auth", "auth/user", "auth/user/favoritelimits", "auth/user/friends", "auth/user/friends/:id",
    "auth/user/notifications", "auth/user/notifications/clear", "auth/user/notifications/:id/accept",
    "auth/user/notifications/:id/see", "auth/user/notifications/:id/hide",
    "auth/user/playermoderations", "auth/user/unplayermoderate",
    "auth/device/info", "auth/device/approve", "auth/device/code", "auth/device/status",
    "auth/twofactorauth/:id/verify", "auth/google/v3", "auth/google/v3/callback", "auth/discord/v2",
    "auth/discord/v2/callback", "auth/steam/openid", "auth/steam/callback", "auth/apple", "auth/oculus/web",
    "users", "users/:id", "users/:id/groups", "users/:id/groups/represented", "users/:id/mutuals/friends",
    "users/:id/instances/groups", "users/:id/instances/groups/:id", "users/:id/badges/:id", "users/:id/boop",
    "users/:id/addTags", "users/:id/removeTags", "users/:id/:id/persist", "users/:id/:id/persist/exists",
    "user/:id/friendRequest", "user/:id/economy/balance", "user/:id/inventory/:id", "profile/:id", "userNotes",
    "worlds", "worlds/recent", "worlds/favorites", "worlds/:id", "worlds/:id/publish", "worlds/:id/:id",
    "instances", "instances/:id", "groups", "groups/:id", "groups/:id/join", "groups/:id/leave",
    "groups/:id/representation", "groups/:id/members", "groups/:id/members/:id", "groups/:id/posts",
    "groups/:id/galleries/:id", "avatars", "avatars/favorites", "avatars/:id", "avatars/:id/select",
    "avatars/:id/selectFallback", "avatars/:id/impostor", "avatars/:id/impostor/enqueue",
    "avatars/impostor/queue/stats", "avatarStyles", "favorite/groups", "favorite/group/:id/:id/:id",
    "favorites", "favorites/:id", "notifications", "notifications/:id", "notifications/:id/respond", "notifications/:id/see",
    "invite/:id", "invite/myself/to/:id", "requestInvite/:id", "message/:id/message", "message/:id/message/:id",
    "message/:id/response", "message/:id/response/:id", "message/:id/request", "message/:id/request/:id",
    "message/:id/requestResponse", "message/:id/requestResponse/:id",
    "file/:id", "files", "prints", "prints/:id", "prints/user/:id", "inventory", "inventory/template/:id",
    "inventory/:id/consume", "economy/purchases", "economy/store/shelves", "economy/purchase/listing",
    "reward/redeem", "config", "moderationReports",
).associateWith { it.split('/') }

private const val MAX_CAUSE_DEPTH = 8
