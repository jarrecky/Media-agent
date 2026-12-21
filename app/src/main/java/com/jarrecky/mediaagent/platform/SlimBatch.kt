package com.jarrecky.mediaagent.platform

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import com.jarrecky.mediaagent.AppContainer
import com.jarrecky.mediaagent.data.db.MediaEntity
import com.jarrecky.mediaagent.data.db.ReviewDecisionEntity
import com.jarrecky.mediaagent.data.log.ActionKind
import com.jarrecky.mediaagent.data.log.ActionLog
import com.jarrecky.mediaagent.data.log.ActionPayload
import com.jarrecky.mediaagent.data.log.Replaced
import com.jarrecky.mediaagent.domain.cleanup.CleanupRule
import com.jarrecky.mediaagent.ui.formatBytes
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/**
 * Edits many photos in place, one by one, safely for batches of thousands:
 * - a problem with one file only skips that file;
 * - the History entry is written early and updated every [LOG_EVERY] files, so if the app is
 *   closed midway (or the phone switches off) every photo changed so far can still be undone;
 * - it stops, without changing anything more, when the phone runs low on space for backups.
 */
class SlimBatch(private val c: AppContainer, private val context: Context) {

    data class Result(val done: Int, val skipped: Int, val saved: Long, val stoppedForSpace: Boolean)

    suspend fun run(
        items: List<MediaEntity>,
        /** Rule whose "keep" answers and media flags are updated; null for photos chosen by hand. */
        rule: CleanupRule?,
        allowResize: Boolean,
        title: (done: Int, saved: Long) -> String,
        onProgress: (index: Int) -> Unit = {},
        /** Checked before each file; true ends the batch early (e.g. the charger was unplugged). */
        shouldStop: () -> Boolean = { false },
        transform: (ByteArray) -> ByteArray?,
    ): Result {
        val done = mutableListOf<Replaced>()
        var saved = 0L
        var skipped = 0
        var stoppedForSpace = false
        var logId: Long? = null

        suspend fun writeLog() {
            if (done.isEmpty()) return
            val payload = ActionPayload(replaced = done.toList())
            val id = logId
            if (id == null) {
                logId = ActionLog.record(c.db, ActionKind.REPLACED_IN_PLACE, title(done.size, saved), done.size, payload)
            } else {
                ActionLog.update(c.db, id, title(done.size, saved), done.size, payload)
            }
        }

        for ((i, m) in items.withIndex()) {
            if (shouldStop()) break
            onProgress(i)
            when (val outcome = c.inPlace.edit(Uri.parse(m.uri), m.id, allowResize = allowResize, transform = transform)) {
                is InPlaceEditor.Outcome.Done -> {
                    done += Replaced(m.id, m.uri, outcome.backup.absolutePath, rule?.name.orEmpty())
                    saved += m.sizeBytes - outcome.newSize
                    // The file is already changed: its bookkeeping must finish even if the job is being stopped.
                    withContext(NonCancellable) {
                      runCatching {
                        c.db.media().setSize(m.id, outcome.newSize)
                        when (rule) {
                            CleanupRule.MOTION_PHOTOS -> c.db.media().setMotion(m.id, false, null)
                            CleanupRule.OLD_PHOTOS, null -> c.db.media().setSlimmed(m.id, true)
                            else -> Unit
                        }
                      }
                      // First entry right away, then every LOG_EVERY files.
                      if (done.size == 1 || done.size % LOG_EVERY == 0) writeLog()
                    }
                }
                is InPlaceEditor.Outcome.Skipped -> {
                    skipped++
                    // Not changed (e.g. not really smaller): don't suggest it again.
                    if (rule != null) {
                        runCatching { c.db.reviewDecisions().upsert(listOf(ReviewDecisionEntity(m.id, rule.name, "KEEP", System.currentTimeMillis()))) }
                    }
                }
                is InPlaceEditor.Outcome.OutOfSpace -> {
                    stoppedForSpace = true
                    break
                }
            }
        }
        withContext(NonCancellable) { writeLog() }
        return Result(done.size, skipped, saved, stoppedForSpace)
    }

