package io.github.vrcmteam.vrcm.service

import io.github.vrcmteam.vrcm.core.shared.AccountSessionToken
import io.github.vrcmteam.vrcm.core.shared.AuthenticatedAccount
import io.github.vrcmteam.vrcm.core.shared.SharedFlowCentre
import io.github.vrcmteam.vrcm.network.api.auth.data.CurrentUserData
import io.github.vrcmteam.vrcm.network.api.economy.EconomyApi
import io.github.vrcmteam.vrcm.network.api.economy.data.ProductListingData
import io.github.vrcmteam.vrcm.network.api.economy.data.ProductPurchaseData
import io.github.vrcmteam.vrcm.network.api.economy.data.StoreShelfData
import io.github.vrcmteam.vrcm.network.api.inventory.InventoryApi
import io.github.vrcmteam.vrcm.network.api.inventory.InventoryItemType
import io.github.vrcmteam.vrcm.network.api.inventory.InventorySortOrder
import io.github.vrcmteam.vrcm.network.api.inventory.data.InventoryConsumeResultData
import io.github.vrcmteam.vrcm.network.api.inventory.data.InventoryData
import io.github.vrcmteam.vrcm.network.api.inventory.data.InventoryItemData
import io.github.vrcmteam.vrcm.network.supports.VRCApiException
import io.github.vrcmteam.vrcm.storage.SettingsDao
import kotlin.time.Clock
import kotlin.time.ExperimentalTime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.koin.core.logger.Logger

/** Claimable zero-cost official store listing ready to be shown in the prompt dialog. */
data class FreeStoreListing(
    val id: String,
    val displayName: String,
    val subtitle: String? = null,
    val imageUrl: String? = null,
    val isVrcPlusFree: Boolean = false,
    val productIds: List<String> = emptyList(),
)

/** Unopened inventory bundle (such as a VRC+ monthly content drop or promotional pack). */
data class ClaimableInventoryBundle(
    val id: String,
    val templateId: String? = null,
    val name: String? = null,
    val description: String? = null,
    val imageUrl: String? = null,
)

enum class StoreClaimError {
    ClaimFailed,
    ConsumeFailed,
}

sealed interface StoreAndBundleDialog {
    val dialogId: Long
    val isManual: Boolean
    val isSubmitting: Boolean

    data class FreeStoreItems(
        override val dialogId: Long,
        val listings: List<FreeStoreListing>,
        override val isManual: Boolean,
        override val isSubmitting: Boolean = false,
        val error: StoreClaimError? = null,
    ) : StoreAndBundleDialog

    data class InventoryBundles(
        override val dialogId: Long,
        val bundles: List<ClaimableInventoryBundle>,
        override val isManual: Boolean,
        override val isSubmitting: Boolean = false,
        val error: StoreClaimError? = null,
    ) : StoreAndBundleDialog
}

data class StoreAndBundlePromptState(
    val activeDialog: StoreAndBundleDialog? = null,
    val isManualChecking: Boolean = false,
)

sealed interface StoreAndBundleEvent {
    data class FreeItemsClaimed(val claimedCount: Int, val failedCount: Int) : StoreAndBundleEvent
    data class BundlesConsumed(val consumedCount: Int, val failedCount: Int) : StoreAndBundleEvent
    data object ManualCheckUpToDate : StoreAndBundleEvent
    data object ManualCheckFailed : StoreAndBundleEvent
    data class InventoryChanged(val userId: String) : StoreAndBundleEvent
}

internal interface StoreAndBundleGateway {
    fun isCurrentUser(userId: String): Boolean

    suspend fun fetchCurrentUser(
        userId: String,
        forceRefresh: Boolean,
    ): SessionBoundResponse<CurrentUserData>?

    suspend fun fetchStoreShelves(
        userId: String,
        storeId: String,
    ): SessionBoundResponse<List<StoreShelfData>>?

    suspend fun fetchProductPurchases(
        userId: String,
        buyerId: String,
        n: Int,
        offset: Int,
    ): SessionBoundResponse<List<ProductPurchaseData>>?

    suspend fun claimFreeListing(
        userId: String,
        listingId: String,
    ): SessionBoundResponse<ProductPurchaseData>?

    suspend fun fetchInventoryBundles(
        userId: String,
    ): SessionBoundResponse<InventoryData>?

    suspend fun consumeBundle(
        userId: String,
        inventoryItemId: String,
    ): SessionBoundResponse<InventoryConsumeResultData>?
}

internal class NetworkStoreAndBundleGateway(
    private val authService: AuthService,
    private val economyApi: EconomyApi,
    private val inventoryApi: InventoryApi,
) : StoreAndBundleGateway {
    override fun isCurrentUser(userId: String): Boolean =
        SharedFlowCentre.currentSession.value?.account?.userId == userId

    override suspend fun fetchCurrentUser(
        userId: String,
        forceRefresh: Boolean,
    ): SessionBoundResponse<CurrentUserData>? =
        authService.runSessionBoundCatchingForUser(userId) {
            authService.currentUser(isRefresh = forceRefresh)
        }

    override suspend fun fetchStoreShelves(
        userId: String,
        storeId: String,
    ): SessionBoundResponse<List<StoreShelfData>>? =
        authService.runSessionBoundCatchingForUser(userId) {
            economyApi.getStoreShelves(storeId = storeId)
        }

    override suspend fun fetchProductPurchases(
        userId: String,
        buyerId: String,
        n: Int,
        offset: Int,
    ): SessionBoundResponse<List<ProductPurchaseData>>? =
        authService.runSessionBoundCatchingForUser(userId) {
            economyApi.getProductPurchases(buyerId = buyerId, n = n, offset = offset)
        }

    override suspend fun claimFreeListing(
        userId: String,
        listingId: String,
    ): SessionBoundResponse<ProductPurchaseData>? =
        authService.runSessionBoundCatchingForUser(userId) {
            economyApi.claimFreeListing(listingId)
        }

    override suspend fun fetchInventoryBundles(
        userId: String,
    ): SessionBoundResponse<InventoryData>? =
        authService.runSessionBoundCatchingForUser(userId) {
            inventoryApi.getInventory(
                n = BUNDLE_FETCH_LIMIT,
                offset = 0,
                type = InventoryItemType.Bundle,
                archived = false,
                order = InventorySortOrder.NewestUpdated,
            )
        }

    override suspend fun consumeBundle(
        userId: String,
        inventoryItemId: String,
    ): SessionBoundResponse<InventoryConsumeResultData>? =
        authService.runSessionBoundCatchingForUser(userId) {
            inventoryApi.consumeBundle(inventoryItemId)
        }

    private companion object {
        const val BUNDLE_FETCH_LIMIT = 100
    }
}

internal interface StoreAndBundleFailureStore {
    fun failedFreeListingIds(userId: String): Set<String>
    fun addFailedFreeListingIds(userId: String, ids: Collection<String>)
    fun failedBundleIds(userId: String): Set<String>
    fun addFailedBundleIds(userId: String, ids: Collection<String>)
}

internal class SettingsStoreAndBundleFailureStore(
    private val settingsDao: SettingsDao,
) : StoreAndBundleFailureStore {
    override fun failedFreeListingIds(userId: String): Set<String> =
        settingsDao.failedFreeListingIds(userId)

    override fun addFailedFreeListingIds(userId: String, ids: Collection<String>) =
        settingsDao.addFailedFreeListingIds(userId, ids)

    override fun failedBundleIds(userId: String): Set<String> =
        settingsDao.failedBundleIds(userId)

    override fun addFailedBundleIds(userId: String, ids: Collection<String>) =
        settingsDao.addFailedBundleIds(userId, ids)
}

