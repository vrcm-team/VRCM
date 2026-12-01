package io.github.vrcmteam.vrcm.presentation.screens.home.data

import io.github.vrcmteam.vrcm.network.api.files.data.FileResponse
import io.github.vrcmteam.vrcm.network.api.inventory.data.InventoryItemData
import io.github.vrcmteam.vrcm.network.api.inventory.data.InventoryItemMetadataData
import io.github.vrcmteam.vrcm.network.api.inventory.data.InventoryTemplateAsset
import io.github.vrcmteam.vrcm.network.api.inventory.data.InventoryTemplateData
import io.github.vrcmteam.vrcm.network.api.inventory.data.InventoryTemplateMetadata
import io.github.vrcmteam.vrcm.network.api.notification.data.BoopImageReference
import io.github.vrcmteam.vrcm.network.api.notification.data.NotificationData
import io.github.vrcmteam.vrcm.network.api.notification.data.ResponseData
import io.github.vrcmteam.vrcm.network.api.notification.data.toBoopImageReference
import io.github.vrcmteam.vrcm.network.supports.VRCApiException
import io.github.vrcmteam.vrcm.service.BoopImageResolver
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
                responses = listOf(
                    ResponseData(
                        responseData = "",
                        icon = "reply",
                        text = "Boop back",
                        textKey = "notification.boop.reply",
                        type = "boop",
                    ),
                ),
            ),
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
                responses = listOf(
                    ResponseData(
                        responseData = "",
                        icon = "reply",
                        text = "Boop back",
                        textKey = "notification.boop.reply",
                        type = "boop",
                    ),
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
        val item = NotificationItemData(notification())

        val replyAction = requireNotNull(item.boopReplyAction)
        assertEquals(
            NotificationResponseTarget.BOOP_USER_API,
            item.responseTarget(replyAction),
        )
    }

    @Test
    fun plainBoopTopLevelImageUrlIsNeverTreatedAsBoopImageEvenWhenSenderFetchFailsOrAvatarChanged() = runTest {
        val resolver = BoopNotificationResolver()
        val plainWithOldAvatar = NotificationItemData(
            notification(
                id = "plain_old_avatar",
                imageUrl = "https://api.vrchat.cloud/api/1/image/file_old_sender_avatar/1/256",
            ),
        )
        val plainWithoutSender = NotificationItemData(
            notification(
                id = "plain_unknown_sender",
                imageUrl = "https://cdn.example.com/some-avatar.png",
            ),
        )

        val resolvedKnown = resolver.resolve(
            notifications = listOf(plainWithOldAvatar),
            friends = DEFAULT_FRIENDS,
        ) { error("friend snapshot should not hit network") }.single()
        val resolvedFailedFetch = resolver.resolve(
            notifications = listOf(plainWithoutSender),
            friends = emptyMap(),
        ) { throw IllegalStateException("profile unavailable") }.single()

        assertNull(resolvedKnown.boopImage)
        assertEquals("https://example.com/sender.png", resolvedKnown.imageUrl)
        assertNull(resolvedFailedFetch.boopImage)
    }

    @Test
    fun inventoryTemplateBoopResolvesOfficialEmojiPackImageAndCachesIt() = runTest {
        val requestedTemplateIds = mutableListOf<String>()
        var failOnTemplateFetch = false
        val imageResolver = BoopImageResolver(
            fetchUserInventoryItem = { _, _ -> null },
            fetchInventoryTemplate = { templateId ->
                if (failOnTemplateFetch) error("cached inventory template should not be fetched again")
                requestedTemplateIds += templateId
                InventoryTemplateData(
                    id = templateId,
                    name = "Sparkle Heart",
                    imageUrl = "https://assets.vrchat.com/inventory/sparkle_heart.png",
                )
            },
        )
        val resolver = BoopNotificationResolver(boopImageResolver = imageResolver)
        val first = NotificationItemData(
            notification(
                id = "not_inv_1",
                details = NotificationData.Data(
                    inventoryTemplateId = "invt_official_pack_heart",
                    inventoryItemId = "inv_instance_only",
                ),
            ),
        )
        val second = NotificationItemData(
            notification(
                id = "not_inv_2",
                details = NotificationData.Data(inventoryTemplateId = "invt_official_pack_heart"),
            ),
        )
        val instanceOnly = NotificationItemData(
            notification(
                id = "not_inv_instance_only",
                details = NotificationData.Data(inventoryItemId = "inv_instance_only"),
            ),
        )

        val firstPass = resolver.resolve(
            notifications = listOf(first, second, instanceOnly),
            friends = DEFAULT_FRIENDS,
        ) { error("friend snapshot should not hit network") }

        failOnTemplateFetch = true
        val secondPass = resolver.resolve(
            notifications = listOf(first),
            friends = DEFAULT_FRIENDS,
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
        var flakyAttempts = 0
        var missingAttempts = 0
        val imageResolver = BoopImageResolver(
            fetchUserInventoryItem = { _, _ -> null },
            fetchInventoryTemplate = { templateId ->
                when (templateId) {
                    "invt_flaky" -> {
                        flakyAttempts++
                        if (flakyAttempts == 1) {
                            throw IllegalStateException("temporary network error")
                        }
                        InventoryTemplateData(
                            id = templateId,
                            name = "Recovered",
                            imageUrl = "https://assets.vrchat.com/inventory/recovered.png",
                        )
                    }

                    "invt_missing" -> {
                        missingAttempts++
                        if (missingAttempts > 1) error("404 template should stay cached")
                        throw VRCApiException("Not Found", 404, "missing")
                    }

                    else -> null
                }
            },
        )
        val resolver = BoopNotificationResolver(boopImageResolver = imageResolver)
        val transientItem = NotificationItemData(
            notification(
                id = "not_inv_transient",
                details = NotificationData.Data(inventoryTemplateId = "invt_flaky"),
            ),
        )
        val missingItem = NotificationItemData(
            notification(
                id = "not_inv_missing",
                details = NotificationData.Data(inventoryTemplateId = "invt_missing"),
            ),
        )

        val firstPass = resolver.resolve(listOf(transientItem, missingItem), DEFAULT_FRIENDS) {
            error("friend snapshot should not hit network")
        }
        val secondPass = resolver.resolve(listOf(transientItem, missingItem), DEFAULT_FRIENDS) {
            error("friend snapshot should not hit network")
        }

        assertEquals(2, flakyAttempts)
        assertEquals(1, missingAttempts)
        assertNull(firstPass[0].boopImage)
        assertNull(firstPass[1].boopImage)
        assertEquals("https://assets.vrchat.com/inventory/recovered.png", secondPass[0].boopImage?.thumbnailUrl)
        assertNull(secondPass[1].boopImage)
    }

    @Test
    fun inventoryItemBoopResolvesViaUserInventoryEndpointFallsBackToTemplateAndClearsCache() = runTest {
        var itemFetchCount = 0
        var failOnItemFetch = false
        var afterClearPhase = false
        val imageResolver = BoopImageResolver(
            fetchUserInventoryItem = { userId, itemId ->
                if (failOnItemFetch) error("cached inventory item should not refetch")
                itemFetchCount++
                assertEquals("usr_sender", userId)
                if (afterClearPhase) {
                    InventoryItemData(
                        id = itemId,
                        imageUrl = "https://assets.vrchat.com/inventory/after_clear.png",
                    )
                } else {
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
        )
        val resolver = BoopNotificationResolver(boopImageResolver = imageResolver)
        val directMetaFileBoop = NotificationItemData(
            notification(
                id = "not_inv_item_file",
                details = NotificationData.Data(inventoryItemId = "inv_official_file"),
                imageUrl = "https://api.vrchat.cloud/api/1/image/file_old_sender_avatar/1/256",
            ),
        )
        val templateFallbackBoop = NotificationItemData(
            notification(
                id = "not_inv_item_tpl",
                details = NotificationData.Data(inventoryItemId = "inv_via_template"),
            ),
        )

        val resolved = resolver.resolve(
            notifications = listOf(directMetaFileBoop, templateFallbackBoop),
            friends = DEFAULT_FRIENDS,
        ) { error("friend snapshot should not hit network") }

        assertEquals(2, itemFetchCount)
        assertEquals("file_store_heart_123", resolved[0].boopImage?.fileId)
        assertEquals("Store Heart", resolved[0].boopImage?.label)
        assertEquals("https://assets.vrchat.com/inventory/store_wave.png", resolved[1].boopImage?.thumbnailUrl)

        failOnItemFetch = true
        resolver.resolve(listOf(directMetaFileBoop), DEFAULT_FRIENDS) {
            error("friend snapshot should not hit network")
        }

        resolver.clear()
        failOnItemFetch = false
        afterClearPhase = true
        val afterClear = resolver.resolve(listOf(directMetaFileBoop), DEFAULT_FRIENDS) {
            error("friend snapshot should not hit network")
        }

        assertEquals(3, itemFetchCount)
        assertEquals("https://assets.vrchat.com/inventory/after_clear.png", afterClear.single().boopImage?.thumbnailUrl)
    }

    @Test
    fun clearDuringInFlightResolvePreventsStaleCacheWriteAnd403IsCachedForSession() = runTest {
        val started = CompletableDeferred<Unit>()
        val releaseStale = CompletableDeferred<InventoryItemData>()
        var phase = 0
        var forbiddenAttempts = 0
        val imageResolver = BoopImageResolver(
            fetchUserInventoryItem = { _, _ ->
                if (phase == 0) {
                    started.complete(Unit)
                    releaseStale.await()
                } else {
                    forbiddenAttempts++
                    if (forbiddenAttempts > 1) error("403 should stay cached for the active session")
                    throw VRCApiException("Forbidden", 403, "private")
                }
            },
            fetchInventoryTemplate = { null },
        )
        val resolver = BoopNotificationResolver(boopImageResolver = imageResolver)
        val item = NotificationItemData(
            notification(
                id = "not_inv_race",
                details = NotificationData.Data(inventoryItemId = "inv_race_item"),
            ),
        )

        val staleJob = launch(start = CoroutineStart.UNDISPATCHED) {
            resolver.resolve(listOf(item), DEFAULT_FRIENDS) {
                error("friend snapshot should not hit network")
            }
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

        phase = 1
        val afterRaceFirst = resolver.resolve(listOf(item), DEFAULT_FRIENDS) {
            error("friend snapshot should not hit network")
        }
        val afterRaceSecond = resolver.resolve(listOf(item), DEFAULT_FRIENDS) {
            error("friend snapshot should not hit network")
        }

        assertEquals(1, forbiddenAttempts)
        assertNull(afterRaceFirst.single().boopImage)
        assertNull(afterRaceSecond.single().boopImage)
    }

    @Test
    fun inventoryTemplateFallsBackToAssetFileIdWhenDirectImageUrlMissing() {
        val template = InventoryTemplateData(
            id = "invt_official_emoji",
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

        val image = template.toBoopImageReference()

        assertEquals("file_party_cat_1234", image?.fileId)
        assertEquals(1, image?.fileVersion)
        assertEquals("Party Cat", image?.label)
    }

    @Test
    fun customFileBoopEmojiResolvesThreeSizesVersionFallbackAndFileExtension() {
        val versioned = NotificationItemData(
            notification(
                details = NotificationData.Data(
                    emojiId = "file_12345678-1234-1234-1234-1234567890ab",
                    emojiVersion = 3,
                ),
            ),
        )
        val fallbackVersion = NotificationItemData(
            notification(
                details = NotificationData.Data(
                    emojiId = "file_12345678-1234-1234-1234-1234567890ab",
                    emojiVersion = 0,
                ),
            ),
        )
        val animatedUrl = NotificationItemData(
            notification(
                details = NotificationData.Data(
                    emojiId = "https://assets.vrchat.com/emojis/party.webp?v=2",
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
        assertEquals(".png", versioned.boopImage?.inferredFileExtension)
        assertEquals(".webp", animatedUrl.boopImage?.inferredFileExtension)
        assertEquals(1, fallbackVersion.boopImage?.fileVersion)
        assertEquals(
            "https://api.vrchat.cloud/api/1/image/file_12345678-1234-1234-1234-1234567890ab/1/256",
            fallbackVersion.boopImage?.thumbnailUrl,
        )
    }

    @Test
    fun detailsAvatarImageUrlNonVrchatHostsAndUnsafeEmojiUrlsAreRejected() {
        val detailsImage = NotificationItemData(
            notification(
                details = NotificationData.Data(
                    imageUrl = "https://assets.vrchat.com/sender-avatar.png",
                ),
            ),
        )
        val insecureScheme = NotificationItemData(
            notification(
                details = NotificationData.Data(
                    emojiId = "http://assets.vrchat.com/boop/insecure.png",
                ),
                imageUrl = "javascript:alert(1)",
            ),
        )
        val loopbackHost = NotificationItemData(
            notification(
                details = NotificationData.Data(
                    emojiId = "https://127.0.0.1/secret.png",
                ),
            ),
        )
        val thirdPartyHost = NotificationItemData(
            notification(
                details = NotificationData.Data(
                    emojiId = "https://tracker.example.com/pixel.png",
                ),
            ),
        )
        val nonStandardPort = NotificationItemData(
            notification(
                details = NotificationData.Data(
                    emojiId = "https://assets.vrchat.com:8443/emoji.png",
                ),
            ),
        )
        val arbitraryCloudfront = NotificationItemData(
            notification(
                details = NotificationData.Data(
                    emojiId = "https://evil.cloudfront.net/emoji.png",
                ),
            ),
        )
        val cloudfrontSubdomain = NotificationItemData(
            notification(
                details = NotificationData.Data(
                    emojiId = "https://sub.d348imysud55la.cloudfront.net/emoji.png",
                ),
            ),
        )
        val officialCloudfront = NotificationItemData(
            notification(
                details = NotificationData.Data(
                    emojiId = "https://d348imysud55la.cloudfront.net/file_legacy/1/256",
                ),
            ),
        )

        assertNull(detailsImage.boopImage)
        assertNull(insecureScheme.boopImage)
        assertNull(loopbackHost.boopImage)
        assertNull(thirdPartyHost.boopImage)
        assertNull(nonStandardPort.boopImage)
        assertNull(arbitraryCloudfront.boopImage)
        assertNull(cloudfrontSubdomain.boopImage)
        assertEquals(
            "https://d348imysud55la.cloudfront.net/file_legacy/1/256",
            officialCloudfront.boopImage?.previewUrl,
        )
    }

    @Test
    fun multipleInventoryAndTemplateCandidatesSkipAvatarEchoAndPickNextValidImage() = runTest {
        val imageResolver = BoopImageResolver(
            fetchUserInventoryItem = { _, itemId ->
                when (itemId) {
                    "inv_avatar_echo" -> InventoryItemData(
                        id = itemId,
                        imageUrl = "https://api.vrchat.cloud/api/1/file/file_sender_avatar/1/file",
                    )

                    "inv_real_emoji" -> InventoryItemData(
                        id = itemId,
                        name = "Real Emoji",
                        imageUrl = "https://assets.vrchat.com/inventory/real_emoji.png",
                    )

                    else -> null
                }
            },
            fetchInventoryTemplate = { templateId ->
                when (templateId) {
                    "invt_avatar_echo" -> InventoryTemplateData(
                        id = templateId,
                        imageUrl = "https://api.vrchat.cloud/api/1/image/file_sender_icon/1/256",
                    )

                    "invt_real_tpl" -> InventoryTemplateData(
                        id = templateId,
                        name = "Template Emoji",
                        imageUrl = "https://assets.vrchat.com/inventory/tpl_emoji.png",
                    )

                    else -> null
                }
            },
        )
        val resolver = BoopNotificationResolver(boopImageResolver = imageResolver)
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
        val multiItemBoop = NotificationItemData(
            notification(
                id = "not_multi_item",
                details = NotificationData.Data(
                    inventoryItemId = "inv_avatar_echo",
                    emojiId = "inv_real_emoji",
                ),
            ),
        )
        val multiTemplateBoop = NotificationItemData(
            notification(
                id = "not_multi_tpl",
                details = NotificationData.Data(
                    inventoryTemplateId = "invt_avatar_echo",
                    emojiId = "invt_real_tpl",
                ),
            ),
        )

        val resolved = resolver.resolve(listOf(multiItemBoop, multiTemplateBoop), friends) {
            error("friend snapshot should not hit network")
        }

        assertEquals("https://assets.vrchat.com/inventory/real_emoji.png", resolved[0].boopImage?.thumbnailUrl)
        assertEquals("https://assets.vrchat.com/inventory/tpl_emoji.png", resolved[1].boopImage?.thumbnailUrl)
    }

    @Test
    fun clearDuringInventoryFetchAbortsBatchBeforeTemplateFallbackAndSyncSessionPreservesSameUser() = runTest {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<InventoryItemData>()
        var templateFetches = 0
        var itemFetches = 0
        var senderFetches = 0
        val imageResolver = BoopImageResolver(
            fetchUserInventoryItem = { _, itemId ->
                itemFetches++
                if (itemId == "inv_abort") {
                    started.complete(Unit)
                    release.await()
                } else {
                    InventoryItemData(
                        id = itemId,
                        imageUrl = "https://assets.vrchat.com/inventory/cached.png",
                    )
                }
            },
            fetchInventoryTemplate = {
                templateFetches++
                InventoryTemplateData(id = it, imageUrl = "https://assets.vrchat.com/inventory/should_not_fetch.png")
            },
        )
        val resolver = BoopNotificationResolver(boopImageResolver = imageResolver)
        val abortItem = NotificationItemData(
            notification(
                id = "not_abort",
                details = NotificationData.Data(inventoryItemId = "inv_abort"),
            ),
        )

        val staleJob = launch(start = CoroutineStart.UNDISPATCHED) {
            val result = resolver.resolve(listOf(abortItem), DEFAULT_FRIENDS) {
                error("friend snapshot should not hit network")
            }
            assertNull(result.single().boopImage)
        }
        started.await()
        resolver.clear()
        release.complete(InventoryItemData(id = "inv_abort", templateId = "invt_stale_fallback"))
        staleJob.join()
        assertEquals(0, templateFetches)

        resolver.syncSession("usr_account_a")
        val cachedBoop = NotificationItemData(
            notification(
                id = "not_same_user",
                details = NotificationData.Data(inventoryItemId = "inv_cached"),
            ),
        )
        val fetchSender: suspend (String) -> NotificationUserPresentation = {
            senderFetches++
            NotificationUserPresentation("https://example.com/sender.png", "Sender")
        }
        resolver.resolve(listOf(cachedBoop), friends = emptyMap(), fetchUser = fetchSender)
        // Same-account re-login keeps both caches warm.
        resolver.syncSession("usr_account_a")
        resolver.resolve(listOf(cachedBoop), friends = emptyMap(), fetchUser = fetchSender)
        assertEquals(1, senderFetches)
        assertEquals(2, itemFetches)

        // Switching to another account clears both caches.
        resolver.syncSession("usr_account_b")
        resolver.resolve(listOf(cachedBoop), friends = emptyMap(), fetchUser = fetchSender)
        assertEquals(2, senderFetches)
        assertEquals(3, itemFetches)
    }

    @Test
    fun animatedCustomFileBoopEnrichesSpriteGridSizeAndUpgradesResolutionWithCaching() = runTest {
        var animFetches = 0
        var missingFetches = 0
        val imageResolver = BoopImageResolver(
            fetchUserInventoryItem = { _, _ -> null },
            fetchInventoryTemplate = { null },
            fetchFileInfo = { fileId ->
                when (fileId) {
                    "file_anim_16" -> {
                        animFetches++
                        FileResponse(
                            id = fileId,
                            name = "Party",
                            ownerId = "usr_sender",
                            mimeType = "image/png",
                            extension = ".png",
                            versions = emptyList(),
                            tags = listOf("emoji", "emojianimated"),
                            frames = 16,
                        )
                    }

                    "file_missing_meta" -> {
                        missingFetches++
                        if (missingFetches > 1) error("404 file metadata should stay cached")
                        throw VRCApiException("Not Found", 404, "missing")
                    }

                    else -> null
                }
            },
        )
        val resolver = BoopNotificationResolver(boopImageResolver = imageResolver)
        val animatedBoop = NotificationItemData(
            notification(
                id = "not_anim",
                details = NotificationData.Data(emojiId = "file_anim_16", emojiVersion = 2),
            ),
        )
        val missingMetaBoop = NotificationItemData(
            notification(
                id = "not_missing_meta",
                details = NotificationData.Data(emojiId = "file_missing_meta", emojiVersion = 1),
            ),
        )

        val firstPass = resolver.resolve(listOf(animatedBoop, missingMetaBoop), DEFAULT_FRIENDS) {
            error("friend snapshot should not hit network")
        }
        val secondPass = resolver.resolve(listOf(animatedBoop, missingMetaBoop), DEFAULT_FRIENDS) {
            error("friend snapshot should not hit network")
        }

        assertEquals(1, animFetches)
        assertEquals(1, missingFetches)
        val enriched = firstPass[0].boopImage
        assertEquals(4, enriched?.spriteGridSize)
        assertEquals("https://api.vrchat.cloud/api/1/image/file_anim_16/2/1024", enriched?.thumbnailUrl)
        assertEquals("https://api.vrchat.cloud/api/1/image/file_anim_16/2/1024", enriched?.notificationPictureUrl)
        assertEquals(1, firstPass[1].boopImage?.spriteGridSize)
        assertEquals(firstPass[0].boopImage, secondPass[0].boopImage)
    }

    @Test
    fun customEmojiMatchingSenderAvatarIsFilteredWhileDistinctEmojiSurvives() = runTest {
        val resolver = BoopNotificationResolver()
        val distinctBoop = NotificationItemData(
            notification(
                id = "distinct",
                details = NotificationData.Data(emojiId = "file_boop_sticker", emojiVersion = 2),
            ),
        )
        val emojiAvatarEcho = NotificationItemData(
            notification(
                id = "emoji-avatar-echo",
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

        val resolved = resolver.resolve(listOf(distinctBoop, emojiAvatarEcho), friends) {
            error("friend snapshot should not hit network")
        }

        val resolvedDistinct = resolved.first { it.id == "distinct" }
        val resolvedEmojiEcho = resolved.first { it.id == "emoji-avatar-echo" }
        assertEquals("https://api.vrchat.cloud/api/1/image/file_sender_icon/1/256", resolvedDistinct.imageUrl)
        assertEquals("file_boop_sticker", resolvedDistinct.boopImage?.fileId)
        assertEquals(2, resolvedDistinct.boopImage?.fileVersion)
        assertNull(resolvedEmojiEcho.boopImage)
    }

    @Test
    fun nonBoopNotificationDoesNotResolveBoopEmojiOrImage() {
        val groupNotification = NotificationItemData(
            notification(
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

        val result = resolver.resolve(listOf(item), DEFAULT_FRIENDS) {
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

        val result = resolver.resolve(listOf(item), DEFAULT_FRIENDS) {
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
                ),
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
        link: String? = null,
        responses: List<ResponseData> = emptyList(),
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

    private companion object {
        val DEFAULT_FRIENDS = mapOf(
            "usr_sender" to NotificationUserPresentation(
                imageUrl = "https://example.com/sender.png",
                displayName = "Sender",
            ),
        )
    }
}
