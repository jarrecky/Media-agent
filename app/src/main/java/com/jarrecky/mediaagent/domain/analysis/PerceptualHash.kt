package com.jarrecky.mediaagent.domain.analysis

/**
 * dHash ("difference hash"): shrink to 9x8 grayscale, then record for each pixel whether it
 * is brighter than its right neighbour. Near-identical photos (bursts, the same shot taken
 * twice) end up with hashes that differ in only a few of the 64 bits.
 */
object PerceptualHash {

    /** @param gray luminance, row-major, [width] x [height] (any size ≥ 9x8). */
    fun dHash(gray: IntArray, width: Int, height: Int): Long {
        val small = resizeArea(gray, width, height, 9, 8)
        var hash = 0L
        var bit = 0
        for (y in 0 until 8) {
            for (x in 0 until 8) {
                if (small[y * 9 + x] > small[y * 9 + x + 1]) hash = hash or (1L shl bit)
                bit++
            }
        }
        return hash
    }

    fun hamming(a: Long, b: Long): Int = java.lang.Long.bitCount(a xor b)

    /** Box-filter downscale: averages every source pixel that falls in each target cell. */
    internal fun resizeArea(src: IntArray, w: Int, h: Int, tw: Int, th: Int): IntArray {
        val out = IntArray(tw * th)
        for (ty in 0 until th) {
            val y0 = ty * h / th
            val y1 = maxOf(y0 + 1, (ty + 1) * h / th)
            for (tx in 0 until tw) {
                val x0 = tx * w / tw
                val x1 = maxOf(x0 + 1, (tx + 1) * w / tw)
                var sum = 0L
                for (y in y0 until y1) for (x in x0 until x1) sum += src[y * w + x]
                out[ty * tw + tx] = (sum / ((y1 - y0) * (x1 - x0))).toInt()
            }
        }
        return out
    }
}
