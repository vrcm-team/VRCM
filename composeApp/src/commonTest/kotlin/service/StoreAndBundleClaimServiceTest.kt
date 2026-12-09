package io.github.vrcmteam.vrcm.service

import io.github.vrcmteam.vrcm.core.shared.AccountSessionToken
import io.github.vrcmteam.vrcm.core.shared.AuthenticatedAccount
import io.github.vrcmteam.vrcm.network.api.attributes.AgeVerificationStatus
import io.github.vrcmteam.vrcm.network.api.attributes.UserStatus
import io.github.vrcmteam.vrcm.network.api.auth.data.CurrentUserData
import io.github.vrcmteam.vrcm.network.api.auth.data.Presence
import io.github.vrcmteam.vrcm.network.api.auth.data.SteamDetails
import io.github.vrcmteam.vrcm.network.api.economy.data.ProductListingData
import io.github.vrcmteam.vrcm.network.api.economy.data.ProductPurchaseData
import io.github.vrcmteam.vrcm.network.api.economy.data.PurchasedProductData
import io.github.vrcmteam.vrcm.network.api.economy.data.StoreShelfData
import io.github.vrcmteam.vrcm.network.api.inventory.data.InventoryConsumeResultData
import io.github.vrcmteam.vrcm.network.api.inventory.data.InventoryData
import io.github.vrcmteam.vrcm.network.api.inventory.data.InventoryItemData
import io.github.vrcmteam.vrcm.network.supports.VRCApiException
import io.github.vrcmteam.vrcm.service.data.AccountDto
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class StoreAndBundleClaimServiceTest {
    private val services = mutableListOf<StoreAndBundleClaimService>()

    @AfterTest
    fun closeServices() {
        services.forEach(StoreAndBundleClaimService::close)
        services.clear()
    }

    private fun createService(
        gateway: StoreAndBundleGateway,
        failureStore: StoreAndBundleFailureStore = InMemoryFailureStore(),
        storeIds: List<String> = listOf("store_1"),
        clock: () -> Long = { 1_000L },
        autoCheckIntervalMs: Long = StoreAndBundleClaimService.DEFAULT_AUTO_CHECK_INTERVAL_MS,
        failureRetryIntervalMs: Long = StoreAndBundleClaimService.DEFAULT_FAILURE_RETRY_INTERVAL_MS,
        ioDispatcher: kotlinx.coroutines.CoroutineDispatcher,
    ): StoreAndBundleClaimService = StoreAndBundleClaimService(
        gateway = gateway,
        failureStore = failureStore,
        storeIds = storeIds,
        clock = clock,
        autoCheckIntervalMs = autoCheckIntervalMs,
        failureRetryIntervalMs = failureRetryIntervalMs,
        ioDispatcher = ioDispatcher,
    ).also(services::add)
    @Test
    fun selectClaimableFreeListingsHandlesVrcPlusDiscountGiftingOwnershipAndDuplicates() {
        val shelves = listOf(
            StoreShelfData(
                id = "shelf_main",
                listings = listOf(
                    // Regular free item inside a free bundle -> hidden in favor of the bundle
                    ProductListingData(
                        id = "list_single",
                        displayName = "Single Sticker",
                        active = true,
                        priceTokens = 0,
                        productIds = listOf("p_1"),
                    ),
                    // Free bundle covering list_single + extra product
                    ProductListingData(
                        id = "list_bundle",
                        displayName = "  Starter Pack（Freeǃ） ",
                        active = true,
                        priceTokens = 0,
                        productIds = listOf("p_1", "p_2", "p_2", " "),
                    ),
                    // Duplicate listing with the exact same product set -> only first should remain
                    ProductListingData(
                        id = "list_bundle_dup",
                        displayName = "Duplicate Pack",
                        active = true,
                        priceTokens = 0,
                        productIds = listOf("p_2", "p_1"),
                    ),
                    // Paid normally, free for VRC+ supporters
                    ProductListingData(
                        id = "list_vrcplus",
                        displayName = "VRC+ Monthly Prop",
                        active = true,
                        priceTokens = 500,
                        vrcPlusDiscountPrice = 0,
                        productIds = listOf("p_plus"),
                    ),
                    // Free for everyone even if vrcPlusDiscountPrice carries a strange non-zero value
                    ProductListingData(
                        id = "list_regular_free_weird_discount",
                        displayName = "Always Free",
                        active = true,
                        priceTokens = 0,
                        vrcPlusDiscountPrice = 100,
                        productIds = listOf("p_always_free"),
                    ),
                    // Missing priceTokens must never be treated as free
                    ProductListingData(
                        id = "list_missing_price",
                        displayName = "Missing Price",
                        active = true,
                        priceTokens = null,
                        productIds = listOf("p_missing"),
                    ),
                    // Gifted TO current user -> owned
                    ProductListingData(
                        id = "list_received_gift",
                        displayName = "Received Gift",
                        active = true,
                        priceTokens = 0,
                        productIds = listOf("p_received"),
                    ),
                    // Gifted BY current user to a friend -> NOT owned by current user
                    ProductListingData(
                        id = "list_sent_gift",
                        displayName = "Sent Gift",
                        active = true,
                        priceTokens = 0,
                        productIds = listOf("p_sent"),
                    ),
                    // Inactive purchase should not count as owned
                    ProductListingData(
                        id = "list_refunded",
                        displayName = "Refunded Freebie",
                        active = true,
                        priceTokens = 0,
                        productIds = listOf("p_refunded"),
                    ),
                ),
            ),
        )
        val purchases = listOf(
            ProductPurchaseData(
                purchaseId = "pur_received",
                buyerId = "usr_friend",
                receiverId = "usr_me",
                listingId = "list_other",
                purchaseActive = true,
                products = listOf(PurchasedProductData(id = "p_received")),
            ),
            ProductPurchaseData(
                purchaseId = "pur_sent",
                buyerId = "usr_me",
                receiverId = "usr_friend",
                listingId = "list_sent_gift",
                purchaseActive = true,
                products = listOf(PurchasedProductData(id = "p_sent")),
            ),
            ProductPurchaseData(
                purchaseId = "pur_inactive",
                buyerId = "usr_me",
                listingId = "list_refunded",
                purchaseActive = false,
                products = listOf(PurchasedProductData(id = "p_refunded")),
            ),
        )

        val nonSupporter = selectClaimableFreeListings(
            shelves = shelves,
            purchases = purchases,
            userId = "usr_me",
            isVrcPlusSupporter = false,
        )
        assertEquals(
            listOf("list_bundle", "list_regular_free_weird_discount", "list_sent_gift", "list_refunded"),
            nonSupporter.map { it.id },
        )
        assertEquals("Starter Pack(Free!)", nonSupporter.first().displayName)
        assertFalse(nonSupporter.first().isVrcPlusFree)

        val supporter = selectClaimableFreeListings(
            shelves = shelves,
            purchases = purchases,
            userId = "usr_me",
            isVrcPlusSupporter = true,
        )
        assertEquals(
            listOf(
                "list_bundle",
                "list_vrcplus",
                "list_regular_free_weird_discount",
                "list_sent_gift",
                "list_refunded",
            ),
            supporter.map { it.id },
        )
        assertTrue(supporter.first { it.id == "list_vrcplus" }.isVrcPlusFree)
    }

    @Test
    fun selectClaimableBundlesFiltersKnownBugTemplateArchivedAndExcludedItems() {
        val items = listOf(
            InventoryItemData(
                id = "inv_buggy",
                templateId = StoreAndBundleClaimService.IGNORED_BUNDLE_TEMPLATE_IDS.first(),
                name = "October Open Beta Content Drop",
                itemType = "bundle",
            ),
            InventoryItemData(
                id = "inv_archived",
                templateId = "invt_valid",
                name = "Archived Pack",
                itemType = "bundle",
                isArchived = true,
            ),
            InventoryItemData(
                id = "inv_excluded",
                templateId = "invt_valid",
                name = "Failed Pack",
                itemType = "bundle",
            ),
            InventoryItemData(
                id = "inv_ok",
                templateId = "invt_valid",
                name = "VRC+ Drop",
                itemType = "bundle",
            ),
        )

        val selected = selectClaimableBundles(items, excludedBundleIds = setOf("inv_excluded"))
        assertEquals(listOf("inv_ok"), selected.map { it.id })
    }

    @Test
    fun claimingFreeItemsFollowsUpWithNewlyDroppedBundlesAndRespectsBundlePreference() = runTest {
        val session = session("usr_a", 1L)
        val gateway = FakeStoreAndBundleGateway(session.account.userId).apply {
            currentUser = currentUser("usr_a", isSupporter = true)
            shelvesByStore["store_1"] = listOf(
                StoreShelfData(
                    listings = listOf(
                        ProductListingData(
                            id = "list_free_pack",
                            displayName = "Free Pack",
                            active = true,
                            priceTokens = 0,
                            productIds = listOf("p_pack"),
                        ),
                    ),
                ),
            )
            bundles = listOf(
                InventoryItemData(id = "inv_existing_bundle", name = "Existing VRC+ Drop", itemType = "bundle"),
            )
            onClaimFreeListing = { listingId ->
                bundles = bundles + InventoryItemData(
                    id = "inv_new_drop",
                    name = "Newly Claimed Pack",
                    itemType = "bundle",
                )
                Result.success(ProductPurchaseData(purchaseId = "pur_$listingId", listingId = listingId, purchaseActive = true))
            }
        }
        val service = createService(
            gateway = gateway,
            ioDispatcher = UnconfinedTestDispatcher(testScheduler),
        )

        service.checkIfDue(session, checkFreeStore = true, checkBundles = true)

        val firstDialog = assertIs<StoreAndBundleDialog.FreeStoreItems>(service.state.value.activeDialog)
        assertEquals(listOf("list_free_pack"), firstDialog.listings.map { it.id })

        assertTrue(service.claimActiveFreeItems())

        val bundleDialog = assertIs<StoreAndBundleDialog.InventoryBundles>(service.state.value.activeDialog)
        assertEquals(listOf("inv_existing_bundle", "inv_new_drop"), bundleDialog.bundles.map { it.id })

        assertTrue(service.consumeActiveBundles())
        assertNull(service.state.value.activeDialog)
        assertEquals(listOf("inv_existing_bundle", "inv_new_drop"), gateway.consumedBundleIds)

        // When bundle alerts are disabled, automatic free store claim must NOT pop up bundle dialog.
        service.onPreferencesChanged(freeStoreEnabled = true, bundlesEnabled = false)
        gateway.shelvesByStore["store_1"] = listOf(
            StoreShelfData(
                listings = listOf(
                    ProductListingData(id = "list_free_2", displayName = "Free 2", active = true, priceTokens = 0),
                ),
            ),
        )
        gateway.bundles = listOf(
            InventoryItemData(id = "inv_ignored_auto", name = "Should Stay Silent", itemType = "bundle"),
        )
        service.syncSession(session("usr_b", 2L))
        gateway.activeUserId = "usr_b"
        gateway.currentUser = currentUser("usr_b", isSupporter = false)
        service.checkIfDue(session("usr_b", 2L), checkFreeStore = true, checkBundles = false)
        assertIs<StoreAndBundleDialog.FreeStoreItems>(service.state.value.activeDialog)
        assertTrue(service.claimActiveFreeItems())
        assertNull(service.state.value.activeDialog)
    }

    @Test
    fun permanentClaimFailureIsPersistedWhileTransientFailureReturnsFalseAndRemainsRetryable() = runTest {
        val session = session("usr_a", 1L)
        val failureStore = InMemoryFailureStore()
        val gateway = FakeStoreAndBundleGateway(session.account.userId).apply {
            currentUser = currentUser("usr_a", isSupporter = false)
            shelvesByStore["store_1"] = listOf(
                StoreShelfData(
                    listings = listOf(
                        ProductListingData(id = "list_bad", displayName = "Bad", active = true, priceTokens = 0),
                        ProductListingData(id = "list_flaky", displayName = "Flaky", active = true, priceTokens = 0),
                    ),
                ),
            )
            onClaimFreeListing = { listingId ->
                when (listingId) {
                    "list_bad" -> Result.failure(VRCApiException("Bad Request", 400, "invalid"))
                    else -> Result.failure(IllegalStateException("network timeout"))
                }
            }
        }
        val service = createService(
            gateway = gateway,
            failureStore = failureStore,
            ioDispatcher = UnconfinedTestDispatcher(testScheduler),
        )
        val events = mutableListOf<StoreAndBundleEvent>()
        val collectJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            service.events.collect { events += it }
        }

        service.checkNow(session)
        // Returns false so UI does not apply "Don't show again" and wipe out the retry dialog.
        assertFalse(service.claimActiveFreeItems())

        assertEquals(setOf("list_bad"), failureStore.failedFreeListingIds("usr_a"))
        val retryDialog = assertIs<StoreAndBundleDialog.FreeStoreItems>(service.state.value.activeDialog)
        assertEquals(listOf("list_flaky"), retryDialog.listings.map { it.id })
        assertEquals(StoreClaimError.ClaimFailed, retryDialog.error)
        assertTrue(events.isEmpty())

        gateway.onClaimFreeListing = { listingId ->
            Result.success(ProductPurchaseData(purchaseId = "pur_$listingId", listingId = listingId, purchaseActive = true))
        }
        assertTrue(service.claimActiveFreeItems())
        assertNull(service.state.value.activeDialog)
        assertEquals(
            listOf(
                StoreAndBundleEvent.FreeItemsClaimed(1, 0),
                StoreAndBundleEvent.InventoryChanged("usr_a"),
            ),
            events,
        )
        collectJob.cancel()
    }

    @Test
    fun cancellingAutoCheckRollsBackBackoffAndCancellingManualCheckUnlocksState() = runTest {
        val session = session("usr_a", 1L)
        val started = CompletableDeferred<Unit>()
        val never = CompletableDeferred<Unit>()
        val gateway = FakeStoreAndBundleGateway(session.account.userId).apply {
            currentUser = currentUser("usr_a", isSupporter = false)
            beforeFetchBundles = {
                started.complete(Unit)
                never.await()
            }
        }
        val service = createService(
            gateway = gateway,
            clock = { 10_000L },
            failureRetryIntervalMs = 900_000L,
            ioDispatcher = UnconfinedTestDispatcher(testScheduler),
        )

        val autoJob = launch(UnconfinedTestDispatcher(testScheduler)) {
            service.checkIfDue(session, checkFreeStore = false, checkBundles = true)
        }
        started.await()
        autoJob.cancel()
        autoJob.join()

        // Cancelled auto check must roll back its backoff so the next run fires immediately instead of waiting 15 min.
        assertEquals(0L, service.nextAutoCheckDelayMs(session, checkFreeStore = false, checkBundles = true))

        val manualStarted = CompletableDeferred<Unit>()
        gateway.beforeFetchBundles = {
            manualStarted.complete(Unit)
            never.await()
        }
        val manualJob = launch(UnconfinedTestDispatcher(testScheduler)) {
            service.checkNow(session)
        }
        manualStarted.await()
        assertTrue(service.state.value.isManualChecking)
        manualJob.cancel()
        manualJob.join()
        assertFalse(service.state.value.isManualChecking)
    }

    @Test
    fun newBundlesDiscoveredWhileSubmittingAreQueuedInsteadOfDropped() = runTest {
        val session = session("usr_a", 1L)
        val consumeStarted = CompletableDeferred<Unit>()
        val releaseConsume = CompletableDeferred<Unit>()
        val gateway = FakeStoreAndBundleGateway(session.account.userId).apply {
            currentUser = currentUser("usr_a", isSupporter = false)
            bundles = listOf(InventoryItemData(id = "inv_first", name = "First Bundle", itemType = "bundle"))
            beforeConsumeBundle = {
                consumeStarted.complete(Unit)
                releaseConsume.await()
            }
        }
        val service = createService(
            gateway = gateway,
            ioDispatcher = UnconfinedTestDispatcher(testScheduler),
        )

        service.checkIfDue(session, checkFreeStore = false, checkBundles = true)
        val consumeJob = launch(UnconfinedTestDispatcher(testScheduler)) {
            service.consumeActiveBundles()
        }
        consumeStarted.await()

        // While inv_first is still submitting, a manual check finds inv_second.
        gateway.bundles = listOf(
            InventoryItemData(id = "inv_first", name = "First Bundle", itemType = "bundle"),
            InventoryItemData(id = "inv_second", name = "Second Bundle", itemType = "bundle"),
        )
        service.checkNow(session)

        releaseConsume.complete(Unit)
        consumeJob.join()

        // inv_second must surface immediately after inv_first completes instead of being silently dropped.
        val nextDialog = assertIs<StoreAndBundleDialog.InventoryBundles>(service.state.value.activeDialog)
        assertEquals(listOf("inv_second"), nextDialog.bundles.map { it.id })
    }

    @Test
    fun manualCheckSingleSidedFailureReportsFailureInsteadOfUpToDateAndRefreshesUser() = runTest {
        val session = session("usr_a", 1L)
        val gateway = FakeStoreAndBundleGateway(session.account.userId).apply {
            currentUser = currentUser("usr_a", isSupporter = false)
            failShelves = true
            bundles = emptyList()
        }
        val service = createService(
            gateway = gateway,
            ioDispatcher = UnconfinedTestDispatcher(testScheduler),
        )
        val events = mutableListOf<StoreAndBundleEvent>()
        val collectJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            service.events.collect { events += it }
        }

        service.checkNow(session)
        assertTrue(gateway.lastForceRefreshUser)
        assertEquals(listOf<StoreAndBundleEvent>(StoreAndBundleEvent.ManualCheckFailed), events)
        collectJob.cancel()
    }

    @Test
    fun externalBundleConsumeRemovesItFromActiveDialogAndFailureStoreErrorDoesNotDeadlock() = runTest {
        val session = session("usr_a", 1L)
        val throwingStore = object : StoreAndBundleFailureStore {
            override fun failedFreeListingIds(userId: String): Set<String> = error("disk read error")
            override fun addFailedFreeListingIds(userId: String, ids: Collection<String>) = error("disk write error")
            override fun failedBundleIds(userId: String): Set<String> = error("disk read error")
            override fun addFailedBundleIds(userId: String, ids: Collection<String>) = error("disk write error")
        }
        val gateway = FakeStoreAndBundleGateway(session.account.userId).apply {
            currentUser = currentUser("usr_a", isSupporter = false)
            bundles = listOf(
                InventoryItemData(id = "inv_1", name = "Bundle 1", itemType = "bundle"),
                InventoryItemData(id = "inv_2", name = "Bundle 2", itemType = "bundle"),
            )
        }
        val service = createService(
            gateway = gateway,
            failureStore = throwingStore,
            ioDispatcher = UnconfinedTestDispatcher(testScheduler),
        )

        service.checkIfDue(session, checkFreeStore = false, checkBundles = true)
        service.onBundleConsumedExternally("usr_a", "inv_1")

        val dialog = assertIs<StoreAndBundleDialog.InventoryBundles>(service.state.value.activeDialog)
        assertEquals(listOf("inv_2"), dialog.bundles.map { it.id })

        service.onBundleConsumedExternally("usr_a", "inv_2")
        assertNull(service.state.value.activeDialog)
    }

    @Test
    fun autoCheckFailureAppliesBackoffAndAccountSwitchResetsState() = runTest {
        val sessionA = session("usr_a", 1L)
        val sessionB = session("usr_b", 2L)
        val gateway = FakeStoreAndBundleGateway(sessionA.account.userId).apply {
            currentUser = currentUser("usr_a", isSupporter = false)
            failShelves = true
            failBundles = true
        }
        val service = createService(
            gateway = gateway,
            clock = { 10_000L },
            autoCheckIntervalMs = 3_600_000L,
            failureRetryIntervalMs = 60_000L,
            ioDispatcher = UnconfinedTestDispatcher(testScheduler),
        )

        assertEquals(0L, service.nextAutoCheckDelayMs(sessionA, checkFreeStore = true, checkBundles = true))

        service.checkIfDue(sessionA, checkFreeStore = true, checkBundles = true)
        assertEquals(60_000L, service.nextAutoCheckDelayMs(sessionA, checkFreeStore = true, checkBundles = true))

        gateway.activeUserId = sessionB.account.userId
        gateway.failShelves = false
        gateway.failBundles = false
        gateway.currentUser = currentUser("usr_b", isSupporter = false)
        gateway.bundles = listOf(InventoryItemData(id = "inv_b", name = "User B Drop", itemType = "bundle"))
        assertEquals(0L, service.nextAutoCheckDelayMs(sessionB, checkFreeStore = false, checkBundles = true))

        service.checkIfDue(sessionB, checkFreeStore = false, checkBundles = true)
        val dialog = assertIs<StoreAndBundleDialog.InventoryBundles>(service.state.value.activeDialog)
        assertEquals(listOf("inv_b"), dialog.bundles.map { it.id })

        gateway.activeUserId = null
        service.syncSession(null)
        assertNull(service.state.value.activeDialog)
    }

    @Test
    fun cancelledAutoCheckEmitsWakeupWithoutOverwritingConcurrentManualCheckCooldown() = runTest {
        val session = session("usr_a", 1L)
        var nowMs = 10_000L
        val firstAutoStarted = CompletableDeferred<Unit>()
        val blockFirstAuto = CompletableDeferred<Unit>()
        var blockBundles = true
        val gateway = FakeStoreAndBundleGateway(session.account.userId).apply {
            currentUser = currentUser("usr_a", isSupporter = false)
            beforeFetchBundles = {
                if (blockBundles) {
                    firstAutoStarted.complete(Unit)
                    blockFirstAuto.await()
                }
            }
        }
        val service = createService(
            gateway = gateway,
            clock = { nowMs },
            autoCheckIntervalMs = 3_600_000L,
            failureRetryIntervalMs = 900_000L,
            ioDispatcher = UnconfinedTestDispatcher(testScheduler),
        )
        var wakeups = 0
        val wakeupJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            service.scheduleWakeups.collect { wakeups++ }
        }

        // Case 1: while an auto-check is in flight, even if wall clock passes reservedAt,
        // nextAutoCheckDelayMs must stay > 0 so the scheduler never spin-loops on the main thread.
        val autoJob1 = launch(UnconfinedTestDispatcher(testScheduler)) {
            service.checkIfDue(session, checkFreeStore = false, checkBundles = true)
        }
        firstAutoStarted.await()
        nowMs = 10_000L + 1_200_000L
        assertEquals(900_000L, service.nextAutoCheckDelayMs(session, checkFreeStore = false, checkBundles = true))

        // Cancelling the in-flight auto-check rolls back its untouched reservation and emits a wakeup.
        autoJob1.cancel()
        autoJob1.join()
        assertEquals(1, wakeups)
        assertEquals(0L, service.nextAutoCheckDelayMs(session, checkFreeStore = false, checkBundles = true))

        // Case 2: cancelling an auto-check after a concurrent checkNow succeeded must preserve checkNow's 3h window.
        val secondAutoStarted = CompletableDeferred<Unit>()
        val blockSecondAuto = CompletableDeferred<Unit>()
        var firstBundleCall = true
        gateway.beforeFetchBundles = {
            if (firstBundleCall) {
                firstBundleCall = false
                secondAutoStarted.complete(Unit)
                blockSecondAuto.await()
            }
        }
        val autoJob2 = launch(UnconfinedTestDispatcher(testScheduler)) {
            service.checkIfDue(session, checkFreeStore = false, checkBundles = true)
        }
        secondAutoStarted.await()

        nowMs = 2_000_000L
        service.checkNow(session)
        assertEquals(3_600_000L, service.nextAutoCheckDelayMs(session, checkFreeStore = false, checkBundles = true))

        autoJob2.cancel()
        autoJob2.join()
        assertEquals(2, wakeups)
        assertEquals(3_600_000L, service.nextAutoCheckDelayMs(session, checkFreeStore = false, checkBundles = true))
        wakeupJob.cancel()
    }

    @Test
    fun sameUserReloginAndDialogIdGuardsPreventStaleCompletionOrDismissalCorruption() = runTest {
        val session1 = session("usr_a", 1L)
        val session2 = session("usr_a", 2L)
        val claimStarted = CompletableDeferred<Unit>()
        val releaseClaim = CompletableDeferred<Unit>()
        val failureStore = InMemoryFailureStore()
        val claimedRequests = mutableListOf<String>()
        val gateway = FakeStoreAndBundleGateway(session1.account.userId).apply {
            currentUser = currentUser("usr_a", isSupporter = false)
            shelvesByStore["store_1"] = listOf(
                StoreShelfData(
                    listings = listOf(
                        ProductListingData(id = "list_1", displayName = "Free Item 1", active = true, priceTokens = 0),
                        ProductListingData(id = "list_2", displayName = "Free Item 2", active = true, priceTokens = 0),
                    ),
                ),
            )
            beforeClaimFreeListing = {
                claimStarted.complete(Unit)
                releaseClaim.await()
            }
            onClaimFreeListing = { listingId ->
                claimedRequests += listingId
                Result.failure(VRCApiException("Bad Request", 400, "invalid"))
            }
        }
        val service = createService(
            gateway = gateway,
            failureStore = failureStore,
            ioDispatcher = UnconfinedTestDispatcher(testScheduler),
        )

        service.checkIfDue(session1, checkFreeStore = true, checkBundles = false)
        val oldDialog = assertIs<StoreAndBundleDialog.FreeStoreItems>(service.state.value.activeDialog)
        val staleClaimJob = launch(UnconfinedTestDispatcher(testScheduler)) {
            service.claimActiveFreeItems(expectedDialogId = oldDialog.dialogId)
        }
        claimStarted.await()

        // Cannot dismiss while submitting, nor with a mismatched dialogId.
        assertFalse(service.dismissActiveDialog(expectedDialogId = oldDialog.dialogId))

        // Logout and re-login as the SAME user while the old claim is still in flight.
        service.syncSession(null)
        service.syncSession(session2)
        gateway.beforeClaimFreeListing = null
        service.checkIfDue(session2, checkFreeStore = true, checkBundles = false)
        val newDialog = assertIs<StoreAndBundleDialog.FreeStoreItems>(service.state.value.activeDialog)
        assertTrue(newDialog.dialogId != oldDialog.dialogId)
        assertFalse(service.dismissActiveDialog(expectedDialogId = oldDialog.dialogId))

        // Finishing the stale claim must NOT submit list_2, must NOT write failureStore, and must NOT close the new dialog.
        releaseClaim.complete(Unit)
        staleClaimJob.join()
        assertEquals(listOf("list_1"), claimedRequests)
        assertTrue(failureStore.failedFreeListingIds("usr_a").isEmpty())
        val stillActive = assertIs<StoreAndBundleDialog.FreeStoreItems>(service.state.value.activeDialog)
        assertEquals(newDialog.dialogId, stillActive.dialogId)

        assertTrue(service.dismissActiveDialog(expectedDialogId = newDialog.dialogId))
        assertNull(service.state.value.activeDialog)
    }

    @Test
    fun selectiveClaimAndConsumeSubmitsOnlyCheckedItemsAndPreservesUncheckedOnRetry() = runTest {
        val session = session("usr_a", 1L)
        val claimedIds = mutableListOf<String>()
        var failFirstAttempt = true
        val gateway = FakeStoreAndBundleGateway(session.account.userId).apply {
            currentUser = currentUser("usr_a", isSupporter = false)
            shelvesByStore["store_1"] = listOf(
                StoreShelfData(
                    listings = listOf(
                        ProductListingData(id = "list_a", displayName = "Wanted Item", active = true, priceTokens = 0),
                        ProductListingData(id = "list_b", displayName = "Skipped Item", active = true, priceTokens = 0),
                    ),
                ),
            )
            bundles = listOf(
                InventoryItemData(id = "inv_1", name = "Wanted Bundle", itemType = "bundle"),
                InventoryItemData(id = "inv_2", name = "Skipped Bundle", itemType = "bundle"),
            )
            onClaimFreeListing = { listingId ->
                claimedIds += listingId
                if (failFirstAttempt) {
                    failFirstAttempt = false
                    Result.failure(IllegalStateException("transient network error"))
                } else {
                    Result.success(ProductPurchaseData(purchaseId = "pur_$listingId", listingId = listingId, purchaseActive = true))
                }
            }
        }
        val service = createService(
            gateway = gateway,
            ioDispatcher = UnconfinedTestDispatcher(testScheduler),
        )

        service.checkIfDue(session, checkFreeStore = true, checkBundles = true)
        val freeDialog = assertIs<StoreAndBundleDialog.FreeStoreItems>(service.state.value.activeDialog)

        // Empty selection is a no-op and returns false.
        assertFalse(service.claimActiveFreeItems(expectedDialogId = freeDialog.dialogId, selectedListingIds = emptySet()))
        assertTrue(claimedIds.isEmpty())

        // Selecting only list_a fails transiently -> dialog stays open with both items preserved so user can retry or adjust selection.
        assertFalse(service.claimActiveFreeItems(expectedDialogId = freeDialog.dialogId, selectedListingIds = setOf("list_a")))
        assertEquals(listOf("list_a"), claimedIds)
        val retryDialog = assertIs<StoreAndBundleDialog.FreeStoreItems>(service.state.value.activeDialog)
        assertEquals(listOf("list_a", "list_b"), retryDialog.listings.map { it.id })
        assertEquals(StoreClaimError.ClaimFailed, retryDialog.error)

        // Retry list_a succeeds -> only list_a is claimed, dialog advances to bundles.
        assertTrue(service.claimActiveFreeItems(expectedDialogId = retryDialog.dialogId, selectedListingIds = setOf("list_a")))
        assertEquals(listOf("list_a", "list_a"), claimedIds)

        val bundleDialog = assertIs<StoreAndBundleDialog.InventoryBundles>(service.state.value.activeDialog)
        assertFalse(service.consumeActiveBundles(expectedDialogId = bundleDialog.dialogId, selectedBundleIds = emptySet()))
        assertTrue(gateway.consumedBundleIds.isEmpty())

        assertTrue(service.consumeActiveBundles(expectedDialogId = bundleDialog.dialogId, selectedBundleIds = setOf("inv_1")))
        assertEquals(listOf("inv_1"), gateway.consumedBundleIds)
        assertNull(service.state.value.activeDialog)
    }

    @Test
    fun externalBundleConsumeDuringSubmitSkipsDuplicateRequestAndCleansRetryDialog() = runTest {
        val session = session("usr_a", 1L)
        val consumeStarted = CompletableDeferred<Unit>()
        val releaseConsume = CompletableDeferred<Unit>()
        val attemptedIds = mutableListOf<String>()
        val gateway = FakeStoreAndBundleGateway(session.account.userId).apply {
            currentUser = currentUser("usr_a", isSupporter = false)
            bundles = listOf(
                InventoryItemData(id = "inv_1", name = "Bundle 1", itemType = "bundle"),
                InventoryItemData(id = "inv_2", name = "Bundle 2", itemType = "bundle"),
            )
            beforeConsumeBundle = {
                consumeStarted.complete(Unit)
                releaseConsume.await()
            }
            onConsumeBundle = { bundleId ->
                attemptedIds += bundleId
                Result.failure(IllegalStateException("transient error"))
            }
        }
        val service = createService(
            gateway = gateway,
            ioDispatcher = UnconfinedTestDispatcher(testScheduler),
        )

        service.checkIfDue(session, checkFreeStore = false, checkBundles = true)
        val consumeJob = launch(UnconfinedTestDispatcher(testScheduler)) {
            service.consumeActiveBundles()
        }
        consumeStarted.await()

        // While inv_1 is submitting, inv_2 is opened externally from InventoryScreen.
        service.onBundleConsumedExternally("usr_a", "inv_2")
        releaseConsume.complete(Unit)
        consumeJob.join()

        // inv_2 must never be sent to consumeBundle and must be removed from the retry dialog.
        assertEquals(listOf("inv_1"), attemptedIds)
        val retryDialog = assertIs<StoreAndBundleDialog.InventoryBundles>(service.state.value.activeDialog)
        assertEquals(listOf("inv_1"), retryDialog.bundles.map { it.id })
    }

    @Test
    fun retrySuccessRestoresShownTrackingAndQueuedItemsAreDeduplicatedWhenMerged() = runTest {
        val session = session("usr_a", 1L)
        var nowMs = 10_000L
        val claimStarted = CompletableDeferred<Unit>()
        val releaseClaim = CompletableDeferred<Unit>()
        var failFirstClaim = true
        val gateway = FakeStoreAndBundleGateway(session.account.userId).apply {
            currentUser = currentUser("usr_a", isSupporter = false)
            shelvesByStore["store_1"] = listOf(
                StoreShelfData(
                    listings = listOf(
                        ProductListingData(id = "list_1", displayName = "Item 1", active = true, priceTokens = 0),
                    ),
                ),
            )
            beforeClaimFreeListing = {
                if (failFirstClaim) {
                    claimStarted.complete(Unit)
                    releaseClaim.await()
                }
            }
            onClaimFreeListing = { listingId ->
                if (failFirstClaim) {
                    failFirstClaim = false
                    Result.failure(IllegalStateException("temporary failure"))
                } else {
                    Result.success(ProductPurchaseData(purchaseId = "pur_$listingId", listingId = listingId, purchaseActive = true))
                }
            }
        }
        val service = createService(
            gateway = gateway,
            clock = { nowMs },
            autoCheckIntervalMs = 3_600_000L,
            ioDispatcher = UnconfinedTestDispatcher(testScheduler),
        )

        service.checkIfDue(session, checkFreeStore = true, checkBundles = false)
        val firstClaimJob = launch(UnconfinedTestDispatcher(testScheduler)) {
            service.claimActiveFreeItems()
        }
        claimStarted.await()

        // While list_1 is submitting, checkNow discovers list_2 and queues it.
        gateway.shelvesByStore["store_1"] = listOf(
            StoreShelfData(
                listings = listOf(
                    ProductListingData(id = "list_1", displayName = "Item 1", active = true, priceTokens = 0),
                    ProductListingData(id = "list_2", displayName = "Item 2", active = true, priceTokens = 0),
                ),
            ),
        )
        service.checkNow(session)

        // First claim fails transiently -> dialog enters retry state while list_2 is still queued.
        releaseClaim.complete(Unit)
        firstClaimJob.join()
        assertIs<StoreAndBundleDialog.FreeStoreItems>(service.state.value.activeDialog)

        // Second checkNow merges list_2 into the active dialog; it must be deduplicated from the queue.
        service.checkNow(session)
        val mergedDialog = assertIs<StoreAndBundleDialog.FreeStoreItems>(service.state.value.activeDialog)
        assertEquals(listOf("list_1", "list_2"), mergedDialog.listings.map { it.id })

        // Claiming both succeeds -> dialog closes cleanly (list_2 must NOT re-open from the queue).
        assertTrue(service.claimActiveFreeItems())
        assertNull(service.state.value.activeDialog)

        // Advance past cooldown so checkIfDue really fetches stale shelves; shownFreeListingIds must block re-popup.
        nowMs += 3_600_000L
        service.checkIfDue(session, checkFreeStore = true, checkBundles = false)
        assertNull(service.state.value.activeDialog)
    }

    @Test
    fun freeClaimReturnsWithoutBlockingOnBundleRecheckAndClockRollbackClampsAutoCheckDelay() = runTest {
        val session = session("usr_a", 1L)
        var nowMs = 100_000_000L
        val recheckStarted = CompletableDeferred<Unit>()
        val releaseRecheck = CompletableDeferred<Unit>()
        val gateway = FakeStoreAndBundleGateway(session.account.userId).apply {
            currentUser = currentUser("usr_a", isSupporter = false)
            shelvesByStore["store_1"] = listOf(
                StoreShelfData(
                    listings = listOf(
                        ProductListingData(id = "list_free", displayName = "Free Pack", active = true, priceTokens = 0),
                    ),
                ),
            )
            onClaimFreeListing = { listingId ->
                bundles = listOf(InventoryItemData(id = "inv_drop", name = "Dropped Bundle", itemType = "bundle"))
                beforeFetchBundles = {
                    recheckStarted.complete(Unit)
                    releaseRecheck.await()
                }
                Result.success(ProductPurchaseData(purchaseId = "pur_$listingId", listingId = listingId, purchaseActive = true))
            }
        }
        val service = createService(
            gateway = gateway,
            clock = { nowMs },
            autoCheckIntervalMs = 3_600_000L,
            failureRetryIntervalMs = 900_000L,
            ioDispatcher = UnconfinedTestDispatcher(testScheduler),
        )

        service.checkIfDue(session, checkFreeStore = true, checkBundles = true)
        assertIs<StoreAndBundleDialog.FreeStoreItems>(service.state.value.activeDialog)

        // claimActiveFreeItems must return true immediately while bundle recheck is still suspended.
        assertTrue(service.claimActiveFreeItems())
        recheckStarted.await()
        assertNull(service.state.value.activeDialog)

        // When async recheck completes, the newly dropped bundle still surfaces.
        releaseRecheck.complete(Unit)
        val bundleDialog = assertIs<StoreAndBundleDialog.InventoryBundles>(service.state.value.activeDialog)
        assertEquals(listOf("inv_drop"), bundleDialog.bundles.map { it.id })

        // Wall-clock rollback (24 hours backwards) must clamp remaining delay to autoCheckIntervalMs, not 27 hours.
        nowMs -= 86_400_000L
        assertEquals(3_600_000L, service.nextAutoCheckDelayMs(session, checkFreeStore = true, checkBundles = true))
    }

    private fun session(userId: String, generation: Long) = AuthenticatedAccount(
        account = AccountDto(
            userId = userId,
            username = userId,
            password = null,
            iconUrl = null,
            authCookie = "auth",
            twoFactorAuthCookie = null,
        ),
        token = AccountSessionToken(userId, generation),
    )

    private fun currentUser(userId: String, isSupporter: Boolean) = CurrentUserData(
        ageVerificationStatus = AgeVerificationStatus.Hidden,
        ageVerified = false,
        acceptedPrivacyVersion = 1,
        acceptedTOSVersion = 1,
        accountDeletionDate = null,
        accountDeletionLog = null,
        activeFriends = emptyList(),
        allowAvatarCopying = true,
        currentAvatar = "avtr_1",
        currentAvatarAssetUrl = null,
        dateJoined = "2024-01-01",
        developerType = "none",
        displayName = userId,
        emailVerified = true,
        fallbackAvatar = "avtr_1",
        friendGroupNames = emptyList(),
        friendKey = "",
        friends = emptyList(),
        googleId = "",
        hasBirthday = true,
        hasEmail = true,
        hasLoggedInFromClient = true,
        hasPendingEmail = false,
        hideContentFilterSettings = false,
        homeLocation = "",
        id = userId,
        isFriend = false,
        lastActivity = "",
        lastLogin = "",
        lastPlatform = "standalonewindows",
        obfuscatedEmail = "",
        obfuscatedPendingEmail = "",
        oculusId = "",
        offlineFriends = emptyList(),
        onlineFriends = emptyList(),
        pastDisplayNames = emptyList(),
        picoId = "",
        presence = Presence(
            avatarThumbnail = null,
            displayName = null,
            groups = emptyList(),
            id = "",
            instance = "",
            instanceType = "",
            isRejoining = null,
            platform = "",
            profilePicOverride = null,
            status = "",
            travelingToInstance = "",
            travelingToWorld = "",
            world = "",
        ),
        state = "online",
        status = UserStatus.Active,
        statusDescription = "",
        statusFirstTime = false,
        statusHistory = emptyList(),
        steamDetails = SteamDetails(),
        steamId = "",
        tags = if (isSupporter) listOf("system_supporter") else emptyList(),
        twoFactorAuthEnabled = false,
        twoFactorAuthEnabledDate = null,
        unsubscribe = false,
        updatedAt = "",
        userLanguage = null,
        userLanguageCode = null,
        username = userId,
        viveId = "",
        pronouns = null,
    )
}

