package io.github.vrcmteam.vrcm.presentation.screens.gallery.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.withSave
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import io.github.vrcmteam.vrcm.network.api.files.data.EmojiAnimationStyle
import io.github.vrcmteam.vrcm.network.api.files.data.EmojiLoopStyle
import io.github.vrcmteam.vrcm.network.api.files.data.EmojiSpriteSpec
import io.github.vrcmteam.vrcm.presentation.compoments.rememberSpriteFrameIndex
import io.github.vrcmteam.vrcm.presentation.designsystem.AppActivityIndicator
import io.github.vrcmteam.vrcm.presentation.designsystem.AppBannerHost
import io.github.vrcmteam.vrcm.presentation.designsystem.AppBannerHostState
import io.github.vrcmteam.vrcm.presentation.designsystem.AppButtonStyle
import io.github.vrcmteam.vrcm.presentation.designsystem.AppCheckbox
import io.github.vrcmteam.vrcm.presentation.designsystem.AppDivider
import io.github.vrcmteam.vrcm.presentation.designsystem.AppIcon
import io.github.vrcmteam.vrcm.presentation.designsystem.AppIconButton
import io.github.vrcmteam.vrcm.presentation.designsystem.AppIconToggleButton
import io.github.vrcmteam.vrcm.presentation.designsystem.AppNavBar
import io.github.vrcmteam.vrcm.presentation.designsystem.AppRow
import io.github.vrcmteam.vrcm.presentation.designsystem.AppScaffold
import io.github.vrcmteam.vrcm.presentation.designsystem.AppSegmentedControl
import io.github.vrcmteam.vrcm.presentation.designsystem.AppShapes
import io.github.vrcmteam.vrcm.presentation.designsystem.AppSheet
import io.github.vrcmteam.vrcm.presentation.designsystem.AppSlider
import io.github.vrcmteam.vrcm.presentation.designsystem.AppSurface
import io.github.vrcmteam.vrcm.presentation.designsystem.AppText
import io.github.vrcmteam.vrcm.presentation.designsystem.AppTheme
import io.github.vrcmteam.vrcm.presentation.designsystem.AppToggle
import io.github.vrcmteam.vrcm.presentation.designsystem.AppVerticalDivider
import io.github.vrcmteam.vrcm.presentation.navigation.AppRoute
import io.github.vrcmteam.vrcm.presentation.adaptive.AppWindowWidthClass
import io.github.vrcmteam.vrcm.presentation.adaptive.LocalAppWindowWidthClass
import org.koin.compose.viewmodel.koinViewModel
import io.github.vrcmteam.vrcm.presentation.navigation.LocalNavigator
import io.github.vrcmteam.vrcm.presentation.navigation.currentOrThrow
import io.github.vrcmteam.vrcm.core.shared.SharedFlowCentre
import io.github.vrcmteam.vrcm.presentation.compoments.ATooltipBox
import io.github.vrcmteam.vrcm.presentation.compoments.ToastText
import io.github.vrcmteam.vrcm.presentation.navigation.BlockBackNavigation
import io.github.vrcmteam.vrcm.presentation.screens.avatar.AvatarCoverUpdateFailure
import io.github.vrcmteam.vrcm.presentation.screens.avatar.AvatarGalleryUploadFailure
import io.github.vrcmteam.vrcm.presentation.screens.world.WorldImageSessionChanged
import io.github.vrcmteam.vrcm.presentation.screens.world.WorldImageUpdateFailure
import io.github.vrcmteam.vrcm.presentation.settings.locale.LocaleStrings
import io.github.vrcmteam.vrcm.presentation.settings.locale.strings
import io.github.vrcmteam.vrcm.presentation.supports.AppIcons
import io.github.vrcmteam.vrcm.service.PrintUploadFailure
import kotlinx.coroutines.flow.collectLatest
import kotlinx.serialization.Serializable
import org.koin.compose.koinInject
import org.koin.core.parameter.parametersOf
import kotlin.math.min
import kotlin.math.roundToInt

private enum class SpritePreviewMode {
    Animated,
    Sheet,
}

