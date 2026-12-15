package com.jarrecky.mediaagent.platform

import android.content.Context
import android.net.Uri
import com.jarrecky.mediaagent.domain.media.MotionPhoto
import java.io.FileInputStream

/** Finds motion photos by reading only the start and the end of each file. */
class MotionPhotoReader(private val context: Context) {

    /** Size of the appended video, or null if it isn't a motion photo (or can't be read). */
    fun videoBytes(uri: Uri): Long? = try {
        context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
            FileInputStream(pfd.fileDescriptor).channel.use { ch ->
                val size = ch.size()
                fun read(from: Long, length: Int): ByteArray {
                    val buf = java.nio.ByteBuffer.allocate(length)
                    ch.position(from)
                    while (buf.hasRemaining() && ch.read(buf) > 0) Unit
                    return buf.array().copyOf(buf.position())
                }
                val head = read(0, minOf(size, HEAD).toInt())
                // Samsung's marker sits before the video, so for those files read enough of the end
                // to include it; files without Samsung's trailer ("SEFT" at the very end) are skipped.
                val end = read(maxOf(0, size - 16), minOf(size, 16).toInt())
                val samsung = String(end, Charsets.ISO_8859_1).contains("SEFT")
                val tail = if (samsung) read(maxOf(0, size - TAIL), minOf(size, TAIL).toInt()) else end
                MotionPhoto.videoStart(head, tail, size)?.let { size - it }
            }
        }
    } catch (e: Exception) {
        null
    }

    companion object {
        private const val HEAD = 256L * 1024
        private const val TAIL = 12L * 1024 * 1024
    }
}
