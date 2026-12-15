package com.jarrecky.mediaagent.domain.compression

import kotlin.math.sqrt

/** How strongly old photos are recompressed (JPEG quality and a resolution cap). */
enum class PhotoLevel(val quality: Int, val maxMegapixels: Double, private val bytesPerPixel: Double) {
    /** Visually lossless for most photos. */
    LIGHT(quality = 90, maxMegapixels = 24.0, bytesPerPixel = 0.22),
    MEDIUM(quality = 82, maxMegapixels = 16.0, bytesPerPixel = 0.14),
    /** Fine on a phone screen, smallest files. */
    HIGH(quality = 75, maxMegapixels = 8.0, bytesPerPixel = 0.10),
    ;

    /** Output size in pixels: the same picture, scaled down only if above the cap. */
    fun targetSize(width: Int, height: Int): Pair<Int, Int> {
        val mp = width.toDouble() * height / 1_000_000
        if (mp <= maxMegapixels) return width to height
        val scale = sqrt(maxMegapixels / mp)
        return (width * scale).toInt() to (height * scale).toInt()
    }

    /** Rough size after recompression, for showing savings before anything is done. */
    fun estimateBytes(width: Int, height: Int): Long {
        val (w, h) = targetSize(width, height)
        return (w.toLong() * h * bytesPerPixel).toLong()
    }

    companion object {
        /** Photos that wouldn't get at least this much smaller aren't suggested. */
        const val MIN_SAVING = 0.2

        fun worthIt(sizeBytes: Long, width: Int, height: Int, level: PhotoLevel): Boolean =
            width > 0 && height > 0 && level.estimateBytes(width, height) <= sizeBytes * (1 - MIN_SAVING)
    }
}
