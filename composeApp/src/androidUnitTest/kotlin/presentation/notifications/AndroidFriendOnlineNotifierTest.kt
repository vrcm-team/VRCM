package io.github.vrcmteam.vrcm.presentation.notifications

import android.app.Notification
import android.app.NotificationManager
import android.graphics.Bitmap
import coil3.ImageLoader
import coil3.asImage
import coil3.request.Disposable
import coil3.request.ImageRequest
import coil3.request.ImageResult
import com.russhwolf.settings.SharedPreferencesSettings
import io.github.vrcmteam.vrcm.presentation.settings.SettingsModel
import io.github.vrcmteam.vrcm.presentation.settings.theme.ThemeColor
import io.github.vrcmteam.vrcm.storage.SettingsDao
import kotlinx.coroutines.CompletableDeferred
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [24])
class AndroidFriendOnlineNotifierTest {
    private val context = RuntimeEnvironment.getApplication()
    private val preferences = SharedPreferencesSettings.Factory(context).create("notifications-test")
    private val settingsModel = SettingsModel(SettingsDao(preferences), listOf(ThemeColor.Default))
    private val notificationManager = context.getSystemService(NotificationManager::class.java)
    private val imageLoader = RecordingImageLoader(ImageLoader.Builder(context).build())
    private val notifier = AndroidFriendOnlineNotifier(context, imageLoader, SettingsDao(preferences))

    @After
    fun tearDown() {
        imageLoader.shutdown()
    }

    @Test
    fun compatibilityModeSkipsTheAvatarForNewNotifications() {
        settingsModel.saveSettings(settingsModel.settingsVo.copy(notificationCompatibilityModeEnabled = true))

        notifier.notifyFriendRequest("fr_request", "Friend", AVATAR_URL)

        assertTrue(imageLoader.requests.isEmpty())
        assertSystemTimestampWithoutAvatar(onlyNotification())
    }

    @Test
    fun enablingCompatibilityModeWhileAnAvatarLoadsKeepsTheSystemTimestamp() {
        notifier.notifyOffline("usr_friend", "Friend", AVATAR_URL)
        val loadingAvatar = imageLoader.requests.single()
        settingsModel.saveSettings(settingsModel.settingsVo.copy(notificationCompatibilityModeEnabled = true))
        loadingAvatar.completeWithAvatar()

        assertSystemTimestampWithoutAvatar(onlyNotification())

        settingsModel.saveSettings(settingsModel.settingsVo.copy(notificationCompatibilityModeEnabled = false))
        notifier.notifyOffline("usr_friend", "Friend", AVATAR_URL)
        imageLoader.requests.last().completeWithAvatar()

        val notification = onlyNotification()
        assertNotNull(notification.getLargeIcon())
        assertFalse(notification.extras.getBoolean(Notification.EXTRA_SHOW_WHEN))
        assertNotNull(notification.extras.getCharSequence(Notification.EXTRA_SUB_TEXT))
    }

    @Test
    fun boopWithCustomImageAttachesBigPictureAlongsideAvatar() {
        notifier.notifyBoop(
            notificationId = "not_boop_img",
            displayName = "Friend",
            emojiId = "file_12345678-1234-1234-1234-1234567890ab",
            iconUrl = AVATAR_URL,
            boopImageUrl = BOOP_IMAGE_URL,
        )

        assertEquals(2, imageLoader.requests.size)
        assertEquals(0, onlyNotification().flags and Notification.FLAG_ONLY_ALERT_ONCE)
        imageLoader.requests[1].completeWithAvatar()
        val afterPicture = onlyNotification()
        @Suppress("DEPRECATION")
        assertNotNull(afterPicture.extras.get(Notification.EXTRA_PICTURE))
        assertEquals(Notification.FLAG_ONLY_ALERT_ONCE, afterPicture.flags and Notification.FLAG_ONLY_ALERT_ONCE)

        imageLoader.requests[0].completeWithAvatar()
        val finalNotification = onlyNotification()
        assertNotNull(finalNotification.getLargeIcon())
        @Suppress("DEPRECATION")
        assertNotNull(finalNotification.extras.get(Notification.EXTRA_PICTURE))
        assertEquals(Notification.FLAG_ONLY_ALERT_ONCE, finalNotification.flags and Notification.FLAG_ONLY_ALERT_ONCE)
        assertEquals("✦", finalNotification.extras.getCharSequence(Notification.EXTRA_SUMMARY_TEXT)?.toString())
    }

