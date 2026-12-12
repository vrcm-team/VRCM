package io.github.vrcmteam.vrcm.presentation.screens.gallery

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import coil3.compose.SubcomposeAsyncImage
import io.github.vrcmteam.vrcm.presentation.designsystem.AppActivityIndicator
import io.github.vrcmteam.vrcm.presentation.designsystem.AppFloatingActionButton
import io.github.vrcmteam.vrcm.presentation.designsystem.AppIcon
import io.github.vrcmteam.vrcm.presentation.designsystem.AppShapes
import io.github.vrcmteam.vrcm.presentation.designsystem.AppText
import io.github.vrcmteam.vrcm.presentation.designsystem.AppTheme
import io.github.vrcmteam.vrcm.presentation.extensions.getInsetPadding
import io.github.vrcmteam.vrcm.presentation.navigation.LocalNavigator
import io.github.vrcmteam.vrcm.presentation.navigation.currentOrThrow
import io.github.vinceglb.filekit.name
import io.github.vinceglb.filekit.dialogs.compose.rememberFilePickerLauncher
import io.github.vrcmteam.vrcm.core.shared.SharedFlowCentre
import io.github.vrcmteam.vrcm.network.api.files.FileApi
import io.github.vrcmteam.vrcm.network.api.files.data.FileData
import io.github.vrcmteam.vrcm.network.api.files.data.FileTagType
import io.github.vrcmteam.vrcm.network.api.prints.data.PrintData
import io.github.vrcmteam.vrcm.presentation.compoments.*
import io.github.vrcmteam.vrcm.presentation.screens.gallery.editor.PrintImageEditorScreen
import io.github.vrcmteam.vrcm.presentation.screens.gallery.editor.PrintImageEditorSessionStore
import io.github.vrcmteam.vrcm.presentation.screens.gallery.editor.PrintImageFailure
import io.github.vrcmteam.vrcm.presentation.screens.gallery.editor.PrintImageLimits
import io.github.vrcmteam.vrcm.presentation.screens.gallery.editor.PrintImageProcessor
import io.github.vrcmteam.vrcm.presentation.screens.gallery.editor.ImageEditorTarget
import io.github.vrcmteam.vrcm.presentation.screens.gallery.editor.handoffPreparedImageToEditor
import io.github.vrcmteam.vrcm.presentation.screens.gallery.editor.localizedMessage
import io.github.vrcmteam.vrcm.presentation.screens.gallery.editor.readBoundedBytes
import io.github.vrcmteam.vrcm.presentation.settings.locale.strings
import io.github.vrcmteam.vrcm.presentation.supports.AppIcons
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

sealed class GalleryTabPager(private val tagType: FileTagType) {

    /** 供 GalleryScreen 读取以展示计数/上限 */
    val fileTagType: FileTagType get() = tagType

    val title: String
        @Composable
        get() = tagType.toString().replaceFirstChar { it.uppercase() }

