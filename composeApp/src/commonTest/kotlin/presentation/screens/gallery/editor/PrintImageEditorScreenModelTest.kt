package io.github.vrcmteam.vrcm.presentation.screens.gallery.editor

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageBitmapConfig
import androidx.compose.ui.graphics.colorspace.ColorSpace
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStore
import io.github.vrcmteam.vrcm.network.api.avatars.data.AvatarData
import io.github.vrcmteam.vrcm.network.api.files.data.FileTagType
import io.github.vrcmteam.vrcm.network.api.prints.data.PrintData
import io.github.vrcmteam.vrcm.service.PrintUploader
import io.github.vrcmteam.vrcm.service.PrintUploadFailure
import io.github.vrcmteam.vrcm.testing.MainDispatcherTest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class PrintImageEditorScreenModelTest : MainDispatcherTest() {
    @Test
    fun repeatedUploadWhileProcessingStartsOneJob() = runBlocking {
        val gate = CompletableDeferred<Result<ByteArray>>()
        val processor = FakePrintImageProcessor { _, _, _ -> gate.await() }
        val uploader = FakePrintUploader { _, _ -> Result.success(PrintData("print")) }
        val model = createModel(processor, uploader)

        model.upload()
        model.upload()

        assertEquals(EditorPhase.Processing, model.state.value.phase)
        assertEquals(1, processor.renderCount)
        gate.complete(Result.success(PNG_BYTES))
        yield()

        assertEquals(1, uploader.uploadCount)
    }

    @Test
    fun processingFailureReturnsToReadyAndKeepsTransform() = runBlocking {
        val failure = PrintImageFailure.RenderFailed(IllegalStateException("render"))
        val processor = FakePrintImageProcessor { _, _, _ -> Result.failure(failure) }
        val uploader = FakePrintUploader { _, _ -> Result.success(PrintData("unused")) }
        val model = createModel(processor, uploader)
        model.panAndZoom(VIEWPORT, panX = 40f, panY = 0f, zoomChange = 1.5f)
        val edited = model.state.value.transform

        model.upload()
        yield()

        assertEquals(EditorPhase.Ready, model.state.value.phase)
        assertEquals(edited, model.state.value.transform)
        assertIs<EditorError.Processing>(model.state.value.error)
        assertEquals(0, uploader.uploadCount)
    }

    @Test
    fun networkRetryReusesRenderedPng() = runBlocking {
        val processor = FakePrintImageProcessor { _, _, _ -> Result.success(PNG_BYTES) }
        var attempt = 0
        val uploader = FakePrintUploader { _, _ ->
            attempt++
            if (attempt == 1) Result.failure(IllegalStateException("offline"))
            else Result.success(PrintData("print"))
        }
        val model = createModel(processor, uploader)
        val uploaded = async(start = CoroutineStart.UNDISPATCHED) { model.events.first() }

        model.upload()
        yield()
        assertEquals(EditorPhase.Ready, model.state.value.phase)
        val error = assertIs<EditorError.Submission>(model.state.value.error)
        assertIs<PrintUploadFailure.Unknown>(error.failure)

        model.upload()
        yield()

        assertEquals(1, processor.renderCount)
        assertEquals(2, uploader.uploadCount)
        assertEquals(EditorEvent.Submitted(ImageEditorSubmission.Print), uploaded.await())
    }

    @Test
    fun dismissingSubmissionErrorStillLetsRetryResumeTheFailedStage() = runBlocking {
        val failure = IllegalStateException("refresh")
        val submitter = RetryAwareSubmitter(failure)
        val model = PrintImageEditorScreenModel(
            source = SelectedImage("source.png", byteArrayOf(1)),
            prepared = PreparedImage(TestImageBitmap, ImageSize(1_080, 1_920)),
            calculator = CropTransformCalculator(),
            processor = FakePrintImageProcessor { _, _, _ -> Result.success(PNG_BYTES) },
            submitter = submitter,
            target = ImageEditorTarget.Gallery(FileTagType.Gallery),
            sessionId = "retry-session",
            sessionStore = PrintImageEditorSessionStore(),
            workerDispatcher = Dispatchers.Unconfined,
        )

        model.upload()
        yield()
        model.clearError()
        model.upload()
        yield()

        assertSame(failure, submitter.retryFailure)
        assertEquals(1, submitter.submitCount)
        assertEquals(1, submitter.retryCount)
    }

    @Test
    fun uploadProgressMovesToServerRefreshWithoutEnablingAnotherSubmission() = runBlocking {
        val completion = CompletableDeferred<Unit>()
        val submitter = object : ImageEditorSubmitter {
            override suspend fun submit(
                target: ImageEditorTarget,
                imageBytes: ByteArray,
                fileName: String,
            ): Result<ImageEditorSubmission> = error("Progress overload is required")

            override suspend fun submit(
                target: ImageEditorTarget,
                imageBytes: ByteArray,
                fileName: String,
                onProgress: (ImageEditorSubmissionProgress) -> Unit,
            ): Result<ImageEditorSubmission> {
                onProgress(ImageEditorSubmissionProgress.Upload(5, 10))
                onProgress(ImageEditorSubmissionProgress.Refreshing)
                completion.await()
                return Result.success(ImageEditorSubmission.Gallery(FileTagType.Gallery))
            }
        }
        val model = PrintImageEditorScreenModel(
            source = SelectedImage("source.png", byteArrayOf(1)),
            prepared = PreparedImage(TestImageBitmap, ImageSize(1_080, 1_920)),
            calculator = CropTransformCalculator(),
            processor = FakePrintImageProcessor { _, _, _ -> Result.success(PNG_BYTES) },
            submitter = submitter,
            target = ImageEditorTarget.Gallery(FileTagType.Gallery),
            sessionId = "progress-session",
            sessionStore = PrintImageEditorSessionStore(),
            workerDispatcher = Dispatchers.Unconfined,
        )

        model.upload()

        assertEquals(EditorPhase.Refreshing, model.state.value.phase)
        assertTrue(model.state.value.isBusy)
        assertEquals(
            ImageEditorSubmissionProgress.Refreshing,
            model.state.value.submissionProgress,
        )
        completion.complete(Unit)
        Unit
    }

    @Test
    fun directUploadFailureReturnsToReadyAndRetryReusesRenderedPng() = runBlocking {
        val processor = FakePrintImageProcessor { _, _, _ -> Result.success(PNG_BYTES) }
        var attempt = 0
        val uploader = FakePrintUploader { _, _ ->
            attempt++
            if (attempt == 1) throw IllegalStateException("upload")
            Result.success(PrintData("print"))
        }
        val model = createModel(processor, uploader)
        val uploaded = async(start = CoroutineStart.UNDISPATCHED) { model.events.first() }

        model.upload()
        yield()

        assertEquals(EditorPhase.Ready, model.state.value.phase)
        val error = assertIs<EditorError.Submission>(model.state.value.error)
        assertIs<PrintUploadFailure.Unknown>(error.failure)

        model.upload()
        yield()

        assertEquals(1, processor.renderCount)
        assertEquals(2, uploader.uploadCount)
        assertEquals(EditorEvent.Submitted(ImageEditorSubmission.Print), uploaded.await())
    }

    @Test
    fun cancellationDoesNotCreateErrorOrResetUploadingPhase() = runBlocking {
        val processor = FakePrintImageProcessor { _, _, _ -> Result.success(PNG_BYTES) }
        val uploader = FakePrintUploader { _, _ -> throw CancellationException("cancelled") }
        val model = createModel(processor, uploader)

        model.upload()
        yield()

        assertEquals(EditorPhase.Uploading, model.state.value.phase)
        assertNull(model.state.value.error)
    }

    @Test
    fun fatalProcessingFailureIsNotConvertedToEditorError() = runBlocking {
        val fatal = AssertionError("fatal")
        val processor = FakePrintImageProcessor { _, _, _ -> Result.failure(fatal) }
        val uploader = FakePrintUploader { _, _ -> Result.success(PrintData("unused")) }
        var uncaught: Throwable? = null
        val workerExceptionHandler = CoroutineExceptionHandler { _, cause ->
            uncaught = cause
        }
        val model = createModel(
            processor,
            uploader,
            workerExceptionHandler = workerExceptionHandler,
        )

        model.upload()
        yield()

        assertTrue(uncaught === fatal)
        assertEquals(EditorPhase.Processing, model.state.value.phase)
        assertNull(model.state.value.error)
    }

    @Test
    fun editingAfterNetworkFailureInvalidatesRenderedPng() = runBlocking {
        val processor = FakePrintImageProcessor { _, _, _ -> Result.success(PNG_BYTES) }
        var attempt = 0
        val uploader = FakePrintUploader { _, _ ->
            attempt++
            if (attempt == 1) Result.failure(IllegalStateException("offline"))
            else Result.success(PrintData("print"))
        }
        val model = createModel(processor, uploader)

        model.upload()
        yield()
        model.panAndZoom(VIEWPORT, panX = 30f, panY = 0f, zoomChange = 1f)
        model.upload()
        yield()

        assertEquals(2, processor.renderCount)
        assertEquals(2, uploader.uploadCount)
    }

    @Test
    fun downloadedPrintCropSwitchChangesPreviewImmediatelyAndResetsTransform() {
        val processor = FakePrintImageProcessor { _, _, _ -> Result.success(PNG_BYTES) }
        val uploader = FakePrintUploader { _, _ -> Result.success(PrintData("print")) }
        val croppedSource = PreparedImageSource(
            source = SelectedImage("source.jpg", byteArrayOf(9)),
            prepared = PreparedImage(CroppedTestImageBitmap, ImageSize(1_920, 1_080)),
        )
        val model = createModel(
            processor,
            uploader,
            originalSize = ImageSize(2_048, 1_440),
            croppedSource = croppedSource,
        )

        assertTrue(model.state.value.canCropDownloadedPrintBorder)
        assertTrue(model.state.value.cropDownloadedPrintBorder)
        assertSame(CroppedTestImageBitmap, model.state.value.prepared.preview)

        model.panAndZoom(VIEWPORT, panX = 40f, panY = 0f, zoomChange = 1.5f)
        model.setCropDownloadedPrintBorder(false, VIEWPORT)

        assertFalse(model.state.value.cropDownloadedPrintBorder)
        assertSame(TestImageBitmap, model.state.value.prepared.preview)
        assertEquals(CropTransform(), model.state.value.transform)

        model.setCropDownloadedPrintBorder(true, VIEWPORT)

        assertTrue(model.state.value.cropDownloadedPrintBorder)
        assertSame(CroppedTestImageBitmap, model.state.value.prepared.preview)
        assertEquals(CropTransform(), model.state.value.transform)
    }

    @Test
    fun cropSwitchInvalidatesRenderedPngAndUploadsTheSelectedSource() = runBlocking {
        val processor = FakePrintImageProcessor { _, _, _ -> Result.success(PNG_BYTES) }
        val uploader = FakePrintUploader { _, _ -> Result.failure(IllegalStateException("offline")) }
        val croppedSource = PreparedImageSource(
            source = SelectedImage("source.jpg", byteArrayOf(9)),
            prepared = PreparedImage(CroppedTestImageBitmap, ImageSize(1_920, 1_080)),
        )
        val model = createModel(
            processor,
            uploader,
            originalSize = ImageSize(2_048, 1_440),
            croppedSource = croppedSource,
        )

        model.upload()
        yield()
        model.setCropDownloadedPrintBorder(false, VIEWPORT)
        model.upload()
        yield()

        assertEquals(2, processor.renderCount)
        assertContentEquals(byteArrayOf(9), processor.sources[0].bytes)
        assertContentEquals(byteArrayOf(1), processor.sources[1].bytes)
        assertEquals(
            listOf(ImageSize(1_920, 1_080), ImageSize(2_048, 1_440)),
            processor.originalSizes,
        )
    }

    @Test
    fun disablingWhiteBorderUsesCoverAsTheMinimumZoom() {
        val processor = FakePrintImageProcessor { _, _, _ -> Result.success(PNG_BYTES) }
        val uploader = FakePrintUploader { _, _ -> Result.success(PrintData("print")) }
        val originalSize = ImageSize(1_080, 1_920)
        val model = createModel(processor, uploader, originalSize)
        val cover = CropTransformCalculator().zoomLimits(
            source = originalSize,
            viewport = VIEWPORT,
            quarterTurns = 0,
        ).cover

        model.setFillWhiteBorder(false, VIEWPORT)

        assertFalse(model.state.value.fillWhiteBorder)
        assertEquals(cover, model.state.value.transform.zoom, 0.0001f)

        model.setZoom(VIEWPORT, 1f)

        assertEquals(cover, model.state.value.transform.zoom, 0.0001f)

        model.rotateLeft(VIEWPORT)
        val rotatedCover = CropTransformCalculator().zoomLimits(
            source = originalSize,
            viewport = VIEWPORT,
            quarterTurns = model.state.value.transform.quarterTurns,
        ).cover

        assertEquals(rotatedCover, model.state.value.transform.zoom, 0.0001f)
    }

    @Test
    fun enablingWhiteBorderReturnsToCenteredFit() {
        val processor = FakePrintImageProcessor { _, _, _ -> Result.success(PNG_BYTES) }
        val uploader = FakePrintUploader { _, _ -> Result.success(PrintData("print")) }
        val model = createModel(processor, uploader, ImageSize(1_080, 1_920))
        model.setFillWhiteBorder(false, VIEWPORT)
        model.panAndZoom(VIEWPORT, panX = 0f, panY = 100f, zoomChange = 1.5f)

        model.setFillWhiteBorder(true, VIEWPORT)

        assertTrue(model.state.value.fillWhiteBorder)
        assertEquals(CropTransform(), model.state.value.transform)
    }

    @Test
    fun printTargetKeepsWhiteCanvasWhenBorderModeIsDisabled() = runBlocking {
        val processor = FakePrintImageProcessor { _, _, _ -> Result.success(PNG_BYTES) }
        val uploader = FakePrintUploader { _, _ -> Result.success(PrintData("print")) }
        val model = createModel(processor, uploader, ImageSize(1_080, 1_920))

        model.upload()
        yield()
        model.setFillWhiteBorder(false, VIEWPORT)
        model.upload()
        yield()

        assertEquals(
            listOf(CanvasBackground.White, CanvasBackground.White),
            processor.backgrounds,
        )
    }

    @Test
    fun galleryTargetPreservesTransparentCanvasWhenBorderModeIsDisabled() = runBlocking {
        val processor = FakePrintImageProcessor { _, _, _ -> Result.success(PNG_BYTES) }
        val submitter = FakeImageEditorSubmitter {
            Result.success(ImageEditorSubmission.Gallery(FileTagType.Gallery))
        }
        val model = PrintImageEditorScreenModel(
            source = SelectedImage("source.png", byteArrayOf(1)),
            prepared = PreparedImage(TestImageBitmap, ImageSize(1_080, 1_920)),
            calculator = CropTransformCalculator(),
            processor = processor,
            submitter = submitter,
            target = ImageEditorTarget.Gallery(FileTagType.Gallery),
            sessionId = "test-session",
            sessionStore = PrintImageEditorSessionStore(),
            workerDispatcher = Dispatchers.Unconfined,
        )

        model.upload()
        yield()
        model.setFillWhiteBorder(false, VIEWPORT)
        model.upload()
        yield()

        assertEquals(
            listOf(CanvasBackground.Transparent, CanvasBackground.Transparent),
            processor.backgrounds,
        )
    }

    @Test
    fun successfulUploadUsesPngFileNameAndEmitsCompletion() = runBlocking {
        val processor = FakePrintImageProcessor { _, _, _ -> Result.success(PNG_BYTES) }
        val uploader = FakePrintUploader { _, _ -> Result.success(PrintData("print")) }
        val model = createModel(processor, uploader)
        val uploaded = async(start = CoroutineStart.UNDISPATCHED) { model.events.first() }

        model.upload()
        yield()

        assertEquals(EditorEvent.Submitted(ImageEditorSubmission.Print), uploaded.await())
        assertTrue(requireNotNull(uploader.lastFileName).startsWith("print-"))
        assertTrue(requireNotNull(uploader.lastFileName).endsWith(".png"))
    }

    @Test
    fun emojiUploadKeepsOriginalFileNameForVrcxMetadataParsing() = runBlocking {
        val sourceFileName =
            "wave_stopanimationStyle_8frames_24fps_pingpongloopStyle.png"
        val submitter = FakeImageEditorSubmitter {
            Result.success(ImageEditorSubmission.Gallery(FileTagType.Emoji))
        }
        val model = PrintImageEditorScreenModel(
            source = SelectedImage(sourceFileName, byteArrayOf(1)),
            prepared = PreparedImage(TestImageBitmap, ImageSize(1_000, 1_000)),
            calculator = CropTransformCalculator(),
            processor = FakePrintImageProcessor { _, _, _ -> Result.success(PNG_BYTES) },
            submitter = submitter,
            target = ImageEditorTarget.Gallery(FileTagType.Emoji),
            sessionId = "emoji-session",
            sessionStore = PrintImageEditorSessionStore(),
            workerDispatcher = Dispatchers.Unconfined,
        )

        model.upload()
        yield()

        assertEquals(sourceFileName, submitter.lastFileName)
    }

    @Test
    fun disposingEditorModelReleasesSessionData() {
        val store = PrintImageEditorSessionStore()
        val source = SelectedImage("source.jpg", byteArrayOf(1))
        val prepared = PreparedImage(TestImageBitmap, ImageSize(1_920, 1_080))
        val croppedSource = PreparedImageSource(
            source.copy(bytes = byteArrayOf(9)),
            PreparedImage(CroppedTestImageBitmap, ImageSize(1_920, 1_080)),
        )
        val released = mutableListOf<ImageBitmap>()
        val sessionId = store.create(source, prepared, croppedSource = croppedSource)
        val model = PrintImageEditorScreenModel(
            source = source,
            prepared = prepared,
            croppedSource = croppedSource,
            calculator = CropTransformCalculator(),
            processor = FakePrintImageProcessor { _, _, _ -> Result.success(PNG_BYTES) },
            submitter = PrintUploaderSubmitter(
                FakePrintUploader { _, _ -> Result.success(PrintData("print")) }
            ),
            target = ImageEditorTarget.Print,
            sessionId = sessionId,
            sessionStore = store,
            workerDispatcher = Dispatchers.Unconfined,
            releasePreview = released::add,
        )

        store.complete(sessionId)
        assertEquals(emptyList(), released)
        clearViewModel(model)

        assertNull(store.get(sessionId))
        assertEquals(listOf<ImageBitmap>(TestImageBitmap, CroppedTestImageBitmap), released)
    }

    @Test
    fun disposingEditorDefersPreviewReleaseUntilExitFrameIsGone() {
        val released = mutableListOf<ImageBitmap>()
        val croppedSource = PreparedImageSource(
            SelectedImage("source.jpg", byteArrayOf(9)),
            PreparedImage(CroppedTestImageBitmap, ImageSize(1_920, 1_080)),
        )
        val model = PrintImageEditorScreenModel(
            source = SelectedImage("source.jpg", byteArrayOf(1)),
            prepared = PreparedImage(TestImageBitmap, ImageSize(1_920, 1_080)),
            croppedSource = croppedSource,
            calculator = CropTransformCalculator(),
            processor = FakePrintImageProcessor { _, _, _ -> Result.success(PNG_BYTES) },
            submitter = PrintUploaderSubmitter(
                FakePrintUploader { _, _ -> Result.success(PrintData("print")) }
            ),
            target = ImageEditorTarget.Print,
            sessionId = "test-session",
            sessionStore = PrintImageEditorSessionStore(),
            workerDispatcher = Dispatchers.Unconfined,
            releasePreview = released::add,
        )

        model.acquirePreviewDisplayLease()
        clearViewModel(model)

        assertEquals(emptyList(), released)
        model.releasePreviewDisplayLease()
        assertEquals(listOf<ImageBitmap>(TestImageBitmap, CroppedTestImageBitmap), released)
    }

    @Test
    fun uploadPassesPreparedOriginalSizeToRenderer() = runBlocking {
        val processor = FakePrintImageProcessor { _, _, _ -> Result.success(PNG_BYTES) }
        val uploader = FakePrintUploader { _, _ -> Result.success(PrintData("print")) }
        val originalSize = ImageSize(6_013, 4_007)
        val model = createModel(processor, uploader, originalSize)

        model.upload()
        yield()

        assertEquals(listOf(originalSize), processor.originalSizes)
    }

    @Test
    fun avatarCoverSubmissionUsesAvatarFileNameAndEmitsUpdatedAvatar() = runBlocking {
        val processor = FakePrintImageProcessor { _, _, _ -> Result.success(PNG_BYTES) }
        val updated = AvatarData(
            id = "avtr_test",
            name = "Test",
            imageUrl = "https://example.test/cover.png",
        )
        val submitter = FakeImageEditorSubmitter {
            Result.success(ImageEditorSubmission.AvatarCover(updated))
        }
        val model = PrintImageEditorScreenModel(
            source = SelectedImage("source.jpg", byteArrayOf(1)),
            prepared = PreparedImage(TestImageBitmap, ImageSize(1_920, 1_080)),
            calculator = CropTransformCalculator(),
            processor = processor,
            submitter = submitter,
            target = ImageEditorTarget.AvatarCover(updated.id),
            sessionId = "test-session",
            sessionStore = PrintImageEditorSessionStore(),
            workerDispatcher = Dispatchers.Unconfined,
            nowMillis = { 123L },
        )
        val submitted = async(start = CoroutineStart.UNDISPATCHED) { model.events.first() }

        model.upload()
        yield()

        assertEquals(EditorEvent.Submitted(ImageEditorSubmission.AvatarCover(updated)), submitted.await())
        assertEquals("avatar-cover-123.png", submitter.lastFileName)
    }

    @Test
    fun animatedEmojiTargetDirectPassthroughs1024PngAndForwardsEmojiOptions() = runBlocking {
        val rawSpritePng = byteArrayOf(
            0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3, 4,
        )
        val processor = FakePrintImageProcessor { _, _, _ -> error("Direct 1024x1024 PNG should skip render") }
        var submittedBytes: ByteArray? = null
        var submittedOptions: io.github.vrcmteam.vrcm.network.api.files.data.EmojiUploadOptions? = null
        val submitter = object : ImageEditorSubmitter {
            override suspend fun submit(
                target: ImageEditorTarget,
                imageBytes: ByteArray,
                fileName: String,
            ): Result<ImageEditorSubmission> = error("emojiOptions overload is required")

            override suspend fun submit(
                target: ImageEditorTarget,
                imageBytes: ByteArray,
                fileName: String,
                emojiOptions: io.github.vrcmteam.vrcm.network.api.files.data.EmojiUploadOptions?,
                onProgress: (ImageEditorSubmissionProgress) -> Unit,
            ): Result<ImageEditorSubmission> {
                submittedBytes = imageBytes
                submittedOptions = emojiOptions
                return Result.success(ImageEditorSubmission.Gallery(FileTagType.Emoji))
            }
        }
        val model = PrintImageEditorScreenModel(
            source = SelectedImage("wave_12frames_24fps_bounceAnimationStyle.png", rawSpritePng),
            prepared = PreparedImage(TestImageBitmap, ImageSize(1_024, 1_024)),
            calculator = CropTransformCalculator(),
            processor = processor,
            submitter = submitter,
            target = ImageEditorTarget.Gallery(FileTagType.Emoji),
            sessionId = "emoji-passthrough",
            sessionStore = PrintImageEditorSessionStore(),
            workerDispatcher = Dispatchers.Unconfined,
        )

        assertTrue(model.state.value.isAnimatedEmojiMode)
        assertEquals(12, model.state.value.emojiOptions?.frames)
        assertEquals(24, model.state.value.emojiOptions?.fps)
        assertEquals(
            io.github.vrcmteam.vrcm.network.api.files.data.EmojiAnimationStyle.Bounce,
            model.state.value.emojiOptions?.animationStyle,
        )

        model.setEmojiLoopStyle(io.github.vrcmteam.vrcm.network.api.files.data.EmojiLoopStyle.PingPong)
        model.upload()
        yield()

        assertEquals(0, processor.renderCount)
        assertContentEquals(rawSpritePng, submittedBytes)
        assertEquals(
            io.github.vrcmteam.vrcm.network.api.files.data.EmojiLoopStyle.PingPong,
            submittedOptions?.loopStyle,
        )
        assertTrue(submittedOptions?.isAnimated == true)
    }

    @Test
    fun animatedEmojiTargetRendersNon1024SpriteSheetWithIdentityTransform() = runBlocking {
        var renderedTransform: CropTransform? = null
        val processor = FakePrintImageProcessor { _, _, transform ->
            renderedTransform = transform
            Result.success(PNG_BYTES)
        }
        var submittedOptions: io.github.vrcmteam.vrcm.network.api.files.data.EmojiUploadOptions? = null
        val submitter = object : ImageEditorSubmitter {
            override suspend fun submit(
                target: ImageEditorTarget,
                imageBytes: ByteArray,
                fileName: String,
            ): Result<ImageEditorSubmission> = error("emojiOptions overload is required")

            override suspend fun submit(
                target: ImageEditorTarget,
                imageBytes: ByteArray,
                fileName: String,
                emojiOptions: io.github.vrcmteam.vrcm.network.api.files.data.EmojiUploadOptions?,
                onProgress: (ImageEditorSubmissionProgress) -> Unit,
            ): Result<ImageEditorSubmission> {
                submittedOptions = emojiOptions
                return Result.success(ImageEditorSubmission.Gallery(FileTagType.Emoji))
            }
        }
        val model = PrintImageEditorScreenModel(
            source = SelectedImage("sheet.png", byteArrayOf(1, 2, 3)),
            prepared = PreparedImage(TestImageBitmap, ImageSize(512, 512)),
            calculator = CropTransformCalculator(),
            processor = processor,
            submitter = submitter,
            target = ImageEditorTarget.Gallery(FileTagType.Emoji),
            sessionId = "emoji-rerender",
            sessionStore = PrintImageEditorSessionStore(),
            workerDispatcher = Dispatchers.Unconfined,
        )

        // Apply pan/zoom in static mode, then switch to animated mode.
        model.panAndZoom(VIEWPORT, panX = 50f, panY = 20f, zoomChange = 2f)
        model.setEmojiAnimated(true)
        model.setEmojiFrames(16)
        model.setEmojiFps(18)
        model.upload()
        yield()

        assertEquals(1, processor.renderCount)
        assertEquals(CropTransform(), renderedTransform)
        assertEquals(16, submittedOptions?.frames)
        assertEquals(18, submittedOptions?.fps)
        assertTrue(submittedOptions?.isAnimated == true)
    }

    private fun createModel(
        processor: PrintImageProcessor,
        uploader: PrintUploader,
        originalSize: ImageSize = ImageSize(1_920, 1_080),
        croppedSource: PreparedImageSource? = null,
        workerDispatcher: CoroutineDispatcher = Dispatchers.Unconfined,
        workerExceptionHandler: CoroutineExceptionHandler? = null,
    ) = PrintImageEditorScreenModel(
        source = SelectedImage("source.jpg", byteArrayOf(1)),
        prepared = PreparedImage(TestImageBitmap, originalSize),
        croppedSource = croppedSource,
        calculator = CropTransformCalculator(),
        processor = processor,
        submitter = PrintUploaderSubmitter(uploader),
        target = ImageEditorTarget.Print,
        sessionId = "test-session",
        sessionStore = PrintImageEditorSessionStore(),
        workerDispatcher = workerDispatcher,
        workerExceptionHandler = workerExceptionHandler,
        nowMillis = { 123L },
    )

    private companion object {
        val VIEWPORT = ImageSize(1_600, 900)
        val PNG_BYTES = byteArrayOf(1, 2, 3)
    }
}

