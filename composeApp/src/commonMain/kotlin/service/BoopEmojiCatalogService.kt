package io.github.vrcmteam.vrcm.service

import io.github.vrcmteam.vrcm.core.shared.AccountSessionToken
import io.github.vrcmteam.vrcm.core.shared.SharedFlowCentre
import io.github.vrcmteam.vrcm.network.api.files.FileApi
import io.github.vrcmteam.vrcm.network.api.files.data.FileData
import io.github.vrcmteam.vrcm.network.api.files.data.FileTagType
import io.github.vrcmteam.vrcm.network.api.inventory.InventoryApi
import io.github.vrcmteam.vrcm.network.api.inventory.InventoryItemType
import io.github.vrcmteam.vrcm.network.api.inventory.data.InventoryItemData
import io.github.vrcmteam.vrcm.network.api.notification.data.toBoopImageReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

/** Selectable emoji item from the current user's VRChat Inventory. */
data class BoopInventoryEmojiOption(
    val inventoryItemId: String,
    val name: String,
    val imageUrl: String,
)

/** Selectable custom emoji file uploaded by the current user. */
data class BoopCustomEmojiOption(
    val fileId: String,
    val version: Int,
    val name: String,
    val imageUrl: String,
)

sealed interface BoopCatalogSectionState<out T> {
    data object Idle : BoopCatalogSectionState<Nothing>
    data object Loading : BoopCatalogSectionState<Nothing>
    data class Loaded<T>(val items: List<T>) : BoopCatalogSectionState<T>
    data object Error : BoopCatalogSectionState<Nothing>
}

data class BoopEmojiCatalogState(
    val userId: String? = null,
    val inventory: BoopCatalogSectionState<BoopInventoryEmojiOption> = BoopCatalogSectionState.Idle,
    val custom: BoopCatalogSectionState<BoopCustomEmojiOption> = BoopCatalogSectionState.Idle,
)

internal sealed interface BoopCatalogFetchResult<out T> {
    data object SessionChanged : BoopCatalogFetchResult<Nothing>
    data class Completed<T>(
        val sessionToken: AccountSessionToken,
        val result: Result<T>,
    ) : BoopCatalogFetchResult<T>
}

internal interface BoopEmojiCatalogSource {
    suspend fun loadInventoryEmojis(
        sessionToken: AccountSessionToken,
    ): BoopCatalogFetchResult<List<BoopInventoryEmojiOption>>

    suspend fun loadCustomEmojis(
        sessionToken: AccountSessionToken,
    ): BoopCatalogFetchResult<List<BoopCustomEmojiOption>>
}

