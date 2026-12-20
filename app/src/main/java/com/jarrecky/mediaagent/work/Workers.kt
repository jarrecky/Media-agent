package com.jarrecky.mediaagent.work

import android.content.Context
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.NetworkType
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.jarrecky.mediaagent.AppContainer
import com.jarrecky.mediaagent.MediaAgentApp
import com.jarrecky.mediaagent.data.db.CompressionTaskEntity
import com.jarrecky.mediaagent.data.db.MediaEntity
import com.jarrecky.mediaagent.data.db.latLonOrNull
import com.jarrecky.mediaagent.data.db.TaskStatus
import com.jarrecky.mediaagent.domain.compression.CompressionLevel
import com.jarrecky.mediaagent.domain.cleanup.CleanupSchedule
import com.jarrecky.mediaagent.domain.cleanup.ScheduleFrequency
import com.jarrecky.mediaagent.platform.MediaStoreScanner
import com.jarrecky.mediaagent.ui.formatBytes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import java.io.File
import java.util.concurrent.TimeUnit

class ScanWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    /** Required for expedited work ("Scan now") on Android 11, which runs it as a foreground service. */
    override suspend fun getForegroundInfo(): ForegroundInfo =
        ForegroundInfo(
            Notifier.NOTIFICATION_SCAN,
            MediaAgentApp.container(applicationContext).notifier.scanning(),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
        )

    private var lastReport = 0L

    override suspend fun doWork(): Result = try {
        val finished = MediaAgentApp.container(applicationContext).scanEngine.run { p ->
            // WorkManager stores progress in its database; a few updates per second are plenty.
            val now = System.currentTimeMillis()
            if (now - lastReport >= 300 || p.done == p.total) {
                lastReport = now
                setProgress(workDataOf(KEY_PHASE to p.phase.name, KEY_DONE to p.done, KEY_TOTAL to p.total))
            }
        }
        // Big events can take several passes to analyse; queue the next one right away.
        if (!finished) WorkScheduler.continueScan(applicationContext)
        Result.success()
    } catch (e: SecurityException) {
        // Media permission was revoked; nothing to do until the user opens the app again.
        Log.w(TAG, "Scan skipped: ${e.message}")
        Result.success()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.e(TAG, "Scan failed", e)
        Result.retry()
    }

    companion object {
        private const val TAG = "ScanWorker"
        const val KEY_PHASE = "phase"
        const val KEY_DONE = "done"
        const val KEY_TOTAL = "total"
    }
}

/**
 * Compresses queued videos one by one. It only runs while the phone is charging and (by
 * default) idle; when the user picks the phone up, Android stops the worker, the current
 * video is abandoned and redone next time, so the phone never slows down while in use.
 */
