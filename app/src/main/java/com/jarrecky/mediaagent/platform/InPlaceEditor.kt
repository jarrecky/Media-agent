package com.jarrecky.mediaagent.platform

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.MediaStore
import androidx.exifinterface.media.ExifInterface
import com.jarrecky.mediaagent.data.log.BACKUP_DAYS
import java.io.ByteArrayInputStream
import java.io.File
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
    }

    private val backupDir get() = File(context.filesDir, "backups").apply { mkdirs() }

    /** @param allowResize the new version may have fewer pixels (same proportions), e.g. recompression. */
    fun edit(uri: Uri, mediaId: Long, allowResize: Boolean = false, transform: (ByteArray) -> ByteArray?): Outcome {
        val resolver = context.contentResolver
        val original = try {
            resolver.openInputStream(MediaStore.setRequireOriginal(uri))?.use { it.readBytes() }
        } catch (e: SecurityException) {
            return Outcome.Skipped("no permission to read the location")
        } ?: return Outcome.Skipped("can't read the file")

        val result = transform(original) ?: return Outcome.Skipped("nothing to change")
        if (result.size >= original.size) return Outcome.Skipped("wouldn't be smaller")
        check(original, result, allowResize)?.let { return Outcome.Skipped(it) }

        val backup = File(backupDir, "$mediaId-${System.currentTimeMillis()}.jpg")
        backup.writeBytes(original)
        return try {
            resolver.openOutputStream(uri, "wt")?.use { it.write(result) } ?: error("can't write the file")
            Outcome.Done(backup, result.size.toLong())
        } catch (e: Exception) {
            // Put the original back if writing went wrong halfway.
            runCatching { resolver.openOutputStream(uri, "wt")?.use { it.write(original) } }
            backup.delete()
            Outcome.Skipped("writing failed: ${e.message}")
        }
    }

    /** Undo: write a backup back over the file. */
    fun restore(uri: Uri, backup: File): Boolean = try {
        if (!backup.exists()) {
            false
        } else {
            context.contentResolver.openOutputStream(uri, "wt")?.use { out -> backup.inputStream().use { it.copyTo(out) } }
            backup.delete()
            true
        }
    } catch (e: Exception) {
        false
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
}
