package io.github.vrcmteam.vrcm.network.api.files.data

/** Playback loop mode for a VRChat custom animated emoji sprite sheet. */
enum class EmojiLoopStyle(val apiValue: String) {
    Linear("linear"),
    PingPong("pingpong");

    companion object {
        fun fromApiValue(raw: String?): EmojiLoopStyle =
            if (raw?.trim().equals(PingPong.apiValue, ignoreCase = true)) {
                PingPong
            } else {
                Linear
            }
    }
}

/** VRChat particle animation style applied when spawning a custom emoji in-world. */
enum class EmojiAnimationStyle(
    val apiValue: String,
    val displayName: String,
) {
    Stop("stop", "Stop"),
    Aura("aura", "Aura"),
    Bats("bats", "Bats"),
    Bees("bees", "Bees"),
    Bounce("bounce", "Bounce"),
    Cloud("cloud", "Cloud"),
    Confetti("confetti", "Confetti"),
    Crying("crying", "Crying"),
    Dislike("dislike", "Dislike"),
    Fire("fire", "Fire"),
    Idea("idea", "Idea"),
    Lasers("lasers", "Lasers"),
    Like("like", "Like"),
    Magnet("magnet", "Magnet"),
    Mistletoe("mistletoe", "Mistletoe"),
    Money("money", "Money"),
    Noise("noise", "Noise"),
    Orbit("orbit", "Orbit"),
    Pizza("pizza", "Pizza"),
    Rain("rain", "Rain"),
    Rotate("rotate", "Rotate"),
    Shake("shake", "Shake"),
    Snow("snow", "Snow"),
    Snowball("snowball", "Snowball"),
    Spin("spin", "Spin"),
    Splash("splash", "Splash"),
    Zzz("zzz", "ZZZ");

    companion object {
        fun fromApiValue(raw: String?): EmojiAnimationStyle? {
            val normalized = raw?.trim()?.lowercase()?.takeIf(String::isNotEmpty) ?: return null
            return entries.firstOrNull { it.apiValue == normalized }
        }
    }
}

/**
 * Playback contract for a VRChat animated emoji sprite sheet (`1024x1024` uniform `2x2`, `4x4`, or `8x8` grid).
 */
