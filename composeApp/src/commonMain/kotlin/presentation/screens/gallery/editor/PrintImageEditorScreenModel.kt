package io.github.vrcmteam.vrcm.presentation.screens.gallery.editor

import androidx.compose.ui.graphics.ImageBitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.vrcmteam.vrcm.network.api.files.data.EmojiAnimationStyle
import io.github.vrcmteam.vrcm.network.api.files.data.EmojiLoopStyle
import io.github.vrcmteam.vrcm.network.api.files.data.EmojiSpriteSpec
import io.github.vrcmteam.vrcm.network.api.files.data.EmojiUploadOptions
import io.github.vrcmteam.vrcm.network.api.files.data.FileTagType
import io.github.vrcmteam.vrcm.network.api.files.data.parseEmojiUploadOptionsFromFileName
import io.github.vrcmteam.vrcm.service.toPrintUploadFailure
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.coroutines.CoroutineContext
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

enum class EditorPhase {
    Ready,
    Processing,
    Uploading,
    Refreshing,
}

private enum class UploadStage {
    Processing,
    Uploading,
}

sealed interface EditorError {
    data class Processing(val failure: PrintImageFailure) : EditorError
    data class Submission(val failure: Throwable) : EditorError
}

sealed interface EditorEvent {
    data class Submitted(val submission: ImageEditorSubmission) : EditorEvent
}

data class PrintImageEditorState(
    val prepared: PreparedImage,
    val transform: CropTransform = CropTransform(),
    val canCropDownloadedPrintBorder: Boolean = false,
    val cropDownloadedPrintBorder: Boolean = false,
    val fillWhiteBorder: Boolean = true,
    val emojiOptions: EmojiUploadOptions? = null,
    val phase: EditorPhase = EditorPhase.Ready,
    val submissionProgress: ImageEditorSubmissionProgress? = null,
    val error: EditorError? = null,
) {
    val isBusy: Boolean get() = phase != EditorPhase.Ready
    val isAnimatedEmojiMode: Boolean get() = emojiOptions?.isAnimated == true
}

