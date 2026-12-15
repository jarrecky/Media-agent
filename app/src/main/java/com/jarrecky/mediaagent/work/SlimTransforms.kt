package com.jarrecky.mediaagent.work

import com.jarrecky.mediaagent.domain.cleanup.CleanupRule
import com.jarrecky.mediaagent.domain.media.MotionPhoto
import com.jarrecky.mediaagent.domain.compression.PhotoLevel
import com.jarrecky.mediaagent.platform.PhotoRecompressor
import java.io.File

/** How each "make smaller in place" rule changes a file's bytes; null result = leave it as is. */
object SlimTransforms {
    fun forRule(rule: CleanupRule, photoLevel: PhotoLevel, cacheDir: File): ((ByteArray) -> ByteArray?)? = when (rule) {
        CleanupRule.OLD_PHOTOS -> { bytes -> PhotoRecompressor(cacheDir).recompress(bytes, photoLevel) }
        CleanupRule.MOTION_PHOTOS -> { bytes ->
            MotionPhoto.videoStart(bytes, bytes, bytes.size.toLong())?.let { MotionPhoto.strip(bytes, it) }
        }
        else -> null
    }
}
