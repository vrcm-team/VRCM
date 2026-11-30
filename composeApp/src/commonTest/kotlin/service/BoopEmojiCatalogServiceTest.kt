package io.github.vrcmteam.vrcm.service

import io.github.vrcmteam.vrcm.core.shared.AccountSessionToken
import io.github.vrcmteam.vrcm.network.api.files.FileApi
import io.github.vrcmteam.vrcm.network.api.files.data.FileData
import io.github.vrcmteam.vrcm.network.api.files.data.FileStatus
import io.github.vrcmteam.vrcm.network.api.files.data.FileVersion
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class BoopEmojiCatalogServiceTest {
    @Test
    fun inventoryFailureDoesNotBlockCustomAndRetryOnlyReloadsFailedSection() = runTest {
        val token = AccountSessionToken(userId = "usr_a", generation = 1L)
        val inventoryItem = BoopInventoryEmojiOption("inv_1", "Wave", "https://img/inv_1.png")
        val customItem = BoopCustomEmojiOption("file_1", 2, "Custom", "https://img/file_1.png")
        val source = FakeBoopEmojiCatalogSource(
            inventoryResults = ArrayDeque(
                listOf(
                    BoopCatalogFetchResult.Completed(token, Result.failure(IllegalStateException("timeout"))),
                    BoopCatalogFetchResult.Completed(token, Result.success(listOf(inventoryItem))),
                ),
            ),
            customResults = ArrayDeque(
                listOf(
                    BoopCatalogFetchResult.Completed(token, Result.success(listOf(customItem))),
                ),
            ),
        )
        val service = BoopEmojiCatalogService(
            source = source,
            currentSessionToken = { token },
            isCurrentSession = { it == token },
        )

        service.ensureLoaded()
        assertEquals(BoopCatalogSectionState.Error, service.state.value.inventory)
        assertEquals(BoopCatalogSectionState.Loaded(listOf(customItem)), service.state.value.custom)
        assertEquals(1, source.inventoryCalls)
        assertEquals(1, source.customCalls)

        service.retryInventory()
        assertEquals(BoopCatalogSectionState.Loaded(listOf(inventoryItem)), service.state.value.inventory)
        assertEquals(BoopCatalogSectionState.Loaded(listOf(customItem)), service.state.value.custom)
        assertEquals(2, source.inventoryCalls)
        assertEquals(1, source.customCalls)
    }

    @Test
    fun accountSwitchDiscardsInFlightResultFromPreviousSession() = runTest {
        val tokenA = AccountSessionToken(userId = "usr_a", generation = 1L)
        val tokenB = AccountSessionToken(userId = "usr_b", generation = 2L)
        var activeToken: AccountSessionToken? = tokenA
        val inventoryStarted = CompletableDeferred<Unit>()
        val inventoryGate = CompletableDeferred<BoopCatalogFetchResult<List<BoopInventoryEmojiOption>>>()
        val source = object : BoopEmojiCatalogSource {
            override suspend fun loadInventoryEmojis(
                sessionToken: AccountSessionToken,
            ): BoopCatalogFetchResult<List<BoopInventoryEmojiOption>> {
                inventoryStarted.complete(Unit)
                return inventoryGate.await()
            }

            override suspend fun loadCustomEmojis(
                sessionToken: AccountSessionToken,
            ): BoopCatalogFetchResult<List<BoopCustomEmojiOption>> =
                BoopCatalogFetchResult.Completed(sessionToken, Result.success(emptyList()))
        }
        val service = BoopEmojiCatalogService(
            source = source,
            currentSessionToken = { activeToken },
            isCurrentSession = { it == activeToken },
        )

        val job = launch(start = CoroutineStart.UNDISPATCHED) { service.ensureLoaded() }
        inventoryStarted.await()

        activeToken = tokenB
        inventoryGate.complete(
            BoopCatalogFetchResult.Completed(
                sessionToken = tokenA,
                result = Result.success(listOf(BoopInventoryEmojiOption("inv_stale", "Stale", "https://img/stale.png"))),
            ),
        )
        job.join()

        assertEquals(tokenB, service.state.value.sessionToken)
        assertEquals(BoopCatalogSectionState.Idle, service.state.value.inventory)
    }

    @Test
    fun cancelledLoadResetsLoadingStateBackToIdleSoLaterOpenCanReload() = runTest {
        val token = AccountSessionToken(userId = "usr_a", generation = 1L)
        val started = CompletableDeferred<Unit>()
        val neverFinishes = CompletableDeferred<BoopCatalogFetchResult<List<BoopCustomEmojiOption>>>()
        val customItem = BoopCustomEmojiOption("file_after", 1, "After", "https://img/after.png")
        var attempt = 0
        val source = object : BoopEmojiCatalogSource {
            override suspend fun loadInventoryEmojis(
                sessionToken: AccountSessionToken,
            ): BoopCatalogFetchResult<List<BoopInventoryEmojiOption>> =
                BoopCatalogFetchResult.Completed(sessionToken, Result.success(emptyList()))

            override suspend fun loadCustomEmojis(
                sessionToken: AccountSessionToken,
            ): BoopCatalogFetchResult<List<BoopCustomEmojiOption>> {
                attempt += 1
                return if (attempt == 1) {
                    started.complete(Unit)
                    neverFinishes.await()
                } else {
                    BoopCatalogFetchResult.Completed(sessionToken, Result.success(listOf(customItem)))
                }
            }
        }
        val service = BoopEmojiCatalogService(
            source = source,
            currentSessionToken = { token },
            isCurrentSession = { it == token },
        )

        val job = launch(start = CoroutineStart.UNDISPATCHED) { service.ensureLoaded() }
        started.await()
        assertEquals(BoopCatalogSectionState.Loading, service.state.value.custom)

        job.cancel()
        job.join()
        assertEquals(BoopCatalogSectionState.Idle, service.state.value.custom)

        service.ensureLoaded()
        assertEquals(BoopCatalogSectionState.Loaded(listOf(customItem)), service.state.value.custom)
    }

    @Test
    fun customEmojiMappingFiltersInvalidVersionsPicksLatestAndSortsNewestFirst() {
        val files = listOf(
            fileData(
                id = "file_old",
                name = "Old",
                versions = listOf(
                    FileVersion(version = 0, status = FileStatus.Complete, createdAt = "2025-01-01T00:00:00Z"),
                    FileVersion(version = 1, status = FileStatus.Complete, createdAt = "2025-02-01T00:00:00Z"),
                    FileVersion(
                        version = 2,
                        status = FileStatus.Complete,
                        createdAt = "2025-04-01T00:00:00Z",
                        deleted = true,
                    ),
                ),
            ),
            fileData(
                id = "file_deleted_only",
                name = "Deleted",
                versions = listOf(
                    FileVersion(
                        version = 1,
                        status = FileStatus.Complete,
                        createdAt = "2025-05-01T00:00:00Z",
                        deleted = true,
                    ),
                ),
            ),
            fileData(
                id = "file_new",
                name = " New ",
                versions = listOf(
                    FileVersion(version = 1, status = FileStatus.Complete, createdAt = "2025-01-10T00:00:00Z"),
                    FileVersion(version = 3, status = FileStatus.Complete, createdAt = "2025-03-01T00:00:00Z"),
                ),
            ),
        )

        val options = toCustomEmojiOptions(files)

        assertEquals(
            listOf(
                BoopCustomEmojiOption(
                    fileId = "file_new",
                    version = 3,
                    name = "New",
                    imageUrl = FileApi.imageUrl("file_new", 3, 256),
                ),
                BoopCustomEmojiOption(
                    fileId = "file_old",
                    version = 1,
                    name = "Old",
                    imageUrl = FileApi.imageUrl("file_old", 1, 256),
                ),
            ),
            options,
        )
    }

    private fun fileData(id: String, name: String, versions: List<FileVersion>) = FileData(
        id = id,
        name = name,
        ownerId = "usr_me",
        mimeType = "image/png",
        extension = ".png",
        animationStyle = null,
        tags = listOf("emoji"),
        versions = versions,
    )
}

private class FakeBoopEmojiCatalogSource(
    private val inventoryResults: ArrayDeque<BoopCatalogFetchResult<List<BoopInventoryEmojiOption>>>,
    private val customResults: ArrayDeque<BoopCatalogFetchResult<List<BoopCustomEmojiOption>>>,
) : BoopEmojiCatalogSource {
    var inventoryCalls: Int = 0
    var customCalls: Int = 0

    override suspend fun loadInventoryEmojis(
        sessionToken: AccountSessionToken,
    ): BoopCatalogFetchResult<List<BoopInventoryEmojiOption>> {
        inventoryCalls += 1
        return inventoryResults.removeFirst()
    }

    override suspend fun loadCustomEmojis(
        sessionToken: AccountSessionToken,
    ): BoopCatalogFetchResult<List<BoopCustomEmojiOption>> {
        customCalls += 1
        return customResults.removeFirst()
    }
}
