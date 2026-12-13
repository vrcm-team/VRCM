package io.github.vrcmteam.vrcm.service

import io.github.vrcmteam.vrcm.core.shared.AccountSessionToken
import io.github.vrcmteam.vrcm.core.shared.SharedFlowCentre
import io.github.vrcmteam.vrcm.network.api.files.FileApi
import io.github.vrcmteam.vrcm.network.api.files.data.EmojiSpriteSpec
import io.github.vrcmteam.vrcm.network.api.files.data.FileData
import io.github.vrcmteam.vrcm.network.api.files.data.FileTagType
import io.github.vrcmteam.vrcm.network.api.inventory.InventoryApi
import io.github.vrcmteam.vrcm.network.api.inventory.InventoryItemType
import io.github.vrcmteam.vrcm.network.api.inventory.data.InventoryItemData
import io.github.vrcmteam.vrcm.network.api.notification.data.BoopImageReference
import io.github.vrcmteam.vrcm.network.api.notification.data.boopThumbnailSize
import io.github.vrcmteam.vrcm.network.api.notification.data.resolveSpriteGridSize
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
import org.koin.core.logger.Logger
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

/** Selectable emoji item from the current user's VRChat Inventory. */
data class BoopInventoryEmojiOption(
    val inventoryItemId: String,
    val name: String,
    val imageUrl: String,
    val spriteGridSize: Int = 1,
    val spriteSpec: EmojiSpriteSpec? = null,
)

