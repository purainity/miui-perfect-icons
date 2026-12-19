package me.purainity.miuiperfecticons.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RepositoryRulesTest {
    @get:Rule
    val temporary = TemporaryFolder()

    @Test
    fun gitBlobComputesAndVerifiesSha1WithHeader() {
        val bytes = "hello\n".toByteArray()
        val expected = "ce013625030ba8dba906f756967f9e9ca394464a"
        assertEquals(expected, GitBlob.digest(bytes.size.toLong(), bytes.inputStream()))

        val file = temporary.newFile("icon")
        file.writeBytes(bytes)
        assertTrue(GitBlob.matches(file, 6, expected))
        file.writeText("world\n")
        assertFalse(GitBlob.matches(file, 6, expected))
    }

    @Test
    fun validatesPathsPrefixesAndRequiredPackageFiles() {
        assertTrue(RepositoryRules.validPath("themes/Hyper/icons/org.example.png"))
        assertFalse(RepositoryRules.validPath("icons/../index.json"))
        assertFalse(RepositoryRules.validPath("/icons/test"))
        assertFalse(RepositoryRules.validPath("icons/evil\\path"))

        assertTrue(RepositoryRules.prefixes("default").contains("themes/common/"))
        assertFalse(RepositoryRules.prefixes("lrone").contains("themes/common/"))
        assertFalse(RepositoryRules.prefixes("luck7").contains("themes/common/"))
        assertEquals(listOf(RepositoryRules.ARCHIVE_PREFIX), RepositoryRules.prefixes("default", archiveOnly = true))

        assertTrue(RepositoryRules.contains("icons/", "icons/example/0.png"))
        assertFalse(RepositoryRules.contains("icons/", "icons-other/file"))

        val paths = setOf("icons/a.png", "themes/default/icons/a.png", "addition/mtz/description.xml", "addition/mtz/com.miui.home")
        assertTrue(RepositoryRules.hasRequiredPackageFiles(paths, "default"))
        assertFalse(RepositoryRules.hasRequiredPackageFiles(paths, "Hyper"))
        assertFalse(RepositoryRules.hasRequiredPackageFiles(paths - "addition/mtz/com.miui.home", "default"))
    }
}
