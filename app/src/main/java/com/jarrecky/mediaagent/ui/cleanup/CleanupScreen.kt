@file:OptIn(ExperimentalMaterial3Api::class)

package com.jarrecky.mediaagent.ui.cleanup

import android.app.Activity
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.jarrecky.mediaagent.MediaAgentApp
import com.jarrecky.mediaagent.data.db.CompressionTaskEntity
import com.jarrecky.mediaagent.data.db.TaskStatus
import com.jarrecky.mediaagent.ui.formatBytes
import com.jarrecky.mediaagent.ui.launchConsent
import com.jarrecky.mediaagent.work.WorkScheduler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import com.jarrecky.mediaagent.data.log.ActionKind
import com.jarrecky.mediaagent.data.log.ActionLog
import com.jarrecky.mediaagent.data.log.ActionPayload
import kotlinx.coroutines.withContext

/** Compressed copies are ready: move their originals to the trash to actually free the space. */
@Composable
fun CleanupScreen(onBack: () -> Unit, onOpenOldVideos: () -> Unit) {
    val context = LocalContext.current
    val c = remember { MediaAgentApp.container(context) }
    val allTasks by c.db.compression().observeAll().collectAsState(initial = emptyList())
    // Old videos compressed by the rule are checked (kept, undone or deleted) on their own screen.
    val tasks = allTasks.filter { it.source == CompressionTaskEntity.SOURCE_EVENT }
    val oldToCheck = allTasks.count { it.source == CompressionTaskEntity.SOURCE_AGE_RULE && it.status == TaskStatus.DONE }
    val scope = rememberCoroutineScope()
    var pending by remember { mutableStateOf<List<CompressionTaskEntity>>(emptyList()) }

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val ids = pending.map { it.mediaId }
            scope.launch {
                c.db.compression().markOriginalsTrashed(ids)
                ActionLog.record(
                    c.db, ActionKind.ORIGINALS_TRASHED_AFTER_COMPRESSION, "Kept ${pending.size} compressed videos, originals to the trash",
                    pending.size,
                    ActionPayload(uris = pending.map { it.sourceUri }, copies = pending.mapNotNull { it.outputUri }, taskIds = ids),
                )
                c.db.media().delete(ids)
            }
        }
        pending = emptyList()
    }

    val power by rememberPowerState()
    val work by rememberCompressionWork()
    val settings by c.settings.settings.collectAsState(initial = null)
    val onlyIdle = settings?.compressOnlyWhenIdle ?: true
    val queued = tasks.filter { it.status == TaskStatus.QUEUED || it.status == TaskStatus.RUNNING }
    // Old videos compressed by the rule are confirmed on their own screen.
    val ready = tasks.filter { it.status == TaskStatus.DONE && it.source == CompressionTaskEntity.SOURCE_EVENT }
    val savable = ready.sumOf { it.originalBytes - (it.outputBytes ?: it.originalBytes) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Compressed videos") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") } },
            )
        },
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (oldToCheck > 0) {
                item {
                    Card(Modifier.fillMaxWidth().clickable(onClick = onOpenOldVideos)) {
                        Column(Modifier.padding(16.dp)) {
                            Text("$oldToCheck old ${if (oldToCheck == 1) "video was" else "videos were"} compressed automatically", style = MaterialTheme.typography.titleMedium)
                            Text("Tap to check them: keep, delete, undo or pick another level.", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
            if (queued.isNotEmpty()) {
                item {
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            val current = queued.firstOrNull { it.mediaId == work.mediaId }
                            Text(
                                when {
                                    work.running && current != null -> "Compressing ${current.displayName} (${work.percent}%)"
                                    work.running -> "Compressing videos…"
                                    else -> waitingReason(power, onlyIdle)
                                },
                                style = MaterialTheme.typography.titleMedium,
                            )
                            if (work.running) {
                                LinearProgressIndicator(progress = { work.percent / 100f }, modifier = Modifier.fillMaxWidth())
                            }
                            val battery = if (power.batteryPercent >= 0) " · battery ${power.batteryPercent}%" else ""
                            Text(
                                "${queued.size} videos in the queue · ${if (power.charging) "charging" else "not charging"}$battery",
                                style = MaterialTheme.typography.bodySmall,
                            )
                            if (!work.running && power.charging && !power.batteryLow && onlyIdle) {
                                OutlinedButton(onClick = { WorkScheduler.compressNow(context) }) { Text("Start now while charging") }
                            }
                        }
                    }
                }
            }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (ready.isNotEmpty()) {
                        Text(
                            "${ready.size} videos have a compressed copy next to the original. Move the originals to the trash to free ${formatBytes(savable)}. " +
                                "They stay restorable from your gallery's trash for 30 days.",
                        )
                        Button(
                            modifier = Modifier.fillMaxWidth(),
                            onClick = {
                                // One confirmation takes a limited number of files; the rest stays for the next tap.
                                val batch = ready.take(com.jarrecky.mediaagent.platform.MediaActions.MAX_PER_REQUEST)
                                pending = batch
                                launchConsent(context, launcher, onFailed = {}) { c.actions.trashRequest(batch.map { Uri.parse(it.sourceUri) }) }
                            },
                        ) { Text("Move ${minOf(ready.size, com.jarrecky.mediaagent.platform.MediaActions.MAX_PER_REQUEST)} originals to trash") }
                    } else if (queued.isEmpty()) {
                        Text("Nothing to clean up right now.")
                    }
                }
            }
            items(tasks, key = { it.mediaId }) { t ->
                TaskRow(
                    t,
                    describeTask(t, power, work, onlyIdle),
                    retryLabel = if (t.status == TaskStatus.DONE || t.status == TaskStatus.ORIGINAL_TRASHED) "Compress again" else "Try again",
                    onRetry = if (t.status in RETRYABLE) {
                        {
                            scope.launch {
                                val source = Uri.parse(t.sourceUri)
                                if (!withContext(Dispatchers.IO) { c.actions.exists(source) }) {
                                    Toast.makeText(
                                        context,
                                        "The original is in the trash. Restore it in your gallery app first, then try again.",
                                        Toast.LENGTH_LONG,
                                    ).show()
                                    return@launch
                                }
                                withContext(Dispatchers.IO) {
                                    // Remove the earlier compressed copy so the new one replaces it.
                                    t.outputUri?.let { out ->
                                        c.actions.deleteOwn(Uri.parse(out))
                                        Uri.parse(out).lastPathSegment?.toLongOrNull()?.let { c.db.media().delete(listOf(it)) }
                                    }
                                    c.db.compression().requeue(t.mediaId)
                                }
                                WorkScheduler.queueCompression(context, onlyIdle)
                            }
                        }
                    } else {
                        null
                    },
                )
            }
        }
    }
}

private val RETRYABLE = setOf(TaskStatus.SKIPPED, TaskStatus.FAILED, TaskStatus.DONE, TaskStatus.ORIGINAL_TRASHED)

@Composable
private fun TaskRow(t: CompressionTaskEntity, status: String, retryLabel: String, onRetry: (() -> Unit)?) {
    Card(Modifier.fillMaxWidth()) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(t.displayName, style = MaterialTheme.typography.bodyLarge)
                Text(status, style = MaterialTheme.typography.bodySmall)
            }
            if (onRetry != null) TextButton(onClick = onRetry) { Text(retryLabel) }
        }
    }
}
