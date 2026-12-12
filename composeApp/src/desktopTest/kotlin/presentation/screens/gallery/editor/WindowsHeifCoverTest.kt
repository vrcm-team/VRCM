package io.github.vrcmteam.vrcm.presentation.screens.gallery.editor

import androidx.compose.ui.graphics.asSkiaBitmap
import com.sun.jna.Platform
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeNoException
import org.junit.Assume.assumeTrue
import java.awt.Color
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class WindowsHeifCoverTest {
    @Test
    fun windowsHeicCanBePreviewedAndCroppedToCoverPng() = runBlocking {
        assumeTrue(Platform.isWindows())
        // The HEIF rotation property turns the red and blue halves into top and bottom bands.
        val source = SelectedImage(
            fileName = "color-band.heic",
            bytes = requireNotNull(javaClass.getResourceAsStream("/gallery/color-band.heic"))
                .use { it.readBytes() },
        )
        val processor = DefaultPrintImageProcessor(
            codec = DesktopPlatformImageCodec(),
            spec = AvatarCoverCanvasSpec,
        )
        val preparation = processor.prepare(source)
        val failure = preparation.exceptionOrNull()
        if (failure is PrintImageFailure.WindowsHeifCodecUnavailable) assumeNoException(failure)
        val prepared = preparation.getOrThrow()
        try {
            assertEquals(ImageSize(96, 160), prepared.originalSize)
            val png = processor.render(
                source = source,
                originalSize = prepared.originalSize,
                transform = CropTransform(zoom = 1.5f),
            ).getOrThrow()
            val output = ImageIO.read(png.inputStream())
            assertEquals(1_920, output.width)
            assertEquals(1_080, output.height)
            val top = Color(output.getRGB(960, 270))
            val bottom = Color(output.getRGB(960, 810))
            assertTrue(top.red > top.blue && bottom.blue > bottom.red)
        } finally {
            prepared.preview.asSkiaBitmap().close()
        }
    }
}
