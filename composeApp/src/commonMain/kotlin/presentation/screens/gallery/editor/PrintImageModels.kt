package io.github.vrcmteam.vrcm.presentation.screens.gallery.editor

import androidx.compose.ui.graphics.ImageBitmap

data class ImageSize(
    val width: Int,
    val height: Int,
)

data class DecodeRequest(
    val maxDimension: Int,
    val maxPixels: Long,
)

data class CropTransform(
    val centerOffsetX: Float = 0f,
    val centerOffsetY: Float = 0f,
    val zoom: Float = 1f,
    val quarterTurns: Int = 0,
    val flipHorizontal: Boolean = false,
    val flipVertical: Boolean = false,
)

data class CropRenderRequest(
    val originalSize: ImageSize,
    val transform: CropTransform,
    val outputSize: ImageSize,
)

data class AffinePoint(
    val x: Double,
    val y: Double,
)

data class AffineTransform(
    val scaleX: Double,
    val skewX: Double,
    val translateX: Double,
    val skewY: Double,
    val scaleY: Double,
    val translateY: Double,
) {
    fun map(x: Double, y: Double): AffinePoint = AffinePoint(
        x = scaleX * x + skewX * y + translateX,
        y = skewY * x + scaleY * y + translateY,
    )
}

data class PixelRect(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top
}

data class CropRenderPlan(
    val sourceToOutput: AffineTransform,
    val visibleSourceBounds: PixelRect,
    val outputSize: ImageSize,
)

data class RenderGeometry(
    val imageWidth: Float,
    val imageHeight: Float,
    val translationX: Float,
    val translationY: Float,
    val rotationDegrees: Float,
    val scaleXSign: Float,
    val scaleYSign: Float,
)

data class SelectedImage(
    val fileName: String,
    val bytes: ByteArray,
)

data class DecodedImage(
    val bitmap: ImageBitmap,
    val originalSize: ImageSize,
)

data class PreparedImage(
    val preview: ImageBitmap,
    val originalSize: ImageSize,
)

/** Source bytes and preview that use the same editable pixel coordinate space. */
data class PreparedImageSource(
    val source: SelectedImage,
    val prepared: PreparedImage,
)

/** Original Print image plus an optional border-cropped editing source. */
data class PreparedPrintImageSources(
    val original: PreparedImageSource,
    val cropped: PreparedImageSource?,
)

/** Controls whether transparent pixels are preserved or composited onto white. */
enum class CanvasBackground {
    Transparent,
    White,
}

data class PrintCanvasSpec(
    val canvasWidth: Int = 2_048,
    val canvasHeight: Int = 1_440,
    val contentWidth: Int = 1_920,
    val contentHeight: Int = 1_080,
    val contentOffsetX: Int = 64,
    val contentOffsetY: Int = 69,
)

internal val AvatarCoverCanvasSpec = PrintCanvasSpec(
    canvasWidth = 1_920,
    canvasHeight = 1_080,
    contentWidth = 1_920,
    contentHeight = 1_080,
    contentOffsetX = 0,
    contentOffsetY = 0,
)

internal val GalleryCanvasSpec = PrintCanvasSpec(
    canvasWidth = 2_048,
    canvasHeight = 1_536,
    contentWidth = 2_048,
    contentHeight = 1_536,
    contentOffsetX = 0,
    contentOffsetY = 0,
)

internal val SquareCanvasSpec = PrintCanvasSpec(
    canvasWidth = 1_024,
    canvasHeight = 1_024,
    contentWidth = 1_024,
    contentHeight = 1_024,
    contentOffsetX = 0,
    contentOffsetY = 0,
)

internal val PrintCanvasSpec.aspectRatio: Float
    get() = canvasWidth.toFloat() / canvasHeight

object PrintImageLimits {
    private const val ARGB_BYTES_PER_PIXEL = 4L
    private const val MAX_SIMULTANEOUS_RENDER_RASTERS = 2L

    const val MAX_FILE_BYTES: Long = 50L * 1024 * 1024
    const val MAX_PIXELS: Long = 100_000_000L
    const val MAX_INTERMEDIATE_DECODE_PIXELS: Long = 16_000_000L
    const val MAX_PREVIEW_RASTER_BYTES: Long = 8L * 1024 * 1024
    const val MAX_PREVIEW_PIXELS: Long = MAX_PREVIEW_RASTER_BYTES / ARGB_BYTES_PER_PIXEL

    /**
     * Crop rendering can temporarily retain a decoded region and the final ARGB raster together.
     * Keep that two-raster working set within 32 MiB; full-canvas outputs are composited in place.
     */
    const val MAX_EDITED_RENDER_WORKING_BYTES: Long = 32L * 1024 * 1024
    const val MAX_EDITED_OUTPUT_PIXELS: Long =
        MAX_EDITED_RENDER_WORKING_BYTES /
                (MAX_SIMULTANEOUS_RENDER_RASTERS * ARGB_BYTES_PER_PIXEL)

    /** Bounds both the encoder's accumulation buffer and the returned PNG before submission. */
    const val MAX_ENCODED_OUTPUT_BYTES: Int = 16 * 1024 * 1024

    /** Matches the upload limit enforced by VRCX for `/file/image` gallery uploads. */
    const val MAX_GALLERY_ENCODED_OUTPUT_BYTES: Int = 10_000_000
}

sealed class PrintImageFailure(
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause) {
    data object FileTooLarge : PrintImageFailure("Selected image exceeds 50 MiB")
    data object ImageDimensionsTooLarge : PrintImageFailure("Selected image exceeds 100 megapixels")
    data object EncodedOutputTooLarge : PrintImageFailure(
        "Encoded image exceeds the safe output size",
    )
    data object DesktopRegionDecodeUnavailable : PrintImageFailure(
        "Desktop cannot safely region-decode this large image format",
    )
    class WindowsHeifCodecUnavailable(cause: Throwable) :
        PrintImageFailure("The Windows HEIF decoder or HEVC codec is unavailable", cause)

    class UnsupportedFormat(cause: Throwable? = null) :
        PrintImageFailure("Unsupported image format", cause)

    class DecodeFailed(cause: Throwable) : PrintImageFailure("Image decode failed", cause)
    class RenderFailed(cause: Throwable) : PrintImageFailure("Image render failed", cause)
    class EncodeFailed(cause: Throwable? = null) : PrintImageFailure("PNG encode failed", cause)
}
