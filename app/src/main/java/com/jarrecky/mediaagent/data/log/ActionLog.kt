package com.jarrecky.mediaagent.data.log

import com.jarrecky.mediaagent.data.db.ActionLogEntity
import com.jarrecky.mediaagent.data.db.AppDatabase
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** What kind of change was made, which decides how it can be undone. */
enum class ActionKind {
    /** Files moved into an album folder. Undo: move them back (needs the user's consent). */
    MOVED_TO_ALBUM,
    /** Photos/videos moved to the system trash. Undo: restore from the trash (consent). */
    TRASHED,
    /** Originals trashed after their compressed copies were kept. Undo: restore originals, delete the copies. */
    ORIGINALS_TRASHED_AFTER_COMPRESSION,
    /** Old videos deleted completely: originals trashed, copies deleted. Undo: restore the originals. */
    DELETED_COMPLETELY,
    /** Files made smaller in place (motion part removed, recompressed). Undo: write the backups back (consent). */
    REPLACED_IN_PLACE,
    /** Files moved into the app's recycle bin. Undo: move them back (no confirmation needed). */
    MOVED_TO_RECYCLE_BIN,
    /** "Don't suggest this place". Undo: suggest it again. */
    PLACE_IGNORED,
    ;

    /** How long an undo stays possible: the system trash keeps files for 30 days. */
    val undoWindowMs: Long?
        get() = when (this) {
            PLACE_IGNORED, MOVED_TO_ALBUM -> null // no time limit
            REPLACED_IN_PLACE -> BACKUP_DAYS * 24 * 60 * 60 * 1000 // backups are deleted after that
            else -> 30L * 24 * 60 * 60 * 1000
        }
}

@Serializable
data class Move(val uri: String, val fromPath: String)

/** A file moved into the app's recycle bin. */
@Serializable
data class Binned(val originalPath: String, val binPath: String)

/** A file changed in place and where its original bytes are kept until [ActionKind.undoWindowMs] passes. */
@Serializable
data class Replaced(val mediaId: Long, val uri: String, val backupPath: String, val rule: String = "")

/** Days the originals of files changed in place are kept for undo. */
const val BACKUP_DAYS = 7L

@Serializable
data class ActionPayload(
    /** Files the action affected (trashed originals, moved files...). */
    val uris: List<String> = emptyList(),
    /** For MOVED_TO_ALBUM: where each file was before. */
    val moves: List<Move> = emptyList(),
    /** Compressed copies created by the app that belong to the action. */
    val copies: List<String> = emptyList(),
    /** Compression tasks to mark as undone (media ids). */
    val taskIds: List<Long> = emptyList(),
    /** For REPLACED_IN_PLACE. */
    val replaced: List<Replaced> = emptyList(),
    /** For MOVED_TO_RECYCLE_BIN. */
    val binned: List<Binned> = emptyList(),
    /** For PLACE_IGNORED. */
    val placeId: String? = null,
)

object ActionLog {
    val json = Json { ignoreUnknownKeys = true }

    suspend fun record(db: AppDatabase, kind: ActionKind, title: String, itemCount: Int, payload: ActionPayload): Long =
        db.actionLog().insert(
            ActionLogEntity(
                at = System.currentTimeMillis(),
                kind = kind.name,
                title = title,
                itemCount = itemCount,
                payload = json.encodeToString(ActionPayload.serializer(), payload),
            ),
        )

    /** Rewrites an entry that grows while a long batch runs (so a crash midway keeps the undo data). */
    suspend fun update(db: AppDatabase, id: Long, title: String, itemCount: Int, payload: ActionPayload) =
        db.actionLog().updateContent(id, title, itemCount, json.encodeToString(ActionPayload.serializer(), payload))

    fun payloadOf(entry: ActionLogEntity): ActionPayload =
        runCatching { json.decodeFromString(ActionPayload.serializer(), entry.payload) }.getOrDefault(ActionPayload())

    fun kindOf(entry: ActionLogEntity): ActionKind? = runCatching { ActionKind.valueOf(entry.kind) }.getOrNull()

    /** Whether the History screen offers "Undo" for this entry right now. */
    fun canUndo(entry: ActionLogEntity, now: Long): Boolean {
        if (entry.undoneAt != null) return false
        val kind = kindOf(entry) ?: return false
        val window = kind.undoWindowMs ?: return true
        return now - entry.at < window
    }
}
