package io.github.vrcmteam.vrcm.presentation.screens.auth.card

import androidx.compose.runtime.Composable

/**
 * 第三方登录用的网页弹窗，从底部以半屏弹出：iOS 用 SFSafariViewController，Android 用半屏 Custom Tab。
 * 应用在弹窗上方保持可见，进程不会因为退到后台被系统冻结，本机回调服务才能及时收到登录结果。
 * Desktop 没有对应能力，打开系统浏览器。
 */
interface AuthBrowser {
    /**
     * 本机回调服务收到结果后把浏览器重定向到这个地址，浏览器就会回到应用并自动收起（Android）；
     * null 表示不重定向，浏览器显示结果页：iOS 随后由 [close] 收起，Desktop 停在结果页上。
     */
    val returnUrl: String?

    /** 打开 [url]；已有弹窗时先关掉旧的。 */
    fun open(url: String)

    /** 应用主动收起弹窗；做不到的平台（Android、Desktop）或弹窗已经不在时什么也不做。 */
    fun close()
}

/**
 * [onReturn] 在弹窗消失、用户回到应用时调用：可能是登录完成后的重定向，也可能是用户自己关掉了网页。
 * 调用方根据登录有没有收到回调来区分这两种情况。
 */
@Composable
expect fun rememberAuthBrowser(onReturn: () -> Unit): AuthBrowser
