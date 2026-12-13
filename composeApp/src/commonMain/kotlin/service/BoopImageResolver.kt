package io.github.vrcmteam.vrcm.service

import io.github.vrcmteam.vrcm.network.api.files.FileApi
import io.github.vrcmteam.vrcm.network.api.files.data.EmojiSpriteSpec
import io.github.vrcmteam.vrcm.network.api.files.data.FileResponse
import io.github.vrcmteam.vrcm.network.api.inventory.InventoryApi
import io.github.vrcmteam.vrcm.network.api.inventory.data.InventoryItemData
import io.github.vrcmteam.vrcm.network.api.inventory.data.InventoryTemplateData
import io.github.vrcmteam.vrcm.network.api.notification.data.BoopImageReference
import io.github.vrcmteam.vrcm.network.api.notification.data.normalizedInventoryTemplateId
import io.github.vrcmteam.vrcm.network.api.notification.data.resolveSpriteGridSize
import io.github.vrcmteam.vrcm.network.api.notification.data.toBoopImageReference
import io.github.vrcmteam.vrcm.network.supports.VRCApiException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import org.koin.core.logger.Logger

/** Resolved sprite sheet layout and playback specification for a VRChat `file_*` asset. */
data class ResolvedSpriteMetadata(
    val gridSize: Int,
    val spriteSpec: EmojiSpriteSpec? = null,
)

/** Input describing one Boop notification that needs inventory item / template image resolution. */
data class BoopImageLookupRequest(
    val senderUserId: String?,
    val inventoryItemIds: List<String>,
    val inventoryTemplateIds: List<String>,
    val avatarUrls: Set<String> = emptySet(),
)

/**
 * Shared service-layer resolver for inventory-backed Boop emoji images (`inv_*` -> `invt_*`).
 *
 * Maintains bounded, generation-guarded session caches shared by NotificationCenter and
 * background Android notifications: definitive 403/404 misses are cached for the session, while
 * transient network or server errors are logged and remain retryable.
 */
