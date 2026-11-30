package com.jarrecky.mediaagent.platform.ai

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlin.coroutines.coroutineContext

/**
 * The three on-device models. URLs are pinned to a fixed version and every download is
 * checked against its SHA-256, so the app only ever runs exactly these files.
 * All three are free to use (Apache 2.0).
 */
enum class AiModel(
    val fileName: String,
    val url: String,
    val sha256: String,
    val sizeBytes: Long,
    val title: String,
    val purpose: String,
) {
    IMAGE_EMBEDDER(
        fileName = "mobilenet_v3_small.tflite",
        url = "https://storage.googleapis.com/mediapipe-models/image_embedder/mobilenet_v3_small/float32/1/mobilenet_v3_small.tflite",
        sha256 = "bbbb4c51a55a53905af1daec995ca1aae355046f8839bb8c9f5ce9271394bc40",
        sizeBytes = 4_117_670,
        title = "Photo similarity (MediaPipe Image Embedder)",
        purpose = "Finds near-duplicate shots even when the camera moved a little.",
    ),
    FACE_LANDMARKER(
        fileName = "face_landmarker.task",
        url = "https://storage.googleapis.com/mediapipe-models/face_landmarker/face_landmarker/float16/1/face_landmarker.task",
        sha256 = "64184e229b263107bc2b804c6625db1341ff2bb731874b0bcc2fe6544e0bc9ff",
        sizeBytes = 3_758_596,
        title = "Faces (MediaPipe Face Landmarker)",
        purpose = "Spots closed eyes, so a better shot of the same moment can be kept.",
    ),
    SIGLIP_VISION(
        fileName = "siglip2_vision_quantized.onnx",
        url = "https://huggingface.co/onnx-community/siglip2-base-patch16-224-ONNX/resolve/" +
            "ba1f3b0843f24bc5417d38e19c37b287d719b2f4/onnx/vision_model_quantized.onnx",
        sha256 = "5f2b401c1a4fc095702a5d45348e17ad46c4f87064085365b43c6e8eaa5c0070",
        sizeBytes = 94_553_333,
        title = "Content (Google SigLIP 2)",
        purpose = "Recognises screenshots, receipts and blur, and learns which compression level you pick for which kind of video.",
    ),
}

sealed interface ModelStatus {
    data object Missing : ModelStatus
    data class Downloading(val percent: Int) : ModelStatus
    data object Ready : ModelStatus
    data class Failed(val message: String) : ModelStatus
}

class ModelManager(context: Context) {
    private val dir = File(context.filesDir, "models").apply { mkdirs() }
    private val _status = MutableStateFlow(AiModel.entries.associateWith { diskStatus(it) })
    val status: StateFlow<Map<AiModel, ModelStatus>> = _status.asStateFlow()

    val totalBytes: Long = AiModel.entries.sumOf { it.sizeBytes }

    fun file(model: AiModel) = File(dir, model.fileName)

    fun isReady(model: AiModel) = diskStatus(model) == ModelStatus.Ready

    fun allReady() = AiModel.entries.all(::isReady)

    fun anyReady() = AiModel.entries.any(::isReady)

    /** Downloads every missing model. Throws on network errors or a checksum mismatch. */
    suspend fun downloadMissing() {
        for (model in AiModel.entries) {
            if (!isReady(model)) download(model)
        }
    }

    fun deleteAll() {
        AiModel.entries.forEach { file(it).delete() }
        refresh()
    }

    fun refresh() = _status.update { AiModel.entries.associateWith { diskStatus(it) } }

    private suspend fun download(model: AiModel) = withContext(Dispatchers.IO) {
        val part = File(dir, model.fileName + ".part")
        setStatus(model, ModelStatus.Downloading(0))
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            val connection = (URL(model.url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 30_000
                readTimeout = 60_000
                instanceFollowRedirects = true
            }
            try {
                if (connection.responseCode !in 200..299) error("HTTP ${connection.responseCode}")
                connection.inputStream.use { input ->
                    part.outputStream().use { output ->
                        val buffer = ByteArray(256 * 1024)
                        var done = 0L
                        var lastPercent = -1
                        while (coroutineContext.isActive) {
                            val n = input.read(buffer)
                            if (n < 0) break
                            output.write(buffer, 0, n)
                            digest.update(buffer, 0, n)
                            done += n
                            val percent = (done * 100 / model.sizeBytes).toInt().coerceAtMost(99)
                            if (percent != lastPercent) {
                                lastPercent = percent
                                setStatus(model, ModelStatus.Downloading(percent))
                            }
                        }
                    }
                }
            } finally {
                connection.disconnect()
            }
            val hash = digest.digest().joinToString("") { "%02x".format(it) }
            if (hash != model.sha256) error("Checksum mismatch, download discarded")
            if (!part.renameTo(file(model))) error("Could not save the model")
            setStatus(model, ModelStatus.Ready)
        } catch (e: Exception) {
            part.delete()
            setStatus(model, ModelStatus.Failed(e.message ?: "Download failed"))
            throw e
        }
    }

    private fun setStatus(model: AiModel, status: ModelStatus) = _status.update { it + (model to status) }

    /** A file only exists under its final name after its checksum was verified. */
    private fun diskStatus(model: AiModel): ModelStatus =
        if (file(model).length() == model.sizeBytes) ModelStatus.Ready else ModelStatus.Missing
}
