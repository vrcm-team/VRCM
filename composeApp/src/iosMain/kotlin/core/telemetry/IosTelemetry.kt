package io.github.vrcmteam.vrcm.core.telemetry

import io.github.vrcmteam.vrcm.network.supports.ApiResponseParseException
import kotlin.experimental.ExperimentalNativeApi
import kotlin.native.ReportUnhandledExceptionHook
import kotlin.native.getStackTraceAddresses
import kotlin.native.setUnhandledExceptionHook

/**
 * 由 Swift 实现、在 `StartKoin` 时传进来的 Firebase 调用接口。
 *
 * Firebase iOS SDK 通过 Swift Package 链接在 Xcode 的 app target 上，Kotlin 侧拿不到它的 API，
 * 所以由 iosApp 里的 `FirebaseTelemetryBridge.swift` 实现这个接口，再交给 [IosTelemetry] 使用。
 */
interface IosTelemetryBridge {
    fun setUsageAnalyticsEnabled(enabled: Boolean)

    fun logScreen(screenName: String)

    fun logEvent(name: String, params: Map<String, String>)

    fun setContext(key: String, value: String)

    /**
     * 把一个 Kotlin 异常记录到 Crashlytics。
     *
     * @param stackAddresses 每一帧的返回地址。传地址而不是带符号的文字：release 包的符号会被剥离，
     *   Crashlytics 用上传的 dSYM 才能把地址还原成函数名和行号。
     */
    fun recordException(typeName: String, reason: String, stackAddresses: List<Long>)
}

class IosTelemetry(private val bridge: IosTelemetryBridge) : Telemetry {
    override val supportsUsageAnalytics = true

    override fun setUsageAnalyticsEnabled(enabled: Boolean) = bridge.setUsageAnalyticsEnabled(enabled)

    override fun logScreen(screenName: String) = bridge.logScreen(screenName)

    override fun logEvent(name: String, params: Map<String, String>) = bridge.logEvent(name, params)

    override fun setContext(key: String, value: String) = bridge.setContext(key, value)

    override fun recordException(throwable: Throwable, stackSource: Throwable) = record(throwable, stackSource)

    @OptIn(ExperimentalNativeApi::class)
    private fun record(throwable: Throwable, stackSource: Throwable = throwable) {
        bridge.recordException(
            typeName = throwable::class.qualifiedName ?: "Throwable",
            reason = throwable.reasonWithCauses(),
            stackAddresses = stackSource.getStackTraceAddresses(),
        )
    }

    /**
     * Kotlin/Native 里未捕获的异常不会变成 Objective-C 异常，Crashlytics 只能看到随后的 SIGABRT，
     * 堆栈停在 Kotlin 运行时的终止函数里，看不出是哪段业务代码抛的。
     * 这里在进程退出前先把 Kotlin 异常本身记下来，再交还给原来的处理逻辑，进程照常终止。
     */
    @OptIn(ExperimentalNativeApi::class)
    fun installUnhandledExceptionHook() {
        var previousHook: ReportUnhandledExceptionHook? = null
        previousHook = setUnhandledExceptionHook { throwable ->
            record(throwable)
            previousHook?.invoke(throwable)
        }
    }
}

/**
 * 异常和整条 cause 链的类型名；Crashlytics 的 ExceptionModel 没有 cause 字段，只能拼进 reason。
 *
 * 不拼异常消息：消息可能带出接口返回的内容、用户名或 ID，而崩溃报告在用户退出体验改进计划后仍会发送。
 * 定位问题靠类型和堆栈。唯一的例外是 [ApiResponseParseException]，它的消息是专门去掉个人信息后构造的。
 */
private fun Throwable.reasonWithCauses(): String = buildString {
    if (this@reasonWithCauses is ApiResponseParseException) {
        append(message.orEmpty())
    } else {
        append(this@reasonWithCauses::class.qualifiedName ?: "Throwable")
    }
    var cause = cause
    // cause 链理论上可能成环，限制层数避免死循环
    var depth = 0
    while (cause != null && depth < MAX_CAUSE_DEPTH) {
        append("\nCaused by: ")
        append(cause::class.qualifiedName ?: "Throwable")
        cause = cause.cause
        depth++
    }
}

private const val MAX_CAUSE_DEPTH = 8
