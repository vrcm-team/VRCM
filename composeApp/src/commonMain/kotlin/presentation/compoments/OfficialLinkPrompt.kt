package io.github.vrcmteam.vrcm.presentation.compoments

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import io.github.vrcmteam.vrcm.core.telemetry.Telemetry
import io.github.vrcmteam.vrcm.getAppPlatform
import io.github.vrcmteam.vrcm.presentation.designsystem.AppActivityIndicator
import io.github.vrcmteam.vrcm.presentation.designsystem.AppAlert
import io.github.vrcmteam.vrcm.presentation.designsystem.AppButton
import io.github.vrcmteam.vrcm.presentation.designsystem.AppButtonStyle
import io.github.vrcmteam.vrcm.presentation.designsystem.AppIcon
import io.github.vrcmteam.vrcm.presentation.designsystem.AppText
import io.github.vrcmteam.vrcm.presentation.designsystem.AppTheme
import io.github.vrcmteam.vrcm.presentation.extensions.clipboardChangeToken
import io.github.vrcmteam.vrcm.presentation.navigation.AppNavigator
import io.github.vrcmteam.vrcm.presentation.screens.avatar.AvatarProfileScreen
import io.github.vrcmteam.vrcm.presentation.screens.avatar.data.AvatarProfileVo
import io.github.vrcmteam.vrcm.presentation.screens.group.GroupProfileScreen
import io.github.vrcmteam.vrcm.presentation.screens.group.data.GroupProfileVo
import io.github.vrcmteam.vrcm.presentation.screens.home.HomeScreen
import io.github.vrcmteam.vrcm.presentation.screens.user.UserProfileScreen
import io.github.vrcmteam.vrcm.presentation.screens.user.data.UserProfileVo
import io.github.vrcmteam.vrcm.presentation.screens.world.WorldProfileScreen
import io.github.vrcmteam.vrcm.presentation.screens.world.data.WorldProfileVo
import io.github.vrcmteam.vrcm.presentation.settings.locale.LocaleStrings
import io.github.vrcmteam.vrcm.presentation.settings.locale.strings
import io.github.vrcmteam.vrcm.presentation.settings.LocalSettingsState
import io.github.vrcmteam.vrcm.presentation.supports.AppIcons
import io.github.vrcmteam.vrcm.service.DEEP_LINK_OPEN_EVENT
import io.github.vrcmteam.vrcm.service.OfficialLinkContent
import io.github.vrcmteam.vrcm.service.OfficialLinkInbox
import io.github.vrcmteam.vrcm.service.OfficialLinkRequest
import io.github.vrcmteam.vrcm.service.OfficialLinkService
import io.github.vrcmteam.vrcm.service.OfficialLinkTarget
import io.github.vrcmteam.vrcm.service.OfficialLinkType
import io.github.vrcmteam.vrcm.service.officialLinkOpenParams
import io.github.vrcmteam.vrcm.storage.SettingsDao
import org.koin.compose.koinInject

internal val LocalOfficialLinkInspectionMarker = staticCompositionLocalOf<(String) -> Unit> { {} }

