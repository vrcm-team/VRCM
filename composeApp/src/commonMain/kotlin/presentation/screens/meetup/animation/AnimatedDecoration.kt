package io.github.vrcmteam.vrcm.presentation.screens.meetup.animation

import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.RememberObserver
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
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
import io.github.vrcmteam.vrcm.storage.meetup.MeetupAssetRef
import io.github.vrcmteam.vrcm.storage.meetup.MeetupCardAssetStore
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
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
 * 官方 Profile Decoration 播放器（延迟帧读取 + 跨页面引用计数复用版）：
 * - [enabled] 控制是否展示装饰；[playing] 控制是否允许解码与推进帧（用于抽屉收起、共享元素转场或滚出可视区时暂停）；
 * - 同一素材在抽屉与资料页间共享同一份解码实例与当前帧，转场放大时首帧即可续画，不重新读盘、不重新解码；
 * - Animated 资产的读盘与解码均在 [Dispatchers.IO] 执行，不阻塞主线程；
 * - 仅在 Lifecycle RESUMED 且存在活跃订阅者时推进帧；当最后一个订阅者离开组合时释放全部帧与解码器。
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
    val animatedAsset = decoration
        ?.takeIf { it.mode == DecorationRenderMode.Animated }
        ?.asset
    val subscriberToken = remember { Any() }
    val lease = remember(animatedAsset, assetStore, decoder) {
        animatedAsset?.let { asset ->
            SharedDecorationLease(
                pool = DefaultSharedDecorationPool,
                key = SharedDecorationKey(asset, assetStore, decoder),
            )
        }
    }
    val sharedEntry = lease?.entry
    val playbackActive by rememberUpdatedState(enabled && playing)
    var isResumed by remember(lifecycleOwner) {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
    }

    // 被替换的旧帧由存活的 Compose 订阅者等待两个 Choreographer 帧后再关闭，
    // 避免 Android 显示列表仍引用旧位图时触发 "trying to use a recycled bitmap"。
    LaunchedEffect(sharedEntry) {
        val entry = sharedEntry ?: return@LaunchedEffect
        for (frame in entry.playback.retiredFrames) {
            withFrameNanos {}
            withFrameNanos {}
            frame.close()
        }
    }
    // 抽屉未打开、转场中或切后台时只暂停本订阅者，不销毁共享播放器；恢复时就地续播。
    LaunchedEffect(sharedEntry, enabled, playing, isResumed) {
        val entry = sharedEntry ?: return@LaunchedEffect
        entry.setSubscriberActive(subscriberToken, enabled && playing && isResumed)
    }
    DisposableEffect(sharedEntry, lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    isResumed = true
                    sharedEntry?.setSubscriberActive(subscriberToken, playbackActive)
                }
                Lifecycle.Event.ON_PAUSE -> {
                    isResumed = false
                    sharedEntry?.setSubscriberActive(subscriberToken, false)
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            sharedEntry?.setSubscriberActive(subscriberToken, false)
        }
    }

    val asset = decoration?.asset
    val animationFailed = sharedEntry?.animationFailedState?.value == true
    val staticModel = remember(decoration, enabled, animationFailed) {
        when {
            !enabled || decoration == null || asset == null -> null
            decoration.mode == DecorationRenderMode.Unavailable -> null
            decoration.mode == DecorationRenderMode.Static -> assetStore.model(asset)
            else -> decoration.staticFallback?.let(assetStore::model)
        }
    }
    val visualState = remember(decoration, enabled, animationFailed, staticModel, sharedEntry) {
        derivedStateOf {
            when {
                !enabled || decoration == null || asset == null -> null
                decoration.mode == DecorationRenderMode.Unavailable -> null
                decoration.mode == DecorationRenderMode.Static -> staticModel?.let(DecorationVisual::Static)
                animationFailed -> staticModel?.let(DecorationVisual::Static)
                else -> sharedEntry?.frameBitmapState?.value?.let(DecorationVisual::Frame)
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

internal data class SharedDecorationKey(
    val asset: MeetupAssetRef,
    val assetStore: MeetupCardAssetStore,
    val decoder: AnimatedWebpDecoder,
)

internal class SharedDecorationPool {
    private val lock = SynchronizedObject()
    private val entries = mutableMapOf<SharedDecorationKey, SharedDecorationEntry>()

    fun acquire(key: SharedDecorationKey): SharedDecorationEntry = synchronized(lock) {
        entries.getOrPut(key) { SharedDecorationEntry(key) }.also { it.refCount++ }
    }

    fun release(entry: SharedDecorationEntry) {
        val shouldDispose = synchronized(lock) {
            entry.refCount = (entry.refCount - 1).coerceAtLeast(0)
            if (entry.refCount == 0 && entries[entry.key] === entry) {
                entries.remove(entry.key)
                true
            } else {
                false
            }
        }
        if (shouldDispose) {
            entry.dispose()
        }
    }

    internal fun activeEntryCount(): Int = synchronized(lock) { entries.size }
}

internal class SharedDecorationEntry(
    val key: SharedDecorationKey,
) {
    private val controlLock = SynchronizedObject()
    private val activeSubscribers = mutableSetOf<Any>()
    private val decodeScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var decodeStarted = false
    private var disposed = false

    internal var refCount: Int = 0
    internal val playback = DecorationPlayback()
    internal val frameBitmapState = mutableStateOf<ImageBitmap?>(null)
    internal val animationFailedState = mutableStateOf(false)

    fun setSubscriberActive(subscriberToken: Any, active: Boolean) {
        var shouldStartDecode = false
        var shouldResume = false
        var shouldPause = false
        synchronized(controlLock) {
            if (disposed) return
            if (active) {
                activeSubscribers.add(subscriberToken)
                if (!decodeStarted) {
                    decodeStarted = true
                    shouldStartDecode = true
                } else {
                    shouldResume = true
                }
            } else {
                activeSubscribers.remove(subscriberToken)
                if (activeSubscribers.isEmpty()) {
                    shouldPause = true
                }
            }
        }
        when {
            shouldStartDecode -> startDecode()
            shouldResume -> playback.resume()
            shouldPause -> playback.pause()
        }
    }

    private fun startDecode() {
        decodeScope.launch {
            val animation = try {
                val bytes = key.assetStore.read(key.asset)
                key.decoder.decode(bytes)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                animationFailedState.value = true
                return@launch
            }
            playback.attach(animation)
            animation.start(
                onFrame = { frame -> playback.push(frame)?.let { frameBitmapState.value = it } },
                onError = {
                    playback.pause()
                    animationFailedState.value = true
                },
            )
            val shouldPauseNow = synchronized(controlLock) {
                disposed || activeSubscribers.isEmpty()
            }
            if (shouldPauseNow) {
                playback.pause()
            }
        }
    }

    fun dispose() {
        synchronized(controlLock) {
            if (disposed) return
            disposed = true
            activeSubscribers.clear()
        }
        decodeScope.cancel()
        playback.release()
    }
}

private class SharedDecorationLease(
    private val pool: SharedDecorationPool,
    key: SharedDecorationKey,
) : RememberObserver {
    private val lock = SynchronizedObject()
    private var released = false
    val entry: SharedDecorationEntry = pool.acquire(key)

    override fun onRemembered() = Unit

    override fun onForgotten() = releaseOnce()

    override fun onAbandoned() = releaseOnce()

    private fun releaseOnce() {
        val shouldRelease = synchronized(lock) {
            if (released) false else {
                released = true
                true
            }
        }
        if (shouldRelease) {
            pool.release(entry)
        }
    }
}

private val DefaultSharedDecorationPool = SharedDecorationPool()

/**
 * 播放器与帧的所有权边界。帧在解码线程到达，被替换的帧进入退休队列，
 * 由 UI 侧协程延迟关闭；[release] 后到达的帧立即关闭。
 */
internal class DecorationPlayback {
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