@Serializable
class PrintImageEditorScreen(
    private val sessionId: String,
) : AppRoute {
        @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        val calculator: CropTransformCalculator = koinInject()
        val sessionStore: PrintImageEditorSessionStore = koinInject()
        val session = remember(sessionId) { sessionStore.get(sessionId) }
        val locale = strings
        val currentLocale by rememberUpdatedState(locale)

        if (session == null) {
            LaunchedEffect(sessionId) {
                SharedFlowCentre.toastText.emit(ToastText.Error(locale.printEditorSessionExpired))
                navigator.pop()
            }
            Box(modifier = Modifier.fillMaxSize())
            return
        }

        val screenModel: PrintImageEditorScreenModel = koinViewModel {
            parametersOf(sessionId)
        }
        DisposableEffect(screenModel) {
            screenModel.acquirePreviewDisplayLease()
            onDispose(screenModel::releasePreviewDisplayLease)
        }
        val state by screenModel.state.collectAsState()
        val bannerHostState = remember { AppBannerHostState() }
        val title = when (session.target) {
            ImageEditorTarget.Print -> locale.printEditorTitle
            is ImageEditorTarget.AvatarCover -> locale.avatarEditCover
            is ImageEditorTarget.AvatarGallery -> locale.avatarGalleryTitle
            is ImageEditorTarget.WorldCover -> locale.worldImageEditTitle
            is ImageEditorTarget.Gallery -> locale.galleryTabUploadImage
        }
        val submitLabel = when (session.target) {
            ImageEditorTarget.Print -> locale.printEditorUpload
            is ImageEditorTarget.AvatarCover -> locale.avatarEditUploadCover
            is ImageEditorTarget.AvatarGallery -> locale.avatarGalleryUpload
            is ImageEditorTarget.WorldCover -> locale.worldImageEditUpload
            is ImageEditorTarget.Gallery -> locale.galleryTabUploadImage
        }
        val uploadingText = when (session.target) {
            ImageEditorTarget.Print -> locale.printEditorUploading
            is ImageEditorTarget.AvatarCover -> locale.avatarEditUploadingCover
            is ImageEditorTarget.AvatarGallery -> locale.avatarGalleryUploading
            is ImageEditorTarget.WorldCover -> locale.worldImageEditUploading
            is ImageEditorTarget.Gallery -> locale.galleryTabUploading
        }

        BlockBackNavigation(blocked = state.isBusy)

        LaunchedEffect(screenModel) {
            screenModel.events.collectLatest { event ->
                when (event) {
                    is EditorEvent.Submitted -> {
                        sessionStore.complete(sessionId, event.submission)
                        when (event.submission) {
                            ImageEditorSubmission.Print -> SharedFlowCentre.toastText.emit(
                                ToastText.Success(currentLocale.printEditorUploaded),
                            )
                            is ImageEditorSubmission.Gallery -> SharedFlowCentre.toastText.emit(
                                ToastText.Success(currentLocale.galleryTabUploadSuccess),
                            )
                            is ImageEditorSubmission.AvatarCover -> Unit
                            is ImageEditorSubmission.AvatarGallery -> Unit
                            is ImageEditorSubmission.WorldCover -> Unit
                        }
                        navigator.pop()
                    }
                }
            }
        }

        LaunchedEffect(state.error) {
            val error = state.error ?: return@LaunchedEffect
            bannerHostState.show(error.localizedMessage(locale, session.target))
            screenModel.clearError()
        }

        AppScaffold(
            topBar = {
                AppNavBar(
                    title = { AppText(title) },
                    navigationIcon = {
                        AppIconButton(
                            onClick = navigator::pop,
                            enabled = !state.isBusy,
                        ) {
                            AppIcon(
                                imageVector = AppIcons.ArrowBackIosNew,
                                contentDescription = locale.printEditorBack,
                            )
                        }
                    },
                    actions = {
                        ATooltipBox(tooltip = { AppText(submitLabel) }) {
                            AppIconButton(
                                onClick = screenModel::upload,
                                enabled = !state.isBusy,
                                style = AppButtonStyle.Tinted,
                            ) {
                                if (state.isBusy) {
                                    AppActivityIndicator(
                                        modifier = Modifier.size(18.dp),
                                    )
                                } else {
                                    AppIcon(
                                        imageVector = AppIcons.Publish,
                                        contentDescription = submitLabel,
                                    )
                                }
                            }
                        }
                    },
                )
            },
            bannerHost = { AppBannerHost(bannerHostState) },
        ) { paddingValues ->
            PrintEditorContent(
                state = state,
                calculator = calculator,
                onPanAndZoom = screenModel::panAndZoom,
                onSetZoom = screenModel::setZoom,
                onRotateLeft = screenModel::rotateLeft,
                onRotateRight = screenModel::rotateRight,
                onFlipHorizontal = screenModel::flipHorizontal,
                onFlipVertical = screenModel::flipVertical,
                onReset = screenModel::reset,
                onCropDownloadedPrintBorderChange = screenModel::setCropDownloadedPrintBorder,
                onFillWhiteBorderChange = screenModel::setFillWhiteBorder,
                onEmojiAnimatedChange = screenModel::setEmojiAnimated,
                onEmojiFramesChange = screenModel::setEmojiFrames,
                onEmojiFpsChange = screenModel::setEmojiFps,
                onEmojiLoopStyleChange = screenModel::setEmojiLoopStyle,
                onEmojiAnimationStyleChange = screenModel::setEmojiAnimationStyle,
                locale = locale,
                uploadingText = uploadingText,
                aspectRatio = session.target.cropAspectRatio,
                canvasBackground = session.target.canvasBackground,
                fitModeLabel = if (session.target == ImageEditorTarget.Print) {
                    locale.printEditorFillWhiteBorder
                } else {
                    locale.printEditorShowFullImage
                },
                modifier = Modifier
                    .fillMaxSize()
                    .padding(paddingValues),
            )
        }
    }
}

