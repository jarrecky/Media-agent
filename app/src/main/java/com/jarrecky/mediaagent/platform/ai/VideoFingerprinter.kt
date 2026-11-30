package com.jarrecky.mediaagent.platform.ai

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import com.jarrecky.mediaagent.platform.PhotoAnalyzer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/** Fingerprints videos the user picks as category examples (same method as during scans). */
class VideoFingerprinter(
    private val context: Context,
    private val models: ModelManager,
    private val photos: PhotoAnalyzer,
) {
    data class Result(val embedding: FloatArray, val thumbnail: File?)

    val available get() = models.isReady(AiModel.SIGLIP_VISION)

    /** Null entries for videos that couldn't be read. [onProgress] gets the number done so far. */
    suspend fun fingerprint(uris: List<Uri>, onProgress: (Int) -> Unit = {}): List<Result?> = withContext(Dispatchers.Default) {
        check(available) { "The SigLIP model isn't downloaded yet" }
        AiAnalyzer(context, models).use { ai ->
            uris.mapIndexed { i, uri ->
                val frames = photos.videoFrames(uri, durationOf(uri))
                try {
                    ai.videoFingerprint(frames)?.let { Result(it, frames.getOrNull(frames.size / 2)?.let(::saveThumbnail)) }
                } finally {
                    frames.forEach { it.recycle() }
                    onProgress(i + 1)
                }
            }
        }
    }

    private fun durationOf(uri: Uri): Long {
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(context, uri)
            r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0
        } catch (e: Exception) {
            0
        } finally {
            r.release()
        }
    }

    private fun saveThumbnail(frame: Bitmap): File? = runCatching {
        val dir = File(context.filesDir, "category_thumbs").apply { mkdirs() }
        val scale = 256f / maxOf(frame.width, frame.height)
        val small = Bitmap.createScaledBitmap(frame, (frame.width * scale).toInt(), (frame.height * scale).toInt(), true)
        File(dir, "${UUID.randomUUID()}.jpg").also { f ->
            f.outputStream().use { small.compress(Bitmap.CompressFormat.JPEG, 85, it) }
            if (small !== frame) small.recycle()
        }
    }.getOrNull()
}
