import Foundation
import ComposeApp
import FirebaseCore
import FirebaseAnalytics
import FirebaseCrashlytics

/// Kotlin 侧 `IosTelemetryBridge` 的 Firebase 实现。
///
/// GoogleService-Info.plist 不进仓库，正式发版由 CI 写出，构建时再由 "Copy Firebase Config" 阶段拷进 app 包。
/// 本地或 fork 构建没有这个文件时不初始化 Firebase，Kotlin 侧改用空实现。
final class FirebaseTelemetryBridge: NSObject, IosTelemetryBridge {
    static func configureIfAvailable() -> FirebaseTelemetryBridge? {
        guard Bundle.main.path(forResource: "GoogleService-Info", ofType: "plist") != nil else { return nil }
        FirebaseApp.configure()
        return FirebaseTelemetryBridge()
    }

    func setUsageAnalyticsEnabled(enabled: Bool) {
        Analytics.setAnalyticsCollectionEnabled(enabled)
    }

    func logScreen(screenName: String) {
        Analytics.logEvent(AnalyticsEventScreenView, parameters: [
            AnalyticsParameterScreenName: screenName,
            AnalyticsParameterScreenClass: screenName,
        ])
        // 崩溃报告里附带最后停留的页面，方便定位
        Crashlytics.crashlytics().setCustomValue(screenName, forKey: "screen")
    }

    func logEvent(name: String, params: [String: String]) {
        Analytics.logEvent(name, parameters: params)
    }

    func setContext(key: String, value: String) {
        Analytics.setUserProperty(value, forName: key)
        Crashlytics.crashlytics().setCustomValue(value, forKey: key)
    }

    func recordException(typeName: String, reason: String, stackAddresses: [KotlinLong]) {
        let model = ExceptionModel(name: typeName, reason: reason)
        model.stackTrace = stackAddresses.map { StackFrame(address: UInt(truncatingIfNeeded: $0.int64Value)) }
        // Crashlytics 初始化完成后这个调用是同步写盘的，所以在 Kotlin 未捕获异常的钩子里调用、
        // 紧接着进程终止，记录也不会丢；下次启动时上报。
        // 只有 Kotlin 异常发生在 Crashlytics 初始化完成之前时，这条记录才会丢，此时仍有随后的 SIGABRT 崩溃报告。
        Crashlytics.crashlytics().record(exceptionModel: model)
    }
}