private fun clearViewModel(viewModel: ViewModel) {
    ViewModelStore().apply {
        put("test", viewModel)
        clear()
        clear()
    }
}

private data object TestImageBitmap : ImageBitmap {
    override val width: Int = 16
    override val height: Int = 9
    override val colorSpace: ColorSpace = ColorSpaces.Srgb
    override val hasAlpha: Boolean = true
    override val config: ImageBitmapConfig = ImageBitmapConfig.Argb8888

    override fun readPixels(
        buffer: IntArray,
        startX: Int,
        startY: Int,
        width: Int,
        height: Int,
        bufferOffset: Int,
        stride: Int,
    ) = error("The editor state-machine tests do not read preview pixels")

    override fun prepareToDraw() = Unit
}

private data object CroppedTestImageBitmap : ImageBitmap {
    override val width: Int = 16
    override val height: Int = 9
    override val colorSpace: ColorSpace = ColorSpaces.Srgb
    override val hasAlpha: Boolean = true
    override val config: ImageBitmapConfig = ImageBitmapConfig.Argb8888

    override fun readPixels(
        buffer: IntArray,
        startX: Int,
        startY: Int,
        width: Int,
        height: Int,
        bufferOffset: Int,
        stride: Int,
    ) = error("The editor state-machine tests do not read preview pixels")

