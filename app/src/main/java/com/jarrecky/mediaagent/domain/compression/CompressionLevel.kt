package com.jarrecky.mediaagent.domain.compression

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** What to do with one video of an event. */
enum class VideoAction { KEEP_ORIGINAL, COMPRESS_LIGHT, COMPRESS_MEDIUM, COMPRESS_HIGH, DELETE;

    val level: CompressionLevel?
        get() = when (this) {
            COMPRESS_LIGHT -> CompressionLevel.LIGHT
            COMPRESS_MEDIUM -> CompressionLevel.MEDIUM
            COMPRESS_HIGH -> CompressionLevel.HIGH
            else -> null
        }
}

/**
 * Targets are expressed on the video's *short side* so portrait and landscape videos are
 * treated the same. Output is HEVC (H.265) where the phone supports encoding it, which
 * needs roughly half the bitrate of H.264 for the same quality.
 */
enum class CompressionLevel(
    val maxShortSide: Int,
    val videoBitrate: Int, // bits per second, upper bound
    val maxFrameRate: Float?,
) {
    /** Keeps full HD and fine detail; good for instructor showcases. */
    LIGHT(maxShortSide = 1080, videoBitrate = 8_000_000, maxFrameRate = null),
    /** 720p: movement and steps still clearly visible. */
    MEDIUM(maxShortSide = 720, videoBitrate = 2_500_000, maxFrameRate = 30f),
    /** 480p: enough to recognise what is being done; for class recaps. */
    HIGH(maxShortSide = 480, videoBitrate = 1_000_000, maxFrameRate = 30f),
    ;

    data class Target(val width: Int, val height: Int, val videoBitrate: Int)

    /**
     * @param width,height display size of the source (after rotation).
     * @param sourceBitrate total source bitrate if known; output never asks for more than 70% of it.
     */
    fun targetFor(width: Int, height: Int, sourceBitrate: Int?): Target {
        val shortSide = min(width, height)
        val scale = if (shortSide > maxShortSide) maxShortSide.toDouble() / shortSide else 1.0
        val w = even((width * scale).roundToInt())
        val h = even((height * scale).roundToInt())
        val bitrate = if (sourceBitrate != null && sourceBitrate > 0) {
            min(videoBitrate, max(500_000, (sourceBitrate * 0.7).toInt()))
        } else {
            videoBitrate
        }
        return Target(w, h, bitrate)
    }

    /** Rough output size, for showing "saves ~2.1 GB" before anything is compressed. */
    fun estimateBytes(durationMs: Long, width: Int, height: Int, sourceBitrate: Int?): Long {
        val target = targetFor(width, height, sourceBitrate)
        val audioBitrate = 128_000
        return (target.videoBitrate + audioBitrate).toLong() * durationMs / 8_000
    }

    private fun even(v: Int) = max(2, v - v % 2)
}
