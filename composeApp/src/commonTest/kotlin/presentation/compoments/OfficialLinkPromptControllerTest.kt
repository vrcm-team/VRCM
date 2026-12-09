package io.github.vrcmteam.vrcm.presentation.compoments

import io.github.vrcmteam.vrcm.service.OfficialLinkEntry
import io.github.vrcmteam.vrcm.service.OfficialLinkRequest
import io.github.vrcmteam.vrcm.service.OfficialLinkType
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class OfficialLinkPromptControllerTest {
    @Test
    fun scannerPauseStopsNavigationAndPreservesTheExternalRequestForResuming() = runTest {
        val completion = CompletableDeferred<Result<String>>()
        val resolved = mutableListOf<String>()
        val consumed = mutableListOf<OfficialLinkRequest>()
        val controller = OfficialLinkPromptController(
            scope = this,
            resolve = { completion.await() },
            onResolved = resolved::add,
            onExternalConsumed = consumed::add,
        )
        val request = OfficialLinkRequest(1, "https://vrchat.com/home/user/usr_waiting")
        controller.updateAuthentication(true)
        controller.openExternal(request)
        runCurrent()
        controller.pause()
        completion.complete(Result.success("profile"))
        runCurrent()
        assertEquals(OfficialLinkPromptState.Idle, controller.state.value)
        assertTrue(resolved.isEmpty())
        assertTrue(consumed.isEmpty())

        controller.openExternal(request)
        runCurrent()
        assertEquals(listOf("profile"), resolved)
        assertEquals(listOf(request), consumed)
    }

    @Test
    fun clipboardAcceptsSupportedOfficialIds() = runTest {
        val controller = OfficialLinkPromptController<String>(
            scope = this,
            resolve = { Result.success("resolved") },
            onResolved = {},
            onExternalConsumed = {},
        )
        controller.updateAuthentication(true)
        val ids = listOf(
            "usr_abc-123" to OfficialLinkType.User,
            "wrld_abc-123" to OfficialLinkType.World,
            "grp_abc-123" to OfficialLinkType.Group,
            "avtr_abc-123" to OfficialLinkType.Avatar,
        )

        ids.forEach { (id, expectedType) ->
            controller.inspectClipboard(id)

            val confirmation = assertIs<OfficialLinkPromptState.ClipboardConfirmation>(
                controller.state.value,
            )
            assertEquals(expectedType, confirmation.operation.target.type)
            assertEquals(id, confirmation.operation.target.id)
        }
    }

    @Test
    fun clipboardAcceptsAnAvatarOrWorldIdSurroundedByShareText() = runTest {
        val controller = OfficialLinkPromptController<String>(
            scope = this,
            resolve = { Result.success("resolved") },
            onResolved = {},
            onExternalConsumed = {},
        )
        controller.updateAuthentication(true)
        val avatarId = "avtr_57f241ba-c542-404b-a095-2728904b2635"
        val worldId = "wrld_12345678-1234-1234-1234-123456789abc"

        controller.inspectClipboard(
            """
            模型ID为$avatarId\
            1. Triturbo全参数面捕 ＜30下载大小 ＜100显存占用 ＜150解压大小
            2. 包括 ABT GOGO 表情包贴纸 原创猫耳闲置抖动动画 巧克力抚摸反馈插件
            3. 站姿移动跳跃动画替换为chiyu同款
            """.trimIndent(),
        )
        val avatar = assertIs<OfficialLinkPromptState.ClipboardConfirmation>(controller.state.value)
        assertEquals(OfficialLinkType.Avatar, avatar.operation.target.type)
        assertEquals(avatarId, avatar.operation.target.id)

        controller.inspectClipboard("世界ID为${worldId}，欢迎来玩。关联模型为$avatarId。")
        val world = assertIs<OfficialLinkPromptState.ClipboardConfirmation>(controller.state.value)
        assertEquals(OfficialLinkType.World, world.operation.target.type)
        assertEquals(worldId, world.operation.target.id)
    }

    @Test
    fun clipboardIgnoresPartialIdsAndIdsInsideUnsupportedLinks() = runTest {
        val controller = OfficialLinkPromptController<String>(
            scope = this,
            resolve = { Result.success("resolved") },
            onResolved = {},
            onExternalConsumed = {},
        )
        controller.updateAuthentication(true)
        val worldId = "wrld_12345678-1234-1234-1234-123456789abc"

        controller.inspectClipboard(
            """
            世界文件：backup_$worldId
            世界文件：${worldId}_copy
            残缺ID：${worldId.dropLast(1)}
            其他网站：https://example.com/?worldId=$worldId
            错误路径：https://vrchat.com/home/world/$worldId/extra
            """.trimIndent(),
        )

        assertEquals(OfficialLinkPromptState.Idle, controller.state.value)
    }

    @Test
    fun clipboardAcceptsAnAvatarLinkSurroundedByShareText() = runTest {
        val controller = OfficialLinkPromptController<String>(
            scope = this,
            resolve = { Result.success("resolved") },
            onResolved = {},
            onExternalConsumed = {},
        )
        controller.updateAuthentication(true)
        val shares = listOf(
            "角色分享：https://vrchat.com/home/avatar/avtr_sample-1。",
            "角色分享：https\\://vrchat.com/home/avatar/avtr_sample-2",
            "Avatar link (https://www.vrchat.com/home/avatar/avtr_sample-3).",
        )

        shares.forEachIndexed { index, share ->
            controller.inspectClipboard(share)

            val confirmation = assertIs<OfficialLinkPromptState.ClipboardConfirmation>(
                controller.state.value,
            )
            assertEquals(OfficialLinkType.Avatar, confirmation.operation.target.type)
            assertEquals("avtr_sample-${index + 1}", confirmation.operation.target.id)
        }
    }

    @Test
    fun clipboardChoosesTheFirstSupportedLinkInShareText() = runTest {
        val controller = OfficialLinkPromptController<String>(
            scope = this,
            resolve = { Result.success("resolved") },
            onResolved = {},
            onExternalConsumed = {},
        )
        controller.updateAuthentication(true)

        controller.inspectClipboard(
            """
            模型ID：avtr_57f241ba-c542-404b-a095-2728904b2635
            https://vrchat.com.example/home/avatar/avtr_foreign
            https://example.com/?next=https://vrchat.com/home/avatar/avtr_nested
            https://vrchat.com/home/avatar/avtr_invalid/extra
            World: https://vrchat.com/home/launch?instanceId=12345&worldId=wrld_sample-1
            Avatar: https://vrchat.com/home/avatar/avtr_sample-1
            """.trimIndent(),
        )

        val confirmation = assertIs<OfficialLinkPromptState.ClipboardConfirmation>(
            controller.state.value,
        )
        assertEquals(OfficialLinkType.World, confirmation.operation.target.type)
        assertEquals("wrld_sample-1", confirmation.operation.target.id)
    }

    @Test
    fun externalLinkSuppressesClipboardInspectionForTheSameForegroundEvent() {
        val gate = OfficialLinkClipboardInspectionGate()

        assertFalse(
            gate.shouldInspect(
                foregroundGeneration = 1,
                isAuthenticated = true,
                hasExternalRequest = true,
                clipboardReadingEnabled = true,
            ),
        )
        assertFalse(
            gate.shouldInspect(
                foregroundGeneration = 1,
                isAuthenticated = true,
                hasExternalRequest = false,
                clipboardReadingEnabled = true,
            ),
        )
        assertTrue(
            gate.shouldInspect(
                foregroundGeneration = 2,
                isAuthenticated = true,
                hasExternalRequest = false,
                clipboardReadingEnabled = true,
            ),
        )
    }

    @Test
    fun authenticationDoesNotConsumeAClipboardInspection() {
        val gate = OfficialLinkClipboardInspectionGate()

        assertFalse(
            gate.shouldInspect(
                foregroundGeneration = 1,
                isAuthenticated = false,
                hasExternalRequest = false,
                clipboardReadingEnabled = true,
            ),
        )
        assertTrue(
            gate.shouldInspect(
                foregroundGeneration = 1,
                isAuthenticated = true,
                hasExternalRequest = false,
                clipboardReadingEnabled = true,
            ),
        )
        assertFalse(
            gate.shouldInspect(
                foregroundGeneration = 1,
                isAuthenticated = true,
                hasExternalRequest = false,
                clipboardReadingEnabled = true,
            ),
        )
    }

    @Test
    fun enablingClipboardReadingInspectsImmediatelyAndCanBeRepeatedInOneForeground() {
        val gate = OfficialLinkClipboardInspectionGate()

        assertFalse(
            gate.shouldInspect(
                foregroundGeneration = 1,
                isAuthenticated = true,
                hasExternalRequest = false,
                clipboardReadingEnabled = false,
            ),
        )
        assertTrue(
            gate.shouldInspect(
                foregroundGeneration = 1,
                isAuthenticated = true,
                hasExternalRequest = false,
                clipboardReadingEnabled = true,
            ),
        )
        assertFalse(
            gate.shouldInspect(
                foregroundGeneration = 1,
                isAuthenticated = true,
                hasExternalRequest = false,
                clipboardReadingEnabled = false,
            ),
        )
        assertTrue(
            gate.shouldInspect(
                foregroundGeneration = 1,
                isAuthenticated = true,
                hasExternalRequest = false,
                clipboardReadingEnabled = true,
            ),
        )
    }

    @Test
    fun appSharedLinkIsAlreadyInspectedButAnotherClipboardLinkStillPrompts() = runTest {
        val controller = OfficialLinkPromptController<String>(
            scope = this,
            resolve = { Result.success("resolved") },
            onResolved = {},
            onExternalConsumed = {},
        )
        controller.updateAuthentication(true)
        controller.markClipboardInspected("https://vrchat.com/home/user/usr_shared")

        controller.inspectClipboard("https://www.vrchat.com/home/user/usr_shared?ref=share")
        assertEquals(OfficialLinkPromptState.Idle, controller.state.value)

        controller.inspectClipboard("https://vrchat.com/home/world/wrld_external")
        val confirmation = assertIs<OfficialLinkPromptState.ClipboardConfirmation>(
            controller.state.value,
        )
        assertEquals(OfficialLinkType.World, confirmation.operation.target.type)
        assertEquals("wrld_external", confirmation.operation.target.id)
    }

    @Test
    fun recreatedControllerKeepsTheClipboardConfirmation() = runTest {
        val firstController = OfficialLinkPromptController<String>(
            scope = this,
            resolve = { Result.success("resolved") },
            onResolved = {},
            onExternalConsumed = {},
        )
        firstController.updateAuthentication(true)
        val url = "https://vrchat.com/home/user/usr_saved"
        firstController.inspectClipboard(url)
        assertIs<OfficialLinkPromptState.ClipboardConfirmation>(firstController.state.value)

        val recreatedController = OfficialLinkPromptController<String>(
            scope = this,
            resolve = { Result.success("resolved") },
            onResolved = {},
            onExternalConsumed = {},
            initialSnapshot = firstController.snapshot()
                .toSaveableValues()
                .toPromptSnapshot(),
        )
        recreatedController.updateAuthentication(true)

        assertIs<OfficialLinkPromptState.ClipboardConfirmation>(recreatedController.state.value)
    }

    @Test
    fun recreatedControllerTurnsInterruptedClipboardResolutionBackIntoConfirmation() = runTest {
        val completion = CompletableDeferred<Result<String>>()
        val firstController = OfficialLinkPromptController(
            scope = this,
            resolve = { completion.await() },
            onResolved = {},
            onExternalConsumed = {},
        )
        firstController.updateAuthentication(true)
        firstController.inspectClipboard("https://vrchat.com/home/user/usr_saved")
        firstController.confirmClipboard()
        runCurrent()
        val snapshot = firstController.snapshot()
            .toSaveableValues()
            .toPromptSnapshot()
        firstController.updateAuthentication(false)

        val recreatedController = OfficialLinkPromptController<String>(
            scope = this,
            resolve = { Result.success("resolved") },
            onResolved = {},
            onExternalConsumed = {},
            initialSnapshot = snapshot,
        )
        recreatedController.updateAuthentication(true)

        assertIs<OfficialLinkPromptState.ClipboardConfirmation>(recreatedController.state.value)
    }

    @Test
    fun recreatedControllerKeepsClipboardFailureRetryable() = runTest {
        val firstController = OfficialLinkPromptController<String>(
            scope = this,
            resolve = { Result.failure(IllegalStateException("network")) },
            onResolved = {},
            onExternalConsumed = {},
        )
        firstController.updateAuthentication(true)
        firstController.inspectClipboard("https://vrchat.com/home/world/wrld_saved")
        firstController.confirmClipboard()
        runCurrent()
        val snapshot = firstController.snapshot()
            .toSaveableValues()
            .toPromptSnapshot()

        val recreatedController = OfficialLinkPromptController<String>(
            scope = this,
            resolve = { Result.success("resolved") },
            onResolved = {},
            onExternalConsumed = {},
            initialSnapshot = snapshot,
        )
        recreatedController.updateAuthentication(true)

        val failure = assertIs<OfficialLinkPromptState.Failure>(recreatedController.state.value)
        assertEquals(OfficialLinkType.World, failure.operation?.target?.type)
    }

    @Test
    fun recreatedExternalFailureRebindsTheInboxRequestWithoutAutomaticRetry() = runTest {
        val url = "https://vrchat.com/home/user/usr_saved"
        val firstController = OfficialLinkPromptController<String>(
            scope = this,
            resolve = { Result.failure(IllegalStateException("network")) },
            onResolved = {},
            onExternalConsumed = {},
        )
        firstController.updateAuthentication(true)
        firstController.openExternal(OfficialLinkRequest(1, url))
        runCurrent()
        val snapshot = firstController.snapshot()
            .toSaveableValues()
            .toPromptSnapshot()

        var resolveCount = 0
        val resolved = mutableListOf<String>()
        val consumed = mutableListOf<OfficialLinkRequest>()
        val recreatedController = OfficialLinkPromptController(
            scope = this,
            resolve = {
                resolveCount++
                Result.success("resolved")
            },
            onResolved = resolved::add,
            onExternalConsumed = consumed::add,
            initialSnapshot = snapshot,
        )
        recreatedController.updateAuthentication(true)
        val restoredRequest = OfficialLinkRequest(7, url)
        recreatedController.openExternal(restoredRequest)

        val failure = assertIs<OfficialLinkPromptState.Failure>(recreatedController.state.value)
        assertEquals(7, failure.operation?.externalRequest?.id)
        assertEquals(0, resolveCount)

        recreatedController.retry()
        runCurrent()

        assertEquals(1, resolveCount)
        assertEquals(listOf("resolved"), resolved)
        assertEquals(listOf(restoredRequest), consumed)
    }

    @Test
    fun reopeningTheSameExternalLinkAfterFailureStartsANewResolution() = runTest {
        val url = "https://vrchat.com/home/user/usr_reopened"
        var resolveCount = 0
        val resolved = mutableListOf<String>()
        val consumed = mutableListOf<OfficialLinkRequest>()
        val controller = OfficialLinkPromptController(
            scope = this,
            resolve = {
                resolveCount++
                if (resolveCount == 1) {
                    Result.failure(IllegalStateException("network"))
                } else {
                    Result.success("resolved")
                }
            },
            onResolved = resolved::add,
            onExternalConsumed = consumed::add,
        )
        controller.updateAuthentication(true)
        controller.openExternal(OfficialLinkRequest(1, url))
        runCurrent()
        assertIs<OfficialLinkPromptState.Failure>(controller.state.value)

        val reopenedRequest = OfficialLinkRequest(2, url)
        controller.openExternal(reopenedRequest)
        runCurrent()

        assertEquals(2, resolveCount)
        assertEquals(listOf("resolved"), resolved)
        assertEquals(listOf(reopenedRequest), consumed)
        assertEquals(OfficialLinkPromptState.Idle, controller.state.value)
    }

    @Test
    fun newerExternalRequestCancelsTheOldResolutionAndWinsNavigation() = runTest {
        val firstStarted = CompletableDeferred<Unit>()
        val firstCancelled = CompletableDeferred<Unit>()
        val firstCompletion = CompletableDeferred<Result<String>>()
        val secondCompletion = CompletableDeferred<Result<String>>()
        val resolved = mutableListOf<String>()
        val consumed = mutableListOf<OfficialLinkRequest>()
        val controller = OfficialLinkPromptController(
            scope = this,
            resolve = { target ->
                when (target.type) {
                    OfficialLinkType.User -> try {
                        firstStarted.complete(Unit)
                        firstCompletion.await()
                    } finally {
                        firstCancelled.complete(Unit)
                    }
                    OfficialLinkType.World -> secondCompletion.await()
                    else -> error("Unexpected target: $target")
                }
            },
            onResolved = resolved::add,
            onExternalConsumed = consumed::add,
        )
        controller.updateAuthentication(true)
        val first = OfficialLinkRequest(1, "https://vrchat.com/home/user/usr_first")
        val second = OfficialLinkRequest(2, "https://vrchat.com/home/world/wrld_second")

        controller.openExternal(first)
        firstStarted.await()
        controller.openExternal(second)
        runCurrent()

        assertTrue(firstCancelled.isCompleted)
        secondCompletion.complete(Result.success("second"))
        runCurrent()

        assertEquals(listOf("second"), resolved)
        assertEquals(listOf(second), consumed)
        assertEquals(OfficialLinkPromptState.Idle, controller.state.value)
    }

    @Test
    fun logoutCancelsResolutionWithoutConsumingOrNavigating() = runTest {
        val started = CompletableDeferred<Unit>()
        val cancelled = CompletableDeferred<Unit>()
        val completion = CompletableDeferred<Result<String>>()
        val resolved = mutableListOf<String>()
        val consumed = mutableListOf<OfficialLinkRequest>()
        val controller = OfficialLinkPromptController(
            scope = this,
            resolve = {
                try {
                    started.complete(Unit)
                    completion.await()
                } finally {
                    cancelled.complete(Unit)
                }
            },
            onResolved = resolved::add,
            onExternalConsumed = consumed::add,
        )
        controller.updateAuthentication(true)
        controller.openExternal(
            OfficialLinkRequest(1, "https://vrchat.com/home/user/usr_first"),
        )
        started.await()

        controller.updateAuthentication(false)
        runCurrent()

        assertTrue(cancelled.isCompleted)
        assertTrue(resolved.isEmpty())
        assertTrue(consumed.isEmpty())
        assertEquals(OfficialLinkPromptState.Idle, controller.state.value)
    }

    @Test
    fun sourceRequestChangeRejectsAResultBeforeTheControllerReceivesTheNewRequest() = runTest {
        val started = CompletableDeferred<Unit>()
        val completion = CompletableDeferred<Result<String>>()
        val resolved = mutableListOf<String>()
        val consumed = mutableListOf<OfficialLinkRequest>()
        var currentExternalRequestId: Long? = 1L
        val controller = OfficialLinkPromptController(
            scope = this,
            resolve = {
                started.complete(Unit)
                completion.await()
            },
            onResolved = resolved::add,
            onExternalConsumed = consumed::add,
            isOperationCurrent = { operation ->
                operation.externalRequest?.id == currentExternalRequestId
            },
        )
        controller.updateAuthentication(true)
        controller.openExternal(
            OfficialLinkRequest(1, "https://vrchat.com/home/user/usr_first"),
        )
        started.await()

        currentExternalRequestId = 2L
        completion.complete(Result.success("stale"))
        runCurrent()

        assertTrue(resolved.isEmpty())
        assertTrue(consumed.isEmpty())
    }

    @Test
    fun sourceLogoutRejectsAResultBeforeTheControllerReceivesAuthenticationUpdate() = runTest {
        val started = CompletableDeferred<Unit>()
        val completion = CompletableDeferred<Result<String>>()
        val resolved = mutableListOf<String>()
        val consumed = mutableListOf<OfficialLinkRequest>()
        var sourceIsAuthenticated = true
        val controller = OfficialLinkPromptController(
            scope = this,
            resolve = {
                started.complete(Unit)
                completion.await()
            },
            onResolved = resolved::add,
            onExternalConsumed = consumed::add,
            isOperationCurrent = { sourceIsAuthenticated },
        )
        controller.updateAuthentication(true)
        controller.openExternal(
            OfficialLinkRequest(1, "https://vrchat.com/home/user/usr_first"),
        )
        started.await()

        sourceIsAuthenticated = false
        completion.complete(Result.success("stale"))
        runCurrent()

        assertTrue(resolved.isEmpty())
        assertTrue(consumed.isEmpty())
    }

    @Test
    fun aNewClipboardTargetReplacesExternalFailureAndClearsTheOldError() = runTest {
        val consumed = mutableListOf<OfficialLinkRequest>()
        val controller = OfficialLinkPromptController<String>(
            scope = this,
            resolve = { Result.failure(IllegalStateException("network")) },
            onResolved = {},
            onExternalConsumed = consumed::add,
        )
        controller.updateAuthentication(true)
        val external = OfficialLinkRequest(
            1,
            "https://vrchat.com/home/user/usr_external",
        )
        controller.openExternal(external)
        runCurrent()
        assertIs<OfficialLinkPromptState.Failure>(controller.state.value)

        controller.inspectClipboard("https://vrchat.com/home/world/wrld_clipboard")
        val confirmation = assertIs<OfficialLinkPromptState.ClipboardConfirmation>(
            controller.state.value,
        )

        assertEquals(OfficialLinkType.World, confirmation.operation.target.type)
        assertEquals(listOf(external), consumed)

        controller.confirmClipboard()
        runCurrent()
        assertIs<OfficialLinkPromptState.Failure>(controller.state.value)

        controller.inspectClipboard("https://vrchat.com/home/group/grp_new")
        val nextConfirmation = assertIs<OfficialLinkPromptState.ClipboardConfirmation>(
            controller.state.value,
        )
        assertEquals(OfficialLinkType.Group, nextConfirmation.operation.target.type)
    }

    @Test
    fun attributionIsReportedOnceWhenALinkIsActuallyOpened() = runTest {
        val opened = mutableListOf<Pair<OfficialLinkEntry, String?>>()
        val controller = OfficialLinkPromptController<String>(
            scope = this,
            resolve = { Result.success("resolved") },
            onResolved = {},
            onExternalConsumed = {},
            onOpened = { _, entry, url -> opened += entry to url },
        )
        controller.updateAuthentication(true)

        val link = "https://vrchat.com/home/user/usr_link"
        controller.openExternal(OfficialLinkRequest(1, link))
        val scanned = "https://vrcm-team.github.io/home/world/wrld_scan?src=qr"
        controller.openExternal(OfficialLinkRequest(2, scanned, OfficialLinkEntry.Scan))
        runCurrent()

        // A link noticed in the clipboard is only a suggestion until the user confirms it.
        controller.inspectClipboard("https://vrchat.com/home/group/grp_clip")
        runCurrent()
        assertEquals(listOf<Pair<OfficialLinkEntry, String?>>(OfficialLinkEntry.Link to link, OfficialLinkEntry.Scan to scanned), opened)

        controller.confirmClipboard()
        runCurrent()
        assertEquals(OfficialLinkEntry.Clipboard to null, opened.last())
        assertEquals(3, opened.size)
    }
}
