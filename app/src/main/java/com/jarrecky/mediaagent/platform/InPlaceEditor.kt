package com.jarrecky.mediaagent.platform

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.MediaStore
import androidx.exifinterface.media.ExifInterface
import com.jarrecky.mediaagent.data.log.BACKUP_DAYS
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import com.jarrecky.mediaagent.domain.media.BackupDelta
import kotlin.math.abs

/**
 * Makes a user's photo smaller without replacing it: same file, name, album, date and
 * favourite flag. Needs write access to the file (a system confirmation beforehand).
 *
 * For each file: read the full original (including GPS: the "original" variant, otherwise
 * Android hands out a copy with the location removed and writing it back would lose it), keep
 * it as a backup, transform, check the result (same picture size, same date, same GPS, smaller),
 * and only then overwrite the file. Backups are kept [BACKUP_DAYS] days for undo.
 */
class InPlaceEditor(private val context: Context) {

    sealed interface Outcome {
        data class Done(val backup: File, val newSize: Long) : Outcome
        data class Skipped(val reason: String) : Outcome
        /** Not enough free space to keep a backup: the rest of the batch must stop, nothing was changed. */
        data class OutOfSpace(val neededBytes: Long) : Outcome
    }

    val backupDir get() = File(context.filesDir, "backups").apply { mkdirs() }

    /**
     * @param allowResize the new version may have fewer pixels (same proportions), e.g. recompression.
     *
     * Never throws: any problem with one file (unreadable, deleted meanwhile, too large for memory,
     * an unusual format) leaves that file unchanged and returns [Outcome.Skipped], so a batch of
     * thousands of photos can't be brought down by one of them.
     */
    fun edit(uri: Uri, mediaId: Long, allowResize: Boolean = false, transform: (ByteArray) -> ByteArray?): Outcome = try {
        editOrThrow(uri, mediaId, allowResize, transform)
    } catch (e: OutOfMemoryError) {
        Outcome.Skipped("too large to process")
    } catch (e: Exception) {
        Outcome.Skipped("unexpected problem: ${e.javaClass.simpleName}")
    }

    private fun editOrThrow(uri: Uri, mediaId: Long, allowResize: Boolean, transform: (ByteArray) -> ByteArray?): Outcome {
        val resolver = context.contentResolver
        val original = try {
            resolver.openInputStream(MediaStore.setRequireOriginal(uri))?.use { it.readBytes() }
        } catch (e: SecurityException) {
            return Outcome.Skipped("no permission to read the location")
        } catch (e: FileNotFoundException) {
            return Outcome.Skipped("the file is gone")
        } ?: return Outcome.Skipped("can't read the file")

        val result = transform(original) ?: return Outcome.Skipped("nothing to change")
        if (result.size >= original.size) return Outcome.Skipped("wouldn't be smaller")
        check(original, result, allowResize)?.let { return Outcome.Skipped(it) }

        // Motion photos: only the cut-off video and the flipped flag are kept (about the space the
        // edit frees). Recompressed photos need a full copy of the original.
        val delta = BackupDelta.encode(original, result)
        val backupBytes = delta ?: original
        val needed = backupBytes.size + FREE_SPACE_RESERVE
        if (backupDir.usableSpace < needed) return Outcome.OutOfSpace(needed)

        val backup = File(backupDir, "$mediaId-${System.currentTimeMillis()}" + if (delta != null) DELTA_SUFFIX else ".jpg")
        try {
            backup.writeBytes(backupBytes)
        } catch (e: IOException) {
            backup.delete()
            return if (backupDir.usableSpace < needed) Outcome.OutOfSpace(needed) else Outcome.Skipped("couldn't keep a backup")
        }
        return try {
            writeFile(uri) { it.write(result) }
            Outcome.Done(backup, result.size.toLong())
        } catch (e: Exception) {
            // Put the original back if writing went wrong halfway.
            runCatching { writeFile(uri) { it.write(original) } }
            backup.delete()
            Outcome.Skipped("writing failed: ${e.message}")
        }
    }

