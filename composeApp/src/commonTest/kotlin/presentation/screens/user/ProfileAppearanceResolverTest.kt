package io.github.vrcmteam.vrcm.presentation.screens.user

import io.github.vrcmteam.vrcm.presentation.screens.user.data.UserProfileVo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class ProfileAppearanceResolverTest {
    @Test
    fun colorBannerNeverFallsBackToAvatarCoverImage() {
        val withValidColor = UserProfileVo(
            id = "usr_1",
            bannerType = "color",
            bannerColor = "2cc92c",
            bannerUrl = "https://api.vrchat.cloud/api/1/file/file_11111111-1111-1111-1111-111111111111/1/file",
            currentAvatarImageUrl = "https://api.vrchat.cloud/api/1/file/file_22222222-2222-2222-2222-222222222222/1/file",
        )
        val colorBanner = assertIs<ProfileBannerVisual.SolidColor>(resolveProfileBanner(withValidColor))
        assertEquals(0xFF2CC92CL, colorBanner.argb)

        val withInvalidColor = withValidColor.copy(bannerColor = "not-a-color")
        assertEquals(ProfileBannerVisual.Default, resolveProfileBanner(withInvalidColor))
    }

    @Test
    fun customImageBannerPrefersBannerUrlAndFallsBackToCustomUrl() {
        val customUrl = "https://api.vrchat.cloud/api/1/file/file_4d481abd-4ff8-4ac2-863b-f76f2a3b6b5b/1/file"
        val user = UserProfileVo(
            id = "usr_2",
            bannerType = "customImage",
            bannerUrl = "",
            bannerCustomUrl = customUrl,
            currentAvatarImageUrl = "https://api.vrchat.cloud/api/1/file/file_22222222-2222-2222-2222-222222222222/1/file",
        )

        val resolved = assertIs<ProfileBannerVisual.Image>(resolveProfileBanner(user))
        assertEquals(
            "https://api.vrchat.cloud/api/1/image/file_4d481abd-4ff8-4ac2-863b-f76f2a3b6b5b/1/1024",
            resolved.displayUrl,
        )
        assertEquals(customUrl, resolved.previewUrl)
    }

    @Test
    fun avatarBannerFallsBackToCurrentAvatarImageWhenBannerUrlMissing() {
        val avatarUrl = "https://api.vrchat.cloud/api/1/file/file_aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa/2/file"
        val user = UserProfileVo(
            id = "usr_3",
            bannerType = "avatarBanner",
            bannerUrl = "",
            currentAvatarImageUrl = avatarUrl,
        )

        val resolved = assertIs<ProfileBannerVisual.Image>(resolveProfileBanner(user))
        assertEquals(
            "https://api.vrchat.cloud/api/1/image/file_aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa/2/1024",
            resolved.displayUrl,
        )
        assertEquals(avatarUrl, resolved.previewUrl)
    }

    @Test
    fun missingBannerTypeDoesNotFallBackToAvatarCoverImage() {
        val user = UserProfileVo(
            id = "usr_4",
            bannerType = null,
            bannerUrl = null,
            currentAvatarImageUrl = "https://api.vrchat.cloud/api/1/file/file_22222222-2222-2222-2222-222222222222/1/file",
        )

        assertEquals(ProfileBannerVisual.Default, resolveProfileBanner(user))
    }

    @Test
    fun avatarDisplayUsesIconUrlWhilePreviewPrefersOriginalUserIcon() {
        val iconThumb = "https://api.vrchat.cloud/api/1/image/file_071a3f63-6140-4ad4-a6dc-e6b25405df30/1/256"
        val iconOriginal = "https://api.vrchat.cloud/api/1/file/file_071a3f63-6140-4ad4-a6dc-e6b25405df30/1/file"
        val user = UserProfileVo(
            id = "usr_5",
            iconUrl = iconThumb,
            userIcon = iconOriginal,
            currentAvatarImageUrl = "https://api.vrchat.cloud/api/1/file/file_22222222-2222-2222-2222-222222222222/1/file",
        )

        assertEquals(iconThumb, resolveProfileAvatarDisplayUrl(user))
        assertEquals(iconOriginal, resolveProfileAvatarPreviewUrl(user))
    }

    @Test
    fun normalizeVrcImageUrlConvertsVrcFilesAndPreservesNonVrcUrls() {
        val originalFile = "https://api.vrchat.cloud/api/1/file/file_071a3f63-6140-4ad4-a6dc-e6b25405df30/3/file"
        val largeImage = "https://api.vrchat.cloud/api/1/image/file_071a3f63-6140-4ad4-a6dc-e6b25405df30/3/1024"
        val standard256 = "https://api.vrchat.cloud/api/1/image/file_071a3f63-6140-4ad4-a6dc-e6b25405df30/3/256"

        assertEquals(
            standard256,
            io.github.vrcmteam.vrcm.presentation.compoments.normalizeVrcImageUrl(
                originalFile,
                io.github.vrcmteam.vrcm.presentation.compoments.StandardVrcAvatarImageSizePx,
            ),
        )
        assertEquals(
            standard256,
            io.github.vrcmteam.vrcm.presentation.compoments.normalizeVrcImageUrl(
                largeImage,
                io.github.vrcmteam.vrcm.presentation.compoments.StandardVrcAvatarImageSizePx,
            ),
        )
        assertEquals(
            standard256,
            io.github.vrcmteam.vrcm.presentation.compoments.normalizeVrcImageUrl(
                standard256,
                io.github.vrcmteam.vrcm.presentation.compoments.StandardVrcAvatarImageSizePx,
            ),
        )
        assertEquals(
            largeImage,
            io.github.vrcmteam.vrcm.presentation.compoments.normalizeVrcImageUrl(
                originalFile,
                io.github.vrcmteam.vrcm.presentation.compoments.StandardVrcBannerImageSizePx,
            ),
        )
        assertEquals(
            "https://assets.vrchat.com/badges/supporter.png",
            io.github.vrcmteam.vrcm.presentation.compoments.normalizeVrcImageUrl(
                "https://assets.vrchat.com/badges/supporter.png",
                io.github.vrcmteam.vrcm.presentation.compoments.StandardVrcAvatarImageSizePx,
            ),
        )
    }
}
