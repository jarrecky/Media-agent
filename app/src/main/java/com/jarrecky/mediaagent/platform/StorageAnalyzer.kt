package com.jarrecky.mediaagent.platform

import android.app.usage.StorageStatsManager
import android.content.Context
import android.os.Environment
import android.os.Process
import android.os.StatFs
import android.os.storage.StorageManager
import android.provider.MediaStore
import com.jarrecky.mediaagent.domain.storage.FileEntry
import com.jarrecky.mediaagent.domain.storage.FolderTree
import com.jarrecky.mediaagent.domain.storage.StorageBreakdown
import com.jarrecky.mediaagent.domain.storage.StorageSegment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Reads what fills the phone: Android's own counts, and a walk over the shared storage. */
class StorageAnalyzer(private val context: Context) {

    val root: File get() = Environment.getExternalStorageDirectory()

    /** Full breakdown with "Usage access"; without it only total and free space. */
    suspend fun breakdown(): StorageBreakdown = withContext(Dispatchers.IO) {
        val stats = context.getSystemService(StorageStatsManager::class.java)
        val uuid = StorageManager.UUID_DEFAULT
        val total = runCatching { stats.getTotalBytes(uuid) }.getOrElse { StatFs(root.path).totalBytes }
        val free = runCatching { stats.getFreeBytes(uuid) }.getOrElse { StatFs(root.path).availableBytes }
        if (!AdvancedAccess.hasUsageAccess(context)) {
            return@withContext StorageBreakdown(total, free, listOf(StorageSegment("Used", total - free)))
        }
        runCatching {
            val user = Process.myUserHandle()
            val apps = stats.queryStatsForUser(uuid, user)
            val ext = stats.queryExternalStatsForUser(uuid, user)
            StorageBreakdown.of(
                total, free, appsAndData = apps.appBytes + apps.dataBytes,
                images = ext.imageBytes, videos = ext.videoBytes, audio = ext.audioBytes,
                sharedTotal = ext.totalBytes, sharedAppData = ext.appBytes,
            )
        }.getOrElse { StorageBreakdown(total, free, listOf(StorageSegment("Used", total - free))) }
    }

    /**
     * Every file on the shared storage with "All files access" (Android/data and Android/obb
     * stay hidden from all apps), otherwise the photos, videos and audio Android knows about.
     */
    suspend fun scan(onProgress: (Int) -> Unit = {}): FolderTree = withContext(Dispatchers.IO) {
        val files = ArrayList<FileEntry>()
        if (AdvancedAccess.hasAllFiles()) {
            val rootPath = root.absolutePath
            root.walkTopDown()
                .onEnter { dir -> !dir.name.startsWith(".MediaAgentRecycleBin") }
                .filter { it.isFile }
                .forEach { f ->
                    files += FileEntry(f.absolutePath.removePrefix(rootPath).trimStart('/'), f.length())
                    if (files.size % 500 == 0) onProgress(files.size)
                }
        } else {
            context.contentResolver.query(
                MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL),
                arrayOf(MediaStore.MediaColumns.RELATIVE_PATH, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.SIZE),
                null, null, null,
            )?.use { c ->
                while (c.moveToNext()) {
                    val dir = c.getString(0) ?: continue
                    val name = c.getString(1) ?: continue
                    files += FileEntry(dir.trimEnd('/') + "/" + name, c.getLong(2))
                }
            }
        }
        onProgress(files.size)
        FolderTree.build(files)
    }

    fun fileOf(entry: FileEntry) = File(root, entry.path)
}
