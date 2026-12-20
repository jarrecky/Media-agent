package com.jarrecky.mediaagent.work

import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import com.jarrecky.mediaagent.AppContainer
import com.jarrecky.mediaagent.MediaAgentApp
import com.jarrecky.mediaagent.domain.cleanup.CleanupRule
import com.jarrecky.mediaagent.platform.AdvancedAccess
import com.jarrecky.mediaagent.platform.MediaActions
import com.jarrecky.mediaagent.platform.SlimBatch
import com.jarrecky.mediaagent.ui.formatBytes
import kotlinx.coroutines.sync.Mutex

/**
 * Removes the video from old motion photos (and, if the user chose so, recompresses old photos)
 * in the background while the phone charges. Only possible with "All files access": without it
 * Android needs a confirmation on screen for every change, which a background job can't show.
 *
 * It takes exactly what the review screen would pre-mark (protected files and "keep" answers are
 * respected), keeps the same undo backups, writes History in parts of [MediaActions.MAX_PER_REQUEST]
 * (each can be undone with one confirmation), and stops as soon as the charger is unplugged; the
 * rest is done the next time.
 */
class InPlaceSlimWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        if (!AdvancedAccess.hasAllFiles()) return Result.success()
        if (!runLock.tryLock()) return Result.success()
        try {
            val c = MediaAgentApp.container(applicationContext)
            val s = c.settings.current()
            val rules = buildList {
                if (s.motionEnabled && s.motionAuto) add(CleanupRule.MOTION_PHOTOS)
                if (s.photosEnabled && s.photosAuto) add(CleanupRule.OLD_PHOTOS)
            }
            for (rule in rules) {
                if (isStopped) break
                slim(c, rule)
            }
        } finally {
            runLock.unlock()
        }
        return Result.success()
    }

    private suspend fun slim(c: AppContainer, rule: CleanupRule) {
        val items = c.cleanup.sections(rule).filter { it.preselected }.flatMap { it.items }
        if (items.isEmpty()) return
        val transform = SlimTransforms.forRule(rule, c.settings.current().photoLevel, applicationContext.cacheDir) ?: return
        val what = if (rule == CleanupRule.MOTION_PHOTOS) "Removing motion from photos" else "Compressing old photos"
        var total = SlimBatch.Result(0, 0, 0, false)
        var offset = 0
        for (part in items.chunked(MediaActions.MAX_PER_REQUEST)) {
            if (isStopped) break
            val r = c.slimBatch.run(
                part, rule,
                allowResize = rule == CleanupRule.OLD_PHOTOS,
                title = { n, saved -> "${rule.title}: made $n smaller while charging, saved ${formatBytes(saved)}" },
                onProgress = { i -> if (i % 25 == 0) tryForeground(c, what, offset + i, items.size) },
                shouldStop = { isStopped },
                transform = transform,
            )
            offset += part.size
            total = SlimBatch.Result(total.done + r.done, total.skipped + r.skipped, total.saved + r.saved, r.stoppedForSpace)
            if (r.stoppedForSpace) break
        }
        if (total.done > 0) {
            val noun = if (rule == CleanupRule.MOTION_PHOTOS) "motion photos" else "old photos"
            val left = items.size - total.done - total.skipped
            c.notifier.notifySlimDone(
                "${formatBytes(total.saved)} freed while charging",
                buildString {
                    append("Made ${total.done} $noun smaller. Tap to see them in History; undo is possible for 7 days.")
                    if (total.stoppedForSpace) append(" Stopped early: the phone is low on free space for the undo backups.")
                    else if (left > 0) append(" $left more next time the phone charges.")
                },
            )
        }
    }

    /** Asks for more than WorkManager's 10 minutes, with a progress notification. */
    private fun tryForeground(c: AppContainer, what: String, current: Int, total: Int) {
        try {
            val type = if (Build.VERSION.SDK_INT >= 35) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING
            else ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            setForegroundAsync(ForegroundInfo(Notifier.NOTIFICATION_SLIM_PROGRESS, c.notifier.slimProgress(what, current, total), type))
        } catch (e: Exception) {
            Log.d(TAG, "Running without foreground service: ${e.message}")
        }
    }

    companion object {
        private const val TAG = "InPlaceSlimWorker"
        private val runLock = Mutex()
    }
}
