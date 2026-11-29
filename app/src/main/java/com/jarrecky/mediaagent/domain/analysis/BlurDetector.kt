package com.jarrecky.mediaagent.domain.analysis

/**
 * Sharpness score = variance of the Laplacian of a grayscale image.
 *
 * Sharp photos have many strong edges, so the Laplacian (a second-derivative edge filter)
 * swings widely and its variance is high. Motion blur or missed focus flattens edges and
 * the variance drops. Classic, model-free, and fast on a ~512 px thumbnail.
 */
object BlurDetector {

    /** @param gray luminance 0..255, row-major, [width] x [height]. */
    fun laplacianVariance(gray: IntArray, width: Int, height: Int): Double {
        require(gray.size == width * height)
        if (width < 3 || height < 3) return 0.0
        var sum = 0.0
        var sumSq = 0.0
        var n = 0
        for (y in 1 until height - 1) {
            val row = y * width
            for (x in 1 until width - 1) {
                val i = row + x
                val lap = gray[i - width] + gray[i + width] + gray[i - 1] + gray[i + 1] - 4 * gray[i]
                sum += lap
                sumSq += lap.toDouble() * lap
                n++
            }
        }
        val mean = sum / n
        return sumSq / n - mean * mean
    }

    /** ARGB_8888 pixels → luminance (ITU-R BT.601). */
    fun toGray(argb: IntArray): IntArray = IntArray(argb.size) { i ->
        val c = argb[i]
        val r = (c shr 16) and 0xFF
        val g = (c shr 8) and 0xFF
        val b = c and 0xFF
        (r * 299 + g * 587 + b * 114) / 1000
    }

    /**
     * A photo is suggested as blurry when it is much less sharp than the typical photo of
     * the same event (lighting and subject matter vary a lot between events, so a relative
     * threshold works better than a fixed one), or when it is extremely flat in any case.
     */
    fun isBlurry(
        score: Double,
        eventMedian: Double,
        relativeThreshold: Double = 0.25,
        absoluteCeiling: Double = 120.0,
        absoluteFloor: Double = 15.0,
    ): Boolean = score < absoluteFloor || (score < eventMedian * relativeThreshold && score < absoluteCeiling)
}
