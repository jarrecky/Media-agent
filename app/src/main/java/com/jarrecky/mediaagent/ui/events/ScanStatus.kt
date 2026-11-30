package com.jarrecky.mediaagent.ui.events

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkQuery
import com.jarrecky.mediaagent.work.ScanPhase
import com.jarrecky.mediaagent.work.ScanWorker
import com.jarrecky.mediaagent.work.WorkScheduler
import kotlinx.coroutines.flow.map

/** What the scan is doing right now, from any of the scan jobs (manual, follow-up or periodic). */
data class ScanState(
    /** "Scan now" was pressed but the job hasn't started yet. */
    val starting: Boolean = false,
    val running: Boolean = false,
    val phase: ScanPhase? = null,
    val done: Int = 0,
    val total: Int = 0,
) {
    val busy get() = starting || running
}

@Composable
fun rememberScanState(): State<ScanState> {
    val context = LocalContext.current
    val flow = remember(context) {
        WorkManager.getInstance(context)
            .getWorkInfosFlow(
                WorkQuery.fromUniqueWorkNames(listOf(WorkScheduler.SCAN_NOW, WorkScheduler.SCAN_CONTINUE, WorkScheduler.PERIODIC_SCAN)),
            )
            .map { infos ->
                val running = infos.firstOrNull { it.state == WorkInfo.State.RUNNING }
                // Only "Scan now" counts as starting: the periodic scan is always waiting for its next
                // run, and a follow-up scan may wait for the battery.
                val starting = infos.any { it.state == WorkInfo.State.ENQUEUED && WorkScheduler.TAG_MANUAL_SCAN in it.tags }
                if (running == null) {
                    ScanState(starting = starting)
                } else {
                    val p = running.progress
                    ScanState(
                        running = true,
                        phase = p.getString(ScanWorker.KEY_PHASE)?.let { runCatching { ScanPhase.valueOf(it) }.getOrNull() },
                        done = p.getInt(ScanWorker.KEY_DONE, 0),
                        total = p.getInt(ScanWorker.KEY_TOTAL, 0),
                    )
                }
            }
    }
    return flow.collectAsState(initial = ScanState())
}

fun describeScan(s: ScanState): String = when {
    !s.running -> "Starting scan…"
    else -> when (s.phase) {
        null, ScanPhase.HOME -> "Starting scan…"
        ScanPhase.NEW_MEDIA -> if (s.done > 0) "Looking for new photos and videos · ${s.done} found" else "Looking for new photos and videos…"
        ScanPhase.OLDER_MEDIA -> "Scanning older photos · ${s.done} checked"
        ScanPhase.EVENTS -> "Detecting events…"
        ScanPhase.ANALYZING -> if (s.total > 0) "Analysing photos and videos · ${s.done} of ${s.total}" else "Analysing photos and videos…"
        ScanPhase.OLD_VIDEOS -> "Picking today's old videos to compress · ${s.done} of ${s.total}"
        ScanPhase.FINISHING -> "Finishing…"
    }
}

/** 0..1 when the amount of work is known, otherwise null (indeterminate bar). */
fun scanFraction(s: ScanState): Float? =
    if (s.running && (s.phase == ScanPhase.ANALYZING || s.phase == ScanPhase.OLD_VIDEOS) && s.total > 0) s.done.toFloat() / s.total else null