@OptIn(ExperimentalTime::class)
class PrintImageEditorScreenModel(
    source: SelectedImage,
    prepared: PreparedImage,
    private val croppedSource: PreparedImageSource? = null,
    private val calculator: CropTransformCalculator,
    private val processor: PrintImageProcessor,
    private val submitter: ImageEditorSubmitter,
    private val target: ImageEditorTarget,
    private val sessionId: String,
    private val sessionStore: PrintImageEditorSessionStore,
    private val workerDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val workerExceptionHandler: CoroutineExceptionHandler? = null,
    private val nowMillis: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    private val releasePreview: (ImageBitmap) -> Unit = ::releasePlatformImageBitmap,
) : ViewModel() {
    private val originalSource = PreparedImageSource(source, prepared)
    private val initialSource = croppedSource ?: originalSource
    private val initialEmojiOptions = if (target == ImageEditorTarget.Gallery(FileTagType.Emoji)) {
        parseEmojiUploadOptionsFromFileName(source.fileName)
    } else {
        null
    }
    private val _state = MutableStateFlow(
        PrintImageEditorState(
            prepared = initialSource.prepared,
            canCropDownloadedPrintBorder = croppedSource != null,
            cropDownloadedPrintBorder = croppedSource != null,
            emojiOptions = initialEmojiOptions,
        ),
    )
    val state: StateFlow<PrintImageEditorState> = _state.asStateFlow()

    private val _events = MutableSharedFlow<EditorEvent>(extraBufferCapacity = 1)
    val events: SharedFlow<EditorEvent> = _events.asSharedFlow()

    private var cachedPng: ByteArray? = null
    private var cachedFileName: String? = null
    private var lastSubmissionFailure: Throwable? = null
    private val previewReleaseController = PreviewBitmapReleaseController(
        bitmaps = listOfNotNull(prepared.preview, croppedSource?.prepared?.preview),
        releaseBitmap = releasePreview,
    )

    init {
        require(croppedSource == null || target == ImageEditorTarget.Print) {
            "Only Print editor sessions can provide a cropped source"
        }
    }

    override fun onCleared() {
        sessionStore.discard(sessionId)
        previewReleaseController.dispose()
    }

    fun acquirePreviewDisplayLease() = previewReleaseController.acquireDisplayLease()

    fun releasePreviewDisplayLease() = previewReleaseController.releaseDisplayLease()

    fun panAndZoom(
        viewport: ImageSize,
        panX: Float,
        panY: Float,
        zoomChange: Float,
    ) = edit(viewport) { current ->
        current.constrainToBorderMode(
            calculator.transform(
                source = current.prepared.originalSize,
                viewport = viewport,
                current = current.transform,
                panX = panX,
                panY = panY,
                zoomChange = zoomChange,
            ),
            viewport,
        )
    }

    fun setZoom(viewport: ImageSize, zoom: Float) {
        val currentZoom = _state.value.transform.zoom
        panAndZoom(
            viewport = viewport,
            panX = 0f,
            panY = 0f,
            zoomChange = zoom / currentZoom,
        )
    }

    fun rotateLeft(viewport: ImageSize) = edit(viewport) { current ->
        current.rotateForBorderMode(viewport, turns = -1)
    }

    fun rotateRight(viewport: ImageSize) = edit(viewport) { current ->
        current.rotateForBorderMode(viewport, turns = 1)
    }

    fun flipHorizontal() = edit { calculator.flipHorizontal(it.transform) }

    fun flipVertical() = edit { calculator.flipVertical(it.transform) }

    fun reset(viewport: ImageSize) = edit(viewport) { current ->
        current.constrainToBorderMode(calculator.reset(), viewport)
    }

    fun setCropDownloadedPrintBorder(enabled: Boolean, viewport: ImageSize) {
        val current = _state.value
        if (
            current.isBusy ||
            !current.canCropDownloadedPrintBorder ||
            current.cropDownloadedPrintBorder == enabled ||
            !viewport.isValid()
        ) {
            return
        }

        val nextSource = if (enabled) requireNotNull(croppedSource) else originalSource
        val zoom = if (current.fillWhiteBorder) {
            1f
        } else {
            calculator.zoomLimits(
                source = nextSource.prepared.originalSize,
                viewport = viewport,
                quarterTurns = 0,
            ).cover
        }
        cachedPng = null
        cachedFileName = null
        lastSubmissionFailure = null
        _state.value = current.copy(
            prepared = nextSource.prepared,
            transform = CropTransform(zoom = zoom),
            cropDownloadedPrintBorder = enabled,
            error = null,
        )
    }

    fun setFillWhiteBorder(enabled: Boolean, viewport: ImageSize) {
        val current = _state.value
        if (current.isBusy || !viewport.isValid()) return
        val zoom = if (enabled) {
            1f
        } else {
            calculator.zoomLimits(
                source = current.prepared.originalSize,
                viewport = viewport,
                quarterTurns = current.transform.quarterTurns,
            ).cover
        }
        cachedPng = null
        cachedFileName = null
        lastSubmissionFailure = null
        _state.value = current.copy(
            transform = current.transform.copy(
                centerOffsetX = 0f,
                centerOffsetY = 0f,
                zoom = zoom,
            ),
            fillWhiteBorder = enabled,
            error = null,
        )
    }

    fun setEmojiAnimated(enabled: Boolean) {
        updateEmojiOptions(invalidateEncodedOutput = true) { options ->
            if (options.isAnimated == enabled) options else options.copy(isAnimated = enabled)
        }
    }

    fun setEmojiFrames(frames: Int) {
        val clamped = frames.coerceIn(EmojiSpriteSpec.MIN_FRAMES, EmojiSpriteSpec.MAX_FRAMES)
        updateEmojiOptions(invalidateEncodedOutput = false) { options ->
            options.copy(frames = clamped)
        }
    }

    fun setEmojiFps(fps: Int) {
        val clamped = fps.coerceIn(EmojiSpriteSpec.MIN_FPS, EmojiSpriteSpec.MAX_FPS)
        updateEmojiOptions(invalidateEncodedOutput = false) { options ->
            options.copy(fps = clamped, hasExplicitFps = true)
        }
    }

    fun setEmojiLoopStyle(loopStyle: EmojiLoopStyle) {
        updateEmojiOptions(invalidateEncodedOutput = false) { options ->
            options.copy(loopStyle = loopStyle, hasExplicitLoopStyle = true)
        }
    }

    fun setEmojiAnimationStyle(animationStyle: EmojiAnimationStyle) {
        updateEmojiOptions(invalidateEncodedOutput = false) { options ->
            options.copy(animationStyle = animationStyle)
        }
    }

    private inline fun updateEmojiOptions(
        invalidateEncodedOutput: Boolean,
        transformOptions: (EmojiUploadOptions) -> EmojiUploadOptions,
    ) {
        val current = _state.value
        val existing = current.emojiOptions ?: return
        if (current.isBusy) return
        val updated = transformOptions(existing)
        if (updated == existing) return
        if (invalidateEncodedOutput) {
            cachedPng = null
            cachedFileName = null
        }
        lastSubmissionFailure = null
        _state.value = current.copy(
            emojiOptions = updated,
            error = null,
        )
    }

    fun clearError() {
        _state.update { it.copy(error = null) }
    }

    fun upload() {
        val current = _state.value
        if (current.isBusy) return
        val currentSource = current.selectedSource()
        val canDirectPassthrough = current.isAnimatedEmojiMode &&
            isDirectPassthroughSpritePng(currentSource.source.bytes, current.prepared.originalSize)
        val existingPng = cachedPng ?: if (canDirectPassthrough) currentSource.source.bytes else null

        _state.value = current.copy(
            phase = if (existingPng == null) EditorPhase.Processing else EditorPhase.Uploading,
            submissionProgress = null,
            error = null,
        )
        viewModelScope.launch(workerContext()) {
            var stage = if (existingPng == null) UploadStage.Processing else UploadStage.Uploading
            val previousFailure = lastSubmissionFailure
            try {
                val png = if (existingPng != null) {
                    if (cachedPng == null) {
                        cachedPng = existingPng
                        cachedFileName = target.uploadFileName(
                            currentSource.source.fileName,
                            nowMillis(),
                        )
                    }
                    existingPng
                } else {
                    val renderTransform = if (current.isAnimatedEmojiMode) {
                        CropTransform()
                    } else {
                        current.transform
                    }
                    processor.render(
                        source = currentSource.source,
                        originalSize = current.prepared.originalSize,
                        transform = renderTransform,
                        background = target.canvasBackground,
                    )
                        .getOrThrow()
                        .also {
                            cachedPng = it
                            cachedFileName = target.uploadFileName(
                                currentSource.source.fileName,
                                nowMillis(),
                            )
                        }
                }

                stage = UploadStage.Uploading
                _state.update {
                    it.copy(
                        phase = EditorPhase.Uploading,
                        submissionProgress = null,
                        error = null,
                    )
                }
                val progress: (ImageEditorSubmissionProgress) -> Unit = { update ->
                    _state.update {
                        when (update) {
                            is ImageEditorSubmissionProgress.Upload ->
                                it.copy(phase = EditorPhase.Uploading, submissionProgress = update)
                            ImageEditorSubmissionProgress.Refreshing ->
                                it.copy(
                                    phase = EditorPhase.Refreshing,
                                    submissionProgress = update,
                                )
                        }
                    }
                }
                val uploadFileName = cachedFileName
                    ?: target.uploadFileName(currentSource.source.fileName, nowMillis())
                val submission = if (previousFailure != null) {
                    submitter.retry(
                        target = target,
                        imageBytes = png,
                        fileName = uploadFileName,
                        previousFailure = previousFailure,
                        emojiOptions = current.emojiOptions,
                        onProgress = progress,
                    )
                } else {
                    submitter.submit(
                        target = target,
                        imageBytes = png,
                        fileName = uploadFileName,
                        emojiOptions = current.emojiOptions,
                        onProgress = progress,
                    )
                }.getOrThrow()

                _state.update {
                    it.copy(
                        phase = EditorPhase.Ready,
                        submissionProgress = null,
                        error = null,
                    )
                }
                lastSubmissionFailure = null
                _events.emit(EditorEvent.Submitted(submission))
            } catch (cause: CancellationException) {
                throw cause
            } catch (cause: Exception) {
                val error = when (stage) {
                    UploadStage.Processing -> EditorError.Processing(
                        cause as? PrintImageFailure ?: PrintImageFailure.RenderFailed(cause),
                    )
                    UploadStage.Uploading -> EditorError.Submission(
                        if (target == ImageEditorTarget.Print) {
                            cause.toPrintUploadFailure()
                        } else {
                            cause
                        },
                    )
                }
                lastSubmissionFailure = (error as? EditorError.Submission)?.failure

                _state.update {
                    it.copy(
                        phase = EditorPhase.Ready,
                        submissionProgress = null,
                        error = error,
                    )
                }
            }
        }
    }

    private fun workerContext(): CoroutineContext =
        workerExceptionHandler?.let(workerDispatcher::plus) ?: workerDispatcher

    private fun PrintImageEditorState.selectedSource(): PreparedImageSource =
        if (cropDownloadedPrintBorder) requireNotNull(croppedSource) else originalSource

    private inline fun edit(
        viewport: ImageSize? = null,
        updateTransform: (PrintImageEditorState) -> CropTransform,
    ) {
        val current = _state.value
        if (current.isBusy || (viewport != null && !viewport.isValid())) return
        cachedPng = null
        cachedFileName = null
        lastSubmissionFailure = null
        _state.value = current.copy(
            transform = updateTransform(current),
            error = null,
        )
    }

    private fun PrintImageEditorState.constrainToBorderMode(
        candidate: CropTransform,
        viewport: ImageSize,
    ): CropTransform {
        if (fillWhiteBorder) return candidate
        val cover = calculator.zoomLimits(
            source = prepared.originalSize,
            viewport = viewport,
            quarterTurns = candidate.quarterTurns,
        ).cover
        if (candidate.zoom >= cover) return candidate
        return calculator.transform(
            source = prepared.originalSize,
            viewport = viewport,
            current = candidate.copy(zoom = cover),
            panX = 0f,
            panY = 0f,
            zoomChange = 1f,
        )
    }

    private fun PrintImageEditorState.rotateForBorderMode(
        viewport: ImageSize,
        turns: Int,
    ): CropTransform {
        val rotated = calculator.rotate(
            source = prepared.originalSize,
            viewport = viewport,
            current = transform,
            turns = turns,
        )
        if (fillWhiteBorder) return rotated

        val previousCover = calculator.zoomLimits(
            source = prepared.originalSize,
            viewport = viewport,
            quarterTurns = transform.quarterTurns,
        ).cover
        val rotatedLimits = calculator.zoomLimits(
            source = prepared.originalSize,
            viewport = viewport,
            quarterTurns = rotated.quarterTurns,
        )
        val relativeZoom = transform.zoom / previousCover
        return calculator.transform(
            source = prepared.originalSize,
            viewport = viewport,
            current = rotated.copy(
                zoom = (rotatedLimits.cover * relativeZoom)
                    .coerceIn(rotatedLimits.cover, rotatedLimits.maximum),
            ),
            panX = 0f,
            panY = 0f,
            zoomChange = 1f,
        )
    }
}