internal class NetworkBoopEmojiCatalogSource(
    private val authService: AuthService,
    private val inventoryApi: InventoryApi,
    private val fileApi: FileApi,
) : BoopEmojiCatalogSource {
    override suspend fun loadInventoryEmojis(
        sessionToken: AccountSessionToken,
    ): BoopCatalogFetchResult<List<BoopInventoryEmojiOption>> {
        val collected = mutableListOf<InventoryItemData>()
        val seenIds = mutableSetOf<String>()
        var activeToken = sessionToken
        var offset = 0

        repeat(MAX_PAGES) {
            val response = authService.runSessionBoundCatching(activeToken) {
                inventoryApi.getInventory(
                    n = PAGE_SIZE,
                    offset = offset,
                    type = InventoryItemType.Emoji,
                    archived = false,
                )
            } ?: return BoopCatalogFetchResult.SessionChanged
            activeToken = response.sessionToken
            val page = response.result.getOrElse { error ->
                if (error is CancellationException) throw error
                return BoopCatalogFetchResult.Completed(activeToken, Result.failure(error))
            }
            page.data.forEach { item ->
                val id = item.id.trim()
                if (id.isNotEmpty() && seenIds.add(id)) {
                    collected += item
                }
            }
            offset += page.data.size
            val totalCount = page.totalCount
            if (
                page.data.isEmpty() ||
                (totalCount != null && offset >= totalCount) ||
                (totalCount == null && page.data.size < PAGE_SIZE)
            ) {
                return BoopCatalogFetchResult.Completed(
                    sessionToken = activeToken,
                    result = Result.success(collected.mapNotNull(::toInventoryEmojiOption)),
                )
            }
        }
        return BoopCatalogFetchResult.Completed(
            sessionToken = activeToken,
            result = Result.success(collected.mapNotNull(::toInventoryEmojiOption)),
        )
    }

    override suspend fun loadCustomEmojis(
        sessionToken: AccountSessionToken,
    ): BoopCatalogFetchResult<List<BoopCustomEmojiOption>> {
        val collected = mutableListOf<FileData>()
        val seenIds = mutableSetOf<String>()
        var activeToken = sessionToken
        var offset = 0

        repeat(MAX_PAGES) {
            val response = authService.runSessionBoundCatching(activeToken) {
                fileApi.getFiles(tag = FileTagType.Emoji, n = PAGE_SIZE, offset = offset)
            } ?: return BoopCatalogFetchResult.SessionChanged
            activeToken = response.sessionToken
            val page = response.result.getOrElse { error ->
                if (error is CancellationException) throw error
                return BoopCatalogFetchResult.Completed(activeToken, Result.failure(error))
            }
            page.forEach { file ->
                val id = file.id.trim()
                if (id.isNotEmpty() && seenIds.add(id)) {
                    collected += file
                }
            }
            offset += page.size
            if (page.isEmpty() || page.size < PAGE_SIZE) {
                return BoopCatalogFetchResult.Completed(
                    sessionToken = activeToken,
                    result = Result.success(toCustomEmojiOptions(collected)),
                )
            }
        }
        return BoopCatalogFetchResult.Completed(
            sessionToken = activeToken,
            result = Result.success(toCustomEmojiOptions(collected)),
        )
    }

    private companion object {
        const val PAGE_SIZE = 100
        const val MAX_PAGES = 5
    }
}

/**
 * User-scoped loader and cache of selectable Inventory and custom Boop emojis.
 *
 * State is keyed by `userId` so an automatic same-account re-login (which increments the
 * session generation) does not strand a sibling in-flight section in [BoopCatalogSectionState.Loading].
 */
