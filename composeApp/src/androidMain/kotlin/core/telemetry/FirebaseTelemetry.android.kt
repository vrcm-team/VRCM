package io.github.vrcmteam.vrcm.core.telemetry

import android.content.Context
import android.os.Bundle
import com.google.firebase.FirebaseApp
import com.google.firebase.analytics.FirebaseAnalytics
import com.google.firebase.crashlytics.FirebaseCrashlytics

/**
 * Android 端的 Firebase 遥测。未捕获的崩溃由 Crashlytics SDK 自己接管，不经过这个类。
 */
class FirebaseTelemetry(context: Context) : Telemetry {
    private val analytics = FirebaseAnalytics.getInstance(context)
    private val crashlytics = FirebaseCrashlytics.getInstance()

    override val supportsUsageAnalytics = true

    override fun setUsageAnalyticsEnabled(enabled: Boolean) {
        analytics.setAnalyticsCollectionEnabled(enabled)
    }

    override fun logScreen(screenName: String) {
        analytics.logEvent(
            FirebaseAnalytics.Event.SCREEN_VIEW,
            Bundle().apply {
                putString(FirebaseAnalytics.Param.SCREEN_NAME, screenName)
                putString(FirebaseAnalytics.Param.SCREEN_CLASS, screenName)
            },
        )
        // 崩溃报告里附带最后停留的页面，方便定位
        crashlytics.setCustomKey("screen", screenName)
    }

    override fun logEvent(name: String, params: Map<String, String>) {
        analytics.logEvent(name, Bundle().apply { params.forEach { (key, value) -> putString(key, value) } })
    }

    override fun setContext(key: String, value: String) {
        analytics.setUserProperty(key, value)
        crashlytics.setCustomKey(key, value)
    }

    override fun recordException(throwable: Throwable, stackSource: Throwable) {
        if (stackSource !== throwable) throwable.stackTrace = stackSource.stackTrace
        crashlytics.recordException(throwable)
    }

    companion object {
        /**
         * google-services 插件只在构建时找到 google-services.json 才会生成 Firebase 配置。
         * 没有配置时 FirebaseApp 不会被自动初始化，此时调用 [FirebaseCrashlytics.getInstance] 会直接抛异常，
         * 所以先判断，再决定用真实实现还是空实现。
         */
        fun create(context: Context): Telemetry =
            if (FirebaseApp.getApps(context).isEmpty()) NoOpTelemetry else FirebaseTelemetry(context)
    }
}
