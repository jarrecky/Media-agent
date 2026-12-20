@file:OptIn(ExperimentalMaterial3Api::class)

package com.jarrecky.mediaagent.ui.oldvideos

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RestoreFromTrash
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.jarrecky.mediaagent.AppContainer
import com.jarrecky.mediaagent.MediaAgentApp
import com.jarrecky.mediaagent.data.db.CompressionTaskEntity
import com.jarrecky.mediaagent.data.db.TaskStatus
import com.jarrecky.mediaagent.domain.compression.CompressionLevel
import com.jarrecky.mediaagent.ui.formatBytes
import com.jarrecky.mediaagent.ui.launchConsent
import com.jarrecky.mediaagent.work.WorkScheduler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import com.jarrecky.mediaagent.data.log.ActionKind
import com.jarrecky.mediaagent.data.log.ActionLog
import com.jarrecky.mediaagent.data.log.ActionPayload
import kotlinx.coroutines.withContext
import java.time.LocalDate

/** What to do with one automatically compressed old video. */
enum class OldVideoChoice(val label: String) {
    ACCEPT("Keep compressed"),
    RECOMPRESS_LIGHT("Compress again: Light"),
    RECOMPRESS_MEDIUM("Compress again: Medium"),
    RECOMPRESS_HIGH("Compress again: High"),
    KEEP_ORIGINAL("Undo, keep original"),
    DELETE("Delete video completely"),
    ;

    val level: CompressionLevel?
        get() = when (this) {
            RECOMPRESS_LIGHT -> CompressionLevel.LIGHT
            RECOMPRESS_MEDIUM -> CompressionLevel.MEDIUM
            RECOMPRESS_HIGH -> CompressionLevel.HIGH
            else -> null
        }
}

/** Old videos the rule compressed automatically, for the user to check and confirm. */
@Composable
fun OldVideosScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val c = remember { MediaAgentApp.container(context) }
    val scope = rememberCoroutineScope()
    val tasks by c.db.compression().observeOldVideos().collectAsState(initial = emptyList())
    val choices = remember { mutableStateMapOf<Long, OldVideoChoice>() }
    var applying by remember { mutableStateOf(false) }
    var pendingTrash by remember { mutableStateOf<List<Pair<CompressionTaskEntity, OldVideoChoice>>>(emptyList()) }

    val toReview = tasks.filter { it.status == TaskStatus.DONE }
    val inProgress = tasks.count { it.status == TaskStatus.QUEUED || it.status == TaskStatus.RUNNING }
    fun choiceOf(t: CompressionTaskEntity) = choices[t.mediaId] ?: OldVideoChoice.ACCEPT

    val trashLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        val batch = pendingTrash
        pendingTrash = emptyList()
        scope.launch {
            if (result.resultCode == Activity.RESULT_OK) finishTrashed(c, batch)
            batch.forEach { choices.remove(it.first.mediaId) }
            applying = false
            Toast.makeText(
                context,
                if (result.resultCode == Activity.RESULT_OK) "Done." else "Originals were not moved to the trash; those videos stay in the list.",
                Toast.LENGTH_LONG,
            ).show()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Old videos") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") } },
            )
        },
        bottomBar = {
            if (toReview.isNotEmpty()) {
                Box(Modifier.fillMaxWidth().padding(16.dp)) {
                    Button(
                        enabled = !applying,
                        modifier = Modifier.fillMaxWidth(),
                        onClick = {
                            applying = true
                            scope.launch {
                                val plan = toReview.map { it to choiceOf(it) }
                                // Undo and "compress again" need no confirmation.
                                applyWithoutConsent(c, plan)
                                plan.filter { it.second.level != null || it.second == OldVideoChoice.KEEP_ORIGINAL }.forEach { choices.remove(it.first.mediaId) }
                                if (plan.any { it.second.level != null }) {
                                    WorkScheduler.queueCompression(context, c.settings.current().compressOnlyWhenIdle)
                                }
                                // Keeping the compressed copy or deleting the video moves originals to the trash.
                                val trash = plan.filter { it.second == OldVideoChoice.ACCEPT || it.second == OldVideoChoice.DELETE }
                                if (trash.isEmpty()) {
                                    applying = false
                                } else {
                                    pendingTrash = trash
                                    launchConsent(context, trashLauncher, onFailed = { applying = false }) {
                                        c.actions.trashRequest(trash.map { Uri.parse(it.first.sourceUri) })
                                    }
                                }
                            }
                        },
                    ) {
                        if (applying) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                        else Text(applyLabel(toReview.map(::choiceOf)))
                    }
                }
            }
        },
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        when {
                            toReview.isNotEmpty() ->
                                "These old videos were compressed automatically. Play a few to check the quality, " +
                                    "change what you don't like, then apply. Originals go to the trash, where they " +
                                    "stay restorable for 30 days."
                            inProgress > 0 -> "Nothing to check right now."
                            else -> "Nothing to check right now. Turn on \"Compress old videos automatically\" in Settings to use this."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    if (inProgress > 0) {
                        Text(
                            "$inProgress more ${if (inProgress == 1) "video is" else "videos are"} waiting to be compressed while the phone charges.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
            items(toReview, key = { it.mediaId }) { t ->
                OldVideoRow(t, choiceOf(t), onChoice = { choices[t.mediaId] = it })
            }
        }
    }
}

