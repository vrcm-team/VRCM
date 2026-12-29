package io.github.vrcmteam.vrcm.service

import android.app.ForegroundServiceStartNotAllowedException
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.IBinder
import androidx.core.content.ContextCompat
import io.github.vrcmteam.vrcm.core.shared.SharedFlowCentre
import io.github.vrcmteam.vrcm.network.websocket.WebSocketApi
import io.github.vrcmteam.vrcm.presentation.notifications.FriendNotificationFactory
import org.koin.core.logger.Logger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.koin.core.context.GlobalContext

/**
 * User-enabled Android foreground monitor.
 *
 * The WebSocket is the real-time source. The periodic refresh is a fallback
 * and only runs while the socket is disconnected.
 */
class FriendActivityForegroundService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var networkWakeLock: BackgroundNetworkWakeLock? = null
    private var monitoringStartedAtMillis = 0L
    private var timerResetReceiverRegistered = false
    private val timerResetReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != ACTION_RESET_MONITORING_TIMER) return
            monitoringStartedAtMillis = System.currentTimeMillis()
            showMonitoringNotification()
        }
    }

    override fun onCreate() {
        super.onCreate()
        monitoringStartedAtMillis = System.currentTimeMillis()
        if (!showMonitoringNotification()) {
            stopSelf()
            return
        }
        networkWakeLock = BackgroundNetworkWakeLock(this)
        val koin = GlobalContext.get()
        koin.get<WebSocketApi>().setBackgroundMonitoringEnabled(true)
        val friendService = koin.get<FriendService>()
        val notificationService = koin.get<FriendOnlineNotificationService>()
        koin.get<FriendActivityService>().onBackgroundMonitoringStarted()
        val webSocketApi = koin.get<WebSocketApi>()
        val logger = koin.get<Logger>()
        scope.launch {
            while (isActive) {
                delay(FALLBACK_REFRESH_INTERVAL_MILLIS)
                if (SharedFlowCentre.currentSession.value != null && !webSocketApi.isConnected()) {
                    runCatching { friendService.refreshFriendList() }
                        .onFailure { logger.warn("Background friend refresh failed: ${it.message.orEmpty()}") }
                    notificationService.refreshInboxNotifications()
                }
            }
        }
        scope.launch { SharedFlowCentre.logout.collect { stopSelf() } }
        ContextCompat.registerReceiver(
            this,
            timerResetReceiver,
            IntentFilter(ACTION_RESET_MONITORING_TIMER),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        timerResetReceiverRegistered = true
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_RESTORE_MONITOR_NOTIFICATION) {
            showMonitoringNotification()
        }
        // 登录会话只能由界面恢复，系统在后台重建的服务没有会话可监测；
        // 而且 Android 12+ 会拒绝它转为前台服务。重新打开应用并登录后会再次启动监测。
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        GlobalContext.getOrNull()?.let { koin ->
            val webSocketApi = koin.get<WebSocketApi>()
            webSocketApi.setBackgroundMonitoringEnabled(false)
            koin.get<FriendActivityService>().onBackgroundMonitoringStopped()
        }
        scope.cancel()
        if (timerResetReceiverRegistered) {
            unregisterReceiver(timerResetReceiver)
            timerResetReceiverRegistered = false
        }
        networkWakeLock?.close()
        networkWakeLock = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }
    override fun onBind(intent: Intent?): IBinder? = null

    /** 返回 false 表示应用在后台，系统不允许服务转为前台。 */
    private fun showMonitoringNotification(): Boolean {
        val restoreIntent = PendingIntent.getService(
            this,
            MONITOR_ID,
            Intent(this, FriendActivityForegroundService::class.java)
                .setAction(ACTION_RESTORE_MONITOR_NOTIFICATION),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = FriendNotificationFactory(this).monitoringNotification(
            startedAtMillis = monitoringStartedAtMillis,
            restoreIntent = restoreIntent,
        )
        return try {
            startForeground(MONITOR_ID, notification)
            true
        } catch (e: IllegalStateException) {
            // 这个异常类从 Android 12 才有，先判断系统版本再引用；其他异常照常抛出。
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || e !is ForegroundServiceStartNotAllowedException) throw e
            GlobalContext.getOrNull()?.get<Logger>()
                ?.warn("Background friend monitoring was not allowed to start: ${e.message.orEmpty()}")
            false
        }
    }

    companion object {
        internal const val ACTION_RESET_MONITORING_TIMER =
            "io.github.vrcmteam.vrcm.action.RESET_MONITORING_TIMER"
        private const val ACTION_RESTORE_MONITOR_NOTIFICATION =
            "io.github.vrcmteam.vrcm.action.RESTORE_MONITOR_NOTIFICATION"
        private const val MONITOR_ID = 0x5652434d
        private const val FALLBACK_REFRESH_INTERVAL_MILLIS = 15 * 60 * 1_000L
    }
}
