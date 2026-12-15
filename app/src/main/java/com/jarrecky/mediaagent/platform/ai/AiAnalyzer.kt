package com.jarrecky.mediaagent.platform.ai

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarker
import com.google.mediapipe.tasks.vision.imageembedder.ImageEmbedder
import com.jarrecky.mediaagent.domain.ai.Vectors
import com.jarrecky.mediaagent.domain.ai.ZeroShotLabels
import java.io.Closeable
import java.io.File
import java.io.FileInputStream
import java.nio.FloatBuffer
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel

data class AiPhotoResult(
    val embedding: ByteArray?,
    /** SCREENSHOT, DOCUMENT, PEOPLE, PLACE, FOOD, OTHER, when SigLIP is confident. */
    val contentKind: String?,
    val blurry: Float?,
    val eyesClosed: Boolean?,
)

/**
 * Runs whichever of the three models are downloaded. Create one per background pass and
 * close it afterwards; loading the models takes about a second and ~150 MB of memory.
 */
class AiAnalyzer(private val context: Context, models: ModelManager) : Closeable {

    /** True only when every model was available, so results are complete. */
    val complete: Boolean = models.allReady()

    private val embedder: ImageEmbedder? = load(models, AiModel.IMAGE_EMBEDDER) { buffer ->
        ImageEmbedder.createFromOptions(
            context,
            ImageEmbedder.ImageEmbedderOptions.builder()
                .setBaseOptions(BaseOptions.builder().setModelAssetBuffer(buffer).build())
                .setRunningMode(RunningMode.IMAGE)
                .setL2Normalize(true)
                .setQuantize(true)
                .build(),
        )
    }

    private val faces: FaceLandmarker? = load(models, AiModel.FACE_LANDMARKER) { buffer ->
        FaceLandmarker.createFromOptions(
            context,
            FaceLandmarker.FaceLandmarkerOptions.builder()
                .setBaseOptions(BaseOptions.builder().setModelAssetBuffer(buffer).build())
                .setRunningMode(RunningMode.IMAGE)
                .setNumFaces(8)
                .setOutputFaceBlendshapes(true)
                .build(),
        )
    }

    private val env: OrtEnvironment? = if (models.isReady(AiModel.SIGLIP_VISION)) OrtEnvironment.getEnvironment() else null
    private val siglip: OrtSession? = env?.let { e ->
        runCatching {
            // Two threads: fast enough in the background, leaves the phone responsive.
            e.createSession(models.file(AiModel.SIGLIP_VISION).absolutePath, OrtSession.SessionOptions().apply { setIntraOpNumThreads(2) })
        }.onFailure { Log.e(TAG, "SigLIP failed to load", it) }.getOrNull()
    }
    private val labels: ZeroShotLabels? = siglip?.let {
        ZeroShotLabels.parse(context.assets.open("ai/siglip2_labels.json").bufferedReader().use { r -> r.readText() })
    }

    val available: Boolean get() = embedder != null || faces != null || siglip != null

    fun analyzePhoto(bitmap: Bitmap): AiPhotoResult {
        val image = BitmapImageBuilder(bitmap).build()
        val embedding = embedder?.let {
            runCatching { it.embed(image).embeddingResult().embeddings().first().quantizedEmbedding() }.getOrNull()
        }
        val eyesClosed = faces?.let { runCatching { eyesClosed(it, image) }.getOrNull() }
        val siglipVector = siglipEmbedding(bitmap)
        val content = siglipVector?.let { labels?.top("content", it, minProbability = 0.7f) }
        val blurry = siglipVector?.let { labels?.classify("quality", it)?.get("BLURRY") }
        return AiPhotoResult(embedding, content, blurry, eyesClosed)
    }

    /**
     * Probability (0..1) that a photo was taken only to remember something for a moment
     * (parking level, price tag, timetable, whiteboard...). Photos that look like documents or
     * receipts count as 0: they may be needed later (warranty, records). Null without SigLIP.
     */
    fun temporaryProbability(bitmap: Bitmap): Float? {
        val v = siglipEmbedding(bitmap) ?: return null
        val l = labels ?: return null
        if (l.top("content", v, minProbability = 0.7f) == "DOCUMENT") return 0f
        return l.classify("temporary", v)["TEMPORARY"]
    }

    /**
     * The video's SigLIP fingerprint: the average of a few frames spread over it. No labels are
     * attached; the app compares it with videos the user already chose a level for.
     */
    fun videoFingerprint(frames: List<Bitmap>): FloatArray? {
        val vectors = frames.mapNotNull(::siglipEmbedding)
        return if (vectors.isEmpty()) null else Vectors.mean(vectors)
    }

    override fun close() {
        embedder?.close()
        faces?.close()
        siglip?.close()
    }

    /** "Clearly visible" = the face covers at least 1% of the picture; tiny background faces are ignored. */
    private fun eyesClosed(landmarker: FaceLandmarker, image: com.google.mediapipe.framework.image.MPImage): Boolean? {
        val result = landmarker.detect(image)
        val shapes = result.faceBlendshapes().orElse(null) ?: return null
        var anyFace = false
        var closed = false
        result.faceLandmarks().forEachIndexed { i, landmarks ->
            val xs = landmarks.map { it.x() }
            val ys = landmarks.map { it.y() }
            val area = (xs.max() - xs.min()) * (ys.max() - ys.min())
            if (area < 0.01f) return@forEachIndexed
            anyFace = true
            val scores = shapes.getOrNull(i)?.associate { it.categoryName() to it.score() } ?: return@forEachIndexed
            if ((scores["eyeBlinkLeft"] ?: 0f) > 0.5f && (scores["eyeBlinkRight"] ?: 0f) > 0.5f) closed = true
        }
        return if (anyFace) closed else null
    }

    /** SigLIP preprocessing: 224x224, RGB scaled to [-1, 1], channels first. */
    private fun siglipEmbedding(bitmap: Bitmap): FloatArray? {
        val session = siglip ?: return null
        val environment = env ?: return null
        return runCatching {
            val scaled = Bitmap.createScaledBitmap(bitmap, SIZE, SIZE, true)
            val pixels = IntArray(SIZE * SIZE)
            scaled.getPixels(pixels, 0, SIZE, 0, 0, SIZE, SIZE)
            if (scaled !== bitmap) scaled.recycle()
            val data = FloatBuffer.allocate(3 * SIZE * SIZE)
            for (channel in 0 until 3) {
                val shift = 16 - channel * 8
                for (p in pixels) data.put(((p shr shift) and 0xFF) / 127.5f - 1f)
            }
            data.rewind()
            OnnxTensor.createTensor(environment, data, longArrayOf(1, 3, SIZE.toLong(), SIZE.toLong())).use { input ->
                session.run(mapOf("pixel_values" to input), setOf("pooler_output")).use { out ->
                    @Suppress("UNCHECKED_CAST")
                    (out.get("pooler_output").get().value as Array<FloatArray>)[0]
                }
            }
        }.onFailure { Log.w(TAG, "SigLIP inference failed", it) }.getOrNull()
    }

    private fun <T> load(models: ModelManager, model: AiModel, create: (MappedByteBuffer) -> T): T? {
        if (!models.isReady(model)) return null
        return runCatching { create(map(models.file(model))) }
            .onFailure { Log.e(TAG, "${model.name} failed to load", it) }
            .getOrNull()
    }

    private fun map(file: File): MappedByteBuffer =
        FileInputStream(file).use { it.channel.map(FileChannel.MapMode.READ_ONLY, 0, file.length()) }

    companion object {
        private const val TAG = "AiAnalyzer"
        private const val SIZE = 224
    }
}
