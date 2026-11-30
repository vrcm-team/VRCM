package io.github.vrcmteam.vrcm.presentation.screens.home.data

import io.github.vrcmteam.vrcm.network.api.inventory.data.InventoryItemData
import io.github.vrcmteam.vrcm.network.api.inventory.data.InventoryItemMetadataData
import io.github.vrcmteam.vrcm.network.api.inventory.data.InventoryTemplateAsset
import io.github.vrcmteam.vrcm.network.api.inventory.data.InventoryTemplateData
import io.github.vrcmteam.vrcm.network.api.inventory.data.InventoryTemplateMetadata
import io.github.vrcmteam.vrcm.network.api.notification.data.BoopImageReference
import io.github.vrcmteam.vrcm.network.api.notification.data.NotificationData
import io.github.vrcmteam.vrcm.network.api.notification.data.ResponseData
import io.github.vrcmteam.vrcm.network.supports.VRCApiException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class BoopNotificationResolverTest {
    @Test
    fun realBoopReplyTargetsUsersApi() {
        val item = NotificationItemData(
            notification(
                link = null,
                responses = listOf(
                    ResponseData(
                        responseData = "",
                        icon = "reply",
                        text = "Boop back",
                        textKey = "notification.boop.reply",
                        type = "boop",
                    )
                )
            )
        )

        assertEquals("reply", item.actions.single().icon)
        assertEquals(item.actions.single(), item.boopReplyAction)
        assertEquals("usr_sender", item.senderId)
        assertEquals(
            NotificationResponseTarget.BOOP_USER_API,
            item.responseTarget(item.actions.single()),
        )
    }

    @Test
    fun boopReplyRoutingIgnoresNotificationTypeCase() {
        val item = NotificationItemData(
            notification(
                link = null,
                responses = listOf(
                    ResponseData(
                        responseData = "",
                        icon = "reply",
                        text = "Boop back",
                        textKey = "notification.boop.reply",
                        type = "boop",
                    )
                ),
            ),
        ).copy(type = "BOOP")

        val replyAction = requireNotNull(item.boopReplyAction)
        assertEquals(
            NotificationResponseTarget.BOOP_USER_API,
            item.responseTarget(replyAction),
        )
    }

    @Test
    fun boopWithoutResponseCanStillReplyThroughUsersApi() {
        val item = NotificationItemData(
            notification(
                link = null,
                responses = emptyList(),
            ),
        )

        val replyAction = requireNotNull(item.boopReplyAction)
        assertEquals(
            NotificationResponseTarget.BOOP_USER_API,
            item.responseTarget(replyAction),
        )
    }

    @Test
    fun boopEmojiUsesDetailsMetadataWhenPresent() = runTest {
        val resolver = BoopNotificationResolver()
        val item = NotificationItemData(
            notification(
                link = null,
                responses = emptyList(),
                details = NotificationData.Data(emojiId = "default_heart"),
                imageUrl = "https://example.com/sender.png",
            )
        )

        val resolved = resolver.resolve(
            notifications = listOf(item),
            friends = mapOf(
                "usr_sender" to NotificationUserPresentation(
                    imageUrl = "https://example.com/sender.png",
                    displayName = "Sender",
                ),
            ),
        ) {
            error("friend snapshot should not hit network")
        }.single()

        assertEquals("default_heart", resolved.boopEmojiId)
        assertNull(resolved.boopImage)
    }

    @Test
    fun inventoryTemplateBoopResolvesOfficialEmojiPackImageAndCachesIt() = runTest {
        val resolver = BoopNotificationResolver()
        val first = NotificationItemData(
            notification(
                id = "not_inv_1",
                link = null,
                responses = emptyList(),
                details = NotificationData.Data(
                    inventoryTemplateId = "invt_official_pack_heart",
                    inventoryItemId = "inv_instance_only",
                ),
            ),
        )
        val second = NotificationItemData(
            notification(
                id = "not_inv_2",
                link = null,
                responses = emptyList(),
                details = NotificationData.Data(inventoryTemplateId = "invt_official_pack_heart"),
            ),
        )
        val instanceOnly = NotificationItemData(
            notification(
                id = "not_inv_instance_only",
                link = null,
                responses = emptyList(),
                details = NotificationData.Data(inventoryItemId = "inv_instance_only"),
            ),
        )
        val friends = mapOf(
            "usr_sender" to NotificationUserPresentation(
                imageUrl = "https://example.com/sender.png",
                displayName = "Sender",
            ),
        )
        val requestedTemplateIds = mutableListOf<String>()

        val firstPass = resolver.resolve(
            notifications = listOf(first, second, instanceOnly),
            friends = friends,
            fetchInventoryTemplate = { templateId ->
                requestedTemplateIds += templateId
                InventoryTemplateData(
                    id = templateId,
                    name = "Sparkle Heart",
                    imageUrl = "https://assets.vrchat.com/inventory/sparkle_heart.png",
                )
            },
        ) { error("friend snapshot should not hit network") }

        val secondPass = resolver.resolve(
            notifications = listOf(first),
            friends = friends,
            fetchInventoryTemplate = { error("cached inventory template should not be fetched again") },
        ) { error("friend snapshot should not hit network") }

        assertEquals(listOf("invt_official_pack_heart"), requestedTemplateIds)
        assertEquals(
            BoopImageReference(
                thumbnailUrl = "https://assets.vrchat.com/inventory/sparkle_heart.png",
                previewUrl = "https://assets.vrchat.com/inventory/sparkle_heart.png",
                notificationPictureUrl = "https://assets.vrchat.com/inventory/sparkle_heart.png",
                label = "Sparkle Heart",
            ),
            firstPass[0].boopImage,
        )
        assertEquals(firstPass[0].boopImage, firstPass[1].boopImage)
        assertNull(firstPass[2].boopImage)
        assertEquals(firstPass[0].boopImage, secondPass.single().boopImage)
    }

    @Test
    fun transientInventoryTemplateFailureIsRetryableWhile404IsCached() = runTest {
        val resolver = BoopNotificationResolver()
        val transientItem = NotificationItemData(
            notification(
                id = "not_inv_transient",
                link = null,
                responses = emptyList(),
                details = NotificationData.Data(inventoryTemplateId = "invt_flaky"),
            ),
        )
        val missingItem = NotificationItemData(
            notification(
                id = "not_inv_missing",
                link = null,
                responses = emptyList(),
                details = NotificationData.Data(inventoryTemplateId = "invt_missing"),
            ),
        )
        val friends = mapOf(
            "usr_sender" to NotificationUserPresentation(
                imageUrl = "https://example.com/sender.png",
                displayName = "Sender",
            ),
        )
        var flakyAttempts = 0
        var missingAttempts = 0

        val firstPass = resolver.resolve(
            notifications = listOf(transientItem, missingItem),
            friends = friends,
            fetchInventoryTemplate = { templateId ->
                when (templateId) {
                    "invt_flaky" -> {
                        flakyAttempts++
                        throw IllegalStateException("temporary network error")
                    }

                    "invt_missing" -> {
                        missingAttempts++
                        throw VRCApiException("Not Found", 404, "missing")
                    }

                    else -> null
                }
            },
        ) { error("friend snapshot should not hit network") }

        val secondPass = resolver.resolve(
            notifications = listOf(transientItem, missingItem),
            friends = friends,
            fetchInventoryTemplate = { templateId ->
                when (templateId) {
                    "invt_flaky" -> {
                        flakyAttempts++
                        InventoryTemplateData(
                            id = templateId,
                            name = "Recovered",
                            imageUrl = "https://assets.vrchat.com/inventory/recovered.png",
                        )
                    }

                    "invt_missing" -> {
                        missingAttempts++
                        error("404 template should stay cached")
                    }

                    else -> null
                }
            },
        ) { error("friend snapshot should not hit network") }

        assertEquals(2, flakyAttempts)
        assertEquals(1, missingAttempts)
        assertNull(firstPass[0].boopImage)
        assertNull(firstPass[1].boopImage)
        assertEquals("https://assets.vrchat.com/inventory/recovered.png", secondPass[0].boopImage?.thumbnailUrl)
        assertNull(secondPass[1].boopImage)
    }

    @Test
    fun defaultEmojiAndInventoryTemplateAreNotHijackedByTopLevelImageUrl() = runTest {
        val resolver = BoopNotificationResolver()
        val defaultEmojiWithOldAvatar = NotificationItemData(
            notification(
                id = "not_default_old_avatar",
                link = null,
                responses = emptyList(),
                details = NotificationData.Data(emojiId = "default_heart"),
                imageUrl = "https://api.vrchat.cloud/api/1/image/file_old_sender_avatar/1/256",
            ),
        )
        val inventoryWithOldAvatar = NotificationItemData(
            notification(
                id = "not_inv_old_avatar",
                link = null,
                responses = emptyList(),
                details = NotificationData.Data(inventoryTemplateId = "invt_official_wave"),
                imageUrl = "https://api.vrchat.cloud/api/1/image/file_old_sender_avatar/1/256",
            ),
        )
        val friends = mapOf(
            "usr_sender" to NotificationUserPresentation(
                imageUrl = "https://api.vrchat.cloud/api/1/image/file_new_sender_avatar/1/256",
                displayName = "Sender",
            ),
        )

        val resolved = resolver.resolve(
            notifications = listOf(defaultEmojiWithOldAvatar, inventoryWithOldAvatar),
            friends = friends,
            fetchInventoryTemplate = { templateId ->
                InventoryTemplateData(
                    id = templateId,
                    name = "Official Wave",
                    imageUrl = "https://assets.vrchat.com/inventory/wave.png",
                )
            },
        ) { error("friend snapshot should not hit network") }

        assertNull(resolved[0].boopImage)
        assertEquals("default_heart", resolved[0].boopEmojiId)
        assertEquals("https://assets.vrchat.com/inventory/wave.png", resolved[1].boopImage?.thumbnailUrl)
    }

    @Test
    fun inventoryItemBoopResolvesViaUserInventoryEndpointFallsBackToTemplateAndClearsCache() = runTest {
        val resolver = BoopNotificationResolver()
        val directMetaFileBoop = NotificationItemData(
            notification(
                id = "not_inv_item_file",
                link = null,
                responses = emptyList(),
                details = NotificationData.Data(inventoryItemId = "inv_official_file"),
                imageUrl = "https://api.vrchat.cloud/api/1/image/file_old_sender_avatar/1/256",
            ),
        )
        val templateFallbackBoop = NotificationItemData(
            notification(
                id = "not_inv_item_tpl",
                link = null,
                responses = emptyList(),
                details = NotificationData.Data(inventoryItemId = "inv_via_template"),
            ),
        )
        val friends = mapOf(
            "usr_sender" to NotificationUserPresentation(
                imageUrl = "https://api.vrchat.cloud/api/1/image/file_new_sender_avatar/1/256",
                displayName = "Sender",
            ),
        )
        var itemFetchCount = 0
        val resolved = resolver.resolve(
            notifications = listOf(directMetaFileBoop, templateFallbackBoop),
            friends = friends,
            fetchUserInventoryItem = { userId, itemId ->
                itemFetchCount++
                assertEquals("usr_sender", userId)
                when (itemId) {
                    "inv_official_file" -> InventoryItemData(
                        id = itemId,
                        name = "Store Heart",
                        metadata = InventoryItemMetadataData(fileId = "file_store_heart_123"),
                    )

                    "inv_via_template" -> InventoryItemData(
                        id = itemId,
                        templateId = "invt_store_wave",
                    )

                    else -> null
                }
            },
            fetchInventoryTemplate = { templateId ->
                if (templateId == "invt_store_wave") {
                    InventoryTemplateData(
                        id = templateId,
                        name = "Store Wave",
                        imageUrl = "https://assets.vrchat.com/inventory/store_wave.png",
                    )
                } else {
                    null
                }
            },
        ) { error("friend snapshot should not hit network") }

        assertEquals(2, itemFetchCount)
        assertEquals("file_store_heart_123", resolved[0].boopImage?.fileId)
        assertEquals("Store Heart", resolved[0].boopImage?.label)
        assertEquals("https://assets.vrchat.com/inventory/store_wave.png", resolved[1].boopImage?.thumbnailUrl)

        // Cached on second resolve, then refetched after session clear().
        resolver.resolve(
            notifications = listOf(directMetaFileBoop),
            friends = friends,
            fetchUserInventoryItem = { _, _ -> error("cached inventory item should not refetch") },
        ) { error("friend snapshot should not hit network") }

        resolver.clear()
        val afterClear = resolver.resolve(
            notifications = listOf(directMetaFileBoop),
            friends = friends,
            fetchUserInventoryItem = { _, itemId ->
                itemFetchCount++
                InventoryItemData(
                    id = itemId,
                    imageUrl = "https://assets.vrchat.com/inventory/after_clear.png",
                )
            },
        ) { error("friend snapshot should not hit network") }

        assertEquals(3, itemFetchCount)
        assertEquals("https://assets.vrchat.com/inventory/after_clear.png", afterClear.single().boopImage?.thumbnailUrl)
    }

    @Test
    fun clearDuringInFlightResolvePreventsStaleCacheWriteAnd403IsCachedForSession() = runTest {
        val resolver = BoopNotificationResolver()
        val item = NotificationItemData(
            notification(
                id = "not_inv_race",
                link = null,
                responses = emptyList(),
                details = NotificationData.Data(inventoryItemId = "inv_race_item"),
            ),
        )
        val friends = mapOf(
            "usr_sender" to NotificationUserPresentation(
                imageUrl = "https://example.com/sender.png",
                displayName = "Sender",
            ),
        )
        val started = CompletableDeferred<Unit>()
        val releaseStale = CompletableDeferred<InventoryItemData>()

        val staleJob = launch(start = CoroutineStart.UNDISPATCHED) {
            resolver.resolve(
                notifications = listOf(item),
                friends = friends,
                fetchUserInventoryItem = { _, _ ->
                    started.complete(Unit)
                    releaseStale.await()
                },
            ) { error("friend snapshot should not hit network") }
        }
        started.await()
        resolver.clear()
        releaseStale.complete(
            InventoryItemData(
                id = "inv_race_item",
                imageUrl = "https://assets.vrchat.com/inventory/stale.png",
            ),
        )
        staleJob.join()

        var forbiddenAttempts = 0
        val afterRaceFirst = resolver.resolve(
            notifications = listOf(item),
            friends = friends,
            fetchUserInventoryItem = { _, _ ->
                forbiddenAttempts++
                throw VRCApiException("Forbidden", 403, "private")
            },
        ) { error("friend snapshot should not hit network") }
        val afterRaceSecond = resolver.resolve(
            notifications = listOf(item),
            friends = friends,
            fetchUserInventoryItem = { _, _ ->
                forbiddenAttempts++
                error("403 should stay cached for the active session")
            },
        ) { error("friend snapshot should not hit network") }

        assertEquals(1, forbiddenAttempts)
        assertNull(afterRaceFirst.single().boopImage)
        assertNull(afterRaceSecond.single().boopImage)
    }

    @Test
    fun inventoryTemplateFallsBackToAssetFileIdWhenDirectImageUrlMissing() = runTest {
        val resolver = BoopNotificationResolver()
        val item = NotificationItemData(
            notification(
                id = "not_inv_asset",
                link = null,
                responses = emptyList(),
                details = NotificationData.Data(
                    inventoryTemplateId = "invt_official_emoji",
                    inventoryItemId = "inv_fallback",
                ),
            ),
        )
        val friends = mapOf(
            "usr_sender" to NotificationUserPresentation(
                imageUrl = "https://example.com/sender.png",
                displayName = "Sender",
            ),
        )

        val resolved = resolver.resolve(
            notifications = listOf(item),
            friends = friends,
            fetchInventoryTemplate = { templateId ->
                if (templateId == "invt_official_emoji") {
                    InventoryTemplateData(
                        id = templateId,
                        name = "Party Cat",
                        metadata = InventoryTemplateMetadata(
                            assets = listOf(
                                InventoryTemplateAsset(
                                    type = "emoji",
                                    fileId = "file_party_cat_1234",
                                ),
                            ),
                        ),
                    )
                } else {
                    null
                }
            },
        ) { error("friend snapshot should not hit network") }.single()

        assertEquals("file_party_cat_1234", resolved.boopImage?.fileId)
        assertEquals(1, resolved.boopImage?.fileVersion)
        assertEquals("Party Cat", resolved.boopImage?.label)
    }

    @Test
    fun customFileBoopEmojiResolvesThumbnailNotificationAndPreviewWithVersionFallback() {
        val versioned = NotificationItemData(
            notification(
                link = null,
                responses = emptyList(),
                details = NotificationData.Data(
                    emojiId = "file_12345678-1234-1234-1234-1234567890ab",
                    emojiVersion = 3,
                ),
            ),
        )
        val fallbackVersion = NotificationItemData(
            notification(
                link = null,
                responses = emptyList(),
                details = NotificationData.Data(
                    emojiId = "file_12345678-1234-1234-1234-1234567890ab",
                    emojiVersion = 0,
                ),
            ),
        )

        assertEquals(
            BoopImageReference(
                thumbnailUrl = "https://api.vrchat.cloud/api/1/image/file_12345678-1234-1234-1234-1234567890ab/3/256",
                previewUrl = "https://api.vrchat.cloud/api/1/image/file_12345678-1234-1234-1234-1234567890ab/3/2048",
                notificationPictureUrl = "https://api.vrchat.cloud/api/1/image/file_12345678-1234-1234-1234-1234567890ab/3/512",
                fileId = "file_12345678-1234-1234-1234-1234567890ab",
                fileVersion = 3,
            ),
            versioned.boopImage,
        )
        assertEquals(1, fallbackVersion.boopImage?.fileVersion)
        assertEquals(
            "https://api.vrchat.cloud/api/1/image/file_12345678-1234-1234-1234-1234567890ab/1/256",
            fallbackVersion.boopImage?.thumbnailUrl,
        )
    }

    @Test
    fun detailsAvatarImageUrlIsNotTreatedAsBoopImageAndUnsafeUrlsAreRejected() {
        val detailsImage = NotificationItemData(
            notification(
                link = null,
                responses = emptyList(),
                details = NotificationData.Data(
                    imageUrl = "https://cdn.example.com/sender-avatar.png",
                ),
            ),
        )
        val unsafe = NotificationItemData(
            notification(
                link = null,
                responses = emptyList(),
                details = NotificationData.Data(
                    emojiId = "http://cdn.example.com/boop/insecure.png",
                ),
                imageUrl = "javascript:alert(1)",
            ),
        )

        assertNull(detailsImage.boopImage)
        assertNull(unsafe.boopImage)
    }

    @Test
    fun topLevelBoopImageSurvivesSenderAvatarResolutionOnlyWhenDistinctFromSenderAvatar() = runTest {
        val resolver = BoopNotificationResolver()
        val distinctBoop = NotificationItemData(
            notification(
                id = "distinct",
                link = null,
                responses = emptyList(),
                imageUrl = "https://api.vrchat.cloud/api/1/image/file_boop_sticker/2/256",
            ),
        )
        val avatarEchoBoop = NotificationItemData(
            notification(
                id = "avatar-echo",
                link = null,
                responses = emptyList(),
                imageUrl = "https://api.vrchat.cloud/api/1/image/file_sender_avatar/1/256",
            ),
        )
        val emojiAvatarEcho = NotificationItemData(
            notification(
                id = "emoji-avatar-echo",
                link = null,
                responses = emptyList(),
                details = NotificationData.Data(emojiId = "file_sender_avatar"),
            ),
        )
        val friends = mapOf(
            "usr_sender" to NotificationUserPresentation(
                imageUrl = "https://api.vrchat.cloud/api/1/image/file_sender_icon/1/256",
                displayName = "Sender",
                knownAvatarUrls = setOf(
                    "https://api.vrchat.cloud/api/1/image/file_sender_icon/1/256",
                    "https://api.vrchat.cloud/api/1/file/file_sender_avatar/1/file",
                ),
            ),
        )

        val resolved = resolver.resolve(listOf(distinctBoop, avatarEchoBoop, emojiAvatarEcho), friends) {
            error("friend snapshot should not hit network")
        }

        val resolvedDistinct = resolved.first { it.id == "distinct" }
        val resolvedEcho = resolved.first { it.id == "avatar-echo" }
        val resolvedEmojiEcho = resolved.first { it.id == "emoji-avatar-echo" }
        assertEquals("https://api.vrchat.cloud/api/1/image/file_sender_icon/1/256", resolvedDistinct.imageUrl)
        assertEquals("file_boop_sticker", resolvedDistinct.boopImage?.fileId)
        assertEquals(2, resolvedDistinct.boopImage?.fileVersion)
        assertEquals("https://api.vrchat.cloud/api/1/image/file_sender_icon/1/256", resolvedEcho.imageUrl)
        assertNull(resolvedEcho.boopImage)
        assertNull(resolvedEmojiEcho.boopImage)
    }

    @Test
    fun nonBoopNotificationDoesNotResolveBoopEmojiOrImage() {
        val groupNotification = NotificationItemData(
            notification(
                link = null,
                responses = emptyList(),
                type = "group.announcement",
                details = NotificationData.Data(emojiId = "file_unrelated"),
                imageUrl = "https://api.vrchat.cloud/api/1/image/file_group_icon/1/256",
            ),
        )

        assertNull(groupNotification.boopEmojiId)
        assertNull(groupNotification.boopImage)
    }

    @Test
    fun senderUserIdEnrichesBoopWithNonUserLink() = runTest {
        val resolver = BoopNotificationResolver()
        val item = boop(id = "generic-link", link = "world:wrld_example")

        val result = resolver.resolve(
            notifications = listOf(item),
            friends = mapOf(
                "usr_sender" to NotificationUserPresentation(
                    imageUrl = "https://example.com/sender.png",
                    displayName = "Sender",
                )
            ),
        ) {
            error("sender in friend snapshot should not use the network")
        }

        assertEquals("usr_sender", item.senderId)
        assertEquals(null, item.linkedUserId)
        assertEquals("https://example.com/sender.png", result.single().imageUrl)
        assertEquals("Sender", result.single().title)
    }

    @Test
    fun uppercaseBoopTypeStillEnrichesSenderPresentation() = runTest {
        val resolver = BoopNotificationResolver()
        val item = boop(id = "uppercase").copy(type = "BOOP")

        val result = resolver.resolve(
            notifications = listOf(item),
            friends = mapOf(
                "usr_sender" to NotificationUserPresentation(
                    imageUrl = "https://example.com/sender.png",
                    displayName = "Sender",
                )
            ),
        ) {
            error("sender in friend snapshot should not use the network")
        }

        assertEquals("https://example.com/sender.png", result.single().imageUrl)
        assertEquals("Sender", result.single().title)
    }

    @Test
    fun duplicateSenderUsesOneFallbackRequestAndCachesIt() = runTest {
        val resolver = BoopNotificationResolver()
        val notifications = listOf(boop("first"), boop("second"))
        var fetchCount = 0

        val firstResult = resolver.resolve(notifications, friends = emptyMap()) {
            fetchCount++
            NotificationUserPresentation("https://example.com/avatar.png", "Sender")
        }
        val secondResult = resolver.resolve(notifications, friends = emptyMap()) {
            fetchCount++
            error("cached sender should not be fetched again")
        }

        assertEquals(1, fetchCount)
        assertEquals(List(2) { "https://example.com/avatar.png" }, firstResult.map { it.imageUrl })
        assertEquals(firstResult, secondResult)
    }

    @Test
    fun friendSnapshotAvoidsFallbackRequest() = runTest {
        val resolver = BoopNotificationResolver()
        var fetchCount = 0

        val result = resolver.resolve(
            notifications = listOf(boop("cached")),
            friends = mapOf(
                "usr_sender" to NotificationUserPresentation(
                    imageUrl = "https://example.com/friend.png",
                    displayName = "Cached Friend",
                )
            ),
        ) {
            fetchCount++
            error("friend cache hit should not use the network")
        }

        assertEquals(0, fetchCount)
        assertEquals("https://example.com/friend.png", result.single().imageUrl)
        assertEquals("Cached Friend", result.single().title)
    }

    @Test
    fun fallbackCancellationIsPropagated() = runTest {
        val resolver = BoopNotificationResolver()

        assertFailsWith<CancellationException> {
            resolver.resolve(listOf(boop("cancelled")), friends = emptyMap()) {
                throw CancellationException("cancel refresh")
            }
        }
    }

    private fun boop(
        id: String,
        link: String? = null,
    ) = NotificationItemData(
        id = id,
        source = NotificationSource.PIPELINE,
        imageUrl = "",
        title = null,
        message = "sent you a boop",
        createdAt = "2026-07-30T00:00:00Z",
        senderUserId = "usr_sender",
        link = link,
        type = "boop",
        actions = emptyList(),
    )

    private fun notification(
        id: String = "notification",
        link: String?,
        responses: List<ResponseData>,
        details: NotificationData.Data? = null,
        imageUrl: String? = null,
        type: String = "boop",
    ) = NotificationData(
        canDelete = true,
        category = "social",
        createdAt = "2026-07-30T00:00:00Z",
        data = NotificationData.Data(announcementTitle = null, groupName = null),
        details = details,
        expiresAt = "2026-08-30T00:00:00Z",
        expiryAfterSeen = null,
        id = id,
        ignoreDND = false,
        imageUrl = imageUrl,
        isSystem = false,
        link = link,
        linkText = null,
        linkTextKey = null,
        message = "sent you a boop",
        messageKey = null,
        receiverUserId = "usr_receiver",
        relatedNotificationsId = null,
        requireSeen = false,
        responses = responses,
        seen = false,
        senderUserId = "usr_sender",
        senderUsername = "Sender",
        title = null,
        titleKey = null,
        type = type,
        updatedAt = "2026-07-30T00:00:00Z",
        version = 2,
    )
}
