package me.purainity.miuiperfecticons.engine

import java.io.File
import java.io.IOException
import java.util.ArrayDeque

/** 清理缓存目录指定前缀下不属于当前快照的多余文件与空目录 */
object CacheContents {
    fun unexpected(root: File, prefixes: List<String>, expected: Set<String>, ensureActive: () -> Unit = {}): List<File> {
        val base = root.canonicalFile
        val parentDirs = HashSet<String>()
        expected.forEach { path ->
            var slash = path.lastIndexOf('/')
            while (slash > 0) {
                parentDirs.add(path.substring(0, slash))
                slash = path.lastIndexOf('/', slash - 1)
            }
        }

        val pending = ArrayDeque<File>()
        prefixes.forEach { prefix ->
            val clean = prefix.removeSuffix("/")
            require(RepositoryRules.validPath(clean))
            val target = File(base, clean)
            if (target.exists()) pending.add(target)
        }

        val extras = mutableListOf<File>()
        while (pending.isNotEmpty()) {
            ensureActive()
            val file = pending.removeFirst()
            val relative = file.relativeTo(base).invariantSeparatorsPath
            when {
                file.isDirectory -> {
                    if (relative !in parentDirs) extras.add(file)
                    else (file.listFiles() ?: throw IOException("无法读取缓存目录：$relative")).forEach(pending::add)
                }
                file.isFile -> if (relative !in expected) extras.add(file)
                file.exists() -> extras.add(file)
            }
        }
        return extras
    }

    fun removeUnexpected(files: List<File>, ensureActive: () -> Unit = {}) {
        fun deleteTree(target: File) {
            ensureActive()
            if (target.isDirectory) {
                (target.listFiles() ?: throw IOException("无法读取缓存目录：$target")).forEach(::deleteTree)
            }
            if (target.exists() && !target.delete()) {
                throw IOException("无法清理缓存文件：$target")
            }
        }
        files.forEach(::deleteTree)
    }
}
