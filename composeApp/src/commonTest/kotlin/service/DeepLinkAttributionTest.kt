package io.github.vrcmteam.vrcm.service

import kotlin.test.Test
import kotlin.test.assertEquals

class DeepLinkAttributionTest {
    private val user = OfficialLinkTarget(OfficialLinkType.User, "usr_abc-123")

    @Test
    fun everyShareSourceSurvivesTheLinkRoundTrip() {
        // The share source travels in the link through the landing page and back into the app,
        // which reports it unchanged. Both the https link and the landing page's vrcm:// hand-off
        // must keep it, and must still open the same content.
        ShareLinkSource.entries.forEach { source ->
            val url = contentShareUrl(OfficialLinkType.User, user.id, useVrcmHost = true, source)
            assertEquals(user, parseOfficialLink(url))
            val direct = officialLinkOpenParams(user, OfficialLinkEntry.Link, url)
            assertEquals(source.param, direct["src"])
            assertEquals("app_link", direct["via"])

            val handedOff = url.replaceFirst("https://", "$VRCM_LINK_SCHEME://")
            val viaLandingPage = officialLinkOpenParams(user, OfficialLinkEntry.Link, handedOff)
            assertEquals(source.param, viaLandingPage["src"])
            assertEquals("landing_page", viaLandingPage["via"])
        }
    }

    @Test
    fun unknownOrMissingSourcesNeverReachAnalyticsVerbatim() {
        val edited = officialLinkOpenParams(
            user,
            OfficialLinkEntry.Scan,
            "https://$VRCM_LINK_HOST/home/user/${user.id}?src=my-private-note",
        )
        assertEquals("other", edited["src"])

        val official = officialLinkOpenParams(user, OfficialLinkEntry.Link, "https://vrchat.com/home/user/${user.id}")
        assertEquals(mapOf("entry" to "link", "via" to "app_link", "host" to "vrchat", "src" to "none", "content_type" to "user"), official)

        val clipboard = officialLinkOpenParams(user, OfficialLinkEntry.Clipboard, null)
        assertEquals(mapOf("entry" to "clipboard", "host" to "none", "src" to "none", "content_type" to "user"), clipboard)
    }
}
