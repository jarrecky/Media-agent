@file:OptIn(ExperimentalMaterial3Api::class)

package com.jarrecky.mediaagent.ui.events

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.jarrecky.mediaagent.MediaAgentApp
import com.jarrecky.mediaagent.data.db.EventEntity
import com.jarrecky.mediaagent.data.db.EventStatus
import com.jarrecky.mediaagent.ui.formatBytes
import com.jarrecky.mediaagent.ui.formatDateRange
import com.jarrecky.mediaagent.ui.theme.Figure
import com.jarrecky.mediaagent.ui.theme.TabHeader
import com.jarrecky.mediaagent.ui.theme.ThumbStrip
import com.jarrecky.mediaagent.work.WorkScheduler
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
fun EventsScreen(onOpenEvent: (Long) -> Unit) {
    val context = LocalContext.current
    val container = remember { MediaAgentApp.container(context) }
    val events by container.db.events().observeAll().collectAsState(initial = emptyList())
    val settings by container.settings.settings.collectAsState(initial = null)
    val scan by container.settings.scanState.collectAsState(initial = null)
    var showDone by rememberSaveable { mutableStateOf(false) }
    val scanState by rememberScanState()
    val snackbar = remember { SnackbarHostState() }

    val toReview = events.filter { it.status == EventStatus.NEEDS_REVIEW || it.status == EventStatus.ANALYZING }
    val done = events.filter { it.status == EventStatus.DONE || it.status == EventStatus.IGNORED }

    // Tell the user when a scan they could see finishes.
    var wasBusy by remember { mutableStateOf(false) }
    LaunchedEffect(scanState.busy) {
        if (wasBusy && !scanState.busy) {
            val waiting = toReview.size
            snackbar.showSnackbar(
                if (waiting == 0) "Scan finished. No events to review." else "Scan finished. $waiting ${if (waiting == 1) "event is" else "events are"} waiting for you.",
            )
        }
        wasBusy = scanState.busy
    }

    Scaffold(
        topBar = {
            TabHeader(
                "Events",
                subtitle = statusLine(
                    home = settings?.homeLabel ?: if (settings?.home != null) "set" else null,
                    backlogCursor = scan?.backlogCursorMs,
                    backlogDone = scan?.backlogDone == true,
                ),
            )
        },
        contentWindowInsets = WindowInsets(0),
        snackbarHost = { SnackbarHost(snackbar) },
        floatingActionButton = {
            val busy = scanState.busy
            ExtendedFloatingActionButton(
                // FABs have no disabled state; while scanning it does nothing and looks muted.
                onClick = { if (!busy) WorkScheduler.scanNow(context) },
                containerColor = if (busy) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.primary,
                contentColor = if (busy) MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f) else MaterialTheme.colorScheme.onPrimary,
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
            contentPadding = PaddingValues(16.dp, 4.dp, 16.dp, 96.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (scanState.busy) {
                item {
                    Column(Modifier.padding(horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(describeScan(scanState), style = MaterialTheme.typography.bodyMedium)
                        val fraction = scanFraction(scanState)
                        if (fraction != null) LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
                        else LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                }
            }
            item {
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    SegmentedButton(
                        selected = !showDone, onClick = { showDone = false },
                        shape = SegmentedButtonDefaults.itemShape(0, 2),
                    ) { Text("To review (${toReview.size})") }
                    SegmentedButton(
                        selected = showDone, onClick = { showDone = true },
                        shape = SegmentedButtonDefaults.itemShape(1, 2),
                    ) { Text("Done (${done.size})") }
                }
            }
            val shown = if (showDone) done else toReview
            if (shown.isEmpty()) {
                item {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 40.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            if (showDone) "Nothing sorted yet" else "No events waiting",
                            style = MaterialTheme.typography.headlineSmall,
                        )
                        Text(
                            if (showDone) "Events you review or leave as they are end up here."
                            else "Trips and days out appear here the day after you get back. Tap Scan now to look through your photos right away.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            items(shown, key = { it.id }) { EventItem(it, onClick = { onOpenEvent(it.id) }) }
        }
    }
}

private fun statusLine(home: String?, backlogCursor: Long?, backlogDone: Boolean): String {
    val month = DateTimeFormatter.ofPattern("MMM yyyy")
    val homePart = if (home != null) "Home is $home." else "Home isn't known yet: it needs photos from 5 days, or set it in Settings."
    val backlog = when {
        backlogDone -> "Whole library scanned."
        backlogCursor != null -> "Older photos checked back to ${Instant.ofEpochMilli(backlogCursor).atZone(ZoneId.systemDefault()).format(month)}."
        else -> "Waiting for the first scan."
    }
    return "$homePart $backlog"
}

@Composable
private fun EventItem(event: EventEntity, onClick: () -> Unit) {
    val context = LocalContext.current
    val dao = remember { MediaAgentApp.container(context).db.media() }
    val uris by produceState(emptyList<String>(), event.id, event.photoCount) { value = dao.photoUrisForEvent(event.id) }
    EventItemContent(event, uris, onClick)
}

/** The event card itself, without data loading (also used by the screenshot check). */
@Composable
internal fun EventItemContent(event: EventEntity, uris: List<String>, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(10.dp)) {
            ThumbStrip(uris)
            Column(Modifier.padding(start = 8.dp, end = 8.dp, top = 12.dp, bottom = 6.dp)) {
                Text(event.title, style = MaterialTheme.typography.headlineMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(
                    formatDateRange(event.startAt, event.endAt),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(28.dp)) {
                    Figure("${event.photoCount}", if (event.photoCount == 1) "photo" else "photos")
                    if (event.videoCount > 0) Figure("${event.videoCount}", if (event.videoCount == 1) "video" else "videos")
                    Figure(formatBytes(event.totalBytes), "in total")
                }
                val status = when (event.status) {
                    EventStatus.ANALYZING -> "Still looking for blurry and duplicate photos…"
                    EventStatus.NEEDS_REVIEW -> if (event.notifiedAt == null && event.fromBacklog) "Found in older photos" else null
                    EventStatus.DONE -> event.albumPath?.let { "Album: $it" } ?: "Sorted"
                    EventStatus.IGNORED -> "Left as it was"
                }
                status?.let {
                    Text(it, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 10.dp))
                }
            }
        }
    }
}
