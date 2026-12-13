package io.github.vrcmteam.vrcm.presentation.screens.auth.card

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.ManagedActivityResultLauncher
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.ActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.browser.customtabs.CustomTabsClient
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext

/**
 * 登录网页以底部半屏的 Custom Tab 弹出，应用在上方保持可见。
 * 应用退到后台后，系统会冻结它的进程，本机回调服务就收不到登录结果；保持可见可以避免被冻结。
 * 弹窗高度固定，用户不能把它拉成全屏（全屏会让应用重新进入后台）。
 */
@Composable
actual fun rememberAuthBrowser(onReturn: () -> Unit): AuthBrowser {
    val context = LocalContext.current
    val currentOnReturn by rememberUpdatedState(onReturn)
    // 网页关闭时（用户关掉，或登录结果的重定向把应用带回前台）结果回到这里。
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        currentOnReturn()
    }
    return remember(context, launcher) { CustomTabsAuthBrowser(context, launcher) }
}

private class CustomTabsAuthBrowser(
    private val context: Context,
    private val launcher: ManagedActivityResultLauncher<Intent, ActivityResult>,
) : AuthBrowser {
    /** AuthReturnActivity 接收这个地址，把应用带回前台并结束上层的网页。 */
    override val returnUrl: String = "${context.packageName}://auth"

    override fun open(url: String) {
        val sheetHeight = (context.resources.displayMetrics.heightPixels * SHEET_HEIGHT_FRACTION).toInt()
        val customTabs = CustomTabsIntent.Builder()
            .setShowTitle(true)
            .setShareState(CustomTabsIntent.SHARE_STATE_OFF)
            .setInitialActivityHeightPx(sheetHeight, CustomTabsIntent.ACTIVITY_HEIGHT_FIXED)
            .setToolbarCornerRadiusDp(SHEET_CORNER_RADIUS_DP)
            // 点到上方的应用会让应用回到前台，被当成用户放弃登录。
            .setBackgroundInteractionEnabled(false)
            .build()
        val intent = customTabs.intent.setData(Uri.parse(url))
        // 不指定包名时，系统会把 vrchat.com 交给声明了这个域名的 App（例如 VRChat 官方 App），而不是浏览器。
        // 半屏弹窗要求浏览器知道是哪个应用打开的它，所以用 startActivityForResult 启动。
        CustomTabsClient.getPackageName(context, null)?.let(intent::setPackage)
        try {
            launcher.launch(intent)
        } catch (_: ActivityNotFoundException) {
            launcher.launch(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        }
    }

    /** Custom Tabs 没有关闭接口；登录结束时由 [returnUrl] 的重定向把应用带回前台。 */
    override fun close() = Unit

    private companion object {
        /** 留出足够高度给登录页和键盘，同时让上方的应用保持可见。 */
        const val SHEET_HEIGHT_FRACTION = 0.75f
        const val SHEET_CORNER_RADIUS_DP = 16
    }
}