private fun applyLabel(choices: List<OldVideoChoice>): String {
    val keep = choices.count { it == OldVideoChoice.ACCEPT }
    val deleted = choices.count { it == OldVideoChoice.DELETE }
    val other = choices.size - keep - deleted
    if (deleted == 0 && other == 0) return "Keep all $keep compressed"
    val parts = buildList {
        if (keep > 0) add("$keep kept compressed")
        if (deleted > 0) add("$deleted deleted")
        if (other > 0) add("$other changed")
    }
    return "Apply: " + parts.joinToString(", ")
}

@Composable
private fun OldVideoRow(t: CompressionTaskEntity, choice: OldVideoChoice, onChoice: (OldVideoChoice) -> Unit) {
    val context = LocalContext.current
    var open by remember { mutableStateOf(false) }
    // What to go back to when "delete" is tapped again.
    var beforeDelete by remember { mutableStateOf(OldVideoChoice.ACCEPT) }
    val deleting = choice == OldVideoChoice.DELETE
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(8.dp)) {
            Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                val preview = t.outputUri ?: t.sourceUri
                Box(Modifier.size(80.dp).clip(RoundedCornerShape(6.dp)).clickable { play(context, preview) }) {
                    AsyncImage(model = preview, contentDescription = t.displayName, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                    Icon(
                        Icons.Filled.PlayArrow, contentDescription = "Play the compressed copy", tint = Color.White,
                        modifier = Modifier.align(Alignment.Center).background(Color(0x88000000), CircleShape).padding(4.dp),
                    )
                    if (deleting) Box(Modifier.fillMaxSize().background(Color(0x99B00020)))
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(t.displayName, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        "${formatBytes(t.originalBytes)} → ${formatBytes(t.outputBytes ?: 0)} · ${t.level.lowercase().replaceFirstChar { it.uppercase() }}",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    if (deleting) {
                        Text(
                            "Will be deleted completely: the original and the compressed copy (the original stays in the trash for 30 days)",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    TextButton(onClick = { play(context, t.sourceUri) }, contentPadding = PaddingValues(0.dp)) { Text("Play original") }
                }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.End) {
                if (!deleting) {
                    Box {
                        OutlinedButton(onClick = { open = true }) { Text(choice.label) }
                        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                            OldVideoChoice.entries
                                .filter { it != OldVideoChoice.DELETE } // has its own button
                                .filter { it.level == null || it.level!!.name != t.level } // "again" only at a different level
                                .forEach { option ->
                                    DropdownMenuItem(text = { Text(option.label) }, onClick = { open = false; onChoice(option) })
                                }
                        }
                    }
                }
                TextButton(
                    onClick = {
                        if (deleting) {
                            onChoice(beforeDelete)
                        } else {
                            beforeDelete = choice
                            onChoice(OldVideoChoice.DELETE)
                        }
                    },
                    colors = ButtonDefaults.textButtonColors(
                        contentColor = if (deleting) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                    ),
                ) {
                    Icon(if (deleting) Icons.Filled.RestoreFromTrash else Icons.Filled.Delete, contentDescription = null)
                    Text(if (deleting) " Don't delete" else " Delete")
                }
            }
        }
    }
}

