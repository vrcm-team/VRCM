package io.github.vrcmteam.vrcm.presentation.screens.home.drawer

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import io.github.vrcmteam.vrcm.presentation.screens.meetup.animation.DecorationVisual
import io.github.vrcmteam.vrcm.presentation.screens.meetup.animation.rememberDecorationVisualState
import io.github.vrcmteam.vrcm.presentation.settings.LocalSettingsState
import io.github.vrcmteam.vrcm.service.AuthService
import io.github.vrcmteam.vrcm.service.meetup.DecorationResolver
import io.github.vrcmteam.vrcm.service.meetup.ResolvedDecoration
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import org.koin.compose.koinInject
import org.koin.core.logger.Logger

internal val LocalPersonalDrawerDecorations = compositionLocalOf<PersonalDrawerDecorations?> { null }

internal class PersonalDrawerDecorations(
    val userId: String,
    val profileEffect: State<DecorationVisual?>,
    val iconFrame: State<DecorationVisual?>,
    val visibleDrawers: MutableIntState,
)

/** 紧凑布局切到详情时首页会离开组合，在 NavDisplay 外保留播放器和最后一帧供返回动画使用。 */
@Composable
internal fun PersonalDrawerDecorationHost(homeInBackStack: Boolean, content: @Composable () -> Unit) {
    val decorations = if (homeInBackStack) {
        val user by koinInject<AuthService>().currentUserState.collectAsState()
        user?.let { account ->
            val settings = LocalSettingsState.current.value
            key(account.id) {
                val visibleDrawers = remember { mutableIntStateOf(0) }
                val profileEffectId = account.profileEffect?.trim().orEmpty()
                    .takeIf { settings.drawerProfileEffectEnabled && it.isNotEmpty() }
                val iconFrameId = account.iconFrame?.trim().orEmpty()
                    .takeIf { settings.drawerIconFrameEnabled && it.isNotEmpty() }
                val resolved = rememberDrawerDecorationAssets(listOfNotNull(profileEffectId, iconFrameId).distinct())
                val playing = visibleDrawers.intValue > 0
                val profileEffect = rememberDecorationVisualState(resolved[profileEffectId], playing = playing)
                val iconFrame = rememberDecorationVisualState(resolved[iconFrameId], playing = playing)
                remember(profileEffect, iconFrame) {
                    PersonalDrawerDecorations(account.id, profileEffect, iconFrame, visibleDrawers)
                }
            }
        }
    } else {
        null
    }
    CompositionLocalProvider(LocalPersonalDrawerDecorations provides decorations, content = content)
}

@Composable
private fun rememberDrawerDecorationAssets(templateIds: List<String>): Map<String, ResolvedDecoration> {
    val resolver = koinInject<DecorationResolver>()
    val logger = koinInject<Logger>()
    var resolved by remember { mutableStateOf(emptyMap<String, ResolvedDecoration>()) }
    LaunchedEffect(templateIds) {
        resolved = resolved.filterKeys { it in templateIds }
        if (templateIds.isEmpty()) return@LaunchedEffect
        try {
            resolved = resolved + withContext(Dispatchers.IO) { resolver.restoreCached(templateIds) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            logger.error("Drawer decoration cache: $error")
        }
        try {
            resolved = withContext(Dispatchers.IO) { resolver.refresh(templateIds) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            logger.error("Drawer decoration refresh: $error")
        }
    }
    return resolved
}
