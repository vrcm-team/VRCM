package io.github.vrcmteam.vrcm.presentation.screens.gallery

import android.content.Intent
import android.provider.MediaStore
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.contract.ActivityResultContract
import androidx.core.app.ActivityOptionsCompat
import io.github.vinceglb.filekit.FileKit
import io.github.vinceglb.filekit.dialogs.init
import io.github.vinceglb.filekit.dialogs.openFilePicker
import io.github.vinceglb.filekit.manualFileKitCoreInitialization
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

@RunWith(RobolectricTestRunner::class)
class GalleryImagePickerTypeAndroidTest {
    @Test
    @Config(sdk = [33])
    fun android13PlusUsesNativePhotoPickerInsteadOfDocumentManager() = runBlocking {
        val intent = launchGalleryImagePickerIntent()

        assertEquals(MediaStore.ACTION_PICK_IMAGES, intent.action)
        assertEquals("image/*", intent.type)
    }

    @Test
    @Config(sdk = [28])
    fun preAndroid13WithoutPhotoPickerFallsBackToImageDocumentPicker() = runBlocking {
        val intent = launchGalleryImagePickerIntent()

        assertEquals(Intent.ACTION_OPEN_DOCUMENT, intent.action)
        assertEquals("image/*", intent.type)
    }

    private suspend fun launchGalleryImagePickerIntent(): Intent {
        val context = RuntimeEnvironment.getApplication()
        FileKit.manualFileKitCoreInitialization(context)
        var launchedIntent: Intent? = null
        val registry = object : ActivityResultRegistry() {
            override fun <I : Any?, O : Any?> onLaunch(
                requestCode: Int,
                contract: ActivityResultContract<I, O>,
                input: I,
                options: ActivityOptionsCompat?,
            ) {
                launchedIntent = contract.createIntent(context, input)
                dispatchResult(requestCode, null)
            }
        }
        FileKit.init(registry)

        FileKit.openFilePicker(
            type = galleryImagePickerType(listOf("jpg", "jpeg", "png", "webp")),
        )

        return assertNotNull(launchedIntent)
    }
}
