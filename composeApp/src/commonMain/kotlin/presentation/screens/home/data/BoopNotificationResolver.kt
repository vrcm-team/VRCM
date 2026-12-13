package io.github.vrcmteam.vrcm.presentation.screens.home.data

import io.github.vrcmteam.vrcm.service.BoopImageLookupRequest
import io.github.vrcmteam.vrcm.service.BoopImageResolver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import org.koin.core.logger.Logger

internal data class NotificationUserPresentation(
    val imageUrl: String,
    val displayName: String,
    val knownAvatarUrls: Set<String> = emptySet(),
) {
    val allAvatarUrls: Set<String>
        get() = buildSet {
            imageUrl.trim().takeIf(String::isNotEmpty)?.let(::add)
            knownAvatarUrls.forEach { url ->
                url.trim().takeIf(String::isNotEmpty)?.let(::add)
            }
        }
}

internal class BoopNotificationResolver(
    private val boopImageResolver: BoopImageResolver = BoopImageResolver(
        fetchUserInventoryItem = { _, _ -> null },
        fetchInventoryTemplate = { null },
    ),
    private val logger: Logger? = null,
    maxConcurrentFetches: Int = 4,
    private val maxFallbackCacheEntries: Int = DEFAULT_MAX_FALLBACK_CACHE_ENTRIES,
) {
    private val fallbackSemaphore = Semaphore(maxConcurrentFetches)
    private val cacheLock = Mutex()
    private var cacheGeneration = 0L
    private var activeUserId: String? = null
    private val fallbackCache = mutableMapOf<String, NotificationUserPresentation>()

    init {
        require(maxConcurrentFetches > 0)
        require(maxFallbackCacheEntries > 0)
    }

    /** Clears cached sender presentations and delegates inventory cache reset to [boopImageResolver]. */
    suspend fun clear() {
        cacheLock.withLock {
            cacheGeneration += 1
            activeUserId = null
            fallbackCache.clear()
        }
        boopImageResolver.clear()
    }

    /** Clears sender fallback cache only when the account changes while syncing the shared [boopImageResolver]. */
    suspend fun syncSession(userId: String?) {
        cacheLock.withLock {
            if (userId == null || activeUserId != userId) {
                cacheGeneration += 1
                activeUserId = userId
                fallbackCache.clear()
            }
        }
        boopImageResolver.syncSession(userId)
    }

    suspend fun resolve(
        notifications: List<NotificationItemData>,
        friends: Map<String, NotificationUserPresentation>,
        fetchUser: suspend (String) -> NotificationUserPresentation,
    ): List<NotificationItemData> {
        val (startGeneration, cachedFallbacks) = cacheLock.withLock {
            cacheGeneration to fallbackCache.toMap()
        }
        val missingUserIds = notifications.asSequence()
            .filter { it.type.equals("boop", ignoreCase = true) }
            .mapNotNull { it.senderId }
            .distinct()
            .filterNot { it in friends || it in cachedFallbacks }
            .toList()

        val fetchedFallbacks = coroutineScope {
            missingUserIds.map { userId ->
                async {
                    fetchFallback(userId, fetchUser)?.let { userId to it }
                }
            }.awaitAll().filterNotNull().toMap()
        }
        val generationStillCurrent = cacheLock.withLock {
            if (cacheGeneration != startGeneration) return@withLock false
            if (fetchedFallbacks.isNotEmpty()) {
                fallbackCache.putAll(fetchedFallbacks)
                val iterator = fallbackCache.keys.iterator()
                while (fallbackCache.size > maxFallbackCacheEntries && iterator.hasNext()) {
                    iterator.next()
                    iterator.remove()
                }
            }
            true
        }
        if (!generationStillCurrent) return notifications

        val presentations = cachedFallbacks + fetchedFallbacks + friends
        val afterAvatarResolution = notifications.map { notification ->
            if (!notification.type.equals("boop", ignoreCase = true)) return@map notification
            val presentation = notification.senderId?.let(presentations::get)
            val resolvedBoopImage = notification.boopImage?.takeUnless { boopImage ->
                presentation != null && boopImage.matchesAnyAvatarUrl(presentation.allAvatarUrls)
            }
            if (presentation == null) {
                if (resolvedBoopImage == notification.boopImage) notification
                else notification.copy(boopImage = resolvedBoopImage)
            } else {
                notification.copy(
                    imageUrl = presentation.imageUrl,
                    title = notification.title ?: presentation.displayName,
                    boopImage = resolvedBoopImage,
                )
            }
        }

        val requestsByNotificationKey = buildMap {
            afterAvatarResolution.forEach { notification ->
                if (!notification.type.equals("boop", ignoreCase = true) || notification.boopImage != null) return@forEach
                if (notification.boopInventoryItemIds.isEmpty() && notification.boopInventoryTemplateIds.isEmpty()) {
                    return@forEach
                }
                val presentation = notification.senderId?.let(presentations::get)
                put(
                    notification.identity.stableKey,
                    BoopImageLookupRequest(
                        senderUserId = notification.senderId,
                        inventoryItemIds = notification.boopInventoryItemIds,
                        inventoryTemplateIds = notification.boopInventoryTemplateIds,
                        avatarUrls = presentation?.allAvatarUrls.orEmpty(),
                    ),
                )
            }
        }
        val resolvedImages = if (requestsByNotificationKey.isEmpty()) {
            emptyMap()
        } else {
            boopImageResolver.resolveBatch(requestsByNotificationKey.values.distinct())
        }
        if (cacheLock.withLock { cacheGeneration != startGeneration }) return notifications
        val afterInventoryResolution = afterAvatarResolution.map { notification ->
            val request = requestsByNotificationKey[notification.identity.stableKey] ?: return@map notification
            val resolvedImage = resolvedImages[request] ?: return@map notification
            notification.copy(boopImage = resolvedImage)
        }

        val directFileIdsToInspect = afterInventoryResolution.asSequence()
            .filter { it.type.equals("boop", ignoreCase = true) }
            .filter { it.identity.stableKey !in requestsByNotificationKey }
            .mapNotNull { it.boopImage }
            .filter { it.spriteSpec == null }
            .mapNotNull { it.fileId }
            .distinct()
            .toList()
        if (directFileIdsToInspect.isEmpty()) return afterInventoryResolution

        val spriteMetadata = boopImageResolver.resolveSpriteMetadata(directFileIdsToInspect)
        if (cacheLock.withLock { cacheGeneration != startGeneration }) return notifications
        if (spriteMetadata.isEmpty()) return afterInventoryResolution
        return afterInventoryResolution.map { notification ->
            if (notification.identity.stableKey in requestsByNotificationKey) return@map notification
            val currentImage = notification.boopImage ?: return@map notification
            if (currentImage.spriteSpec != null) return@map notification
            val fileId = currentImage.fileId ?: return@map notification
            val resolved = spriteMetadata[fileId] ?: return@map notification
            val enriched = resolved.spriteSpec?.let(currentImage::withSpriteSpec)
                ?: currentImage.withSpriteGridSize(resolved.gridSize)
            if (enriched == currentImage) notification else notification.copy(boopImage = enriched)
        }
    }

    private suspend fun fetchFallback(
        userId: String,
        fetchUser: suspend (String) -> NotificationUserPresentation,
    ): NotificationUserPresentation? = fallbackSemaphore.withPermit {
        try {
            fetchUser(userId)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            logger?.warn("Failed to fetch Boop sender presentation $userId: ${error.message.orEmpty()}")
            null
        }
    }

    private companion object {
        const val DEFAULT_MAX_FALLBACK_CACHE_ENTRIES = 256
    }
}
