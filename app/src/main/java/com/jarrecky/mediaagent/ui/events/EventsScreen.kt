@file:OptIn(ExperimentalMaterial3Api::class)

package com.jarrecky.mediaagent.ui.events

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.jarrecky.mediaagent.MediaAgentApp
import com.jarrecky.mediaagent.data.db.CompressionTaskEntity
import com.jarrecky.mediaagent.domain.cleanup.CleanupRule
import com.jarrecky.mediaagent.data.db.EventEntity
import com.jarrecky.mediaagent.data.db.EventStatus
import com.jarrecky.mediaagent.data.db.TaskStatus
import com.jarrecky.mediaagent.ui.cleanup.rememberCompressionWork
import com.jarrecky.mediaagent.ui.cleanup.rememberPowerState
import com.jarrecky.mediaagent.ui.formatBytes
import com.jarrecky.mediaagent.ui.formatDateRange
import com.jarrecky.mediaagent.work.WorkScheduler
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
fun EventsScreen(
    onOpenEvent: (Long) -> Unit,
    onOpenSettings: () -> Unit,
    onOpenCleanup: () -> Unit,
    onOpenOldVideos: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenStorage: () -> Unit,
    onOpenCleanupRule: (CleanupRule) -> Unit,
) {
    val context = LocalContext.current
    val container = remember { MediaAgentApp.container(context) }
    val events by container.db.events().observeAll().collectAsState(initial = emptyList())
    val tasks by container.db.compression().observeAll().collectAsState(initial = emptyList())
    val settings by container.settings.settings.collectAsState(initial = null)
    val scan by container.settings.scanState.collectAsState(initial = null)
    var showDone by rememberSaveable { mutableStateOf(false) }
    val scanState by rememberScanState()
    val snackbar = remember { SnackbarHostState() }

    val toReview = events.filter { it.status == EventStatus.NEEDS_REVIEW || it.status == EventStatus.ANALYZING }
    val done = events.filter { it.status == EventStatus.DONE || it.status == EventStatus.IGNORED }
    val cleanupCount = tasks.count { it.status == TaskStatus.DONE }
    val queuedCount = tasks.count {
        (it.status == TaskStatus.QUEUED || it.status == TaskStatus.RUNNING) && it.source == CompressionTaskEntity.SOURCE_EVENT
    }
    val oldToCheck = tasks.count { it.source == CompressionTaskEntity.SOURCE_AGE_RULE && it.status == TaskStatus.DONE }

    // Library-wide cleanup suggestions, recounted after each scan.
    var cleanupCounts by remember { mutableStateOf<Map<CleanupRule, Pair<Int, Long>>>(emptyMap()) }
    LaunchedEffect(scanState.busy) {
        if (!scanState.busy) cleanupCounts = CleanupRule.entries.associateWith { container.cleanup.suggested(it) }.filterValues { it.first > 0 }
    }

    // Tell the user when a scan they could see finishes.
    var wasBusy by remember { mutableStateOf(false) }
    LaunchedEffect(scanState.busy) {
        if (wasBusy && !scanState.busy) {
            val waiting = toReview.size
            snackbar.showSnackbar(
                if (waiting == 0) "Scan finished. No events to review." else "Scan finished · $waiting ${if (waiting == 1) "event" else "events"} to review",
            )
        }
        wasBusy = scanState.busy
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Events") },
                actions = {
                    IconButton(onClick = onOpenCleanup) {
                        BadgedBox(badge = { if (cleanupCount > 0) Badge { Text("$cleanupCount") } }) {
                            Icon(Icons.Filled.CleaningServices, contentDescription = "Compressed videos")
                        }
                    }
                    IconButton(onClick = onOpenStorage) { Icon(Icons.Filled.Storage, contentDescription = "Storage") }
                    IconButton(onClick = onOpenHistory) { Icon(Icons.Filled.History, contentDescription = "History") }
                    IconButton(onClick = onOpenSettings) { Icon(Icons.Filled.Settings, contentDescription = "Settings") }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
        floatingActionButton = {
            val busy = scanState.busy
            ExtendedFloatingActionButton(
                // FABs have no disabled state; while scanning it does nothing and looks muted.
                onClick = { if (!busy) WorkScheduler.scanNow(context) },
                containerColor = if (busy) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.primaryContainer,
                contentColor = if (busy) MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f) else MaterialTheme.colorScheme.onPrimaryContainer,
                icon = {
                    if (busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    else Icon(Icons.Filled.Refresh, contentDescription = null)
                },
                text = { Text(if (busy) "Scanning…" else "Scan now") },
                modifier = Modifier.semantics { if (busy) disabled() },
            )
        },
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 96.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (scanState.busy) {
                item {
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(describeScan(scanState), style = MaterialTheme.typography.bodyLarge)
                            val fraction = scanFraction(scanState)
                            if (fraction != null) {
                                LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
                            } else {
                                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                            }
                        }
                    }
                }
            }
            item {
                StatusLine(
                    home = settings?.homeLabel ?: if (settings?.home != null) "set" else null,
                    backlogCursor = scan?.backlogCursorMs,
                    backlogDone = scan?.backlogDone == true,
                    queuedVideos = queuedCount,
                    onOpenCleanup = onOpenCleanup,
                )
            }
            if (cleanupCounts.isNotEmpty()) {
                item {
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("Clean up", style = MaterialTheme.typography.titleMedium)
                            cleanupCounts.forEach { (rule, value) ->
                                val (count, bytes) = value
                                Row(Modifier.fillMaxWidth().clickable { onOpenCleanupRule(rule) }.padding(vertical = 6.dp)) {
                                    Text("${rule.title}: $count", Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                                    Text(formatBytes(bytes), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
                                }
                            }
                        }
                    }
                }
            }
            if (oldToCheck > 0) {
                item {
                    Card(Modifier.fillMaxWidth().clickable(onClick = onOpenOldVideos)) {
                        Column(Modifier.padding(16.dp)) {
                            Text("I reduced the size of $oldToCheck old ${if (oldToCheck == 1) "video" else "videos"}", style = MaterialTheme.typography.titleMedium)
                            Text("Tap to check them: keep, undo, delete or pick another level.", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = !showDone, onClick = { showDone = false }, label = { Text("To review (${toReview.size})") })
                    FilterChip(selected = showDone, onClick = { showDone = true }, label = { Text("Done (${done.size})") })
                }
            }
            val shown = if (showDone) done else toReview
            if (shown.isEmpty()) {
                item {
                    Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                        Text(
                            if (showDone) "Nothing here yet." else "No events waiting. New trips appear here the day after you get back.",
                            textAlign = TextAlign.Center,
                            style = MaterialTheme.typography.bodyLarge,
                        )
                    }
                }
            }
            items(shown, key = { it.id }) { EventCard(it, onClick = { onOpenEvent(it.id) }) }
        }
    }
}

