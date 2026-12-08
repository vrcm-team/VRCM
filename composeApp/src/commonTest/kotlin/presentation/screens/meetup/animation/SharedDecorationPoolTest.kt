package io.github.vrcmteam.vrcm.presentation.screens.meetup.animation

import io.github.vrcmteam.vrcm.storage.meetup.DecorationAssetType
import io.github.vrcmteam.vrcm.storage.meetup.MeetupCardAssetStore
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

class SharedDecorationPoolTest {
    @Test
    fun multipleSubscribersReuseSingleDecodeAndDisposeOnlyWhenLastLeaves() = runBlocking {
        val fileSystem = FakeFileSystem()
        try {
            val assetStore = MeetupCardAssetStore(fileSystem, "/shared-pool-test".toPath())
            val assetRef = assetStore.writeDecoration(
                "inv_frame",
                DecorationAssetType.MainAnimation,
                "fake-webp".encodeToByteArray(),
            )
            val animation = RecordingDecodedAnimation()
            val decoder = CountingWebpDecoder(animation)
            val pool = SharedDecorationPool()
            val key = SharedDecorationKey(assetRef, assetStore, decoder)

            val drawerEntry = pool.acquire(key)
            val profileEntry = pool.acquire(key)
            assertSame(drawerEntry, profileEntry)
            assertEquals(1, pool.activeEntryCount())

            val drawerToken = Any()
            val profileToken = Any()

            drawerEntry.setSubscriberActive(drawerToken, active = true)
            awaitCondition { animation.startCount == 1 }
            assertEquals(1, decoder.decodeCount)

            // Transition pauses drawer, then settles and activates profile on the exact same instance.
            drawerEntry.setSubscriberActive(drawerToken, active = false)
            assertEquals(1, animation.pauseCount)

            profileEntry.setSubscriberActive(profileToken, active = true)
            assertEquals(1, decoder.decodeCount)
            assertEquals(1, animation.resumeCount)

            // Releasing one subscriber keeps the shared decoder alive for the remaining subscriber.
            pool.release(drawerEntry)
            assertEquals(0, animation.closeCount)
            assertEquals(1, pool.activeEntryCount())

            // Releasing the last subscriber evicts the entry and closes the decoder cleanly.
            profileEntry.setSubscriberActive(profileToken, active = false)
            pool.release(profileEntry)
            assertEquals(1, animation.closeCount)
            assertEquals(0, pool.activeEntryCount())
        } finally {
            fileSystem.checkNoOpenFiles()
        }
    }

    private suspend fun awaitCondition(predicate: () -> Boolean) {
        repeat(100) {
            if (predicate()) return
            delay(10)
        }
        error("Timed out waiting for shared decoration decode to start")
    }
}

private class CountingWebpDecoder(
    private val animation: DecodedAnimation,
) : AnimatedWebpDecoder {
    var decodeCount: Int = 0
        private set

    override fun decode(bytes: ByteArray): DecodedAnimation {
        decodeCount++
        return animation
    }
}

private class RecordingDecodedAnimation : DecodedAnimation {
    var startCount: Int = 0
        private set
    var pauseCount: Int = 0
        private set
    var resumeCount: Int = 0
        private set
    var closeCount: Int = 0
        private set

    override val frameCount: Int = 2

    override fun durationMillis(index: Int): Int = 33

    override fun start(
        onFrame: (OwnedAnimationFrame) -> Unit,
        onError: (Throwable) -> Unit,
    ) {
        startCount++
    }

    override fun pause() {
        pauseCount++
    }

    override fun resume() {
        resumeCount++
    }

    override fun close() {
        closeCount++
    }
}
