package com.jarrecky.mediaagent.work

import android.net.Uri
import com.jarrecky.mediaagent.AppContainer
import com.jarrecky.mediaagent.data.log.ActionKind
import com.jarrecky.mediaagent.data.log.ActionLog
import com.jarrecky.mediaagent.data.log.ActionPayload
import com.jarrecky.mediaagent.domain.cleanup.CleanupRule
import com.jarrecky.mediaagent.platform.AdvancedAccess
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Runs the chosen cleanups without asking: the same files the review screens would pre-mark
 * (protected files and "keep" answers respected), moved to the app's recycle bin so everything
 * can be put back from History for 30 days.
 */
class ScheduledCleanup(private val c: AppContainer) {

    data class Outcome(val moved: Int, val bytes: Long, val needsAccess: Boolean = false)

    suspend fun run(): Outcome = withContext(Dispatchers.IO) {
        if (!AdvancedAccess.hasAllFiles()) return@withContext Outcome(0, 0, needsAccess = true)
        val s = c.settings.current().schedule
        val files = ArrayList<File>()
        val mediaIdByPath = HashMap<String, Long>()

        val rules = buildList {
            if (s.screenshots) add(CleanupRule.SCREENSHOTS)
            if (s.temporary) add(CleanupRule.TEMPORARY)
            if (s.photoDuplicates) add(CleanupRule.DUPLICATES)
        }
        for (rule in rules) {
            for (section in c.cleanup.sections(rule).filter { it.preselected }) {
                for (m in section.items) {
                    val path = c.actions.absolutePathOf(Uri.parse(m.uri)) ?: continue
                    files += File(path)
                    mediaIdByPath[File(path).absolutePath] = m.id
                }
            }
        }
        if (s.leftovers) files += c.leftovers.scan().filter { it.leftover.certain }.map { c.leftovers.fileOf(it.leftover) }
        if (s.fileDuplicates) files += c.duplicateFiles.scan().flatMap { set -> set.extra.map { c.duplicateFiles.fileOf(it) } }

        val unique = files.distinctBy { it.absolutePath }
        val bytes = unique.sumOf { f -> if (f.isDirectory) f.walkTopDown().filter { it.isFile }.sumOf { it.length() } else f.length() }
        val moved = c.recycleBin.moveIn(unique)
        if (moved.isNotEmpty()) {
            ActionLog.record(c.db, ActionKind.MOVED_TO_RECYCLE_BIN, "Scheduled cleanup: moved ${moved.size} items to the recycle bin", moved.size, ActionPayload(binned = moved))
            // Forget only what really moved; a file that couldn't be moved stays known to the app.
            c.db.media().delete(moved.mapNotNull { mediaIdByPath[it.originalPath] })
        }
        Outcome(moved.size, if (moved.size == unique.size) bytes else moved.sumOf { File(it.binPath).length() })
    }
}