private class InMemoryFailureStore : StoreAndBundleFailureStore {
    private val failedFree = mutableMapOf<String, MutableSet<String>>()
    private val failedBundles = mutableMapOf<String, MutableSet<String>>()

    override fun failedFreeListingIds(userId: String): Set<String> = failedFree[userId].orEmpty()

    override fun addFailedFreeListingIds(userId: String, ids: Collection<String>) {
        failedFree.getOrPut(userId) { linkedSetOf() }.addAll(ids)
    }

    override fun failedBundleIds(userId: String): Set<String> = failedBundles[userId].orEmpty()

    override fun addFailedBundleIds(userId: String, ids: Collection<String>) {
        failedBundles.getOrPut(userId) { linkedSetOf() }.addAll(ids)
    }
}

private class FakeStoreAndBundleGateway(
    var activeUserId: String?,
) : StoreAndBundleGateway {
    lateinit var currentUser: CurrentUserData
    val shelvesByStore = mutableMapOf<String, List<StoreShelfData>>()
    var purchases: List<ProductPurchaseData> = emptyList()
    var bundles: List<InventoryItemData> = emptyList()
    var failShelves: Boolean = false
    var failBundles: Boolean = false
    var lastForceRefreshUser: Boolean = false
    var beforeFetchBundles: (suspend () -> Unit)? = null
    var beforeClaimFreeListing: (suspend () -> Unit)? = null
    var beforeConsumeBundle: (suspend () -> Unit)? = null
    val consumedBundleIds = mutableListOf<String>()
    var onClaimFreeListing: (String) -> Result<ProductPurchaseData> = { listingId ->
        Result.success(ProductPurchaseData(purchaseId = "pur_$listingId", listingId = listingId, purchaseActive = true))
    }
    var onConsumeBundle: ((String) -> Result<InventoryConsumeResultData>)? = null

    override fun isCurrentUser(userId: String): Boolean = activeUserId == userId

    private fun tokenFor(userId: String) = AccountSessionToken(userId, 1L)

    override suspend fun fetchCurrentUser(
        userId: String,
        forceRefresh: Boolean,
    ): SessionBoundResponse<CurrentUserData>? {
        lastForceRefreshUser = forceRefresh
        if (!isCurrentUser(userId)) return null
        return SessionBoundResponse(Result.success(currentUser), tokenFor(userId))
    }

    override suspend fun fetchStoreShelves(
        userId: String,
        storeId: String,
    ): SessionBoundResponse<List<StoreShelfData>>? {
        if (!isCurrentUser(userId)) return null
        val result = if (failShelves) {
            Result.failure(IllegalStateException("shelves unavailable"))
        } else {
            Result.success(shelvesByStore[storeId].orEmpty())
        }
        return SessionBoundResponse(result, tokenFor(userId))
    }

    override suspend fun fetchProductPurchases(
        userId: String,
        buyerId: String,
        n: Int,
        offset: Int,
    ): SessionBoundResponse<List<ProductPurchaseData>>? {
        if (!isCurrentUser(userId)) return null
        val page = purchases.drop(offset).take(n)
        return SessionBoundResponse(Result.success(page), tokenFor(userId))
    }

    override suspend fun claimFreeListing(
        userId: String,
        listingId: String,
    ): SessionBoundResponse<ProductPurchaseData>? {
        beforeClaimFreeListing?.invoke()
        if (!isCurrentUser(userId)) return null
        return SessionBoundResponse(onClaimFreeListing(listingId), tokenFor(userId))
    }

    override suspend fun fetchInventoryBundles(
        userId: String,
    ): SessionBoundResponse<InventoryData>? {
        beforeFetchBundles?.invoke()
        if (!isCurrentUser(userId)) return null
        val result = if (failBundles) {
            Result.failure(IllegalStateException("bundles unavailable"))
        } else {
            Result.success(InventoryData(data = bundles, totalCount = bundles.size))
        }
        return SessionBoundResponse(result, tokenFor(userId))
    }

    override suspend fun consumeBundle(
        userId: String,
        inventoryItemId: String,
    ): SessionBoundResponse<InventoryConsumeResultData>? {
        beforeConsumeBundle?.invoke()
        if (!isCurrentUser(userId)) return null
        val custom = onConsumeBundle
        if (custom != null) {
            return SessionBoundResponse(custom(inventoryItemId), tokenFor(userId))
        }
        consumedBundleIds += inventoryItemId
        bundles = bundles.filterNot { it.id == inventoryItemId }
        return SessionBoundResponse(Result.success(InventoryConsumeResultData(inventoryItemsCreated = 1)), tokenFor(userId))
    }
}