    @Test
    fun compatibilityModeSkipsBoopCustomImage() {
        settingsModel.saveSettings(settingsModel.settingsVo.copy(notificationCompatibilityModeEnabled = true))

        notifier.notifyBoop(
            notificationId = "not_boop_compat",
            displayName = "Friend",
            emojiId = "file_12345678-1234-1234-1234-1234567890ab",
            iconUrl = AVATAR_URL,
            boopImageUrl = BOOP_IMAGE_URL,
        )

        assertTrue(imageLoader.requests.isEmpty())
        @Suppress("DEPRECATION")
        assertNull(onlyNotification().extras.get(Notification.EXTRA_PICTURE))
    }

    @Test
    fun silentBoopPictureUpdatePreservesInitialAlertAndAttachesImageWithoutPlaceholderFlash() {
        notifier.notifyBoop(
            notificationId = "not_boop_async",
            displayName = "Friend",
            emojiId = "default_heart",
            iconUrl = null,
            boopImageUrl = null,
            onlyAlertOnce = false,
        )
        val initial = onlyNotification()
        assertEquals(0, initial.flags and Notification.FLAG_ONLY_ALERT_ONCE)
        assertTrue(imageLoader.requests.isEmpty())

        notifier.notifyBoop(
            notificationId = "not_boop_async",
            displayName = "Friend",
            emojiId = "default_heart",
            iconUrl = AVATAR_URL,
            boopImageUrl = BOOP_IMAGE_URL,
            onlyAlertOnce = true,
        )
        // Before async images complete, the existing notification is not overwritten with a blank placeholder.
        assertEquals(2, imageLoader.requests.size)

        // Complete bigPicture BEFORE avatar: silent update must wait until all images settle
        // so the notification never flashes a missing avatar in between.
        imageLoader.requests[1].completeWithAvatar()
        @Suppress("DEPRECATION")
        assertNull(onlyNotification().extras.get(Notification.EXTRA_PICTURE))

        imageLoader.requests[0].completeWithAvatar()
        val enriched = onlyNotification()
        assertNotNull(enriched.getLargeIcon())
        @Suppress("DEPRECATION")
        assertNotNull(enriched.extras.get(Notification.EXTRA_PICTURE))
        assertEquals(Notification.FLAG_ONLY_ALERT_ONCE, enriched.flags and Notification.FLAG_ONLY_ALERT_ONCE)
        assertEquals(initial.`when`, enriched.`when`)
    }

    @Test
    fun silentBoopPictureUpdateReusesLoadedAvatarAndKeepsItWhenPictureFailsOrSucceeds() {
        notifier.notifyBoop(
            notificationId = "not_boop_reuse",
            displayName = "Friend",
            emojiId = "inv_emoji",
            iconUrl = AVATAR_URL,
            boopImageUrl = null,
            onlyAlertOnce = false,
        )
        assertEquals(1, imageLoader.requests.size)
        imageLoader.requests[0].completeWithAvatar()
        val withAvatar = onlyNotification()
        assertNotNull(withAvatar.getLargeIcon())

        // Secondary silent update with the same avatar URL must reuse the loaded bitmap and only fetch the picture.
        notifier.notifyBoop(
            notificationId = "not_boop_reuse",
            displayName = "Friend",
            emojiId = "inv_emoji",
            iconUrl = AVATAR_URL,
            boopImageUrl = BOOP_IMAGE_URL,
            onlyAlertOnce = true,
        )
        assertEquals(2, imageLoader.requests.size)
        imageLoader.requests[1].failLoad()
        val afterPictureFailure = onlyNotification()
        assertNotNull(afterPictureFailure.getLargeIcon())
        @Suppress("DEPRECATION")
        assertNull(afterPictureFailure.extras.get(Notification.EXTRA_PICTURE))

        notifier.notifyBoop(
            notificationId = "not_boop_reuse",
            displayName = "Friend",
            emojiId = "inv_emoji",
            iconUrl = AVATAR_URL,
            boopImageUrl = BOOP_IMAGE_URL,
            onlyAlertOnce = true,
        )
        assertEquals(3, imageLoader.requests.size)
        imageLoader.requests[2].completeWithAvatar()
        val finalNotification = onlyNotification()
        assertNotNull(finalNotification.getLargeIcon())
        @Suppress("DEPRECATION")
        assertNotNull(finalNotification.extras.get(Notification.EXTRA_PICTURE))
        assertEquals(withAvatar.`when`, finalNotification.`when`)
    }