    override fun prepareToDraw() = Unit
}

private class FakePrintImageProcessor(
    private val renderBlock: suspend (SelectedImage, ImageSize, CropTransform) -> Result<ByteArray>,
) : PrintImageProcessor {
    var renderCount = 0
    val sources = mutableListOf<SelectedImage>()
    val originalSizes = mutableListOf<ImageSize>()
    val backgrounds = mutableListOf<CanvasBackground>()

    override suspend fun prepare(source: SelectedImage): Result<PreparedImage> =
        error("prepare is not used by the editor model")

    override suspend fun render(
        source: SelectedImage,
        originalSize: ImageSize,
        transform: CropTransform,
        background: CanvasBackground,
    ): Result<ByteArray> {
        renderCount++
        sources += source
        originalSizes += originalSize
        backgrounds += background
        return renderBlock(source, originalSize, transform)
    }
}

private class FakePrintUploader(
    private val uploadBlock: suspend (ByteArray, String) -> Result<PrintData>,
) : PrintUploader {
    var uploadCount = 0
    var lastFileName: String? = null

    override suspend fun upload(imageBytes: ByteArray, fileName: String): Result<PrintData> {
        uploadCount++
        lastFileName = fileName
        return uploadBlock(imageBytes, fileName)
    }
}

private class FakeImageEditorSubmitter(
    private val submitBlock: suspend () -> Result<ImageEditorSubmission>,
) : ImageEditorSubmitter {
    var lastFileName: String? = null

    override suspend fun submit(
        target: ImageEditorTarget,
        imageBytes: ByteArray,
        fileName: String,
    ): Result<ImageEditorSubmission> {
        lastFileName = fileName
        return submitBlock()
    }
}