@OptIn(UnstableApi::class)
class CompressionWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        // Several work requests can become runnable at the same moment (the queued run, the daily
        // safety net, "Start now"). Only one may work through the queue, otherwise two runs encode
        // the same video at once and trip over each other's files.
        if (!runLock.tryLock()) {
            Log.i(TAG, "Another compression run is already active")
            return Result.success()
        }
        try {
            return processQueue()
        } finally {
            runLock.unlock()
        }
    }

    private suspend fun processQueue(): Result {
        val c = MediaAgentApp.container(applicationContext)
        try {
            return compressQueued(c)
        } finally {
            // However the run ends (finished, a video to retry, or stopped because the phone was
            // picked up), tell the user about old videos that are now ready to check.
            withContext(NonCancellable) { notifyOldVideos(c) }
        }
    }

    private suspend fun notifyOldVideos(c: AppContainer) {
        val dao = c.db.compression()
        val fresh = dao.unnotifiedOldVideos()
        if (fresh.isEmpty()) return
        val waiting = dao.oldVideosAwaitingReview()
        c.notifier.notifyOldVideosReady(waiting.size, waiting.sumOf { it.originalBytes - (it.outputBytes ?: it.originalBytes) })
        dao.markNotified(fresh.map { it.mediaId })
    }

    private suspend fun compressQueued(c: AppContainer): Result {
        val dao = c.db.compression()
        // A task left RUNNING belongs to a run that was killed; nobody else is running now.
        dao.resetRunning()
        var compressed = 0
        var kept = 0
        var saved = 0L
        // Old videos queued by the rule are reported separately, once per batch.
        var userCompressed = 0
        var userKept = 0
        var userSaved = 0L
        while (!isStopped) {
            val tasks = dao.pending()
            val task = tasks.firstOrNull() ?: break
            tryForeground(c.notifier, compressed + kept + 1, compressed + kept + tasks.size, task.displayName)

            dao.update(task.copy(status = TaskStatus.RUNNING, attempts = task.attempts + 1, updatedAt = now()))
            val source = Uri.parse(task.sourceUri)
            val out = File.createTempFile("compress-${task.mediaId}-", ".mp4", applicationContext.cacheDir)
            try {
                val info = c.compressor.probe(source) ?: error("Cannot read video")
                val original = c.db.media().get(task.mediaId)
                val level = CompressionLevel.valueOf(task.level)
                setProgress(progressData(task.mediaId, 0))
                val result = coroutineScope {
                    val percent = MutableStateFlow(0)
                    val reporter = launch { percent.collect { setProgress(progressData(task.mediaId, it)) } }
                    c.compressor.compress(source, out, level, info, original?.takenAt, original?.latLonOrNull()) { percent.value = it }
                        .also { reporter.cancel() }
                }

                val newSize = out.length()
                val encoder = "${result.videoEncoderName ?: "unknown encoder"}, " +
                    "${result.width}x${result.height}, ${result.averageVideoBitrate / 1000} kbps"
                Log.i(TAG, "${task.displayName}: ${task.originalBytes} -> $newSize bytes ($encoder)")
                if (newSize <= 0) error("The encoder produced an empty file ($encoder)")
                c.compressor.verify(out, info, original?.takenAt, original?.latLonOrNull())?.let { problem -> error("Compressed copy failed the check: $problem ($encoder)") }
                if (newSize >= task.originalBytes * 0.9) {
                    // Already efficiently encoded; keeping two copies would waste space.
                    val pct = newSize * 100 / task.originalBytes
                    dao.update(
                        task.copy(
                            status = TaskStatus.SKIPPED, outputBytes = newSize, updatedAt = now(),
                            error = "Compressed copy was ${formatBytes(newSize)} of ${formatBytes(task.originalBytes)} ($pct%) · $encoder",
                        ),
                    )
                    kept++
                    if (task.source == CompressionTaskEntity.SOURCE_EVENT) userKept++
                    continue
                }
                val path = c.actions.relativePathOf(source) ?: "Movies/"
                val name = task.displayName.substringBeforeLast('.') + MediaStoreScanner.COMPRESSED_SUFFIX + ".mp4"
                val newUri = c.actions.insertVideo(out, name, path, original?.takenAt ?: now())
                    ?: error("Could not save compressed video")
                // Register the copy so event detection never treats it as new media.
                c.db.media().upsert(
                    MediaEntity(
                        id = newUri.lastPathSegment!!.toLong(), uri = newUri.toString(), displayName = name,
                        mimeType = "video/mp4", isVideo = true, takenAt = original?.takenAt ?: now(), sizeBytes = newSize,
                        width = result.width, height = result.height, durationMs = info.durationMs, latitude = original?.latitude,
                        longitude = original?.longitude, eventId = original?.eventId, generated = true,
                    ),
                )
                dao.update(task.copy(status = TaskStatus.DONE, outputBytes = newSize, outputUri = newUri.toString(), error = encoder, updatedAt = now()))
                compressed++
                saved += task.originalBytes - newSize
                if (task.source == CompressionTaskEntity.SOURCE_EVENT) {
                    userCompressed++
                    userSaved += task.originalBytes - newSize
                }
            } catch (e: CancellationException) {
                dao.update(task.copy(status = TaskStatus.QUEUED, updatedAt = now()))
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Compression failed for ${task.displayName}", e)
                val status = if (task.attempts + 1 >= 3) TaskStatus.FAILED else TaskStatus.QUEUED
                dao.update(task.copy(status = status, attempts = task.attempts + 1, error = e.message, updatedAt = now()))
                if (status == TaskStatus.QUEUED) return Result.retry()
            } finally {
                out.delete()
            }
        }
        if (userCompressed + userKept > 0) c.notifier.notifyCompressionFinished(userCompressed, userKept, userSaved)
        return Result.success()
    }

    /** Asks for more than WorkManager's 10 minutes; Android may refuse when the app is in the background. */
    private suspend fun tryForeground(notifier: Notifier, current: Int, total: Int, name: String) {
        try {
            val type = if (Build.VERSION.SDK_INT >= 35) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING
            else ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            setForeground(ForegroundInfo(Notifier.NOTIFICATION_COMPRESSION_PROGRESS, notifier.compressionProgress(current, total, name), type))
        } catch (e: Exception) {
            Log.d(TAG, "Running without foreground service: ${e.message}")
        }
    }

    private fun now() = System.currentTimeMillis()

    companion object {
        private const val TAG = "CompressionWorker"
        /** All workers run in the app's single process, so a process-wide lock is enough. */
        private val runLock = Mutex()
        /** Progress keys, read by the UI through WorkManager. */
        const val KEY_MEDIA_ID = "media_id"
        const val KEY_PERCENT = "percent"

        private fun progressData(mediaId: Long, percent: Int) = workDataOf(KEY_MEDIA_ID to mediaId, KEY_PERCENT to percent)
    }
}

