package io.github.vrcmteam.vrcm.presentation.compoments

import androidx.compose.animation.core.*
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import coil3.memory.MemoryCache
import coil3.request.ImageRequest
import coil3.request.crossfade
import coil3.size.Precision
import coil3.size.Size
import io.github.vrcmteam.vrcm.presentation.designsystem.AppTheme
import org.koin.compose.koinInject

internal fun createAImageRequest(
    platformContext: PlatformContext,
    imageUrl: String,
    loadOriginalSize: Boolean,
    cachedPlaceholderKey: String?,
    memoryCacheKey: String? = null,
    crossfadeEnabled: Boolean = true,
): ImageRequest = ImageRequest.Builder(platformContext)
    .data(imageUrl)
    .apply {
        memoryCacheKey
            ?.takeIf { it.isNotBlank() }
            ?.let(::memoryCacheKey)
        cachedPlaceholderKey
            ?.takeIf { it.isNotBlank() }
            ?.let(::placeholderMemoryCacheKey)
        if (loadOriginalSize) {
            size(Size.ORIGINAL)
            precision(Precision.EXACT)
        }
        if (crossfadeEnabled) {
            crossfade(600)
        } else {
            crossfade(false)
        }
    }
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
    memoryCacheKey: String? = null,
    spriteGridSize: Int = 1,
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
    // 共享转场目标页若已在 Coil 内存缓存中命中源页占位图，则跳过闪烁动画与 600ms 淡入，首帧直接出图无重载感。
    val hasMemoryPlaceholder = remember(imageData, cachedPlaceholderKey, memoryCacheKey, imageLoader) {
        val cache = imageLoader.memoryCache ?: return@remember false
        val placeholderHit = cachedPlaceholderKey
            ?.takeIf { it.isNotBlank() }
            ?.let { cache[MemoryCache.Key(it)] != null } == true
        val directHit = memoryCacheKey
            ?.takeIf { it.isNotBlank() }
            ?.let { cache[MemoryCache.Key(it)] != null } == true
        placeholderHit || directHit
    }
    val isLoading = remember(imageData, hasMemoryPlaceholder) { mutableStateOf(!hasMemoryPlaceholder) }
    // 雪碧图必须解码完整分辨率再裁剪首帧，否则 Coil 按缩略图容器降采样会导致首帧模糊。
    val effectiveLoadOriginalSize = loadOriginalSize || spriteGridSize > 1
    val imageRequest: Any? =
        when (imageData) {
            is String -> remember(
                imageData,
                effectiveLoadOriginalSize,
                cachedPlaceholderKey,
                memoryCacheKey,
                hasMemoryPlaceholder,
            ) {
                createAImageRequest(
                    platformContext = platformContext,
                    imageUrl = imageData,
                    loadOriginalSize = effectiveLoadOriginalSize,
                    cachedPlaceholderKey = cachedPlaceholderKey,
                    memoryCacheKey = memoryCacheKey,
                    crossfadeEnabled = !hasMemoryPlaceholder,
                )
            }
            is ImageRequest -> imageData
            else -> imageData
        }

    // 选择合适的闪烁动画颜色
    val background = AppTheme.colors.fill
    val shimmer = AppTheme.colors.secondaryGroupedBackground.copy(alpha = 0.5f)
    val effectivePlaceholder = if (isLoading.value || imageRequest != null) null else placeholder

    if (spriteGridSize > 1) {
        val spriteTransform = remember(spriteGridSize, error, effectivePlaceholder) {
            { state: AsyncImagePainter.State ->
                when (state) {
                    is AsyncImagePainter.State.Success -> state.copy(
                        painter = FirstFrameSpritePainter(state.painter, spriteGridSize),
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
                    is AsyncImagePainter.State.Loading -> if (!hasMemoryPlaceholder) isLoading.value = true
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
            onLoading = { if (!hasMemoryPlaceholder) isLoading.value = true },
            onSuccess = { isLoading.value = false },
            onError = { isLoading.value = false },
        )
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
