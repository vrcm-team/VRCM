@file:Suppress("unused", "FunctionName")
package io.github.vrcmteam.vrcm

import androidx.compose.ui.window.ComposeUIViewController
import io.github.vrcmteam.vrcm.di.commonModules
import io.github.vrcmteam.vrcm.di.modules.platformModule
import io.github.vrcmteam.vrcm.presentation.screens.meetup.display.MeetupPresentationRootViewController
import io.github.vrcmteam.vrcm.core.telemetry.IosTelemetry
import io.github.vrcmteam.vrcm.core.telemetry.IosTelemetryBridge
import io.github.vrcmteam.vrcm.core.telemetry.NoOpTelemetry
import io.github.vrcmteam.vrcm.core.telemetry.Telemetry
import org.koin.core.context.startKoin
import org.koin.dsl.module
import platform.UIKit.UIViewController
import io.github.vrcmteam.vrcm.service.OfficialLinkInbox
import io.github.vrcmteam.vrcm.service.ScanLaunchInbox

private val scanLaunchInbox = ScanLaunchInbox()
private val officialLinkInbox = OfficialLinkInbox()

/** Called by the iOS home-screen quick action, including before Compose is created. */
fun RequestQrScanner() = scanLaunchInbox.requestScan()

/**
 * Called by SwiftUI `onOpenURL` for Universal Links and `vrcm://` links,
 * including the cold launch link before Compose is created.
 */
fun OpenOfficialLink(url: String) = officialLinkInbox.submit(url)

/** 用薄 root wrapper 承载 Compose，供身份牌展示页切换状态栏/home indicator 偏好。 */
fun MainViewController(): UIViewController =
    MeetupPresentationRootViewController(
        ComposeUIViewController { App(officialLinkInbox = officialLinkInbox, scanLaunchInbox = scanLaunchInbox) }
    )

/**
 * @param telemetryBridge Swift 侧的 Firebase 实现；构建时没有 GoogleService-Info.plist 时为 null，遥测改用空实现。
 */
fun StartKoin(telemetryBridge: IosTelemetryBridge?) {
    val telemetry = telemetryBridge?.let(::IosTelemetry)
    telemetry?.installUnhandledExceptionHook()
    startKoin {
        printLogger()
        modules(commonModules + platformModule + module { single<Telemetry> { telemetry ?: NoOpTelemetry } })
    }
}
