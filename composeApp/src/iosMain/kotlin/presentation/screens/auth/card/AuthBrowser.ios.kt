package io.github.vrcmteam.vrcm.presentation.screens.auth.card

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import platform.Foundation.NSURL
import platform.SafariServices.SFSafariViewController
import platform.SafariServices.SFSafariViewControllerDelegateProtocol
import platform.UIKit.UIAdaptivePresentationControllerDelegateProtocol
import platform.UIKit.UIApplication
import platform.UIKit.UIDevice
import platform.UIKit.UIModalPresentationPageSheet
import platform.UIKit.UIPresentationController
import platform.UIKit.UISheetPresentationControllerDetent
import platform.UIKit.UIViewController
import platform.UIKit.presentationController
import platform.UIKit.sheetPresentationController
import platform.darwin.NSObject

@Composable
actual fun rememberAuthBrowser(onReturn: () -> Unit): AuthBrowser {
    val currentOnReturn by rememberUpdatedState(onReturn)
    return remember { SafariSheetBrowser { currentOnReturn() } }
}

/**
 * 用 SFSafariViewController 从底部以半屏弹出登录页。应用一直在前台，本机回调服务随时能收到结果，
 * 所以不需要重定向回应用（[returnUrl] 为 null）：结果到达后由调用方 [close] 收起弹窗。
 * 用户点"完成"或把弹窗拖下去时调用 onReturn；应用自己收起时不调用。
 */
private class SafariSheetBrowser(private val onReturn: () -> Unit) : AuthBrowser {
    override val returnUrl: String? = null

    private var controller: SFSafariViewController? = null

    private val dismissObserver = DismissObserver { dismissed ->
        if (controller === dismissed) {
            controller = null
            onReturn()
        }
    }

    override fun open(url: String) {
        val target = NSURL.URLWithString(url) ?: return
        val presenter = topViewController() ?: return
        close()
        val safari = SFSafariViewController(uRL = target)
        safari.delegate = dismissObserver
        safari.modalPresentationStyle = UIModalPresentationPageSheet
        safari.sheetPresentationController?.apply {
            detents = sheetDetents()
            prefersGrabberVisible = true
        }
        controller = safari
        presenter.presentViewController(safari, animated = true, completion = null)
        // 系统在呈现时才创建 presentationController，所以在 present 之后设置下拉关闭的回调。
        safari.presentationController?.delegate = dismissObserver
    }

    override fun close() {
        val current = controller ?: return
        controller = null
        current.dismissViewControllerAnimated(true, completion = null)
    }

    /** iOS 16 起使用约 3/4 屏高的自定义高度，给登录页和键盘留出空间；iOS 15 只有半屏和全屏两档。 */
    private fun sheetDetents(): List<UISheetPresentationControllerDetent> {
        val major = UIDevice.currentDevice.systemVersion.substringBefore('.').toIntOrNull() ?: 0
        val initial = if (major >= 16) {
            UISheetPresentationControllerDetent.customDetentWithIdentifier(null) { context ->
                (context?.maximumDetentValue ?: 0.0) * SHEET_HEIGHT_FRACTION
            }
        } else {
            UISheetPresentationControllerDetent.mediumDetent()
        }
        return listOf(initial, UISheetPresentationControllerDetent.largeDetent())
    }

    private fun topViewController(): UIViewController? {
        var top = UIApplication.sharedApplication.keyWindow?.rootViewController ?: return null
        while (true) top = top.presentedViewController ?: return top
    }

    private companion object {
        const val SHEET_HEIGHT_FRACTION = 0.75
    }
}

/** 用户点"完成"或下拉关闭弹窗时，把被关闭的 SFSafariViewController 交给 [onDismiss]。 */
private class DismissObserver(
    private val onDismiss: (UIViewController) -> Unit,
) : NSObject(), SFSafariViewControllerDelegateProtocol, UIAdaptivePresentationControllerDelegateProtocol {
    override fun safariViewControllerDidFinish(controller: SFSafariViewController) = onDismiss(controller)

    override fun presentationControllerDidDismiss(presentationController: UIPresentationController) =
        onDismiss(presentationController.presentedViewController)
}