private class RetryAwareSubmitter(
    private val failure: Throwable,
) : ImageEditorSubmitter {
    var submitCount = 0
    var retryCount = 0
    var retryFailure: Throwable? = null

    override suspend fun submit(
        target: ImageEditorTarget,
        imageBytes: ByteArray,
        fileName: String,
    ): Result<ImageEditorSubmission> = error("Progress overload is required")

    override suspend fun submit(
        target: ImageEditorTarget,
        imageBytes: ByteArray,
        fileName: String,
        onProgress: (ImageEditorSubmissionProgress) -> Unit,
    ): Result<ImageEditorSubmission> {
        submitCount++
        return Result.failure(failure)
    }

    override suspend fun retry(
        target: ImageEditorTarget,
        imageBytes: ByteArray,
        fileName: String,
        previousFailure: Throwable,
        onProgress: (ImageEditorSubmissionProgress) -> Unit,
    ): Result<ImageEditorSubmission> {
        retryCount++
        retryFailure = previousFailure
        return Result.success(ImageEditorSubmission.Gallery(FileTagType.Gallery))
    }
}

private class PrintUploaderSubmitter(
    private val uploader: PrintUploader,
) : ImageEditorSubmitter {
    override suspend fun submit(
        target: ImageEditorTarget,
        imageBytes: ByteArray,
        fileName: String,
    ): Result<ImageEditorSubmission> {
        check(target == ImageEditorTarget.Print)
        return uploader.upload(imageBytes, fileName).map { ImageEditorSubmission.Print }
    }
}