@Composable
internal fun OfficialLinkPrompt(
    navigator: AppNavigator,
    inbox: OfficialLinkInbox,
    suppressClipboardInspection: Boolean = false,
    content: @Composable () -> Unit,
) {
    val clipboard = LocalClipboardManager.current
    val platform = getAppPlatform()
    val service: OfficialLinkService = koinInject()
    val settingsDao: SettingsDao = koinInject()
    val locale = strings
    val incomingRequest by inbox.pendingRequest.collectAsState()
    var foregroundGeneration by remember { mutableIntStateOf(0) }
    val clipboardInspectionGate = remember { OfficialLinkClipboardInspectionGate() }
    val clipboardChangeTracker = remember(settingsDao) { ClipboardChangeTracker(settingsDao) }
    val isAuthenticated = navigator.items.any { it is HomeScreen }
    val controller = rememberOfficialLinkPromptController(service, navigator, inbox)
    val markClipboardInspected = remember(controller) { controller::markClipboardInspected }
    val promptState by controller.state.collectAsState()
    val clipboardReadingEnabled = LocalSettingsState.current.value.clipboardReadingEnabled

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        foregroundGeneration++
    }

    SideEffect {
        controller.updateAuthentication(isAuthenticated)
        if (suppressClipboardInspection) controller.pause()
    }

    LaunchedEffect(
        controller,
        foregroundGeneration,
        isAuthenticated,
        incomingRequest?.id,
        clipboardReadingEnabled,
        suppressClipboardInspection,
    ) {
        if (
            !clipboardInspectionGate.shouldInspect(
                foregroundGeneration = foregroundGeneration,
                isAuthenticated = isAuthenticated,
                hasExternalRequest = incomingRequest != null || suppressClipboardInspection,
                clipboardReadingEnabled = clipboardReadingEnabled,
            )
        ) {
            return@LaunchedEffect
        }
        val changeToken = platform.clipboardChangeToken()
        if (!clipboardChangeTracker.shouldRead(changeToken)) return@LaunchedEffect
        val clipboardText = runCatching { clipboard.getText()?.text }.getOrNull()
        // 读过就记下：用户在系统提示里选了"不允许"，这份内容也算问过了，不再重复询问
        clipboardChangeTracker.markRead(changeToken)
        if (clipboardText != null) controller.inspectClipboard(clipboardText)
    }

    LaunchedEffect(controller, incomingRequest?.id, isAuthenticated, suppressClipboardInspection) {
        val request = incomingRequest ?: return@LaunchedEffect
        if (!isAuthenticated || suppressClipboardInspection) return@LaunchedEffect
        controller.openExternal(request)
    }

    CompositionLocalProvider(
        LocalOfficialLinkInspectionMarker provides markClipboardInspected,
        content = content,
    )

    when (val state = if (suppressClipboardInspection) OfficialLinkPromptState.Idle else promptState) {
        OfficialLinkPromptState.Idle -> Unit
        is OfficialLinkPromptState.ClipboardConfirmation -> ClipboardConfirmationDialog(
            targetType = state.operation.target.type,
            locale = locale,
            onConfirm = controller::confirmClipboard,
            onDismiss = controller::dismiss,
        )
        is OfficialLinkPromptState.Resolving -> ResolvingOfficialLinkDialog(locale)
        is OfficialLinkPromptState.Failure -> OfficialLinkFailureDialog(
            retryAvailable = state.operation != null,
            locale = locale,
            onRetry = controller::retry,
            onDismiss = controller::dismiss,
        )
    }
}

/** Prevents an external link and a clipboard link from being handled in the same foreground event. */
internal class OfficialLinkClipboardInspectionGate {
    private var handledForegroundGeneration = 0
    private var wasClipboardReadingEnabled = false

    fun shouldInspect(
        foregroundGeneration: Int,
        isAuthenticated: Boolean,
        hasExternalRequest: Boolean,
        clipboardReadingEnabled: Boolean,
    ): Boolean {
        val wasJustEnabled = clipboardReadingEnabled && !wasClipboardReadingEnabled
        wasClipboardReadingEnabled = clipboardReadingEnabled
        if (!clipboardReadingEnabled) return false
        if (hasExternalRequest) {
            handledForegroundGeneration = foregroundGeneration
            return false
        }
        if (
            foregroundGeneration == 0 ||
            !isAuthenticated ||
            (!wasJustEnabled && handledForegroundGeneration == foregroundGeneration)
        ) {
            return false
        }

        handledForegroundGeneration = foregroundGeneration
        return true
    }
}

/**
 * 剪贴板只在内容变化后才读：平台的变化标记和上次真正读取时记下的一样，就说明还是那份内容。
 * iOS 读取其他 App 复制的内容会弹"允许粘贴"，这样同一份内容最多问一次，重启 App 也不再问。
 * 平台给不出标记（null，如桌面）时照常读取，同一个链接由 [OfficialLinkPromptController] 去重。
 */
