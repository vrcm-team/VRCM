package io.github.vrcmteam.vrcm.network.supports

import io.github.vrcmteam.vrcm.core.shared.SharedFlowCentre
import io.ktor.util.AttributeKey

internal val RequestSessionGeneration = AttributeKey<Long>("VRCM.RequestSessionGeneration")

/**
 * VRChat 接口返回非成功状态时抛出的异常。
 *
 * [message] 只有状态码，不含响应正文：异常消息会随崩溃报告离开设备，而正文里可能有用户名、ID 等个人信息。
 * 界面要展示 VRChat 返回的错误内容时，用 [displayMessage]。
 */
class VRCApiException(
    val description: String,
    val code: Int = -1,
    val bodyText: String,
    internal val sessionGeneration: Long? = SharedFlowCentre.currentSession.value?.token?.generation,
) : RuntimeException("VRChat API error (HTTP $code)")

/**
 * 只有发起请求的会话能展示响应正文或错误说明。切换账号或退出后仅展示安全的 HTTP 状态码。
 * 只用于界面和本地日志，不要放进遥测或崩溃报告。
 */
val Throwable.displayMessage: String?
    get() = if (this is VRCApiException && sessionGeneration == SharedFlowCentre.currentSession.value?.token?.generation) {
        bodyText.takeIf { it.isNotBlank() } ?: description.takeIf { it.isNotBlank() } ?: message
    } else {
        message
    }
