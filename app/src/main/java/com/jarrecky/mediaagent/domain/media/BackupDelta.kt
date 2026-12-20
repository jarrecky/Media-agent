package com.jarrecky.mediaagent.domain.media

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.util.zip.CRC32

/**
 * Compact undo data for edits that keep the start of a file and cut its end, such as removing the
 * video from a motion photo: only the cut-off tail and the few bytes changed in the kept part
 * (the XMP motion flag) are stored, instead of a full copy of the original. A full copy of 3,000
 * motion photos would need as much free space again as the photos themselves.
 *
 * Restoring checks that the file is still exactly the edited version (size and CRC32), so undo
 * never applies to a file that was changed since.
 */
object BackupDelta {
    private const val MAGIC = 0x4D41444C // "MADL"
    private const val VERSION = 1
    /** More changed bytes than this and the edit isn't a "cut and flip a flag" one: keep a full copy. */
    private const val MAX_CHANGES = 256

    data class Header(val originalSize: Int, val resultSize: Int)

    /** Undo data turning [result] back into [original], or null when a full backup is needed. */
    fun encode(original: ByteArray, result: ByteArray): ByteArray? {
        if (result.size > original.size) return null
        val changes = ArrayList<Int>()
        for (i in result.indices) {
            if (result[i] != original[i]) {
                changes += i
                if (changes.size > MAX_CHANGES) return null
            }
        }
        val tail = original.size - result.size
        val out = ByteArrayOutputStream(tail + changes.size * 5 + 32)
        DataOutputStream(out).use { d ->
            d.writeInt(MAGIC)
            d.writeInt(VERSION)
            d.writeInt(original.size)
            d.writeInt(result.size)
            d.writeLong(crc(result))
            d.writeInt(changes.size)
            for (i in changes) {
                d.writeInt(i)
                d.writeByte(original[i].toInt())
            }
            d.write(original, result.size, tail)
        }
        return out.toByteArray()
    }

    fun header(delta: ByteArray): Header? = runCatching {
        DataInputStream(delta.inputStream()).use { d ->
            if (d.readInt() != MAGIC || d.readInt() != VERSION) return null
            Header(d.readInt(), d.readInt())
        }
    }.getOrNull()

    /** The original file, or null if [current] isn't the edited version this delta was made for. */
    fun restore(current: ByteArray, delta: ByteArray): ByteArray? = runCatching {
        DataInputStream(delta.inputStream()).use { d ->
            if (d.readInt() != MAGIC || d.readInt() != VERSION) return null
            val originalSize = d.readInt()
            val resultSize = d.readInt()
            val resultCrc = d.readLong()
            if (current.size != resultSize || crc(current) != resultCrc) return null
            val original = current.copyOf(originalSize)
            repeat(d.readInt()) {
                val pos = d.readInt()
                original[pos] = d.readByte()
            }
            d.readFully(original, resultSize, originalSize - resultSize)
            original
        }
    }.getOrNull()

    private fun crc(bytes: ByteArray) = CRC32().apply { update(bytes) }.value
}