        @Composable
    fun Content(galleryScreenModel: GalleryScreenModel) {
        val navigator = LocalNavigator.currentOrThrow
        val printImageProcessor: PrintImageProcessor = koinInject()
        val editorSessionStore: PrintImageEditorSessionStore = koinInject()
        val locale = strings

        val isPrint = tagType == FileTagType.Print
        val isVrcPlus = galleryScreenModel.isVrcPlus
        val coroutineScope = rememberCoroutineScope()
        var isPreparing by remember { mutableStateOf(false) }

        LaunchedEffect(isPrint, editorSessionStore) {
            if (isPrint) {
                editorSessionStore.uploadCompletions.collect {
                    galleryScreenModel.refreshPrints()
                }
            }
        }

        // 所有可选图片都先进入编辑器，以满足各标签的尺寸与透明度合同。
        val simpleImagePicker = rememberFilePickerLauncher(
            type = galleryImagePickerType(EDITOR_IMAGE_EXTENSIONS),
        ) { image ->
            if (image != null && !isPreparing) {
                coroutineScope.launch {
                    isPreparing = true
                    try {
                        val source = readSelectedImage(image.name) {
                            image.readBoundedBytes(PrintImageLimits.MAX_FILE_BYTES)
                        }.getOrElse {
                            val message = if (it is PrintImageFailure.FileTooLarge) {
                                locale.printEditorFileTooLarge
                            } else {
                                locale.printEditorReadFailed.replace(
                                    "%s",
                                    it.message.orEmpty().ifBlank { locale.unknown },
                                )
                            }
                            SharedFlowCentre.toastText.emit(ToastText.Error(message))
                            return@launch
                        }
                        val prepared = printImageProcessor.prepare(source).getOrElse { failure ->
                            if (failure is CancellationException) throw failure
                            val message = (failure as? PrintImageFailure)
                                ?.localizedMessage(locale)
                                ?: locale.printEditorDecodeFailed
                            SharedFlowCentre.toastText.emit(ToastText.Error(message))
                            return@launch
                        }
                        handoffPreparedImageToEditor(
                            source = source,
                            prepared = prepared,
                            sessionStore = editorSessionStore,
                            target = ImageEditorTarget.Gallery(tagType),
                            push = { sessionId ->
                                navigator.push(PrintImageEditorScreen(sessionId))
                            },
                        )
                    } finally {
                        isPreparing = false
                    }
                }
            }
        }

        // Print 类型的图片选择器（经过编辑器）
        val printImagePicker = rememberFilePickerLauncher(
            type = galleryImagePickerType(EDITOR_IMAGE_EXTENSIONS),
        ) { image ->
            if (image != null && !isPreparing) {
                coroutineScope.launch {
                    isPreparing = true
                    try {
                        val source = readSelectedImage(image.name) {
                            image.readBoundedBytes(PrintImageLimits.MAX_FILE_BYTES)
                        }.getOrElse {
                            val message = if (it is PrintImageFailure.FileTooLarge) {
                                locale.printEditorFileTooLarge
                            } else {
                                locale.printEditorReadFailed.replace(
                                    "%s",
                                    it.message.orEmpty().ifBlank { locale.unknown },
                                )
                            }
                            SharedFlowCentre.toastText.emit(
                                ToastText.Error(message)
                            )
                            return@launch
                        }
                        val preparedSources = printImageProcessor
                            .preparePrint(source)
                            .getOrElse { failure ->
                                if (failure is CancellationException) throw failure
                                val message = (failure as? PrintImageFailure)
                                    ?.localizedMessage(locale)
                                    ?: locale.printEditorDecodeFailed
                                SharedFlowCentre.toastText.emit(ToastText.Error(message))
                                return@launch
                            }
                        handoffPreparedImageToEditor(
                            source = preparedSources.original.source,
                            prepared = preparedSources.original.prepared,
                            croppedSource = preparedSources.cropped,
                            sessionStore = editorSessionStore,
                            push = { sessionId ->
                                navigator.push(PrintImageEditorScreen(sessionId))
                            },
                        )
                    } finally {
                        isPreparing = false
                    }
                }
            }
        }

        Box(modifier = Modifier.fillMaxSize()) {
            val isRefreshing = if (isPrint) galleryScreenModel.isRefreshingPrints else galleryScreenModel.isRefreshingByTag(tagType)
            RefreshBox(
                isRefreshing = isRefreshing,
                doRefresh = { if (isPrint) galleryScreenModel.refreshPrints() else galleryScreenModel.refreshFiles(tagType) }
            ) {
                if (isPrint) {
                    PrintContent(galleryScreenModel)
                } else {
                    FileContent(galleryScreenModel)
                }
                // 自动加载不再把内容顶下来露出指示器：还没有内容时在中间放一个
                ListStateOverlay(
                    isEmpty = if (isPrint) galleryScreenModel.prints.isEmpty() else galleryScreenModel.getFilesByTag(tagType).isEmpty(),
                    isLoading = isRefreshing,
                )
            }

            // 选中时为红色删除按钮，否则为上传按钮
            val hasSelection = galleryScreenModel.hasSelection(tagType)
            Row(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    // 网格铺到屏幕底，悬浮按钮自己让开系统导航条
                    .padding(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 16.dp + getInsetPadding(WindowInsets::getBottom)),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AppFloatingActionButton(
                    onClick = {
                        if (hasSelection) {
                            // 删除选中项
                            if (isPrint) {
                                galleryScreenModel.deleteSelectedPrints(
                                    deletingMessage = locale.galleryTabDeleting,
                                    successMessage = locale.galleryTabDeleteSuccess,
                                    failedMessagePrefix = locale.galleryTabDeleteFailed,
                                )
                            } else {
                                galleryScreenModel.deleteSelectedFiles(
                                    tagType = tagType,
                                    deletingMessage = locale.galleryTabDeleting,
                                    successMessage = locale.galleryTabDeleteSuccess,
                                    failedMessagePrefix = locale.galleryTabDeleteFailed,
                                )
                            }
                        } else if (!isPreparing && isVrcPlus) {
                            if (isPrint) printImagePicker.launch() else simpleImagePicker.launch()
                        }
                    },
                    containerColor = when {
                        hasSelection -> AppTheme.colors.destructive
                        isVrcPlus -> AppTheme.colors.tintSoft
                        else -> AppTheme.colors.fill
                    },
                    contentColor = when {
                        hasSelection -> AppTheme.colors.onDestructive
                        isVrcPlus -> AppTheme.colors.onTintSoft
                        else -> AppTheme.colors.secondaryLabel.copy(alpha = 0.38f)
                    },
                ) {
                    if (isPreparing) {
                        AppActivityIndicator(
                            modifier = Modifier.size(24.dp),
                        )
                    } else if (hasSelection) {
                        AppIcon(
                            imageVector = AppIcons.Delete,
                            contentDescription = locale.galleryTabDelete,
                        )
                    } else {
                        AppIcon(
                            imageVector = AppIcons.Publish,
                            contentDescription = if (isVrcPlus) {
                                locale.galleryTabUploadImage
                            } else {
                                locale.galleryTabVrcPlusRequired
                            },
                        )
                    }
                }
            }
        }
    }

