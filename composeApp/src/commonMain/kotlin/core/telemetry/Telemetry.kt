package io.github.vrcmteam.vrcm.core.telemetry

/**
 * 遥测上报入口：页面访问、自定义事件和非致命异常都从这里发出。
 *
 * Android 与 iOS 接 Firebase Analytics 和 Crashlytics；桌面端没有 Firebase 客户端 SDK，用 [NoOpTelemetry]。
 * 构建时没有提供 Firebase 配置文件（例如 fork 仓库自己编译）时，各平台同样退回 [NoOpTelemetry]。
 *
 * 不要把 VRChat 用户 ID、用户名、世界 ID 等能定位到具体人的值放进事件参数。
 */
interface Telemetry {
    /** 当前构建是否真的会发送使用统计；为 false 时设置页不显示对应开关。 */
    val supportsUsageAnalytics: Boolean

    /**
     * 打开或关闭使用统计（Firebase Analytics）。关闭后 Analytics 不再采集和发送任何事件，
     * 包括 [logScreen] 和 SDK 自动采集的会话、时长等；崩溃报告不受影响。
     * Firebase 会把这个状态持久化，下次启动在设置同步之前就已生效。
     */
    fun setUsageAnalyticsEnabled(enabled: Boolean)

    /** 上报一次页面访问；[screenName] 只能是页面类型名，不能带路由参数。 */
    fun logScreen(screenName: String)

    /** 上报自定义事件。Firebase 限制事件名为字母、数字和下划线，最长 40 个字符。 */
    fun logEvent(name: String, params: Map<String, String> = emptyMap())

    /**
     * 设置一项上下文：同时写成 Analytics 的用户属性和 Crashlytics 的自定义字段，之后的统计和崩溃报告都会带上。
     * Analytics 限制 [key] 最长 24 个字符、[value] 最长 36 个字符；取值只能是有限的几种，不能放用户内容。
     */
    fun setContext(key: String, value: String)

    /**
     * 记录一个被捕获、但值得排查的异常，在 Crashlytics 里显示为非致命问题。
     *
     * @param stackSource 用谁的堆栈上报。默认是 [throwable] 自己；为了去掉个人信息而重新构造的异常，
     *   传入原始异常，Crashlytics 就仍按原来的出错位置分组。
     */
    fun recordException(throwable: Throwable, stackSource: Throwable = throwable)
}

object NoOpTelemetry : Telemetry {
    override val supportsUsageAnalytics = false
    override fun setUsageAnalyticsEnabled(enabled: Boolean) = Unit
    override fun logScreen(screenName: String) = Unit
    override fun logEvent(name: String, params: Map<String, String>) = Unit
    override fun setContext(key: String, value: String) = Unit
    override fun recordException(throwable: Throwable, stackSource: Throwable) = Unit
}