    @Test
    fun silentBoopUpdateStillPublishesPictureWhenAvatarRequestIsCancelled() {
        notifier.notifyBoop(
            notificationId = "not_boop_cancel",
            displayName = "Friend",
            emojiId = "default_heart",
            iconUrl = null,
            boopImageUrl = null,
            onlyAlertOnce = false,
        )
        notifier.notifyBoop(
            notificationId = "not_boop_cancel",
            displayName = "Friend",
            emojiId = "default_heart",
            iconUrl = AVATAR_URL,
            boopImageUrl = BOOP_IMAGE_URL,
            onlyAlertOnce = true,
        )
        assertEquals(2, imageLoader.requests.size)

        imageLoader.requests[1].completeWithAvatar()
        @Suppress("DEPRECATION")
        assertNull(onlyNotification().extras.get(Notification.EXTRA_PICTURE))

        imageLoader.requests[0].cancelLoad()
        @Suppress("DEPRECATION")
        assertNotNull(onlyNotification().extras.get(Notification.EXTRA_PICTURE))
    }

    @Test
    fun boopSpriteSheetNotificationCropsTopLeftFirstFrame() {
        notifier.notifyBoop(
            notificationId = "not_boop_sprite",
            displayName = "Friend",
            emojiId = "file_anim_16",
            iconUrl = null,
            boopImageUrl = BOOP_IMAGE_URL,
            boopSpriteGridSize = 4,
            onlyAlertOnce = false,
        )
        assertEquals(1, imageLoader.requests.size)

        val spriteSheet = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888).apply {
            setPixel(1, 1, 0xFFFF0000.toInt())
            setPixel(12, 12, 0xFF00FF00.toInt())
        }
        requireNotNull(imageLoader.requests.single().target).onSuccess(spriteSheet.asImage())

        @Suppress("DEPRECATION")
        val cropped = onlyNotification().extras.get(Notification.EXTRA_PICTURE) as? Bitmap
        assertNotNull(cropped)
        assertEquals(4, cropped.width)
        assertEquals(4, cropped.height)
        assertEquals(0xFFFF0000.toInt(), cropped.getPixel(1, 1))
    }

    private fun onlyNotification(): Notification = notificationManager.activeNotifications.single().notification

    private fun assertSystemTimestampWithoutAvatar(notification: Notification) {
        assertNull(notification.getLargeIcon())
        assertTrue(notification.extras.getBoolean(Notification.EXTRA_SHOW_WHEN))
        assertNull(notification.extras.getCharSequence(Notification.EXTRA_SUB_TEXT))
    }

    private fun ImageRequest.completeWithAvatar() {
        requireNotNull(target).onSuccess(Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888).asImage())
    }

    private fun ImageRequest.failLoad() {
        requireNotNull(target).onError(null)
    }

    private fun ImageRequest.cancelLoad() {
        requireNotNull(listener).onCancel(this)
    }

    private class RecordingImageLoader(delegate: ImageLoader) : ImageLoader by delegate {
        val requests = mutableListOf<ImageRequest>()

        override fun enqueue(request: ImageRequest): Disposable {
            requests += request
            return object : Disposable {
                override val job = CompletableDeferred<ImageResult>().apply { cancel() }
                override val isDisposed: Boolean
                    get() = job.isCancelled

                override fun dispose() {
                    job.cancel()
                }
            }
        }
    }

    private companion object {
        const val AVATAR_URL = "https://example.com/avatar.png"
        const val BOOP_IMAGE_URL = "https://api.vrchat.cloud/api/1/image/file_12345678-1234-1234-1234-1234567890ab/1/512"
    }
}
