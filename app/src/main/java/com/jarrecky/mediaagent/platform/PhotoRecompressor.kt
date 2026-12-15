package com.jarrecky.mediaagent.platform

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.exifinterface.media.ExifInterface
import com.jarrecky.mediaagent.domain.compression.PhotoLevel
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * Re-encodes a JPEG at a lower quality (and, above the level's cap, a lower resolution) and
 * copies every piece of photo information over: date, GPS, camera, orientation, XMP. The
 * pixels aren't rotated, so the original orientation tag stays valid.
 */
class PhotoRecompressor(private val cacheDir: File) {

    fun recompress(original: ByteArray, level: PhotoLevel): ByteArray? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(original, 0, original.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outMimeType != "image/jpeg") return null
        val (tw, th) = level.targetSize(bounds.outWidth, bounds.outHeight)

        // Decode at most twice the target size (power-of-two subsampling), then scale exactly:
        // a 50 MP photo would otherwise need ~200 MB of memory.
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= tw && bounds.outHeight / (sample * 2) >= th) sample *= 2
        val decoded = BitmapFactory.decodeByteArray(original, 0, original.size, BitmapFactory.Options().apply { inSampleSize = sample })
            ?: return null
        val bitmap = if (decoded.width != tw || decoded.height != th) {
            Bitmap.createScaledBitmap(decoded, tw, th, true).also { if (it !== decoded) decoded.recycle() }
        } else {
            decoded
        }
        val encoded = ByteArrayOutputStream().use { out ->
            bitmap.compress(Bitmap.CompressFormat.JPEG, level.quality, out)
            out.toByteArray()
        }
        bitmap.recycle()
        return copyExif(original, encoded, tw, th)
    }

    /** ExifInterface edits files, so the new JPEG goes through a temporary file. */
    private fun copyExif(original: ByteArray, encoded: ByteArray, width: Int, height: Int): ByteArray? {
        val from = runCatching { ExifInterface(ByteArrayInputStream(original)) }.getOrNull() ?: return encoded
        val tmp = File.createTempFile("recompress", ".jpg", cacheDir)
        return try {
            tmp.writeBytes(encoded)
            val to = ExifInterface(tmp)
            for (tag in ALL_TAGS) {
                if (tag in SIZE_TAGS) continue
                from.getAttribute(tag)?.let { to.setAttribute(tag, it) }
            }
            to.setAttribute(ExifInterface.TAG_PIXEL_X_DIMENSION, width.toString())
            to.setAttribute(ExifInterface.TAG_PIXEL_Y_DIMENSION, height.toString())
            to.saveAttributes()
            tmp.readBytes()
        } catch (e: Exception) {
            null
        } finally {
            tmp.delete()
        }
    }

    companion object {
        /** Every tag ExifInterface knows (its TAG_ constants), so nothing is silently dropped. */
        private val ALL_TAGS: List<String> by lazy {
            ExifInterface::class.java.fields
                .filter { it.name.startsWith("TAG_") && it.type == String::class.java }
                .mapNotNull { runCatching { it.get(null) as String }.getOrNull() }
                .distinct()
        }
        private val SIZE_TAGS = setOf(
            ExifInterface.TAG_PIXEL_X_DIMENSION, ExifInterface.TAG_PIXEL_Y_DIMENSION,
            ExifInterface.TAG_IMAGE_WIDTH, ExifInterface.TAG_IMAGE_LENGTH,
            ExifInterface.TAG_JPEG_INTERCHANGE_FORMAT, ExifInterface.TAG_JPEG_INTERCHANGE_FORMAT_LENGTH,
            // These describe the original's embedded thumbnail, which isn't carried over.
            ExifInterface.TAG_THUMBNAIL_IMAGE_LENGTH, ExifInterface.TAG_THUMBNAIL_IMAGE_WIDTH,
            "ThumbnailOrientation", // ExifInterface.TAG_THUMBNAIL_ORIENTATION is library-internal
        )
    }
}