data class EmojiSpriteSpec(
    val frames: Int,
    val fps: Int = DEFAULT_FPS,
    val loopStyle: EmojiLoopStyle = EmojiLoopStyle.Linear,
) {
    init {
        require(frames in MIN_FRAMES..MAX_FRAMES) {
            "Animated emoji frames must be in $MIN_FRAMES..$MAX_FRAMES, was $frames"
        }
        require(fps in MIN_FPS..MAX_FPS) {
            "Animated emoji FPS must be in $MIN_FPS..$MAX_FPS, was $fps"
        }
    }

    /** Uniform grid side length (`2` for <=4 frames, `4` for <=16 frames, `8` for <=64 frames). */
    val gridSize: Int
        get() = gridSizeForFrames(frames)

    /** Single-frame pixel size on a standard `1024x1024` VRChat sprite sheet. */
    val framePixelSize: Int
        get() = SPRITE_SHEET_SIZE / gridSize

    /** Resolves the active 0-based frame index for [elapsedMillis] since playback started. */
    fun frameIndexAt(elapsedMillis: Long): Int {
        if (elapsedMillis <= 0L) return 0
        val tick = (elapsedMillis * fps) / 1_000L
        return when (loopStyle) {
            EmojiLoopStyle.Linear -> (tick % frames).toInt()
            EmojiLoopStyle.PingPong -> {
                val period = 2 * (frames - 1)
                val phase = (tick % period).toInt()
                if (phase < frames) phase else period - phase
            }
        }
    }

    fun frameColumn(frameIndex: Int): Int = frameIndex.coerceIn(0, frames - 1) % gridSize

    fun frameRow(frameIndex: Int): Int = frameIndex.coerceIn(0, frames - 1) / gridSize

    companion object {
        const val SPRITE_SHEET_SIZE = 1_024
        const val MIN_FRAMES = 2
        const val MAX_FRAMES = 64
        const val DEFAULT_FRAMES = 4
        const val MIN_FPS = 1
        const val MAX_FPS = 64
        const val DEFAULT_FPS = 15
        const val ANIMATED_TAG = "emojianimated"

        fun gridSizeForFrames(frames: Int): Int = when {
            frames <= 1 -> 1
            frames <= 4 -> 2
            frames <= 16 -> 4
            else -> 8
        }

        /** Picks a VRChat CDN image size large enough that cropped sprite frames remain sharp. */
        fun recommendedImageSize(gridSize: Int): Int = when {
            gridSize <= 1 -> 256
            gridSize <= 2 -> 512
            else -> 1_024
        }

        /** Builds a spec from API metadata and optional filename conventions; returns `null` if static or incomplete. */
        fun fromFileMetadata(
            frames: Int?,
            framesOverTime: Int? = null,
            loopStyle: String? = null,
            tags: List<String> = emptyList(),
            name: String? = null,
        ): EmojiSpriteSpec? {
            val isAnimatedTag = tags.any { it.equals(ANIMATED_TAG, ignoreCase = true) }
            val parsedFromName = name?.let(::parseEmojiUploadOptionsFromFileName)
            val resolvedFrames = frames?.takeIf { it in MIN_FRAMES..MAX_FRAMES }
                ?: parsedFromName?.takeIf { isAnimatedTag && it.isAnimated }?.frames
                ?: return null
            val resolvedFps = framesOverTime?.takeIf { it in MIN_FPS..MAX_FPS }
                ?: parsedFromName?.takeIf { it.hasExplicitFps }?.fps
                ?: DEFAULT_FPS
            val resolvedLoop = loopStyle?.takeIf(String::isNotBlank)?.let(EmojiLoopStyle::fromApiValue)
                ?: parsedFromName?.takeIf { it.hasExplicitLoopStyle }?.loopStyle
                ?: EmojiLoopStyle.Linear
            return EmojiSpriteSpec(
                frames = resolvedFrames,
                fps = resolvedFps,
                loopStyle = resolvedLoop,
            )
        }

        /** Formats a share/export filename carrying VRChat's `_Nframes_Mfps` convention when exporting an animated emoji. */
        fun formatExportFileName(
            baseName: String,
            extension: String,
            animationStyle: String? = null,
            spriteSpec: EmojiSpriteSpec? = null,
        ): String {
            val normalizedExt = extension.trim().let { ext ->
                when {
                    ext.isEmpty() -> ".png"
                    ext.startsWith('.') -> ext
                    else -> ".$ext"
                }
            }
            val stem = baseName.trim().removeSuffix(normalizedExt).ifBlank { "emoji" }
            if (spriteSpec == null) return "$stem$normalizedExt"
            if (FRAMES_TOKEN_REGEX.containsMatchIn(stem)) return "$stem$normalizedExt"
            val styleToken = EmojiAnimationStyle.fromApiValue(animationStyle)?.apiValue
                ?.let { "_${it}animationStyle" }
                .orEmpty()
            return "${stem}${styleToken}_${spriteSpec.frames}frames_${spriteSpec.fps}fps_${spriteSpec.loopStyle.apiValue}loopStyle$normalizedExt"
        }
    }
}

