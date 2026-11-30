package io.github.vrcmteam.vrcm.service

import io.github.vrcmteam.vrcm.core.shared.AccountSessionToken
import io.github.vrcmteam.vrcm.core.shared.SharedFlowCentre
import io.github.vrcmteam.vrcm.network.api.files.FileApi
import io.github.vrcmteam.vrcm.network.api.files.data.FileData
import io.github.vrcmteam.vrcm.network.api.files.data.FileTagType
import io.github.vrcmteam.vrcm.network.api.inventory.InventoryApi
import io.github.vrcmteam.vrcm.network.api.inventory.InventoryItemType
import io.github.vrcmteam.vrcm.network.api.inventory.data.InventoryItemData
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
    val sessionToken: AccountSessionToken? = null,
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

        repeat(MAX_INVENTORY_PAGES) {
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
            if (page.data.size < PAGE_SIZE || (totalCount != null && offset >= totalCount)) {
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
        val response = authService.runSessionBoundCatching(sessionToken) {
            fileApi.getFiles(tag = FileTagType.Emoji, n = PAGE_SIZE, offset = 0)
        } ?: return BoopCatalogFetchResult.SessionChanged
        val mapped = response.result.map(::toCustomEmojiOptions)
        return BoopCatalogFetchResult.Completed(response.sessionToken, mapped)
    }

    private companion object {
        const val PAGE_SIZE = 100
        const val MAX_INVENTORY_PAGES = 5
    }
}

/** Session-scoped loader and cache of selectable Inventory and custom Boop emojis. */
class BoopEmojiCatalogService internal constructor(
    private val source: BoopEmojiCatalogSource,
    private val currentSessionToken: () -> AccountSessionToken? = { SharedFlowCentre.currentSession.value?.token },
    private val isCurrentSession: (AccountSessionToken) -> Boolean = SharedFlowCentre::isCurrentSession,
) {
    private val stateLock = Mutex()
    private val _state = MutableStateFlow(BoopEmojiCatalogState())
    val state: StateFlow<BoopEmojiCatalogState> = _state.asStateFlow()

    /** Loads any section not yet loaded for the active account session. */
    suspend fun ensureLoaded() {
        val token = prepareSessionState() ?: return
        coroutineScope {
            val inventoryJob = async { loadInventoryIfNeeded(token, force = false) }
            val customJob = async { loadCustomIfNeeded(token, force = false) }
            inventoryJob.await()
            customJob.await()
        }
    }

    suspend fun retryInventory() {
        val token = prepareSessionState() ?: return
        loadInventoryIfNeeded(token, force = true)
    }

    suspend fun retryCustom() {
        val token = prepareSessionState() ?: return
        loadCustomIfNeeded(token, force = true)
    }

    private suspend fun prepareSessionState(): AccountSessionToken? {
        val token = currentSessionToken()
        stateLock.withLock {
            if (token == null) {
                _state.value = BoopEmojiCatalogState()
                return null
            }
            if (_state.value.sessionToken != token) {
                _state.value = BoopEmojiCatalogState(sessionToken = token)
            }
        }
        return token
    }

    private suspend fun loadInventoryIfNeeded(token: AccountSessionToken, force: Boolean) {
        val shouldStart = stateLock.withLock {
            val current = _state.value
            if (current.sessionToken != token) return@withLock false
            val needsLoad = when (current.inventory) {
                BoopCatalogSectionState.Idle,
                BoopCatalogSectionState.Error -> true
                BoopCatalogSectionState.Loading -> false
                is BoopCatalogSectionState.Loaded -> force
            }
            if (needsLoad) {
                _state.value = current.copy(inventory = BoopCatalogSectionState.Loading)
            }
            needsLoad
        }
        if (!shouldStart) return

        val fetched = try {
            source.loadInventoryEmojis(token)
        } catch (cancellation: CancellationException) {
            resetLoadingInventory(token)
            throw cancellation
        }

        stateLock.withLock {
            val current = _state.value
            if (current.sessionToken != token) return@withLock
            when (fetched) {
                BoopCatalogFetchResult.SessionChanged -> {
                    _state.value = BoopEmojiCatalogState(sessionToken = currentSessionToken())
                }

                is BoopCatalogFetchResult.Completed -> {
                    if (!isCurrentSession(fetched.sessionToken)) {
                        _state.value = BoopEmojiCatalogState(sessionToken = currentSessionToken())
                        return@withLock
                    }
                    val nextSection = fetched.result.fold(
                        onSuccess = { BoopCatalogSectionState.Loaded(it) },
                        onFailure = { BoopCatalogSectionState.Error },
                    )
                    _state.value = current.copy(
                        sessionToken = fetched.sessionToken,
                        inventory = nextSection,
                    )
                }
            }
        }
    }

    private suspend fun loadCustomIfNeeded(token: AccountSessionToken, force: Boolean) {
        val shouldStart = stateLock.withLock {
            val current = _state.value
            if (current.sessionToken != token) return@withLock false
            val needsLoad = when (current.custom) {
                BoopCatalogSectionState.Idle,
                BoopCatalogSectionState.Error -> true
                BoopCatalogSectionState.Loading -> false
                is BoopCatalogSectionState.Loaded -> force
            }
            if (needsLoad) {
                _state.value = current.copy(custom = BoopCatalogSectionState.Loading)
            }
            needsLoad
        }
        if (!shouldStart) return

        val fetched = try {
            source.loadCustomEmojis(token)
        } catch (cancellation: CancellationException) {
            resetLoadingCustom(token)
            throw cancellation
        }

        stateLock.withLock {
            val current = _state.value
            if (current.sessionToken != token) return@withLock
            when (fetched) {
                BoopCatalogFetchResult.SessionChanged -> {
                    _state.value = BoopEmojiCatalogState(sessionToken = currentSessionToken())
                }

                is BoopCatalogFetchResult.Completed -> {
                    if (!isCurrentSession(fetched.sessionToken)) {
                        _state.value = BoopEmojiCatalogState(sessionToken = currentSessionToken())
                        return@withLock
                    }
                    val nextSection = fetched.result.fold(
                        onSuccess = { BoopCatalogSectionState.Loaded(it) },
                        onFailure = { BoopCatalogSectionState.Error },
                    )
                    _state.value = current.copy(
                        sessionToken = fetched.sessionToken,
                        custom = nextSection,
                    )
                }
            }
        }
    }

    private suspend fun resetLoadingInventory(token: AccountSessionToken) {
        withContext(NonCancellable) {
            stateLock.withLock {
                val current = _state.value
                if (current.sessionToken == token && current.inventory == BoopCatalogSectionState.Loading) {
                    _state.value = current.copy(inventory = BoopCatalogSectionState.Idle)
                }
            }
        }
    }

    private suspend fun resetLoadingCustom(token: AccountSessionToken) {
        withContext(NonCancellable) {
            stateLock.withLock {
                val current = _state.value
                if (current.sessionToken == token && current.custom == BoopCatalogSectionState.Loading) {
                    _state.value = current.copy(custom = BoopCatalogSectionState.Idle)
                }
            }
        }
    }
}

internal fun toInventoryEmojiOption(item: InventoryItemData): BoopInventoryEmojiOption? {
    val id = item.id.trim().takeIf(String::isNotEmpty) ?: return null
    return BoopInventoryEmojiOption(
        inventoryItemId = id,
        name = item.name?.trim().orEmpty(),
        imageUrl = item.displayImageUrl.orEmpty(),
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