    /** Undo: write a backup back over the file. */
    fun restore(uri: Uri, backup: File): Boolean = try {
        if (!backup.exists()) {
            false
        } else if (backup.name.endsWith(DELTA_SUFFIX)) {
            val resolver = context.contentResolver
            val current = resolver.openInputStream(MediaStore.setRequireOriginal(uri))?.use { it.readBytes() }
            val original = current?.let { BackupDelta.restore(it, backup.readBytes()) }
            if (original == null) {
                false // the file was changed since the edit: undoing would damage it
            } else {
                writeFile(uri) { it.write(original) }
                backup.delete()
                true
            }
        } else {
            writeFile(uri) { out -> backup.inputStream().use { it.copyTo(out) } }
            backup.delete()
            true
        }
    } catch (e: Throwable) {
        false
    }

    /** Size the file had before the edit, read from its backup (a full copy or a delta header). */
    fun originalSizeOf(backup: File): Long? =
        if (backup.name.endsWith(DELTA_SUFFIX)) {
            runCatching { ByteArray(16).also { b -> java.io.DataInputStream(backup.inputStream()).use { it.readFully(b) } } }.getOrNull()?.let { BackupDelta.header(it)?.originalSize?.toLong() }
        } else {
            backup.length().takeIf { it > 0 }
        }

    /**
     * Overwrites a media file. Through Android's media database first (needs the user's
     * confirmation, or "All files access"); if that is refused but the app has "All files
     * access", directly through the file path, then tells the media database about the change.
     */
    private fun writeFile(uri: Uri, write: (java.io.OutputStream) -> Unit) {
        val resolver = context.contentResolver
        try {
            resolver.openOutputStream(uri, "wt")?.use(write) ?: error("can't write the file")
        } catch (e: SecurityException) {
            if (!AdvancedAccess.hasAllFiles()) throw e
            val path = resolver.query(uri, arrayOf(MediaStore.MediaColumns.DATA), null, null, null)
                ?.use { c -> if (c.moveToFirst()) c.getString(0) else null } ?: throw e
            File(path).outputStream().use(write)
            android.media.MediaScannerConnection.scanFile(context, arrayOf(path), null, null)
        }
    }

    fun backupsSize(): Long = backupDir.listFiles()?.sumOf { it.length() } ?: 0L

    /** Gives up undo for every photo changed in place, to free the space right away. */
    fun deleteAllBackups() {
        backupDir.listFiles()?.forEach { it.delete() }
    }

    /** Deletes backups older than [BACKUP_DAYS]; only then the saved space is really free. */
    fun deleteOldBackups(now: Long = System.currentTimeMillis()) {
        backupDir.listFiles()?.filter { now - it.lastModified() > BACKUP_DAYS * 24 * 60 * 60 * 1000 }?.forEach { it.delete() }
    }

    /** Null when the new version is a faithful, smaller copy of the picture; otherwise what's wrong. */
    private fun check(original: ByteArray, result: ByteArray, allowResize: Boolean): String? {
        val a = bounds(original)
        val b = bounds(result) ?: return "the new version isn't a readable picture"
        if (a != null && a != b) {
            if (!allowResize) return "picture size changed"
            val ra = a.first.toDouble() / a.second
            val rb = b.first.toDouble() / b.second
            if (abs(ra - rb) / ra > 0.01) return "picture proportions changed"
        }
        val ea = runCatching { ExifInterface(ByteArrayInputStream(original)) }.getOrNull()
        val eb = runCatching { ExifInterface(ByteArrayInputStream(result)) }.getOrNull() ?: return "photo information unreadable"
        if (ea != null) {
            val date = ExifInterface.TAG_DATETIME_ORIGINAL
            if (ea.getAttribute(date) != eb.getAttribute(date)) return "date taken changed"
            val la = ea.latLong
            val lb = eb.latLong
            if (la != null && (lb == null || abs(la[0] - lb[0]) > 1e-6 || abs(la[1] - lb[1]) > 1e-6)) return "location changed"
        }
        return null
    }

    private fun bounds(bytes: ByteArray): Pair<Int, Int>? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
        return if (o.outWidth > 0 && o.outHeight > 0) o.outWidth to o.outHeight else null
    }

    companion object {
        const val DELTA_SUFFIX = ".delta"
        /** Left free on the phone after each backup, so the batch never fills the storage completely. */
        const val FREE_SPACE_RESERVE = 1_000_000_000L
    }
}