@OptIn(ExperimentalTime::class)
class BoopEmojiCatalogService internal constructor(
    private val source: BoopEmojiCatalogSource,
    private val currentSessionToken: () -> AccountSessionToken? = { SharedFlowCentre.currentSession.value?.token },
    private val silentRefreshTtlMillis: Long = DEFAULT_SILENT_REFRESH_TTL_MILLIS,
    private val nowMillis: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {
    private val stateLock = Mutex()
    private val _state = MutableStateFlow(BoopEmojiCatalogState())
    val state: StateFlow<BoopEmojiCatalogState> = _state.asStateFlow()

    private var inventoryInFlightUserId: String? = null
    private var customInFlightUserId: String? = null
    private var inventoryLoadedAtMillis: Long? = null
    private var customLoadedAtMillis: Long? = null

    /**
     * Loads unloaded sections for the active account, and silently refreshes already-loaded
     * sections once [silentRefreshTtlMillis] has elapsed so new emojis appear without hammering
     * the API on repeated opens.
     */
    suspend fun ensureLoaded() {
        val token = prepareSessionState() ?: return
        coroutineScope {
            val inventoryJob = async { loadInventory(token, force = false) }
            val customJob = async { loadCustom(token, force = false) }
            inventoryJob.await()
            customJob.await()
        }
    }

    suspend fun retryInventory() {
        val token = prepareSessionState() ?: return
        loadInventory(token, force = true)
    }

    suspend fun retryCustom() {
        val token = prepareSessionState() ?: return
        loadCustom(token, force = true)
    }

    private suspend fun prepareSessionState(): AccountSessionToken? {
        val token = currentSessionToken()
        stateLock.withLock {
            if (token == null) {
                resetForSessionLocked(nextUserId = null)
                return null
            }
            if (_state.value.userId != token.userId) {
                resetForSessionLocked(nextUserId = token.userId)
            }
        }
        return token
    }

    private fun resetForSessionLocked(nextUserId: String?) {
        inventoryInFlightUserId = null
        customInFlightUserId = null
        inventoryLoadedAtMillis = null
        customLoadedAtMillis = null
        _state.value = BoopEmojiCatalogState(userId = nextUserId)
    }

    private suspend fun loadInventory(initialToken: AccountSessionToken, force: Boolean) {
        val userId = initialToken.userId
        val shouldStart = stateLock.withLock {
            val current = _state.value
            if (current.userId != userId || inventoryInFlightUserId == userId) {
                return@withLock false
            }
            if (
                !force &&
                current.inventory is BoopCatalogSectionState.Loaded &&
                inventoryLoadedAtMillis?.let { nowMillis() - it < silentRefreshTtlMillis } == true
            ) {
                return@withLock false
            }
            inventoryInFlightUserId = userId
            if (force || current.inventory !is BoopCatalogSectionState.Loaded) {
                _state.value = current.copy(inventory = BoopCatalogSectionState.Loading)
            }
            true
        }
        if (!shouldStart) return

        val fetched = try {
            fetchWithSameAccountRetry(initialToken, source::loadInventoryEmojis)
        } catch (cancellation: CancellationException) {
            clearInventoryInFlight(userId, toError = false)
            throw cancellation
        } catch (error: Throwable) {
            clearInventoryInFlight(userId, toError = true)
            throw error
        }

        stateLock.withLock {
            if (inventoryInFlightUserId == userId) {
                inventoryInFlightUserId = null
            }
            val activeToken = currentSessionToken()
            if (activeToken == null || activeToken.userId != userId) {
                if (_state.value.userId == userId) {
                    resetForSessionLocked(nextUserId = activeToken?.userId)
                }
                return@withLock
            }
            val current = _state.value
            if (current.userId != userId) return@withLock
            when (fetched) {
                BoopCatalogFetchResult.SessionChanged -> {
                    if (current.inventory == BoopCatalogSectionState.Loading) {
                        _state.value = current.copy(inventory = BoopCatalogSectionState.Error)
                    }
                }

                is BoopCatalogFetchResult.Completed -> {
                    if (fetched.sessionToken.userId != userId) {
                        if (current.inventory == BoopCatalogSectionState.Loading) {
                            _state.value = current.copy(inventory = BoopCatalogSectionState.Error)
                        }
                        return@withLock
                    }
                    val nextSection = fetched.result.fold(
                        onSuccess = {
                            inventoryLoadedAtMillis = nowMillis()
                            BoopCatalogSectionState.Loaded(it)
                        },
                        onFailure = {
                            if (current.inventory is BoopCatalogSectionState.Loaded) {
                                current.inventory
                            } else {
                                BoopCatalogSectionState.Error
                            }
                        },
                    )
                    _state.value = current.copy(inventory = nextSection)
                }
            }
        }
    }

    private suspend fun loadCustom(initialToken: AccountSessionToken, force: Boolean) {
        val userId = initialToken.userId
        val shouldStart = stateLock.withLock {
            val current = _state.value
            if (current.userId != userId || customInFlightUserId == userId) {
                return@withLock false
            }
            if (
                !force &&
                current.custom is BoopCatalogSectionState.Loaded &&
                customLoadedAtMillis?.let { nowMillis() - it < silentRefreshTtlMillis } == true
            ) {
                return@withLock false
            }
            customInFlightUserId = userId
            if (force || current.custom !is BoopCatalogSectionState.Loaded) {
                _state.value = current.copy(custom = BoopCatalogSectionState.Loading)
            }
            true
        }
        if (!shouldStart) return

        val fetched = try {
            fetchWithSameAccountRetry(initialToken, source::loadCustomEmojis)
        } catch (cancellation: CancellationException) {
            clearCustomInFlight(userId, toError = false)
            throw cancellation
        } catch (error: Throwable) {
            clearCustomInFlight(userId, toError = true)
            throw error
        }

        stateLock.withLock {
            if (customInFlightUserId == userId) {
                customInFlightUserId = null
            }
            val activeToken = currentSessionToken()
            if (activeToken == null || activeToken.userId != userId) {
                if (_state.value.userId == userId) {
                    resetForSessionLocked(nextUserId = activeToken?.userId)
                }
                return@withLock
            }
            val current = _state.value
            if (current.userId != userId) return@withLock
            when (fetched) {
                BoopCatalogFetchResult.SessionChanged -> {
                    if (current.custom == BoopCatalogSectionState.Loading) {
                        _state.value = current.copy(custom = BoopCatalogSectionState.Error)
                    }
                }

                is BoopCatalogFetchResult.Completed -> {
                    if (fetched.sessionToken.userId != userId) {
                        if (current.custom == BoopCatalogSectionState.Loading) {
                            _state.value = current.copy(custom = BoopCatalogSectionState.Error)
                        }
                        return@withLock
                    }
                    val nextSection = fetched.result.fold(
                        onSuccess = {
                            customLoadedAtMillis = nowMillis()
                            BoopCatalogSectionState.Loaded(it)
                        },
                        onFailure = {
                            if (current.custom is BoopCatalogSectionState.Loaded) {
                                current.custom
                            } else {
                                BoopCatalogSectionState.Error
                            }
                        },
                    )
                    _state.value = current.copy(custom = nextSection)
                }
            }
        }
    }

    private suspend fun <T> fetchWithSameAccountRetry(
        initialToken: AccountSessionToken,
        fetch: suspend (AccountSessionToken) -> BoopCatalogFetchResult<T>,
    ): BoopCatalogFetchResult<T> {
        var attemptToken = initialToken
        repeat(2) {
            val result = fetch(attemptToken)
            if (result !is BoopCatalogFetchResult.SessionChanged) return result
            val refreshed = currentSessionToken()
            if (refreshed == null || refreshed.userId != initialToken.userId || refreshed == attemptToken) {
                return result
            }
            attemptToken = refreshed
        }
        return BoopCatalogFetchResult.SessionChanged
    }

    private suspend fun clearInventoryInFlight(userId: String, toError: Boolean) {
        withContext(NonCancellable) {
            stateLock.withLock {
                if (inventoryInFlightUserId == userId) {
                    inventoryInFlightUserId = null
                }
                val current = _state.value
                if (current.userId == userId && current.inventory == BoopCatalogSectionState.Loading) {
                    _state.value = current.copy(
                        inventory = if (toError) BoopCatalogSectionState.Error else BoopCatalogSectionState.Idle,
                    )
                }
            }
        }
    }

    private suspend fun clearCustomInFlight(userId: String, toError: Boolean) {
        withContext(NonCancellable) {
            stateLock.withLock {
                if (customInFlightUserId == userId) {
                    customInFlightUserId = null
                }
                val current = _state.value
                if (current.userId == userId && current.custom == BoopCatalogSectionState.Loading) {
                    _state.value = current.copy(
                        custom = if (toError) BoopCatalogSectionState.Error else BoopCatalogSectionState.Idle,
                    )
                }
            }
        }
    }

    private companion object {
        const val DEFAULT_SILENT_REFRESH_TTL_MILLIS = 60_000L
    }
}

internal fun toInventoryEmojiOption(item: InventoryItemData): BoopInventoryEmojiOption? {
    val id = item.id.trim().takeIf(String::isNotEmpty) ?: return null
    val imageUrl = item.toBoopImageReference()?.thumbnailUrl
        ?: item.displayImageUrl?.trim().orEmpty()
    return BoopInventoryEmojiOption(
        inventoryItemId = id,
        name = item.name?.trim().orEmpty(),
        imageUrl = imageUrl,
    )
}

internal fun toCustomEmojiOptions(files: List<FileData>): List<BoopCustomEmojiOption> =
    files.mapNotNull { file ->
        val fileId = file.id.trim().takeIf(String::isNotEmpty) ?: return@mapNotNull null
        val latestVersion = file.versions
            .filterNot { it.deleted }
            .filter { it.version >= 1 }
            .maxByOrNull { it.version }
            ?: return@mapNotNull null
        latestVersion.createdAt to BoopCustomEmojiOption(
            fileId = fileId,
            version = latestVersion.version,
            name = file.name.trim(),
            imageUrl = FileApi.imageUrl(fileId, latestVersion.version, CUSTOM_EMOJI_THUMBNAIL_SIZE),
        )
    }
        .sortedByDescending { (createdAt, _) -> createdAt }
        .map { (_, option) -> option }

private const val CUSTOM_EMOJI_THUMBNAIL_SIZE = 256