internal class ClipboardChangeTracker(private val settingsDao: SettingsDao) {
    fun shouldRead(changeToken: Long?): Boolean =
        changeToken == null || changeToken != settingsDao.lastClipboardChangeToken

    fun markRead(changeToken: Long?) {
        if (changeToken != null) settingsDao.lastClipboardChangeToken = changeToken
    }
}

@Composable
private fun rememberOfficialLinkPromptController(
    service: OfficialLinkService,
    navigator: AppNavigator,
    inbox: OfficialLinkInbox,
): OfficialLinkPromptController<OfficialLinkContent> {
    val scope = rememberCoroutineScope()
    val telemetry = koinInject<Telemetry>()
    fun createController(snapshot: OfficialLinkPromptSnapshot? = null) =
        OfficialLinkPromptController(
            scope = scope,
            resolve = service::resolve,
            onResolved = { navigator push it.toRoute() },
            onExternalConsumed = inbox::consume,
            isOperationCurrent = { operation ->
                val pendingRequest = inbox.pendingRequest.value
                navigator.items.any { it is HomeScreen } &&
                    if (operation.externalRequest == null) {
                        pendingRequest == null
                    } else {
                        pendingRequest?.id == operation.externalRequest.id
                    }
            },
            onOpened = { target, entry, url ->
                telemetry.logEvent(DEEP_LINK_OPEN_EVENT, officialLinkOpenParams(target, entry, url))
            },
            initialSnapshot = snapshot,
        )
    val saver = Saver<OfficialLinkPromptController<OfficialLinkContent>, List<String>>(
        save = { controller -> controller.snapshot().toSaveableValues() },
        restore = { values -> createController(values.toPromptSnapshot()) },
    )
    return rememberSaveable(saver = saver) { createController() }
}

@Composable
private fun ClipboardConfirmationDialog(
    targetType: OfficialLinkType,
    locale: LocaleStrings,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AppAlert(
        onDismissRequest = onDismiss,
        icon = { AppIcon(AppIcons.Link, contentDescription = null) },
        title = { AppText(locale.officialLinkPromptTitle) },
        text = {
            AppText(
                locale.officialLinkPromptMessage.replace(
                    "%s",
                    targetType.localizedName(locale),
                )
            )
        },
        confirmButton = {
            AppButton(
                modifier = Modifier.widthIn(min = 96.dp),
                onClick = onConfirm,
                style = AppButtonStyle.Prominent,
            ) {
                AppText(locale.officialLinkOpen)
            }
        },
        dismissButton = {
            AppButton(onClick = onDismiss, style = AppButtonStyle.Plain) {
                AppText(locale.cancel)
            }
        },
    )
}

@Composable
private fun ResolvingOfficialLinkDialog(locale: LocaleStrings) {
    AppAlert(
        onDismissRequest = {},
        icon = { AppIcon(AppIcons.Link, contentDescription = null) },
        title = { AppText(locale.officialLinkPromptTitle) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                AppActivityIndicator(modifier = Modifier.size(24.dp))
                AppText(locale.loading)
            }
        },
        confirmButton = {},
    )
}

@Composable
private fun OfficialLinkFailureDialog(
    retryAvailable: Boolean,
    locale: LocaleStrings,
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
) {
    AppAlert(
        onDismissRequest = onDismiss,
        icon = { AppIcon(AppIcons.Link, contentDescription = null) },
        title = { AppText(locale.officialLinkPromptTitle) },
        text = {
            AppText(
                text = locale.officialLinkOpenFailed,
                color = AppTheme.colors.destructive,
            )
        },
        confirmButton = {
            if (retryAvailable) {
                AppButton(onClick = onRetry, style = AppButtonStyle.Prominent) {
                    AppText(locale.retry)
                }
            }
        },
        dismissButton = {
            AppButton(onClick = onDismiss, style = AppButtonStyle.Plain) {
                AppText(locale.cancel)
            }
        },
    )
}

