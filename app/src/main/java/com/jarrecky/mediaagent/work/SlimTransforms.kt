package com.jarrecky.mediaagent.work

import com.jarrecky.mediaagent.domain.cleanup.CleanupRule
import com.jarrecky.mediaagent.domain.media.MotionPhoto

/** How each "make smaller in place" rule changes a file's bytes; null result = leave it as is. */
object SlimTransforms {
    fun forRule(rule: CleanupRule): ((ByteArray) -> ByteArray?)? = when (rule) {
        CleanupRule.MOTION_PHOTOS -> { bytes ->
            MotionPhoto.videoStart(bytes, bytes, bytes.size.toLong())?.let { MotionPhoto.strip(bytes, it) }
        }
        else -> null
    }
}
