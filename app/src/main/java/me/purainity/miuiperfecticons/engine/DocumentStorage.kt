package me.purainity.miuiperfecticons.engine

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** 封装 SAF 与 MediaStore 文件读写，承载自定义图标目录管理、导入与产物保存 */
class DocumentStorage(context: Context, private val ensureActive: () -> Unit = {}) {
    private val resolver = context.contentResolver

    data class Child(val id: String, val name: String, val mime: String, val uri: Uri) {
        val isDirectory: Boolean get() = mime == DocumentsContract.Document.MIME_TYPE_DIR
    }

    data class SavedFile(val uri: Uri, val label: String, val mime: String)

    fun hasWriteAccess(uri: Uri): Boolean =
        resolver.persistedUriPermissions.any { it.uri == uri && it.isWritePermission }

    fun hasReadWriteAccess(uri: Uri): Boolean =
        resolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission && it.isWritePermission }

    fun root(tree: Uri): Uri =
        DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))

    fun children(tree: Uri, parent: Uri = root(tree)): List<Child> {
        val parentId = DocumentsContract.getDocumentId(parent)
        val queryUri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
        )
        return resolver.query(queryUri, projection, null, null, null)?.use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    ensureActive()
                    val childId = cursor.getString(0) ?: continue
                    val name = cursor.getString(1) ?: continue
                    val mime = cursor.getString(2) ?: continue
                    add(Child(childId, name, mime, DocumentsContract.buildDocumentUriUsingTree(tree, childId)))
                }
            }
        } ?: throw IOException("无法读取授权目录")
    }

    /** 确保自定义目录下三个分类子目录与 .nomedia 存在 */
    fun ensureCustomFolders(tree: Uri) {
        if (!hasWriteAccess(tree)) throw IOException("自定义图标目录授权已失效，请重新选择")
        val rootUri = root(tree)
        val existing = children(tree, rootUri)
        CUSTOM_CATEGORIES.forEach { name ->
            val found = existing.firstOrNull { it.name == name }
            when {
                found == null -> DocumentsContract.createDocument(resolver, rootUri, DocumentsContract.Document.MIME_TYPE_DIR, name)
                    ?: throw IOException("无法创建目录：$name")
                !found.isDirectory -> throw IOException("自定义图标目录中存在同名文件：$name")
            }
        }
        if (existing.none { it.name == ".nomedia" }) {
            DocumentsContract.createDocument(resolver, rootUri, "application/octet-stream", ".nomedia")
        }
    }

    /** 将授权目录中的三类自定义图标递归复制到私有临时目录供装配使用 */
    fun snapshotCustom(tree: Uri, destination: File) {
        if (resolver.persistedUriPermissions.none { it.uri == tree && it.isReadPermission }) {
            throw IOException("自定义图标目录授权已失效，请重新选择")
        }
        destination.mkdirs()
        children(tree)
            .filter { it.isDirectory && it.name in CUSTOM_CATEGORIES }
            .forEach { copyDirectoryToLocal(tree, it.uri, File(destination, it.name)) }
    }

    /** 将 SAF 选中的文件或目录导入指定分类子目录 */
    fun importDocuments(destinationTree: Uri, category: String, sources: List<Uri>, sourceIsTree: Boolean) {
        require(category in CUSTOM_CATEGORIES)
        ensureCustomFolders(destinationTree)
        val target = children(destinationTree).firstOrNull { it.name == category && it.isDirectory }
            ?: throw IOException("自定义图标目录不存在")
        sources.forEach { source ->
            ensureActive()
            if (sourceIsTree) {
                val sourceRoot = root(source)
                val sourceId = DocumentsContract.getDocumentId(sourceRoot)
                if (source.authority == destinationTree.authority &&
                    (target.id == sourceId || target.id.startsWith("$sourceId/"))
                ) {
                    throw IOException("不能将自定义目录导入自身")
                }
                val name = queryName(sourceRoot)
                val existing = children(destinationTree, target.uri).firstOrNull { it.name == name && it.isDirectory }
                if (existing != null && sameDocument(sourceRoot, existing.uri)) throw IOException("不能将目录导入自身")
                val destDir = ensureSubdirectory(destinationTree, target.uri, name)
                importDirectory(source, sourceRoot, destinationTree, destDir)
            } else {
                val name = queryName(source)
                val mime = resolver.getType(source) ?: "application/octet-stream"
                importFile(source, destinationTree, target.uri, name, mime)
            }
        }
    }

    /** 保存产物：未指定 SAF 目录时通过 MediaStore 写入公共 Download，否则写入授权目录 */
    fun save(
        output: File,
        name: String,
        mime: String,
        tree: Uri?,
        replaceExisting: Boolean = false,
    ): SavedFile {
        require(validName(name))
        if (tree == null) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name)
                put(MediaStore.Downloads.MIME_TYPE, mime)
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IOException("无法创建下载文件")
            try {
                writeFileToUri(output, uri, "w")
                ensureActive()
                val complete = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
                if (resolver.update(uri, complete, null, null) != 1) throw IOException("无法完成输出文件")
                val savedName = runCatching { queryName(uri) }.getOrDefault(name)
                return SavedFile(uri, "Download/$savedName", mime)
            } catch (error: Throwable) {
                runCatching { resolver.delete(uri, null, null) }
                throw error
            }
        }

        if (!hasWriteAccess(tree)) throw IOException("目录授权已失效，请重新选择")
        val rootUri = root(tree)
        val existing = if (replaceExisting) {
            children(tree, rootUri).firstOrNull { !it.isDirectory && it.name == name }
        } else {
            null
        }
        val uri = existing?.uri ?: DocumentsContract.createDocument(resolver, rootUri, mime, name)
            ?: throw IOException("无法在选定目录创建文件")
        try {
            writeFileToUri(output, uri, if (existing != null) "wt" else "w")
            ensureActive()
            val savedName = runCatching { queryName(uri) }.getOrDefault(name)
            return SavedFile(uri, "${DocumentsContract.getTreeDocumentId(tree)}/$savedName", mime)
        } catch (error: Throwable) {
            if (existing == null) runCatching { DocumentsContract.deleteDocument(resolver, uri) }
            throw error
        }
    }

    private fun copyDirectoryToLocal(tree: Uri, source: Uri, target: File) {
        if (!target.isDirectory && !target.mkdirs()) throw IOException("无法创建临时目录")
        children(tree, source).forEach { child ->
            ensureActive()
            if (!validName(child.name)) throw IOException("自定义图标包含无效文件名")
            val dest = File(target, child.name)
            if (child.isDirectory) {
                copyDirectoryToLocal(tree, child.uri, dest)
            } else {
                resolver.openInputStream(child.uri)?.use { input ->
                    dest.outputStream().buffered().use { output -> copyStream(input, output) }
                } ?: throw IOException("无法读取自定义图标：${child.name}")
            }
        }
    }

    private fun importDirectory(sourceTree: Uri, source: Uri, destinationTree: Uri, destination: Uri) {
        if (sameDocument(source, destination)) throw IOException("不能将目录导入自身")
        children(sourceTree, source).forEach { child ->
            ensureActive()
            if (!validName(child.name)) throw IOException("导入内容包含无效文件名")
            if (child.isDirectory) {
                val sub = ensureSubdirectory(destinationTree, destination, child.name)
                importDirectory(sourceTree, child.uri, destinationTree, sub)
            } else {
                importFile(child.uri, destinationTree, destination, child.name, child.mime)
            }
        }
    }

    private fun ensureSubdirectory(tree: Uri, parent: Uri, name: String): Uri {
        if (!validName(name)) throw IOException("导入内容包含无效文件名")
        val existing = children(tree, parent).firstOrNull { it.name == name }
        if (existing != null) {
            if (!existing.isDirectory) throw IOException("已有同名文件：$name")
            return existing.uri
        }
        return DocumentsContract.createDocument(resolver, parent, DocumentsContract.Document.MIME_TYPE_DIR, name)
            ?: throw IOException("无法创建目录：$name")
    }

    private fun importFile(source: Uri, tree: Uri, parent: Uri, name: String, mime: String) {
        if (!validName(name)) throw IOException("导入内容包含无效文件名")
        val existing = children(tree, parent).firstOrNull { it.name == name }
        if (existing?.isDirectory == true) throw IOException("已有同名目录：$name")
        if (existing != null && sameDocument(existing.uri, source)) throw IOException("不能将文件导入自身")
        val target = existing?.uri ?: DocumentsContract.createDocument(resolver, parent, mime, name)
            ?: throw IOException("无法创建文件：$name")
        try {
            resolver.openInputStream(source)?.use { input ->
                resolver.openOutputStream(target, "wt")?.use { output -> copyStream(input, output) }
                    ?: throw IOException("无法写入文件：$name")
            } ?: throw IOException("无法读取文件：$name")
        } catch (error: Throwable) {
            if (existing == null) runCatching { DocumentsContract.deleteDocument(resolver, target) }
            throw error
        }
    }

    private fun writeFileToUri(source: File, target: Uri, mode: String) {
        source.inputStream().buffered().use { input ->
            resolver.openOutputStream(target, mode)?.use { output -> copyStream(input, output) }
                ?: throw IOException("无法写入输出文件")
        }
    }

    private fun sameDocument(first: Uri, second: Uri): Boolean {
        if (first == second) return true
        if (first.authority != second.authority) return false
        return runCatching {
            DocumentsContract.getDocumentId(first) == DocumentsContract.getDocumentId(second)
        }.getOrDefault(false)
    }

    private fun queryName(uri: Uri): String =
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }?.takeIf(::validName) ?: throw IOException("无法读取导入文件名")

    private fun copyStream(input: InputStream, output: OutputStream) {
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        while (true) {
            ensureActive()
            val count = input.read(buffer)
            if (count < 0) break
            output.write(buffer, 0, count)
        }
    }

    private fun validName(name: String): Boolean = name.isNotEmpty() && name != "." && name != ".." &&
        '/' !in name && '\\' !in name && '\u0000' !in name

    companion object {
        val CUSTOM_CATEGORIES = setOf("静态图标", "动态图标", "高级附加")
    }
}