/** Explicit upload options for a custom VRChat emoji (static or animated sprite sheet). */
data class EmojiUploadOptions(
    val animationStyle: EmojiAnimationStyle = EmojiAnimationStyle.Stop,
    val isAnimated: Boolean = false,
    val frames: Int = EmojiSpriteSpec.DEFAULT_FRAMES,
    val fps: Int = EmojiSpriteSpec.DEFAULT_FPS,
    val loopStyle: EmojiLoopStyle = EmojiLoopStyle.Linear,
    val maskTag: String = DEFAULT_MASK_TAG,
    internal val hasExplicitFps: Boolean = false,
    internal val hasExplicitLoopStyle: Boolean = false,
) {
    val spriteSpec: EmojiSpriteSpec?
        get() = if (isAnimated) {
            EmojiSpriteSpec(
                frames = frames.coerceIn(EmojiSpriteSpec.MIN_FRAMES, EmojiSpriteSpec.MAX_FRAMES),
                fps = fps.coerceIn(EmojiSpriteSpec.MIN_FPS, EmojiSpriteSpec.MAX_FPS),
                loopStyle = loopStyle,
            )
        } else {
            null
        }

    companion object {
        const val DEFAULT_MASK_TAG = "square"
    }
}

private val FRAMES_TOKEN_REGEX = Regex("(?:^|_)([0-9]+)frames(?:$|_)", RegexOption.IGNORE_CASE)
private const val ANIMATION_STYLE_SUFFIX = "animationstyle"
private const val FRAMES_SUFFIX = "frames"
private const val FPS_SUFFIX = "fps"
private const val LOOP_STYLE_SUFFIX = "loopstyle"

/**
 * Parses VRChat / VRCX / VRCEmoji filename tokens (e.g. `wave_bounceAnimationStyle_14frames_20fps_pingpongLoopStyle.png`)
 * into initial [EmojiUploadOptions]. Token order does not overwrite animated status.
 */
fun parseEmojiUploadOptionsFromFileName(fileName: String): EmojiUploadOptions {
    var animationStyle = EmojiAnimationStyle.Stop
    var isAnimated = false
    var frames = EmojiSpriteSpec.DEFAULT_FRAMES
    var fps = EmojiSpriteSpec.DEFAULT_FPS
    var loopStyle = EmojiLoopStyle.Linear
    var hasExplicitFps = false
    var hasExplicitLoopStyle = false

    val stem = fileName.trim().substringAfterLast('/').substringAfterLast('\\').substringBeforeLast('.')
    stem.split('_').forEach { rawToken ->
        val token = rawToken.trim()
        val lower = token.lowercase()
        when {
            lower.endsWith(ANIMATION_STYLE_SUFFIX) -> {
                val styleName = lower.removeSuffix(ANIMATION_STYLE_SUFFIX)
                EmojiAnimationStyle.fromApiValue(styleName)?.let { animationStyle = it }
            }
            lower.endsWith(FRAMES_SUFFIX) -> {
                lower.removeSuffix(FRAMES_SUFFIX).toIntOrNull()?.let { parsed ->
                    if (parsed in EmojiSpriteSpec.MIN_FRAMES..EmojiSpriteSpec.MAX_FRAMES) {
                        isAnimated = true
                        frames = parsed
                    }
                }
            }
            lower.endsWith(FPS_SUFFIX) -> {
                lower.removeSuffix(FPS_SUFFIX).toIntOrNull()?.let { parsed ->
                    if (parsed in EmojiSpriteSpec.MIN_FPS..EmojiSpriteSpec.MAX_FPS) {
                        fps = parsed
                        hasExplicitFps = true
                    }
                }
            }
            lower.endsWith(LOOP_STYLE_SUFFIX) -> {
                val rawLoop = lower.removeSuffix(LOOP_STYLE_SUFFIX)
                if (rawLoop == EmojiLoopStyle.PingPong.apiValue || rawLoop == EmojiLoopStyle.Linear.apiValue) {
                    loopStyle = EmojiLoopStyle.fromApiValue(rawLoop)
                    hasExplicitLoopStyle = true
                }
            }
        }
    }

    return EmojiUploadOptions(
        animationStyle = animationStyle,
        isAnimated = isAnimated,
        frames = frames,
        fps = fps,
        loopStyle = loopStyle,
        hasExplicitFps = hasExplicitFps,
        hasExplicitLoopStyle = hasExplicitLoopStyle,
    )
}