/** Downloads the AI models (~102 MB), then re-runs analysis so pending events get better suggestions. */
class ModelDownloadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val c = MediaAgentApp.container(applicationContext)
        if (!c.settings.current().aiEnabled) return Result.success()
        try {
            val type = ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            setForeground(ForegroundInfo(Notifier.NOTIFICATION_MODEL_DOWNLOAD, c.notifier.modelDownload(), type))
        } catch (e: Exception) {
            Log.d(TAG, "Downloading without foreground service: ${e.message}")
        }
        return try {
            c.models.downloadMissing()
            WorkScheduler.scanNow(applicationContext)
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Model download failed", e)
            if (runAttemptCount < 5) Result.retry() else Result.failure()
        }
    }

    companion object { private const val TAG = "ModelDownloadWorker" }
}

/** Wakes up daily at the chosen hour; runs the scheduled cleanup when it is due. */
class AutoCleanupWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val c = MediaAgentApp.container(applicationContext)
        val schedule = c.settings.current().schedule
        val now = System.currentTimeMillis()
        if (!schedule.isDue(c.settings.currentScanState().lastAutoCleanupAt, now)) return Result.success()
        val outcome = ScheduledCleanup(c).run()
        c.settings.updateScanState { it.copy(lastAutoCleanupAt = now) }
        when {
            outcome.needsAccess -> c.notifier.notifyAutoCleanupNeedsAccess()
            outcome.moved > 0 -> c.notifier.notifyAutoCleanup(outcome.moved, outcome.bytes)
        }
        return Result.success()
    }
}

object WorkScheduler {
    const val PERIODIC_SCAN = "periodic-scan"
    const val SCAN_NOW = "scan-now"
    const val SCAN_CONTINUE = "scan-continue"
    const val TAG_MANUAL_SCAN = "manual-scan"
    const val MODEL_DOWNLOAD = "ai-model-download"
    const val AUTO_CLEANUP = "auto-cleanup"
    const val COMPRESSION = "compression"
    const val COMPRESSION_NOW = "compression-now"
    const val PERIODIC_COMPRESSION = "periodic-compression"
    const val SLIM_IN_PLACE = "slim-in-place"

    fun schedulePeriodic(context: Context, compressOnlyWhenIdle: Boolean) {
        val wm = WorkManager.getInstance(context)
        wm.enqueueUniquePeriodicWork(
            PERIODIC_SCAN,
            ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<ScanWorker>(6, TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiresBatteryNotLow(true).build())
                .build(),
        )
        // Safety net in case a queued compression was cancelled (e.g. after a reboot).
        wm.enqueueUniquePeriodicWork(
            PERIODIC_COMPRESSION,
            ExistingPeriodicWorkPolicy.UPDATE,
            PeriodicWorkRequestBuilder<CompressionWorker>(1, TimeUnit.DAYS)
                .setConstraints(compressionConstraints(compressOnlyWhenIdle))
                .build(),
        )
    }

    fun scanNow(context: Context) {
        WorkManager.getInstance(context).enqueueUniqueWork(
            SCAN_NOW,
            ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<ScanWorker>()
                .addTag(TAG_MANUAL_SCAN)
                .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                .build(),
        )
    }

