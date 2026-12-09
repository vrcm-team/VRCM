package io.github.vrcmteam.vrcm.presentation.screens.inventory

import androidx.lifecycle.ViewModelStore
import com.russhwolf.settings.MapSettings
import io.github.vrcmteam.vrcm.core.shared.AccountSessionToken
import io.github.vrcmteam.vrcm.network.api.inventory.InventoryItemType
import io.github.vrcmteam.vrcm.network.api.inventory.InventorySortOrder
import io.github.vrcmteam.vrcm.network.api.inventory.data.InventoryConsumeResultData
import io.github.vrcmteam.vrcm.network.api.inventory.data.InventoryData
import io.github.vrcmteam.vrcm.network.api.inventory.data.InventoryItemData
import io.github.vrcmteam.vrcm.storage.AccountCacheManager
import io.github.vrcmteam.vrcm.storage.InMemoryFriendListCacheStore
import io.github.vrcmteam.vrcm.storage.InMemoryUserProfileCacheStore
import io.github.vrcmteam.vrcm.storage.InventoryPageCacheStore
import io.github.vrcmteam.vrcm.storage.NoOpFriendActivityCacheStore
import io.github.vrcmteam.vrcm.storage.meetup.MeetupCardAssetStore
import io.github.vrcmteam.vrcm.storage.meetup.MeetupCardConfigDao
import io.github.vrcmteam.vrcm.testing.MainDispatcherTest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class InventoryScreenModelTest : MainDispatcherTest() {
    private val models = mutableListOf<InventoryScreenModel>()

    @AfterTest
    fun disposeModels() {
        models.toList().forEach(::closeModel)
    }

    @Test
    fun filtersResetThePageAndReachTheSourceAsServerQueries() = runTest {
        val token = AccountSessionToken("usr_a", 1L)
        val source = FakeInventorySource(token)
        source.handler = { requestToken, request ->
            val id = request.filters.type?.value ?: "all"
            pageResponse(requestToken, listOf(item("inv_$id")), totalCount = 1)
        }
        val model = model(source, pageSize = 20)
        advanceUntilIdle()

        model.selectType(InventoryItemType.Prop)
        model.selectArchived(InventoryArchivedFilter.Archived)
        model.selectOrder(InventorySortOrder.OldestCreated)
        advanceUntilIdle()

        val latestRequest = source.requests.last().second
        assertEquals(0, latestRequest.offset)
        assertEquals(InventoryItemType.Prop, latestRequest.filters.type)
        assertEquals(InventoryArchivedFilter.Archived, latestRequest.filters.archived)
        assertEquals(InventorySortOrder.OldestCreated, latestRequest.filters.order)
        assertEquals(
            listOf("inv_prop"),
            assertIs<InventoryScreenState.Content>(model.state.value).items.map { it.id },
        )
    }

    @Test
    fun repeatedLoadMoreWhileInFlightCreatesOneRequestAndMergesOverlap() = runTest {
        val token = AccountSessionToken("usr_a", 1L)
        val source = FakeInventorySource(token)
        val pageStarted = CompletableDeferred<Unit>()
        val releasePage = CompletableDeferred<Unit>()
        source.handler = { requestToken, request ->
            if (request.offset == 0) {
                pageResponse(requestToken, listOf(item("inv_1"), item("inv_2")), totalCount = 3)
            } else {
                pageStarted.complete(Unit)
                releasePage.await()
                pageResponse(requestToken, listOf(item("inv_2"), item("inv_3")), totalCount = 3)
            }
        }
        val model = model(source, pageSize = 2)
        advanceUntilIdle()

        model.loadMore()
        pageStarted.await()
        model.loadMore()

        assertEquals(listOf(0, 2), source.requests.map { it.second.offset })
        assertTrue(assertIs<InventoryScreenState.Content>(model.state.value).isLoadingMore)

        releasePage.complete(Unit)
        advanceUntilIdle()

        val content = assertIs<InventoryScreenState.Content>(model.state.value)
        assertEquals(listOf("inv_1", "inv_2", "inv_3"), content.items.map { it.id })
        assertFalse(content.hasMore)
        assertFalse(content.isLoadingMore)
    }

    @Test
    fun loadMoreFailureRetriesTheSameServerOffset() = runTest {
        val token = AccountSessionToken("usr_a", 1L)
        val source = FakeInventorySource(token)
        var appendAttempts = 0
        source.handler = { requestToken, request ->
            if (request.offset == 0) {
                pageResponse(requestToken, listOf(item("inv_1"), item("inv_2")), totalCount = 3)
            } else if (appendAttempts++ == 0) {
                AuthenticatedInventoryPage(Result.failure(IllegalStateException("unavailable")), requestToken)
            } else {
                pageResponse(requestToken, listOf(item("inv_3")), totalCount = 3)
            }
        }
        val model = model(source, pageSize = 2)
        advanceUntilIdle()

        model.loadMore()
        advanceUntilIdle()
        assertTrue(assertIs<InventoryScreenState.Content>(model.state.value).loadMoreError)

        model.retryLoadMore()
        advanceUntilIdle()

        assertEquals(listOf(0, 2, 2), source.requests.map { it.second.offset })
        val content = assertIs<InventoryScreenState.Content>(model.state.value)
        assertEquals(listOf("inv_1", "inv_2", "inv_3"), content.items.map { it.id })
        assertFalse(content.loadMoreError)
    }

    @Test
    fun reopeningShowsTheCachedPageWhileRefreshIsPendingAndKeepsItOnFailure() = runTest {
        val token = AccountSessionToken("usr_a", 1L)
        val cacheManager = accountCacheManager()
        val source = FakeInventorySource(token)
        source.handler = { requestToken, _ ->
            pageResponse(requestToken, listOf(item("inv_old")), totalCount = 2)
        }
        val opened = model(source, pageSize = 1, cacheManager = cacheManager)
        advanceUntilIdle()
        closeModel(opened)

        val offlineRefresh = CompletableDeferred<Unit>()
        source.handler = { requestToken, _ ->
            offlineRefresh.await()
            AuthenticatedInventoryPage(Result.failure(IllegalStateException("offline")), requestToken)
        }
        val reopened = model(source, pageSize = 1, cacheManager = cacheManager)
        advanceUntilIdle()
        val cached = assertIs<InventoryScreenState.Content>(reopened.state.value)
        assertEquals(listOf(item("inv_old")), cached.items)
        assertTrue(cached.isRefreshing)

        offlineRefresh.complete(Unit)
        advanceUntilIdle()
        val offline = assertIs<InventoryScreenState.Content>(reopened.state.value)
        assertEquals(cached.items, offline.items)
        assertTrue(offline.refreshError)
        assertFalse(offline.isRefreshing)

        source.handler = { requestToken, _ ->
            pageResponse(requestToken, emptyList(), totalCount = 0)
        }
        reopened.retry()
        advanceUntilIdle()
        assertTrue(assertIs<InventoryScreenState.Content>(reopened.state.value).items.isEmpty())
        closeModel(reopened)

        val nextRefresh = CompletableDeferred<Unit>()
        source.handler = { requestToken, _ ->
            nextRefresh.await()
            pageResponse(requestToken, listOf(item("inv_new")), totalCount = 1)
        }
        val reopenedAgain = model(source, pageSize = 1, cacheManager = cacheManager)
        advanceUntilIdle()
        assertTrue(assertIs<InventoryScreenState.Content>(reopenedAgain.state.value).items.isEmpty())
        nextRefresh.complete(Unit)
        advanceUntilIdle()
        assertEquals(listOf(item("inv_new")), assertIs<InventoryScreenState.Content>(reopenedAgain.state.value).items)
    }

    @Test
    fun cachedInventoryOnlyRestoresForTheMatchingAccountAndFilters() = runTest {
        val tokenA = AccountSessionToken("usr_a", 1L)
        val tokenB = AccountSessionToken("usr_b", 2L)
        val cacheManager = accountCacheManager()
        val source = FakeInventorySource(tokenA)
        source.handler = { requestToken, _ ->
            pageResponse(requestToken, listOf(item("inv_a")), totalCount = 1)
        }
        val opened = model(source, cacheManager = cacheManager)
        advanceUntilIdle()
        closeModel(opened)

        val pending = CompletableDeferred<Unit>()
        source.handler = { requestToken, _ ->
            pending.await()
            pageResponse(requestToken, listOf(item("inv_b")), totalCount = 1)
        }
        val reopened = model(source, cacheManager = cacheManager)
        advanceUntilIdle()
        assertEquals(listOf(item("inv_a")), assertIs<InventoryScreenState.Content>(reopened.state.value).items)

        reopened.selectArchived(InventoryArchivedFilter.Archived)
        advanceUntilIdle()
        assertIs<InventoryScreenState.Loading>(reopened.state.value)
        reopened.selectArchived(InventoryArchivedFilter.Active)
        advanceUntilIdle()
        assertEquals(listOf(item("inv_a")), assertIs<InventoryScreenState.Content>(reopened.state.value).items)

        source.sessionTokens.value = tokenB
        advanceUntilIdle()
        assertIs<InventoryScreenState.Loading>(reopened.state.value)
        pending.complete(Unit)
        advanceUntilIdle()
        assertEquals(listOf(item("inv_b")), assertIs<InventoryScreenState.Content>(reopened.state.value).items)
    }

    @Test
    fun failedRefreshKeepsContentAndRetryReplacesIt() = runTest {
        val token = AccountSessionToken("usr_a", 1L)
        val source = FakeInventorySource(token)
        var attempts = 0
        source.handler = { requestToken, _ ->
            when (attempts++) {
                0 -> pageResponse(requestToken, listOf(item("inv_old")), totalCount = 1)
                1 -> AuthenticatedInventoryPage(
                    Result.failure(IllegalStateException("refresh unavailable")),
                    requestToken,
                )
                else -> pageResponse(requestToken, listOf(item("inv_new")), totalCount = 1)
            }
        }
        val model = model(source)
        advanceUntilIdle()

        model.refresh()
        advanceUntilIdle()
        val failed = assertIs<InventoryScreenState.Content>(model.state.value)
        assertEquals(listOf("inv_old"), failed.items.map { it.id })
        assertTrue(failed.refreshError)

        model.retry()
        advanceUntilIdle()
        val refreshed = assertIs<InventoryScreenState.Content>(model.state.value)
        assertEquals(listOf("inv_new"), refreshed.items.map { it.id })
        assertFalse(refreshed.refreshError)
    }

    @Test
    fun failedRefreshKeepsThePagingCursorForDisplayedContent() = runTest {
        val token = AccountSessionToken("usr_a", 1L)
        val source = FakeInventorySource(token)
        var initialRequests = 0
        source.handler = { requestToken, request ->
            when {
                request.offset == 0 && initialRequests++ == 0 -> pageResponse(
                    requestToken,
                    listOf(item("inv_1"), item("inv_2")),
                    totalCount = 3,
                )
                request.offset == 0 -> AuthenticatedInventoryPage(
                    Result.failure(IllegalStateException("refresh unavailable")),
                    requestToken,
                )
                else -> pageResponse(requestToken, listOf(item("inv_3")), totalCount = 3)
            }
        }
        val model = model(source, pageSize = 2)
        advanceUntilIdle()

        model.refresh()
        advanceUntilIdle()
        model.loadMore()
        advanceUntilIdle()

        assertEquals(listOf(0, 0, 2), source.requests.map { it.second.offset })
        assertEquals(
            listOf("inv_1", "inv_2", "inv_3"),
            assertIs<InventoryScreenState.Content>(model.state.value).items.map { it.id },
        )
    }

    @Test
    fun lateOldAccountRequestCannotOverwriteTheNewAccount() = runTest {
        val tokenA = AccountSessionToken("usr_a", 1L)
        val tokenB = AccountSessionToken("usr_b", 2L)
        val source = FakeInventorySource(tokenA)
        val requestAStarted = CompletableDeferred<Unit>()
        val releaseRequestA = CompletableDeferred<Unit>()
        source.handler = { requestToken, _ ->
            if (requestToken == tokenA) {
                requestAStarted.complete(Unit)
                releaseRequestA.await()
                pageResponse(requestToken, listOf(item("inv_a")), totalCount = 1)
            } else {
                pageResponse(requestToken, listOf(item("inv_b")), totalCount = 1)
            }
        }
        val model = model(source)
        requestAStarted.await()

        source.sessionTokens.value = tokenB
        advanceUntilIdle()
        releaseRequestA.complete(Unit)
        advanceUntilIdle()

        assertEquals(
            listOf("inv_b"),
            assertIs<InventoryScreenState.Content>(model.state.value).items.map { it.id },
        )
        assertEquals(listOf(tokenA, tokenB), source.requests.map { it.first })
    }

    @Test
    fun logoutClearsLoadedInventoryIntoSessionMissingState() = runTest {
        val token = AccountSessionToken("usr_a", 1L)
        val source = FakeInventorySource(token)
        source.handler = { requestToken, _ ->
            pageResponse(requestToken, listOf(item("inv_private")), totalCount = 1)
        }
        val model = model(source)
        advanceUntilIdle()
        assertIs<InventoryScreenState.Content>(model.state.value)

        source.sessionTokens.value = null
        advanceUntilIdle()

        assertIs<InventoryScreenState.SessionMissing>(model.state.value)
    }

    @Test
    fun openingInventoryLoadsCreditsForTheCurrentSession() = runTest {
        val token = AccountSessionToken("usr_a", 1L)
        val source = FakeInventorySource(token)
        source.creditsHandler = { requestToken ->
            creditsResponse(requestToken, balance = 2400)
        }

        val model = model(source)
        advanceUntilIdle()

        assertEquals(listOf(token), source.creditsRequests)
        assertEquals(CreditsBalanceState.Available(2400), model.creditsBalanceState.value)
    }

    @Test
    fun lateOldAccountCreditsCannotOverwriteTheNewAccountBalance() = runTest {
        val tokenA = AccountSessionToken("usr_a", 1L)
        val tokenB = AccountSessionToken("usr_b", 2L)
        val source = FakeInventorySource(tokenA)
        val requestAStarted = CompletableDeferred<Unit>()
        val releaseRequestA = CompletableDeferred<Unit>()
        source.creditsHandler = { requestToken ->
            if (requestToken == tokenA) {
                requestAStarted.complete(Unit)
                withContext(NonCancellable) { releaseRequestA.await() }
                creditsResponse(requestToken, balance = 100)
            } else {
                creditsResponse(requestToken, balance = 900)
            }
        }
        val model = model(source)
        requestAStarted.await()

        source.sessionTokens.value = tokenB
        advanceUntilIdle()
        assertEquals(CreditsBalanceState.Available(900), model.creditsBalanceState.value)

        releaseRequestA.complete(Unit)
        advanceUntilIdle()

        assertEquals(CreditsBalanceState.Available(900), model.creditsBalanceState.value)
        assertEquals(listOf(tokenA, tokenB), source.creditsRequests)
    }

    @Test
    fun unrelatedSameAccountTokenChangeReloadsAfterTheOldRequestFinishes() = runTest {
        val firstToken = AccountSessionToken("usr_a", 1L)
        val replacementToken = AccountSessionToken("usr_a", 2L)
        val source = FakeInventorySource(firstToken)
        val firstRequestStarted = CompletableDeferred<Unit>()
        val releaseFirstRequest = CompletableDeferred<Unit>()
        source.handler = { requestToken, _ ->
            if (requestToken == firstToken) {
                firstRequestStarted.complete(Unit)
                releaseFirstRequest.await()
                pageResponse(requestToken, listOf(item("inv_stale")), totalCount = 1)
            } else {
                pageResponse(requestToken, listOf(item("inv_current")), totalCount = 1)
            }
        }
        val model = model(source)
        firstRequestStarted.await()

        source.sessionTokens.value = replacementToken
        releaseFirstRequest.complete(Unit)
        advanceUntilIdle()

        assertEquals(listOf(firstToken, replacementToken), source.requests.map { it.first })
        assertEquals(
            listOf("inv_current"),
            assertIs<InventoryScreenState.Content>(model.state.value).items.map { it.id },
        )
    }

    @Test
    fun refreshedTokenFromUnauthorizedRetryCompletesWithoutDuplicateLoad() = runTest {
        val expired = AccountSessionToken("usr_a", 1L)
        val refreshed = AccountSessionToken("usr_a", 2L)
        val source = FakeInventorySource(expired)
        source.handler = { _, _ ->
            source.sessionTokens.value = refreshed
            pageResponse(refreshed, listOf(item("inv_after_retry")), totalCount = 1)
        }

        val model = model(source)
        advanceUntilIdle()

        assertEquals(1, source.requests.size)
        assertEquals(
            listOf("inv_after_retry"),
            assertIs<InventoryScreenState.Content>(model.state.value).items.map { it.id },
        )
    }

    @Test
    fun initialFailureCanRetryForTheCurrentSession() = runTest {
        val token = AccountSessionToken("usr_a", 1L)
        val source = FakeInventorySource(token)
        var attempts = 0
        source.handler = { requestToken, _ ->
            if (attempts++ == 0) {
                AuthenticatedInventoryPage(Result.failure(IllegalStateException("failed")), requestToken)
            } else {
                pageResponse(requestToken, listOf(item("inv_recovered")), totalCount = 1)
            }
        }
        val model = model(source)
        advanceUntilIdle()
        assertIs<InventoryScreenState.Error>(model.state.value)

        model.retry()
        advanceUntilIdle()

        assertEquals(
            listOf("inv_recovered"),
            assertIs<InventoryScreenState.Content>(model.state.value).items.map { it.id },
        )
    }

    @Test
    fun consumeBundleDeduplicatesInFlightClicksAndRefreshesListOnSuccess() = runTest {
        val token = AccountSessionToken("usr_a", 1L)
        val source = FakeInventorySource(token)
        val consumeStarted = CompletableDeferred<Unit>()
        val releaseConsume = CompletableDeferred<Unit>()
        var loadCount = 0
        source.handler = { requestToken, _ ->
            loadCount++
            val items = if (loadCount == 1) {
                listOf(InventoryItemData(id = "inv_bundle_1", name = "VRC+ Pack", itemType = "bundle"))
            } else {
                listOf(InventoryItemData(id = "inv_sticker_1", name = "Sticker", itemType = "sticker"))
            }
            pageResponse(requestToken, items, totalCount = 1)
        }
        source.consumeHandler = { requestToken, _ ->
            consumeStarted.complete(Unit)
            releaseConsume.await()
            AuthenticatedBundleConsume(Result.success(InventoryConsumeResultData(inventoryItemsCreated = 1)), requestToken)
        }
        val model = model(source)
        val events = mutableListOf<InventoryBundleActionEvent>()
        val collectJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            model.bundleActionEvents.collect { events += it }
        }
        advanceUntilIdle()

        model.consumeBundle("inv_bundle_1")
        consumeStarted.await()
        model.consumeBundle("inv_bundle_1")

        assertEquals(listOf("inv_bundle_1"), source.consumedBundleIds)
        assertTrue("inv_bundle_1" in model.consumingBundleIds.value)

        releaseConsume.complete(Unit)
        advanceUntilIdle()

        assertTrue(model.consumingBundleIds.value.isEmpty())
        assertEquals(
            listOf("inv_sticker_1"),
            assertIs<InventoryScreenState.Content>(model.state.value).items.map { it.id },
        )
        assertEquals(listOf<InventoryBundleActionEvent>(InventoryBundleActionEvent.Consumed), events)
        collectJob.cancel()
    }

    @Test
    fun externalInventoryChangedEventRefreshesOnlyMatchingAccount() = runTest {
        val token = AccountSessionToken("usr_a", 1L)
        val source = FakeInventorySource(token)
        val changedUsers = MutableSharedFlow<String>(extraBufferCapacity = 4)
        val model = InventoryScreenModel(source, pageSize = 20, inventoryChangedUserIds = changedUsers).also(models::add)
        advanceUntilIdle()
        assertEquals(1, source.requests.size)

        changedUsers.emit("usr_other")
        advanceUntilIdle()
        assertEquals(1, source.requests.size)

        changedUsers.emit("usr_a")
        advanceUntilIdle()
        assertEquals(2, source.requests.size)
    }

    @Test
    fun inventoryChangedArrivingDuringInFlightLoadQueuesFollowUpRefresh() = runTest {
        val token = AccountSessionToken("usr_a", 1L)
        val source = FakeInventorySource(token)
        val loadMoreStarted = CompletableDeferred<Unit>()
        val releaseLoadMore = CompletableDeferred<Unit>()
        var pageZeroLoads = 0
        source.handler = { requestToken, request ->
            if (request.offset == 0) {
                pageZeroLoads++
                val items = if (pageZeroLoads == 1) listOf(item("inv_old_1"), item("inv_old_2")) else listOf(item("inv_fresh"))
                pageResponse(requestToken, items, totalCount = if (pageZeroLoads == 1) 4 else 1)
            } else {
                loadMoreStarted.complete(Unit)
                releaseLoadMore.await()
                pageResponse(requestToken, listOf(item("inv_old_3")), totalCount = 4)
            }
        }
        val changedUsers = MutableSharedFlow<String>(extraBufferCapacity = 4)
        val model = InventoryScreenModel(source, pageSize = 2, inventoryChangedUserIds = changedUsers).also(models::add)
        advanceUntilIdle()

        model.loadMore()
        loadMoreStarted.await()
        changedUsers.emit("usr_a")
        releaseLoadMore.complete(Unit)
        advanceUntilIdle()

        assertEquals(2, pageZeroLoads)
        assertEquals(
            listOf("inv_fresh"),
            assertIs<InventoryScreenState.Content>(model.state.value).items.map { it.id },
        )
    }

    @Test
    fun accountSwitchDuringBundleConsumedCallbackSuppressesToastRefreshAndNewAccountFlagClear() = runTest {
        val tokenA = AccountSessionToken("usr_a", 1L)
        val tokenB = AccountSessionToken("usr_b", 2L)
        val source = FakeInventorySource(tokenA)
        val callbackStarted = CompletableDeferred<Unit>()
        val releaseCallback = CompletableDeferred<Unit>()
        val userBConsumeStarted = CompletableDeferred<Unit>()
        val releaseUserBConsume = CompletableDeferred<Unit>()

        source.handler = { requestToken, _ ->
            val items = listOf(InventoryItemData(id = "inv_shared", name = "Pack", itemType = "bundle"))
            pageResponse(requestToken, items, totalCount = 1)
        }
        source.consumeHandler = { requestToken, _ ->
            if (requestToken == tokenB) {
                userBConsumeStarted.complete(Unit)
                releaseUserBConsume.await()
            }
            AuthenticatedBundleConsume(Result.success(InventoryConsumeResultData(inventoryItemsCreated = 1)), requestToken)
        }
        val model = InventoryScreenModel(
            source = source,
            pageSize = 20,
            onBundleConsumed = { userId, _ ->
                if (userId == "usr_a") {
                    callbackStarted.complete(Unit)
                    releaseCallback.await()
                }
            },
        ).also(models::add)
        val events = mutableListOf<InventoryBundleActionEvent>()
        val collectJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            model.bundleActionEvents.collect { events += it }
        }
        advanceUntilIdle()

        model.consumeBundle("inv_shared")
        callbackStarted.await()

        // Switch to user B and start consuming the same bundle ID while user A's callback is still suspended.
        source.sessionTokens.value = tokenB
        advanceUntilIdle()
        val userBLoadsBeforeRelease = source.requests.count { it.first == tokenB }
        model.consumeBundle("inv_shared")
        userBConsumeStarted.await()
        assertTrue("inv_shared" in model.consumingBundleIds.value)

        // Release user A's suspended callback: must NOT emit Consumed, must NOT trigger extra reload for user B,
        // and must NOT clear user B's active consuming flag.
        releaseCallback.complete(Unit)
        advanceUntilIdle()

        assertTrue(events.isEmpty())
        assertEquals(userBLoadsBeforeRelease, source.requests.count { it.first == tokenB })
        assertTrue("inv_shared" in model.consumingBundleIds.value)

        releaseUserBConsume.complete(Unit)
        advanceUntilIdle()
        assertTrue(model.consumingBundleIds.value.isEmpty())
        assertEquals(listOf<InventoryBundleActionEvent>(InventoryBundleActionEvent.Consumed), events)
        collectJob.cancel()
    }

    private fun model(
        source: InventorySource,
        pageSize: Int = 20,
        cacheManager: AccountCacheManager? = null,
    ) = InventoryScreenModel(source, pageSize, accountCacheManager = cacheManager).also(models::add)

    private fun closeModel(model: InventoryScreenModel) {
        ViewModelStore().apply {
            put("inventory", model)
            clear()
        }
        models.remove(model)
    }

    private fun accountCacheManager() = AccountCacheManager(
        friendListCacheStore = InMemoryFriendListCacheStore(),
        userProfileCacheStore = InMemoryUserProfileCacheStore(),
        friendActivityStore = NoOpFriendActivityCacheStore,
        meetupCardConfigDao = MeetupCardConfigDao(MapSettings()),
        meetupCardAssetStore = MeetupCardAssetStore(FakeFileSystem(), "/meetup-assets".toPath()),
        inventoryPageCacheStore = InMemoryInventoryPageCacheStore(),
    )

    private fun item(id: String) = InventoryItemData(id = id, name = id)

    private fun pageResponse(
        token: AccountSessionToken,
        items: List<InventoryItemData>,
        totalCount: Int,
    ) = AuthenticatedInventoryPage(
        result = Result.success(InventoryData(items, totalCount)),
        sessionToken = token,
    )

    private fun creditsResponse(
        token: AccountSessionToken,
        balance: Long,
    ) = AuthenticatedCreditsBalance(
        result = Result.success(balance),
        sessionToken = token,
    )
}

