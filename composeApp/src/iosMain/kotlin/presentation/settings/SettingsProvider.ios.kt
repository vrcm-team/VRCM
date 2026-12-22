package io.github.vrcmteam.vrcm.presentation.settings

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.uikit.LocalUIViewController
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.cValue
import platform.CoreGraphics.CGRect
import platform.UIKit.UITraitCollection
import platform.UIKit.UIView
import platform.UIKit.UIUserInterfaceStyle
import platform.UIKit.UIViewController

@OptIn(ExperimentalForeignApi::class)
@Composable
actual fun rememberSystemInDarkTheme(): Boolean {
    val composeSystemDark = isSystemInDarkTheme()
    val viewController = LocalUIViewController.current
    var lastKnownDark by remember(viewController) {
        mutableStateOf(viewController.currentDarkTheme() ?: composeSystemDark)
    }
    fun refresh() {
        viewController.currentDarkTheme()?.let { lastKnownDark = it }
    }

    DisposableEffect(viewController) {
        // Observe the window's traits independently of Compose recomposition and scanner overrides.
        val host = viewController.parentViewController?.view ?: viewController.view
        val observer = AppearanceObserver(::refresh)
        host.addSubview(observer)
        refresh()
        onDispose { observer.removeFromSuperview() }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { refresh() }
    return lastKnownDark
}

@OptIn(ExperimentalForeignApi::class)
private class AppearanceObserver(private val refresh: () -> Unit) : UIView(frame = cValue<CGRect>()) {
    override fun traitCollectionDidChange(previousTraitCollection: UITraitCollection?) {
        super.traitCollectionDidChange(previousTraitCollection)
        refresh()
    }

    override fun didMoveToWindow() {
        super.didMoveToWindow()
        if (window != null) refresh()
    }
}

@Composable
actual fun ChangeStatusBarDarkTheme(isDark: Boolean) {
}

@Composable
actual fun rememberNotificationPermissionRequester(onResult: (Boolean) -> Unit): () -> Unit = {
    onResult(true)
}

@OptIn(ExperimentalForeignApi::class)
private fun UIViewController.currentDarkTheme(): Boolean? =
    view.window?.traitCollection?.userInterfaceStyle.asDarkThemeOrNull()
        ?: parentViewController?.traitCollection?.userInterfaceStyle.asDarkThemeOrNull()
        ?: traitCollection.userInterfaceStyle.asDarkThemeOrNull()

private fun UIUserInterfaceStyle?.asDarkThemeOrNull(): Boolean? = when (this) {
    UIUserInterfaceStyle.UIUserInterfaceStyleDark -> true
    UIUserInterfaceStyle.UIUserInterfaceStyleLight -> false
    else -> null
}
