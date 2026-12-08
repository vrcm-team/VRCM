package io.github.vrcmteam.vrcm.presentation.screens.meetup.animation

import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import coil3.ImageLoader
import coil3.compose.AsyncImage
import io.github.vrcmteam.vrcm.service.meetup.DecorationRenderMode
import io.github.vrcmteam.vrcm.service.meetup.ResolvedDecoration
import io.github.vrcmteam.vrcm.storage.meetup.MeetupCardAssetStore
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.compose.koinInject

/** 装饰当前可绘制的画面：动画的某一帧，或静态回退图。 */
sealed interface DecorationVisual {
    data class Frame(val bitmap: ImageBitmap) : DecorationVisual

    data class Static(val model: String) : DecorationVisual
}

/**
 * 延迟读取的装饰渲染状态：
 * - [hasVisual] 只在装饰有无/失败变化时改变，可供父布局决定描边切口或占位；
 * - 逐帧变化的 [visualState] 仅在叶子组件 [DecorationVisualImage] 内读取，
 *   避免 WebP 30-60fps 帧刷新触发整页脚手架或抽屉重组。
 */
@Stable
class DecorationVisualState internal constructor(
    val hasVisual: Boolean,
    internal val visualState: State<DecorationVisual?>,
)

/**
 * 官方 Profile Decoration 播放器（延迟帧读取版）：
 * - [enabled] 控制是否展示装饰；[playing] 控制是否允许解码与推进帧（用于抽屉收起、共享元素转场或滚出可视区时暂停）；
 * - Animated 资产的读盘与解码均在 [Dispatchers.IO] 执行，不阻塞主线程；
 * - 仅在 Lifecycle RESUMED 且 [enabled] && [playing] 时推进帧，离开组合释放全部帧与解码器。
 */
