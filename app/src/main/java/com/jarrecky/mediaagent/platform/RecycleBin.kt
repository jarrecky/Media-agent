package com.jarrecky.mediaagent.platform

import android.content.Context
import android.media.MediaScannerConnection
import android.os.Environment
import com.jarrecky.mediaagent.data.log.Binned
import java.io.File

/**
 * The app's own recycle bin for files Android's trash can't take (documents, downloads, app
 * leftovers) and for cleanups running in the background, where Android's trash would need a
 * confirmation on screen. Files are *moved* (instant, same storage), stay [KEEP_DAYS] days and
 * can be restored from History. Needs "All files access".
 *
 * The folder is hidden (name starting with a dot, plus ".nomedia"), so its photos don't show
 * up in galleries while they wait.
 */
class RecycleBin(private val context: Context) {
    val root: File get() = File(Environment.getExternalStorageDirectory(), ".MediaAgentRecycleBin")

    fun available() = AdvancedAccess.hasAllFiles()

    /** Moves the files in; returns what was moved (for History). */
    fun moveIn(files: List<File>): List<Binned> {
        if (!available()) return emptyList()
        val dir = File(root, "${System.currentTimeMillis()}").apply { mkdirs() }
        File(root, ".nomedia").takeIf { !it.exists() }?.createNewFile()
        val moved = files.mapIndexedNotNull { i, f ->
            val target = File(dir, "$i-${f.name}")
            if (f.exists() && f.renameTo(target)) Binned(f.absolutePath, target.absolutePath) else null
        }
        rescan(moved.flatMap { listOf(it.originalPath, it.binPath) })
        return moved
    }

    /** Puts files back where they were (with a suffix if something else took the name). */
    fun restore(items: List<Binned>): Int {
        var restored = 0
        for (b in items) {
            val from = File(b.binPath)
            if (!from.exists()) continue
            var dest = File(b.originalPath)
            if (dest.exists()) dest = File(dest.parentFile, dest.nameWithoutExtension + " (restored)." + dest.extension)
            dest.parentFile?.mkdirs()
            if (from.renameTo(dest)) restored++
        }
        rescan(items.flatMap { listOf(it.originalPath, it.binPath) })
        return restored
    }

    /** Deletes what has been in the bin longer than [KEEP_DAYS]. */
    fun purge(now: Long = System.currentTimeMillis()) {
        if (!available()) return
        root.listFiles()?.filter { it.isDirectory }?.forEach { dir ->
            val at = dir.name.toLongOrNull() ?: return@forEach
            if (now - at > KEEP_DAYS * DAY) dir.deleteRecursively()
        }
    }

    fun sizeBytes(): Long = if (!available()) 0 else root.walkTopDown().filter { it.isFile }.sumOf { it.length() }

    fun emptyNow() {
        if (available()) root.listFiles()?.filter { it.isDirectory }?.forEach { it.deleteRecursively() }
    }

    /** Keeps Android's media database (and so the galleries) in step with the moves. */
    private fun rescan(paths: List<String>) {
        if (paths.isNotEmpty()) MediaScannerConnection.scanFile(context, paths.toTypedArray(), null, null)
    }

    companion object {
        const val KEEP_DAYS = 30L
        private const val DAY = 24 * 60 * 60 * 1000L
    }
}
