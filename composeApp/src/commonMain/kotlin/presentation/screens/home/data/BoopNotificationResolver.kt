package io.github.vrcmteam.vrcm.presentation.screens.home.data

import io.github.vrcmteam.vrcm.network.api.inventory.data.InventoryItemData
import io.github.vrcmteam.vrcm.network.api.inventory.data.InventoryTemplateData
import io.github.vrcmteam.vrcm.network.api.notification.data.BoopImageReference
import io.github.vrcmteam.vrcm.network.api.notification.data.normalizedInventoryTemplateId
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
    maxConcurrentFetches: Int = 4,
) {
    private val fallbackSemaphore = Semaphore(maxConcurrentFetches)
    private val cacheLock = Mutex()
    private var cacheGeneration = 0L
    private val fallbackCache = mutableMapOf<String, NotificationUserPresentation>()
    private val inventoryItemCache = mutableMapOf<Pair<String, String>, InventoryItemLookup>()
    private val templateImageCache = mutableMapOf<String, BoopImageReference?>()

    init {
        require(maxConcurrentFetches > 0)
    }

    /** Clears all cached sender presentations and inventory image lookups on session change. */
    suspend fun clear() {
        cacheLock.withLock {
            cacheGeneration += 1
            fallbackCache.clear()
            inventoryItemCache.clear()
            templateImageCache.clear()
        }
    }

    suspend fun resolve(
        notifications: List<NotificationItemData>,
        friends: Map<String, NotificationUserPresentation>,
        fetchUserInventoryItem: suspend (userId: String, inventoryItemId: String) -> InventoryItemData? = { _, _ -> null },
        fetchInventoryTemplate: suspend (String) -> InventoryTemplateData? = { null },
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
        if (fetchedFallbacks.isNotEmpty()) {
            cacheLock.withLock {
                if (cacheGeneration == startGeneration) {
                    fallbackCache.putAll(fetchedFallbacks)
                }
            }
        }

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

        val cachedInventoryItems = cacheLock.withLock {
            if (cacheGeneration == startGeneration) inventoryItemCache.toMap() else emptyMap()
        }
        val missingInventoryItemKeys = afterAvatarResolution.asSequence()
            .filter { it.type.equals("boop", ignoreCase = true) && it.boopImage == null }
            .flatMap { notification ->
                val senderId = notification.senderId ?: return@flatMap emptySequence()
                notification.boopInventoryItemIds.asSequence().map { itemId -> senderId to itemId }
            }
            .distinct()
            .filterNot { it in cachedInventoryItems }
            .toList()

        val fetchedInventoryItems = if (missingInventoryItemKeys.isEmpty()) {
            emptyMap()
        } else {
            coroutineScope {
                missingInventoryItemKeys.map { key ->
                    async {
                        fetchInventoryItemImage(key.first, key.second, fetchUserInventoryItem)?.let { lookup ->
                            key to lookup
                        }
                    }
                }.awaitAll().filterNotNull().toMap()
            }
        }
        if (fetchedInventoryItems.isNotEmpty()) {
            cacheLock.withLock {
                if (cacheGeneration == startGeneration) {
                    inventoryItemCache.putAll(fetchedInventoryItems)
                }
            }
        }

        val resolvedInventoryItems = cachedInventoryItems + fetchedInventoryItems
        val afterInventoryItemResolution = if (resolvedInventoryItems.isEmpty()) {
            afterAvatarResolution
        } else {
            afterAvatarResolution.map { notification ->
                if (!notification.type.equals("boop", ignoreCase = true) || notification.boopImage != null) {
                    return@map notification
                }
                val senderId = notification.senderId ?: return@map notification
                val presentation = presentations[senderId]
                val lookups = notification.boopInventoryItemIds.mapNotNull { itemId ->
                    resolvedInventoryItems[senderId to itemId]
                }
                val itemImage = lookups
                    .firstNotNullOfOrNull { it.image }
                    ?.takeUnless { image ->
                        presentation != null && image.matchesAnyAvatarUrl(presentation.allAvatarUrls)
                    }
                if (itemImage != null) {
                    notification.copy(boopImage = itemImage)
                } else {
                    val discoveredTemplateIds = lookups.mapNotNull { it.templateId }
                    if (discoveredTemplateIds.isEmpty()) {
                        notification
                    } else {
                        notification.copy(
                            boopInventoryTemplateIds = (notification.boopInventoryTemplateIds + discoveredTemplateIds).distinct(),
                        )
                    }
                }
            }
        }

        val cachedTemplates = cacheLock.withLock {
            if (cacheGeneration == startGeneration) templateImageCache.toMap() else emptyMap()
        }
        val missingTemplateIds = afterInventoryItemResolution.asSequence()
            .filter { it.type.equals("boop", ignoreCase = true) && it.boopImage == null }
            .flatMap { it.boopInventoryTemplateIds.asSequence() }
            .distinct()
            .filterNot { it in cachedTemplates }
            .toList()

        val fetchedTemplates = if (missingTemplateIds.isEmpty()) {
            emptyMap()
        } else {
            coroutineScope {
                missingTemplateIds.map { templateId ->
                    async {
                        fetchTemplateImage(templateId, fetchInventoryTemplate)?.let { lookup ->
                            templateId to lookup.image
                        }
                    }
                }.awaitAll().filterNotNull().toMap()
            }
        }
        if (fetchedTemplates.isNotEmpty()) {
            cacheLock.withLock {
                if (cacheGeneration == startGeneration) {
                    templateImageCache.putAll(fetchedTemplates)
                }
            }
        }

        val resolvedTemplates = cachedTemplates + fetchedTemplates
        if (resolvedTemplates.isEmpty()) return afterInventoryItemResolution

        return afterInventoryItemResolution.map { notification ->
            if (!notification.type.equals("boop", ignoreCase = true) || notification.boopImage != null) {
                return@map notification
            }
            val presentation = notification.senderId?.let(presentations::get)
            val templateImage = notification.boopInventoryTemplateIds
                .firstNotNullOfOrNull(resolvedTemplates::get)
                ?.takeUnless { image ->
                    presentation != null && image.matchesAnyAvatarUrl(presentation.allAvatarUrls)
                }
                ?: return@map notification
            notification.copy(boopImage = templateImage)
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
        } catch (_: Exception) {
            null
        }
    }

    private data class InventoryItemLookup(
        val image: BoopImageReference?,
        val templateId: String?,
    )

    private data class TemplateImageLookup(
        val image: BoopImageReference?,
    )

    private suspend fun fetchInventoryItemImage(
        userId: String,
        inventoryItemId: String,
        fetchUserInventoryItem: suspend (String, String) -> InventoryItemData?,
    ): InventoryItemLookup? = fallbackSemaphore.withPermit {
        try {
            val item = fetchUserInventoryItem(userId, inventoryItemId)
            InventoryItemLookup(
                image = item?.toBoopImageReference(),
                templateId = item?.normalizedInventoryTemplateId(),
            )
        } catch (error: CancellationException) {
            throw error
        } catch (error: VRCApiException) {
            // Only cache definitive 403/404 misses for the session; transient network/auth/server errors remain retryable.
            if (error.code == 403 || error.code == 404) InventoryItemLookup(image = null, templateId = null) else null
        } catch (_: Exception) {
            null
        }
    }

    private suspend fun fetchTemplateImage(
        templateId: String,
        fetchInventoryTemplate: suspend (String) -> InventoryTemplateData?,
    ): TemplateImageLookup? = fallbackSemaphore.withPermit {
        try {
            TemplateImageLookup(fetchInventoryTemplate(templateId)?.toBoopImageReference())
        } catch (error: CancellationException) {
            throw error
        } catch (error: VRCApiException) {
            // Only cache definitive 403/404 misses for the session; transient network/auth/server errors remain retryable.
            if (error.code == 403 || error.code == 404) TemplateImageLookup(null) else null
        } catch (_: Exception) {
            null
        }
    }
}
