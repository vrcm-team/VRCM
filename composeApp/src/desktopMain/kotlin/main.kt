package io.github.vrcmteam.vrcm

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import io.github.vrcmteam.vrcm.core.shared.AppConst.APP_NAME
import io.github.vrcmteam.vrcm.core.shared.SharedFlowCentre
import io.github.vrcmteam.vrcm.di.commonModules
import io.github.vrcmteam.vrcm.di.modules.platformModule
import io.github.vrcmteam.vrcm.presentation.compoments.DesktopWindowTitleBar
import io.github.vrcmteam.vrcm.presentation.compoments.InstallMacUnifiedToolbar
import io.github.vrcmteam.vrcm.presentation.compoments.LocalizeMacApplicationMenu
import io.github.vrcmteam.vrcm.presentation.designsystem.AppText
import org.jetbrains.compose.resources.painterResource
import org.koin.core.context.startKoin
import vrcm.composeapp.generated.resources.Res
import vrcm.composeapp.generated.resources.logo
import java.awt.Dimension

fun main() = run {
    startKoin {
        printLogger()
        modules(commonModules + platformModule)
    }
    application {
        val usesNativeWindowDecorations = System.getProperty("os.name").startsWith("Mac", ignoreCase = true)
        val windowState = rememberWindowState(
            width = 1100.dp,
            height = 760.dp,
            position = WindowPosition.Aligned(Alignment.Center)
        )
        Window(
            state = windowState,
            onCloseRequest = ::exitApplication,
            title = APP_NAME,
            // macOS 会把 AWT 窗口图标当作最小化图像，留空才能显示实时窗口缩略图。
            icon = if (usesNativeWindowDecorations) null else painterResource(Res.drawable.logo),
            undecorated = !usesNativeWindowDecorations,
            onKeyEvent = { event ->
                // 鼠标没法下拉刷新：刷新快捷键交给当前显示着的列表
                event.isRefreshShortcut() && SharedFlowCentre.refreshRequest.tryEmit(Unit)
            },
        ) {
            val showsMacWindowControls =
                usesNativeWindowDecorations && windowState.placement != WindowPlacement.Fullscreen
            SideEffect {
                window.minimumSize = Dimension(760, 560)
                if (usesNativeWindowDecorations) {
                    window.rootPane.putClientProperty("apple.awt.fullWindowContent", true)
                    window.rootPane.putClientProperty("apple.awt.transparentTitleBar", true)
                    window.rootPane.putClientProperty("apple.awt.windowTitleVisible", false)
                }
            }
            if (usesNativeWindowDecorations) {
                InstallMacUnifiedToolbar(window)
            }
//            AppDesktopPreview()
            App(
                windowChrome = {
                    if (usesNativeWindowDecorations) {
                        LocalizeMacApplicationMenu()
                    } else {
                        DesktopWindowTitleBar(
                            windowState = windowState,
                            onCloseRequest = ::exitApplication,
                        )
                    }
                },
                // 为抽屉和无导航轨的页面预留原生窗口按钮的空间。
                windowControlsTopInset = if (showsMacWindowControls) 48.dp else 0.dp,
            )
        }
    }
}

/** F5，或 Ctrl+R（Windows / Linux）、⌘R（macOS）。 */
private fun KeyEvent.isRefreshShortcut(): Boolean =
    type == KeyEventType.KeyDown && (key == Key.F5 || (key == Key.R && (isCtrlPressed || isMetaPressed)))

@Composable
fun AppDesktopPreview() {
    ScaleOnScrollList()
}

@Composable
fun ScaleOnScrollList() {
    val scrollState = rememberLazyListState()
    val layoutInfo by remember { derivedStateOf { scrollState.layoutInfo}}

    LazyColumn(
        state = scrollState,
        modifier = Modifier.fillMaxSize()
    ) {
        items(100) { index ->
            val visibleItemInfo by remember { derivedStateOf {
                layoutInfo.visibleItemsInfo.find { it.index == index }
            } }

            // 计算缩放比例
            val scale by animateFloatAsState(
                targetValue = visibleItemInfo?.let {
                    val itemBottom = it.offset + it.size
                    val viewportBottom = layoutInfo.viewportEndOffset
                    val distanceFromBottom = viewportBottom - itemBottom

                    when {
                        // 元素完全在视口下方
                        distanceFromBottom < -it.size -> 0.7f
                        // 元素开始进入视口
                        distanceFromBottom < 0 -> 0.7f + 0.3f * (1 - distanceFromBottom / -it.size.toFloat())
                        // 元素完全可见
                        else -> 1f
                    }
                } ?: 0.7f,  // 不可见元素保持最小缩放
                animationSpec = tween(300)
            )

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(100.dp)
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                    }
                    .background(Color.LightGray)
                    .padding(8.dp)
            ) {
                AppText("Item $index", fontSize = 18.sp)
            }
        }
    }
}