private class InMemoryInventoryPageCacheStore : InventoryPageCacheStore {
    private val pages = mutableMapOf<Pair<String, String>, InventoryData>()

    override suspend fun load(userId: String, queryKey: String): InventoryData? = pages[userId to queryKey]

    override suspend fun save(userId: String, queryKey: String, page: InventoryData) {
        pages[userId to queryKey] = page
    }

    override suspend fun clear(userId: String) {
        pages.keys.removeAll { it.first == userId }
    }

    override suspend fun clearAll() = pages.clear()
}

private class FakeInventorySource(
    initialToken: AccountSessionToken?,
) : InventorySource {
    override val sessionTokens = MutableStateFlow(initialToken)
    val requests = mutableListOf<Pair<AccountSessionToken, InventoryPageRequest>>()
    val creditsRequests = mutableListOf<AccountSessionToken>()
    val consumedBundleIds = mutableListOf<String>()
    var handler: suspend (AccountSessionToken, InventoryPageRequest) -> AuthenticatedInventoryPage? =
        { token, _ ->
            AuthenticatedInventoryPage(Result.success(InventoryData()), token)
        }
    var creditsHandler: suspend (AccountSessionToken) -> AuthenticatedCreditsBalance? =
        { token -> AuthenticatedCreditsBalance(Result.success(0), token) }
    var consumeHandler: suspend (AccountSessionToken, String) -> AuthenticatedBundleConsume? =
        { token, _ -> AuthenticatedBundleConsume(Result.success(InventoryConsumeResultData()), token) }

    override fun isCurrentSession(token: AccountSessionToken): Boolean =
        sessionTokens.value == token

    override suspend fun loadPage(
        sessionToken: AccountSessionToken,
        request: InventoryPageRequest,
    ): AuthenticatedInventoryPage? {
        requests += sessionToken to request
        return handler(sessionToken, request)
    }

    override suspend fun loadCreditsBalance(
        sessionToken: AccountSessionToken,
    ): AuthenticatedCreditsBalance? {
        creditsRequests += sessionToken
        return creditsHandler(sessionToken)
    }

    override suspend fun consumeBundle(
        sessionToken: AccountSessionToken,
        inventoryItemId: String,
    ): AuthenticatedBundleConsume? {
        consumedBundleIds += inventoryItemId
        return consumeHandler(sessionToken, inventoryItemId)
    }
}
