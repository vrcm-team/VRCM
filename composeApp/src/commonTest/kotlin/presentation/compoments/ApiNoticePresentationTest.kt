package io.github.vrcmteam.vrcm.presentation.compoments

import io.github.vrcmteam.vrcm.core.shared.SharedFlowCentre
import io.github.vrcmteam.vrcm.network.supports.ApiNotice
import io.github.vrcmteam.vrcm.service.data.AccountDto
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ApiNoticePresentationTest {
    @Test
    fun aDisplayedErrorIsWithdrawnWhenTheSessionChanges() = runTest {
        fun current(toast: ToastText) = toast.forSession(SharedFlowCentre.currentSession.value?.token?.generation)
        try {
            SharedFlowCentre.emitAuthenticated(AccountDto(userId = "usr_a", username = "a"))
            val error = ToastText.Error("private details")
            assertEquals(error, current(error))
            SharedFlowCentre.emitAuthenticated(AccountDto(userId = "usr_b", username = "b"))
            assertEquals(ToastText.Normal, current(error))
            val next = ToastText.Error("second account")
            SharedFlowCentre.emitLogout()
            assertEquals(ToastText.Normal, current(next))
        } finally {
            SharedFlowCentre.emitLogout()
        }
    }

    @Test
    fun activeApiNoticeSuppressesRegularToastUntilConsumed() {
        assertFalse(shouldAcceptRegularToast(ApiNotice.RateLimited))
        assertTrue(shouldAcceptRegularToast(null))
    }
}
