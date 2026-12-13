package io.github.vrcmteam.vrcm.presentation.screens.auth.card

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import io.github.vrcmteam.vrcm.getAppPlatform
import io.github.vrcmteam.vrcm.presentation.extensions.openUrl

/**
 * Desktop 没有应用内的系统浏览器弹窗，用默认浏览器打开。浏览器窗口不归应用管：
 * 关不掉，也不知道用户什么时候离开，所以没有回跳地址，[onReturn] 不会被调用。
 */
@Composable
actual fun rememberAuthBrowser(onReturn: () -> Unit): AuthBrowser {
    val platform = getAppPlatform()
    return remember(platform) {
        object : AuthBrowser {
            override val returnUrl: String? = null
            override fun open(url: String) = platform.openUrl(url)
            override fun close() = Unit
        }
    }
}
