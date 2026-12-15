package com.jarrecky.mediaagent.platform

import android.app.PendingIntent
import android.net.Uri
import com.jarrecky.mediaagent.AppContainer
import com.jarrecky.mediaagent.data.db.ActionLogEntity
import com.jarrecky.mediaagent.data.db.TaskStatus
import com.jarrecky.mediaagent.data.log.ActionKind
import com.jarrecky.mediaagent.data.log.ActionLog
import com.jarrecky.mediaagent.data.settings.IgnoredPlaces
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Undoes logged actions. Restoring from the trash and moving files back need the user's
 * confirmation in a system dialog, so undo happens in two steps: [consentFor] gives the
 * dialog to show (or null), then [finish] does the rest once the user agreed.
 */
class UndoManager(private val c: AppContainer) {

    fun consentFor(entry: ActionLogEntity): PendingIntent? {
        val p = ActionLog.payloadOf(entry)
        return when (ActionLog.kindOf(entry)) {
            ActionKind.TRASHED, ActionKind.ORIGINALS_TRASHED_AFTER_COMPRESSION, ActionKind.DELETED_COMPLETELY ->
                p.uris.takeIf { it.isNotEmpty() }?.let { c.actions.untrashRequest(it.map(Uri::parse)) }
            ActionKind.MOVED_TO_ALBUM -> p.moves.takeIf { it.isNotEmpty() }?.let { m -> c.actions.writeRequest(m.map { Uri.parse(it.uri) }) }
            ActionKind.REPLACED_IN_PLACE -> p.replaced.takeIf { it.isNotEmpty() }?.let { r -> c.actions.writeRequest(r.map { Uri.parse(it.uri) }) }
            ActionKind.PLACE_IGNORED, ActionKind.MOVED_TO_RECYCLE_BIN, null -> null
        }
    }

    /** Returns a message for the user. */
    suspend fun finish(entry: ActionLogEntity): String = withContext(Dispatchers.IO) {
        val p = ActionLog.payloadOf(entry)
        val now = System.currentTimeMillis()
        val message = when (ActionLog.kindOf(entry)) {
            ActionKind.TRASHED -> "Restored ${p.uris.size} from the trash."
            ActionKind.ORIGINALS_TRASHED_AFTER_COMPRESSION -> {
                // The originals are back, so the compressed copies would be duplicates.
                p.copies.forEach { c.actions.deleteOwn(Uri.parse(it)) }
                if (p.taskIds.isNotEmpty()) c.db.compression().setStatus(p.taskIds, TaskStatus.REVERTED, now)
                "Restored ${p.uris.size} originals and removed their compressed copies."
            }
            ActionKind.DELETED_COMPLETELY -> {
                if (p.taskIds.isNotEmpty()) c.db.compression().setStatus(p.taskIds, TaskStatus.REVERTED, now)
                "Restored ${p.uris.size} originals from the trash."
            }
            ActionKind.MOVED_TO_ALBUM -> {
                val moved = p.moves.count { c.actions.moveToFolder(Uri.parse(it.uri), it.fromPath) }
                "Moved $moved files back to where they were."
            }
            ActionKind.REPLACED_IN_PLACE -> {
                val restored = p.replaced.count { r ->
                    val ok = c.inPlace.restore(Uri.parse(r.uri), java.io.File(r.backupPath))
                    // Look at the file again on the next scan (motion part, size...).
                    if (ok) {
                        c.db.media().setMotion(r.mediaId, null, null)
                        c.db.media().setSlimmed(r.mediaId, false)
                        // The user wanted the original back: the same rule shouldn't suggest it again.
                        if (r.rule.isNotEmpty()) {
                            c.db.reviewDecisions().upsert(
                                listOf(com.jarrecky.mediaagent.data.db.ReviewDecisionEntity(r.mediaId, r.rule, "KEEP", System.currentTimeMillis())),
                            )
                        }
                    }
                    ok
                }
                "Restored $restored of ${p.replaced.size} files to their original version."
            }
            ActionKind.MOVED_TO_RECYCLE_BIN -> {
                val restored = c.recycleBin.restore(p.binned)
                "Put $restored of ${p.binned.size} files back where they were."
            }
            ActionKind.PLACE_IGNORED -> {
                val place = c.settings.current().ignoredPlaces.firstOrNull { it.id == p.placeId }
                if (place != null) IgnoredPlaces.remove(c, place)
                "The place will be suggested again."
            }
            null -> "This change can't be undone."
        }
        c.db.actionLog().markUndone(entry.id, now)
        message
    }
}
