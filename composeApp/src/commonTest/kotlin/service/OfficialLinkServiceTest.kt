package io.github.vrcmteam.vrcm.service

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class OfficialLinkServiceTest {
    @Test
    fun parsesSupportedOfficialIds() {
        val ids = mapOf(
            "usr_abc-123" to OfficialLinkTarget(OfficialLinkType.User, "usr_abc-123"),
            "wrld_abc-123" to OfficialLinkTarget(OfficialLinkType.World, "wrld_abc-123"),
            "grp_abc-123" to OfficialLinkTarget(OfficialLinkType.Group, "grp_abc-123"),
            "avtr_abc-123" to OfficialLinkTarget(OfficialLinkType.Avatar, "avtr_abc-123"),
        )

        ids.forEach { (id, expected) ->
            assertEquals(expected, parseOfficialId("  $id\n"))
        }
    }

    @Test
    fun parsesSupportedOfficialLinks() {
        val links = mapOf(
            "https://vrchat.com/home/user/usr_abc-123" to
                OfficialLinkTarget(OfficialLinkType.User, "usr_abc-123"),
            "https://vrchat.com/home/user/8JoV9XEdpo" to
                OfficialLinkTarget(OfficialLinkType.User, "8JoV9XEdpo"),
            "https://$VRCM_LINK_HOST/home/user/8JoV9XEdpo" to
                OfficialLinkTarget(OfficialLinkType.User, "8JoV9XEdpo"),
            "https://vrchat.com/home/world/wrld_abc-123?ref=clipboard" to
                OfficialLinkTarget(OfficialLinkType.World, "wrld_abc-123"),
            "https://www.vrchat.com/home/group/grp_abc-123/" to
                OfficialLinkTarget(OfficialLinkType.Group, "grp_abc-123"),
            "https://vrchat.com/home/avatar/avtr_abc-123#details" to
                OfficialLinkTarget(OfficialLinkType.Avatar, "avtr_abc-123"),
        )

        links.forEach { (url, expected) ->
            assertEquals(expected, parseOfficialLink(url))
        }
    }

    @Test
    fun shareLinksOpenTheSameContentWithEitherHost() {
        // Links and QR codes shared by VRCM must stay openable by VRCM's own scanner and link
        // entry points, whichever host the share-link setting picks.
        OfficialLinkType.entries.forEach { type ->
            val target = OfficialLinkTarget(type, "${type.idPrefix}abc-123")
            val officialUrl = contentShareUrl(type, target.id, useVrcmHost = false, ShareLinkSource.ShareButton)
            assertEquals("https://vrchat.com/home/${type.pathSegment}/${target.id}", officialUrl)
            assertEquals(target, parseOfficialLink(officialUrl))

            val vrcmUrl = contentShareUrl(type, target.id, useVrcmHost = true, ShareLinkSource.ShareButton)
            assertEquals("https://$VRCM_LINK_HOST/home/${type.pathSegment}/${target.id}?src=share", vrcmUrl)
            assertEquals(target, parseOfficialLink(vrcmUrl))
            // The landing page opens sideloaded iOS builds by swapping only the scheme.
            assertEquals(target, parseOfficialLink(vrcmUrl.replaceFirst("https://", "$VRCM_LINK_SCHEME://")))
        }
        val worldId = "wrld_abc-123"
        assertEquals(
            OfficialLinkTarget(OfficialLinkType.World, worldId),
            parseOfficialLink("https://$VRCM_LINK_HOST/home/launch?worldId=$worldId&instanceId=12345"),
        )
    }

    @Test
    fun rejectsOtherGithubPagesHosts() {
        val links = listOf(
            "https://other-team.github.io/home/user/usr_abc-123",
            "https://$VRCM_LINK_HOST.example/home/user/usr_abc-123",
            "http://$VRCM_LINK_HOST/home/user/usr_abc-123",
            "https://$VRCM_LINK_HOST/VRCM/home/user/usr_abc-123",
            "$VRCM_LINK_SCHEME://vrchat.com/home/user/usr_abc-123",
            "$VRCM_LINK_SCHEME://home/user/usr_abc-123",
        )

        links.forEach { assertNull(parseOfficialLink(it), it) }
    }

    @Test
    fun launchLinksResolveToTheSameWorldProfile() {
        val worldId = "wrld_00000000-0000-0000-0000-000000000001"
        val expected = OfficialLinkTarget(OfficialLinkType.World, worldId)

        assertEquals(expected, parseOfficialLink("https://vrchat.com/home/world/$worldId"))
        assertEquals(expected, parseOfficialLink("https://vrchat.com/home/launch?worldId=$worldId"))
        assertEquals(
            expected,
            parseOfficialLink("https://www.vrchat.com/home/launch?instanceId=12345&worldId=$worldId"),
        )
    }

    @Test
    fun rejectsLaunchLinksWithoutAnUnambiguousOfficialWorld() {
        val links = listOf(
            "http://vrchat.com/home/launch?worldId=wrld_abc-123",
            "https://vrchat.com.example/home/launch?worldId=wrld_abc-123",
            "https://vrchat.com/home/launch/extra?worldId=wrld_abc-123",
            "https://vrchat.com/home/launch?instanceId=12345",
            "https://vrchat.com/home/launch?worldId=",
            "https://vrchat.com/home/launch?worldId=usr_abc-123",
            "https://vrchat.com/home/launch?worldId=wrld_abc-123%3A12345",
            "https://vrchat.com/home/launch?worldId=wrld_abc-123&worldId=wrld_other",
        )

        links.forEach { assertNull(parseOfficialLink(it), it) }
    }

    @Test
    fun rejectsForeignMalformedAndMismatchedLinks() {
        val links = listOf(
            "http://vrchat.com/home/user/usr_abc-123",
            "https://vrchat.com.example/home/user/usr_abc-123",
            "https://vrchat.com/home/user/wrld_abc-123",
            "https://vrchat.com/home/user/usr_abc-123/extra",
            "https://vrchat.com/home/user/usr_abc_123",
            "https://vrchat.com/home/world/8JoV9XEdpo",
            "https://vrchat.com/home/user/8JoV9XEdpo0",
            "not a link",
        )

        links.forEach { assertNull(parseOfficialLink(it), it) }
    }

    @Test
    fun rejectsMalformedOfficialIds() {
        val ids = listOf(
            "usr_abc_123",
            "usr_abc-123 extra",
            "file_abc-123",
            "wrld_abc-123:instance",
            "not-an-id",
        )

        ids.forEach { assertNull(parseOfficialId(it), it) }
    }
}
