package io.github.vrcmteam.vrcm.presentation.screens.user

import io.github.vrcmteam.vrcm.di.modules.createNetworkJson
import io.github.vrcmteam.vrcm.network.api.profile.data.ProfileAppearanceData
import io.github.vrcmteam.vrcm.network.api.users.data.UserBadge
import io.github.vrcmteam.vrcm.network.api.users.data.UserData
import io.github.vrcmteam.vrcm.network.api.users.data.mergePublicProfile
import io.github.vrcmteam.vrcm.presentation.screens.user.data.UserProfileVo
import io.github.vrcmteam.vrcm.service.mergePublicProfile
import io.github.vrcmteam.vrcm.storage.data.UserProfileCache
import io.github.vrcmteam.vrcm.testing.currentUserData
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class UserProfileBadgesTest {
    private val json = createNetworkJson()
    private val imageUrl = "https://example.invalid/badge.png"

    @Test
    fun cachedPublicProfileOnlyDisplaysBadgesSelectedForShowcase() {
        val user = json.decodeFromString<UserData>(
            """{
                "id":"usr_friend","displayName":"Friend","ageVerificationStatus":"verified",
                "allowAvatarCopying":false,"date_joined":"","developerType":"none","friendKey":"",
                "isFriend":true,"last_activity":"","last_login":"","last_platform":"",
                "state":"online","status":"active","statusDescription":"","tags":[]
            }""",
        )
        val publicProfile = json.decodeFromString<ProfileAppearanceData>(
            """{
                "id":"usr_friend",
                "badges":[
                    {"badgeId":"bdg_public","badgeName":"Public","badgeImageUrl":"$imageUrl","showcased":true},
                    {"badgeId":"bdg_hidden","badgeImageUrl":"$imageUrl","showcased":true,"hidden":true},
                    {"badgeId":"bdg_gallery","badgeImageUrl":"$imageUrl","showcased":false},
                    {"badgeId":"bdg_missing_image","showcased":true}
                ]
            }""",
        )
        val merged = user.mergePublicProfile(publicProfile)
        val restored = json.decodeFromString<UserProfileCache>(json.encodeToString(UserProfileCache(user = merged)))
        val fromCache = mergeCachedProfile(restored.user, UserProfileVo(user.id), currentFriend = null)

        assertEquals(listOf("bdg_public"), fromCache.showcasedBadges.map { it.badgeId })
        assertEquals(imageUrl, fromCache.showcasedBadges.single().badgeImageUrl)
    }

    @Test
    fun omittedBadgesKeepOwnProfileShowcaseAndExplicitEmptyListClearsIt() {
        val currentUser = currentUserData("usr_self").copy(
            badges = listOf(UserBadge(badgeId = "bdg_own", badgeImageUrl = imageUrl, showcased = true)),
        )
        val omitted = json.decodeFromString<ProfileAppearanceData>("""{"id":"usr_self"}""")
        val empty = json.decodeFromString<ProfileAppearanceData>("""{"id":"usr_self","badges":[]}""")

        assertEquals(
            listOf("bdg_own"),
            UserProfileVo(currentUser.mergePublicProfile(omitted)).showcasedBadges.map { it.badgeId },
        )
        assertTrue(UserProfileVo(currentUser.mergePublicProfile(empty)).showcasedBadges.isEmpty())
    }

    @Test
    fun replacingBadgesRemovesOldSelectionsFirstAndRetrySkipsAppliedChanges() {
        val hidden = UserBadge(badgeId = "bdg_hidden", hidden = true)
        val old = UserBadge(badgeId = "bdg_old", showcased = true)
        val unchanged = List(3) { index -> UserBadge(badgeId = "bdg_keep_$index", showcased = true) }
        val selectedIds = (unchanged.map(UserBadge::badgeId) + hidden.badgeId).toSet()
        val badges = listOf(hidden, old) + unchanged

        val changes = planBadgeShowcaseChanges(badges, selectedIds)

        assertEquals(listOf(old.copy(showcased = false), hidden.copy(hidden = false, showcased = true)), changes)
        val badgesAfterFirstRequest = listOf(hidden, changes.first()) + unchanged
        assertEquals(listOf(changes.last()), planBadgeShowcaseChanges(badgesAfterFirstRequest, selectedIds))
    }
}
