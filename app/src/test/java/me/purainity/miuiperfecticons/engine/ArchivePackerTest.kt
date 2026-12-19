package me.purainity.miuiperfecticons.engine

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.util.zip.ZipFile

class ArchivePackerTest {
    @get:Rule
    val temporary = TemporaryFolder()

    @Test
    fun packsOnlyListedFilesAndCleansUpOnFailureOrCancel() {
        val root = temporary.newFolder("archive")
        val icon = File(root, "nested/icon.png").apply { parentFile!!.mkdirs(); writeText("icon") }
        File(root, "temp.tmp").writeText("ignored")
        val output = File(temporary.root, "archive.zip")

        ArchivePacker().pack(root, listOf("nested/icon.png"), output)
        ZipFile(output).use { zip ->
            assertEquals(listOf("nested/icon.png"), zip.entries().asSequence().map { it.name }.toList())
            assertArrayEquals(icon.readBytes(), zip.getInputStream(zip.getEntry("nested/icon.png")).readBytes())
        }

        val failedOut = File(temporary.root, "failed.zip")
        assertThrows(IOException::class.java) {
            ArchivePacker().pack(root, listOf("nested/icon.png", "../escape"), failedOut)
        }
        assertFalse(failedOut.exists())

        val cancelledOut = File(temporary.root, "cancelled.zip")
        assertThrows(InterruptedException::class.java) {
            ArchivePacker { throw InterruptedException() }.pack(root, listOf("nested/icon.png"), cancelledOut)
        }
        assertFalse(cancelledOut.exists())
    }
}