    /** Runs after the current pass (APPEND), so a pass never cancels itself. */
    fun continueScan(context: Context) {
        WorkManager.getInstance(context).enqueueUniqueWork(
            SCAN_CONTINUE,
            ExistingWorkPolicy.APPEND_OR_REPLACE,
            OneTimeWorkRequestBuilder<ScanWorker>()
                .setConstraints(Constraints.Builder().setRequiresBatteryNotLow(true).build())
                .build(),
        )
    }

    /**
     * Downloads the AI models. By default only on Wi-Fi (unmetered); [anyNetwork] is the
     * "Download now" button, which also allows mobile data.
     */
    fun downloadModels(context: Context, anyNetwork: Boolean = false) {
        WorkManager.getInstance(context).enqueueUniqueWork(
            MODEL_DOWNLOAD,
            if (anyNetwork) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<ModelDownloadWorker>()
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(if (anyNetwork) NetworkType.CONNECTED else NetworkType.UNMETERED)
                        .setRequiresBatteryNotLow(true)
                        .setRequiresStorageNotLow(true)
                        .build(),
                )
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 10, TimeUnit.MINUTES)
                .build(),
        )
    }

    fun queueCompression(context: Context, compressOnlyWhenIdle: Boolean) {
        WorkManager.getInstance(context).enqueueUniqueWork(
            COMPRESSION,
            ExistingWorkPolicy.KEEP, // a running worker re-reads the queue after every video
            OneTimeWorkRequestBuilder<CompressionWorker>()
                .setConstraints(compressionConstraints(compressOnlyWhenIdle))
                .build(),
        )
    }

    /** Removes motion / recompresses old photos in the background the next time the phone charges. */
    fun queueInPlaceSlim(context: Context, onlyWhenIdle: Boolean) {
        WorkManager.getInstance(context).enqueueUniqueWork(
            SLIM_IN_PLACE,
            ExistingWorkPolicy.KEEP, // a waiting or running job will pick up newly found photos
            OneTimeWorkRequestBuilder<InPlaceSlimWorker>()
                .setConstraints(compressionConstraints(onlyWhenIdle))
                .build(),
        )
    }

    /** (Re)plans the scheduled cleanup for the chosen hour, or cancels it when it's off. */
    fun scheduleAutoCleanup(context: Context, schedule: CleanupSchedule) {
        val wm = WorkManager.getInstance(context)
        if (schedule.frequency == ScheduleFrequency.OFF) {
            wm.cancelUniqueWork(AUTO_CLEANUP)
            return
        }
        val delay = schedule.delayUntilNextRun(System.currentTimeMillis(), java.time.ZoneId.systemDefault())
        wm.enqueueUniquePeriodicWork(
            AUTO_CLEANUP,
            ExistingPeriodicWorkPolicy.UPDATE,
            PeriodicWorkRequestBuilder<AutoCleanupWorker>(1, TimeUnit.DAYS)
                .setInitialDelay(delay.toMinutes(), TimeUnit.MINUTES)
                .setConstraints(Constraints.Builder().setRequiresBatteryNotLow(true).build())
                .build(),
        )
    }

    /** Developer reset: stops every scan and compression job (they're rescheduled afterwards). */
    fun cancelAllWork(context: Context) {
        val wm = WorkManager.getInstance(context)
        listOf(PERIODIC_SCAN, SCAN_NOW, SCAN_CONTINUE, COMPRESSION, COMPRESSION_NOW, PERIODIC_COMPRESSION, SLIM_IN_PLACE)
            .forEach(wm::cancelUniqueWork)
    }

    /** "Start now" from the app: still needs the charger, but not an idle phone. */
    fun compressNow(context: Context) {
        WorkManager.getInstance(context).enqueueUniqueWork(
            COMPRESSION_NOW,
            ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<CompressionWorker>()
                .setConstraints(compressionConstraints(onlyWhenIdle = false))
                .build(),
        )
    }

    private fun compressionConstraints(onlyWhenIdle: Boolean) = Constraints.Builder()
        .setRequiresCharging(true)
        .setRequiresBatteryNotLow(true)
        .setRequiresStorageNotLow(true)
        .setRequiresDeviceIdle(onlyWhenIdle)
        .build()
}
