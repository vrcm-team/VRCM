package io.github.vrcmteam.vrcm.presentation.screens.home.data

import io.github.vrcmteam.vrcm.network.api.inventory.data.InventoryTemplateData
import io.github.vrcmteam.vrcm.network.api.notification.data.BoopImageReference
import io.github.vrcmteam.vrcm.network.api.notification.data.toBoopImageReference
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
    private val fallbackCacheLock = Mutex()
    private val fallbackCache = mutableMapOf<String, NotificationUserPresentation>()
    private val templateCacheLock = Mutex()
    private val templateImageCache = mutableMapOf<String, BoopImageReference>()

    init {
        require(maxConcurrentFetches > 0)
    }

    suspend fun resolve(
        notifications: List<NotificationItemData>,
        friends: Map<String, NotificationUserPresentation>,
        fetchInventoryTemplate: suspend (String) -> InventoryTemplateData? = { null },
        fetchUser: suspend (String) -> NotificationUserPresentation,
    ): List<NotificationItemData> {
        val cachedFallbacks = fallbackCacheLock.withLock { fallbackCache.toMap() }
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
            fallbackCacheLock.withLock { fallbackCache.putAll(fetchedFallbacks) }
        }

        val presentations = cachedFallbacks + fetchedFallbacks + friends
        val afterAvatarResolution = notifications.map { notification ->
            if (!notification.type.equals("boop", ignoreCase = true)) return@map notification
            val presentation = notification.senderId?.let(presentations::get)
            val resolvedBoopImage = notification.boopImage?.takeUnless { boopImage ->
                boopImage.isFromTopLevelImageUrl &&
                    presentation != null &&
                    boopImage.matchesAnyAvatarUrl(presentation.allAvatarUrls)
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

        val cachedTemplates = templateCacheLock.withLock { templateImageCache.toMap() }
        val missingTemplateIds = afterAvatarResolution.asSequence()
            .filter { it.type.equals("boop", ignoreCase = true) && it.boopImage == null }
            .filter { notification ->
                notification.boopInventoryTemplateIds.none { it in cachedTemplates }
            }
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
                        fetchTemplateImage(templateId, fetchInventoryTemplate)?.let { templateId to it }
                    }
                }.awaitAll().filterNotNull().toMap()
            }
        }
        if (fetchedTemplates.isNotEmpty()) {
            templateCacheLock.withLock { templateImageCache.putAll(fetchedTemplates) }
        }

        val resolvedTemplates = cachedTemplates + fetchedTemplates
        if (resolvedTemplates.isEmpty()) return afterAvatarResolution

        return afterAvatarResolution.map { notification ->
            if (!notification.type.equals("boop", ignoreCase = true) || notification.boopImage != null) {
                return@map notification
            }
            val templateImage = notification.boopInventoryTemplateIds
                .firstNotNullOfOrNull(resolvedTemplates::get)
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

    private suspend fun fetchTemplateImage(
        templateId: String,
        fetchInventoryTemplate: suspend (String) -> InventoryTemplateData?,
    ): BoopImageReference? = fallbackSemaphore.withPermit {
        try {
            fetchInventoryTemplate(templateId)?.toBoopImageReference()
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            null
        }
    }
}
