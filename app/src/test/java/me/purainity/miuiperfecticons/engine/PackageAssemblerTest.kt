package me.purainity.miuiperfecticons.engine

import me.purainity.miuiperfecticons.config.IconThemes
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.Date
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

class PackageAssemblerTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val emptyEocd = byteArrayOf(
        0x50, 0x4B, 0x05, 0x06, 0x00, 0x00, 0x00, 0x00,
        0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00,
        0x00, 0x00, 0x00, 0x00, 0x00, 0x00,
    )

    private fun createRepo(): File = temporary.newFolder("repo").apply {
        put("icons/org.example/0.png", "base")
        put("icons/org.example/1.png", "front")
        put("themes/default/icons/org.example/0.png", "theme")
        put("themes/default/icons/org.flat.png", "flat")
        put("themes/default/layer_animating_icons/org.motion/config.xml", "theme")
        put("themes/common/layer_animating_icons/org.motion/config.xml", "common")
        put("themes/lrone/icons/org.flat.png", "lrone")
        put("themes/lrone/layer_animating_icons/org.motion/config.xml", "lrone")
        put("addition/transform_config.xml", "mask-v1")
        put("addition/transform_config2.xml", "mask-v2")
        put("addition/mtz/description.xml", "<title>themename</title>")
        put("addition/mtz/com.miui.home", "test")
        put("addition/mtz/preview/preview.png", "preview")
    }

    private fun File.put(path: String, content: String) {
        val file = resolve(path)
        file.parentFile!!.mkdirs()
        file.writeText(content)
    }

    private fun validHomeZipBytes(): ByteArray {
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { zip ->
            zip.putNextEntry(ZipEntry("res/drawable-xhdpi/bg.png"))
            zip.write("my-home".toByteArray(Charsets.UTF_8))
            zip.closeEntry()
        }
        return output.toByteArray()
    }

    private fun storedZipBytes(): ByteArray {
        val data = "content".toByteArray(Charsets.UTF_8)
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { zip ->
            val entry = ZipEntry("res/x").apply {
                method = ZipEntry.STORED
                size = data.size.toLong()
                compressedSize = data.size.toLong()
                crc = CRC32().apply { update(data) }.value
            }
            zip.putNextEntry(entry)
            zip.write(data)
            zip.closeEntry()
        }
        return output.toByteArray()
    }

    private fun readNestedZip(bytes: ByteArray): Map<String, String> {
        val result = mutableMapOf<String, String>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (!entry.isDirectory) result[entry.name] = zip.readBytes().toString(Charsets.UTF_8)
            }
        }
        return result
    }

    private fun options(format: PackageFormat, custom: File? = null) = AssemblyOptions(
        theme = IconThemes.default,
        useNewMask = true,
        disableAll = false,
        disabledPackages = emptySet(),
        customIcons = custom,
        format = format,
        timestamp = Date(0),
    )

    private fun assembler() = PackageAssembler(moduleTemplate = { "template:$it".toByteArray() })

    @Test
    fun moduleAssemblesOverridesSeparatesFlatPngAndWritesTemplates() {
        val repo = createRepo()
        val output = temporary.root.resolve("module.zip")
        val work = temporary.root.resolve("work")
        assembler().assemble(repo, work, output, options(PackageFormat.MODULE))

        ZipFile(output).use { zip ->
            val icons = readNestedZip(zip.getInputStream(zip.getEntry("icons")).readBytes())
            assertEquals("theme", icons["res/drawable-xxhdpi/org.example/0.png"])
            assertEquals("front", icons["res/drawable-xxhdpi/org.example/1.png"])
            assertEquals("common", icons["layer_animating_icons/org.motion/config.xml"])
            assertEquals("mask-v2", icons["transform_config.xml"])
            assertFalse(icons.containsKey("res/drawable-xxhdpi/org.flat.png"))
            assertEquals("flat", zip.getInputStream(zip.getEntry("miui_mod_icons/org.flat.png")).reader().readText())
            assertTrue(zip.getInputStream(zip.getEntry("module.prop")).reader().readText().contains("themeid=default\n"))
            assertEquals("#MAGISK\n", zip.getInputStream(zip.getEntry("META-INF/com/google/android/updater-script")).reader().readText())
            assertEquals("template:customize.sh", zip.getInputStream(zip.getEntry("customize.sh")).reader().readText())
            assertEquals("template:post-fs-data.sh", zip.getInputStream(zip.getEntry("post-fs-data.sh")).reader().readText())
            assertEquals("template:update-binary", zip.getInputStream(zip.getEntry("META-INF/com/google/android/update-binary")).reader().readText())
        }
        assertFalse(work.exists())
    }

    @Test
    fun excludedThemesSkipCommonDynamicIcons() {
        val repo = createRepo()
        val output = temporary.root.resolve("lrone.zip")
        assembler().assemble(repo, temporary.root.resolve("work"), output, options(PackageFormat.MODULE).copy(theme = IconThemes.find("lrone")))
        ZipFile(output).use { zip ->
            val icons = readNestedZip(zip.getInputStream(zip.getEntry("icons")).readBytes())
            assertEquals("lrone", icons["layer_animating_icons/org.motion/config.xml"])
        }
    }

    @Test
    fun mtzAppliesThreeFormatFixesAndPreservesCustomDynamicAfterDenylist() {
        val repo = createRepo()
        val custom = temporary.newFolder("custom").apply {
            put("静态图标/org.custom.png", "custom-flat")
            put("动态图标/org.motion/config.xml", "custom-dynamic")
            put("高级附加/category/com.android.systemui", "addon-component")
        }
        val output = temporary.root.resolve("theme.mtz")
        val mtzAssembler = PackageAssembler(moduleTemplate = { throw AssertionError("MTZ 不应读取模块脚本") })
        mtzAssembler.assemble(repo, temporary.root.resolve("work"), output, options(PackageFormat.MTZ, custom).copy(disableAll = true))

        ZipFile(output).use { zip ->
            val icons = readNestedZip(zip.getInputStream(zip.getEntry("icons")).readBytes())
            // denylist 先于自定义生效
            assertEquals("custom-dynamic", icons["layer_animating_icons/org.motion/config.xml"])
            // 修正 3：扁平 png 留在 icons 内，无 miui_mod_icons
            assertEquals("flat", icons["res/drawable-xxhdpi/org.flat.png"])
            assertEquals("custom-flat", icons["res/drawable-xxhdpi/org.custom.png"])
            assertTrue(zip.entries().toList().none { it.name.startsWith("miui_mod_icons") })
            // 修正 1：高级附加按文件名递归展平到根
            assertEquals("addon-component", zip.getInputStream(zip.getEntry("com.android.systemui")).reader().readText())
            assertTrue(zip.entries().toList().none { it.name.startsWith("addons/") || it.name.startsWith("category/") })
            // 修正 2：com.miui.home 默认为空 zip（裸 EOCD）
            assertArrayEquals(emptyEocd, zip.getInputStream(zip.getEntry("com.miui.home")).readBytes())
            assertEquals("<title>MIUI经典主题</title>", zip.getInputStream(zip.getEntry("description.xml")).reader().readText())
        }
    }

    @Test
    fun mtzValidatesComMiuiHomeAddonAndRejectsConflicts() {
        val repo = createRepo()

        // 合法 zip 附加替换 com.miui.home
        val validCustom = temporary.newFolder("custom-valid").apply {
            resolve("高级附加/com.miui.home").apply {
                parentFile!!.mkdirs()
                writeBytes(validHomeZipBytes())
            }
        }
        val validOut = temporary.root.resolve("valid.mtz")
        assembler().assemble(repo, temporary.root.resolve("work-valid"), validOut, options(PackageFormat.MTZ, validCustom))
        ZipFile(validOut).use { zip ->
            val home = readNestedZip(zip.getInputStream(zip.getEntry("com.miui.home")).readBytes())
            assertEquals("my-home", home["res/drawable-xhdpi/bg.png"])
        }

        // 非 zip 或 CRC 损坏的 com.miui.home 报错中止
        val corruptZip = storedZipBytes().also { it[35] = (it[35] + 1).toByte() }
        val invalidCustom = temporary.newFolder("custom-bad-home").apply {
            resolve("高级附加/com.miui.home").apply { parentFile!!.mkdirs(); writeBytes(corruptZip) }
        }
        val badOut = temporary.root.resolve("bad.mtz")
        assertThrows(IOException::class.java) {
            assembler().assemble(repo, temporary.root.resolve("work-bad"), badOut, options(PackageFormat.MTZ, invalidCustom))
        }
        assertFalse(badOut.exists())

        // 占用保留名或不同子目录同名文件报错中止
        val reservedCustom = temporary.newFolder("custom-reserved").apply { put("高级附加/PREVIEW", "x") }
        assertThrows(IOException::class.java) {
            assembler().assemble(repo, temporary.root.resolve("work-reserved"), temporary.root.resolve("r.mtz"), options(PackageFormat.MTZ, reservedCustom))
        }
        val duplicateCustom = temporary.newFolder("custom-dup").apply {
            put("高级附加/a/com.android.systemui", "1")
            put("高级附加/b/com.android.systemui", "2")
        }
        assertThrows(IOException::class.java) {
            assembler().assemble(repo, temporary.root.resolve("work-dup"), temporary.root.resolve("d.mtz"), options(PackageFormat.MTZ, duplicateCustom))
        }
    }

    @Test
    fun missingMaskThrowsMaskMissingExceptionAndCancellationCleansUp() {
        val repo = createRepo()
        assertTrue(File(repo, "addition/transform_config2.xml").delete())
        val output = temporary.root.resolve("out.zip")
        val work = temporary.root.resolve("work")
        assertThrows(MaskMissingException::class.java) {
            assembler().assemble(repo, work, output, options(PackageFormat.MODULE))
        }
        assertFalse(output.exists())
        assertFalse(work.exists())

        // 取消时同样清理工作目录与半成品
        File(repo, "addition/transform_config2.xml").writeText("mask-v2")
        var checks = 0
        val cancellable = PackageAssembler(moduleTemplate = { byteArrayOf() }, ensureActive = {
            if (++checks > 3) throw InterruptedException()
        })
        assertThrows(InterruptedException::class.java) {
            cancellable.assemble(repo, work, output, options(PackageFormat.MODULE))
        }
        assertFalse(output.exists())
        assertFalse(work.exists())
    }
}
