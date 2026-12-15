package com.jarrecky.mediaagent.domain.media

/**
 * Motion photos are JPEGs with a short video appended after the picture. Two formats exist:
 * - Google "Motion Photo" (also written by recent Samsung phones): XMP in the JPEG header says
 *   `MotionPhoto="1"` and a container directory gives the video's `Item:Length`; the video is
 *   the last Length bytes. Older files use `MicroVideo="1"` with `MicroVideoOffset` (bytes from
 *   the end).
 * - Samsung: the video follows a `MotionPhoto_Data` marker near the end of the file.
 *
 * Removing the video keeps everything before it untouched (EXIF with date and GPS, XMP, the
 * picture, an HDR gain map if any) and switches the motion flags off by replacing "1" with
 * "0", so no header changes size.
 */
object MotionPhoto {
    private val SAMSUNG_MARKER = "MotionPhoto_Data".toByteArray(Charsets.US_ASCII)
    private val ITEM_LENGTH = Regex("""Item:Semantic="MotionPhoto"[^>]*?Item:Length="(\d+)"|Item:Length="(\d+)"[^>]*?Item:Semantic="MotionPhoto"""")
    private val MICRO_OFFSET = Regex("""MicroVideoOffset="(\d+)"""")

    /**
     * Where the video starts, from the file's first bytes ([head]) and last bytes ([tail]), or
     * null if it isn't a motion photo. Reading only head and tail keeps detection cheap.
     */
    fun videoStart(head: ByteArray, tail: ByteArray, fileSize: Long): Long? {
        val xmp = String(head, Charsets.ISO_8859_1)
        if (xmp.contains("MotionPhoto=\"1\"") || xmp.contains("MicroVideo=\"1\"")) {
            ITEM_LENGTH.find(xmp)?.let { m ->
                val length = (m.groupValues[1].ifEmpty { m.groupValues[2] }).toLongOrNull()
                if (length != null && length in 1 until fileSize) return fileSize - length
            }
            MICRO_OFFSET.find(xmp)?.groupValues?.get(1)?.toLongOrNull()?.let { offset ->
                if (offset in 1 until fileSize) return fileSize - offset
            }
        }
        val i = lastIndexOf(tail, SAMSUNG_MARKER)
        if (i >= 0) return fileSize - tail.size + i
        return null
    }

    /**
     * The photo without its video, or null if the bytes don't look right (then nothing is changed).
     * [start] comes from [videoStart].
     */
    fun strip(file: ByteArray, start: Long): ByteArray? {
        if (start <= 4 || start >= file.size) return null
        var end = start.toInt()
        // The picture must end with a JPEG end-of-image marker (some writers pad with zeros).
        while (end > 2 && file[end - 1] == 0.toByte()) end--
        if (file[0] != 0xFF.toByte() || file[1] != 0xD8.toByte()) return null
        if (file[end - 2] != 0xFF.toByte() || file[end - 1] != 0xD9.toByte()) return null
        val out = file.copyOfRange(0, end)
        // Same-length replacements, so no JPEG segment length changes.
        replaceAll(out, "MotionPhoto=\"1\"", "MotionPhoto=\"0\"")
        replaceAll(out, "MicroVideo=\"1\"", "MicroVideo=\"0\"")
        return out
    }

    private fun replaceAll(bytes: ByteArray, from: String, to: String) {
        val f = from.toByteArray(Charsets.US_ASCII)
        val t = to.toByteArray(Charsets.US_ASCII)
        var i = indexOf(bytes, f, 0)
        while (i >= 0) {
            t.copyInto(bytes, i)
            i = indexOf(bytes, f, i + f.size)
        }
    }

    private fun indexOf(data: ByteArray, pattern: ByteArray, from: Int): Int {
        outer@ for (i in from..data.size - pattern.size) {
            for (j in pattern.indices) if (data[i + j] != pattern[j]) continue@outer
            return i
        }
        return -1
    }

    private fun lastIndexOf(data: ByteArray, pattern: ByteArray): Int {
        outer@ for (i in data.size - pattern.size downTo 0) {
            for (j in pattern.indices) if (data[i + j] != pattern[j]) continue@outer
            return i
        }
        return -1
    }
}