class BoopImageResolver internal constructor(
    private val fetchUserInventoryItem: suspend (userId: String, inventoryItemId: String) -> InventoryItemData?,
    private val fetchInventoryTemplate: suspend (templateId: String) -> InventoryTemplateData?,
    private val fetchFileInfo: suspend (fileId: String) -> FileResponse? = { null },
    private val logger: Logger? = null,
    maxConcurrentFetches: Int = DEFAULT_MAX_CONCURRENT_FETCHES,
    private val maxCacheEntries: Int = DEFAULT_MAX_CACHE_ENTRIES,
) {
    constructor(
        authService: AuthService,
        inventoryApi: InventoryApi,
        fileApi: FileApi,
        logger: Logger,
    ) : this(
        fetchUserInventoryItem = { userId, itemId ->
            authService.reTryAuthCatching {
                inventoryApi.getUserInventoryItem(userId, itemId)
            }.getOrThrow()
        },
        fetchInventoryTemplate = { templateId ->
            authService.reTryAuthCatching {
                inventoryApi.getTemplate(templateId)
            }.getOrThrow()
        },
        fetchFileInfo = { fileId ->
            authService.reTryAuthCatching {
                fileApi.getFileInfo(fileId).getOrThrow()
            }.getOrThrow()
        },
        logger = logger,
    )

    private val fetchSemaphore = Semaphore(maxConcurrentFetches)
    private val cacheLock = Mutex()
    private var cacheGeneration = 0L
    private var activeUserId: String? = null
    private val inventoryItemCache = mutableMapOf<Pair<String, String>, InventoryItemLookup>()
    private val templateImageCache = mutableMapOf<String, BoopImageReference?>()
    private val fileSpriteMetadataCache = mutableMapOf<String, ResolvedSpriteMetadata>()

    init {
        require(maxConcurrentFetches > 0)
        require(maxCacheEntries > 0)
    }

    /** Clears all cached inventory and template lookups when switching accounts or logging out. */
    suspend fun clear() {
        cacheLock.withLock {
            resetCacheLocked(nextUserId = null)
        }
    }

    /** Idempotently aligns cache ownership to [userId], clearing stale entries only when the user changes. */
    suspend fun syncSession(userId: String?) {
        cacheLock.withLock {
            if (userId == null || activeUserId != userId) {
                resetCacheLocked(nextUserId = userId)
            }
        }
    }

    /** Returns the cached sprite grid size for [fileId], or `null` if not yet fetched in this session. */
    suspend fun cachedSpriteGridSize(fileId: String): Int? {
        val normalized = fileId.trim().takeIf(String::isNotEmpty) ?: return null
        return cacheLock.withLock { fileSpriteMetadataCache[normalized]?.gridSize }
    }

    /** Enriches [image] with its VRChat animated sprite sheet metadata when backed by a `file_*` ID. */
    suspend fun enrichSpriteMetadata(image: BoopImageReference): BoopImageReference {
        if (image.spriteSpec != null) return image
        val fileId = image.fileId?.trim()?.takeIf(String::isNotEmpty) ?: return image
        val resolved = resolveSpriteMetadata(listOf(fileId))[fileId] ?: return image
        return resolved.spriteSpec?.let(image::withSpriteSpec) ?: image.withSpriteGridSize(resolved.gridSize)
    }

    /** Resolves and caches sprite grid sizes (`1`, `2`, `4`, or `8`) for the given VRChat `file_*` IDs. */
    suspend fun resolveSpriteGridSizes(fileIds: Iterable<String>): Map<String, Int> =
        resolveSpriteMetadata(fileIds).mapValues { (_, metadata) -> metadata.gridSize }

    /** Resolves and caches full animated emoji sprite metadata for the given VRChat `file_*` IDs. */
    suspend fun resolveSpriteMetadata(fileIds: Iterable<String>): Map<String, ResolvedSpriteMetadata> {
        val requestedIds = fileIds.asSequence()
            .map(String::trim)
            .filter(String::isNotEmpty)
            .distinct()
            .toList()
        if (requestedIds.isEmpty()) return emptyMap()

        val (startGeneration, cached) = cacheLock.withLock {
            cacheGeneration to fileSpriteMetadataCache.toMap()
        }
        val missingIds = requestedIds.filterNot { it in cached }
        val fetched = if (missingIds.isEmpty()) {
            emptyMap()
        } else {
            coroutineScope {
                missingIds.map { fileId ->
                    async {
                        fetchFileSpriteMetadata(fileId)?.let { fileId to it }
                    }
                }.awaitAll().filterNotNull().toMap()
            }
        }
        val generationStillCurrent = cacheLock.withLock {
            if (cacheGeneration != startGeneration) return@withLock false
            if (fetched.isNotEmpty()) {
                fileSpriteMetadataCache.putBounded(fetched, maxCacheEntries)
            }
            true
        }
        if (!generationStillCurrent) return emptyMap()
        val combined = cached + fetched
        return requestedIds.mapNotNull { id -> combined[id]?.let { id to it } }.toMap()
    }

    /** Resolves a single Boop notification's inventory-backed image. */
    suspend fun resolve(request: BoopImageLookupRequest): BoopImageReference? =
        resolveBatch(listOf(request))[request]

    /** Resolves a batch of Boop notifications concurrently with deduplicated inventory/template lookups. */
    suspend fun resolveBatch(
        requests: List<BoopImageLookupRequest>,
    ): Map<BoopImageLookupRequest, BoopImageReference?> {
        if (requests.isEmpty()) return emptyMap()
        val (startGeneration, cachedItems) = cacheLock.withLock {
            cacheGeneration to inventoryItemCache.toMap()
        }

        val missingItemKeys = requests.asSequence()
            .flatMap { request ->
                val senderId = request.senderUserId?.trim()?.takeIf(String::isNotEmpty)
                    ?: return@flatMap emptySequence()
                request.inventoryItemIds.asSequence().map { itemId -> senderId to itemId }
            }
            .distinct()
            .filterNot { it in cachedItems }
            .toList()

        val fetchedItems = if (missingItemKeys.isEmpty()) {
            emptyMap()
        } else {
            coroutineScope {
                missingItemKeys.map { key ->
                    async {
                        fetchInventoryItemLookup(key.first, key.second)?.let { key to it }
                    }
                }.awaitAll().filterNotNull().toMap()
            }
        }
        val generationStillCurrent = cacheLock.withLock {
            if (cacheGeneration != startGeneration) return@withLock false
            if (fetchedItems.isNotEmpty()) {
                inventoryItemCache.putBounded(fetchedItems, maxCacheEntries)
            }
            true
        }
        if (!generationStillCurrent) return emptyMap()

        val resolvedItems = cachedItems + fetchedItems
        val directItemMatches = mutableMapOf<BoopImageLookupRequest, BoopImageReference>()
        val templateIdsByRequest = mutableMapOf<BoopImageLookupRequest, List<String>>()

        requests.forEach { request ->
            val senderId = request.senderUserId?.trim()?.takeIf(String::isNotEmpty)
            val lookups = if (senderId == null) {
                emptyList()
            } else {
                request.inventoryItemIds.mapNotNull { itemId -> resolvedItems[senderId to itemId] }
            }
            val itemImage = lookups.firstNotNullOfOrNull { lookup ->
                lookup.image?.takeUnless { candidate ->
                    request.avatarUrls.isNotEmpty() && candidate.matchesAnyAvatarUrl(request.avatarUrls)
                }
            }
            if (itemImage != null) {
                directItemMatches[request] = itemImage
            } else {
                val mergedTemplateIds = (request.inventoryTemplateIds + lookups.mapNotNull { it.templateId }).distinct()
                if (mergedTemplateIds.isNotEmpty()) {
                    templateIdsByRequest[request] = mergedTemplateIds
                }
            }
        }

        val rawResults = if (templateIdsByRequest.isEmpty()) {
            requests.associateWith { directItemMatches[it] }
        } else {
            val cachedTemplates = cacheLock.withLock {
                if (cacheGeneration != startGeneration) return@withLock null
                templateImageCache.toMap()
            } ?: return emptyMap()
            val missingTemplateIds = templateIdsByRequest.values.asSequence()
                .flatten()
                .distinct()
                .filterNot { it in cachedTemplates }
                .toList()

            val fetchedTemplates = if (missingTemplateIds.isEmpty()) {
                emptyMap()
            } else {
                coroutineScope {
                    missingTemplateIds.map { templateId ->
                        async {
                            fetchTemplateLookup(templateId)?.let { templateId to it.image }
                        }
                    }.awaitAll().filterNotNull().toMap()
                }
            }
            val templatesStillCurrent = cacheLock.withLock {
                if (cacheGeneration != startGeneration) return@withLock false
                if (fetchedTemplates.isNotEmpty()) {
                    templateImageCache.putBounded(fetchedTemplates, maxCacheEntries)
                }
                true
            }
            if (!templatesStillCurrent) return emptyMap()

            val resolvedTemplates = cachedTemplates + fetchedTemplates
            requests.associateWith { request ->
                directItemMatches[request] ?: templateIdsByRequest[request]
                    ?.firstNotNullOfOrNull { templateId ->
                        resolvedTemplates[templateId]?.takeUnless { candidate ->
                            request.avatarUrls.isNotEmpty() && candidate.matchesAnyAvatarUrl(request.avatarUrls)
                        }
                    }
            }
        }

        val fileIdsToInspect = rawResults.values.asSequence()
            .filterNotNull()
            .filter { it.spriteSpec == null }
            .mapNotNull { it.fileId }
            .distinct()
            .toList()
        if (fileIdsToInspect.isEmpty()) return rawResults

        val spriteMetadata = resolveSpriteMetadata(fileIdsToInspect)
        val spriteStillCurrent = cacheLock.withLock { cacheGeneration == startGeneration }
        if (!spriteStillCurrent) return emptyMap()
        if (spriteMetadata.isEmpty()) return rawResults
        return rawResults.mapValues { (_, image) ->
            val fileId = image?.fileId ?: return@mapValues image
            val resolved = spriteMetadata[fileId] ?: return@mapValues image
            resolved.spriteSpec?.let(image::withSpriteSpec) ?: image.withSpriteGridSize(resolved.gridSize)
        }
    }

    private fun resetCacheLocked(nextUserId: String?) {
        cacheGeneration += 1
        activeUserId = nextUserId
        inventoryItemCache.clear()
        templateImageCache.clear()
        fileSpriteMetadataCache.clear()
    }

    private data class InventoryItemLookup(
        val image: BoopImageReference?,
        val templateId: String?,
    )

    private data class TemplateImageLookup(
        val image: BoopImageReference?,
    )

    private suspend fun fetchInventoryItemLookup(
        userId: String,
        inventoryItemId: String,
    ): InventoryItemLookup? = fetchSemaphore.withPermit {
        try {
            val item = fetchUserInventoryItem(userId, inventoryItemId)
            InventoryItemLookup(
                image = item?.toBoopImageReference(),
                templateId = item?.normalizedInventoryTemplateId(),
            )
        } catch (error: CancellationException) {
            throw error
        } catch (error: VRCApiException) {
            if (error.code == 403 || error.code == 404) {
                logger?.debug("Boop inventory item $inventoryItemId for $userId unavailable (${error.code}); caching miss")
                InventoryItemLookup(image = null, templateId = null)
            } else {
                logger?.warn("Failed to fetch Boop inventory item $inventoryItemId (${error.code}): ${error.message.orEmpty()}")
                null
            }
        } catch (error: Exception) {
            logger?.warn("Failed to fetch Boop inventory item $inventoryItemId: ${error.message.orEmpty()}")
            null
        }
    }

    private suspend fun fetchTemplateLookup(templateId: String): TemplateImageLookup? = fetchSemaphore.withPermit {
        try {
            TemplateImageLookup(fetchInventoryTemplate(templateId)?.toBoopImageReference())
        } catch (error: CancellationException) {
            throw error
        } catch (error: VRCApiException) {
            if (error.code == 403 || error.code == 404) {
                logger?.debug("Boop inventory template $templateId unavailable (${error.code}); caching miss")
                TemplateImageLookup(null)
            } else {
                logger?.warn("Failed to fetch Boop inventory template $templateId (${error.code}): ${error.message.orEmpty()}")
                null
            }
        } catch (error: Exception) {
            logger?.warn("Failed to fetch Boop inventory template $templateId: ${error.message.orEmpty()}")
            null
        }
    }

    private suspend fun fetchFileSpriteMetadata(fileId: String): ResolvedSpriteMetadata? = fetchSemaphore.withPermit {
        try {
            val file = fetchFileInfo(fileId) ?: return@withPermit null
            val spec = EmojiSpriteSpec.fromFileMetadata(
                frames = file.frames,
                framesOverTime = file.framesOverTime,
                loopStyle = file.loopStyle,
                tags = file.tags,
                name = file.name,
            )
            val gridSize = spec?.gridSize ?: resolveSpriteGridSize(
                frames = file.frames,
                tags = file.tags,
                name = file.name,
            )
            ResolvedSpriteMetadata(gridSize = gridSize, spriteSpec = spec)
        } catch (error: CancellationException) {
            throw error
        } catch (error: VRCApiException) {
            if (error.code == 403 || error.code == 404) {
                logger?.debug("Boop file metadata $fileId unavailable (${error.code}); caching single-frame")
                ResolvedSpriteMetadata(gridSize = 1, spriteSpec = null)
            } else {
                logger?.warn("Failed to fetch Boop file metadata $fileId (${error.code}): ${error.message.orEmpty()}")
                null
            }
        } catch (error: Exception) {
            logger?.warn("Failed to fetch Boop file metadata $fileId: ${error.message.orEmpty()}")
            null
        }
    }

    private companion object {
        const val DEFAULT_MAX_CONCURRENT_FETCHES = 4
        const val DEFAULT_MAX_CACHE_ENTRIES = 256
    }
}

private fun <K, V> MutableMap<K, V>.putBounded(entries: Map<K, V>, maxEntries: Int) {
    putAll(entries)
    if (size <= maxEntries) return
    val iterator = keys.iterator()
    while (size > maxEntries && iterator.hasNext()) {
        iterator.next()
        iterator.remove()
    }
}
