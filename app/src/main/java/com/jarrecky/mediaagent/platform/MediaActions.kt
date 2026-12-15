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

    fun writeRequest(uris: List<Uri>): PendingIntent = MediaStore.createWriteRequest(resolver, uris)

    fun trashRequest(uris: List<Uri>): PendingIntent = MediaStore.createTrashRequest(resolver, uris, true)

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