@Composable
fun rememberDecorationVisualState(
    decoration: ResolvedDecoration?,
    enabled: Boolean = true,
    playing: Boolean = true,
): DecorationVisualState {
    val assetStore: MeetupCardAssetStore = koinInject()
    val decoder: AnimatedWebpDecoder = koinInject()
    val lifecycleOwner = LocalLifecycleOwner.current
    // 播放器只跟着素材走：暂停或转场时不销毁解码器，恢复时就地续播。
    val animatedAsset = decoration
        ?.takeIf { it.mode == DecorationRenderMode.Animated }
        ?.asset
    val frameBitmapState = remember(animatedAsset) { mutableStateOf<ImageBitmap?>(null) }
    var animationFailed by remember(animatedAsset) { mutableStateOf(false) }
    val playback = remember(animatedAsset) { DecorationPlayback() }
    val playbackActive by rememberUpdatedState(enabled && playing)
    var isResumed by remember(lifecycleOwner) {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
    }

    LaunchedEffect(animatedAsset) {
        val asset = animatedAsset ?: return@LaunchedEffect
        // 被替换的帧不能在解码线程立即关闭：显示列表可能仍引用旧位图
        //（Android 上表现为 "trying to use a recycled bitmap"）。
        // 等两个 Choreographer 帧、让重组与重录制完成后再关闭。
        launch {
            for (frame in playback.retiredFrames) {
                withFrameNanos {}
                withFrameNanos {}
                frame.close()
            }
        }
        // 抽屉未打开、页面正处于共享元素转场或退到后台时，延后到可见且静止后再读盘解码，避免抢占转场帧率。
        snapshotFlow { playbackActive && isResumed }.first { it }
        val animation = try {
            withContext(Dispatchers.IO) {
                val bytes = assetStore.read(asset)
                decoder.decode(bytes)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            animationFailed = true
            return@LaunchedEffect
        }
        playback.attach(animation)
        animation.start(
            onFrame = { frame -> playback.push(frame)?.let { frameBitmapState.value = it } },
            onError = {
                // 运行期失败只暂停并切静态回退；帧统一在离开组合时释放。
                playback.pause()
                animationFailed = true
            },
        )
        if (!playbackActive || !isResumed) {
            animation.pause()
        }
    }
    // 关掉开关或转场中只停帧，不动播放器；重新可见时就地续播。
    LaunchedEffect(animatedAsset, enabled, playing, isResumed) {
        if (animatedAsset == null) return@LaunchedEffect
        if (enabled && playing && isResumed) {
            playback.resume()
        } else {
            playback.pause()
        }
    }
    DisposableEffect(animatedAsset, lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                // 应用回前台时，被开关关掉或处于暂停态的装饰不该跟着恢复播放。
                Lifecycle.Event.ON_RESUME -> {
                    isResumed = true
                    if (playbackActive) playback.resume()
                }
                Lifecycle.Event.ON_PAUSE -> {
                    isResumed = false
                    playback.pause()
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            playback.release()
        }
    }

    val asset = decoration?.asset
    val staticModel = remember(decoration, enabled, animationFailed) {
        when {
            !enabled || decoration == null || asset == null -> null
            decoration.mode == DecorationRenderMode.Unavailable -> null
            decoration.mode == DecorationRenderMode.Static -> assetStore.model(asset)
            else -> decoration.staticFallback?.let(assetStore::model)
        }
    }
    val visualState = remember(decoration, enabled, animationFailed, staticModel, frameBitmapState) {
        derivedStateOf {
            when {
                !enabled || decoration == null || asset == null -> null
                decoration.mode == DecorationRenderMode.Unavailable -> null
                decoration.mode == DecorationRenderMode.Static -> staticModel?.let(DecorationVisual::Static)
                animationFailed -> staticModel?.let(DecorationVisual::Static)
                else -> frameBitmapState.value?.let(DecorationVisual::Frame)
                    ?: staticModel?.let(DecorationVisual::Static)
            }
        }
    }
    val hasVisual = enabled && decoration != null && asset != null &&
        decoration.mode != DecorationRenderMode.Unavailable &&
        (!animationFailed || staticModel != null)
    return remember(hasVisual, visualState) {
        DecorationVisualState(hasVisual = hasVisual, visualState = visualState)
    }
}

/**
 * 官方 Profile Decoration 播放器（直接返回当前画面的兼容封装）。
 * 需要避免父布局逐帧重组时，优先使用 [rememberDecorationVisualState]。
 */
@Composable
fun rememberDecorationVisual(
    decoration: ResolvedDecoration?,
    enabled: Boolean = true,
): DecorationVisual? = rememberDecorationVisualState(
    decoration = decoration,
    enabled = enabled,
    playing = true,
).visualState.value

/** 纯渲染：仅在叶子节点读取 [state] 的当前帧，避免驱动外层容器逐帧重组。 */
@Composable
fun DecorationVisualImage(
    state: DecorationVisualState,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Fit,
    alignment: Alignment = Alignment.Center,
) {
    DecorationVisualImage(
        visual = state.visualState.value,
        modifier = modifier,
        contentScale = contentScale,
        alignment = alignment,
    )
}

/** 纯渲染：画面由 [rememberDecorationVisual] 在上层维护，这里只负责画出来。 */
@Composable
fun DecorationVisualImage(
    visual: DecorationVisual?,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Fit,
    alignment: Alignment = Alignment.Center,
) {
    when (visual) {
        null -> Unit
        is DecorationVisual.Frame -> Image(
            bitmap = visual.bitmap,
            contentDescription = null,
            contentScale = contentScale,
            alignment = alignment,
            modifier = modifier,
        )
        is DecorationVisual.Static -> AsyncImage(
            model = visual.model,
            contentDescription = null,
            imageLoader = koinInject<ImageLoader>(),
            contentScale = contentScale,
            alignment = alignment,
            modifier = modifier,
        )
    }
}

/**
 * 播放器与帧的所有权边界。帧在解码线程到达，被替换的帧进入退休队列，
 * 由 UI 侧协程延迟关闭；[release] 后到达的帧立即关闭。
 */
private class DecorationPlayback {
    private val lock = SynchronizedObject()
    private val retired = Channel<OwnedAnimationFrame>(Channel.UNLIMITED)
    private var current: OwnedAnimationFrame? = null
    private var animation: DecodedAnimation? = null
    private var released = false

    /** 供 UI 侧退休协程消费的旧帧。 */
    val retiredFrames: Channel<OwnedAnimationFrame> get() = retired

    fun attach(animation: DecodedAnimation) {
        synchronized(lock) {
            if (released) {
                animation.close()
                return
            }
            this.animation = animation
        }
    }

    /** 接管新帧并把旧帧移入退休队列；释放后返回 null 且立即关闭来帧。 */
    fun push(frame: OwnedAnimationFrame): ImageBitmap? = synchronized(lock) {
        if (released) {
            frame.close()
            return@synchronized null
        }
        current?.let { previous ->
            if (retired.trySend(previous).isFailure) previous.close()
        }
        current = frame
        frame.bitmap
    }

    fun pause() {
        synchronized(lock) { animation }?.pause()
    }

    fun resume() {
        synchronized(lock) { animation }?.resume()
    }

    fun release() {
        val lastFrame = synchronized(lock) {
            released = true
            animation?.close()
            animation = null
            current.also { current = null }
        }
        retired.close()
        // 帧的 close 幂等：与退休协程竞争关闭同一帧是安全的。
        while (true) {
            val frame = retired.tryReceive().getOrNull() ?: break
            frame.close()
        }
        lastFrame?.close()
    }
}