@Composable
private fun PrintEditorContent(
    state: PrintImageEditorState,
    calculator: CropTransformCalculator,
    onPanAndZoom: (ImageSize, Float, Float, Float) -> Unit,
    onSetZoom: (ImageSize, Float) -> Unit,
    onRotateLeft: (ImageSize) -> Unit,
    onRotateRight: (ImageSize) -> Unit,
    onFlipHorizontal: () -> Unit,
    onFlipVertical: () -> Unit,
    onReset: (ImageSize) -> Unit,
    onCropDownloadedPrintBorderChange: (Boolean, ImageSize) -> Unit,
    onFillWhiteBorderChange: (Boolean, ImageSize) -> Unit,
    onEmojiAnimatedChange: (Boolean) -> Unit,
    onEmojiFramesChange: (Int) -> Unit,
    onEmojiFpsChange: (Int) -> Unit,
    onEmojiLoopStyleChange: (EmojiLoopStyle) -> Unit,
    onEmojiAnimationStyleChange: (EmojiAnimationStyle) -> Unit,
    locale: LocaleStrings,
    uploadingText: String,
    aspectRatio: Float,
    canvasBackground: CanvasBackground,
    fitModeLabel: String,
    modifier: Modifier = Modifier,
) {
    var viewport by remember { mutableStateOf(ImageSize(0, 0)) }
    var spritePreviewMode by remember { mutableStateOf(SpritePreviewMode.Animated) }
    var spritePreviewPlaying by remember { mutableStateOf(true) }
    var showAnimationStyleSheet by remember { mutableStateOf(false) }
    val expanded = LocalAppWindowWidthClass.current == AppWindowWidthClass.Expanded

    val preview: @Composable (Modifier) -> Unit = { previewModifier ->
        PrintEditorPreview(
            state = state,
            calculator = calculator,
            viewport = viewport,
            onViewportChanged = { viewport = it },
            onPanAndZoom = onPanAndZoom,
            spritePreviewMode = spritePreviewMode,
            onSpritePreviewModeChange = { spritePreviewMode = it },
            spritePreviewPlaying = spritePreviewPlaying,
            onToggleSpritePreviewPlaying = { spritePreviewPlaying = !spritePreviewPlaying },
            locale = locale,
            uploadingText = uploadingText,
            aspectRatio = aspectRatio,
            canvasBackground = canvasBackground,
            modifier = previewModifier,
        )
    }
    val controls: @Composable (Modifier, Boolean) -> Unit = { controlsModifier, sidePanel ->
        PrintEditorControls(
            state = state,
            calculator = calculator,
            viewport = viewport,
            onSetZoom = onSetZoom,
            onRotateLeft = onRotateLeft,
            onRotateRight = onRotateRight,
            onFlipHorizontal = onFlipHorizontal,
            onFlipVertical = onFlipVertical,
            onReset = onReset,
            onCropDownloadedPrintBorderChange = onCropDownloadedPrintBorderChange,
            onFillWhiteBorderChange = onFillWhiteBorderChange,
            onEmojiAnimatedChange = onEmojiAnimatedChange,
            onEmojiFramesChange = onEmojiFramesChange,
            onEmojiFpsChange = onEmojiFpsChange,
            onEmojiLoopStyleChange = onEmojiLoopStyleChange,
            onOpenAnimationStylePicker = { showAnimationStyleSheet = true },
            locale = locale,
            fitModeLabel = fitModeLabel,
            sidePanel = sidePanel,
            modifier = controlsModifier,
        )
    }

    if (expanded) {
        Row(modifier = modifier) {
            preview(Modifier.weight(1f).fillMaxHeight())
            AppVerticalDivider(Modifier.fillMaxHeight())
            controls(Modifier.width(360.dp).fillMaxHeight(), true)
        }
    } else {
        Column(modifier = modifier) {
            preview(Modifier.fillMaxWidth().weight(1f))
            controls(
                Modifier
                    .fillMaxWidth()
                    .then(
                        if (state.emojiOptions != null) {
                            Modifier.heightIn(max = 380.dp)
                        } else {
                            Modifier
                        },
                    ),
                false,
            )
        }
    }

    val currentEmojiOptions = state.emojiOptions
    if (showAnimationStyleSheet && currentEmojiOptions != null) {
        EmojiAnimationStyleSheet(
            selected = currentEmojiOptions.animationStyle,
            title = locale.emojiSpriteAnimationStyleTitle,
            onSelect = { style ->
                onEmojiAnimationStyleChange(style)
                showAnimationStyleSheet = false
            },
            onDismiss = { showAnimationStyleSheet = false },
        )
    }
}