/**
 * Coordinates automatic & manual detection and one-click claiming of official free VRChat store
 * items (including VRC+ 100% discounted listings) and unopened inventory bundles.
 */
@OptIn(ExperimentalTime::class)
class StoreAndBundleClaimService internal constructor(
    private val gateway: StoreAndBundleGateway,
    private val failureStore: StoreAndBundleFailureStore,
    private val logger: Logger? = null,
    private val clock: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    private val storeIds: List<String> = EconomyApi.OFFICIAL_STORE_IDS,
    private val autoCheckIntervalMs: Long = DEFAULT_AUTO_CHECK_INTERVAL_MS,
    private val failureRetryIntervalMs: Long = DEFAULT_FAILURE_RETRY_INTERVAL_MS,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : AutoCloseable {
    constructor(
        authService: AuthService,
        economyApi: EconomyApi,
        inventoryApi: InventoryApi,
        settingsDao: SettingsDao,
        logger: Logger,
    ) : this(
        gateway = NetworkStoreAndBundleGateway(authService, economyApi, inventoryApi),
        failureStore = SettingsStoreAndBundleFailureStore(settingsDao),
        logger = logger,
    )

    private val serviceScope = CoroutineScope(SupervisorJob() + ioDispatcher)
    private val mutex = Mutex()
    private val _state = MutableStateFlow(StoreAndBundlePromptState())
    val state: StateFlow<StoreAndBundlePromptState> = _state.asStateFlow()

    private val _events = MutableSharedFlow<StoreAndBundleEvent>(
        extraBufferCapacity = 16,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val events: SharedFlow<StoreAndBundleEvent> = _events.asSharedFlow()

    private val _scheduleWakeups = MutableSharedFlow<Unit>(
        extraBufferCapacity = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val scheduleWakeups: SharedFlow<Unit> = _scheduleWakeups.asSharedFlow()

    private var activeUserId: String? = null
    private var sessionGeneration: Long = 0L
    private var activeManualCheckId: Long = 0L
    private var nextDialogId: Long = 0L
    private var freeStoreAlertsEnabled: Boolean = true
    private var bundleAlertsEnabled: Boolean = true
    private val shownFreeListingIds = mutableSetOf<String>()
    private val shownBundleIds = mutableSetOf<String>()
    private val externallyConsumedDuringSubmit = mutableSetOf<String>()
    private var nextFreeStoreAutoCheckAtMs: Long? = null
    private var nextBundleAutoCheckAtMs: Long? = null
    private var autoCheckFreeInFlight: Boolean = false
    private var autoCheckBundlesInFlight: Boolean = false
    private var queuedFreeListings: List<FreeStoreListing> = emptyList()
    private var queuedFreeManual: Boolean = false
    private var queuedBundles: List<ClaimableInventoryBundle> = emptyList()
    private var queuedBundlesManual: Boolean = false

    override fun close() {
        serviceScope.cancel()
    }

    /** Aligns internal session ownership; clears prompts and per-session caches when switching accounts. */
    suspend fun syncSession(session: AuthenticatedAccount?) {
        mutex.withLock {
            val nextUserId = session?.account?.userId
            if (nextUserId == null || nextUserId != activeUserId) {
                resetSessionLocked(nextUserId)
            }
        }
    }

    /** Updates tracked notification preferences and hides any automatic dialog that was just turned off. */
    suspend fun onPreferencesChanged(freeStoreEnabled: Boolean, bundlesEnabled: Boolean) {
        mutex.withLock {
            freeStoreAlertsEnabled = freeStoreEnabled
            bundleAlertsEnabled = bundlesEnabled
            if (!freeStoreEnabled && !queuedFreeManual) {
                queuedFreeListings = emptyList()
            }
            if (!bundlesEnabled && !queuedBundlesManual) {
                queuedBundles = emptyList()
            }
            val current = _state.value.activeDialog ?: return
            if (current.isManual || current.isSubmitting) return
            val shouldClose = when (current) {
                is StoreAndBundleDialog.FreeStoreItems -> !freeStoreEnabled
                is StoreAndBundleDialog.InventoryBundles -> !bundlesEnabled
            }
            if (shouldClose) {
                advanceDialogLocked()
            }
        }
    }

    /**
     * Returns milliseconds until the next automatic check is due for [session], or `null` when both
     * checks are disabled. Aligns session state inside the lock to avoid cross-effect race conditions.
     */
    suspend fun nextAutoCheckDelayMs(
        session: AuthenticatedAccount,
        checkFreeStore: Boolean,
        checkBundles: Boolean,
    ): Long? = mutex.withLock {
        alignSessionLocked(session)
        if (!checkFreeStore && !checkBundles) return@withLock null
        val now = clock()
        clampAutoCheckDeadlinesLocked(now)
        val inFlightMinDelayMs = failureRetryIntervalMs.coerceAtLeast(1L)
        val delays = buildList {
            if (checkFreeStore) {
                val nextAt = nextFreeStoreAutoCheckAtMs
                val baseDelay = if (nextAt == null) 0L else (nextAt - now).coerceAtLeast(0L)
                add(if (autoCheckFreeInFlight) baseDelay.coerceAtLeast(inFlightMinDelayMs) else baseDelay)
            }
            if (checkBundles) {
                val nextAt = nextBundleAutoCheckAtMs
                val baseDelay = if (nextAt == null) 0L else (nextAt - now).coerceAtLeast(0L)
                add(if (autoCheckBundlesInFlight) baseDelay.coerceAtLeast(inFlightMinDelayMs) else baseDelay)
            }
        }
        delays.minOrNull()
    }

    /** Runs automatic detection for enabled categories whose throttle window has elapsed. */
    suspend fun checkIfDue(
        session: AuthenticatedAccount,
        checkFreeStore: Boolean,
        checkBundles: Boolean,
    ) {
        if (!checkFreeStore && !checkBundles) return
        val reservation = mutex.withLock {
            alignSessionLocked(session)
            val now = clock()
            clampAutoCheckDeadlinesLocked(now)
            val shouldCheckFree = checkFreeStore &&
                !autoCheckFreeInFlight &&
                (nextFreeStoreAutoCheckAtMs == null || now >= nextFreeStoreAutoCheckAtMs!!)
            val shouldCheckBundles = checkBundles &&
                !autoCheckBundlesInFlight &&
                (nextBundleAutoCheckAtMs == null || now >= nextBundleAutoCheckAtMs!!)
            if (!shouldCheckFree && !shouldCheckBundles) return@withLock null
            val previousFreeAt = nextFreeStoreAutoCheckAtMs
            val previousBundleAt = nextBundleAutoCheckAtMs
            val reservedFreeAt = if (shouldCheckFree) now + failureRetryIntervalMs else null
            val reservedBundleAt = if (shouldCheckBundles) now + failureRetryIntervalMs else null
            if (shouldCheckFree) {
                autoCheckFreeInFlight = true
                nextFreeStoreAutoCheckAtMs = reservedFreeAt
            }
            if (shouldCheckBundles) {
                autoCheckBundlesInFlight = true
                nextBundleAutoCheckAtMs = reservedBundleAt
            }
            val userId = session.account.userId
            AutoCheckReservation(
                sessionGeneration = sessionGeneration,
                plan = CheckPlan(
                    userId = userId,
                    checkFreeStore = shouldCheckFree,
                    checkBundles = shouldCheckBundles,
                    forceRefreshCurrentUser = false,
                    excludedFreeIds = shownFreeListingIds + safeReadFailedFreeIds(userId),
                    excludedBundleIds = shownBundleIds + safeReadFailedBundleIds(userId),
                ),
                previousFreeAt = previousFreeAt,
                previousBundleAt = previousBundleAt,
                reservedFreeAt = reservedFreeAt,
                reservedBundleAt = reservedBundleAt,
            )
        } ?: return

        val plan = reservation.plan
        var completedNormally = false
        try {
            val outcome = executeCheck(plan)
            completedNormally = true
            var clearedInFlight = false
            mutex.withLock {
                if (sessionGeneration != reservation.sessionGeneration) return
                if (plan.checkFreeStore && autoCheckFreeInFlight) {
                    autoCheckFreeInFlight = false
                    clearedInFlight = true
                }
                if (plan.checkBundles && autoCheckBundlesInFlight) {
                    autoCheckBundlesInFlight = false
                    clearedInFlight = true
                }
                if (outcome == null || !isSameUserStillActiveLocked(plan.userId)) return@withLock
                val now = clock()
                if (plan.checkFreeStore) {
                    if (outcome.freeStoreSucceeded) {
                        nextFreeStoreAutoCheckAtMs = now + autoCheckIntervalMs
                    } else if (nextFreeStoreAutoCheckAtMs == reservation.reservedFreeAt) {
                        nextFreeStoreAutoCheckAtMs = now + failureRetryIntervalMs
                    }
                }
                if (plan.checkBundles) {
                    if (outcome.bundlesSucceeded) {
                        nextBundleAutoCheckAtMs = now + autoCheckIntervalMs
                    } else if (nextBundleAutoCheckAtMs == reservation.reservedBundleAt) {
                        nextBundleAutoCheckAtMs = now + failureRetryIntervalMs
                    }
                }
                val newFree = if (freeStoreAlertsEnabled) {
                    outcome.freeListings.filter { it.id !in shownFreeListingIds }
                } else {
                    emptyList()
                }
                val newBundles = if (bundleAlertsEnabled) {
                    outcome.bundles.filter { it.id !in shownBundleIds }
                } else {
                    emptyList()
                }
                presentDiscoveredItemsLocked(
                    freeListings = newFree,
                    bundles = newBundles,
                    isManual = false,
                )
            }
            if (clearedInFlight) {
                _scheduleWakeups.tryEmit(Unit)
            }
        } finally {
            if (!completedNormally) {
                // Roll back only our own untouched reservation so cancellation never penalizes the next check
                // and never overwrites a fresher cooldown written by a concurrent checkNow or another session.
                var shouldWakeup = false
                withContext(NonCancellable) {
                    mutex.withLock {
                        if (sessionGeneration == reservation.sessionGeneration) {
                            if (plan.checkFreeStore) {
                                if (autoCheckFreeInFlight) {
                                    autoCheckFreeInFlight = false
                                    shouldWakeup = true
                                }
                                if (nextFreeStoreAutoCheckAtMs == reservation.reservedFreeAt) {
                                    nextFreeStoreAutoCheckAtMs = reservation.previousFreeAt
                                    shouldWakeup = true
                                }
                            }
                            if (plan.checkBundles) {
                                if (autoCheckBundlesInFlight) {
                                    autoCheckBundlesInFlight = false
                                    shouldWakeup = true
                                }
                                if (nextBundleAutoCheckAtMs == reservation.reservedBundleAt) {
                                    nextBundleAutoCheckAtMs = reservation.previousBundleAt
                                    shouldWakeup = true
                                }
                            }
                        }
                    }
                }
                if (shouldWakeup) {
                    _scheduleWakeups.tryEmit(Unit)
                }
            }
        }
    }

    /** Launches a manual check inside the service scope so navigating away from Settings never cancels it. */
    fun requestManualCheck(session: AuthenticatedAccount) {
        serviceScope.launch {
            checkNow(session)
        }
    }

    /**
     * Forces an immediate manual check across official free store items and unopened bundles.
     * Refreshes `currentUser` (picking up newly activated VRC+) and allows retrying previously failed IDs.
     */
    suspend fun checkNow(session: AuthenticatedAccount) {
        val (startGeneration, manualCheckId, plan) = mutex.withLock {
            alignSessionLocked(session)
            if (_state.value.isManualChecking) return
            val checkId = ++activeManualCheckId
            _state.value = _state.value.copy(isManualChecking = true)
            Triple(
                sessionGeneration,
                checkId,
                CheckPlan(
                    userId = session.account.userId,
                    checkFreeStore = true,
                    checkBundles = true,
                    forceRefreshCurrentUser = true,
                    excludedFreeIds = emptySet(),
                    excludedBundleIds = emptySet(),
                ),
            )
        }

        var outcome: CheckOutcome? = null
        var completedNormally = false
        try {
            outcome = executeCheck(plan)
            completedNormally = true
        } finally {
            if (!completedNormally) {
                withContext(NonCancellable) {
                    mutex.withLock {
                        if (sessionGeneration == startGeneration && activeManualCheckId == manualCheckId) {
                            _state.value = _state.value.copy(isManualChecking = false)
                        }
                    }
                }
            }
        }

        val eventToEmit = mutex.withLock {
            if (sessionGeneration != startGeneration || activeManualCheckId != manualCheckId) {
                return@withLock null
            }
            _state.value = _state.value.copy(isManualChecking = false)
            val resolved = outcome ?: return@withLock null
            if (!isSameUserStillActiveLocked(plan.userId)) return@withLock null
            val now = clock()
            if (resolved.freeStoreSucceeded) nextFreeStoreAutoCheckAtMs = now + autoCheckIntervalMs
            if (resolved.bundlesSucceeded) nextBundleAutoCheckAtMs = now + autoCheckIntervalMs

            when {
                resolved.freeListings.isNotEmpty() || resolved.bundles.isNotEmpty() -> {
                    presentDiscoveredItemsLocked(
                        freeListings = resolved.freeListings,
                        bundles = resolved.bundles,
                        isManual = true,
                    )
                    null
                }
                !resolved.freeStoreSucceeded || !resolved.bundlesSucceeded -> StoreAndBundleEvent.ManualCheckFailed
                else -> StoreAndBundleEvent.ManualCheckUpToDate
            }
        }
        eventToEmit?.let { _events.tryEmit(it) }
    }

    /**
     * Claims the selected listings (or all listings when [selectedListingIds] is `null`) in the
     * active free store dialog.
     * Returns `true` when the dialog was resolved and closed (safe to apply "Don't show again"), or
     * `false` when nothing was selected, the dialog remains open for retry, or the session became invalid.
     */
    suspend fun claimActiveFreeItems(
        expectedDialogId: Long? = null,
        selectedListingIds: Set<String>? = null,
    ): Boolean {
        val (startGeneration, userId, dialog, targetListings) = mutex.withLock {
            val current = _state.value.activeDialog as? StoreAndBundleDialog.FreeStoreItems ?: return false
            if (current.isSubmitting) return false
            if (expectedDialogId != null && current.dialogId != expectedDialogId) return false
            val currentUserId = activeUserId ?: return false
            val targets = if (selectedListingIds == null) {
                current.listings
            } else {
                current.listings.filter { it.id in selectedListingIds }
            }
            if (targets.isEmpty()) return false
            _state.value = _state.value.copy(
                activeDialog = current.copy(isSubmitting = true, error = null),
            )
            ClaimAttemptContext(sessionGeneration, currentUserId, current, targets)
        }

        val claimedIds = mutableSetOf<String>()
        val permanentFailures = mutableListOf<String>()
        val retryableListings = mutableListOf<FreeStoreListing>()
        var sessionLost = false
        var completedNormally = false

        try {
            for (listing in targetListings) {
                val stillActive = mutex.withLock {
                    sessionGeneration == startGeneration && isSameUserStillActiveLocked(userId)
                }
                if (!stillActive) {
                    sessionLost = true
                    break
                }
                val response = gateway.claimFreeListing(userId, listing.id)
                if (response == null) {
                    sessionLost = true
                    break
                }
                val stillActiveAfterCall = mutex.withLock {
                    sessionGeneration == startGeneration && isSameUserStillActiveLocked(userId)
                }
                if (!stillActiveAfterCall) {
                    if (response.result.isSuccess) {
                        claimedIds.add(listing.id)
                    }
                    sessionLost = true
                    break
                }
                response.result.fold(
                    onSuccess = { claimedIds.add(listing.id) },
                    onFailure = { error ->
                        logger?.warn("Failed to claim free store listing ${listing.id}: ${error.message.orEmpty()}")
                        if (isPermanentClaimRejection(error)) {
                            permanentFailures.add(listing.id)
                        } else {
                            retryableListings.add(listing)
                        }
                    },
                )
            }
            completedNormally = true
        } finally {
            if (!completedNormally) {
                withContext(NonCancellable) {
                    val persistFailures = mutex.withLock {
                        val sameGeneration = sessionGeneration == startGeneration && activeUserId == userId
                        if (sameGeneration) {
                            claimedIds.forEach { shownFreeListingIds.add(it) }
                            permanentFailures.forEach { shownFreeListingIds.add(it) }
                            retryableListings.forEach { shownFreeListingIds.remove(it.id) }
                            pruneQueuedFreeListingsLocked(claimedIds + permanentFailures)
                        }
                        val current = _state.value.activeDialog as? StoreAndBundleDialog.FreeStoreItems
                        if (sameGeneration && current != null && current.dialogId == dialog.dialogId) {
                            val remaining = current.listings.filterNot {
                                it.id in claimedIds || it.id in permanentFailures
                            }
                            if (remaining.isEmpty()) {
                                advanceDialogLocked()
                            } else {
                                _state.value = _state.value.copy(
                                    activeDialog = current.copy(listings = remaining, isSubmitting = false),
                                )
                            }
                        }
                        sameGeneration && permanentFailures.isNotEmpty()
                    }
                    if (persistFailures) {
                        safeAddFailedFreeIds(userId, permanentFailures)
                    }
                    if (claimedIds.isNotEmpty()) {
                        _events.tryEmit(StoreAndBundleEvent.InventoryChanged(userId))
                    }
                }
            }
        }

        if (permanentFailures.isNotEmpty()) {
            safeAddFailedFreeIds(userId, permanentFailures)
        }

        val claimedCount = claimedIds.size
        val failedCount = permanentFailures.size + retryableListings.size

        if (sessionLost) {
            mutex.withLock {
                if (sessionGeneration == startGeneration &&
                    _state.value.activeDialog?.dialogId == dialog.dialogId
                ) {
                    _state.value = _state.value.copy(activeDialog = null)
                }
            }
            if (claimedCount > 0) {
                _events.tryEmit(StoreAndBundleEvent.FreeItemsClaimed(claimedCount, failedCount))
                _events.tryEmit(StoreAndBundleEvent.InventoryChanged(userId))
            }
            return false
        }

        var dialogClosed = false
        var shouldFollowUpBundles = false
        mutex.withLock {
            if (sessionGeneration != startGeneration ||
                !isSameUserStillActiveLocked(userId) ||
                _state.value.activeDialog?.dialogId != dialog.dialogId
            ) {
                return false
            }
            // Restore shownFreeListingIds for resolved items (including after a prior retry) and allow
            // transient failures to surface again on future checks rather than staying hidden all session.
            claimedIds.forEach { shownFreeListingIds.add(it) }
            permanentFailures.forEach { shownFreeListingIds.add(it) }
            retryableListings.forEach { shownFreeListingIds.remove(it.id) }
            pruneQueuedFreeListingsLocked(claimedIds + permanentFailures)
            when {
                claimedCount > 0 -> {
                    advanceDialogLocked()
                    dialogClosed = true
                    shouldFollowUpBundles = dialog.isManual || bundleAlertsEnabled
                }
                retryableListings.isNotEmpty() -> {
                    val active = _state.value.activeDialog as? StoreAndBundleDialog.FreeStoreItems ?: dialog
                    val remainingListings = active.listings.filterNot { it.id in permanentFailures }
                    _state.value = _state.value.copy(
                        activeDialog = active.copy(
                            listings = remainingListings,
                            isSubmitting = false,
                            error = StoreClaimError.ClaimFailed,
                        ),
                    )
                    dialogClosed = false
                }
                else -> {
                    advanceDialogLocked()
                    dialogClosed = true
                }
            }
        }

        if (claimedCount > 0 || (failedCount > 0 && retryableListings.isEmpty())) {
            _events.tryEmit(StoreAndBundleEvent.FreeItemsClaimed(claimedCount, failedCount))
        }
        if (claimedCount > 0) {
            _events.tryEmit(StoreAndBundleEvent.InventoryChanged(userId))
            if (shouldFollowUpBundles) {
                // Run asynchronously in serviceScope so claimActiveFreeItems returns immediately once
                // the dialog closes (letting the UI persist "Don't show again" without blocking on network).
                serviceScope.launch {
                    recheckBundlesAfterFreeClaim(
                        startGeneration = startGeneration,
                        userId = userId,
                        isManual = dialog.isManual,
                    )
                }
            }
        }
        return dialogClosed
    }

    /**
     * Consumes (opens) the selected bundles (or all bundles when [selectedBundleIds] is `null`)
     * currently presented in the active inventory bundle dialog.
     * Returns `true` when the dialog was resolved and closed, or `false` when nothing was selected,
     * the dialog remains open for retry, or the session became invalid.
     */
    suspend fun consumeActiveBundles(
        expectedDialogId: Long? = null,
        selectedBundleIds: Set<String>? = null,
    ): Boolean {
        val (startGeneration, userId, dialog, targetBundles) = mutex.withLock {
            val current = _state.value.activeDialog as? StoreAndBundleDialog.InventoryBundles ?: return false
            if (current.isSubmitting) return false
            if (expectedDialogId != null && current.dialogId != expectedDialogId) return false
            val currentUserId = activeUserId ?: return false
            val targets = if (selectedBundleIds == null) {
                current.bundles
            } else {
                current.bundles.filter { it.id in selectedBundleIds }
            }
            if (targets.isEmpty()) return false
            externallyConsumedDuringSubmit.clear()
            _state.value = _state.value.copy(
                activeDialog = current.copy(isSubmitting = true, error = null),
            )
            ClaimAttemptContext(sessionGeneration, currentUserId, current, targets)
        }

        val consumedIds = mutableSetOf<String>()
        val permanentFailures = mutableListOf<String>()
        val retryableBundles = mutableListOf<ClaimableInventoryBundle>()
        var sessionLost = false
        var completedNormally = false

        try {
            for (bundle in targetBundles) {
                val preCheck = mutex.withLock {
                    when {
                        sessionGeneration != startGeneration || !isSameUserStillActiveLocked(userId) -> -1
                        bundle.id in externallyConsumedDuringSubmit -> 0
                        else -> 1
                    }
                }
                if (preCheck < 0) {
                    sessionLost = true
                    break
                }
                if (preCheck == 0) continue
                val response = gateway.consumeBundle(userId, bundle.id)
                if (response == null) {
                    sessionLost = true
                    break
                }
                val stillActiveAfterCall = mutex.withLock {
                    sessionGeneration == startGeneration && isSameUserStillActiveLocked(userId)
                }
                if (!stillActiveAfterCall) {
                    if (response.result.isSuccess) {
                        consumedIds.add(bundle.id)
                    }
                    sessionLost = true
                    break
                }
                response.result.fold(
                    onSuccess = { consumedIds.add(bundle.id) },
                    onFailure = { error ->
                        logger?.warn("Failed to consume inventory bundle ${bundle.id}: ${error.message.orEmpty()}")
                        if (isPermanentClaimRejection(error)) {
                            permanentFailures.add(bundle.id)
                        } else {
                            retryableBundles.add(bundle)
                        }
                    },
                )
            }
            completedNormally = true
        } finally {
            if (!completedNormally) {
                withContext(NonCancellable) {
                    val persistFailures = mutex.withLock {
                        val sameGeneration = sessionGeneration == startGeneration && activeUserId == userId
                        val externallyConsumed = if (sameGeneration) externallyConsumedDuringSubmit.toSet() else emptySet()
                        if (sameGeneration) {
                            externallyConsumedDuringSubmit.clear()
                            consumedIds.forEach { shownBundleIds.add(it) }
                            permanentFailures.forEach { shownBundleIds.add(it) }
                            retryableBundles.forEach { shownBundleIds.remove(it.id) }
                            pruneQueuedBundlesLocked(consumedIds + permanentFailures + externallyConsumed)
                        }
                        val current = _state.value.activeDialog as? StoreAndBundleDialog.InventoryBundles
                        if (sameGeneration && current != null && current.dialogId == dialog.dialogId) {
                            val remaining = current.bundles.filterNot {
                                it.id in consumedIds || it.id in permanentFailures || it.id in externallyConsumed
                            }
                            if (remaining.isEmpty()) {
                                advanceDialogLocked()
                            } else {
                                _state.value = _state.value.copy(
                                    activeDialog = current.copy(bundles = remaining, isSubmitting = false),
                                )
                            }
                        }
                        sameGeneration && permanentFailures.isNotEmpty()
                    }
                    if (persistFailures) {
                        safeAddFailedBundleIds(userId, permanentFailures)
                    }
                    if (consumedIds.isNotEmpty()) {
                        _events.tryEmit(StoreAndBundleEvent.InventoryChanged(userId))
                    }
                }
            }
        }

        if (permanentFailures.isNotEmpty()) {
            safeAddFailedBundleIds(userId, permanentFailures)
        }

        val consumedCount = consumedIds.size
        val failedCount = permanentFailures.size + retryableBundles.size

        if (sessionLost) {
            mutex.withLock {
                if (sessionGeneration == startGeneration &&
                    _state.value.activeDialog?.dialogId == dialog.dialogId
                ) {
                    externallyConsumedDuringSubmit.clear()
                    _state.value = _state.value.copy(activeDialog = null)
                }
            }
            if (consumedCount > 0) {
                _events.tryEmit(StoreAndBundleEvent.BundlesConsumed(consumedCount, failedCount))
                _events.tryEmit(StoreAndBundleEvent.InventoryChanged(userId))
            }
            return false
        }

        var dialogClosed = false
        mutex.withLock {
            if (sessionGeneration != startGeneration ||
                !isSameUserStillActiveLocked(userId) ||
                _state.value.activeDialog?.dialogId != dialog.dialogId
            ) {
                return false
            }
            val externallyConsumed = externallyConsumedDuringSubmit.toSet()
            externallyConsumedDuringSubmit.clear()
            consumedIds.forEach { shownBundleIds.add(it) }
            permanentFailures.forEach { shownBundleIds.add(it) }
            retryableBundles.forEach { shownBundleIds.remove(it.id) }
            pruneQueuedBundlesLocked(consumedIds + permanentFailures + externallyConsumed)
            when {
                consumedCount > 0 -> {
                    advanceDialogLocked()
                    dialogClosed = true
                }
                retryableBundles.isNotEmpty() -> {
                    val active = _state.value.activeDialog as? StoreAndBundleDialog.InventoryBundles ?: dialog
                    val remainingBundles = active.bundles.filterNot {
                        it.id in permanentFailures || it.id in externallyConsumed
                    }
                    if (remainingBundles.isEmpty()) {
                        advanceDialogLocked()
                        dialogClosed = true
                    } else {
                        _state.value = _state.value.copy(
                            activeDialog = active.copy(
                                bundles = remainingBundles,
                                isSubmitting = false,
                                error = StoreClaimError.ConsumeFailed,
                            ),
                        )
                        dialogClosed = false
                    }
                }
                else -> {
                    advanceDialogLocked()
                    dialogClosed = true
                }
            }
        }

        if (consumedCount > 0 || (failedCount > 0 && retryableBundles.isEmpty())) {
            _events.tryEmit(StoreAndBundleEvent.BundlesConsumed(consumedCount, failedCount))
        }
        if (consumedCount > 0) {
            _events.tryEmit(StoreAndBundleEvent.InventoryChanged(userId))
        }
        return dialogClosed
    }

    /** Dismisses the currently visible dialog (unless submitting); returns `true` only if dismissed. */
    suspend fun dismissActiveDialog(expectedDialogId: Long? = null): Boolean = mutex.withLock {
        val current = _state.value.activeDialog ?: return@withLock false
        if (current.isSubmitting) return@withLock false
        if (expectedDialogId != null && current.dialogId != expectedDialogId) return@withLock false
        advanceDialogLocked()
        true
    }

    /** Removes a bundle that was already opened from InventoryScreen from queued/active prompts. */
    suspend fun onBundleConsumedExternally(userId: String, bundleId: String) {
        mutex.withLock {
            if (activeUserId != userId) return
            shownBundleIds.add(bundleId)
            pruneQueuedBundlesLocked(setOf(bundleId))
            val active = _state.value.activeDialog as? StoreAndBundleDialog.InventoryBundles ?: return
            if (active.isSubmitting) {
                externallyConsumedDuringSubmit.add(bundleId)
                return
            }
            val remaining = active.bundles.filterNot { it.id == bundleId }
            if (remaining.size != active.bundles.size) {
                if (remaining.isEmpty()) {
                    advanceDialogLocked()
                } else {
                    _state.value = _state.value.copy(activeDialog = active.copy(bundles = remaining))
                }
            }
        }
    }

    private suspend fun recheckBundlesAfterFreeClaim(
        startGeneration: Long,
        userId: String,
        isManual: Boolean,
    ) {
        val excludedBundleIds = mutex.withLock {
            if (sessionGeneration != startGeneration || activeUserId != userId) return
            if (!isManual && !bundleAlertsEnabled) return
            if (isManual) emptySet() else safeReadFailedBundleIds(userId)
        }
        val response = gateway.fetchInventoryBundles(userId) ?: return
        val bundles = response.result.getOrElse { error ->
            logger?.warn("Failed to recheck inventory bundles after free store claim: ${error.message.orEmpty()}")
            return
        }
        val claimable = selectClaimableBundles(
            items = bundles.data,
            excludedBundleIds = excludedBundleIds,
        )
        if (claimable.isEmpty()) return
        mutex.withLock {
            if (sessionGeneration != startGeneration || !isSameUserStillActiveLocked(userId)) return
            if (!isManual && !bundleAlertsEnabled) return
            val existingIds = buildSet {
                (_state.value.activeDialog as? StoreAndBundleDialog.InventoryBundles)
                    ?.bundles?.forEach { add(it.id) }
                queuedBundles.forEach { add(it.id) }
            }
            val fresh = claimable.filter { it.id !in existingIds && it.id !in shownBundleIds }
            if (fresh.isEmpty()) return
            presentDiscoveredItemsLocked(
                freeListings = emptyList(),
                bundles = fresh,
                isManual = isManual,
            )
        }
    }

    private suspend fun executeCheck(plan: CheckPlan): CheckOutcome? {
        // Run sequentially because AuthService serializes authenticated calls behind authMutex anyway;
        // sequential execution also lets 401 re-authentication propagate cleanly across every call.
        val freeResult = if (plan.checkFreeStore) {
            fetchClaimableFreeListings(
                userId = plan.userId,
                forceRefreshCurrentUser = plan.forceRefreshCurrentUser,
                excludedListingIds = plan.excludedFreeIds,
            ) ?: return null
        } else {
            null
        }
        val bundleResult = if (plan.checkBundles) {
            fetchClaimableBundles(
                userId = plan.userId,
                excludedBundleIds = plan.excludedBundleIds,
            ) ?: return null
        } else {
            null
        }

        return CheckOutcome(
            freeStoreSucceeded = freeResult?.succeeded ?: false,
            freeListings = freeResult?.items ?: emptyList(),
            bundlesSucceeded = bundleResult?.succeeded ?: false,
            bundles = bundleResult?.items ?: emptyList(),
        )
    }

    private suspend fun fetchClaimableFreeListings(
        userId: String,
        forceRefreshCurrentUser: Boolean,
        excludedListingIds: Set<String>,
    ): CategoryFetchResult<FreeStoreListing>? {
        val userResponse = gateway.fetchCurrentUser(userId, forceRefreshCurrentUser) ?: return null
        val currentUser = userResponse.result.getOrElse { error ->
            logger?.warn("Failed to resolve current user before free store check: ${error.message.orEmpty()}")
            return CategoryFetchResult(succeeded = false, items = emptyList())
        }

        val shelves = mutableListOf<StoreShelfData>()
        for (storeId in storeIds) {
            val response = gateway.fetchStoreShelves(userId, storeId) ?: return null
            val storeShelves = response.result.getOrElse { error ->
                logger?.warn("Failed to fetch VRChat store shelves for $storeId: ${error.message.orEmpty()}")
                return CategoryFetchResult(succeeded = false, items = emptyList())
            }
            shelves.addAll(storeShelves)
        }

        val resolvedUserId = currentUser.id.ifBlank { userId }
        val purchasesResult = fetchAllProductPurchases(userId = userId, buyerId = resolvedUserId) ?: return null
        if (!purchasesResult.succeeded) {
            return CategoryFetchResult(succeeded = false, items = emptyList())
        }

        val listings = selectClaimableFreeListings(
            shelves = shelves,
            purchases = purchasesResult.purchases,
            userId = resolvedUserId,
            isVrcPlusSupporter = currentUser.isSupporter,
            excludedListingIds = excludedListingIds,
        )
        return CategoryFetchResult(succeeded = true, items = listings)
    }

    private suspend fun fetchAllProductPurchases(
        userId: String,
        buyerId: String,
    ): PurchasesFetchResult? {
        val collected = mutableListOf<ProductPurchaseData>()
        val seenPurchaseIds = mutableSetOf<String>()
        var offset = 0
        repeat(MAX_PURCHASE_PAGES) {
            val response = gateway.fetchProductPurchases(
                userId = userId,
                buyerId = buyerId,
                n = EconomyApi.MAX_PURCHASE_PAGE_SIZE,
                offset = offset,
            ) ?: return null
            val page = response.result.getOrElse { error ->
                logger?.warn("Failed to fetch product purchases at offset $offset: ${error.message.orEmpty()}")
                return PurchasesFetchResult(succeeded = false, purchases = emptyList())
            }
            var newUniqueCount = 0
            for (purchase in page) {
                if (purchase.purchaseId.isBlank() || seenPurchaseIds.add(purchase.purchaseId)) {
                    collected.add(purchase)
                    newUniqueCount++
                }
            }
            if (page.size < EconomyApi.MAX_PURCHASE_PAGE_SIZE || newUniqueCount == 0) {
                return PurchasesFetchResult(succeeded = true, purchases = collected)
            }
            offset += page.size
        }
        logger?.warn("Product purchases pagination exceeded $MAX_PURCHASE_PAGES pages; aborting ownership check")
        return PurchasesFetchResult(succeeded = false, purchases = emptyList())
    }

    private suspend fun fetchClaimableBundles(
        userId: String,
        excludedBundleIds: Set<String>,
    ): CategoryFetchResult<ClaimableInventoryBundle>? {
        val response = gateway.fetchInventoryBundles(userId) ?: return null
        val inventory = response.result.getOrElse { error ->
            logger?.warn("Failed to check inventory bundles: ${error.message.orEmpty()}")
            return CategoryFetchResult(succeeded = false, items = emptyList())
        }
        val bundles = selectClaimableBundles(
            items = inventory.data,
            excludedBundleIds = excludedBundleIds,
        )
        return CategoryFetchResult(succeeded = true, items = bundles)
    }

    private fun safeReadFailedFreeIds(userId: String): Set<String> =
        runCatching { failureStore.failedFreeListingIds(userId) }
            .onFailure { logger?.warn("Failed to read failed free listing IDs: ${it.message.orEmpty()}") }
            .getOrDefault(emptySet())

    private fun safeReadFailedBundleIds(userId: String): Set<String> =
        runCatching { failureStore.failedBundleIds(userId) }
            .onFailure { logger?.warn("Failed to read failed bundle IDs: ${it.message.orEmpty()}") }
            .getOrDefault(emptySet())

    private fun safeAddFailedFreeIds(userId: String, ids: Collection<String>) {
        runCatching { failureStore.addFailedFreeListingIds(userId, ids) }
            .onFailure { logger?.warn("Failed to persist failed free listing IDs: ${it.message.orEmpty()}") }
    }

    private fun safeAddFailedBundleIds(userId: String, ids: Collection<String>) {
        runCatching { failureStore.addFailedBundleIds(userId, ids) }
            .onFailure { logger?.warn("Failed to persist failed bundle IDs: ${it.message.orEmpty()}") }
    }

    private fun alignSessionLocked(session: AuthenticatedAccount) {
        if (activeUserId != session.account.userId) {
            resetSessionLocked(session.account.userId)
        }
    }

    private fun resetSessionLocked(nextUserId: String?) {
        sessionGeneration++
        activeUserId = nextUserId
        shownFreeListingIds.clear()
        shownBundleIds.clear()
        externallyConsumedDuringSubmit.clear()
        nextFreeStoreAutoCheckAtMs = null
        nextBundleAutoCheckAtMs = null
        autoCheckFreeInFlight = false
        autoCheckBundlesInFlight = false
        queuedFreeListings = emptyList()
        queuedFreeManual = false
        queuedBundles = emptyList()
        queuedBundlesManual = false
        _state.value = StoreAndBundlePromptState()
    }

    private fun clampAutoCheckDeadlinesLocked(now: Long) {
        val maxWindowMs = maxOf(autoCheckIntervalMs, failureRetryIntervalMs).coerceAtLeast(1L)
        if (!autoCheckFreeInFlight) {
            nextFreeStoreAutoCheckAtMs?.let { nextAt ->
                if (nextAt - now > maxWindowMs) {
                    nextFreeStoreAutoCheckAtMs = now + maxWindowMs
                }
            }
        }
        if (!autoCheckBundlesInFlight) {
            nextBundleAutoCheckAtMs?.let { nextAt ->
                if (nextAt - now > maxWindowMs) {
                    nextBundleAutoCheckAtMs = now + maxWindowMs
                }
            }
        }
    }

    private fun pruneQueuedFreeListingsLocked(idsToRemove: Set<String>) {
        if (idsToRemove.isEmpty() || queuedFreeListings.isEmpty()) return
        queuedFreeListings = queuedFreeListings.filterNot { it.id in idsToRemove }
        if (queuedFreeListings.isEmpty()) {
            queuedFreeManual = false
        }
    }

    private fun pruneQueuedBundlesLocked(idsToRemove: Set<String>) {
        if (idsToRemove.isEmpty() || queuedBundles.isEmpty()) return
        queuedBundles = queuedBundles.filterNot { it.id in idsToRemove }
        if (queuedBundles.isEmpty()) {
            queuedBundlesManual = false
        }
    }

    private fun isSameUserStillActiveLocked(userId: String): Boolean =
        activeUserId == userId && gateway.isCurrentUser(userId)

    private fun presentDiscoveredItemsLocked(
        freeListings: List<FreeStoreListing>,
        bundles: List<ClaimableInventoryBundle>,
        isManual: Boolean,
    ) {
        if (freeListings.isEmpty() && bundles.isEmpty()) return

        freeListings.forEach { shownFreeListingIds.add(it.id) }
        bundles.forEach { shownBundleIds.add(it.id) }

        when (val active = _state.value.activeDialog) {
            null -> {
                if (freeListings.isNotEmpty()) {
                    _state.value = _state.value.copy(
                        activeDialog = StoreAndBundleDialog.FreeStoreItems(
                            dialogId = ++nextDialogId,
                            listings = freeListings,
                            isManual = isManual,
                        ),
                    )
                    if (bundles.isNotEmpty()) {
                        queuedBundles = mergeBundles(queuedBundles, bundles)
                        queuedBundlesManual = queuedBundlesManual || isManual
                    }
                } else {
                    _state.value = _state.value.copy(
                        activeDialog = StoreAndBundleDialog.InventoryBundles(
                            dialogId = ++nextDialogId,
                            bundles = bundles,
                            isManual = isManual,
                        ),
                    )
                }
            }

            is StoreAndBundleDialog.FreeStoreItems -> {
                if (freeListings.isNotEmpty()) {
                    if (active.isSubmitting) {
                        val activeIds = active.listings.mapTo(mutableSetOf()) { it.id }
                        val extra = freeListings.filterNot { it.id in activeIds }
                        if (extra.isNotEmpty()) {
                            queuedFreeListings = mergeListings(queuedFreeListings, extra)
                            queuedFreeManual = queuedFreeManual || isManual
                        }
                    } else {
                        val merged = mergeListings(active.listings, freeListings)
                        pruneQueuedFreeListingsLocked(merged.mapTo(mutableSetOf()) { it.id })
                        _state.value = _state.value.copy(
                            activeDialog = active.copy(
                                listings = merged,
                                isManual = active.isManual || isManual,
                            ),
                        )
                    }
                }
                if (bundles.isNotEmpty()) {
                    queuedBundles = mergeBundles(queuedBundles, bundles)
                    queuedBundlesManual = queuedBundlesManual || isManual
                }
            }

            is StoreAndBundleDialog.InventoryBundles -> {
                if (active.isSubmitting) {
                    if (freeListings.isNotEmpty()) {
                        queuedFreeListings = mergeListings(queuedFreeListings, freeListings)
                        queuedFreeManual = queuedFreeManual || isManual
                    }
                    if (bundles.isNotEmpty()) {
                        val activeIds = active.bundles.mapTo(mutableSetOf()) { it.id }
                        val extra = bundles.filterNot { it.id in activeIds }
                        if (extra.isNotEmpty()) {
                            queuedBundles = mergeBundles(queuedBundles, extra)
                            queuedBundlesManual = queuedBundlesManual || isManual
                        }
                    }
                } else if (freeListings.isNotEmpty()) {
                    // Prioritize free store items so claiming them can drop additional bundles before opening.
                    val mergedFree = mergeListings(queuedFreeListings, freeListings)
                    val mergedManual = queuedFreeManual || isManual
                    queuedFreeListings = emptyList()
                    queuedFreeManual = false
                    queuedBundles = mergeBundles(mergeBundles(queuedBundles, active.bundles), bundles)
                    queuedBundlesManual = queuedBundlesManual || active.isManual || isManual
                    _state.value = _state.value.copy(
                        activeDialog = StoreAndBundleDialog.FreeStoreItems(
                            dialogId = ++nextDialogId,
                            listings = mergedFree,
                            isManual = mergedManual,
                        ),
                    )
                } else if (bundles.isNotEmpty()) {
                    val merged = mergeBundles(active.bundles, bundles)
                    pruneQueuedBundlesLocked(merged.mapTo(mutableSetOf()) { it.id })
                    _state.value = _state.value.copy(
                        activeDialog = active.copy(
                            bundles = merged,
                            isManual = active.isManual || isManual,
                        ),
                    )
                }
            }
        }
    }

    private fun advanceDialogLocked() {
        val nextFree = queuedFreeListings
        if (nextFree.isNotEmpty()) {
            val nextManual = queuedFreeManual
            queuedFreeListings = emptyList()
            queuedFreeManual = false
            _state.value = _state.value.copy(
                activeDialog = StoreAndBundleDialog.FreeStoreItems(
                    dialogId = ++nextDialogId,
                    listings = nextFree,
                    isManual = nextManual,
                ),
            )
            return
        }
        val nextBundles = queuedBundles
        if (nextBundles.isNotEmpty()) {
            val nextManual = queuedBundlesManual
            queuedBundles = emptyList()
            queuedBundlesManual = false
            _state.value = _state.value.copy(
                activeDialog = StoreAndBundleDialog.InventoryBundles(
                    dialogId = ++nextDialogId,
                    bundles = nextBundles,
                    isManual = nextManual,
                ),
            )
        } else {
            _state.value = _state.value.copy(activeDialog = null)
        }
    }

    private data class AutoCheckReservation(
        val sessionGeneration: Long,
        val plan: CheckPlan,
        val previousFreeAt: Long?,
        val previousBundleAt: Long?,
        val reservedFreeAt: Long?,
        val reservedBundleAt: Long?,
    )

    private data class CheckPlan(
        val userId: String,
        val checkFreeStore: Boolean,
        val checkBundles: Boolean,
        val forceRefreshCurrentUser: Boolean,
        val excludedFreeIds: Set<String>,
        val excludedBundleIds: Set<String>,
    )

    private data class CheckOutcome(
        val freeStoreSucceeded: Boolean,
        val freeListings: List<FreeStoreListing>,
        val bundlesSucceeded: Boolean,
        val bundles: List<ClaimableInventoryBundle>,
    )

    private data class CategoryFetchResult<T>(
        val succeeded: Boolean,
        val items: List<T>,
    )

    private data class PurchasesFetchResult(
        val succeeded: Boolean,
        val purchases: List<ProductPurchaseData>,
    )

    companion object {
        const val DEFAULT_AUTO_CHECK_INTERVAL_MS: Long = 3L * 60L * 60L * 1000L
        const val DEFAULT_FAILURE_RETRY_INTERVAL_MS: Long = 15L * 60L * 1000L
        private const val MAX_PURCHASE_PAGES = 100

        /**
         * Known VRChat server-bugged inventory bundle templates that cannot be consumed.
         * Mirrors VRCX's ignore list to avoid unresolvable reminder loops.
         */
        val IGNORED_BUNDLE_TEMPLATE_IDS: Set<String> = setOf(
            "invt_08e50f24-8807-4ec2-a0f9-9e008371280b", // October Open Beta Content Drop
        )
    }
}

/**
 * Resolves the effective VRChat Credits price for [listing] given the user's VRC+ status.
 * Returns `null` when valid non-negative price data is missing so unknown listings are never treated as free.
 */
internal fun effectiveListingPrice(
    listing: ProductListingData,
    isVrcPlusSupporter: Boolean,
): Int? {
    val regular = listing.priceTokens?.takeIf { it >= 0 }
    val vrcPlus = listing.vrcPlusDiscountPrice?.takeIf { it >= 0 }
    return when {
        isVrcPlusSupporter && vrcPlus != null && regular != null -> minOf(regular, vrcPlus)
        isVrcPlusSupporter && vrcPlus != null -> vrcPlus
        else -> regular
    }
}

internal fun selectClaimableFreeListings(
    shelves: List<StoreShelfData>,
    purchases: List<ProductPurchaseData>,
    userId: String,
    isVrcPlusSupporter: Boolean,
    excludedListingIds: Set<String> = emptySet(),
): List<FreeStoreListing> {
    val normalizedUserId = userId.trim().takeIf(String::isNotEmpty)
    val activePurchases = if (normalizedUserId == null) {
        emptyList()
    } else {
        purchases.filter { purchase ->
            val ownerId = purchase.receiverId.trim().ifEmpty { purchase.buyerId.trim() }
            purchase.purchaseActive && ownerId == normalizedUserId
        }
    }
    val ownedListingIds = activePurchases.mapNotNullTo(mutableSetOf()) { it.listingId.trim().takeIf(String::isNotEmpty) }
    val ownedProductIds = activePurchases
        .asSequence()
        .flatMap { it.products.asSequence() }
        .mapNotNullTo(mutableSetOf()) { it.id.trim().takeIf(String::isNotEmpty) }

    val candidates = linkedMapOf<String, NormalizedFreeCandidate>()
    for (shelf in shelves) {
        for (listing in shelf.listings) {
            if (!listing.active || listing.id.isBlank()) continue
            if (listing.id in excludedListingIds || listing.id in candidates) continue
            val effectivePrice = effectiveListingPrice(listing, isVrcPlusSupporter)
            if (effectivePrice != 0) continue
            val productIds = listing.effectiveProductIds
                .asSequence()
                .map(String::trim)
                .filter(String::isNotEmpty)
                .distinct()
                .toList()
            if (isListingOwned(listing.id, productIds, ownedListingIds, ownedProductIds)) continue
            candidates[listing.id] = NormalizedFreeCandidate(listing, productIds, productIds.toSet())
        }
    }

    val candidateList = candidates.values.toList()
    return candidateList
        .withIndex()
        .filterNot { (index, candidate) -> isListingCoveredByAnotherCandidate(index, candidate, candidateList) }
        .map { (_, candidate) ->
            val listing = candidate.listing
            val regularPrice = listing.priceTokens
            FreeStoreListing(
                id = listing.id,
                displayName = normalizeVrchatStoreText(listing.displayName).ifBlank { listing.id },
                subtitle = listing.subtitle?.let(::normalizeVrchatStoreText)?.takeIf(String::isNotBlank),
                imageUrl = listing.resolvedImageUrl,
                isVrcPlusFree = isVrcPlusSupporter &&
                    listing.vrcPlusDiscountPrice == 0 &&
                    (regularPrice == null || regularPrice > 0),
                productIds = candidate.productIds,
            )
        }
}

internal fun selectClaimableBundles(
    items: List<InventoryItemData>,
    excludedBundleIds: Set<String> = emptySet(),
    ignoredTemplateIds: Set<String> = StoreAndBundleClaimService.IGNORED_BUNDLE_TEMPLATE_IDS,
): List<ClaimableInventoryBundle> {
    val seenIds = mutableSetOf<String>()
    return items.mapNotNull { item ->
        if (item.id.isBlank() || !seenIds.add(item.id)) return@mapNotNull null
        if (item.isArchived == true) return@mapNotNull null
        if (item.id in excludedBundleIds) return@mapNotNull null
        if (item.templateId != null && item.templateId in ignoredTemplateIds) return@mapNotNull null
        ClaimableInventoryBundle(
            id = item.id,
            templateId = item.templateId,
            name = item.name?.let(::normalizeVrchatStoreText)?.takeIf(String::isNotBlank),
            description = item.description?.let(::normalizeVrchatStoreText)?.takeIf(String::isNotBlank),
            imageUrl = item.displayImageUrl,
        )
    }
}

internal fun isPermanentClaimRejection(error: Throwable): Boolean =
    error is VRCApiException && error.code in PERMANENT_CLAIM_REJECTION_CODES

/** Restores VRChat's fullwidth/lookalike escaped punctuation symbols back to standard characters. */
internal fun normalizeVrchatStoreText(text: String): String {
    if (text.isEmpty()) return ""
    var result = text
    for ((lookalike, symbol) in VRCHAT_LOOKALIKE_SYMBOLS) {
        if (lookalike in result) {
            result = result.replace(lookalike, symbol)
        }
    }
    return result.replace(MULTIPLE_SPACES_REGEX, " ").trim()
}

private data class ClaimAttemptContext<D, T>(
    val startGeneration: Long,
    val userId: String,
    val dialog: D,
    val targets: List<T>,
)

private data class NormalizedFreeCandidate(
    val listing: ProductListingData,
    val productIds: List<String>,
    val productIdSet: Set<String>,
)

private fun isListingOwned(
    listingId: String,
    productIds: List<String>,
    ownedListingIds: Set<String>,
    ownedProductIds: Set<String>,
): Boolean {
    if (listingId in ownedListingIds) return true
    return productIds.isNotEmpty() && productIds.all { it in ownedProductIds }
}

private fun isListingCoveredByAnotherCandidate(
    index: Int,
    candidate: NormalizedFreeCandidate,
    candidates: List<NormalizedFreeCandidate>,
): Boolean {
    val productIdSet = candidate.productIdSet
    if (productIdSet.isEmpty()) return false
    return candidates.withIndex().any { (otherIndex, other) ->
        if (other.listing.id == candidate.listing.id) return@any false
        val otherSet = other.productIdSet
        when {
            otherSet.size > productIdSet.size -> productIdSet.all { it in otherSet }
            otherSet.size == productIdSet.size -> otherIndex < index && productIdSet.all { it in otherSet }
            else -> false
        }
    }
}

private fun mergeListings(
    existing: List<FreeStoreListing>,
    additions: List<FreeStoreListing>,
): List<FreeStoreListing> {
    val seen = existing.mapTo(mutableSetOf()) { it.id }
    return existing + additions.filter { seen.add(it.id) }
}

private fun mergeBundles(
    existing: List<ClaimableInventoryBundle>,
    additions: List<ClaimableInventoryBundle>,
): List<ClaimableInventoryBundle> {
    val seen = existing.mapTo(mutableSetOf()) { it.id }
    return existing + additions.filter { seen.add(it.id) }
}

private val PERMANENT_CLAIM_REJECTION_CODES = setOf(400, 404, 409, 422)
private val MULTIPLE_SPACES_REGEX = Regex(" +")
private val VRCHAT_LOOKALIKE_SYMBOLS = listOf(
    '＠' to '@',
    '＃' to '#',
    '＄' to '$',
    '％' to '%',
    '＆' to '&',
    '＝' to '=',
    '＋' to '+',
    '⁄' to '/',
    '＼' to '\\',
    '˸' to ':',
    '‚' to ',',
    '？' to '?',
    'ǃ' to '!',
    '＂' to '"',
    '≺' to '<',
    '≻' to '>',
    '․' to '.',
    '＾' to '^',
    '｛' to '{',
    '｝' to '}',
    '［' to '[',
    '］' to ']',
    '（' to '(',
    '）' to ')',
    '｜' to '|',
    '∗' to '*',
)
