package io.github.vrcmteam.vrcm.presentation.compoments

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import io.github.vrcmteam.vrcm.core.telemetry.Telemetry
import io.github.vrcmteam.vrcm.core.telemetry.TelemetryEvents
import io.github.vrcmteam.vrcm.getAppPlatform
import io.github.vrcmteam.vrcm.core.shared.SharedFlowCentre
import io.github.vrcmteam.vrcm.presentation.designsystem.AppIcon
import io.github.vrcmteam.vrcm.presentation.designsystem.AppIconButton
import io.github.vrcmteam.vrcm.presentation.designsystem.AppText
import io.github.vrcmteam.vrcm.presentation.extensions.shareUrl
import io.github.vrcmteam.vrcm.presentation.extensions.supportsSystemShare
import io.github.vrcmteam.vrcm.presentation.settings.LocalSettingsState
import io.github.vrcmteam.vrcm.presentation.settings.locale.strings
import io.github.vrcmteam.vrcm.presentation.supports.AppIcons
import io.github.vrcmteam.vrcm.service.OfficialLinkType
import io.github.vrcmteam.vrcm.service.ShareLinkSource
import io.github.vrcmteam.vrcm.service.contentShareUrl
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

/**
 * Shares the link to a piece of content, with a clipboard fallback on unsupported platforms.
 * The link's host follows the share-link setting, see [contentShareUrl].
 */
@Composable
internal fun OfficialUrlShareButton(
    type: OfficialLinkType,
    id: String,
    modifier: Modifier = Modifier,
    forceSharePresentation: Boolean = false,
) {
    val url = currentContentShareUrl(type, id, ShareLinkSource.ShareButton)
    val platform = getAppPlatform()
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val markClipboardInspected = LocalOfficialLinkInspectionMarker.current
    val telemetry = koinInject<Telemetry>()
    fun logShare(method: String) = telemetry.logEvent(
        TelemetryEvents.SHARE,
        mapOf("content_type" to type.pathSegment, "method" to method),
    )
    val usesSystemShare = platform.supportsSystemShare
    val presentsShare = usesSystemShare || forceSharePresentation
    val actionDescription = if (presentsShare) strings.shareOfficialUrl else strings.copyOfficialUrl
    val copiedMessage = strings.officialUrlCopied
    val failedMessage = if (usesSystemShare) {
        strings.officialUrlShareFailed
    } else {
        strings.officialUrlCopyFailed
    }

    ATooltipBox(tooltip = { AppText(actionDescription) }) {
        AppIconButton(
            modifier = modifier,
            onClick = {
                if (usesSystemShare) {
                    if (runCatching { platform.shareUrl(url) }.getOrDefault(false)) {
                        markClipboardInspected(url)
                        logShare("system_share")
                    } else {
                        scope.launch {
                            SharedFlowCentre.toastText.emit(ToastText.Error(failedMessage))
                        }
                    }
                } else {
                    val copied = runCatching {
                        clipboard.setText(AnnotatedString(url))
                    }.isSuccess
                    if (copied) {
                        markClipboardInspected(url)
                        logShare("copy")
                    }
                    scope.launch {
                        SharedFlowCentre.toastText.emit(
                            if (copied) {
                                ToastText.Success(copiedMessage)
                            } else {
                                ToastText.Error(failedMessage)
                            }
                        )
                    }
                }
            },
        ) {
            AppIcon(
                imageVector = if (presentsShare) AppIcons.Share else AppIcons.ContentCopy,
                contentDescription = actionDescription,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

/** The share link for this content, using the host picked in settings. */
@Composable
internal fun currentContentShareUrl(type: OfficialLinkType, id: String, source: ShareLinkSource): String {
    val useVrcmHost = LocalSettingsState.current.value.vrcmShareLinksEnabled
    return contentShareUrl(type, id, useVrcmHost, source)
}
