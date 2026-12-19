package io.github.vrcmteam.vrcm.network.websocket

import io.github.vrcmteam.vrcm.core.shared.SharedFlowCentre
import io.github.vrcmteam.vrcm.core.shared.AccountSessionToken
import io.github.vrcmteam.vrcm.core.shared.AccountWebSocketEvent
import io.github.vrcmteam.vrcm.network.api.attributes.AUTH_API_PREFIX
import io.github.vrcmteam.vrcm.network.api.attributes.VRC_WSS_URL
import io.github.vrcmteam.vrcm.network.api.auth.data.AuthData
import io.github.vrcmteam.vrcm.network.websocket.data.WebSocketMessage
import io.github.vrcmteam.vrcm.network.websocket.data.WebSocketSessionRejectedException
import io.github.vrcmteam.vrcm.presentation.compoments.ToastText
import io.ktor.client.*
import io.ktor.client.plugins.websocket.*
import io.ktor.client.plugins.ResponseException
import io.ktor.client.request.*
import io.ktor.client.call.*
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.*
import kotlinx.atomicfu.atomic
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import org.koin.core.logger.Logger

class WebSocketApi(
    private val apiClient: HttpClient,
    private val sessionRecovery: WebSocketSessionRecovery,
    private val logger: Logger,
) : AutoCloseable {

    private var currentJob: Job? = null
    private val serviceJob = SupervisorJob()
    private val scope = CoroutineScope(Dispatchers.IO + serviceJob)
    private val connectionLock = SynchronizedObject()
    private val connectionPolicy = WebSocketConnectionPolicy()
    private val connectedSessionToken = atomic<AccountSessionToken?>(null)

    init {
        scope.launch {
            SharedFlowCentre.currentSession.collect { session ->
                replaceConnection(session?.token.takeIf { connectionPolicy.shouldKeepConnection })
            }
        }
    }

    fun onBackground(backgroundMonitoringConfigured: Boolean) {
        connectionPolicy.onBackground(backgroundMonitoringConfigured)
        if (!connectionPolicy.shouldKeepConnection) replaceConnection(null)
    }

    fun onForeground() {
        if (!connectionPolicy.onForeground()) return
        replaceConnection(SharedFlowCentre.currentSession.value?.token)
    }

    /** True only while a live socket is attached to the session that is currently signed in. */
    fun isConnected(): Boolean {
        val connected = connectedSessionToken.value ?: return false
        return connected == SharedFlowCentre.currentSession.value?.token
    }

    fun setBackgroundMonitoringEnabled(enabled: Boolean) {
        connectionPolicy.setBackgroundServiceActive(enabled)
        if (enabled || !connectionPolicy.isForeground) {
            replaceConnection(
                SharedFlowCentre.currentSession.value?.token
                    .takeIf { connectionPolicy.shouldKeepConnection }
            )
        }
    }

    private fun replaceConnection(sessionToken: AccountSessionToken?) = synchronized(connectionLock) {
        currentJob?.cancel()
        connectedSessionToken.value = null
        currentJob = sessionToken?.let { token ->
            scope.launch { startWebSocket(token) }
        }
    }

    private suspend fun startWebSocket(sessionToken: AccountSessionToken) {
        retryWebSocketConnection(
            maxRetryDelayMillis = MAX_RETRY_DELAY_MILLIS,
            onFailure = { error, consecutiveFailures ->
                handleConnectionFailure(sessionToken, error, consecutiveFailures)
            },
        ) { markConnected ->
            val authResponse = apiClient.get(AUTH_API_PREFIX)
            if (authResponse.status == HttpStatusCode.Unauthorized) {
                throw WebSocketSessionRejectedException()
            }
            check(authResponse.status == HttpStatusCode.OK) {
                "WebSocket auth failed with HTTP ${authResponse.status.value}"
            }
            val authData = authResponse.body<AuthData>()
            if (authData.ok == false) throw WebSocketSessionRejectedException()
            val token = authData.token.takeIf { authData.ok == true && !it.isNullOrBlank() }
                ?: error("WebSocket auth response did not contain a token")
            apiClient.ws(
                urlString = VRC_WSS_URL,
                request = {
                    parameter("auth", token)
                }) {
                connectedSessionToken.value = sessionToken
                try {
                    while (true) {
                        val othersMessage = receiveDeserialized<WebSocketMessage>().requireEvent()
                        // The pipeline accepts the handshake and only then sends a rejection frame, so the
                        // connection counts as established once a real event arrives, not at the handshake.
                        markConnected()
                        SharedFlowCentre.emitWebSocket(
                            AccountWebSocketEvent(sessionToken, othersMessage)
                        )
                    }
                } finally {
                    connectedSessionToken.compareAndSet(sessionToken, null)
                }
            }
        }
    }

    private suspend fun handleConnectionFailure(
        sessionToken: AccountSessionToken,
        error: Exception,
        consecutiveFailures: Int,
    ) {
        val sessionRejected = error is WebSocketSessionRejectedException ||
            (error is ResponseException && error.response.status == HttpStatusCode.Unauthorized)
        if (!sessionRejected) {
            reportConnectionFailure(error, consecutiveFailures)
            return
        }

        logger.warn("Realtime authentication rejected the current session; attempting authentication recovery")
        try {
            sessionRecovery.recoverExpiredSession(sessionToken)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (recoveryError: Exception) {
            reportConnectionFailure(recoveryError, consecutiveFailures)
        }
    }

    private suspend fun reportConnectionFailure(error: Exception, consecutiveFailures: Int) {
        val errorType = error::class.simpleName ?: "Exception"
        logger.error(
            "WebSocket reconnect attempt $consecutiveFailures failed ($errorType): ${error.message.orEmpty()}"
        )
        if (consecutiveFailures == 1 || consecutiveFailures % USER_NOTICE_INTERVAL == 0) {
            SharedFlowCentre.toastText.emit(
                ToastText.Error(
                    "好友实时连接失败，正在重试: ${error.message.orEmpty()}"
                )
            )
        }
    }

    override fun close() {
        serviceJob.cancel()
    }

    internal suspend fun closeAndJoin() {
        serviceJob.cancelAndJoin()
    }

    private companion object {
        const val USER_NOTICE_INTERVAL = 12
        const val MAX_RETRY_DELAY_MILLIS = 5 * 60 * 1_000L
    }
}

internal class WebSocketConnectionPolicy {
    private val foreground = atomic(true)
    private val monitoringConfigured = atomic(false)
    private val backgroundServiceActive = atomic(false)

    val isForeground: Boolean
        get() = foreground.value

    val shouldKeepConnection: Boolean
        get() = foreground.value || monitoringConfigured.value || backgroundServiceActive.value

    fun onBackground(isMonitoringConfigured: Boolean) {
        monitoringConfigured.value = isMonitoringConfigured
        foreground.value = false
    }

    fun onForeground(): Boolean = !foreground.getAndSet(true)

    fun setBackgroundServiceActive(active: Boolean) {
        backgroundServiceActive.value = active
    }
}

internal suspend fun retryWebSocketConnection(
    retryDelayMillis: Long = 5_000L,
    maxRetryDelayMillis: Long = retryDelayMillis,
    onFailure: suspend (Exception, consecutiveFailures: Int) -> Unit,
    connect: suspend (markConnected: () -> Unit) -> Unit,
) {
    require(retryDelayMillis > 0) { "retryDelayMillis must be positive" }
    require(maxRetryDelayMillis >= retryDelayMillis) { "maxRetryDelayMillis must not be lower than retryDelayMillis" }

    var consecutiveFailures = 0
    while (currentCoroutineContext().isActive) {
        try {
            connect { consecutiveFailures = 0 }
            consecutiveFailures = 0
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            consecutiveFailures++
            onFailure(e, consecutiveFailures)
        }
        // Exponential backoff avoids a permanent five-second reconnect loop
        // when the device has no network or is in Android's idle mode.
        val exponent = (consecutiveFailures - 1).coerceIn(0, 6)
        val delayMillis = retryDelayMillis * (1L shl exponent)
        delay(delayMillis.coerceAtMost(maxRetryDelayMillis))
    }
}
