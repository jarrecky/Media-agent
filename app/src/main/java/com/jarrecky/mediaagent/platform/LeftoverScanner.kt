package com.jarrecky.mediaagent.platform

import android.content.Context
import android.os.Environment
import com.jarrecky.mediaagent.domain.apps.Leftover
import com.jarrecky.mediaagent.domain.apps.LeftoverFinder
import com.jarrecky.mediaagent.domain.protection.ProtectionRules
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Finds leftovers of uninstalled apps in the shared storage (needs "All files access"). */
class LeftoverScanner(private val context: Context, private val protection: ProtectionChecker) {
    private val root: File get() = Environment.getExternalStorageDirectory()

    data class Found(val leftover: Leftover, val sizeBytes: Long)

    suspend fun scan(): List<Found> = withContext(Dispatchers.IO) {
        if (!AdvancedAccess.hasAllFiles()) return@withContext emptyList()
        val installed = context.packageManager.getInstalledApplications(0).map { it.packageName }.toSet()
        val media = File(root, "Android/media").listFiles()?.filter { it.isDirectory }?.map { it.name }.orEmpty()
        val top = root.listFiles()?.filter { it.isDirectory }?.map { it.name }.orEmpty()
        val rules = protection.rules()
        LeftoverFinder.find(media, top, installed)
            .filter { l -> rules.folders.none { ProtectionRules.inFolder(l.path, it) } }
            .map { Found(it, File(root, it.path).walkTopDown().filter { f -> f.isFile }.sumOf { f -> f.length() }) }
            .sortedByDescending { it.sizeBytes }
    }

    fun fileOf(leftover: Leftover) = File(root, leftover.path)
}
