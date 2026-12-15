@file:OptIn(ExperimentalMaterial3Api::class)

package com.jarrecky.mediaagent.ui.duplicates

import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.jarrecky.mediaagent.MediaAgentApp
import com.jarrecky.mediaagent.data.log.ActionKind
import com.jarrecky.mediaagent.data.log.ActionLog
import com.jarrecky.mediaagent.data.log.ActionPayload
import com.jarrecky.mediaagent.domain.cleanup.DuplicateSet
import com.jarrecky.mediaagent.platform.AdvancedAccess
import com.jarrecky.mediaagent.platform.RecycleBin
import com.jarrecky.mediaagent.ui.formatBytes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Files that are identical byte for byte; extra copies go to the app's recycle bin. */
@Composable
fun DuplicateFilesScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val c = remember { MediaAgentApp.container(context) }
    val scope = rememberCoroutineScope()
    var refresh by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) { if (!AdvancedAccess.hasAllFiles()) refresh++; onPauseOrDispose { } }
    val allFiles = remember(refresh) { AdvancedAccess.hasAllFiles() }
    var sets by remember { mutableStateOf<List<DuplicateSet>?>(null) }
    var status by remember { mutableStateOf("Looking through your files…") }
    var selected by remember { mutableStateOf<Set<String>>(emptySet()) }
    var working by remember { mutableStateOf(false) }
    LaunchedEffect(refresh, allFiles) {
        if (!allFiles) return@LaunchedEffect
        sets = null
        val found = c.duplicateFiles.scan { status = it }
        selected = found.flatMap { s -> s.extra.map { it.path } }.toSet()
        sets = found
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Duplicate files") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") } },
            )
        },
        bottomBar = {
            val chosen = sets.orEmpty().flatMap { it.extra }.filter { it.path in selected }
            if (chosen.isNotEmpty()) {
                Box(Modifier.fillMaxWidth().padding(16.dp)) {
                    Button(enabled = !working, modifier = Modifier.fillMaxWidth(), onClick = {
                        working = true
                        scope.launch {
                            val moved = withContext(Dispatchers.IO) { c.recycleBin.moveIn(chosen.map { c.duplicateFiles.fileOf(it) }) }
                            if (moved.isNotEmpty()) {
                                ActionLog.record(
                                    c.db, ActionKind.MOVED_TO_RECYCLE_BIN, "Moved ${moved.size} duplicate files to the recycle bin",
                                    moved.size, ActionPayload(binned = moved),
                                )
                            }
                            Toast.makeText(context, "Moved ${moved.size} copies to the recycle bin (${RecycleBin.KEEP_DAYS} days, History can put them back).", Toast.LENGTH_LONG).show()
                            working = false
                            refresh++
                        }
                    }) { Text("Remove ${chosen.size} copies (${formatBytes(chosen.sumOf { it.sizeBytes })})") }
                }
            }
        },
    ) { padding ->
        if (!allFiles) {
            Column(Modifier.fillMaxSize().padding(padding).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Comparing all files needs all files access.", style = MaterialTheme.typography.bodyMedium)
                OutlinedButton(onClick = { context.startActivity(AdvancedAccess.allFilesIntent(context)) }) { Text("Allow all files access") }
            }
            return@Scaffold
        }
        val list = sets
        if (list == null) {
            Column(Modifier.fillMaxSize().padding(padding), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                CircularProgressIndicator()
                Text(status, Modifier.padding(top = 12.dp), style = MaterialTheme.typography.bodyMedium)
            }
            return@Scaffold
        }
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                Text(
                    if (list.isEmpty()) "No identical files found (files under 100 KB aren't compared)." else
                        "${list.size} files exist more than once, identical byte for byte. The copy that arrived first is kept; " +
                            "the others are selected. Similar but not identical photos are handled under Clean up → Duplicates.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            items(list, key = { it.keep.path }) { set ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp)) {
                        Text("${set.keep.path.substringAfterLast('/')} · ${formatBytes(set.keep.sizeBytes)} each", style = MaterialTheme.typography.titleSmall)
                        Text("Kept: ${set.keep.path}", style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        set.extra.forEach { copy ->
                            val checked = copy.path in selected
                            Row(
                                Modifier.fillMaxWidth().clickable { selected = if (checked) selected - copy.path else selected + copy.path },
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Checkbox(checked = checked, onCheckedChange = { selected = if (it) selected + copy.path else selected - copy.path })
                                Text(copy.path, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }
    }
}
