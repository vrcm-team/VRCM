package io.github.vrcmteam.vrcm.presentation.compoments

import coil3.PlatformContext
import coil3.memory.MemoryCache
import coil3.request.crossfadeMillis
import kotlin.test.Test
import kotlin.test.assertEquals

class AImageRequestTest {
    @Test
    fun originalImageRequestUsesSourceImageAsCachedPlaceholder() {
        val request = createAImageRequest(
            platformContext = PlatformContext.INSTANCE,
            imageUrl = "https://example.com/world.png",
            loadOriginalSize = true,
            cachedPlaceholderKey = "https://example.com/world-preview.png",
        )

        assertEquals(
            MemoryCache.Key("https://example.com/world-preview.png"),
            request.placeholderMemoryCacheKey,
        )
        assertEquals(600, request.crossfadeMillis)
    }

    @Test
    fun sharedHandoffRequestSetsMemoryCacheKeyAndDisablesCrossfadeWhenHit() {
        val request = createAImageRequest(
            platformContext = PlatformContext.INSTANCE,
            imageUrl = "https://example.com/banner.png",
            loadOriginalSize = false,
            cachedPlaceholderKey = "profile-banner:usr_1:https://example.com/banner.png",
            memoryCacheKey = "profile-banner:usr_1:https://example.com/banner.png",
            crossfadeEnabled = false,
        )

        assertEquals("profile-banner:usr_1:https://example.com/banner.png", request.memoryCacheKey)
        assertEquals(
            MemoryCache.Key("profile-banner:usr_1:https://example.com/banner.png"),
            request.placeholderMemoryCacheKey,
        )
        assertEquals(0, request.crossfadeMillis)
    }
}
