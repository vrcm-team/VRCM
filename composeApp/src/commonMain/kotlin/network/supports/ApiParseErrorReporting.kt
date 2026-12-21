package io.github.vrcmteam.vrcm.network.supports

import kotlinx.serialization.SerializationException

/**
 * VRChat 接口响应解析失败时上报给 Crashlytics 的异常。解析失败通常说明 VRChat 改了接口格式。
 * 消息只有接口模板、错误类别和出错字段的 JSON 路径，不含响应体，也不含 kotlinx 原始错误描述。
 */
internal class ApiResponseParseException(message: String) : Exception(message)

/**
 * 把一次请求失败整理成可以上报的解析错误；不是解析失败（断网、超时、HTTP 错误码等）时返回 null。
 *
 * kotlinx 的错误描述会带出原始 JSON 片段和字段的实际取值，里面可能有用户名、ID 等个人信息，
 * 而且取值本身可以含引号，无法可靠地只删掉取值。所以描述整段不上报，只保留：
 * - 接口模板：路径里只有 [KNOWN_PATH_SEGMENTS] 中的固定接口词原样保留，其余各段（ID、房间号、nonce 等）一律换成 `:id`；
 * - 错误类别：解析异常的类名，例如 `JsonDecodingException`；
 * - JSON 路径：例如 `$.friendCount`，数组下标和 map 键换成 `[*]`。
 *
 * @return 去掉个人信息后的新异常，和用于保留出错位置的原始解析异常
 */
internal fun apiResponseParseError(cause: Throwable, path: String): Pair<ApiResponseParseException, Throwable>? {
    val serializationError = cause.findSerializationError() ?: return null
    val category = serializationError::class.simpleName ?: "SerializationException"
    val jsonPath = serializationError.message
        ?.let { JSON_PATH.find(it)?.groupValues?.get(1) }
        ?.let(::sanitizeJsonPath)
    val message = buildString {
        append(endpointTemplate(path)).append(": ").append(category)
        if (jsonPath != null) append(" at ").append(jsonPath)
    }
    return ApiResponseParseException(message) to serializationError
}

private fun endpointTemplate(path: String): String = path.substringBefore('?')
    .split('/')
    .joinToString("/") { segment ->
        if (segment.isEmpty() || segment in KNOWN_PATH_SEGMENTS) segment else ":id"
    }

/** 只保留形如字段名的段；`[0]`、`['key']` 这类下标和 map 键换成 `[*]`，其他看起来不像字段名的段换成 `:id`。 */
private fun sanitizeJsonPath(path: String): String = path
    .replace(JSON_PATH_INDEX, "[*]")
    .split('.')
    .joinToString(".") { part ->
        val name = part.substringBefore('[')
        if (part.startsWith("$") || FIELD_NAME.matches(name)) part else ":id" + part.removePrefix(name)
    }
    .take(MAX_JSON_PATH_LENGTH)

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
 * VRChat 接口路径里的固定接口词。不在这里的段都按 ID 处理换成 `:id`：漏掉某个接口词只会让报告少一点信息，
 * 不会把个人信息带出去。老账号没有 `usr_` 前缀的 10 位用户 ID、房间号和 nonce 也因此都会被换掉。
 */
private val KNOWN_PATH_SEGMENTS = setOf(
    "api", "1",
    "addTags", "animationstyle", "approve", "auth", "avatarStyles", "avatars", "badges", "balance", "boop",
    "code", "config", "consume", "device", "economy", "emailotp", "emailOtp", "enqueue", "exists",
    "favorite", "favoritelimits", "favorites", "file", "files", "fps", "frames", "friends", "galleries",
    "groups", "impostor", "info", "instances", "inventory", "invite", "join", "leave", "listing",
    "loopstyle", "members", "message", "moderationReports", "mutuals", "myself", "notifications", "otp",
    "persist", "posts", "prints", "profile", "publish", "purchase", "purchases", "queue", "recent",
    "redeem", "removeTags", "representation", "represented", "request", "requestInvite", "respond",
    "response", "reward", "select", "selectFallback", "shelves", "stats", "status", "store", "template",
    "to", "totp", "twofactorauth", "user", "userNotes", "users", "verify", "worlds",
)

/** kotlinx 错误描述末尾的 `at path: $.a.b[0]`。 */
private val JSON_PATH = Regex("""at path: (\$\S*)""")

private val JSON_PATH_INDEX = Regex("""\[[^\]]*]""")

private val FIELD_NAME = Regex("""[A-Za-z][A-Za-z0-9]*""")

private const val MAX_JSON_PATH_LENGTH = 120
private const val MAX_CAUSE_DEPTH = 8
