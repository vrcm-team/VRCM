package io.github.vrcmteam.vrcm.network.websocket.data

import kotlinx.serialization.Serializable

private const val SESSION_REJECTED_ERROR =
    "authToken doesn't correspond with an active session"

@Serializable
data class WebSocketEvent(
    val type: String,
    val content: String,
)

@Serializable
internal data class WebSocketMessage(
    val type: String? = null,
    val content: String? = null,
    val err: String? = null,
) {
    fun requireEvent(): WebSocketEvent {
        err?.let { error ->
            if (error == SESSION_REJECTED_ERROR) throw WebSocketTokenRejectedException()
            throw WebSocketPipelineException(error)
        }
        return WebSocketEvent(
            type = requireNotNull(type) { "Pipeline message did not contain an event type" },
            content = requireNotNull(content) { "Pipeline message did not contain event content" },
        )
    }
}

/** The auth endpoint reports the session as expired; logging in again is the only way back. */
internal class WebSocketSessionRejectedException :
    Exception("Realtime authentication rejected the session")

/**
 * The pipeline refused a token that the auth endpoint had just accepted. VRChat binds the token to the IP that
 * logged in, so this usually means the pipeline connection left through another IP (a proxy or VPN splitting
 * traffic). Logging in again would only create another session that the pipeline refuses the same way.
 */
internal class WebSocketTokenRejectedException :
    Exception("Pipeline rejected the session token; the connection may be using a different IP than the login")

internal class WebSocketPipelineException(error: String) :
    Exception("Pipeline error: $error")
