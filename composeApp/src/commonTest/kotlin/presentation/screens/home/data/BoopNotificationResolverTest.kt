package io.github.vrcmteam.vrcm.presentation.screens.home.data

import io.github.vrcmteam.vrcm.network.api.inventory.data.InventoryTemplateAsset
import io.github.vrcmteam.vrcm.network.api.inventory.data.InventoryTemplateData
import io.github.vrcmteam.vrcm.network.api.inventory.data.InventoryTemplateMetadata
import io.github.vrcmteam.vrcm.network.api.notification.data.BoopImageReference
import io.github.vrcmteam.vrcm.network.api.notification.data.NotificationData
import io.github.vrcmteam.vrcm.network.api.notification.data.ResponseData
import io.github.vrcmteam.vrcm.network.api.notification.data.resolveDefaultBoopEmoji
import kotlinx.coroutines.CancellationException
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
                details = NotificationData.Data(inventoryItemId = "inv_official_pack_heart"),
            ),
        )
        val second = NotificationItemData(
            notification(
                id = "not_inv_2",
                link = null,
                responses = emptyList(),
                details = NotificationData.Data(inventoryItemId = "inv_official_pack_heart"),
            ),
        )
        val friends = mapOf(
            "usr_sender" to NotificationUserPresentation(
                imageUrl = "https://example.com/sender.png",
                displayName = "Sender",
            ),
        )
        var templateFetches = 0

        val firstPass = resolver.resolve(
            notifications = listOf(first, second),
            friends = friends,
            fetchInventoryTemplate = { templateId ->
                templateFetches++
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

        assertEquals(1, templateFetches)
        assertEquals(
            BoopImageReference(
                thumbnailUrl = "https://assets.vrchat.com/inventory/sparkle_heart.png",
                previewUrl = "https://assets.vrchat.com/inventory/sparkle_heart.png",
                label = "Sparkle Heart",
            ),
            firstPass.first().boopImage,
        )
        assertEquals(firstPass.first().boopImage, firstPass.last().boopImage)
        assertEquals(firstPass.first().boopImage, secondPass.single().boopImage)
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
    fun defaultBoopEmojiResolvesKnownAndUnknownOfficialSlugs() {
        val blushing = resolveDefaultBoopEmoji("default_blushing")
        val future = resolveDefaultBoopEmoji("default_summer_wave")

        assertEquals("😊", blushing?.glyph)
        assertEquals("Blushing", blushing?.fallbackTitle)
        assertEquals("✦", future?.glyph)
        assertEquals("Summer Wave", future?.fallbackTitle)
        assertNull(resolveDefaultBoopEmoji("file_12345678-1234-1234-1234-1234567890ab"))
    }

    @Test
    fun customFileBoopEmojiResolvesThumbnailAndPreviewWithVersionFallback() {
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
                fileId = "file_12345678-1234-1234-1234-1234567890ab",
                fileVersion = 3,
                isFromTopLevelImageUrl = false,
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
    fun metadataBoopImageSupportsHttpsCdnAndRejectsUnsafeUrls() {
        val cdn = NotificationItemData(
            notification(
                link = null,
                responses = emptyList(),
                details = NotificationData.Data(
                    imageUrl = "https://cdn.example.com/boop/custom.png",
                ),
            ),
        )
        val unsafe = NotificationItemData(
            notification(
                link = null,
                responses = emptyList(),
                details = NotificationData.Data(
                    imageUrl = "http://cdn.example.com/boop/insecure.png",
                ),
                imageUrl = "javascript:alert(1)",
            ),
        )

        assertEquals(
            BoopImageReference(
                thumbnailUrl = "https://cdn.example.com/boop/custom.png",
                previewUrl = "https://cdn.example.com/boop/custom.png",
                fileId = null,
                fileVersion = null,
                isFromTopLevelImageUrl = false,
            ),
            cdn.boopImage,
        )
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

        val resolved = resolver.resolve(listOf(distinctBoop, avatarEchoBoop), friends) {
            error("friend snapshot should not hit network")
        }

        val resolvedDistinct = resolved.first { it.id == "distinct" }
        val resolvedEcho = resolved.first { it.id == "avatar-echo" }
        assertEquals("https://api.vrchat.cloud/api/1/image/file_sender_icon/1/256", resolvedDistinct.imageUrl)
        assertEquals("file_boop_sticker", resolvedDistinct.boopImage?.fileId)
        assertEquals(2, resolvedDistinct.boopImage?.fileVersion)
        assertEquals("https://api.vrchat.cloud/api/1/image/file_sender_icon/1/256", resolvedEcho.imageUrl)
        assertNull(resolvedEcho.boopImage)
    }

    @Test
    fun nonBoopNotificationDoesNotResolveBoopImage() {
        val groupNotification = NotificationItemData(
            notification(
                link = null,
                responses = emptyList(),
                type = "group.announcement",
                imageUrl = "https://api.vrchat.cloud/api/1/image/file_group_icon/1/256",
            ),
        )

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
