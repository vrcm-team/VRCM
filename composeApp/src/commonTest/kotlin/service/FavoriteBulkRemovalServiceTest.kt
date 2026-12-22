package io.github.vrcmteam.vrcm.service

import io.github.vrcmteam.vrcm.core.shared.AccountSessionToken
import io.github.vrcmteam.vrcm.network.api.attributes.FavoriteType
import io.github.vrcmteam.vrcm.network.api.favorite.data.FavoriteData
import io.github.vrcmteam.vrcm.network.supports.VRCApiException
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class FavoriteBulkRemovalServiceTest {
    @Test
    fun renewedSessionContinuesBatchAndRetainsPerItemFailures() = runBlocking {
        val firstToken = AccountSessionToken("usr_owner", 1L)
        val renewedToken = AccountSessionToken("usr_owner", 2L)
        val observedTokens = mutableListOf<AccountSessionToken>()
        val callbacks = mutableListOf<String>()
        val service = FavoriteBulkRemovalService(
            call = object : FavoriteRemovalCall {
                override suspend fun remove(
                    sessionToken: AccountSessionToken,
                    selection: FavoriteRemovalSelection,
                ): SessionBoundResponse<Unit> {
                    observedTokens += sessionToken
                    val result = when (selection.selectionId) {
                        "avtr_ok" -> Result.success(Unit)
                        "avtr_failed" -> Result.failure(VRCApiException("denied", 403, "  "))
                        else -> Result.failure(VRCApiException("", 503, ""))
                    }
                    return SessionBoundResponse(result, renewedToken)
                }
            },
            isCurrentSession = { it == renewedToken },
        )

        val response = assertNotNull(
            service.remove(
                sessionToken = firstToken,
                selections = listOf(selection("avtr_ok"), selection("avtr_failed"), selection("avtr_unavailable")),
                onResult = { callbacks += it.selection.selectionId },
            )
        )

        assertEquals(listOf(firstToken, renewedToken, renewedToken), observedTokens)
        assertEquals(listOf("avtr_ok", "avtr_failed", "avtr_unavailable"), callbacks)
        assertEquals(renewedToken, response.sessionToken)
        assertTrue(response.results.first().succeeded)
        assertFalse(response.results.last().succeeded)
        assertEquals("denied", response.results[1].errorMessage)
        assertTrue(response.results.last().errorMessage.orEmpty().contains("503"))
    }

    private fun selection(avatarId: String) = FavoriteRemovalSelection(
        selectionId = avatarId,
        favoriteType = FavoriteType.Avatar,
        favorite = FavoriteData(
            favoriteId = avatarId,
            id = "fvrt_$avatarId",
            tags = listOf("avatars1"),
            type = FavoriteType.Avatar.value,
        ),
    )
}
