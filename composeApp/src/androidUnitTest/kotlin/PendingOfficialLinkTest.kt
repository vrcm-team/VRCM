package io.github.vrcmteam.vrcm

import android.app.Application
import android.os.Bundle
import io.github.vrcmteam.vrcm.presentation.compoments.OfficialLinkPromptController
import io.github.vrcmteam.vrcm.presentation.compoments.OfficialLinkPromptState
import io.github.vrcmteam.vrcm.presentation.compoments.toPromptSnapshot
import io.github.vrcmteam.vrcm.presentation.compoments.toSaveableValues
import io.github.vrcmteam.vrcm.service.OfficialLinkEntry
import io.github.vrcmteam.vrcm.service.OfficialLinkInbox
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class PendingOfficialLinkTest {
    @Test
    fun legacyUrlOnlyStateRestoresFailureWithoutReopeningOrRetrying() = runTest {
        val url = "https://vrchat.com/home/user/usr_waiting"
        val inbox = OfficialLinkInbox().apply { submit(url) }
        val first = OfficialLinkPromptController<String>(
            scope = this,
            resolve = { Result.failure(IllegalStateException("offline")) },
            onResolved = {},
            onExternalConsumed = inbox::consume,
        )
        first.updateAuthentication(true)
        first.openExternal(inbox.pendingRequest.value!!)
        runCurrent()

        val legacyState = Bundle().apply { putString("pending-official-link", url) }
        val restored = OfficialLinkInbox().apply { restorePendingLink(legacyState) }
        val controller = OfficialLinkPromptController(
            scope = this,
            resolve = { Result.success("profile") },
            onResolved = { error("Unexpected navigation") },
            onExternalConsumed = restored::consume,
            onOpened = { _, _, _ -> error("Duplicate open") },
            initialSnapshot = first.snapshot().toSaveableValues().toPromptSnapshot(),
        )
        controller.updateAuthentication(true)
        controller.openExternal(restored.pendingRequest.value!!)
        assertIs<OfficialLinkPromptState.Failure>(controller.state.value)
        controller.dismiss()
        assertNull(restored.pendingRequest.value)
    }

    @Test
    fun scanRestoredBeforeLoginAndAgainDuringResolutionIsAttributedOnce() = runTest {
        val opened = mutableListOf<OfficialLinkEntry>()
        val resolved = mutableListOf<String>()
        val completion = CompletableDeferred<Result<String>>()
        fun restore(inbox: OfficialLinkInbox): OfficialLinkInbox {
            val state = Bundle()
            inbox.savePendingLink(state)
            return OfficialLinkInbox().apply { restorePendingLink(state) }
        }
        fun open(inbox: OfficialLinkInbox) = OfficialLinkPromptController(
            scope = this,
            resolve = { completion.await() },
            onResolved = resolved::add,
            onExternalConsumed = inbox::consume,
            onOpened = { _, entry, _ -> opened += entry },
        ).apply {
            updateAuthentication(true)
            openExternal(inbox.pendingRequest.value!!)
        }

        val original = OfficialLinkInbox()
        original.submit("https://vrchat.com/home/user/usr_waiting", OfficialLinkEntry.Scan)
        val afterLogin = restore(original)
        val first = open(afterLogin)
        runCurrent()
        val restored = restore(afterLogin)
        first.pause()
        open(restored)
        completion.complete(Result.success("profile"))
        runCurrent()

        assertEquals(listOf(OfficialLinkEntry.Scan), opened)
        assertEquals(listOf("profile"), resolved)
        assertNull(restored.pendingRequest.value)
    }
}
