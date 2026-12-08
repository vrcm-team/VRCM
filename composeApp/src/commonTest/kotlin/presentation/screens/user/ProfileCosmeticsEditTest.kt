package io.github.vrcmteam.vrcm.presentation.screens.user

import io.github.vrcmteam.vrcm.network.api.inventory.data.InventoryItemData
import io.github.vrcmteam.vrcm.network.api.profile.data.ProfileAppearanceData
import io.github.vrcmteam.vrcm.presentation.screens.user.data.UserProfileVo
import io.github.vrcmteam.vrcm.service.mergePublicProfile
import io.github.vrcmteam.vrcm.testing.currentUserData
import kotlin.test.Test
import kotlin.test.assertEquals

class ProfileCosmeticsEditTest {
    @Test
    fun toProfileCosmeticOptionsFiltersGlobalByCategoryAndDeduplicatesByTemplateId() {
        val owned = listOf(
            InventoryItemData(
                id = "inv_owned_1",
                templateId = " invt_frame_a ",
                name = "Aurora Frame",
                itemType = "iconFrame",
                imageUrl = null,
            ),
            InventoryItemData(
                id = "inv_owned_blank",
                templateId = "   ",
                name = "Broken Item",
                itemType = "iconFrame",
                imageUrl = "https://example.invalid/broken.png",
            ),
        )
        val global = listOf(
            InventoryItemData(
                id = "inv_global_dup",
                templateId = "invt_frame_a",
                name = "Fallback Name",
                itemType = "iconFrame",
                imageUrl = "https://example.invalid/frame_a.png",
            ),
            InventoryItemData(
                id = "inv_global_b",
                templateId = "invt_frame_b",
                name = "",
                itemType = "iconFrame",
                imageUrl = "https://example.invalid/frame_b.png",
            ),
            InventoryItemData(
                id = "inv_global_other_type",
                templateId = "invt_effect_1",
                name = "Sparkles",
                itemType = "profileEffect",
                imageUrl = "https://example.invalid/effect_1.png",
            ),
        )

        val options = toProfileCosmeticOptions(owned, global, ProfileCosmeticCategory.IconFrame)

        assertEquals(
            listOf(
                ProfileCosmeticOption(
                    templateId = "invt_frame_a",
                    name = "Aurora Frame",
                    imageUrl = "https://example.invalid/frame_a.png",
                ),
                ProfileCosmeticOption(
                    templateId = "invt_frame_b",
                    name = "invt_frame_b",
                    imageUrl = "https://example.invalid/frame_b.png",
                ),
            ),
            options,
        )
    }

    @Test
    fun mergePublicProfilePreservesCosmeticsWhenOmittedAndClearsWhenExplicitlyEmpty() {
        val currentUser = currentUserData("usr_self").copy(
            iconFrame = "invt_frame_1",
            profileEffect = "invt_effect_1",
            nameplateEffect = "invt_nameplate_1",
        )

        val omitted = UserProfileVo(
            currentUser.mergePublicProfile(ProfileAppearanceData(id = "usr_self")),
        )
        assertEquals("invt_frame_1", omitted.iconFrame)
        assertEquals("invt_effect_1", omitted.profileEffect)
        assertEquals("invt_nameplate_1", omitted.nameplateEffect)

        val cleared = UserProfileVo(
            currentUser.mergePublicProfile(
                ProfileAppearanceData(
                    id = "usr_self",
                    iconFrame = "",
                    profileEffect = "",
                    nameplateEffect = "",
                ),
            ),
        )
        assertEquals("", cleared.iconFrame)
        assertEquals("", cleared.profileEffect)
        assertEquals("", cleared.nameplateEffect)
    }
}
