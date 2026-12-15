@file:OptIn(ExperimentalMaterial3Api::class)

package com.jarrecky.mediaagent.ui.leftovers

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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.jarrecky.mediaagent.MediaAgentApp
import com.jarrecky.mediaagent.data.log.ActionKind
import com.jarrecky.mediaagent.data.log.ActionLog
import com.jarrecky.mediaagent.data.log.ActionPayload
import com.jarrecky.mediaagent.platform.AdvancedAccess
import com.jarrecky.mediaagent.platform.LeftoverScanner
import com.jarrecky.mediaagent.platform.RecycleBin
import com.jarrecky.mediaagent.ui.formatBytes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Folders left behind by uninstalled apps; removed ones go to the app's recycle bin. */
@Composable
fun LeftoversScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val c = remember { MediaAgentApp.container(context) }
    val scope = rememberCoroutineScope()
    var refresh by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) { refresh++; onPauseOrDispose { } }
    val allFiles = remember(refresh) { AdvancedAccess.hasAllFiles() }
    var found by remember { mutableStateOf<List<LeftoverScanner.Found>?>(null) }
    var selected by remember { mutableStateOf<Set<String>>(emptySet()) }
    var working by remember { mutableStateOf(false) }
    LaunchedEffect(refresh, allFiles) {
        val list = c.leftovers.scan()
        // Folders named after the uninstalled app are pre-selected; known-folder guesses are not.
        selected = list.filter { it.leftover.certain }.map { it.leftover.path }.toSet()
        found = list
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Leftovers of removed apps") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") } },
            )
        },
        bottomBar = {
            val list = found.orEmpty()
            val chosen = list.filter { it.leftover.path in selected }
            if (chosen.isNotEmpty()) {
                Box(Modifier.fillMaxWidth().padding(16.dp)) {
                    Button(enabled = !working, modifier = Modifier.fillMaxWidth(), onClick = {
                        working = true
                        scope.launch {
                            val moved = withContext(Dispatchers.IO) { c.recycleBin.moveIn(chosen.map { c.leftovers.fileOf(it.leftover) }) }
                            if (moved.isNotEmpty()) {
                                ActionLog.record(
                                    c.db, ActionKind.MOVED_TO_RECYCLE_BIN, "Moved ${moved.size} leftover folders of removed apps to the recycle bin",
                                    moved.size, ActionPayload(binned = moved),
                                )
                            }
                            Toast.makeText(context, "Moved ${moved.size} folders to the recycle bin (${RecycleBin.KEEP_DAYS} days, History can put them back).", Toast.LENGTH_LONG).show()
                            working = false
                            refresh++
                        }
                    }) { Text("Remove ${chosen.size} (${formatBytes(chosen.sumOf { it.sizeBytes })})") }
                }
            }
        },
    ) { padding ->
        if (!allFiles) {
            Column(Modifier.fillMaxSize().padding(padding).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Finding leftovers needs all files access: they're outside the photo and video folders.", style = MaterialTheme.typography.bodyMedium)
                OutlinedButton(onClick = { context.startActivity(AdvancedAccess.allFilesIntent(context)) }) { Text("Allow all files access") }
            }
            return@Scaffold
        }
        val list = found
        if (list == null) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            return@Scaffold
        }
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            item {
                Text(
                    if (list.isEmpty()) "No leftovers found." else
                        "Folders of apps that are no longer installed. Those named after an app are selected; the others are " +
                            "known folders of an app you removed and may hold files you saved, so check them first. " +
                            "Android hides apps' private folders (Android/data) from other apps, so those can't be checked.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            items(list, key = { it.leftover.path }) { f ->
                val checked = f.leftover.path in selected
                Row(
                    Modifier.fillMaxWidth().clickable { selected = if (checked) selected - f.leftover.path else selected + f.leftover.path },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked = checked, onCheckedChange = { selected = if (it) selected + f.leftover.path else selected - f.leftover.path })
                    Column(Modifier.weight(1f)) {
                        Text(f.leftover.path, style = MaterialTheme.typography.bodyMedium)
                        Text(
                            (if (f.leftover.certain) "from " else "probably from ") + "${f.leftover.packageName}, not installed",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    Text(formatBytes(f.sizeBytes), style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}
