package com.jarrecky.mediaagent.platform

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.FrameDropEffect
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.EncoderUtil
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import com.jarrecky.mediaagent.domain.compression.CompressionLevel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.resume
import kotlin.math.abs
import androidx.media3.common.Metadata
import androidx.media3.container.Mp4LocationData
import androidx.media3.container.Mp4TimestampData
import androidx.media3.transformer.InAppMp4Muxer
import com.jarrecky.mediaagent.domain.Geo
import com.jarrecky.mediaagent.domain.LatLon
import kotlin.coroutines.resumeWithException

/**
 * Re-encodes a video with Media3 Transformer, using the phone's hardware encoder.
 * The original is never touched here; the caller decides what to do with the output.
 */
@OptIn(UnstableApi::class)
class VideoCompressor(private val context: Context) {

    data class SourceInfo(val width: Int, val height: Int, val bitrate: Int?, val durationMs: Long, val hasAudio: Boolean = true)

    fun probe(uri: Uri): SourceInfo? {
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(context, uri)
            val w = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: return null
            val h = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: return null
            val rotation = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            val (dw, dh) = if (rotation % 180 != 0) h to w else w to h
            SourceInfo(
                width = dw,
                height = dh,
                bitrate = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toIntOrNull(),
                durationMs = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0,
                hasAudio = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == "yes",
            )
        } catch (e: Exception) {
            null
        } finally {
            r.release()
        }
    }

    /**
     * Checks a finished file before anyone relies on it: it must contain a video track (and an
     * audio track if the source had one) and be as long as the source. Returns the problem, or
     * null when the file looks right.
     */
    fun verify(file: File, source: SourceInfo, takenAt: Long? = null, location: LatLon? = null): String? {
        val extractor = MediaExtractor()
        val retriever = MediaMetadataRetriever()
        return try {
            extractor.setDataSource(file.absolutePath)
            val mimes = (0 until extractor.trackCount).map { extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME).orEmpty() }
            retriever.setDataSource(file.absolutePath)
            val duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0
            val tolerance = maxOf(1_500L, source.durationMs / 50)
            when {
                mimes.none { it.startsWith("video/") } -> "no video track"
                source.hasAudio && mimes.none { it.startsWith("audio/") } -> "no audio track"
                abs(duration - source.durationMs) > tolerance -> "length ${duration / 1000}s instead of ${source.durationMs / 1000}s"
                // The first frame must decode; damaged files often fail here.
                retriever.getFrameAtTime(0) == null -> "first frame can't be decoded"
                takenAt != null && takenAt > 0 && !sameMoment(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DATE), takenAt) ->
                    "recording date wasn't kept"
                location != null && Geo.parseIso6709(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_LOCATION)) == null ->
                    "location wasn't kept"
                else -> null
            }
        } catch (e: Exception) {
            "unreadable (${e.message})"
        } finally {
            extractor.release()
            retriever.release()
        }
    }

    /** Replaces whatever date/location the muxer would write with the original's. */
    private fun keepOriginalMetadata(entries: MutableSet<Metadata.Entry>, takenAt: Long?, location: LatLon?) {
        if (takenAt != null && takenAt > 0) {
            entries.removeAll { it is Mp4TimestampData }
            val seconds = Mp4TimestampData.unixTimeToMp4TimeSeconds(takenAt)
            entries.add(Mp4TimestampData(seconds, seconds))
        }
        if (location != null) {
            entries.removeAll { it is Mp4LocationData }
            entries.add(Mp4LocationData(location.lat.toFloat(), location.lon.toFloat()))
        }
    }

    /** Suspends until done; cancelling the coroutine cancels the export. */
    /**
     * @param takenAt when the original was recorded (epoch ms), written into the copy's MP4
     *   header so galleries show it on the original's date, not the day it was compressed.
     * @param location where it was recorded, written into the copy so it keeps its place on maps.
     */
    suspend fun compress(
        input: Uri,
        output: File,
        level: CompressionLevel,
        source: SourceInfo,
        takenAt: Long?,
        location: LatLon?,
        onProgress: (Int) -> Unit = {},
    ): ExportResult {
        val target = level.targetFor(source.width, source.height, source.bitrate)
        val effects = buildList<Effect> {
            add(Presentation.createForShortSide(minOf(target.width, target.height)))
            level.maxFrameRate?.let { add(FrameDropEffect.createDefaultFrameDropEffect(it)) }
        }
        val edited = EditedMediaItem.Builder(MediaItem.fromUri(input))
            .setEffects(Effects(emptyList(), effects))
            .build()
        // HEVC halves the size at equal quality; fall back to H.264 on phones without an HEVC encoder.
        val mime = if (EncoderUtil.getSupportedEncoders(MimeTypes.VIDEO_H265).isNotEmpty()) MimeTypes.VIDEO_H265 else MimeTypes.VIDEO_H264

        // Transformer must be created and driven from a thread with a Looper.
        return withContext(Dispatchers.Main) {
            suspendCancellableCoroutine { cont ->
                val transformer = Transformer.Builder(context)
                    .setMuxerFactory(InAppMp4Muxer.Factory { entries -> keepOriginalMetadata(entries, takenAt, location) })
                    .setVideoMimeType(mime)
                    .setEncoderFactory(
                        DefaultEncoderFactory.Builder(context)
                            .setRequestedVideoEncoderSettings(VideoEncoderSettings.Builder().setBitrate(target.videoBitrate).build())
                            .setEnableFallback(true)
                            .build(),
                    )
                    .addListener(object : Transformer.Listener {
                        override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                            if (cont.isActive) cont.resume(exportResult)
                        }

                        override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                            if (cont.isActive) cont.resumeWithException(exportException)
                        }
                    })
                    .build()
                val handler = Handler(Looper.getMainLooper())
                val holder = ProgressHolder()
                val poll = object : Runnable {
                    override fun run() {
                        if (!cont.isActive) return
                        if (transformer.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) onProgress(holder.progress)
                        handler.postDelayed(this, 1_000)
                    }
                }
                cont.invokeOnCancellation {
                    context.mainExecutor.execute {
                        handler.removeCallbacks(poll)
                        transformer.cancel()
                    }
                }
                transformer.start(edited, output.absolutePath)
                handler.postDelayed(poll, 1_000)
            }
        }
    }

    companion object {
        /**
         * MediaMetadataRetriever reports the MP4 date as e.g. "20261115T164556.000Z" (UTC).
         * True when it is within 2 seconds of [takenAt] (MP4 stores whole seconds).
         */
        fun sameMoment(mp4Date: String?, takenAt: Long): Boolean {
            if (mp4Date.isNullOrBlank()) return false
            val parsed = runCatching {
                java.text.SimpleDateFormat("yyyyMMdd'T'HHmmss.SSS'Z'", java.util.Locale.US)
                    .apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }
                    .parse(mp4Date)?.time
            }.getOrNull() ?: return false
            return abs(parsed - takenAt) <= 2_000
        }
    }
}
