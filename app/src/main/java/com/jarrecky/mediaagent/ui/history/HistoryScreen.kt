@file:OptIn(ExperimentalMaterial3Api::class)

package com.jarrecky.mediaagent.ui.history

import android.app.Activity
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import com.jarrecky.mediaagent.data.db.ActionLogEntity
import com.jarrecky.mediaagent.data.log.ActionLog
import com.jarrecky.mediaagent.platform.UndoManager
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Everything the app changed in the user's files, newest first, with "Undo". */
@Composable
fun HistoryScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val c = remember { MediaAgentApp.container(context) }
    val undo = remember { UndoManager(c) }
    val scope = rememberCoroutineScope()
    val entries by c.db.actionLog().observeRecent().collectAsState(initial = emptyList())
    var undoing by remember { mutableStateOf<ActionLogEntity?>(null) }

    fun finish(entry: ActionLogEntity) = scope.launch {
        val message = runCatching { undo.finish(entry) }.getOrElse { "Couldn't undo: ${it.message}" }
        undoing = null
        Toast.makeText(context, message, Toast.LENGTH_LONG).show()
    }

    val consentLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        val entry = undoing ?: return@rememberLauncherForActivityResult
        if (result.resultCode == Activity.RESULT_OK) finish(entry) else undoing = null
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("History") },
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
                Text(
                    if (entries.isEmpty()) "Nothing changed yet. Everything the app moves, trashes or replaces will be listed here."
                    else "What the app changed in your photos and videos. Files in the trash can be restored for 30 days.",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            items(entries, key = { it.id }) { entry ->
                val canUndo = ActionLog.canUndo(entry, System.currentTimeMillis())
                Card(Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(entry.title, style = MaterialTheme.typography.bodyLarge)
                            Text(
                                formatTime(entry.at) + when {
                                    entry.undoneAt != null -> " · undone"
                                    !canUndo -> " · can't be undone anymore"
                                    else -> ""
                                },
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        if (canUndo) {
                            OutlinedButton(
                                enabled = undoing == null,
                                onClick = {
                                    undoing = entry
                                    val consent = runCatching { undo.consentFor(entry) }.getOrElse {
                                        undoing = null
                                        Toast.makeText(context, "These files are no longer available to restore.", Toast.LENGTH_LONG).show()
                                        return@OutlinedButton
                                    }
                                    if (consent == null) finish(entry)
                                    else runCatching { consentLauncher.launch(IntentSenderRequest.Builder(consent.intentSender).build()) }.onFailure {
                                        undoing = null
                                        Toast.makeText(context, "Android didn't accept the request (${it.message}).", Toast.LENGTH_LONG).show()
                                    }
                                },
                            ) { Text("Undo") }
                        }
                    }
                }
            }
        }
    }
}

private val timeFormat = DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm")

private fun formatTime(ms: Long) = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(timeFormat)
