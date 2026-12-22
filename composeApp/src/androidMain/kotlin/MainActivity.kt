package io.github.vrcmteam.vrcm

import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import io.github.vrcmteam.vrcm.service.NotificationLaunchDestination
import io.github.vrcmteam.vrcm.service.NotificationLaunchInbox
import io.github.vrcmteam.vrcm.service.OfficialLinkEntry
import io.github.vrcmteam.vrcm.service.OfficialLinkInbox
import io.github.vrcmteam.vrcm.service.ScanLaunchInbox

class MainActivity : ComponentActivity() {
    private val officialLinkInbox = OfficialLinkInbox()
    private val notificationLaunchInbox = NotificationLaunchInbox()
    private val scanLaunchInbox = ScanLaunchInbox()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT))
        super.onCreate(savedInstanceState)
        updateRequestedOrientation(resources.configuration)
        if (savedInstanceState == null) {
            submitOfficialLink(intent)
            intent.submitNotificationLaunch(notificationLaunchInbox)
            submitScanLaunch(intent)
        } else {
            if (savedInstanceState.getBoolean(PENDING_SCAN_KEY)) scanLaunchInbox.requestScan()
            officialLinkInbox.restorePendingLink(savedInstanceState)
            val destination = savedInstanceState.getString(PENDING_NOTIFICATION_DESTINATION_KEY)
                ?.let { value -> NotificationLaunchDestination.entries.firstOrNull { it.name == value } }
            val targetId = savedInstanceState.getString(PENDING_NOTIFICATION_TARGET_ID_KEY)
            if (destination != null && targetId != null) {
                notificationLaunchInbox.submit(destination, targetId)
            }
        }
        setContent {
            App(
                officialLinkInbox = officialLinkInbox,
                notificationLaunchInbox = notificationLaunchInbox,
                scanLaunchInbox = scanLaunchInbox,
            )
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        updateRequestedOrientation(newConfig)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        submitOfficialLink(intent)
        intent.submitNotificationLaunch(notificationLaunchInbox)
        submitScanLaunch(intent)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean(PENDING_SCAN_KEY, scanLaunchInbox.pending.value)
        officialLinkInbox.savePendingLink(outState)
        notificationLaunchInbox.pendingRequest.value?.let { request ->
            outState.putString(PENDING_NOTIFICATION_DESTINATION_KEY, request.destination.name)
            outState.putString(PENDING_NOTIFICATION_TARGET_ID_KEY, request.targetId)
        }
        super.onSaveInstanceState(outState)
    }

    private fun submitOfficialLink(intent: Intent) {
        if (intent.action != Intent.ACTION_VIEW) return
        intent.dataString?.let(officialLinkInbox::submit)
    }

    private fun submitScanLaunch(intent: Intent) {
        if (intent.action == ScanShortcutActivity.ACTION_SCAN_QR_CODE) scanLaunchInbox.requestScan()
    }

    private fun updateRequestedOrientation(configuration: Configuration) {
        val smallestWidthDp = configuration.smallestScreenWidthDp
        val targetOrientation = if (
            smallestWidthDp != Configuration.SMALLEST_SCREEN_WIDTH_DP_UNDEFINED &&
            smallestWidthDp < WIDE_SCREEN_MIN_WIDTH_DP
        ) {
            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        } else {
            ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
        if (requestedOrientation != targetOrientation) {
            requestedOrientation = targetOrientation
        }
    }

    private companion object {
        const val WIDE_SCREEN_MIN_WIDTH_DP = 600
        const val PENDING_SCAN_KEY = "pending-scan"
        const val PENDING_NOTIFICATION_DESTINATION_KEY = "pending-notification-destination"
        const val PENDING_NOTIFICATION_TARGET_ID_KEY = "pending-notification-target-id"
    }
}

private const val PENDING_OFFICIAL_LINK_KEY = "pending-official-link"
private const val PENDING_LINK_ENTRY_KEY = "pending-official-link-entry"
private const val PENDING_LINK_OPENED_KEY = "pending-official-link-opened"

internal fun OfficialLinkInbox.savePendingLink(state: Bundle) {
    val request = pendingRequest.value ?: return
    state.putString(PENDING_OFFICIAL_LINK_KEY, request.url)
    state.putString(PENDING_LINK_ENTRY_KEY, request.entry.param)
    request.wasOpened?.let { state.putBoolean(PENDING_LINK_OPENED_KEY, it) }
}

internal fun OfficialLinkInbox.restorePendingLink(state: Bundle) {
    val url = state.getString(PENDING_OFFICIAL_LINK_KEY) ?: return
    val entry = state.getString(PENDING_LINK_ENTRY_KEY)
    submit(
        url = url,
        entry = OfficialLinkEntry.entries.firstOrNull { it.param == entry } ?: OfficialLinkEntry.Link,
        wasOpened = if (state.containsKey(PENDING_LINK_OPENED_KEY)) state.getBoolean(PENDING_LINK_OPENED_KEY) else null,
    )
}
