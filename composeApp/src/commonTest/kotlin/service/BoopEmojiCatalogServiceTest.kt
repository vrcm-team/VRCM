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
import kotlin.test.assertFailsWith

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
    fun sameAccountReLoginDuringParallelLoadDoesNotStrandSiblingSectionInLoading() = runTest {
        val tokenV1 = AccountSessionToken(userId = "usr_a", generation = 1L)
        val tokenV2 = AccountSessionToken(userId = "usr_a", generation = 2L)
        var activeToken: AccountSessionToken? = tokenV1
        val customStarted = CompletableDeferred<Unit>()
        val customGate = CompletableDeferred<BoopCatalogFetchResult<List<BoopCustomEmojiOption>>>()
        val inventoryItem = BoopInventoryEmojiOption("inv_relogin", "Relogin", "https://img/inv.png")
        val customItem = BoopCustomEmojiOption("file_relogin", 1, "Custom", "https://img/file.png")
        val source = object : BoopEmojiCatalogSource {
            override suspend fun loadInventoryEmojis(
                sessionToken: AccountSessionToken,
            ): BoopCatalogFetchResult<List<BoopInventoryEmojiOption>> {
                // Simulates 401 auto re-login advancing generation for the same user.
                activeToken = tokenV2
                return BoopCatalogFetchResult.Completed(tokenV2, Result.success(listOf(inventoryItem)))
            }

            override suspend fun loadCustomEmojis(
                sessionToken: AccountSessionToken,
            ): BoopCatalogFetchResult<List<BoopCustomEmojiOption>> {
                return if (sessionToken == tokenV1) {
                    customStarted.complete(Unit)
                    customGate.await()
                } else {
                    BoopCatalogFetchResult.Completed(sessionToken, Result.success(listOf(customItem)))
                }
            }
        }
        val service = BoopEmojiCatalogService(
            source = source,
            currentSessionToken = { activeToken },
        )

        val job = launch(start = CoroutineStart.UNDISPATCHED) { service.ensureLoaded() }
        customStarted.await()

        // First case: sibling receives SessionChanged because its request carried tokenV1 while tokenV2 is active.
        customGate.complete(BoopCatalogFetchResult.SessionChanged)
        job.join()

        assertEquals("usr_a", service.state.value.userId)
        assertEquals(BoopCatalogSectionState.Loaded(listOf(inventoryItem)), service.state.value.inventory)
        assertEquals(BoopCatalogSectionState.Loaded(listOf(customItem)), service.state.value.custom)
    }

    @Test
    fun sameAccountReLoginAcceptsSiblingResponseReturningOlderGenerationToken() = runTest {
        val tokenV1 = AccountSessionToken(userId = "usr_a", generation = 1L)
        val tokenV2 = AccountSessionToken(userId = "usr_a", generation = 2L)
        var activeToken: AccountSessionToken? = tokenV1
        val customStarted = CompletableDeferred<Unit>()
        val customGate = CompletableDeferred<BoopCatalogFetchResult<List<BoopCustomEmojiOption>>>()
        val inventoryItem = BoopInventoryEmojiOption("inv_1", "Inv", "https://img/inv.png")
        val customItem = BoopCustomEmojiOption("file_1", 1, "Custom", "https://img/file.png")
        val source = object : BoopEmojiCatalogSource {
            override suspend fun loadInventoryEmojis(
                sessionToken: AccountSessionToken,
            ): BoopCatalogFetchResult<List<BoopInventoryEmojiOption>> {
                activeToken = tokenV2
                return BoopCatalogFetchResult.Completed(tokenV2, Result.success(listOf(inventoryItem)))
            }

            override suspend fun loadCustomEmojis(
                sessionToken: AccountSessionToken,
            ): BoopCatalogFetchResult<List<BoopCustomEmojiOption>> {
                customStarted.complete(Unit)
                return customGate.await()
            }
        }
        val service = BoopEmojiCatalogService(
            source = source,
            currentSessionToken = { activeToken },
        )

        val job = launch(start = CoroutineStart.UNDISPATCHED) { service.ensureLoaded() }
        customStarted.await()
        customGate.complete(BoopCatalogFetchResult.Completed(tokenV1, Result.success(listOf(customItem))))
        job.join()

        assertEquals(BoopCatalogSectionState.Loaded(listOf(inventoryItem)), service.state.value.inventory)
        assertEquals(BoopCatalogSectionState.Loaded(listOf(customItem)), service.state.value.custom)
    }

    @Test
    fun ensureLoadedRespectsTtlThenRefreshesSilentlyAndPreservesCacheOnFailure() = runTest {
        val token = AccountSessionToken(userId = "usr_a", generation = 1L)
        val initialCustom = BoopCustomEmojiOption("file_old", 1, "Old", "https://img/old.png")
        val freshCustom = BoopCustomEmojiOption("file_new", 1, "New", "https://img/new.png")
        val initialInventory = BoopInventoryEmojiOption("inv_1", "Inv", "https://img/inv.png")
        var currentTime = 1_000L
        val source = FakeBoopEmojiCatalogSource(
            inventoryResults = ArrayDeque(
                listOf(
                    BoopCatalogFetchResult.Completed(token, Result.success(listOf(initialInventory))),
                    BoopCatalogFetchResult.Completed(token, Result.failure(IllegalStateException("offline"))),
                ),
            ),
            customResults = ArrayDeque(
                listOf(
                    BoopCatalogFetchResult.Completed(token, Result.success(listOf(initialCustom))),
                    BoopCatalogFetchResult.Completed(token, Result.success(listOf(freshCustom, initialCustom))),
                ),
            ),
        )
        val service = BoopEmojiCatalogService(
            source = source,
            currentSessionToken = { token },
            silentRefreshTtlMillis = 60_000L,
            nowMillis = { currentTime },
        )

        service.ensureLoaded()
        assertEquals(BoopCatalogSectionState.Loaded(listOf(initialCustom)), service.state.value.custom)
        assertEquals(1, source.inventoryCalls)
        assertEquals(1, source.customCalls)

        // Within TTL, re-opening the dialog reuses cached sections without hitting the network again.
        currentTime += 30_000L
        service.ensureLoaded()
        assertEquals(1, source.inventoryCalls)
        assertEquals(1, source.customCalls)

        // Once TTL elapses, silent refresh updates custom while preserving cached inventory on failure.
        currentTime += 30_000L
        service.ensureLoaded()
        assertEquals(2, source.inventoryCalls)
        assertEquals(2, source.customCalls)
        assertEquals(BoopCatalogSectionState.Loaded(listOf(initialInventory)), service.state.value.inventory)
        assertEquals(BoopCatalogSectionState.Loaded(listOf(freshCustom, initialCustom)), service.state.value.custom)
    }

    @Test
    fun unexpectedSourceExceptionReleasesInFlightLockAndAllowsRetry() = runTest {
        val token = AccountSessionToken(userId = "usr_a", generation = 1L)
        val recovered = BoopInventoryEmojiOption("inv_ok", "Recovered", "https://img/ok.png")
        var attempts = 0
        val source = object : BoopEmojiCatalogSource {
            override suspend fun loadInventoryEmojis(
                sessionToken: AccountSessionToken,
            ): BoopCatalogFetchResult<List<BoopInventoryEmojiOption>> {
                attempts += 1
                if (attempts == 1) throw IllegalStateException("unexpected crash")
                return BoopCatalogFetchResult.Completed(sessionToken, Result.success(listOf(recovered)))
            }

            override suspend fun loadCustomEmojis(
                sessionToken: AccountSessionToken,
            ): BoopCatalogFetchResult<List<BoopCustomEmojiOption>> =
                BoopCatalogFetchResult.Completed(sessionToken, Result.success(emptyList()))
        }
        val service = BoopEmojiCatalogService(
            source = source,
            currentSessionToken = { token },
        )

        assertFailsWith<IllegalStateException> {
            service.retryInventory()
        }
        assertEquals(BoopCatalogSectionState.Error, service.state.value.inventory)

        service.retryInventory()
        assertEquals(BoopCatalogSectionState.Loaded(listOf(recovered)), service.state.value.inventory)
    }

    @Test
    fun sameAccountUnrecoverableSessionChangeMovesLoadingToErrorInsteadOfIdle() = runTest {
        val token = AccountSessionToken(userId = "usr_a", generation = 1L)
        val source = FakeBoopEmojiCatalogSource(
            inventoryResults = ArrayDeque(listOf(BoopCatalogFetchResult.SessionChanged)),
            customResults = ArrayDeque(listOf(BoopCatalogFetchResult.Completed(token, Result.success(emptyList())))),
        )
        val service = BoopEmojiCatalogService(
            source = source,
            currentSessionToken = { token },
        )

        service.ensureLoaded()
        assertEquals(BoopCatalogSectionState.Error, service.state.value.inventory)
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

        assertEquals("usr_b", service.state.value.userId)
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
