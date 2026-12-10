package io.github.vrcmteam.vrcm.presentation.compoments

import androidx.compose.animation.core.*
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size as ComposeSize
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import coil3.request.ImageRequest
import coil3.request.crossfade
import coil3.size.Precision
import coil3.size.Size
import io.github.vrcmteam.vrcm.network.api.files.data.EmojiSpriteSpec
import io.github.vrcmteam.vrcm.presentation.designsystem.AppTheme
import org.koin.compose.koinInject

internal fun createAImageRequest(
    platformContext: PlatformContext,
    imageUrl: String,
    loadOriginalSize: Boolean,
    cachedPlaceholderKey: String?,
): ImageRequest = ImageRequest.Builder(platformContext)
    .data(imageUrl)
    .apply {
        cachedPlaceholderKey
            ?.takeIf { it.isNotBlank() }
            ?.let(::placeholderMemoryCacheKey)
        if (loadOriginalSize) {
            size(Size.ORIGINAL)
            precision(Precision.EXACT)
        }
    }
    .crossfade(600)
    .build()

/**
 * 闪烁效果修饰符 - 使用drawWithCache确保动画速度与组件大小一致
 */
@Composable
fun Modifier.shimmerEffect(
    isLoading: Boolean = true,
    shimmerColor: Color = AppTheme.colors.fill,
    backgroundColor: Color = AppTheme.colors.secondaryGroupedBackground.copy(alpha = 0.3f),
    shape: Shape = RectangleShape
): Modifier = composed {
    if (isLoading) {
        val shimmerAnimatable = rememberInfiniteTransition(label = "shimmer")
        val progress by shimmerAnimatable.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 800, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "shimmer_animation"
        )
        
        drawWithCache {
            val gradientWidth = this.size.width * 0.4f // 增加渐变宽度为控件宽度的40%
            val startX = -gradientWidth + (this.size.width + 2 * gradientWidth) * progress
            
            // 创建渐变brush
            val brush = Brush.linearGradient(
                colors = listOf(
                    backgroundColor,
                    shimmerColor,
                    backgroundColor
                ),
                start = Offset(startX, 0f),
                end = Offset(startX + gradientWidth, this.size.height)
            )

            onDrawBehind {
                drawRect(brush)
            }
        }
    } else {
        this
    }
}

/**
 * Drives the active 0-based frame index for an animated VRChat emoji sprite sheet.
 *
 * Advances frames only while the host [Lifecycle] is `RESUMED` and [playing] is true;
 * respects `AppTheme.a11y.reduceMotion` unless [ignoreReduceMotion] is explicitly enabled.
 */
