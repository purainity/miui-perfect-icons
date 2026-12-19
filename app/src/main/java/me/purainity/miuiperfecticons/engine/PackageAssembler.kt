package me.purainity.miuiperfecticons.engine

import me.purainity.miuiperfecticons.config.IconTheme
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipException
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/** 单次产物装配的输入选项 */
data class AssemblyOptions(
    val theme: IconTheme,
    val useNewMask: Boolean,
    val disableAll: Boolean,
    val disabledPackages: Set<String>,
    val customIcons: File?,
    val format: PackageFormat,
    val timestamp: Date,
)

enum class PackageFormat { MTZ, MODULE }

/** 仓库缓存中缺少本次装配所选的遮罩文件 */
class MaskMissingException : IOException()

/**
 * 本地产物装配器（与原版 module.sh pack() 等价）
 * 模块产物与原版逐文件一致；MTZ 产物按开发文档 6.2 实施三处格式修正
 */
class PackageAssembler(
    private val moduleTemplate: (String) -> ByteArray,
    private val ensureActive: () -> Unit = {},
    private val log: (String) -> Unit = {},
) {
    fun assemble(repo: File, workspace: File, output: File, options: AssemblyOptions) {
        require(!workspace.exists()) { "工作目录已存在" }
        require(repo.isDirectory) { "图标缓存不存在" }
        require(options.theme.id.matches(RepositoryRules.THEME_ID_PATTERN)) { "主题标识无效" }
        workspace.mkdirsOrThrow()
        try {
            val iconDir = File(workspace, "icon-content")
            val resultDir = File(workspace, "result")
            val drawable = File(iconDir, "res/drawable-xxhdpi").apply { mkdirsOrThrow() }
            val dynamic = File(iconDir, "layer_animating_icons")
            resultDir.mkdirsOrThrow()
            log("正在导出${options.theme.assemblyName}…")

            val base = File(repo, "icons")
            val theme = File(repo, "themes/${options.theme.id}")
            require(base.isDirectory && theme.isDirectory) { "缓存缺少主图标库或主题资源" }

            // 1-3. 基础库 → 主题覆盖 → 共用动态图标（复刻服务端 CI，lrone/luck7 除外）
            copyContents(base, drawable)
            copyContents(File(theme, "icons"), drawable)
            copyContents(File(theme, "layer_animating_icons"), dynamic)
            if (options.theme.id !in setOf("lrone", "luck7")) {
                copyContents(File(repo, "themes/common/layer_animating_icons"), dynamic)
            }

            // 4. denylist 过滤（先于自定义图标导入，保留原版既定设计）
            applyDenylist(dynamic, options)

            // 5. 遮罩配置（单一来源：取仓库缓存）
            val maskName = if (options.useNewMask) "transform_config2.xml" else "transform_config.xml"
            val mask = File(repo, "addition/$maskName")
            if (!mask.isFile) throw MaskMissingException()
            File(iconDir, "transform_config.xml").writeBytes(mask.readBytes())

            // 6. 自定义图标导入
            options.customIcons?.let { custom ->
                require(custom.isDirectory) { "自定义图标目录不可访问" }
                log("正在导入自定义图标…")
                copyContents(File(custom, "静态图标"), drawable)
                copyContents(File(custom, "动态图标"), dynamic)
                copyContents(File(custom, "高级附加"), File(resultDir, "addons"))
            }

            // 7. 扁平 png 分离（仅模块执行；MTZ 留在 icons 内）
            if (options.format == PackageFormat.MODULE) {
                val flatDir = File(resultDir, "miui_mod_icons").apply { mkdirsOrThrow() }
                drawable.listFiles().orEmpty()
                    .filter { it.isFile && it.name.endsWith(".png") }
                    .forEach { source ->
                        ensureActive()
                        moveOrCopy(source, File(flatDir, source.name))
                    }
            }

            // 8. 打包 icons 内部归档并装配外层外壳
            log("正在打包图标资源…")
            zipContents(iconDir, File(resultDir, "icons"))
            if (options.format == PackageFormat.MTZ) {
                assembleMtzOuter(repo, resultDir, options)
            } else {
                assembleModuleOuter(resultDir, options)
            }

            log("正在打包产物…")
            zipContents(resultDir, output)
        } catch (error: Throwable) {
            output.delete()
            throw error
        } finally {
            workspace.deleteRecursively()
        }
    }

    private fun applyDenylist(dynamic: File, options: AssemblyOptions) {
        if (options.disableAll) {
            log("正在禁用所有动态图标…")
            if (dynamic.exists() && !dynamic.deleteRecursively()) throw IOException("无法清除动态图标")
        } else if (options.disabledPackages.isNotEmpty()) {
            log("正在禁用 ${options.disabledPackages.size} 个应用的动态图标…")
            options.disabledPackages.sorted().forEach { pkg ->
                ensureActive()
                val target = File(dynamic, pkg)
                if (target.exists() && !target.deleteRecursively()) throw IOException("无法删除动态图标：$pkg")
            }
        }
    }

    /** MTZ 外壳合并：替换 description 占位串、递归展平高级附加、写入或校验 com.miui.home */
    private fun assembleMtzOuter(repo: File, resultDir: File, options: AssemblyOptions) {
        val shell = File(repo, "addition/mtz")
        require(shell.isDirectory && File(shell, "description.xml").isFile && File(shell, "com.miui.home").isFile) {
            "缓存缺少 MTZ 外壳"
        }
        copyContents(shell, resultDir)
        log("正在合并 MTZ 外壳…")
        val description = File(resultDir, "description.xml")
        description.writeText(
            description.readText(Charsets.UTF_8).replace("themename", options.theme.assemblyName),
            Charsets.UTF_8,
        )
        // 清除仓库原件中的 4 字节文本桩，避免混入产物
        if (!File(resultDir, "com.miui.home").delete()) throw IOException("无法清除 MTZ 外壳的 com.miui.home 桩")
        flattenAddons(resultDir)
        val home = File(resultDir, "com.miui.home")
        if (home.isFile) {
            verifyReadableZip(home)
        } else {
            home.writeBytes(EMPTY_ZIP)
        }
    }

    /** Magisk 模块外层：7 行 module.prop + 三个与原版 heredoc 一致的内置脚本 */
    private fun assembleModuleOuter(resultDir: File, options: AssemblyOptions) {
        val version = SimpleDateFormat("yyyyMMddHHmm", Locale.ROOT).format(options.timestamp)
        File(resultDir, "module.prop").writeText(
            "id=MIUIiconsplus\n" +
                "name=MIUI 完美图标补全\n" +
                "author=@PedroZ\n" +
                "description=使用${options.theme.assemblyName}并补全MIUI完美图标\n" +
                "version=$version\n" +
                "theme=${options.theme.assemblyName}\n" +
                "themeid=${options.theme.id}\n",
        )
        File(resultDir, "post-fs-data.sh").writeBytes(moduleTemplate("post-fs-data.sh"))
        File(resultDir, "customize.sh").writeBytes(moduleTemplate("customize.sh"))
        val metaInf = File(resultDir, "META-INF/com/google/android").apply { mkdirsOrThrow() }
        File(metaInf, "updater-script").writeText("#MAGISK\n")
        File(metaInf, "update-binary").writeBytes(moduleTemplate("update-binary"))
    }

    /** 将高级附加按文件名递归展平至 MTZ 根（对齐模块侧 unzip -oj 语义），拦截保留名与重名冲突 */
    private fun flattenAddons(resultDir: File) {
        val addons = File(resultDir, "addons")
        if (!addons.isDirectory) return
        val sources = LinkedHashMap<String, File>()
        addons.walkTopDown().sortedBy { it.path }.forEach { file ->
            ensureActive()
            if (!file.isFile) return@forEach
            if (file.name.lowercase(Locale.ROOT) in MTZ_RESERVED_ROOT_NAMES) {
                throw IOException("高级附加占用 MTZ 保留名：${file.name}")
            }
            if (sources.put(file.name, file) != null) {
                throw IOException("高级附加存在同名文件：${file.name}")
            }
        }
        sources.forEach { (name, source) -> moveOrCopy(source, File(resultDir, name)) }
        if (!addons.deleteRecursively()) throw IOException("无法删除高级附加暂存目录")
    }

    /** 校验高级附加提供的 com.miui.home 为完整可读的 zip 文件 */
    private fun verifyReadableZip(file: File) {
        try {
            ZipFile(file).use { zip ->
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                zip.entries().asSequence().forEach { entry ->
                    val crc = CRC32()
                    zip.getInputStream(entry).use { input ->
                        while (true) {
                            ensureActive()
                            val count = input.read(buffer)
                            if (count < 0) break
                            crc.update(buffer, 0, count)
                        }
                    }
                    if (crc.value != entry.crc) throw ZipException("CRC 校验失败：${entry.name}")
                }
            }
        } catch (error: ZipException) {
            throw IOException("高级附加的 com.miui.home 不是有效的 zip 文件", error)
        }
    }

    private fun copyContents(source: File, destination: File) {
        if (!source.exists()) return
        if (!source.isDirectory) throw IOException("不是目录：$source")
        source.listFiles()?.sortedBy { it.name }?.forEach { copyTree(it, File(destination, it.name)) }
            ?: throw IOException("无法读取目录：$source")
    }

    private fun copyTree(source: File, destination: File) {
        ensureActive()
        when {
            source.isDirectory -> {
                if (destination.exists() && !destination.isDirectory && !destination.delete()) {
                    throw IOException("无法覆盖文件：$destination")
                }
                destination.mkdirsOrThrow()
                copyContents(source, destination)
            }
            source.isFile -> {
                if (destination.isDirectory && !destination.deleteRecursively()) {
                    throw IOException("无法覆盖目录：$destination")
                }
                destination.parentFile?.mkdirsOrThrow()
                source.inputStream().buffered().use { input ->
                    destination.outputStream().buffered().use { output ->
                        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                        while (true) {
                            ensureActive()
                            val count = input.read(buffer)
                            if (count < 0) break
                            output.write(buffer, 0, count)
                        }
                    }
                }
            }
            else -> throw IOException("无法读取文件：$source")
        }
    }

    private fun moveOrCopy(source: File, destination: File) {
        if (!source.renameTo(destination)) {
            copyTree(source, destination)
            if (!source.delete()) throw IOException("无法移动文件：$source")
        }
    }

    private fun zipContents(root: File, target: File) {
        target.parentFile?.mkdirsOrThrow()
        ZipOutputStream(target.outputStream().buffered()).use { zip ->
            fun add(file: File, name: String) {
                ensureActive()
                if (file.isDirectory) {
                    zip.putNextEntry(ZipEntry("$name/"))
                    zip.closeEntry()
                    file.listFiles()?.sortedBy { it.name }?.forEach { add(it, "$name/${it.name}") }
                        ?: throw IOException("无法读取目录：$file")
                } else {
                    zip.putNextEntry(ZipEntry(name))
                    file.inputStream().buffered().use { input ->
                        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                        while (true) {
                            ensureActive()
                            val count = input.read(buffer)
                            if (count < 0) break
                            zip.write(buffer, 0, count)
                        }
                    }
                    zip.closeEntry()
                }
            }
            root.listFiles()?.sortedBy { it.name }?.forEach { add(it, it.name) }
                ?: throw IOException("无法读取打包目录：$root")
        }
    }

    private fun File.mkdirsOrThrow() {
        if (!isDirectory && !mkdirs()) throw IOException("无法创建目录：$this")
    }

    private companion object {
        /** MTZ 根目录保留名（大小写不敏感）；com.miui.home 不在列，允许附加替换 */
        val MTZ_RESERVED_ROOT_NAMES = setOf(
            "icons", "description.xml", "miui_mod_icons", "preview", "wallpaper",
            "addons", "module.prop", "meta-inf", "system", "dynamicicons",
        )

        /** 22 字节最小合法空 zip（裸 EOCD），与原版 customize.sh 写入 dynamicicons 桩一致 */
        val EMPTY_ZIP = byteArrayOf(
            0x50, 0x4B, 0x05, 0x06,
            0x00, 0x00, 0x00, 0x00,
            0x00, 0x00, 0x00, 0x00,
            0x00, 0x00, 0x00, 0x00,
            0x00, 0x00, 0x00, 0x00,
            0x00, 0x00,
        )
    }
}