@Composable
private fun PrintEditorPreview(
    state: PrintImageEditorState,
    calculator: CropTransformCalculator,
    viewport: ImageSize,
    onViewportChanged: (ImageSize) -> Unit,
    onPanAndZoom: (ImageSize, Float, Float, Float) -> Unit,
    spritePreviewMode: SpritePreviewMode,
    onSpritePreviewModeChange: (SpritePreviewMode) -> Unit,
    spritePreviewPlaying: Boolean,
    onToggleSpritePreviewPlaying: () -> Unit,
    locale: LocaleStrings,
    uploadingText: String,
    aspectRatio: Float,
    canvasBackground: CanvasBackground,
    modifier: Modifier = Modifier,
) {
    val activeSpriteSpec = state.emojiOptions?.spriteSpec
    Column(
        modifier = modifier.background(Color(0xFF18191B)),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (activeSpriteSpec != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            ) {
                val modes = SpritePreviewMode.entries
                val labels = listOf(locale.emojiSpritePreviewAnimated, locale.emojiSpritePreviewSheet)
                AppSegmentedControl(
                    count = modes.size,
                    selectedIndex = modes.indexOf(spritePreviewMode),
                    onSelect = { index -> onSpritePreviewModeChange(modes[index]) },
                    enabled = !state.isBusy,
                    modifier = Modifier.widthIn(max = 260.dp).weight(1f, fill = false),
                ) { index ->
                    AppText(
                        text = labels[index],
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (spritePreviewMode == SpritePreviewMode.Animated) {
                    AppIconButton(
                        onClick = onToggleSpritePreviewPlaying,
                        enabled = !state.isBusy,
                        style = AppButtonStyle.Gray,
                        size = 34.dp,
                    ) {
                        AppIcon(
                            imageVector = if (spritePreviewPlaying) AppIcons.Pause else AppIcons.Play,
                            contentDescription = if (spritePreviewPlaying) {
                                locale.emojiSpritePause
                            } else {
                                locale.emojiSpritePlay
                            },
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }
        }

        BoxWithConstraints(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentAlignment = Alignment.Center,
        ) {
            val availableWidth = (maxWidth - 24.dp).coerceAtLeast(1.dp)
            val availableHeight = (maxHeight - 24.dp).coerceAtLeast(1.dp)
            val cropWidth = if (availableWidth / aspectRatio <= availableHeight) {
                availableWidth
            } else {
                availableHeight * aspectRatio
            }

            Box(
                modifier = Modifier
                    .width(cropWidth)
                    .aspectRatio(aspectRatio)
                    .clip(AppShapes.xs),
            ) {
                EditorCanvasBackground(
                    background = canvasBackground,
                    modifier = Modifier.fillMaxSize(),
                )
                if (activeSpriteSpec != null) {
                    AnimatedEmojiSpritePreview(
                        preview = state.prepared.preview,
                        spec = activeSpriteSpec,
                        mode = spritePreviewMode,
                        playing = spritePreviewPlaying && !state.isBusy,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    PrintCropPreview(
                        state = state,
                        calculator = calculator,
                        viewport = viewport,
                        onViewportChanged = onViewportChanged,
                        onPanAndZoom = onPanAndZoom,
                        modifier = Modifier.fillMaxSize(),
                    )
                }

                if (state.isBusy) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.Black.copy(alpha = 0.58f)),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        AppActivityIndicator(color = Color.White)
                        Spacer(modifier = Modifier.height(12.dp))
                        AppText(
                            text = if (state.phase == EditorPhase.Processing) {
                                locale.printEditorProcessing
                            } else if (state.phase == EditorPhase.Refreshing) {
                                locale.avatarGalleryRefreshing
                            } else {
                                val progress = state.submissionProgress as?
                                    ImageEditorSubmissionProgress.Upload
                                if (progress?.totalBytes != null && progress.totalBytes > 0) {
                                    "${uploadingText} ${(progress.bytesSent * 100 / progress.totalBytes).toInt()}%"
                                } else {
                                    uploadingText
                                }
                            },
                            color = Color.White,
                            style = AppTheme.type.subheadline,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AnimatedEmojiSpritePreview(
    preview: androidx.compose.ui.graphics.ImageBitmap,
    spec: EmojiSpriteSpec,
    mode: SpritePreviewMode,
    playing: Boolean,
    modifier: Modifier = Modifier,
) {
    val frameIndexState = rememberSpriteFrameIndex(
        spec = if (mode == SpritePreviewMode.Animated) spec else null,
        playing = playing,
        ignoreReduceMotion = true,
    )
    val paint = remember {
        Paint().apply {
            isAntiAlias = true
            filterQuality = FilterQuality.High
        }
    }
    Canvas(modifier = modifier) {
        val grid = spec.gridSize
        if (mode == SpritePreviewMode.Animated) {
            val activeIndex = frameIndexState.value
            val col = spec.frameColumn(activeIndex)
            val row = spec.frameRow(activeIndex)
            val cellWidth = (preview.width / grid).coerceAtLeast(1)
            val cellHeight = (preview.height / grid).coerceAtLeast(1)
            val srcLeft = (col * cellWidth).coerceIn(0, (preview.width - cellWidth).coerceAtLeast(0))
            val srcTop = (row * cellHeight).coerceIn(0, (preview.height - cellHeight).coerceAtLeast(0))
            val scale = min(size.width / cellWidth.toFloat(), size.height / cellHeight.toFloat())
            val drawW = (cellWidth * scale).roundToInt().coerceAtLeast(1)
            val drawH = (cellHeight * scale).roundToInt().coerceAtLeast(1)
            val drawX = ((size.width - drawW) / 2f).roundToInt()
            val drawY = ((size.height - drawH) / 2f).roundToInt()
            drawIntoCanvas { canvas ->
                canvas.drawImageRect(
                    image = preview,
                    srcOffset = IntOffset(srcLeft, srcTop),
                    srcSize = IntSize(cellWidth, cellHeight),
                    dstOffset = IntOffset(drawX, drawY),
                    dstSize = IntSize(drawW, drawH),
                    paint = paint,
                )
            }
        } else {
            val scale = min(size.width / preview.width.toFloat(), size.height / preview.height.toFloat())
            val drawW = (preview.width * scale).roundToInt().coerceAtLeast(1)
            val drawH = (preview.height * scale).roundToInt().coerceAtLeast(1)
            val drawX = ((size.width - drawW) / 2f).roundToInt()
            val drawY = ((size.height - drawH) / 2f).roundToInt()
            drawIntoCanvas { canvas ->
                canvas.drawImageRect(
                    image = preview,
                    dstOffset = IntOffset(drawX, drawY),
                    dstSize = IntSize(drawW, drawH),
                    paint = paint,
                )
            }
            val cellW = size.width / grid
            val cellH = size.height / grid
            val unusedOverlay = Color.Black.copy(alpha = 0.48f)
            val totalCells = grid * grid
            for (index in spec.frames until totalCells) {
                val col = index % grid
                val row = index / grid
                drawRect(
                    color = unusedOverlay,
                    topLeft = Offset(col * cellW, row * cellH),
                    size = Size(cellW, cellH),
                )
            }
            val gridLineColor = Color.White.copy(alpha = 0.72f)
            val strokePx = 1.dp.toPx()
            for (i in 1 until grid) {
                val x = i * cellW
                val y = i * cellH
                drawLine(gridLineColor, Offset(x, 0f), Offset(x, size.height), strokePx)
                drawLine(gridLineColor, Offset(0f, y), Offset(size.width, y), strokePx)
            }
            drawRect(Color.White.copy(alpha = 0.88f), style = Stroke(2.dp.toPx()))
        }
    }
}

@Composable
private fun EditorCanvasBackground(
    background: CanvasBackground,
    modifier: Modifier = Modifier,
) {
    val lightTile = AppTheme.colors.secondaryGroupedBackground
    val darkTile = AppTheme.colors.fill
    Canvas(modifier = modifier) {
        if (background == CanvasBackground.White) {
            drawRect(Color.White)
            return@Canvas
        }

        val tileSize = 12.dp.toPx()
        drawRect(lightTile)
        var row = 0
        var top = 0f
        while (top < size.height) {
            var column = row.mod(2)
            var left = column * tileSize
            while (left < size.width) {
                drawRect(
                    color = darkTile,
                    topLeft = Offset(left, top),
                    size = Size(tileSize, tileSize),
                )
                column += 2
                left = column * tileSize
            }
            row++
            top += tileSize
        }
    }
}

@Composable
private fun PrintEditorControls(
    state: PrintImageEditorState,
    calculator: CropTransformCalculator,
    viewport: ImageSize,
    onSetZoom: (ImageSize, Float) -> Unit,
    onRotateLeft: (ImageSize) -> Unit,
    onRotateRight: (ImageSize) -> Unit,
    onFlipHorizontal: () -> Unit,
    onFlipVertical: () -> Unit,
    onReset: (ImageSize) -> Unit,
    onCropDownloadedPrintBorderChange: (Boolean, ImageSize) -> Unit,
    onFillWhiteBorderChange: (Boolean, ImageSize) -> Unit,
    onEmojiAnimatedChange: (Boolean) -> Unit,
    onEmojiFramesChange: (Int) -> Unit,
    onEmojiFpsChange: (Int) -> Unit,
    onEmojiLoopStyleChange: (EmojiLoopStyle) -> Unit,
    onOpenAnimationStylePicker: () -> Unit,
    locale: LocaleStrings,
    fitModeLabel: String,
    sidePanel: Boolean,
    modifier: Modifier = Modifier,
) {
    val emojiOptions = state.emojiOptions
    AppSurface(modifier = modifier) {
        Column(
            modifier = (if (sidePanel) Modifier.fillMaxSize() else Modifier.fillMaxWidth())
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = if (sidePanel && emojiOptions == null) {
                Arrangement.spacedBy(18.dp, Alignment.CenterVertically)
            } else {
                Arrangement.spacedBy(10.dp)
            },
        ) {
            if (emojiOptions != null) {
                EmojiAnimatedToggleRow(
                    checked = emojiOptions.isAnimated,
                    enabled = !state.isBusy,
                    title = locale.emojiSpriteAnimatedToggle,
                    subtitle = locale.emojiSpriteAnimatedHint,
                    onCheckedChange = onEmojiAnimatedChange,
                )
            }

            if (emojiOptions != null && emojiOptions.isAnimated) {
                val spec = emojiOptions.spriteSpec
                val originalSize = state.prepared.originalSize
                if (originalSize.width != originalSize.height) {
                    AppSurface(
                        modifier = Modifier.widthIn(max = 720.dp).fillMaxWidth(),
                        shape = AppShapes.s,
                        color = AppTheme.colors.fill,
                    ) {
                        AppText(
                            text = locale.emojiSpriteNonSquareWarning
                                .replace("%w%", originalSize.width.toString())
                                .replace("%h%", originalSize.height.toString()),
                            style = AppTheme.type.caption1,
                            color = AppTheme.colors.secondaryLabel,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        )
                    }
                }
                if (spec != null) {
                    val gridSummary = locale.emojiSpriteGridSummary
                        .replace("%grid%", spec.gridSize.toString())
                        .replace("%px%", spec.framePixelSize.toString())
                    EmojiStepperSliderRow(
                        label = locale.emojiSpriteFrames,
                        valueText = "${emojiOptions.frames} · $gridSummary",
                        value = emojiOptions.frames,
                        range = EmojiSpriteSpec.MIN_FRAMES..EmojiSpriteSpec.MAX_FRAMES,
                        enabled = !state.isBusy,
                        decreaseDescription = locale.emojiSpriteDecrease,
                        increaseDescription = locale.emojiSpriteIncrease,
                        onValueChange = onEmojiFramesChange,
                    )
                    EmojiStepperSliderRow(
                        label = locale.emojiSpriteFps,
                        valueText = "${emojiOptions.fps} FPS",
                        value = emojiOptions.fps,
                        range = EmojiSpriteSpec.MIN_FPS..EmojiSpriteSpec.MAX_FPS,
                        enabled = !state.isBusy,
                        decreaseDescription = locale.emojiSpriteDecrease,
                        increaseDescription = locale.emojiSpriteIncrease,
                        onValueChange = onEmojiFpsChange,
                    )
                }
                Column(
                    modifier = Modifier.widthIn(max = 720.dp).fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    AppText(
                        text = locale.emojiSpriteLoopStyle,
                        style = AppTheme.type.subheadlineEmphasized,
                    )
                    val loopStyles = EmojiLoopStyle.entries
                    val loopLabels = listOf(locale.emojiSpriteLoopLinear, locale.emojiSpriteLoopPingPong)
                    AppSegmentedControl(
                        count = loopStyles.size,
                        selectedIndex = loopStyles.indexOf(emojiOptions.loopStyle),
                        onSelect = { index -> onEmojiLoopStyleChange(loopStyles[index]) },
                        enabled = !state.isBusy,
                        modifier = Modifier.fillMaxWidth(),
                    ) { index ->
                        AppText(
                            text = loopLabels[index],
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                EmojiAnimationStyleRow(
                    label = locale.emojiSpriteAnimationStyle,
                    selected = emojiOptions.animationStyle,
                    enabled = !state.isBusy,
                    onClick = onOpenAnimationStylePicker,
                )
            } else {
                Row(
                    modifier = Modifier
                        .widthIn(max = 720.dp)
                        .fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    val zoomRange = if (viewport.isValid()) {
                        val limits = calculator.zoomLimits(
                            source = state.prepared.originalSize,
                            viewport = viewport,
                            quarterTurns = state.transform.quarterTurns,
                        )
                        if (state.fillWhiteBorder) {
                            limits.valueRange
                        } else {
                            limits.cover..limits.maximum
                        }
                    } else {
                        1f..3f
                    }
                    AppText(
                        text = locale.printEditorZoom,
                        style = AppTheme.type.subheadlineEmphasized,
                    )
                    AppSlider(
                        value = state.transform.zoom,
                        onValueChange = {
                            if (viewport.isValid()) onSetZoom(viewport, it)
                        },
                        modifier = Modifier.weight(1f),
                        enabled = !state.isBusy && viewport.isValid(),
                        valueRange = zoomRange,
                    )
                }

                Row(
                    modifier = Modifier
                        .widthIn(max = 720.dp)
                        .fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    AppText(
                        text = fitModeLabel,
                        style = AppTheme.type.subheadlineEmphasized,
                        modifier = Modifier.weight(1f),
                    )
                    AppToggle(
                        checked = state.fillWhiteBorder,
                        onCheckedChange = { onFillWhiteBorderChange(it, viewport) },
                        enabled = !state.isBusy && viewport.isValid(),
                    )
                }

                if (state.canCropDownloadedPrintBorder) {
                    Row(
                        modifier = Modifier
                            .widthIn(max = 720.dp)
                            .fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        AppText(
                            text = locale.galleryTabCropPrintBorder,
                            style = AppTheme.type.subheadlineEmphasized,
                            modifier = Modifier.weight(1f),
                        )
                        AppToggle(
                            checked = state.cropDownloadedPrintBorder,
                            onCheckedChange = {
                                onCropDownloadedPrintBorderChange(it, viewport)
                            },
                            enabled = !state.isBusy && viewport.isValid(),
                        )
                    }
                }

                FlowRow(
                    modifier = Modifier
                        .widthIn(max = 720.dp)
                        .fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    EditorToolButton(
                        label = locale.printEditorRotateLeft,
                        enabled = !state.isBusy && viewport.isValid(),
                        onClick = { onRotateLeft(viewport) },
                    ) {
                        AppIcon(AppIcons.RotateLeft, contentDescription = locale.printEditorRotateLeft)
                    }
                    EditorToolButton(
                        label = locale.printEditorRotateRight,
                        enabled = !state.isBusy && viewport.isValid(),
                        onClick = { onRotateRight(viewport) },
                    ) {
                        AppIcon(AppIcons.RotateRight, contentDescription = locale.printEditorRotateRight)
                    }
                    EditorToggleButton(
                        label = locale.printEditorFlipHorizontal,
                        checked = state.transform.flipHorizontal,
                        enabled = !state.isBusy,
                        onClick = onFlipHorizontal,
                    ) {
                        AppIcon(AppIcons.FlipHorizontal, contentDescription = locale.printEditorFlipHorizontal)
                    }
                    EditorToggleButton(
                        label = locale.printEditorFlipVertical,
                        checked = state.transform.flipVertical,
                        enabled = !state.isBusy,
                        onClick = onFlipVertical,
                    ) {
                        AppIcon(
                            AppIcons.FlipHorizontal,
                            contentDescription = locale.printEditorFlipVertical,
                            modifier = Modifier.rotate(90f),
                        )
                    }
                    EditorToolButton(
                        label = locale.printEditorReset,
                        enabled = !state.isBusy && viewport.isValid(),
                        onClick = { if (viewport.isValid()) onReset(viewport) },
                    ) {
                        AppIcon(AppIcons.Reset, contentDescription = locale.printEditorReset)
                    }
                }

                if (emojiOptions != null) {
                    EmojiAnimationStyleRow(
                        label = locale.emojiSpriteAnimationStyle,
                        selected = emojiOptions.animationStyle,
                        enabled = !state.isBusy,
                        onClick = onOpenAnimationStylePicker,
                    )
                }
            }
        }
    }
}

@Composable
private fun EmojiAnimatedToggleRow(
    checked: Boolean,
    enabled: Boolean,
    title: String,
    subtitle: String,
    onCheckedChange: (Boolean) -> Unit,
) {
    AppSurface(
        modifier = Modifier
            .widthIn(max = 720.dp)
            .fillMaxWidth()
            .clip(AppShapes.m)
            .clickable(enabled = enabled) { onCheckedChange(!checked) },
        shape = AppShapes.m,
        color = AppTheme.colors.secondaryGroupedBackground,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            AppCheckbox(
                checked = checked,
                onCheckedChange = onCheckedChange,
                enabled = enabled,
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                AppText(
                    text = title,
                    style = AppTheme.type.subheadlineEmphasized,
                )
                AppText(
                    text = subtitle,
                    style = AppTheme.type.caption1,
                    color = AppTheme.colors.secondaryLabel,
                )
            }
        }
    }
}

@Composable
private fun EmojiStepperSliderRow(
    label: String,
    valueText: String,
    value: Int,
    range: IntRange,
    enabled: Boolean,
    decreaseDescription: String,
    increaseDescription: String,
    onValueChange: (Int) -> Unit,
) {
    Column(
        modifier = Modifier.widthIn(max = 720.dp).fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            AppText(
                text = label,
                style = AppTheme.type.subheadlineEmphasized,
            )
            Spacer(modifier = Modifier.weight(1f))
            AppText(
                text = valueText,
                style = AppTheme.type.caption1Emphasized,
                color = AppTheme.colors.secondaryLabel,
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            AppIconButton(
                onClick = { onValueChange((value - 1).coerceIn(range.first, range.last)) },
                enabled = enabled && value > range.first,
                style = AppButtonStyle.Gray,
                size = 32.dp,
            ) {
                AppIcon(
                    imageVector = AppIcons.Remove,
                    contentDescription = decreaseDescription,
                    modifier = Modifier.size(16.dp),
                )
            }
            AppSlider(
                value = value.toFloat(),
                onValueChange = { onValueChange(it.roundToInt().coerceIn(range.first, range.last)) },
                modifier = Modifier.weight(1f),
                enabled = enabled,
                valueRange = range.first.toFloat()..range.last.toFloat(),
            )
            AppIconButton(
                onClick = { onValueChange((value + 1).coerceIn(range.first, range.last)) },
                enabled = enabled && value < range.last,
                style = AppButtonStyle.Gray,
                size = 32.dp,
            ) {
                AppIcon(
                    imageVector = AppIcons.Add,
                    contentDescription = increaseDescription,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

@Composable
private fun EmojiAnimationStyleRow(
    label: String,
    selected: EmojiAnimationStyle,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    AppSurface(
        modifier = Modifier.widthIn(max = 720.dp).fillMaxWidth(),
        shape = AppShapes.m,
        color = AppTheme.colors.secondaryGroupedBackground,
    ) {
        AppRow(
            title = label,
            value = selected.displayName,
            chevron = true,
            enabled = enabled,
            onClick = onClick,
        )
    }
}

@Composable
private fun EmojiAnimationStyleSheet(
    selected: EmojiAnimationStyle,
    title: String,
    onSelect: (EmojiAnimationStyle) -> Unit,
    onDismiss: () -> Unit,
) {
    AppSheet(onDismissRequest = onDismiss) {
        AppText(
            text = title,
            style = AppTheme.type.headline,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
        )
        AppDivider()
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 420.dp),
            contentPadding = PaddingValues(vertical = 8.dp),
        ) {
            items(EmojiAnimationStyle.entries, key = { it.apiValue }) { style ->
                val isSelected = style == selected
                AppRow(
                    title = style.displayName,
                    titleColor = if (isSelected) AppTheme.colors.tint else AppTheme.colors.label,
                    trailing = if (isSelected) {
                        {
                            AppIcon(
                                imageVector = AppIcons.Check,
                                contentDescription = null,
                                tint = AppTheme.colors.tint,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    } else {
                        null
                    },
                    onClick = { onSelect(style) },
                )
            }
        }
    }
}

@Composable
private fun PrintCropPreview(
    state: PrintImageEditorState,
    calculator: CropTransformCalculator,
    viewport: ImageSize,
    onViewportChanged: (ImageSize) -> Unit,
    onPanAndZoom: (ImageSize, Float, Float, Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    Canvas(
        modifier = modifier
            .onSizeChanged { size ->
                if (size.width > 0 && size.height > 0) {
                    onViewportChanged(ImageSize(size.width, size.height))
                }
            }
            .pointerInput(state.isBusy, viewport) {
                if (!state.isBusy && viewport.isValid()) {
                    detectTransformGestures { _, pan, zoom, _ ->
                        onPanAndZoom(viewport, pan.x, pan.y, zoom)
                    }
                }
            }
            .pointerInput(state.isBusy, viewport) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Main)
                        if (!state.isBusy && viewport.isValid() && event.type == PointerEventType.Scroll) {
                            val scrollY = event.changes.firstOrNull()?.scrollDelta?.y ?: 0f
                            if (scrollY != 0f) {
                                onPanAndZoom(
                                    viewport,
                                    0f,
                                    0f,
                                    if (scrollY > 0f) 0.9f else 1.1f,
                                )
                                event.changes.forEach { it.consume() }
                            }
                        }
                    }
                }
            },
    ) {
        if (!viewport.isValid()) return@Canvas
        val geometry = calculator.geometry(
            source = state.prepared.originalSize,
            viewport = viewport,
            transform = state.transform,
        )
        val oddTurn = state.transform.quarterTurns.mod(2) != 0
        val unrotatedWidth = if (oddTurn) geometry.imageHeight else geometry.imageWidth
        val unrotatedHeight = if (oddTurn) geometry.imageWidth else geometry.imageHeight
        val paint = Paint().apply {
            isAntiAlias = true
            filterQuality = FilterQuality.High
        }

        drawIntoCanvas { canvas ->
            canvas.withSave {
                canvas.translate(
                    size.width / 2f + geometry.translationX,
                    size.height / 2f + geometry.translationY,
                )
                canvas.rotate(geometry.rotationDegrees)
                canvas.scale(geometry.scaleXSign, geometry.scaleYSign)
                canvas.drawImageRect(
                    image = state.prepared.preview,
                    dstOffset = IntOffset(
                        (-unrotatedWidth / 2f).roundToInt(),
                        (-unrotatedHeight / 2f).roundToInt(),
                    ),
                    dstSize = IntSize(
                        unrotatedWidth.roundToInt(),
                        unrotatedHeight.roundToInt(),
                    ),
                    paint = paint,
                )
            }
        }

        val gridColor = Color.White.copy(alpha = 0.58f)
        drawLine(gridColor, Offset(size.width / 3f, 0f), Offset(size.width / 3f, size.height), 1.dp.toPx())
        drawLine(gridColor, Offset(size.width * 2f / 3f, 0f), Offset(size.width * 2f / 3f, size.height), 1.dp.toPx())
        drawLine(gridColor, Offset(0f, size.height / 3f), Offset(size.width, size.height / 3f), 1.dp.toPx())
        drawLine(gridColor, Offset(0f, size.height * 2f / 3f), Offset(size.width, size.height * 2f / 3f), 1.dp.toPx())
        drawRect(Color.White.copy(alpha = 0.88f), style = Stroke(2.dp.toPx()))
    }
}

@Composable
private fun EditorToolButton(
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
    content: @Composable () -> Unit,
) {
    ATooltipBox(tooltip = { AppText(label) }) {
        AppIconButton(onClick = onClick, enabled = enabled, content = content, style = AppButtonStyle.Tinted)
    }
}

@Composable
private fun EditorToggleButton(
    label: String,
    checked: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    content: @Composable () -> Unit,
) {
    ATooltipBox(tooltip = { AppText(label) }) {
        AppIconToggleButton(
            checked = checked,
            onCheckedChange = { onClick() },
            enabled = enabled,
            content = content,
        )
    }
}

internal fun PrintImageFailure.localizedMessage(locale: LocaleStrings): String = when (this) {
    PrintImageFailure.FileTooLarge -> locale.printEditorFileTooLarge
    PrintImageFailure.ImageDimensionsTooLarge -> locale.printEditorImageTooLarge
    PrintImageFailure.EncodedOutputTooLarge -> locale.printEditorOutputTooLarge
    PrintImageFailure.DesktopRegionDecodeUnavailable ->
        locale.printEditorDesktopRegionDecodeUnavailable
    is PrintImageFailure.WindowsHeifCodecUnavailable -> locale.printEditorWindowsHeifCodecUnavailable
    is PrintImageFailure.UnsupportedFormat -> locale.printEditorUnsupportedFormat
    is PrintImageFailure.DecodeFailed -> locale.printEditorDecodeFailed
    is PrintImageFailure.RenderFailed,
    is PrintImageFailure.EncodeFailed -> locale.printEditorRenderFailed
}

private fun EditorError.localizedMessage(
    locale: LocaleStrings,
    target: ImageEditorTarget,
): String = when (this) {
    is EditorError.Processing -> failure.localizedMessage(locale)
    is EditorError.Submission -> when (val cause = failure) {
        is PrintUploadFailure.Authentication -> locale.printEditorUploadAuthenticationFailed
        is PrintUploadFailure.Permission -> locale.printEditorUploadPermissionFailed
        is PrintUploadFailure.Network -> locale.printEditorUploadNetworkFailed
        is PrintUploadFailure.Server -> locale.printEditorUploadServerFailed
        is PrintUploadFailure.Unknown -> locale.printEditorUploadUnknownFailed
        is AvatarCoverUpdateFailure.Upload -> locale.avatarEditCoverUploadFailed
        is AvatarCoverUpdateFailure.Assignment -> locale.avatarEditCoverAssignmentFailed
        is AvatarGalleryUploadFailure.Upload -> locale.avatarGalleryUploadFailed
        is AvatarGalleryUploadFailure.Refresh -> locale.avatarGalleryRefreshFailed
        is AvatarGalleryUploadFailure.SessionChanged -> locale.avatarGallerySessionChanged
        is AvatarGalleryUploadFailure.Permission -> locale.avatarGalleryPermissionDenied
        is WorldImageUpdateFailure -> when {
            cause.cause is WorldImageSessionChanged -> locale.worldImageEditSessionChanged
            cause is WorldImageUpdateFailure.Upload -> locale.worldImageEditUploadFailed
            cause is WorldImageUpdateFailure.Assignment -> locale.worldImageEditAssignmentFailed
            else -> locale.worldImageEditRefreshFailed
        }
        else -> when (target) {
            ImageEditorTarget.Print -> locale.printEditorUploadUnknownFailed
            is ImageEditorTarget.AvatarCover -> locale.avatarEditCoverUploadFailed
            is ImageEditorTarget.AvatarGallery -> locale.avatarGalleryUploadFailed
            is ImageEditorTarget.WorldCover -> locale.worldImageEditUploadFailed
            is ImageEditorTarget.Gallery -> locale.galleryTabUploadFailed
        }
    }
}

private val ImageEditorTarget.cropAspectRatio: Float
    get() = when (this) {
        ImageEditorTarget.Print,
        is ImageEditorTarget.AvatarCover,
        is ImageEditorTarget.WorldCover -> 16f / 9f
        is ImageEditorTarget.AvatarGallery -> canvasSpec.aspectRatio
        is ImageEditorTarget.Gallery -> canvasSpec.aspectRatio
    }

private fun ImageSize.isValid(): Boolean = width > 0 && height > 0
