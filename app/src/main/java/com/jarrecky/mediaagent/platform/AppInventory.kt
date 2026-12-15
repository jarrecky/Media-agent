package com.jarrecky.mediaagent.platform

import android.app.usage.StorageStatsManager
import android.app.usage.UsageStatsManager
import android.content.ContentValues
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Process
import android.os.storage.StorageManager
import android.provider.MediaStore
import androidx.core.graphics.drawable.toBitmap
import com.jarrecky.mediaagent.domain.apps.AppInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Installed apps with their sizes and last use (sizes and use need "Usage access"). */
class AppInventory(private val context: Context) {
    private val pm get() = context.packageManager

    suspend fun load(): List<AppInfo> = withContext(Dispatchers.IO) {
        val usage = AdvancedAccess.hasUsageAccess(context)
        val now = System.currentTimeMillis()
        val lastUsed: Map<String, Long> = if (usage) {
            context.getSystemService(UsageStatsManager::class.java)
                .queryAndAggregateUsageStats(now - 2L * 365 * 24 * 60 * 60 * 1000, now)
                .mapValues { it.value.lastTimeUsed }
        } else {
            emptyMap()
        }
        val stats = context.getSystemService(StorageStatsManager::class.java)
        pm.getInstalledApplications(PackageManager.GET_META_DATA)
            .filter { it.packageName != context.packageName }
            .map { ai ->
                val s = if (usage) runCatching { stats.queryStatsForPackage(StorageManager.UUID_DEFAULT, ai.packageName, Process.myUserHandle()) }.getOrNull() else null
                val pi = runCatching { pm.getPackageInfo(ai.packageName, 0) }.getOrNull()
                AppInfo(
                    packageName = ai.packageName,
                    label = pm.getApplicationLabel(ai).toString(),
                    isSystem = ai.flags and ApplicationInfo.FLAG_SYSTEM != 0 && ai.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP == 0,
                    installedAt = pi?.firstInstallTime ?: 0,
                    versionName = pi?.versionName,
                    appBytes = s?.appBytes,
                    dataBytes = s?.let { it.dataBytes - it.cacheBytes },
                    cacheBytes = s?.cacheBytes,
                    lastUsedAt = lastUsed[ai.packageName]?.takeIf { it > 0 },
                )
            }
    }

    fun icon(packageName: String): Bitmap? =
        runCatching { pm.getApplicationIcon(packageName).toBitmap(96, 96) }.getOrNull()

    fun launchIntent(packageName: String) = pm.getLaunchIntentForPackage(packageName)

    /**
     * Saves the app's installation file to Downloads/MediaAgent. For apps split into several
     * files only the main one is saved (enough to see the app, not always to reinstall it).
     */
    suspend fun exportApk(app: AppInfo): String? = withContext(Dispatchers.IO) {
        val ai = runCatching { pm.getApplicationInfo(app.packageName, 0) }.getOrNull() ?: return@withContext null
        val source = File(ai.sourceDir)
        val name = "${app.label.replace(Regex("[^\\p{L}\\p{N} ._-]"), "")}-${app.versionName ?: "app"}.apk"
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, "application/vnd.android.package-archive")
            put(MediaStore.MediaColumns.RELATIVE_PATH, "Download/MediaAgent/")
        }
        val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return@withContext null
        runCatching {
            context.contentResolver.openOutputStream(uri)?.use { out -> source.inputStream().use { it.copyTo(out) } }
            "Download/MediaAgent/$name"
        }.getOrElse {
            context.contentResolver.delete(uri, null, null)
            null
        }
    }
}