private fun OfficialLinkType.localizedName(locale: LocaleStrings): String = when (this) {
    OfficialLinkType.User -> locale.officialLinkTypeUser
    OfficialLinkType.World -> locale.officialLinkTypeWorld
    OfficialLinkType.Group -> locale.officialLinkTypeGroup
    OfficialLinkType.Avatar -> locale.officialLinkTypeAvatar
}

private fun OfficialLinkContent.toRoute() = when (this) {
    is OfficialLinkContent.User -> UserProfileScreen(UserProfileVo(data))
    is OfficialLinkContent.World -> WorldProfileScreen(WorldProfileVo(data))
    is OfficialLinkContent.Group -> GroupProfileScreen(GroupProfileVo(data))
    is OfficialLinkContent.Avatar -> AvatarProfileScreen(AvatarProfileVo(data))
}

private enum class SavedPromptPhase {
    Idle,
    ClipboardConfirmation,
    Resolving,
    Failure,
}

internal fun OfficialLinkPromptSnapshot.toSaveableValues(): List<String> {
    val operation = when (val current = state) {
        is OfficialLinkPromptState.ClipboardConfirmation -> current.operation
        is OfficialLinkPromptState.Resolving -> current.operation
        is OfficialLinkPromptState.Failure -> current.operation
        OfficialLinkPromptState.Idle -> null
    }
    val phase = when (state) {
        is OfficialLinkPromptState.ClipboardConfirmation -> SavedPromptPhase.ClipboardConfirmation
        is OfficialLinkPromptState.Resolving -> SavedPromptPhase.Resolving
        is OfficialLinkPromptState.Failure -> SavedPromptPhase.Failure
        OfficialLinkPromptState.Idle -> SavedPromptPhase.Idle
    }
    return listOf(
        phase.name,
        operation?.id?.toString().orEmpty(),
        operation?.target?.type?.name.orEmpty(),
        operation?.target?.id.orEmpty(),
        operation?.externalRequest?.id?.toString().orEmpty(),
        operation?.externalRequest?.url.orEmpty(),
        lastInspectedTargetKey.orEmpty(),
        nextOperationId.toString(),
    )
}

internal fun List<String>.toPromptSnapshot(): OfficialLinkPromptSnapshot? {
    if (size != 8) return null
    val phase = SavedPromptPhase.entries.firstOrNull { it.name == this[0] } ?: return null
    val targetType = OfficialLinkType.entries.firstOrNull { it.name == this[2] }
    val target = targetType?.let { type ->
        this[3].takeIf(String::isNotBlank)?.let { id -> OfficialLinkTarget(type, id) }
    }
    val externalRequest = this[4].toLongOrNull()?.let { requestId ->
        this[5].takeIf(String::isNotBlank)?.let { url -> OfficialLinkRequest(requestId, url) }
    }
    val operation = this[1].toLongOrNull()?.let { operationId ->
        target?.let { OfficialLinkOperation(operationId, it, externalRequest) }
    }
    val restoredState = when (phase) {
        SavedPromptPhase.Idle -> OfficialLinkPromptState.Idle
        SavedPromptPhase.ClipboardConfirmation -> operation
            ?.let(OfficialLinkPromptState::ClipboardConfirmation)
            ?: OfficialLinkPromptState.Idle
        SavedPromptPhase.Resolving -> operation
            ?.let(OfficialLinkPromptState::Resolving)
            ?: OfficialLinkPromptState.Idle
        SavedPromptPhase.Failure -> OfficialLinkPromptState.Failure(operation)
    }
    return OfficialLinkPromptSnapshot(
        state = restoredState,
        nextOperationId = this[7].toLongOrNull() ?: operation?.id ?: 0L,
        lastInspectedTargetKey = this[6].ifBlank { null },
    )
}