private fun ImageSize.isValid(): Boolean = width > 0 && height > 0

private fun ImageEditorTarget.uploadFileName(sourceFileName: String, nowMillis: Long): String = when (this) {
    ImageEditorTarget.Print -> "print-$nowMillis.png"
    is ImageEditorTarget.AvatarCover -> "avatar-cover-$nowMillis.png"
    is ImageEditorTarget.AvatarGallery -> sourceFileName.ifBlank {
        "avatar-gallery-$nowMillis.png"
    }
    is ImageEditorTarget.WorldCover -> "world-cover-$nowMillis.png"
    is ImageEditorTarget.Gallery -> sourceFileName.ifBlank { "${tagType.value}-$nowMillis.png" }
}

private val PNG_SIGNATURE = byteArrayOf(
    0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
)

internal fun isDirectPassthroughSpritePng(bytes: ByteArray, originalSize: ImageSize): Boolean {
    if (originalSize.width != EmojiSpriteSpec.SPRITE_SHEET_SIZE ||
        originalSize.height != EmojiSpriteSpec.SPRITE_SHEET_SIZE
    ) {
        return false
    }
    if (bytes.size < PNG_SIGNATURE.size || bytes.size > PrintImageLimits.MAX_GALLERY_ENCODED_OUTPUT_BYTES) {
        return false
    }
    for (i in PNG_SIGNATURE.indices) {
        if (bytes[i] != PNG_SIGNATURE[i]) return false
    }
    return true
}
