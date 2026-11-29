package com.jarrecky.mediaagent.platform

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.util.Size
import com.jarrecky.mediaagent.domain.analysis.BlurDetector
import com.jarrecky.mediaagent.domain.analysis.PerceptualHash

/** Sharpness + perceptual hash of a photo, computed from a small thumbnail. */
class PhotoAnalyzer(private val context: Context) {

    data class Result(val sharpness: Double, val hash: Long)

    fun analyze(uri: Uri): Result? = try {
        val thumb = context.contentResolver.loadThumbnail(uri, Size(512, 512), null)
        val bitmap = if (thumb.config == Bitmap.Config.HARDWARE) thumb.copy(Bitmap.Config.ARGB_8888, false) else thumb
        val w = bitmap.width
        val h = bitmap.height
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        if (bitmap !== thumb) bitmap.recycle()
        thumb.recycle()
        val gray = BlurDetector.toGray(pixels)
        Result(BlurDetector.laplacianVariance(gray, w, h), PerceptualHash.dHash(gray, w, h))
    } catch (e: Exception) {
        null
    }
}
