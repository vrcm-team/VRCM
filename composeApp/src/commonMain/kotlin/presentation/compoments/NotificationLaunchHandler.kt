package io.github.vrcmteam.vrcm.presentation.compoments

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import io.github.vrcmteam.vrcm.core.telemetry.Telemetry
import io.github.vrcmteam.vrcm.presentation.navigation.AppNavigator
import io.github.vrcmteam.vrcm.presentation.screens.home.HomeScreen
import io.github.vrcmteam.vrcm.presentation.screens.notification.NotificationScreen
import io.github.vrcmteam.vrcm.presentation.screens.user.UserProfileScreen
import io.github.vrcmteam.vrcm.presentation.screens.user.data.UserProfileVo
import io.github.vrcmteam.vrcm.service.NotificationLaunchDestination
import io.github.vrcmteam.vrcm.service.NotificationLaunchInbox
import io.github.vrcmteam.vrcm.service.DEEP_LINK_OPEN_EVENT
import io.github.vrcmteam.vrcm.service.notificationOpenParams
import org.koin.compose.koinInject

@Composable
internal fun NotificationLaunchHandler(
    navigator: AppNavigator,
    inbox: NotificationLaunchInbox,
) {
    val request by inbox.pendingRequest.collectAsState()
    val isAuthenticated = navigator.items.any { it is HomeScreen }
    val telemetry = koinInject<Telemetry>()

    LaunchedEffect(request?.requestId, isAuthenticated) {
        val pending = request ?: return@LaunchedEffect
        if (!isAuthenticated) return@LaunchedEffect
        val route = when (pending.destination) {
            NotificationLaunchDestination.UserProfile ->
                UserProfileScreen(UserProfileVo(id = pending.targetId))
            NotificationLaunchDestination.NotificationCenter ->
                NotificationScreen(targetNotificationId = pending.targetId)
        }
        if (navigator.lastItem is NotificationScreen && route is NotificationScreen) {
            navigator replace route
        } else {
            navigator push route
        }
        telemetry.logEvent(DEEP_LINK_OPEN_EVENT, notificationOpenParams(pending.destination))
        inbox.consume(pending)
    }
}
