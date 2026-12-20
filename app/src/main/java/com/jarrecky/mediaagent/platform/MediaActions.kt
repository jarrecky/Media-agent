package com.jarrecky.mediaagent.platform

import android.app.PendingIntent
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import java.io.File

/**
 * Changes to the user's media. Android only lets an app modify photos it did not create
 * after the user confirms in a system dialog ([writeRequest] / [trashRequest]); if the user
 * granted "Media management" access in system settings, that dialog is skipped.
 *
 * Removal always goes to the system trash, so anything removed by mistake can be restored
 * from the gallery app for 30 days.
 */
class MediaActions(private val context: Context) {

    private val resolver get() = context.contentResolver

    /** "Media management" special access exists from Android 12. */
    fun canManageMediaWithoutAsking(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && MediaStore.canManageMedia(context)

    // Requests only name files that still exist: a photo deleted in the gallery since the last scan
    // would otherwise make Android reject the whole request.
    fun writeRequest(uris: List<Uri>): PendingIntent = MediaStore.createWriteRequest(resolver, existing(uris).ifEmpty { throw NothingLeft() })

    fun trashRequest(uris: List<Uri>): PendingIntent = MediaStore.createTrashRequest(resolver, existing(uris).ifEmpty { throw NothingLeft() }, true)

    companion object {
        /**
         * Files per confirmation. Android rejects longer lists ("URI list restricted to 2000
         * items"); half of that leaves room for other versions and keeps each part short.
         */
        const val MAX_PER_REQUEST = 1000
    }

    /** None of the files of a request exist any more. */
    class NothingLeft : IllegalStateException("These files are no longer on the phone.")

    /**
     * The [uris] whose media item still exists (trashed ones count). Uris whose id can't be
     * checked are kept, so a failed check never drops a file the user chose.
     */
    fun existing(uris: List<Uri>): List<Uri> {
        val ids = uris.mapNotNull { runCatching { android.content.ContentUris.parseId(it) }.getOrNull()?.takeIf { id -> id >= 0 } }
        if (ids.size != uris.size) return uris
        val found = HashSet<Long>()
        val collection = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL)
        try {
            for (chunk in ids.chunked(500)) {
                val args = android.os.Bundle().apply {
                    putString(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION, "${MediaStore.MediaColumns._ID} IN (${chunk.joinToString(",")})")
                    putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_INCLUDE)
                    putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_INCLUDE)
                }
                resolver.query(collection, arrayOf(MediaStore.MediaColumns._ID), args, null)?.use { c ->
                    while (c.moveToNext()) found += c.getLong(0)
                } ?: return uris
            }
        } catch (e: Exception) {
            return uris
        }
        return uris.filterIndexed { i, _ -> ids[i] in found }
    }

    /** Restores items from the system trash (they stay there for 30 days). */
    fun untrashRequest(uris: List<Uri>): PendingIntent = MediaStore.createTrashRequest(resolver, uris, false)

    /** Deletes a file this app created (e.g. a compressed copy); no confirmation is needed for those. */
    fun deleteOwn(uri: Uri): Boolean = try {
        resolver.delete(uri, null, null) > 0
    } catch (e: Exception) {
        false
    }

    /** Albums on Android are folders, e.g. "Pictures/Berlin 2026". Gallery apps show them as albums. */
    fun moveToFolder(uri: Uri, relativePath: String): Boolean = try {
        val values = ContentValues().apply { put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath.withTrailingSlash()) }
        resolver.update(uri, values, null, null) > 0
    } catch (e: Exception) {
        false
    }

    /** Date shown in galleries ("date taken"). Only for files this app created. */
    fun setDateTaken(uri: Uri, takenAt: Long): Boolean = try {
        resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.DATE_TAKEN, takenAt) }, null, null) > 0
    } catch (e: Exception) {
        false
    }

    /** The file's full path (needed to move it with "All files access"). */
    fun absolutePathOf(uri: Uri): String? = runCatching {
        @Suppress("DEPRECATION")
        resolver.query(uri, arrayOf(MediaStore.MediaColumns.DATA), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
    }.getOrNull()

    fun relativePathOf(uri: Uri): String? =
        resolver.query(uri, arrayOf(MediaStore.MediaColumns.RELATIVE_PATH), null, null, null)
            ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }

    fun exists(uri: Uri): Boolean =
        resolver.query(uri, arrayOf(MediaStore.MediaColumns._ID), null, null, null)?.use { it.count > 0 } ?: false

    /**
     * Adds a compressed video next to its original. The new file belongs to this app, so no
     * confirmation is needed. Returns the new item's URI.
     */
    fun insertVideo(file: File, displayName: String, relativePath: String, takenAt: Long): Uri? {
        val collection = MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
            put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4")
            put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath.withTrailingSlash())
            put(MediaStore.MediaColumns.DATE_TAKEN, takenAt)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(collection, values) ?: return null
        return try {
            resolver.openOutputStream(uri)?.use { out -> file.inputStream().use { it.copyTo(out) } }
                ?: error("Cannot open output")
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            // Publishing triggers a rescan of the file; set the date again in case it was replaced.
            setDateTaken(uri, takenAt)
            uri
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            null
        }
    }

    private fun String.withTrailingSlash() = if (endsWith("/")) this else "$this/"
}
