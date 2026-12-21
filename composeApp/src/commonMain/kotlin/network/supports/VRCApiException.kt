package io.github.vrcmteam.vrcm.network.supports

/**
 * VRChat 接口返回非成功状态时抛出的异常。
 *
 * [message] 只有状态码，不含响应正文：异常消息会随崩溃报告离开设备，而正文里可能有用户名、ID 等个人信息。
 * 界面要展示 VRChat 返回的错误内容时，用 [displayMessage]。
 */
class VRCApiException(val description: String, val code: Int = -1, val bodyText: String) :
    RuntimeException("VRChat API error (HTTP $code)")

/**
 * 给界面展示的错误文字：VRChat 接口错误取响应正文（没有正文时取状态描述或 VRChat 的错误说明），其他异常取 [Throwable.message]。
 * 只用于界面和本地日志，不要放进遥测或崩溃报告。
 */
val Throwable.displayMessage: String?
    get() = if (this is VRCApiException) bodyText.ifEmpty { description } else message
