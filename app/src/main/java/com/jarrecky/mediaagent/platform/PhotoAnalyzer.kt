package com.jarrecky.mediaagent.platform

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.Size
import com.jarrecky.mediaagent.domain.analysis.BlurDetector
import com.jarrecky.mediaagent.domain.analysis.PerceptualHash

/** Sharpness + perceptual hash of a photo, and loading the images the AI models look at. */
class PhotoAnalyzer(private val context: Context) {

    data class Result(val sharpness: Double, val hash: Long)

    /** A software bitmap of the photo, at most [maxSide] px, from MediaStore's thumbnail cache. */
    fun loadThumbnail(uri: Uri, maxSide: Int = 1024): Bitmap? = try {
        val thumb = context.contentResolver.loadThumbnail(uri, Size(maxSide, maxSide), null)
        if (thumb.config == Bitmap.Config.HARDWARE) thumb.copy(Bitmap.Config.ARGB_8888, false).also { thumb.recycle() } else thumb
    } catch (e: Exception) {
        null
    }

    /** Computed on a 512 px version so the blur thresholds don't depend on the thumbnail size. */
    fun analyze(bitmap: Bitmap): Result {
        val scale = 512f / maxOf(bitmap.width, bitmap.height)
        val small = if (scale < 1f) Bitmap.createScaledBitmap(bitmap, (bitmap.width * scale).toInt(), (bitmap.height * scale).toInt(), true) else bitmap
        val w = small.width
        val h = small.height
        val pixels = IntArray(w * h)
        small.getPixels(pixels, 0, w, 0, 0, w, h)
        if (small !== bitmap) small.recycle()
        val gray = BlurDetector.toGray(pixels)
        return Result(BlurDetector.laplacianVariance(gray, w, h), PerceptualHash.dHash(gray, w, h))
    }

    /** A few frames spread over a video (at 15%, 50% and 85% of its length). */
    fun videoFrames(uri: Uri, durationMs: Long): List<Bitmap> {
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(context, uri)
            listOf(0.15, 0.5, 0.85).mapNotNull { f ->
                r.getScaledFrameAtTime((durationMs * f * 1000).toLong(), MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 448, 448)
            }
        } catch (e: Exception) {
            emptyList()
        } finally {
            r.release()
        }
    }
}