@Composable
private fun StatusLine(home: String?, backlogCursor: Long?, backlogDone: Boolean, queuedVideos: Int, onOpenCleanup: () -> Unit) {
    val month = DateTimeFormatter.ofPattern("MMM yyyy")
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Icon(Icons.Filled.Place, contentDescription = null, modifier = Modifier.padding(end = 2.dp))
            Text(
                if (home != null) "Home: $home" else "Home not detected yet (needs photos from at least 5 days, or set it in Settings)",
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        val backlog = when {
            backlogDone -> "Whole library scanned."
            backlogCursor != null -> "Older photos scanned back to ${Instant.ofEpochMilli(backlogCursor).atZone(ZoneId.systemDefault()).format(month)}."
            else -> "Waiting for the first scan."
        }
        Text(backlog, style = MaterialTheme.typography.bodySmall)
        if (queuedVideos > 0) {
            val power by rememberPowerState()
            val work by rememberCompressionWork()
            AssistChip(
                onClick = onOpenCleanup,
                label = {
                    Text(
                        when {
                            work.running -> "Compressing videos (${work.percent}%) · $queuedVideos left"
                            power.charging -> "$queuedVideos videos queued · charging"
                            else -> "$queuedVideos videos will be compressed while charging"
                        },
                    )
                },
            )
        }
    }
}

@Composable
private fun EventCard(event: EventEntity, onClick: () -> Unit) {
    Card(Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(event.title, style = MaterialTheme.typography.titleMedium)
            Text(formatDateRange(event.startAt, event.endAt), style = MaterialTheme.typography.bodyMedium)
            Text(
                "${event.photoCount} photos · ${event.videoCount} videos · ${formatBytes(event.totalBytes)}",
                style = MaterialTheme.typography.bodySmall,
            )
            val status = when (event.status) {
                EventStatus.ANALYZING -> "Analysing photos…"
                EventStatus.NEEDS_REVIEW -> if (event.notifiedAt == null && event.fromBacklog) "Found in older photos" else null
                EventStatus.DONE -> event.albumPath?.let { "Album: $it" } ?: "Done"
                EventStatus.IGNORED -> "Left as is"
            }
            status?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary) }
        }
    }
}
