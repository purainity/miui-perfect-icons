package me.purainity.miuiperfecticons.config

import me.purainity.miuiperfecticons.engine.GitHubEndpoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ConfigTest {
    @Test
    fun themeCatalogAndMaskDefaultsWorkAsSpecified() {
        assertEquals(19, IconThemes.all.size)
        assertEquals(19, IconThemes.all.map { it.id }.toSet().size)
        assertEquals("MIUI经典", IconThemes.find("default").displayName)
        assertEquals("HyperOS主题", IconThemes.find("Hyper").assemblyName)
        assertEquals(IconThemes.default.id, IconThemes.find("missing").id)

        assertFalse(MaskDefaults.useNewMask(null))
        assertFalse(MaskDefaults.useNewMask("14"))
        assertTrue(MaskDefaults.useNewMask("15"))
    }

    @Test
    fun mirrorPresetsAreValidAndOrderedWithDualSourceFirst() {
        MirrorPresets.all.filter { it.id != MirrorPresets.custom.id }.forEach { preset ->
            preset.apiBase?.let { assertEquals(it, GitHubEndpoint.normalize(it)) }
            preset.rawBase?.let { assertEquals(it, GitHubEndpoint.normalize(it)) }
            preset.siteBase?.let { assertEquals(it, GitHubEndpoint.normalize(it)) }
        }
        val flags = MirrorPresets.all.map { it.id != MirrorPresets.custom.id && it.apiBase != null }
        assertTrue(flags.lastIndexOf(true) < flags.indexOf(false))
        assertNull(MirrorPresets.custom.apiBase)
        assertNull(MirrorPresets.custom.rawBase)
        assertEquals(MirrorPresets.default.id, MirrorPresets.find("unknown").id)
    }
}
