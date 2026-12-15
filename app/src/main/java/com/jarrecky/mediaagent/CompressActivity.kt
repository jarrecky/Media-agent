package com.jarrecky.mediaagent

import android.content.ContentUris
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import com.jarrecky.mediaagent.data.db.CompressionTaskEntity
import com.jarrecky.mediaagent.data.db.MediaEntity
import com.jarrecky.mediaagent.data.db.TaskStatus
import com.jarrecky.mediaagent.data.log.ActionKind
import com.jarrecky.mediaagent.data.log.ActionLog
import com.jarrecky.mediaagent.data.log.ActionPayload
import com.jarrecky.mediaagent.data.log.BACKUP_DAYS
import com.jarrecky.mediaagent.data.log.Replaced
import com.jarrecky.mediaagent.domain.compression.CompressionLevel
import com.jarrecky.mediaagent.domain.compression.PhotoLevel
import com.jarrecky.mediaagent.platform.InPlaceEditor
import com.jarrecky.mediaagent.platform.PhotoRecompressor
import com.jarrecky.mediaagent.ui.formatBytes
import com.jarrecky.mediaagent.ui.theme.MediaAgentTheme
import com.jarrecky.mediaagent.work.WorkScheduler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * "Share → Compress (Media Agent)": compresses the photos and videos the user picked in a
 * gallery. Photos are recompressed in place right away (backup, checks, undo in History);
 * videos join the compression queue and are compressed while the phone charges.
 */
class CompressActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val uris = sharedUris(intent)
        setContent { MediaAgentTheme { CompressDialog(uris) } }
    }

    @Composable
    private fun CompressDialog(uris: List<Uri>) {
        val c = remember { MediaAgentApp.container(this) }
        val scope = rememberCoroutineScope()
        var items by remember { mutableStateOf<List<MediaEntity>?>(null) }
        LaunchedEffect(Unit) {
            items = withContext(Dispatchers.IO) {
                uris.mapNotNull(::mediaIdOf).distinct().mapNotNull { id ->
                    c.db.media().get(id) ?: c.scanner.single(id)?.also { c.db.media().insertIgnore(listOf(it)) }
                }
            }
        }
        var photoLevel by remember { mutableStateOf(PhotoLevel.MEDIUM) }
        var videoLevel by remember { mutableStateOf(CompressionLevel.MEDIUM) }
        var working by remember { mutableStateOf(false) }

        val list = items.orEmpty()
        val photos = list.filter { !it.isVideo && it.mimeType == "image/jpeg" }
        val videos = list.filter { it.isVideo }
        val skipped = list.size - photos.size - videos.size

        fun finishWith(message: String) {
            Toast.makeText(this, message, Toast.LENGTH_LONG).show()
            finish()
        }

        suspend fun queueVideos(): Int {
            if (videos.isEmpty()) return 0
            val now = System.currentTimeMillis()
            c.db.compression().upsert(
                videos.map {
                    CompressionTaskEntity(
                        mediaId = it.id, eventId = it.eventId ?: CompressionTaskEntity.NO_EVENT, sourceUri = it.uri,
                        displayName = it.displayName, level = videoLevel.name, status = TaskStatus.QUEUED,
                        originalBytes = it.sizeBytes, updatedAt = now,
                    )
                },
            )
            WorkScheduler.queueCompression(this, c.settings.current().compressOnlyWhenIdle)
            return videos.size
        }

        val writeLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
            if (result.resultCode != RESULT_OK) {
                working = false
                return@rememberLauncherForActivityResult
            }
            scope.launch {
                val recompressor = PhotoRecompressor(cacheDir)
                val done = mutableListOf<Replaced>()
                var saved = 0L
                withContext(Dispatchers.IO) {
                    for (p in photos) {
                        val outcome = c.inPlace.edit(Uri.parse(p.uri), p.id, allowResize = true) { recompressor.recompress(it, photoLevel) }
                        if (outcome is InPlaceEditor.Outcome.Done) {
                            done += Replaced(p.id, p.uri, outcome.backup.absolutePath)
                            saved += p.sizeBytes - outcome.newSize
                            c.db.media().setSize(p.id, outcome.newSize)
                            c.db.media().setSlimmed(p.id, true)
                        }
                    }
                    if (done.isNotEmpty()) {
                        ActionLog.record(c.db, ActionKind.REPLACED_IN_PLACE, "Compressed ${done.size} chosen photos, saved ${formatBytes(saved)}", done.size, ActionPayload(replaced = done))
                    }
                }
                val queued = queueVideos()
                finishWith(
                    buildString {
                        append("Compressed ${done.size} photos, saved ${formatBytes(saved)} (undo in History for $BACKUP_DAYS days).")
                        if (photos.size > done.size) append(" ${photos.size - done.size} wouldn't get smaller and were left as they are.")
                        if (queued > 0) append(" $queued videos will be compressed while the phone charges.")
                    },
                )
            }
        }

        AlertDialog(
            onDismissRequest = { finish() },
            title = { Text("Compress") },
            text = {
                when {
                    items == null -> CircularProgressIndicator()
                    photos.isEmpty() && videos.isEmpty() -> Text(
                        "Nothing here can be compressed. Photos must be JPEG files on the phone (not in the cloud); videos must be on the phone.",
                    )
                    else -> Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (photos.isNotEmpty()) {
                            Text("${photos.size} photos (${formatBytes(photos.sumOf { it.sizeBytes })}): compressed now, in place", style = MaterialTheme.typography.bodyMedium)
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                PhotoLevel.entries.forEach { l -> FilterChip(selected = l == photoLevel, onClick = { photoLevel = l }, label = { Text(l.name.lowercase()) }) }
                            }
                        }
                        if (videos.isNotEmpty()) {
                            Text("${videos.size} videos (${formatBytes(videos.sumOf { it.sizeBytes })}): compressed while charging", style = MaterialTheme.typography.bodyMedium)
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                CompressionLevel.entries.forEach { l -> FilterChip(selected = l == videoLevel, onClick = { videoLevel = l }, label = { Text(l.name.lowercase()) }) }
                            }
                        }
                        if (skipped > 0) Text("$skipped other files can't be compressed here and are skipped.", style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {
                if (photos.isNotEmpty() || videos.isNotEmpty()) {
                    TextButton(enabled = !working, onClick = {
                        working = true
                        if (photos.isNotEmpty()) {
                            val request = MediaStore.createWriteRequest(contentResolver, photos.map { Uri.parse(it.uri) })
                            writeLauncher.launch(IntentSenderRequest.Builder(request.intentSender).build())
                        } else {
                            scope.launch {
                                val queued = queueVideos()
                                finishWith("$queued videos will be compressed while the phone charges; you'll confirm the result.")
                            }
                        }
                    }) { Text(if (working) "Working…" else "Compress") }
                }
            },
            dismissButton = { TextButton(onClick = { finish() }) { Text("Cancel") } },
        )
    }

    private fun sharedUris(intent: Intent): List<Uri> = when (intent.action) {
        Intent.ACTION_SEND -> listOfNotNull(
            if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            else @Suppress("DEPRECATION") intent.getParcelableExtra(Intent.EXTRA_STREAM),
        )
        Intent.ACTION_SEND_MULTIPLE ->
            if (Build.VERSION.SDK_INT >= 33) intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
            else @Suppress("DEPRECATION") intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM).orEmpty()
        else -> emptyList()
    }

    private fun mediaIdOf(uri: Uri): Long? {
        if (uri.authority == MediaStore.AUTHORITY) return runCatching { ContentUris.parseId(uri) }.getOrNull()?.takeIf { it > 0 }
        return runCatching { MediaStore.getMediaUri(this, uri)?.let(ContentUris::parseId) }.getOrNull()
    }
}
