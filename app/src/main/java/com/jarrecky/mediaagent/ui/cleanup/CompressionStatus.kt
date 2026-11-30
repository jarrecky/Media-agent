package com.jarrecky.mediaagent.ui.cleanup

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkQuery
import com.jarrecky.mediaagent.data.db.CompressionTaskEntity
import com.jarrecky.mediaagent.data.db.TaskStatus
import com.jarrecky.mediaagent.ui.formatBytes
import com.jarrecky.mediaagent.work.CompressionWorker
import com.jarrecky.mediaagent.work.WorkScheduler
import kotlinx.coroutines.flow.map

data class PowerState(val charging: Boolean, val batteryPercent: Int) {
    /** WorkManager's "battery not low" constraint follows Android's own low-battery state (~15%). */
    val batteryLow get() = batteryPercent in 0..15
}

/** What the compression job is doing right now, as reported by WorkManager. */
data class CompressionWork(val running: Boolean = false, val mediaId: Long? = null, val percent: Int = 0)

/** Live charger/battery state; updates the moment the charger is plugged in or out. */
@Composable
fun rememberPowerState(): State<PowerState> {
    val context = LocalContext.current
    val state = remember { mutableStateOf(PowerState(charging = false, batteryPercent = -1)) }
    DisposableEffect(context) {
        fun read(intent: Intent?) {
            intent ?: return
            val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
            val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
            state.value = PowerState(plugged, if (level >= 0 && scale > 0) level * 100 / scale else -1)
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) = read(intent)
        }
        // ACTION_BATTERY_CHANGED is sticky: registering returns the current state immediately.
        read(
            ContextCompat.registerReceiver(
                context, receiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED,
            ),
        )
        onDispose { context.unregisterReceiver(receiver) }
    }
    return state
}

@Composable
fun rememberCompressionWork(): State<CompressionWork> {
    val context = LocalContext.current
    val flow = remember(context) {
        WorkManager.getInstance(context)
            .getWorkInfosFlow(
                WorkQuery.fromUniqueWorkNames(
                    listOf(WorkScheduler.COMPRESSION, WorkScheduler.COMPRESSION_NOW, WorkScheduler.PERIODIC_COMPRESSION),
                ),
            )
            .map { infos ->
                val running = infos.firstOrNull { it.state == WorkInfo.State.RUNNING }
                if (running == null) {
                    CompressionWork()
                } else {
                    val id = running.progress.getLong(CompressionWorker.KEY_MEDIA_ID, -1).takeIf { it >= 0 }
                    CompressionWork(true, id, running.progress.getInt(CompressionWorker.KEY_PERCENT, 0))
                }
            }
    }
    return flow.collectAsState(initial = CompressionWork())
}

/** One status line for a video in the compression list. */
fun describeTask(task: CompressionTaskEntity, power: PowerState, work: CompressionWork, onlyWhenIdle: Boolean): String {
    val level = task.level.lowercase()
    return when (task.status) {
        TaskStatus.QUEUED, TaskStatus.RUNNING -> when {
            work.running && work.mediaId == task.mediaId -> "Compressing… ${work.percent}% · $level"
            work.running -> "Next in line · $level · ${formatBytes(task.originalBytes)}"
            else -> "${waitingReason(power, onlyWhenIdle)} · $level · ${formatBytes(task.originalBytes)}"
        }
        TaskStatus.DONE -> "${formatBytes(task.originalBytes)} → ${formatBytes(task.outputBytes ?: 0)}"
        TaskStatus.ORIGINAL_TRASHED -> "Done · saved ${formatBytes(task.originalBytes - (task.outputBytes ?: 0))}"
        TaskStatus.SKIPPED -> "Kept original: compressing would not have saved space" + (task.error?.let { "\n$it" } ?: "")
        TaskStatus.FAILED -> "Failed: ${task.error ?: "unknown error"}"
        TaskStatus.REVERTED -> "Original kept (compression undone)"
        TaskStatus.DELETED -> "Video deleted"
    }
}

/** Why nothing is being compressed right now, in the order Android checks it. */
fun waitingReason(power: PowerState, onlyWhenIdle: Boolean): String = when {
    !power.charging -> "Waiting for charger"
    power.batteryLow -> "Charging · waits until the battery is no longer low"
    onlyWhenIdle -> "Charging · waits until the phone is idle (locked and unused for a while)"
    else -> "Charging · starting shortly"
}
