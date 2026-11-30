package io.github.vrcmteam.vrcm.service

import io.github.vrcmteam.vrcm.core.shared.AccountSessionToken
import io.github.vrcmteam.vrcm.core.shared.SharedFlowCentre
import io.github.vrcmteam.vrcm.network.api.attributes.VRChatResponse
import io.github.vrcmteam.vrcm.network.api.users.UsersApi
import io.github.vrcmteam.vrcm.network.api.users.isBoopCooldown
import io.github.vrcmteam.vrcm.network.api.users.isBoopDisabled
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized

/** Payload sent with a VRChat Boop request (default emoji, custom file, or inventory emoji). */
data class BoopPayload(
    val emojiId: String? = null,
    val emojiVersion: Int? = null,
    val inventoryItemId: String? = null,
) {
    companion object {
        val Default = BoopPayload()
    }
}

sealed interface BoopResult {
    data object Sent : BoopResult
    data object Cooldown : BoopResult
    data object Disabled : BoopResult
    data object InFlight : BoopResult
    data object SessionChanged : BoopResult
    data class Failed(val error: Throwable) : BoopResult
}

internal data class AuthenticatedBoopResponse(
    val response: Result<VRChatResponse>,
    val sessionToken: AccountSessionToken,
)

internal fun interface BoopRequest {
    suspend fun send(
        sessionToken: AccountSessionToken,
        userId: String,
        payload: BoopPayload,
    ): AuthenticatedBoopResponse
}

internal class NetworkBoopRequest(
    private val authService: AuthService,
    private val usersApi: UsersApi,
) : BoopRequest {
    override suspend fun send(
        sessionToken: AccountSessionToken,
        userId: String,
        payload: BoopPayload,
    ): AuthenticatedBoopResponse {
        val response = authService.runSessionBoundCatching(sessionToken) {
            usersApi.boop(
                userId = userId,
                emojiId = payload.emojiId,
                emojiVersion = payload.emojiVersion,
                inventoryItemId = payload.inventoryItemId,
            )
        } ?: return staleBoopResponse(sessionToken)
        return AuthenticatedBoopResponse(response.result, response.sessionToken)
    }
}

private data object BoopSessionChangedException :
    IllegalStateException("Account session changed during Boop request")

private fun staleBoopResponse(token: AccountSessionToken) = AuthenticatedBoopResponse(
    response = Result.failure(BoopSessionChangedException),
    sessionToken = token,
)

internal class BoopSubmissionGate {
    private val lock = SynchronizedObject()
    private val recipients = mutableSetOf<String>()

    fun tryStart(userId: String): Boolean = synchronized(lock) {
        recipients.add(userId)
    }

    fun finish(userId: String) = synchronized(lock) {
        recipients.remove(userId)
    }
}

class BoopService internal constructor(private val request: BoopRequest) {
    private val submissionGate = BoopSubmissionGate()

    suspend fun send(userId: String, payload: BoopPayload = BoopPayload.Default): BoopResult {
        val sessionToken = SharedFlowCentre.currentSession.value?.token
            ?: return BoopResult.SessionChanged
        if (!submissionGate.tryStart(userId)) return BoopResult.InFlight
        return try {
            val response = request.send(sessionToken, userId, payload)
            if (!SharedFlowCentre.isCurrentSession(response.sessionToken)) {
                return BoopResult.SessionChanged
            }
            response.response.fold(
                onSuccess = { response ->
                    response.toResult().fold(
                        onSuccess = { BoopResult.Sent },
                        onFailure = { error -> error.toBoopResult() },
                    )
                },
                onFailure = { error -> error.toBoopResult() },
            )
        } finally {
            submissionGate.finish(userId)
        }
    }

    suspend fun send(userId: String, emojiId: String?): BoopResult =
        send(userId, BoopPayload(emojiId = emojiId))
}

private fun Throwable.toBoopResult(): BoopResult = when {
    this === BoopSessionChangedException -> BoopResult.SessionChanged
    isBoopCooldown() -> BoopResult.Cooldown
    isBoopDisabled() -> BoopResult.Disabled
    else -> BoopResult.Failed(this)
}