@Composable
fun rememberSpriteFrameIndex(
    spec: EmojiSpriteSpec?,
    playing: Boolean = true,
    ignoreReduceMotion: Boolean = false,
): State<Int> {
    val frameIndex = remember { mutableIntStateOf(0) }
    val reduceMotion = AppTheme.a11y.reduceMotion
    val lifecycleOwner = LocalLifecycleOwner.current
    var isResumed by remember(lifecycleOwner) {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, _ ->
            isResumed = lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val shouldAnimate = spec != null && playing && isResumed && (ignoreReduceMotion || !reduceMotion)
    // Preserve elapsed playback offset across pause/resume while resetting whenever spec changes.
    val elapsedMillisRef = remember { LongArray(1) }
    val lastSpecRef = remember { arrayOfNulls<EmojiSpriteSpec>(1) }

    LaunchedEffect(spec, shouldAnimate) {
        if (lastSpecRef[0] != spec) {
            lastSpecRef[0] = spec
            elapsedMillisRef[0] = 0L
            frameIndex.intValue = 0
        }
        if (spec == null) {
            frameIndex.intValue = 0
            return@LaunchedEffect
        }
        if (!shouldAnimate) {
            if (!ignoreReduceMotion && reduceMotion) {
                frameIndex.intValue = 0
            }
            return@LaunchedEffect
        }
        val baseElapsedMillis = elapsedMillisRef[0]
        var startNanos = -1L
        while (true) {
            withFrameNanos { frameNanos ->
                if (startNanos < 0L) startNanos = frameNanos
                val deltaMillis = ((frameNanos - startNanos) / 1_000_000L).coerceAtLeast(0L)
                val totalElapsedMillis = baseElapsedMillis + deltaMillis
                elapsedMillisRef[0] = totalElapsedMillis
                val nextIndex = spec.frameIndexAt(totalElapsedMillis)
                if (frameIndex.intValue != nextIndex) {
                    frameIndex.intValue = nextIndex
                }
            }
        }
    }
    return frameIndex
}

@Composable
fun AImage(
    modifier: Modifier = Modifier,
    imageData: Any?,
    color: Color = AppTheme.colors.separator,
    contentDescription: String? = null,
    error: Painter? = remember(color) { ColorPainter(color) },
    placeholder: Painter? = remember(color) { ColorPainter(color) },
    contentScale: ContentScale = ContentScale.Crop,
    loadOriginalSize: Boolean = false,
    cachedPlaceholderKey: String? = null,
    spriteGridSize: Int = 1,
    spriteSpec: EmojiSpriteSpec? = null,
    animateSprite: Boolean = true,
    ignoreReduceMotion: Boolean = false,
) {
    // VRChat 用空串表示"没有图片"：交给 Coil 只会找不到能加载空地址的 fetcher 而报错，直接画兜底图。
    // 调用方自己构造的 ImageRequest 也一样（例如资料页顶栏用头像缩略图地址建的请求）
    val requestedUrl = when (imageData) {
        is String -> imageData
        is ImageRequest -> imageData.data as? String
        else -> null
    }
    if (requestedUrl != null && requestedUrl.isBlank()) {
        val fallback = error ?: placeholder
        if (fallback != null) {
            Image(painter = fallback, contentDescription = contentDescription, modifier = modifier, contentScale = contentScale)
        } else {
            Box(modifier)
        }
        return
    }
    val imageLoader: ImageLoader = koinInject()
    val platformContext = koinInject<PlatformContext>()
    val isLoading = remember(imageData) { mutableStateOf(true) }
    val effectiveGridSize = spriteSpec?.gridSize ?: spriteGridSize
    // 雪碧图必须解码完整分辨率再裁剪帧，否则 Coil 按缩略图容器降采样会导致画面模糊。
    val effectiveLoadOriginalSize = loadOriginalSize || effectiveGridSize > 1
    val imageRequest: Any? =
        when (imageData) {
            is String -> remember(imageData, effectiveLoadOriginalSize, cachedPlaceholderKey) {
                createAImageRequest(
                    platformContext = platformContext,
                    imageUrl = imageData,
                    loadOriginalSize = effectiveLoadOriginalSize,
                    cachedPlaceholderKey = cachedPlaceholderKey,
                )
            }
            is ImageRequest -> imageData
            else -> imageData
        }

    // 选择合适的闪烁动画颜色
    val background = AppTheme.colors.fill
    val shimmer = AppTheme.colors.secondaryGroupedBackground.copy(alpha = 0.5f)
    val effectivePlaceholder = if (isLoading.value || imageRequest != null) null else placeholder

    if (spriteSpec != null || effectiveGridSize > 1) {
        val frameIndexState = rememberSpriteFrameIndex(
            spec = spriteSpec,
            playing = animateSprite,
            ignoreReduceMotion = ignoreReduceMotion,
        )
        val spriteTransform = remember(spriteSpec, effectiveGridSize, frameIndexState, error, effectivePlaceholder) {
            { state: AsyncImagePainter.State ->
                when (state) {
                    is AsyncImagePainter.State.Success -> state.copy(
                        painter = if (spriteSpec != null) {
                            AnimatedSpritePainter(
                                delegate = state.painter,
                                spec = spriteSpec,
                                frameIndex = { frameIndexState.value },
                            )
                        } else {
                            FirstFrameSpritePainter(state.painter, effectiveGridSize)
                        },
                    )
                    is AsyncImagePainter.State.Error -> state.copy(painter = error)
                    is AsyncImagePainter.State.Loading -> state.copy(painter = effectivePlaceholder)
                    AsyncImagePainter.State.Empty -> state
                }
            }
        }
        AsyncImage(
            modifier = modifier.shimmerEffect(
                isLoading = isLoading.value,
                backgroundColor = background,
                shimmerColor = shimmer,
            ),
            model = imageRequest,
            contentDescription = contentDescription,
            imageLoader = imageLoader,
            transform = spriteTransform,
            onState = { state ->
                when (state) {
                    is AsyncImagePainter.State.Loading -> isLoading.value = true
                    is AsyncImagePainter.State.Success,
                    is AsyncImagePainter.State.Error -> isLoading.value = false
                    AsyncImagePainter.State.Empty -> Unit
                }
            },
            contentScale = contentScale,
        )
    } else {
        AsyncImage(
            modifier = modifier.shimmerEffect(
                isLoading = isLoading.value,
                backgroundColor = background,
                shimmerColor = shimmer,
            ),
            model = imageRequest,
            contentDescription = contentDescription,
            imageLoader = imageLoader,
            placeholder = effectivePlaceholder,
            error = error,
            contentScale = contentScale,
            onLoading = { isLoading.value = true },
            onSuccess = { isLoading.value = false },
            onError = { isLoading.value = false },
        )
    }
}

/**
 * Renders the active frame of a uniform square VRChat sprite sheet without slicing bitmaps.
 * Reading [frameIndex] inside [onDraw] keeps per-frame invalidation strictly in the draw phase.
 */
internal class AnimatedSpritePainter(
    private val delegate: Painter,
    private val spec: EmojiSpriteSpec,
    private val frameIndex: () -> Int,
) : Painter() {
    private var currentAlpha: Float = 1f
    private var currentColorFilter: ColorFilter? = null

    override val intrinsicSize: ComposeSize
        get() {
            val size = delegate.intrinsicSize
            val factor = spec.gridSize.coerceAtLeast(1)
            if (!size.isSpecified || factor <= 1) return size
            val width = if (size.width.isFinite()) size.width / factor else size.width
            val height = if (size.height.isFinite()) size.height / factor else size.height
            return ComposeSize(width, height)
        }

    override fun applyAlpha(alpha: Float): Boolean {
        currentAlpha = alpha
        return true
    }

    override fun applyColorFilter(colorFilter: ColorFilter?): Boolean {
        currentColorFilter = colorFilter
        return true
    }

    override fun DrawScope.onDraw() {
        if (size.width <= 0f || size.height <= 0f) return
        val factor = spec.gridSize.coerceAtLeast(1)
        if (factor == 1) {
            with(delegate) { draw(size, alpha = currentAlpha, colorFilter = currentColorFilter) }
            return
        }
        val activeIndex = frameIndex()
        val column = spec.frameColumn(activeIndex)
        val row = spec.frameRow(activeIndex)
        clipRect(0f, 0f, size.width, size.height) {
            translate(
                left = -column * size.width,
                top = -row * size.height,
            ) {
                with(delegate) {
                    draw(
                        size = ComposeSize(size.width * factor, size.height * factor),
                        alpha = currentAlpha,
                        colorFilter = currentColorFilter,
                    )
                }
            }
        }
    }
}

/** Crops a uniform square sprite sheet (e.g. 2x2, 4x4, 8x8) to its top-left first frame. */
internal class FirstFrameSpritePainter(
    private val delegate: Painter,
    private val gridSize: Int,
) : Painter() {
    private var currentAlpha: Float = 1f
    private var currentColorFilter: ColorFilter? = null

    override val intrinsicSize: ComposeSize
        get() {
            val size = delegate.intrinsicSize
            if (!size.isSpecified || gridSize <= 1) return size
            val width = if (size.width.isFinite()) size.width / gridSize else size.width
            val height = if (size.height.isFinite()) size.height / gridSize else size.height
            return ComposeSize(width, height)
        }

    override fun applyAlpha(alpha: Float): Boolean {
        currentAlpha = alpha
        return true
    }

    override fun applyColorFilter(colorFilter: ColorFilter?): Boolean {
        currentColorFilter = colorFilter
        return true
    }

    override fun DrawScope.onDraw() {
        if (size.width <= 0f || size.height <= 0f) return
        val factor = gridSize.coerceAtLeast(1)
        if (factor == 1) {
            with(delegate) { draw(size, alpha = currentAlpha, colorFilter = currentColorFilter) }
            return
        }
        clipRect(0f, 0f, size.width, size.height) {
            with(delegate) {
                draw(
                    size = ComposeSize(size.width * factor, size.height * factor),
                    alpha = currentAlpha,
                    colorFilter = currentColorFilter,
                )
            }
        }
    }
}
