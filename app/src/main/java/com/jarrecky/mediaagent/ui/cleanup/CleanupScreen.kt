@file:OptIn(ExperimentalMaterial3Api::class)

package com.jarrecky.mediaagent.ui.cleanup

import android.app.Activity
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.jarrecky.mediaagent.MediaAgentApp
import com.jarrecky.mediaagent.data.db.CompressionTaskEntity
import com.jarrecky.mediaagent.data.db.TaskStatus
import com.jarrecky.mediaagent.ui.formatBytes
import kotlinx.coroutines.launch

/** Compressed copies are ready: move their originals to the trash to actually free the space. */
@Composable
fun CleanupScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val c = remember { MediaAgentApp.container(context) }
    val tasks by c.db.compression().observeAll().collectAsState(initial = emptyList())
    val scope = rememberCoroutineScope()
    var pending by remember { mutableStateOf<List<CompressionTaskEntity>>(emptyList()) }

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val ids = pending.map { it.mediaId }
            scope.launch {
                c.db.compression().markOriginalsTrashed(ids)
                c.db.media().delete(ids)
            }
        }
        pending = emptyList()
    }

    val ready = tasks.filter { it.status == TaskStatus.DONE }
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
                                pending = ready
                                val request = c.actions.trashRequest(ready.map { Uri.parse(it.sourceUri) })
                                launcher.launch(IntentSenderRequest.Builder(request.intentSender).build())
                            },
                        ) { Text("Move ${ready.size} originals to trash") }
                    } else {
                        Text("Nothing to clean up right now.")
                    }
                }
            }
            items(tasks, key = { it.mediaId }) { TaskRow(it) }
        }
    }
}

@Composable
private fun TaskRow(t: CompressionTaskEntity) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp)) {
            Text(t.displayName, style = MaterialTheme.typography.bodyLarge)
            val detail = when (t.status) {
                TaskStatus.QUEUED -> "Waiting for charger · ${t.level.lowercase()} · ${formatBytes(t.originalBytes)}"
                TaskStatus.RUNNING -> "Compressing…"
                TaskStatus.DONE -> "${formatBytes(t.originalBytes)} → ${formatBytes(t.outputBytes ?: 0)}"
                TaskStatus.ORIGINAL_TRASHED -> "Done · saved ${formatBytes(t.originalBytes - (t.outputBytes ?: 0))}"
                TaskStatus.SKIPPED -> "Kept original: it was already compact"
                TaskStatus.FAILED -> "Failed: ${t.error ?: "unknown error"}"
            }
            Text(detail, style = MaterialTheme.typography.bodySmall)
        }
    }
}
