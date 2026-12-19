package me.purainity.miuiperfecticons.engine

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RepositoryCompareTest {
    private val prefixes = RepositoryRules.prefixes("default")

    private fun entry(path: String, sha: String = "a".repeat(40), size: Long = 10L) =
        GitHubRepository.Entry(path, sha, size)

    private fun diff(status: String, aheadBy: Int = 1, files: JSONArray): JSONObject =
        JSONObject().put("status", status).put("ahead_by", aheadBy).put("behind_by", 0).put("files", files)

    private fun file(status: String, path: String, sha: String = "b".repeat(40), previous: String? = null): JSONObject =
        JSONObject().put("status", status).put("filename", path).put("sha", sha)
            .apply { previous?.let { put("previous_filename", it) } }

    @Test
    fun mergesAddedModifiedRemovedAndChainedRenames() {
        val base = listOf(entry("icons/a.png"), entry("icons/b.png"), entry("icons/c.png"))
        val files = JSONArray()
            .put(file("removed", "icons/c.png"))
            .put(file("renamed", "icons/b.png", sha = "1".repeat(40), previous = "icons/a.png"))
            .put(file("renamed", "icons/d.png", sha = "2".repeat(40), previous = "icons/b.png"))
            .put(file("added", "icons/new.png", sha = "3".repeat(40)))
            .put(file("modified", "emui/ignored.png", sha = "4".repeat(40)))
        val merged = RepositoryCompare.merge(base, diff("ahead", files = files), prefixes)!!
        assertEquals(setOf("icons/b.png", "icons/d.png", "icons/new.png"), merged.map { it.path }.toSet())
        assertEquals("1".repeat(40), merged.first { it.path == "icons/b.png" }.sha)
        assertEquals(-1L, merged.first { it.path == "icons/new.png" }.size)
    }

    @Test
    fun returnsNullForUnreliableOrMalformedDiffs() {
        val base = listOf(entry("icons/a.png"))
        assertNull(RepositoryCompare.merge(base, diff("diverged", files = JSONArray()), prefixes))
        assertNull(RepositoryCompare.merge(base, diff("ahead", aheadBy = RepositoryCompare.MAX_AHEAD + 1, files = JSONArray()), prefixes))

        val truncated = JSONArray().apply {
            repeat(RepositoryCompare.MAX_FILES) { put(file("removed", "icons/$it.png")) }
        }
        assertNull(RepositoryCompare.merge(base, diff("ahead", files = truncated), prefixes))
        assertNull(RepositoryCompare.merge(base, diff("ahead", files = JSONArray().put(file("renamed", "icons/b.png"))), prefixes))
        assertNull(RepositoryCompare.merge(base, diff("ahead", files = JSONArray().put(file("modified", "icons/a.png", sha = "bad"))), prefixes))
        assertNull(RepositoryCompare.merge(base, diff("ahead", files = JSONArray().put(file("modified", "../escape.png"))), prefixes))
    }
}
