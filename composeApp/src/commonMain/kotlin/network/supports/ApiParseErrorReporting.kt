package io.github.vrcmteam.vrcm.network.supports

import kotlinx.serialization.SerializationException

/**
 * VRChat 接口响应解析失败时上报给 Crashlytics 的异常。解析失败通常说明 VRChat 改了接口格式。
 * 消息只含去掉 ID 的接口路径和去掉原始内容的错误描述，不含响应体。
 */
internal class ApiResponseParseException(message: String) : Exception(message)

/**
 * 把一次请求失败整理成可以上报的解析错误；不是解析失败（断网、超时、HTTP 错误码等）时返回 null。
 *
 * kotlinx 的错误消息会附带一段原始 JSON（`JSON input: …`），也可能带出字段的实际取值，
 * 其中可能有用户名、ID 等个人信息，所以这里只保留第一行描述，去掉引号里的取值，并把 ID 换成 `:id`。
 *
 * @return 去掉个人信息后的新异常，和用于保留出错位置的原始解析异常
 */
internal fun apiResponseParseError(cause: Throwable, path: String): Pair<ApiResponseParseException, Throwable>? {
    val serializationError = cause.findSerializationError() ?: return null
    val description = serializationError.message.orEmpty()
        .substringBefore("JSON input")
        .lineSequence().firstOrNull().orEmpty()
        .replace(QUOTED_LITERAL, "'…'")
        .replace(CONTENT_ID, ":id")
        .trim()
        .take(MAX_DESCRIPTION_LENGTH)
    val endpoint = path.substringBefore('?')
        .replace(USER_ID_SEGMENT, "$1:id")
        .replace(CONTENT_ID, ":id")
    return ApiResponseParseException("$endpoint: $description") to serializationError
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

/** VRChat 的各类 ID：`usr_…`、`wrld_…`、`avtr_…`、`file_…`、`grp_…` 等前缀加一段字母数字。 */
private val CONTENT_ID = Regex("""\b[a-z]{2,6}_[A-Za-z0-9-]{6,}""")

/**
 * 接口路径里放用户 ID 的那一段。老账号的用户 ID 是 10 位字母数字、没有 `usr_` 前缀，[CONTENT_ID] 认不出来，
 * 所以按位置替换：从接口根路径开始的 `users/`、`user/`、`prints/user/`、`profile/`、`message/`、`invite/`、`requestInvite/`，
 * 以及 `groups/…/members/` 后面的那一段。只从根路径匹配，`auth/user/favoritelimits` 这类固定接口名不受影响。
 */
private val USER_ID_SEGMENT = Regex(
    """^((?:/api/1)?/(?:users|user|prints/user|profile|message|invite|requestInvite|groups/[^/]+/members)/)[^/]+"""
)

/** 错误消息里用单引号括起来的实际取值。 */
private val QUOTED_LITERAL = Regex("""'[^']*'""")

private const val MAX_DESCRIPTION_LENGTH = 200
private const val MAX_CAUSE_DEPTH = 8
