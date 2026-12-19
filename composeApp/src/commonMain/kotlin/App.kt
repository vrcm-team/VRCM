package io.github.vrcmteam.vrcm

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.navigation3.scene.Scene
import io.github.vrcmteam.vrcm.core.shared.SharedFlowCentre
import io.github.vrcmteam.vrcm.core.telemetry.Telemetry
import io.github.vrcmteam.vrcm.core.telemetry.TelemetryContext
import io.github.vrcmteam.vrcm.presentation.animations.AuthAnimeToHomeTransition
import io.github.vrcmteam.vrcm.presentation.animations.HomeToAuthAnimeTransition
import io.github.vrcmteam.vrcm.presentation.animations.fadeScreenTransition
import io.github.vrcmteam.vrcm.presentation.animations.slideScreenTransition
import io.github.vrcmteam.vrcm.presentation.animations.SlideOrientation
import io.github.vrcmteam.vrcm.presentation.compoments.SharedTransitionDialog
import io.github.vrcmteam.vrcm.presentation.compoments.SharedTransitionScreen
import io.github.vrcmteam.vrcm.presentation.compoments.SnackBarToastBox
import io.github.vrcmteam.vrcm.presentation.compoments.FreeStoreAndBundlePrompt
import io.github.vrcmteam.vrcm.presentation.compoments.OfficialLinkPrompt
import io.github.vrcmteam.vrcm.presentation.compoments.NotificationLaunchHandler
import io.github.vrcmteam.vrcm.presentation.designsystem.AppOverlayHost
import io.github.vrcmteam.vrcm.presentation.designsystem.AppTheme
import io.github.vrcmteam.vrcm.presentation.designsystem.LocalAppOverlayBackHandler
import io.github.vrcmteam.vrcm.presentation.extensions.isTransitioning
import io.github.vrcmteam.vrcm.presentation.extensions.isTransitioningFromTo
import io.github.vrcmteam.vrcm.presentation.extensions.isTransitioningOn
import io.github.vrcmteam.vrcm.presentation.navigation.BackNavigationPolicy
import io.github.vrcmteam.vrcm.presentation.navigation.AppNavigator
import io.github.vrcmteam.vrcm.presentation.navigation.AppRoute
import io.github.vrcmteam.vrcm.presentation.navigation.HandleBackNavigation
import io.github.vrcmteam.vrcm.presentation.navigation.LocalBackNavigationPolicy
import io.github.vrcmteam.vrcm.presentation.navigation.LocalNavigator
import io.github.vrcmteam.vrcm.presentation.navigation.rememberAppNavigator
import io.github.vrcmteam.vrcm.presentation.navigation.telemetryScreenName
import io.github.vrcmteam.vrcm.presentation.adaptive.LocalAppContentSize
import io.github.vrcmteam.vrcm.presentation.adaptive.LocalAppWindowWidthClass
import io.github.vrcmteam.vrcm.presentation.adaptive.LocalWindowControlsTopInset
import io.github.vrcmteam.vrcm.presentation.adaptive.appWindowWidthClass
import io.github.vrcmteam.vrcm.presentation.screens.auth.AuthAnimeScreen
import io.github.vrcmteam.vrcm.presentation.screens.auth.AccountLoginScreen
import io.github.vrcmteam.vrcm.presentation.screens.auth.AuthScreen
import io.github.vrcmteam.vrcm.presentation.screens.auth.StartupAnimeScreen
import io.github.vrcmteam.vrcm.presentation.screens.auth.VersionDialog
import io.github.vrcmteam.vrcm.presentation.screens.gallery.GalleryScreen
import io.github.vrcmteam.vrcm.presentation.screens.group.GroupProfileScreen
import io.github.vrcmteam.vrcm.presentation.screens.home.HomeScreen
import io.github.vrcmteam.vrcm.presentation.screens.home.drawer.PersonalDrawerDecorationHost
import io.github.vrcmteam.vrcm.presentation.screens.meetup.MeetupCardDisplayRoute
import io.github.vrcmteam.vrcm.presentation.screens.meetup.MeetupCardEditorRoute
import io.github.vrcmteam.vrcm.presentation.screens.user.UserProfileScreen
import io.github.vrcmteam.vrcm.presentation.screens.world.WorldProfileScreen
import io.github.vrcmteam.vrcm.presentation.screens.home.pager.FriendLocationPagerModel
import io.github.vrcmteam.vrcm.presentation.settings.LocalSettingsState
import io.github.vrcmteam.vrcm.presentation.settings.SettingsProvider
import io.github.vrcmteam.vrcm.network.websocket.WebSocketApi
import io.github.vrcmteam.vrcm.presentation.screens.avatar.AvatarProfileScreen
import io.github.vrcmteam.vrcm.presentation.screens.user.CardListDetailScreen
import io.github.vrcmteam.vrcm.presentation.screens.user.MutualFriendsScreen
import io.github.vrcmteam.vrcm.service.FriendActivityService
import io.github.vrcmteam.vrcm.presentation.screens.scan.ScanLaunchHandler
import io.github.vrcmteam.vrcm.presentation.screens.search.GlobalSearchScreen
import io.github.vrcmteam.vrcm.service.ScanLaunchInbox
import io.github.vrcmteam.vrcm.service.OfficialLinkInbox
import io.github.vrcmteam.vrcm.service.NotificationLaunchInbox
import org.koin.compose.KoinContext
import org.koin.compose.koinInject

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun App(
    windowChrome: @Composable () -> Unit = {},
    officialLinkInbox: OfficialLinkInbox? = null,
    notificationLaunchInbox: NotificationLaunchInbox? = null,
    scanLaunchInbox: ScanLaunchInbox? = null,
    windowControlsTopInset: Dp = 0.dp,
) {
    val activeScanLaunchInbox = remember(scanLaunchInbox) { scanLaunchInbox ?: ScanLaunchInbox() }
    val backNavigationPolicy = remember { BackNavigationPolicy() }
    val navigator = rememberAppNavigator(StartupAnimeScreen)
    val activeOfficialLinkInbox = remember(officialLinkInbox) {
        officialLinkInbox ?: OfficialLinkInbox()
    }
    val activeNotificationLaunchInbox = remember(notificationLaunchInbox) {
        notificationLaunchInbox ?: NotificationLaunchInbox()
    }
    KoinContext {
        val webSocketApi = koinInject<WebSocketApi>()
        val friendLocationPagerModel = koinInject<FriendLocationPagerModel>()
        val friendActivityService = koinInject<FriendActivityService>()
        val platform = koinInject<AppPlatform>()
        val telemetry = koinInject<Telemetry>()
        // 只在栈顶页面类型变化时上报；同一类型换参数（例如从一个用户页跳到另一个用户页）不重复计数
        val currentScreenName = navigator.lastItem.telemetryScreenName
        LaunchedEffect(currentScreenName) {
            telemetry.logScreen(currentScreenName)
        }
        SettingsProvider {
            // 设置是使用统计开关的唯一来源：启动时和每次修改后同步给 Firebase
            val usageAnalyticsEnabled = LocalSettingsState.current.value.usageAnalyticsEnabled
            LaunchedEffect(usageAnalyticsEnabled) {
                telemetry.setUsageAnalyticsEnabled(usageAnalyticsEnabled)
            }
            TelemetryContextSync(telemetry, platform)
            val backgroundMonitoringEnabled = rememberUpdatedState(
                LocalSettingsState.current.value.backgroundFriendMonitoringEnabled
            )
            LaunchedEffect(friendActivityService) {
                friendActivityService.onAppResumed()
            }
            LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
                friendLocationPagerModel.onBackground()
                webSocketApi.onBackground(backgroundMonitoringEnabled.value)
                friendActivityService.onAppStopped()
            }
            LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
                friendActivityService.onAppResumed()
                webSocketApi.onForeground()
                friendLocationPagerModel.onForeground()
                if (backgroundMonitoringEnabled.value &&
                    SharedFlowCentre.currentSession.value != null
                ) {
                    platform.resetBackgroundFriendMonitoringTimer()
                }
            }
            Column(Modifier.fillMaxSize()) {
                windowChrome()
                BoxWithConstraints(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                ) {
                    val windowWidthClass = appWindowWidthClass(maxWidth)
                    CompositionLocalProvider(
                        LocalBackNavigationPolicy provides backNavigationPolicy,
                        LocalNavigator provides navigator,
                        LocalAppWindowWidthClass provides windowWidthClass,
                        LocalAppContentSize provides DpSize(maxWidth, maxHeight),
                        LocalWindowControlsTopInset provides windowControlsTopInset,
                    ) {
                        SnackBarToastBox(
                            Modifier
                                .systemBarsPadding()
                                .padding(vertical = 76.dp, horizontal = 12.dp)
                        ) {
                            // sheet 等整屏模态叠在页面之上、toast 之下；返回键先交给最上面的覆盖层
                            CompositionLocalProvider(LocalAppOverlayBackHandler provides OverlayBackHandler) {
                                AppOverlayHost {
                                    VersionDialog()
                                    ScanLaunchHandler(activeScanLaunchInbox, activeOfficialLinkInbox) { scanning ->
                                        OfficialLinkPrompt(navigator, activeOfficialLinkInbox, suppressClipboardInspection = scanning) {
                                            NotificationLaunchHandler(navigator, activeNotificationLaunchInbox)
                                            FreeStoreAndBundlePrompt(navigator, suppressPrompt = scanning)
                                            PersonalDrawerDecorationHost(homeInBackStack = HomeScreen in navigator.items) {
                                                SharedTransitionScreen(
                                                    navigator = navigator,
                                                    transitionSpec = { selectTransition(isPop = false) },
                                                    popTransitionSpec = { selectTransition(isPop = true) },
                                                ) { screen ->
                                                    val controlsTopInset = LocalWindowControlsTopInset.current
                                                    val windowControlsClearance = when (screen) {
                                                        HomeScreen, GlobalSearchScreen, AuthScreen, StartupAnimeScreen,
                                                        is AuthAnimeScreen, is AccountLoginScreen -> Modifier
                                                        else -> if (controlsTopInset > 0.dp) {
                                                            Modifier.background(AppTheme.colors.groupedBackground)
                                                                .padding(top = controlsTopInset)
                                                        } else {
                                                            Modifier
                                                        }
                                                    }
                                                    SharedTransitionDialog(
                                                        modifier = windowControlsClearance,
                                                        key = screen.key,
                                                    ) {
                                                        screen.Content()
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** 把分发渠道、界面语言、登录状态等上下文同步给遥测，之后的统计和崩溃报告都会带上；变化时重新设置。 */
@Composable
private fun TelemetryContextSync(telemetry: Telemetry, platform: AppPlatform) {
    val settings = LocalSettingsState.current.value
    val loggedIn = SharedFlowCentre.currentSession.collectAsState().value != null
    LaunchedEffect(platform) {
        val channel = when (platform.updateSource) {
            AppUpdateSource.GitHub -> "github"
            is AppUpdateSource.GooglePlay -> "google_play"
            is AppUpdateSource.AppStore -> "app_store"
            null -> return@LaunchedEffect
        }
        telemetry.setContext(TelemetryContext.DISTRIBUTION_CHANNEL, channel)
    }
    LaunchedEffect(settings.languageTag) {
        telemetry.setContext(TelemetryContext.APP_LANGUAGE, settings.languageTag.tag)
    }
    LaunchedEffect(settings.backgroundFriendMonitoringEnabled) {
        telemetry.setContext(TelemetryContext.BACKGROUND_MONITORING, settings.backgroundFriendMonitoringEnabled.toString())
    }
    LaunchedEffect(loggedIn) {
        telemetry.setContext(TelemetryContext.LOGGED_IN, loggedIn.toString())
    }
}

private val OverlayBackHandler: @Composable (Boolean, () -> Unit) -> Unit = { enabled, onBack ->
    HandleBackNavigation(enabled, onBack)
}

fun AnimatedContentTransitionScope<Scene<AppRoute>>.selectTransition(isPop: Boolean): ContentTransform =
    when {
        isTransitioningOn<HomeScreen, UserProfileScreen>() -> slideScreenTransition(isPop)
        isTransitioningOn<HomeScreen, WorldProfileScreen>() -> slideScreenTransition(isPop)
        isTransitioningOn<HomeScreen, GroupProfileScreen>() -> slideScreenTransition(isPop)
        isTransitioningOn<HomeScreen, AvatarProfileScreen>() -> slideScreenTransition(isPop)
        // 首页头像与整张铭牌是同一个共享元素，主体运动由它承担，屏幕只淡入淡出。
        isTransitioningOn<HomeScreen, MeetupCardDisplayRoute>() -> fadeScreenTransition()
        isTransitioningOn<HomeScreen, MeetupCardEditorRoute>() -> fadeScreenTransition()
        isTransitioningOn<MeetupCardDisplayRoute, MeetupCardEditorRoute>() -> fadeScreenTransition()
        isTransitioningOn<MutualFriendsScreen, UserProfileScreen>() -> slideScreenTransition(isPop)
        isTransitioningOn<CardListDetailScreen, WorldProfileScreen>() -> slideScreenTransition(isPop)
        isTransitioningOn<CardListDetailScreen, AvatarProfileScreen>() -> slideScreenTransition(isPop)
        isTransitioningOn<UserProfileScreen, GroupProfileScreen>() -> slideScreenTransition(isPop)
        isTransitioningOn<UserProfileScreen, WorldProfileScreen>() -> slideScreenTransition(isPop)
        isTransitioningOn<UserProfileScreen, UserProfileScreen>() -> slideScreenTransition(isPop)
        isTransitioningOn<UserProfileScreen, GalleryScreen>() -> slideScreenTransition(isPop, SlideOrientation.Horizontal)
        isTransitioningFromTo<HomeScreen, AuthAnimeScreen>() -> HomeToAuthAnimeTransition
        isTransitioningFromTo<AuthAnimeScreen, HomeScreen>() -> AuthAnimeToHomeTransition
        isTransitioning<StartupAnimeScreen>() -> ContentTransform(EnterTransition.None, ExitTransition.None)
        isTransitioning<AuthAnimeScreen>() -> ContentTransform(EnterTransition.None, ExitTransition.None)
        else -> slideScreenTransition(isPop, SlideOrientation.Horizontal)
    }
