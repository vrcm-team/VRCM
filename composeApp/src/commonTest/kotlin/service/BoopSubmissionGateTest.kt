package io.github.vrcmteam.vrcm.service

import io.github.vrcmteam.vrcm.core.shared.AccountSessionToken
import io.github.vrcmteam.vrcm.core.shared.SharedFlowCentre
import io.github.vrcmteam.vrcm.network.api.attributes.VRChatResponse
import io.github.vrcmteam.vrcm.network.supports.VRCApiException
import io.github.vrcmteam.vrcm.service.data.AccountDto
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BoopSubmissionGateTest {
    @Test
    fun sameRecipientCannotBeSubmittedTwiceUntilRequestFinishes() {
        val gate = BoopSubmissionGate()

        assertTrue(gate.tryStart("usr_friend"))
        assertFalse(gate.tryStart("usr_friend"))

        gate.finish("usr_friend")
        assertTrue(gate.tryStart("usr_friend"))
    }

    @Test
    fun accountSwitchMakesCompletedRequestStale() = runTest {
        val request = ControlledBoopRequest()
        try {
            SharedFlowCentre.emitAuthenticated(AccountDto(userId = "usr_a"))
            val send = async(start = CoroutineStart.UNDISPATCHED) {
                BoopService(request).send("usr_friend")
            }
            val capturedToken = request.started.await()

            SharedFlowCentre.emitAuthenticated(AccountDto(userId = "usr_b"))
            request.complete(
                AuthenticatedBoopResponse(
                    response = Result.success(
                        VRChatResponse(
                            success = VRChatResponse.VRChatResult("ok", 200)
                        )
                    ),
                    sessionToken = capturedToken,
                )
            )

            assertEquals(BoopResult.SessionChanged, send.await())
        } finally {
            SharedFlowCentre.emitLogout()
        }
    }

    @Test
    fun forbiddenRecipientMapsToDisabledResult() = runTest {
        val request = ControlledBoopRequest()
        try {
            SharedFlowCentre.emitAuthenticated(AccountDto(userId = "usr_a"))
            val send = async(start = CoroutineStart.UNDISPATCHED) {
                BoopService(request).send("usr_friend")
            }
            val capturedToken = request.started.await()

            request.complete(
                AuthenticatedBoopResponse(
                    response = Result.failure(
                        VRCApiException("Forbidden", 403, "Boops are disabled"),
                    ),
                    sessionToken = capturedToken,
                ),
            )

            assertEquals(BoopResult.Disabled, send.await())
        } finally {
            SharedFlowCentre.emitLogout()
        }
    }
    @Test
    fun payloadFieldsAreForwardedToRequest() = runTest {
        val request = ControlledBoopRequest()
        try {
            SharedFlowCentre.emitAuthenticated(AccountDto(userId = "usr_a"))
            val expectedPayload = BoopPayload(
                emojiId = "file_emoji_1",
                emojiVersion = 3,
                inventoryItemId = null,
            )
            val send = async(start = CoroutineStart.UNDISPATCHED) {
                BoopService(request).send("usr_friend", expectedPayload)
            }
            val capturedToken = request.started.await()
            request.complete(
                AuthenticatedBoopResponse(
                    response = Result.success(
                        VRChatResponse(success = VRChatResponse.VRChatResult("ok", 200)),
                    ),
                    sessionToken = capturedToken,
                ),
            )

            assertEquals(BoopResult.Sent, send.await())
            assertEquals(expectedPayload, request.capturedPayload)
        } finally {
            SharedFlowCentre.emitLogout()
        }
    }
}

private class ControlledBoopRequest : BoopRequest {
    val started = CompletableDeferred<AccountSessionToken>()
    var capturedPayload: BoopPayload? = null
    private val completion = CompletableDeferred<AuthenticatedBoopResponse>()

    override suspend fun send(
        sessionToken: AccountSessionToken,
        userId: String,
        payload: BoopPayload,
    ): AuthenticatedBoopResponse {
        capturedPayload = payload
        started.complete(sessionToken)
        return completion.await()
    }

    fun complete(result: AuthenticatedBoopResponse) {
        completion.complete(result)
    }
}