    /**
     * Backups that no History entry knows about: left behind when the app was closed during a
     * batch made by an earlier version. Photos that really were changed (the file is now smaller
     * than before) get one History entry, so they can still be undone; backups of photos that
     * were never changed are deleted.
     */
    suspend fun recoverOrphanedBackups() {
        val files = c.inPlace.backupDir.listFiles()?.filter { it.isFile } ?: return
        if (files.isEmpty()) return
        val referenced = c.db.actionLog().replacedPayloads()
            .flatMap { p -> runCatching { ActionLog.json.decodeFromString(ActionPayload.serializer(), p) }.getOrNull()?.replaced.orEmpty() }
            .map { it.backupPath }
            .toSet()
        // Backups younger than a few minutes may belong to a batch that is running right now.
        val settled = System.currentTimeMillis() - 2 * 60 * 1000
        val orphans = files.filter { it.absolutePath !in referenced && it.lastModified() < settled }
        if (orphans.isEmpty()) return

        val byId = orphans.groupBy { it.name.substringBefore('-').toLongOrNull() }
        val media = c.db.media().byIds(byId.keys.filterNotNull()).associateBy { it.id }
        val recovered = mutableListOf<Replaced>()
        for ((id, backups) in byId) {
            // Only the newest backup of a photo describes its current state.
            val sorted = backups.sortedByDescending { it.lastModified() }
            val newest = sorted.first()
            sorted.drop(1).forEach { it.delete() }
            if (id == null) {
                newest.delete()
                continue
            }
            val m = media[id]
            val uri = m?.uri ?: ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id).toString()
            val before = c.inPlace.originalSizeOf(newest)
            val now = runCatching { context.contentResolver.openFileDescriptor(Uri.parse(uri), "r")?.use { it.statSize } }.getOrNull()
            if (before != null && now != null && now in 1 until before) {
                val rule = if (m?.slimmed == true) CleanupRule.OLD_PHOTOS else CleanupRule.MOTION_PHOTOS
                recovered += Replaced(id, uri, newest.absolutePath, rule.name)
            } else {
                // The photo was never changed (the app closed before writing it): nothing to undo.
                newest.delete()
            }
        }
        // One entry per confirmation-sized part, so each can be undone with one confirmation.
        recovered.chunked(MediaActions.MAX_PER_REQUEST).forEach { part ->
            ActionLog.record(
                c.db, ActionKind.REPLACED_IN_PLACE,
                "Made ${part.size} photos smaller before the app closed unexpectedly",
                part.size, ActionPayload(replaced = part),
            )
        }
    }

    companion object {
        const val LOG_EVERY = 50

        /** History line for a batch: says what was done, not just "smaller". */
        fun historyTitle(rule: CleanupRule?, n: Int, saved: Long, suffix: String = ""): String = when (rule) {
            CleanupRule.MOTION_PHOTOS -> "Removed motion from $n ${if (n == 1) "photo" else "photos"}$suffix, saved ${formatBytes(saved)}"
            CleanupRule.OLD_PHOTOS -> "Compressed $n old ${if (n == 1) "photo" else "photos"}$suffix, saved ${formatBytes(saved)}"
            else -> "Made $n ${if (n == 1) "file" else "files"} smaller$suffix, saved ${formatBytes(saved)}"
        }

        fun summary(r: Result, what: String): String = buildString {
            append("Made ${r.done} $what smaller, saved ${formatBytes(r.saved)}.")
            if (r.skipped > 0) append(" ${r.skipped} left unchanged.")
            if (r.stoppedForSpace) append(" Stopped early: the phone is low on free space for the undo backups. Free some space and run it again for the rest.")
        }
    }
}
