package io.github.vrcmteam.vrcm.presentation.screens.gallery.editor

import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Platform
import com.sun.jna.Pointer
import com.sun.jna.platform.win32.COM.Unknown
import com.sun.jna.platform.win32.Guid.GUID
import com.sun.jna.platform.win32.Ole32
import com.sun.jna.platform.win32.WTypes
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.PointerByReference
import com.sun.jna.win32.StdCallLibrary
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.ImageInfo

/** Decodes HEIF through Windows Imaging Component when the system codec is installed. */
internal object WindowsHeifDecoder {
    private val heifBrands = setOf(
        "heic", "heix", "hevc", "hevx", "heim", "heis", "hevm", "hevs", "mif1", "msf1",
    )
    private val streams by lazy { Native.load("shlwapi", MemoryStreams::class.java) }

    fun accepts(bytes: ByteArray): Boolean =
        Platform.isWindows() && bytes.size >= 16 &&
            bytes.decodeToString(4, 8) == "ftyp" && bytes.decodeToString(8, 12) in heifBrands

    fun <T> withBitmap(
        bytes: ByteArray,
        validateSize: (ImageSize) -> Unit = {},
        render: (Bitmap, ImageSize) -> T,
    ): T {
        val ole = Ole32.INSTANCE
        val initialized = ole.CoInitializeEx(null, Ole32.COINIT_MULTITHREADED).toInt()
        // A caller with a different COM apartment has already initialized this thread.
        if (initialized != RPC_E_CHANGED_MODE) checkWicResult(initialized, "CoInitializeEx")
        try {
            val factoryRef = PointerByReference()
            checkWicResult(
                ole.CoCreateInstance(
                    GUID(WIC_IMAGING_FACTORY),
                    null,
                    WTypes.CLSCTX_INPROC_SERVER,
                    GUID(IWIC_IMAGING_FACTORY),
                    factoryRef,
                ).toInt(),
                "CoCreateInstance(IWICImagingFactory)",
            )
            ComReference(factoryRef.value).use { factory ->
                val stream = checkNotNull(streams.SHCreateMemStream(bytes, bytes.size))
                ComReference(stream).use {
                    factory.open(
                        7, "IWICImagingFactory.CreateDecoder", GUID(WIC_HEIF_CONTAINER), null,
                    ).use { decoder ->
                        decoder.call(4, "IWICBitmapDecoder.Initialize", stream, 0)
                        decoder.open(13, "IWICBitmapDecoder.GetFrame", 0).use { frame ->
                            val width = IntByReference()
                            val height = IntByReference()
                            frame.call(3, "IWICBitmapSource.GetSize", width, height)
                            val size = ImageSize(width.value, height.value)
                            if (size.width <= 0 || size.height <= 0) {
                                throw PrintImageFailure.UnsupportedFormat()
                            }
                            if (size.width.toLong() * size.height > PrintImageLimits.MAX_PIXELS) {
                                throw PrintImageFailure.ImageDimensionsTooLarge
                            }
                            ensureDesktopRasterCapability(EncodedImageFormat.HEIF, size)
                            validateSize(size)

                            factory.open(10, "IWICImagingFactory.CreateFormatConverter").use { converter ->
                                converter.call(
                                    8, "IWICFormatConverter.Initialize",
                                    frame.pointer, GUID(WIC_PBGRA), 0, null, 0.0, 0,
                                )
                                return renderBitmap(converter, size, render)
                            }
                        }
                    }
                }
            }
        } finally {
            if (initialized >= 0) ole.CoUninitialize()
        }
    }

    private fun <T> renderBitmap(
        converter: ComReference,
        size: ImageSize,
        render: (Bitmap, ImageSize) -> T,
    ): T {
        val stride = size.width * 4
        val byteCount = stride * size.height
        val pixels = Memory(byteCount.toLong()).use { buffer ->
            converter.call(7, "IWICBitmapSource.CopyPixels", null, stride, byteCount, buffer)
            buffer.getByteArray(0, byteCount)
        }
        return Bitmap().use { bitmap ->
            val info = ImageInfo(size.width, size.height, ColorType.BGRA_8888, ColorAlphaType.PREMUL)
            check(bitmap.installPixels(info, pixels, stride)) { "Unable to install WIC pixels" }
            bitmap.setImmutable()
            render(bitmap, size)
        }
    }

    private interface MemoryStreams : StdCallLibrary {
        fun SHCreateMemStream(bytes: ByteArray, size: Int): Pointer?
    }

    private class ComReference(address: Pointer) : Unknown(address), AutoCloseable {
        fun call(slot: Int, method: String, vararg args: Any?) {
            checkWicResult(_invokeNativeInt(slot, arrayOf(pointer, *args)), method)
        }

        fun open(slot: Int, method: String, vararg args: Any?): ComReference {
            val result = PointerByReference()
            call(slot, method, *args, result)
            return ComReference(result.value)
        }

        override fun close() {
            Release()
        }
    }

    private fun checkWicResult(result: Int, method: String) {
        if (result >= 0) return
        val cause = IllegalStateException("$method failed (HRESULT 0x${result.toUInt().toString(16)})")
        when (result) {
            WINCODEC_ERR_COMPONENTNOTFOUND,
            WINCODEC_ERR_COMPONENTINITIALIZEFAILURE,
            MF_E_TOPO_CODEC_NOT_FOUND -> throw PrintImageFailure.WindowsHeifCodecUnavailable(cause)
            else -> throw cause
        }
    }

    private const val WIC_IMAGING_FACTORY = "{cacaf262-9370-4615-a13b-9f5539da4c0a}"
    private const val IWIC_IMAGING_FACTORY = "{ec5ec8a9-c395-4314-9c77-54d7a935ff70}"
    private const val WIC_HEIF_CONTAINER = "{e1e62521-6787-405b-a339-500715b5763f}"
    private const val WIC_PBGRA = "{6fddc324-4e03-4bfe-b185-3d77768dc910}"
    private val RPC_E_CHANGED_MODE = 0x80010106.toInt()
    private val WINCODEC_ERR_COMPONENTNOTFOUND = 0x88982F50.toInt()
    private val WINCODEC_ERR_COMPONENTINITIALIZEFAILURE = 0x88982F8B.toInt()
    private val MF_E_TOPO_CODEC_NOT_FOUND = 0xC00D5212.toInt()
}
