package io.github.vrcmteam.vrcm.network.api.files.data

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EmojiSpriteModelsTest {
    @Test
    fun parseEmojiUploadOptionsPreservesAnimatedStateRegardlessOfTokenOrder() {
        val parsed = parseEmojiUploadOptionsFromFileName(
            "cat_14frames_20fps_bounceAnimationStyle_linearloopStyle.png",
        )

        assertTrue(parsed.isAnimated)
        assertEquals(14, parsed.frames)
        assertEquals(20, parsed.fps)
        assertEquals(EmojiAnimationStyle.Bounce, parsed.animationStyle)
        assertEquals(EmojiLoopStyle.Linear, parsed.loopStyle)
    }

    @Test
    fun pingPongFrameSequenceReversesWithoutDuplicatingEndpoints() {
        val spec = EmojiSpriteSpec(frames = 4, fps = 10, loopStyle = EmojiLoopStyle.PingPong)
        // At 10 FPS each frame is 100ms; expected ping-pong period is 0,1,2,3,2,1,0,1
        val sequence = (0L..7L).map { tick -> spec.frameIndexAt(tick * 100L) }
        assertEquals(listOf(0, 1, 2, 3, 2, 1, 0, 1), sequence)
    }

    @Test
    fun linearFrameSequenceWrapsCleanlyAcrossGridBoundaries() {
        val spec = EmojiSpriteSpec(frames = 5, fps = 10, loopStyle = EmojiLoopStyle.Linear)
        assertEquals(4, spec.gridSize)
        val sequence = (0L..6L).map { tick -> spec.frameIndexAt(tick * 100L) }
        assertEquals(listOf(0, 1, 2, 3, 4, 0, 1), sequence)
        assertEquals(0, spec.frameColumn(4))
        assertEquals(1, spec.frameRow(4))
    }

    @Test
    fun fromFileMetadataRequiresAnimatedTagBeforeFallingBackToFilenameFrames() {
        val staticWithNumericName = EmojiSpriteSpec.fromFileMetadata(
            frames = null,
            tags = listOf("emoji"),
            name = "photo_8frames_15fps.png",
        )
        assertNull(staticWithNumericName)

        val animatedFromTagAndName = EmojiSpriteSpec.fromFileMetadata(
            frames = null,
            tags = listOf("emoji", "emojianimated"),
            name = "dance_12frames_24fps_pingpongloopStyle.png",
        )
        assertEquals(
            EmojiSpriteSpec(frames = 12, fps = 24, loopStyle = EmojiLoopStyle.PingPong),
            animatedFromTagAndName,
        )
    }

    @Test
    fun formatExportFileNameAppendsTokensOnce() {
        val spec = EmojiSpriteSpec(frames = 16, fps = 20, loopStyle = EmojiLoopStyle.PingPong)
        val formatted = EmojiSpriteSpec.formatExportFileName(
            baseName = "dance",
            extension = ".png",
            animationStyle = "bounce",
            spriteSpec = spec,
        )
        assertEquals("dance_bounceanimationStyle_16frames_20fps_pingpongloopStyle.png", formatted)

        val alreadyTagged = EmojiSpriteSpec.formatExportFileName(
            baseName = "dance_16frames_20fps",
            extension = ".png",
            animationStyle = "bounce",
            spriteSpec = spec,
        )
        assertEquals("dance_16frames_20fps.png", alreadyTagged)
        assertFalse(alreadyTagged.contains("16frames_20fps_"))
    }
}
