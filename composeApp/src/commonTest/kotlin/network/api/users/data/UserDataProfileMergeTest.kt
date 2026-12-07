package io.github.vrcmteam.vrcm.network.api.users.data

import io.github.vrcmteam.vrcm.network.api.attributes.AgeVerificationStatus
import io.github.vrcmteam.vrcm.network.api.attributes.UserState
import io.github.vrcmteam.vrcm.network.api.attributes.UserStatus
import io.github.vrcmteam.vrcm.network.api.profile.data.ProfileAppearanceData
import kotlin.test.Test
import kotlin.test.assertEquals

class UserDataProfileMergeTest {
    @Test
    fun publicProfileSuppliesFieldsRemovedFromUserResponse() {
        val user = UserData(
            ageVerificationStatus = AgeVerificationStatus.Verified,
            allowAvatarCopying = true,
            dateJoined = "2020-01-01",
            developerType = "none",
            displayName = "Fallback name",
            friendKey = "",
            id = "usr_123",
            isFriend = true,
            lastActivity = "",
            lastLogin = "",
            lastPlatform = "standalonewindows",
            state = UserState.Online,
            status = UserStatus.Active,
            statusDescription = "",
            tags = emptyList(),
        )

        val merged = user.mergePublicProfile(
            ProfileAppearanceData(
                id = "usr_123",
                bio = "Public bio",
                bioLinks = listOf("https://example.invalid"),
                displayName = "Public name",
                iconUrl = "https://example.invalid/icon.png",
                pronouns = "they/them",
            ),
        )

        assertEquals("Public bio", merged.bio)
        assertEquals(listOf("https://example.invalid"), merged.bioLinks)
        assertEquals("Public name", merged.displayName)
        assertEquals("https://example.invalid/icon.png", merged.userIcon)
        assertEquals("https://example.invalid/icon.png", merged.currentAvatarImageUrl)
        assertEquals("they/them", merged.pronouns)
        assertEquals("usr_123", merged.id)
        assertEquals(UserState.Online, merged.state)
    }

    @Test
    fun publicProfileMergesBannerAndDecorationsAndClearsRemovedDecorations() {
        val cachedUser = UserData(
            ageVerificationStatus = AgeVerificationStatus.Verified,
            allowAvatarCopying = true,
            dateJoined = "2020-01-01",
            developerType = "none",
            displayName = "Player",
            friendKey = "",
            id = "usr_123",
            isFriend = true,
            lastActivity = "",
            lastLogin = "",
            lastPlatform = "standalonewindows",
            state = UserState.Online,
            status = UserStatus.Active,
            statusDescription = "",
            tags = emptyList(),
            bannerType = "customImage",
            bannerUrl = "https://example.invalid/old-banner.png",
            iconFrame = "invt_old_frame",
            profileEffect = "invt_old_effect",
        )

        val updated = cachedUser.mergePublicProfile(
            ProfileAppearanceData(
                id = "usr_123",
                bannerType = "color",
                bannerColor = "2cc92c",
                bannerCustomUrl = "https://example.invalid/custom-banner.png",
                iconUrl = "https://example.invalid/icon-256.png",
                userIcon = "https://example.invalid/icon-full.png",
                iconFrame = "",
                profileEffect = "invt_new_effect",
            ),
        )

        assertEquals("color", updated.bannerType)
        assertEquals("2cc92c", updated.bannerColor)
        assertEquals("https://example.invalid/custom-banner.png", updated.bannerCustomUrl)
        assertEquals("https://example.invalid/icon-256.png", updated.profileIconUrl)
        assertEquals("https://example.invalid/icon-full.png", updated.userIcon)
        assertEquals("", updated.iconFrame)
        assertEquals("invt_new_effect", updated.profileEffect)

        // Omitted (null) fields in partial profile responses preserve existing appearance values.
        val partial = updated.mergePublicProfile(
            ProfileAppearanceData(id = "usr_123", bio = "Only bio changed"),
        )
        assertEquals("Only bio changed", partial.bio)
        assertEquals("invt_new_effect", partial.profileEffect)
        assertEquals("color", partial.bannerType)
    }
}
