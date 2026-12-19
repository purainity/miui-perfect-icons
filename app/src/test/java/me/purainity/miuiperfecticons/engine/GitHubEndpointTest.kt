package me.purainity.miuiperfecticons.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GitHubEndpointTest {
    @Test
    fun normalizesValidHttpAndHttpsUrls() {
        assertEquals("https://example.com", GitHubEndpoint.normalize(" https://example.com/ "))
        assertEquals("http://example.com/a", GitHubEndpoint.normalize("http://example.com/a/"))
        assertNull(GitHubEndpoint.normalize("ftp://example.com"))
        assertNull(GitHubEndpoint.normalize("example.com"))
        assertNull(GitHubEndpoint.normalize("https://a b.com"))
        assertNull(GitHubEndpoint.normalize(""))
    }

    @Test
    fun buildsOfficialMirrorAndJsDelivrUrls() {
        val official = GitHubEndpoint()
        assertEquals("${GitHubEndpoint.API_DEFAULT}/commits?per_page=1", official.apiUrl("commits?per_page=1"))
        assertEquals("${GitHubEndpoint.SITE_DEFAULT}/commits/main.atom", official.atomUrl())
        assertEquals("${GitHubEndpoint.RAW_DEFAULT}/abc123/icons/a.png", official.rawUrl("abc123", "icons/a.png"))

        val jsDelivr = GitHubEndpoint(rawBase = "https://cdn.jsdelivr.net/gh/pzcn/Perfect-Icons-Completion-Project@")
        assertEquals(
            "https://cdn.jsdelivr.net/gh/pzcn/Perfect-Icons-Completion-Project@abc123/icons/a.png",
            jsDelivr.rawUrl("abc123", "icons/a.png"),
        )
    }

    @Test
    fun sendsTokenOnlyToOfficialApiAndRawAndRedirectsOnlyForMirrors() {
        val endpoint = GitHubEndpoint("ghp_test", rawBase = "https://mirror.example/raw")
        assertEquals("ghp_test", endpoint.authorize("https://api.github.com/repos/pzcn/x"))
        assertEquals("ghp_test", endpoint.authorize("https://raw.githubusercontent.com/pzcn/x"))
        assertNull(endpoint.authorize("https://github.com/pzcn/x/commits/main.atom"))
        assertNull(endpoint.authorize("https://mirror.example/raw/a"))
        assertNull(endpoint.authorize("https://api.github.com.evil.example/repos/x"))

        assertFalse(GitHubEndpoint("ghp_test").followRedirects)
        assertTrue(endpoint.followRedirectsFor("https://mirror.example/raw/a"))
        assertFalse(endpoint.followRedirectsFor("https://api.github.com/repos/pzcn/a"))
    }
}
