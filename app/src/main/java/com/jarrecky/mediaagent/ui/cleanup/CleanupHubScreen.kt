package com.jarrecky.mediaagent.ui.cleanup

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.size
import com.jarrecky.mediaagent.MediaAgentApp
import com.jarrecky.mediaagent.data.db.CompressionTaskEntity
import com.jarrecky.mediaagent.data.db.TaskStatus
import com.jarrecky.mediaagent.domain.cleanup.CleanupRule
import com.jarrecky.mediaagent.ui.events.rememberScanState
import com.jarrecky.mediaagent.ui.formatBytes
import com.jarrecky.mediaagent.ui.theme.RowFigure
import com.jarrecky.mediaagent.ui.theme.SectionHeading
import com.jarrecky.mediaagent.ui.theme.Sheet
import com.jarrecky.mediaagent.ui.theme.SheetRow
import com.jarrecky.mediaagent.ui.theme.TabHeader

/**
 * The "Clean up" tab: everything that frees space in the photo library, in one place, instead of
 * cards and icons scattered over the events list. Sizes lead each row so the biggest win is obvious.
 */
@Composable
fun CleanupHubScreen(
    onOpenCleanupRule: (CleanupRule) -> Unit,
    onOpenOldVideos: () -> Unit,
    onOpenCompressed: () -> Unit,
    onOpenHistory: () -> Unit,
) {
    val context = LocalContext.current
    val c = remember { MediaAgentApp.container(context) }
    val tasks by c.db.compression().observeAll().collectAsState(initial = emptyList())
    val scanState by rememberScanState()

    // Library-wide suggestions, recounted after each scan.
    var counts by remember { mutableStateOf<Map<CleanupRule, Pair<Int, Long>>?>(null) }
    LaunchedEffect(scanState.busy) {
        if (!scanState.busy) counts = CleanupRule.entries.associateWith { c.cleanup.suggested(it) }.filterValues { it.first > 0 }
    }

    val compressedDone = tasks.count { it.status == TaskStatus.DONE && it.source == CompressionTaskEntity.SOURCE_EVENT }
    val oldToCheck = tasks.count { it.source == CompressionTaskEntity.SOURCE_AGE_RULE && it.status == TaskStatus.DONE }
    val queued = tasks.count { it.status == TaskStatus.QUEUED || it.status == TaskStatus.RUNNING }
    val total = counts?.values?.sumOf { it.second } ?: 0L

    Scaffold(
        topBar = {
            TabHeader(
                "Clean up",
                subtitle = when {
                    counts == null -> "Counting what can go…"
                    total > 0 -> "About ${formatBytes(total)} can be freed in your photos."
                    else -> "Nothing to clean up in your photos right now."
                },
            )
        },
        contentWindowInsets = WindowInsets(0),
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp, 0.dp, 16.dp, 32.dp),
        ) {
            val found = counts
            item { SectionHeading("Suggestions", subtitle = "Each one opens a sheet of photos to check before anything is removed.") }
            item {
                when {
                    found == null -> CircularProgressIndicator(Modifier.padding(16.dp).size(24.dp), strokeWidth = 2.dp)
                    found.isEmpty() -> Text(
                        "No blurry shots, duplicates, old screenshots or oversized photos found.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 8.dp),
                    )
                    else -> Sheet {
                        val entries = found.entries.sortedByDescending { it.value.second }
                        entries.forEachIndexed { i, (rule, value) ->
                            SheetRow(
                                rule.title,
                                description = "${value.first} ${if (value.first == 1) "file" else "files"}",
                                divider = i < entries.lastIndex,
                                onClick = { onOpenCleanupRule(rule) },
                            ) { RowFigure(formatBytes(value.second)) }
                        }
                    }
                }
            }

            item { SectionHeading("Videos") }
            item {
                Sheet {
                    if (queued > 0) {
                        val power by rememberPowerState()
                        val work by rememberCompressionWork()
                        Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                when {
                                    work.running -> "Compressing: $queued left"
                                    power.charging -> "$queued ${if (queued == 1) "video" else "videos"} queued, starting while charging"
                                    else -> "$queued ${if (queued == 1) "video waits" else "videos wait"} for the phone to charge"
                                },
                                style = MaterialTheme.typography.titleSmall,
                            )
                            if (work.running) LinearProgressIndicator(progress = { work.percent / 100f }, modifier = Modifier.fillMaxWidth())
                        }
                    }
                    if (oldToCheck > 0) {
                        SheetRow(
                            "Old videos made smaller",
                            description = "Check them: keep, undo, delete or pick another level.",
                            onClick = onOpenOldVideos,
                        ) { RowFigure("$oldToCheck") }
                    }
                    SheetRow(
                        "Compressed videos",
                        description = "Originals waiting for you to compare and delete.",
                        divider = false,
                        onClick = onOpenCompressed,
                    ) { if (compressedDone > 0) RowFigure("$compressedDone") }
                }
            }

            item { SectionHeading("History") }
            item {
                Sheet {
                    SheetRow(
                        "Everything the app changed",
                        description = "Restore removed files or undo compression.",
                        divider = false,
                        onClick = onOpenHistory,
                    )
                }
            }
        }
    }
}
