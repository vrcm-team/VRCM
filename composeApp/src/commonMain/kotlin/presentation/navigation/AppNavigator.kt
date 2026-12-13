package io.github.vrcmteam.vrcm.presentation.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.material3.adaptive.layout.ThreePaneScaffoldScope
import androidx.compose.material3.adaptive.ExperimentalMaterial3AdaptiveApi
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.rememberNavBackStack

interface AppRoute : NavKey {
    val key: String
        get() = "${this::class.qualifiedName}:${hashCode()}"

    @Composable
    fun Content()
}

interface AppListRoute : AppRoute {
    /** 宽屏分栏时列表栏至少要多宽：按窗口比例分到的不够时用它（例如列表栏里还常驻着导航）。 */
    val minListPaneWidth: Dp get() = 0.dp
}

interface AppDetailRoute : AppRoute

enum class AppRoutePane {
    List,
    Detail,
    FullWindow,
}

val AppRoute.pane: AppRoutePane
    get() = when (this) {
        is AppListRoute -> AppRoutePane.List
        is AppDetailRoute -> AppRoutePane.Detail
        else -> AppRoutePane.FullWindow
    }

private const val AppListDetailSceneKey = "vrcm:list-detail"

@OptIn(ExperimentalMaterial3AdaptiveApi::class)
internal fun AppRoute.adaptivePaneMetadata(
    detailPlaceholder: @Composable ThreePaneScaffoldScope.() -> Unit = {},
): Map<String, Any> = when (pane) {
    AppRoutePane.List -> AppListDetailSceneStrategy.listPane(
        sceneKey = AppListDetailSceneKey,
        detailPlaceholder = detailPlaceholder,
        minWidth = (this as AppListRoute).minListPaneWidth,
    )
    AppRoutePane.Detail -> AppListDetailSceneStrategy.detailPane(AppListDetailSceneKey)
    AppRoutePane.FullWindow -> emptyMap()
}

val LocalNavigator = staticCompositionLocalOf<AppNavigator?> { null }

val <T> ProvidableCompositionLocal<T?>.currentOrThrow: T
    @Composable get() = current ?: error("CompositionLocal is null")

@Stable
class AppNavigator internal constructor(
    internal val backStack: MutableList<AppRoute>,
    private val paneRoute: AppRoute? = null,
) {
    val items: List<AppRoute>
        get() = backStack

    val lastItem: AppRoute
        get() = backStack.last()

    val size: Int
        get() = backStack.size

    val canPop: Boolean
        get() = returnIndex > 0

    private val returnIndex: Int
        get() {
            val route = paneRoute ?: return backStack.lastIndex
            for (index in backStack.indices.reversed()) {
                val entry = backStack[index]
                if (entry.pane == AppRoutePane.FullWindow) break
                if (entry.pane == route.pane) return if (entry == route) index else -1
            }
            return -1
        }

    /** Scope page-level return actions to one pane while sharing navigation history. */
    internal fun forPane(route: AppRoute): AppNavigator = AppNavigator(backStack, route)

    infix fun push(route: AppRoute) {
        if (backStack.lastOrNull() == route) return
        backStack += route
    }

    fun pop(): Boolean {
        val index = returnIndex
        if (index <= 0) return false
        backStack.removeAt(index)
        return true
    }

    /** 异步操作完成时，仅关闭当前栏仍在展示的目标页面。 */
    internal fun popIfCurrent(route: AppRoute): Boolean =
        backStack.getOrNull(returnIndex) == route && pop()

    infix fun replace(route: AppRoute) {
        val index = returnIndex
        if (index >= 0) backStack[index] = route
    }

    infix fun replaceAll(route: AppRoute) {
        backStack.clear()
        backStack += route
    }
}

@Composable
fun rememberAppNavigator(initialRoute: AppRoute): AppNavigator {
    val navBackStack = rememberNavBackStack(appSavedStateConfiguration, initialRoute)
    @Suppress("UNCHECKED_CAST")
    val appBackStack = navBackStack as MutableList<AppRoute>
    return remember(navBackStack) { AppNavigator(appBackStack) }
}