    @Composable
    private fun PrintContent(galleryScreenModel: GalleryScreenModel) {
        val prints = galleryScreenModel.prints
        if (prints.isEmpty() && !galleryScreenModel.isRefreshingPrints) {
            EmptyContent(message = strings.galleryTabNoFiles.replace("%s", title))
        } else {
            PrintGrid(prints, galleryScreenModel)
        }
    }

    @Composable
    private fun FileContent(galleryScreenModel: GalleryScreenModel) {
        val files = galleryScreenModel.getFilesByTag(tagType)
        if (files.isEmpty() && !galleryScreenModel.isRefreshingByTag(tagType)) {
            EmptyContent(message = strings.galleryTabNoFiles.replace("%s", title))
        } else {
            GalleryGrid(files, tagType, galleryScreenModel)
        }
    }

    /**
     * 拍立得网格展示
     */
    @Composable
    private fun PrintGrid(
        prints: List<PrintData>,
        galleryScreenModel: GalleryScreenModel,
    ) {
        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = 160.dp),
            contentPadding = PaddingValues(
                start = 8.dp,
                top = 8.dp,
                end = 8.dp,
                bottom = 8.dp + getInsetPadding(WindowInsets::getBottom),
            ),
            verticalArrangement = Arrangement.spacedBy(3.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.fillMaxSize()
        ) {
            items(
                items = prints,
                key = { it.id },
            ) { print ->
                PrintItem(print, galleryScreenModel)
            }
        }
    }

    @OptIn(ExperimentalFoundationApi::class, ExperimentalSharedTransitionApi::class)
    @Composable
    private fun PrintItem(
        print: PrintData,
        galleryScreenModel: GalleryScreenModel,
    ) {
        val imageUrl = print.files?.image ?: ""
        val (dialogContent, setDialogContent) = LocationDialogContent.current
        val selected = galleryScreenModel.isSelected(FileTagType.Print, print.id)
        val photoPainter = rememberPrintPhotoPainter(imageUrl)
        val transitionKey = LocalSharedDialogTransitionKey.current
        val printTransitionProgress = if (transitionKey == print.id) {
            LocalSharedDialogTransitionProgress.current
        } else {
            0f
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .aspectRatio(16f / 9f),
        ) {
            AnimatedVisibility(dialogContent == null || (dialogContent as? ImagePreviewDialog)?.fileId != print.id) {
                PrintSharedPhoto(
                    key = print.id,
                    progress = printTransitionProgress,
                    animatedVisibilityScope = this@AnimatedVisibility,
                    modifier = Modifier
                        .fillMaxSize()
                        .combinedClickable(
                            onClick = {
                                if (galleryScreenModel.hasSelection(FileTagType.Print)) {
                                    galleryScreenModel.toggleSelection(FileTagType.Print, print.id)
                                } else {
                                    setDialogContent(ImagePreviewDialog(print.id, print.id, ".png", imageUrl))
                                }
                            },
                            onLongClick = {
                                galleryScreenModel.toggleSelection(FileTagType.Print, print.id)
                            },
                        ),
                ) {
                    PrintPhotoImage(
                        painter = photoPainter,
                        contentDescription = print.id,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
            // 选中状态覆盖层
            if (selected) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.3f))
                        .clip(AppShapes.m)
                        .clickable {
                            galleryScreenModel.toggleSelection(FileTagType.Print, print.id)
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    AppIcon(
                        imageVector = AppIcons.CheckCircle,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(36.dp),
                    )
                }
            }
        }
    }

    @Composable
    private fun GalleryGrid(
        files: List<FileData>,
        tagType: FileTagType,
        galleryScreenModel: GalleryScreenModel,
    ) {
        val minimumCellSize = when (tagType) {
            FileTagType.Gallery, FileTagType.AvatarImage, FileTagType.WorldImage,
            FileTagType.Print -> 160.dp
            FileTagType.Emoji, FileTagType.Sticker -> 104.dp
            FileTagType.Icon -> 80.dp
        }
        // 根据文件类型设置不同的宽高比
        val aspectRatio = when (tagType) {
            FileTagType.Icon -> 1.0f  // 圆形展示，使用1:1比例
            FileTagType.Gallery, FileTagType.AvatarImage, FileTagType.WorldImage,
            FileTagType.Print -> 16f / 9f  // 16:9比例
            FileTagType.Emoji, FileTagType.Sticker -> 1.0f  // 正方形展示，使用1:1比例
        }
        // 根据文件类型设置不同的形状
        val shape = when (tagType) {
            FileTagType.Icon -> CircleShape  // 圆形展示
            else -> AppShapes.m  // 其他类型使用默认的medium形状
        }
        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = minimumCellSize),
            contentPadding = PaddingValues(
                start = 8.dp,
                top = 8.dp,
                end = 8.dp,
                bottom = 8.dp + getInsetPadding(WindowInsets::getBottom),
            ),
            verticalArrangement = Arrangement.spacedBy(3.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.fillMaxSize()
        ) {
            items(
                items = files,
                key = { it.id },
            ) { file ->
                GalleryItem(file, tagType, galleryScreenModel, aspectRatio, shape)
            }
        }
    }

    @OptIn(ExperimentalSharedTransitionApi::class, ExperimentalFoundationApi::class)
    @Composable
    private fun GalleryItem(
        file: FileData,
        tagType: FileTagType,
        galleryScreenModel: GalleryScreenModel,
        aspectRatio: Float = 1f,
        shape: Shape = AppShapes.m
    ) {
        val (dialogContent, setDialogContent) = LocationDialogContent.current
        val selected = galleryScreenModel.isSelected(tagType, file.id)
        val spriteSpec = if (tagType == FileTagType.Emoji) {
            galleryScreenModel.spriteSpecOf(file)
        } else {
            null
        }
        val frameIndexState = rememberSpriteFrameIndex(spec = spriteSpec)
        val platformContext = koinInject<coil3.PlatformContext>()

        Box(
            modifier = Modifier
                .fillMaxSize()
                .aspectRatio(aspectRatio),
        ) {
            // 获取最新版本的图片URL
            val latestVersion = file.versions.filterNot { it.deleted }.maxByOrNull { it.version }
                ?: file.versions.maxByOrNull { it.version }
            val requestedSize = if (spriteSpec != null) {
                io.github.vrcmteam.vrcm.network.api.files.data.EmojiSpriteSpec.recommendedImageSize(spriteSpec.gridSize)
            } else {
                256
            }
            val imageUrl = if (latestVersion != null) {
                FileApi.convertFileUrl(file.id, requestedSize)
            } else {
                ""
            }
            val imageModel: Any = if (spriteSpec != null && imageUrl.isNotEmpty()) {
                remember(imageUrl, platformContext) {
                    coil3.request.ImageRequest.Builder(platformContext)
                        .data(imageUrl)
                        .size(coil3.size.Size.ORIGINAL)
                        .precision(coil3.size.Precision.EXACT)
                        .build()
                }
            } else {
                imageUrl
            }
            val spriteTransform = remember(spriteSpec, frameIndexState) {
                { state: coil3.compose.AsyncImagePainter.State ->
                    if (spriteSpec != null && state is coil3.compose.AsyncImagePainter.State.Success) {
                        state.copy(
                            painter = AnimatedSpritePainter(
                                delegate = state.painter,
                                spec = spriteSpec,
                                frameIndex = { frameIndexState.value },
                            ),
                        )
                    } else {
                        state
                    }
                }
            }
            AnimatedVisibility(dialogContent == null || (dialogContent as? ImagePreviewDialog)?.fileId != file.id) {
                SubcomposeAsyncImage(
                    model = imageModel,
                    contentDescription = null,
                    imageLoader = koinInject<ImageLoader>(),
                    transform = spriteTransform,
                    contentScale = if (spriteSpec != null) ContentScale.Fit else ContentScale.Crop,
                    alignment = Alignment.Center,
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(shape)
                        .sharedBoundsBy(
                            file.id,
                            sharedTransitionScope = LocalSharedTransitionDialogScope.current,
                            animatedVisibilityScope = this@AnimatedVisibility,
                            renderInOverlayDuringTransition = true,
                        )
                        .combinedClickable(
                            onClick = {
                                if (galleryScreenModel.hasSelection(tagType)) {
                                    galleryScreenModel.toggleSelection(tagType, file.id)
                                } else {
                                    setDialogContent(
                                        ImagePreviewDialog(
                                            fileId = file.id,
                                            fileName = file.name,
                                            fileExtension = file.extension,
                                            fileVersion = latestVersion?.version,
                                            spriteGridSize = spriteSpec?.gridSize ?: 1,
                                            spriteSpec = spriteSpec,
                                            animationStyle = file.animationStyle,
                                        ),
                                    )
                                }
                            },
                            onLongClick = { galleryScreenModel.toggleSelection(tagType, file.id) },
                        ),
                    loading = {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            AppActivityIndicator(
                                modifier = Modifier.size(24.dp)
                            )
                        }
                    },
                    error = {
                        Column(
                            modifier = Modifier.fillMaxSize(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            AppText(
                                text = strings.galleryTabLoadFailed,
                                style = AppTheme.type.caption1,
                                color = AppTheme.colors.destructive
                            )
                        }
                    }
                )
            }
            // 动态表情角标：固定小尺寸圆形图标，避免大字体下遮挡主体内容。
            if (spriteSpec != null && !selected) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(6.dp)
                        .size(20.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.62f)),
                    contentAlignment = Alignment.Center,
                ) {
                    AppIcon(
                        imageVector = AppIcons.Play,
                        contentDescription = strings.emojiSpriteBadge,
                        tint = Color.White,
                        modifier = Modifier.size(11.dp),
                    )
                }
            }
            // 选中状态覆盖层
            if (selected) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.3f))
                        .clip(shape)
                        .clickable { galleryScreenModel.toggleSelection(tagType, file.id) },
                    contentAlignment = Alignment.Center,
                ) {
                    AppIcon(
                        imageVector = AppIcons.CheckCircle,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(36.dp),
                    )
                }
            }
        }
    }

    companion object {
        private val EDITOR_IMAGE_EXTENSIONS = listOf("jpg", "jpeg", "png", "heic", "heif")

        data object Icon : GalleryTabPager(FileTagType.Icon)
        data object Emoji : GalleryTabPager(FileTagType.Emoji)
        data object Sticker : GalleryTabPager(FileTagType.Sticker)
        data object Gallery : GalleryTabPager(FileTagType.Gallery)

        data object Print : GalleryTabPager(FileTagType.Print)
    }
}