private fun play(context: Context, uri: String) {
    try {
        context.startActivity(
            Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(uri), "video/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
        )
    } catch (e: ActivityNotFoundException) {
        Toast.makeText(context, "No app to play videos was found.", Toast.LENGTH_SHORT).show()
    }
}

/** Undo and "compress again": delete the compressed copy, then mark or requeue the task. */
private suspend fun applyWithoutConsent(c: AppContainer, plan: List<Pair<CompressionTaskEntity, OldVideoChoice>>) = withContext(Dispatchers.IO) {
    val now = System.currentTimeMillis()
    val today = LocalDate.now().toEpochDay()
    for ((t, choice) in plan) {
        if (choice != OldVideoChoice.KEEP_ORIGINAL && choice.level == null) continue
        deleteCopy(c, t)
        val level = choice.level
        if (level == null) {
            c.db.compression().setStatus(listOf(t.mediaId), TaskStatus.REVERTED, now)
        } else {
            c.db.compression().requeueAtLevel(t.mediaId, level.name, today, now)
        }
    }
}

/** After the user confirmed moving the originals to the trash. */
private suspend fun finishTrashed(c: AppContainer, batch: List<Pair<CompressionTaskEntity, OldVideoChoice>>) = withContext(Dispatchers.IO) {
    val now = System.currentTimeMillis()
    val accepted = batch.filter { it.second == OldVideoChoice.ACCEPT }.map { it.first.mediaId }
    val deleted = batch.filter { it.second == OldVideoChoice.DELETE }
    deleted.forEach { deleteCopy(c, it.first) }
    val acceptedTasks = batch.filter { it.second == OldVideoChoice.ACCEPT }.map { it.first }
    if (acceptedTasks.isNotEmpty()) {
        ActionLog.record(
            c.db, ActionKind.ORIGINALS_TRASHED_AFTER_COMPRESSION, "Kept ${acceptedTasks.size} old videos compressed, originals to the trash",
            acceptedTasks.size,
            ActionPayload(uris = acceptedTasks.map { it.sourceUri }, copies = acceptedTasks.mapNotNull { it.outputUri }, taskIds = acceptedTasks.map { it.mediaId }),
        )
    }
    if (deleted.isNotEmpty()) {
        ActionLog.record(
            c.db, ActionKind.DELETED_COMPLETELY, "Deleted ${deleted.size} old videos completely",
            deleted.size,
            ActionPayload(uris = deleted.map { it.first.sourceUri }, taskIds = deleted.map { it.first.mediaId }),
        )
    }
    if (accepted.isNotEmpty()) c.db.compression().setStatus(accepted, TaskStatus.ORIGINAL_TRASHED, now)
    if (deleted.isNotEmpty()) c.db.compression().setStatus(deleted.map { it.first.mediaId }, TaskStatus.DELETED, now)
    c.db.media().delete(batch.map { it.first.mediaId })
}

/** The compressed copy belongs to this app, so it can be deleted without asking. */
private suspend fun deleteCopy(c: AppContainer, t: CompressionTaskEntity) {
    val out = t.outputUri ?: return
    c.actions.deleteOwn(Uri.parse(out))
    Uri.parse(out).lastPathSegment?.toLongOrNull()?.let { c.db.media().delete(listOf(it)) }
}