/** Selectable custom emoji file uploaded by the current user. */
data class BoopCustomEmojiOption(
    val fileId: String,
    val version: Int,
    val name: String,
    val imageUrl: String,
    val spriteGridSize: Int = 1,
    val spriteSpec: EmojiSpriteSpec? = null,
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
    private val boopImageResolver: BoopImageResolver,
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
                    excludeUgc = true,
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
                    result = Result.success(resolveInventoryEmojiOptions(activeToken.userId, collected)),
                )
            }
        }
        return BoopCatalogFetchResult.Completed(
            sessionToken = activeToken,
            result = Result.success(resolveInventoryEmojiOptions(activeToken.userId, collected)),
        )
    }

    private suspend fun resolveInventoryEmojiOptions(
        userId: String,
        items: List<InventoryItemData>,
    ): List<BoopInventoryEmojiOption> {
        val refs = items.map { item -> item to item.toBoopImageReference() }
        val fileIdsToInspect = refs.asSequence()
            .filter { (item, ref) ->
                ref != null && ref.spriteSpec == null && ref.fileId != null && item.isAnimatedSpriteCandidate()
            }
            .mapNotNull { (_, ref) -> ref?.fileId }
            .distinct()
            .toList()
        val spriteMetadata = if (fileIdsToInspect.isEmpty()) {
            emptyMap()
        } else {
            boopImageResolver.syncSession(userId)
            boopImageResolver.resolveSpriteMetadata(fileIdsToInspect)
        }
        return refs.mapNotNull { (item, rawRef) ->
            val enrichedRef = rawRef?.let { ref ->
                val resolved = ref.fileId?.let(spriteMetadata::get)
                when {
                    resolved?.spriteSpec != null -> ref.withSpriteSpec(resolved.spriteSpec)
                    resolved != null -> ref.withSpriteGridSize(resolved.gridSize)
                    else -> ref
                }
            }
            toInventoryEmojiOption(item, enrichedRef)
        }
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
                    result = Result.success(resolveCustomEmojiOptions(activeToken.userId, collected)),
                )
            }
        }
        return BoopCatalogFetchResult.Completed(
            sessionToken = activeToken,
            result = Result.success(resolveCustomEmojiOptions(activeToken.userId, collected)),
        )
    }

    private suspend fun resolveCustomEmojiOptions(
        userId: String,
        files: List<FileData>,
    ): List<BoopCustomEmojiOption> {
        val initialOptions = toCustomEmojiOptions(files)
        val fileById = files.associateBy { it.id.trim() }
        val unresolvedAnimatedIds = initialOptions.asSequence()
            .filter { option ->
                val file = fileById[option.fileId]
                val isAnimatedTagged = file?.tags?.any { it.equals(EmojiSpriteSpec.ANIMATED_TAG, ignoreCase = true) } == true
                val missingFullInlineMetadata = file?.frames == null || file.framesOverTime == null
                isAnimatedTagged && (option.spriteSpec == null || missingFullInlineMetadata)
            }
            .map { it.fileId }
            .distinct()
            .toList()
        if (unresolvedAnimatedIds.isEmpty()) return initialOptions

        boopImageResolver.syncSession(userId)
        val spriteMetadata = boopImageResolver.resolveSpriteMetadata(unresolvedAnimatedIds)
        if (spriteMetadata.isEmpty()) return initialOptions
        return initialOptions.map { option ->
            val resolved = spriteMetadata[option.fileId] ?: return@map option
            val resolvedSpec = resolved.spriteSpec ?: option.spriteSpec
            val resolvedGridSize = resolvedSpec?.gridSize ?: resolved.gridSize.coerceAtLeast(option.spriteGridSize)
            if (resolvedSpec == option.spriteSpec && resolvedGridSize == option.spriteGridSize) return@map option
            option.copy(
                imageUrl = FileApi.imageUrl(option.fileId, option.version, boopThumbnailSize(resolvedGridSize)),
                spriteGridSize = resolvedGridSize,
                spriteSpec = resolvedSpec,
            )
        }
    }

    private companion object {
        const val PAGE_SIZE = 100
        // Intentionally capped at 500 entries per section to bound initial catalog fetches.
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
    private val logger: Logger? = null,
) {
    private class SectionSlot<T>(
        val name: String,
        val readState: (BoopEmojiCatalogState) -> BoopCatalogSectionState<T>,
        val writeState: (BoopEmojiCatalogState, BoopCatalogSectionState<T>) -> BoopEmojiCatalogState,
        val fetch: suspend (AccountSessionToken) -> BoopCatalogFetchResult<List<T>>,
    ) {
        var inFlightUserId: String? = null
        var loadedAtMillis: Long? = null

        fun reset() {
            inFlightUserId = null
            loadedAtMillis = null
        }
    }

    private val stateLock = Mutex()
    private val _state = MutableStateFlow(BoopEmojiCatalogState())
    val state: StateFlow<BoopEmojiCatalogState> = _state.asStateFlow()

    private val inventorySlot = SectionSlot(
        name = "inventory",
        readState = { it.inventory },
        writeState = { state, section -> state.copy(inventory = section) },
        fetch = source::loadInventoryEmojis,
    )
    private val customSlot = SectionSlot(
        name = "custom",
        readState = { it.custom },
        writeState = { state, section -> state.copy(custom = section) },
        fetch = source::loadCustomEmojis,
    )

    /**
     * Loads unloaded sections for the active account, and silently refreshes already-loaded
     * sections once [silentRefreshTtlMillis] has elapsed so new emojis appear without hammering
     * the API on repeated opens.
     */
    suspend fun ensureLoaded() {
        val token = prepareSessionState() ?: return
        coroutineScope {
            val inventoryJob = async { loadSection(inventorySlot, token, force = false) }
            val customJob = async { loadSection(customSlot, token, force = false) }
            inventoryJob.await()
            customJob.await()
        }
    }

    suspend fun retryInventory() {
        val token = prepareSessionState() ?: return
        loadSection(inventorySlot, token, force = true)
    }

    suspend fun retryCustom() {
        val token = prepareSessionState() ?: return
        loadSection(customSlot, token, force = true)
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
        inventorySlot.reset()
        customSlot.reset()
        _state.value = BoopEmojiCatalogState(userId = nextUserId)
    }

    private suspend fun <T> loadSection(
        slot: SectionSlot<T>,
        initialToken: AccountSessionToken,
        force: Boolean,
    ) {
        val userId = initialToken.userId
        val shouldStart = stateLock.withLock {
            val current = _state.value
            val currentSection = slot.readState(current)
            if (current.userId != userId || slot.inFlightUserId == userId) {
                return@withLock false
            }
            if (
                !force &&
                currentSection is BoopCatalogSectionState.Loaded &&
                slot.loadedAtMillis?.let { nowMillis() - it < silentRefreshTtlMillis } == true
            ) {
                return@withLock false
            }
            slot.inFlightUserId = userId
            if (force || currentSection !is BoopCatalogSectionState.Loaded) {
                _state.value = slot.writeState(current, BoopCatalogSectionState.Loading)
            }
            true
        }
        if (!shouldStart) return

        val fetched = try {
            fetchWithSameAccountRetry(initialToken, slot.fetch)
        } catch (cancellation: CancellationException) {
            clearInFlight(slot, userId, toError = false)
            throw cancellation
        } catch (error: Exception) {
            logger?.warn("Failed to load Boop ${slot.name} catalog: ${error.message.orEmpty()}")
            clearInFlight(slot, userId, toError = true)
            return
        }

        stateLock.withLock {
            if (slot.inFlightUserId == userId) {
                slot.inFlightUserId = null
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
            val currentSection = slot.readState(current)
            when (fetched) {
                BoopCatalogFetchResult.SessionChanged -> {
                    if (currentSection == BoopCatalogSectionState.Loading) {
                        _state.value = slot.writeState(current, BoopCatalogSectionState.Error)
                    }
                }

                is BoopCatalogFetchResult.Completed -> {
                    if (fetched.sessionToken.userId != userId) {
                        if (currentSection == BoopCatalogSectionState.Loading) {
                            _state.value = slot.writeState(current, BoopCatalogSectionState.Error)
                        }
                        return@withLock
                    }
                    val nextSection = fetched.result.fold(
                        onSuccess = {
                            slot.loadedAtMillis = nowMillis()
                            BoopCatalogSectionState.Loaded(it)
                        },
                        onFailure = { error ->
                            logger?.warn("Boop ${slot.name} catalog request failed: ${error.message.orEmpty()}")
                            if (currentSection is BoopCatalogSectionState.Loaded) {
                                currentSection
                            } else {
                                BoopCatalogSectionState.Error
                            }
                        },
                    )
                    _state.value = slot.writeState(current, nextSection)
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

    private suspend fun <T> clearInFlight(slot: SectionSlot<T>, userId: String, toError: Boolean) {
        withContext(NonCancellable) {
            stateLock.withLock {
                if (slot.inFlightUserId == userId) {
                    slot.inFlightUserId = null
                }
                val current = _state.value
                if (current.userId == userId && slot.readState(current) == BoopCatalogSectionState.Loading) {
                    val fallback = if (toError) BoopCatalogSectionState.Error else BoopCatalogSectionState.Idle
                    _state.value = slot.writeState(current, fallback)
                }
            }
        }
    }

    private companion object {
        const val DEFAULT_SILENT_REFRESH_TTL_MILLIS = 60_000L
    }
}

private fun InventoryItemData.isAnimatedSpriteCandidate(): Boolean {
    if (metadata?.animated == false) return false
    return metadata?.animated == true ||
        itemTypeLabel?.contains("animated", ignoreCase = true) == true ||
        tags.any { it.contains("animated", ignoreCase = true) }
}

internal fun toInventoryEmojiOption(
    item: InventoryItemData,
    resolvedImage: BoopImageReference? = item.toBoopImageReference(),
): BoopInventoryEmojiOption? {
    val id = item.id.trim().takeIf(String::isNotEmpty) ?: return null
    return BoopInventoryEmojiOption(
        inventoryItemId = id,
        name = item.name?.trim().orEmpty(),
        imageUrl = resolvedImage?.thumbnailUrl.orEmpty(),
        spriteGridSize = resolvedImage?.spriteGridSize ?: 1,
        spriteSpec = resolvedImage?.spriteSpec,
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
        val spriteSpec = EmojiSpriteSpec.fromFileMetadata(
            frames = file.frames,
            framesOverTime = file.framesOverTime,
            loopStyle = file.loopStyle,
            tags = file.tags,
            name = file.name,
        )
        val spriteGridSize = spriteSpec?.gridSize ?: resolveSpriteGridSize(
            frames = file.frames,
            tags = file.tags,
            name = file.name,
        )
        latestVersion.createdAt to BoopCustomEmojiOption(
            fileId = fileId,
            version = latestVersion.version,
            name = file.name.trim(),
            imageUrl = FileApi.imageUrl(fileId, latestVersion.version, boopThumbnailSize(spriteGridSize)),
            spriteGridSize = spriteGridSize,
            spriteSpec = spriteSpec,
        )
    }
        .sortedByDescending { (createdAt, _) -> createdAt }
        .map { (_, option) -> option }
