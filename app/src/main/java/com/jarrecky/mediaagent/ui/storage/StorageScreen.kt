@file:OptIn(ExperimentalMaterial3Api::class)

package com.jarrecky.mediaagent.ui.storage

import android.content.Context
import android.content.Intent
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.jarrecky.mediaagent.MediaAgentApp
import com.jarrecky.mediaagent.data.log.ActionKind
import com.jarrecky.mediaagent.data.log.ActionLog
import com.jarrecky.mediaagent.data.log.ActionPayload
import com.jarrecky.mediaagent.domain.storage.FileEntry
import com.jarrecky.mediaagent.domain.storage.FolderTree
import com.jarrecky.mediaagent.domain.storage.StorageBreakdown
import com.jarrecky.mediaagent.platform.AdvancedAccess
import com.jarrecky.mediaagent.ui.formatBytes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private val SEGMENT_COLORS = listOf(
    Color(0xFF5C6BC0), Color(0xFF26A69A), Color(0xFFEF5350), Color(0xFFFFA726),
    Color(0xFF8D6E63), Color(0xFF78909C), Color(0xFFAB47BC),
)

/** What fills the phone, folder by folder. Also the place where storage tools are listed. */
@Composable
fun StorageScreen(onBack: () -> Unit, tools: @Composable () -> Unit = {}) {
    val context = LocalContext.current
    val c = remember { MediaAgentApp.container(context) }
    val scope = rememberCoroutineScope()
    var refresh by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) { refresh++; onPauseOrDispose { } }
    val allFiles = remember(refresh) { AdvancedAccess.hasAllFiles() }
    val usage = remember(refresh) { AdvancedAccess.hasUsageAccess(context) }

    var breakdown by remember { mutableStateOf<StorageBreakdown?>(null) }
    var tree by remember { mutableStateOf<FolderTree?>(null) }
    var scanned by remember { mutableIntStateOf(0) }
    var folder by remember { mutableStateOf("") }
    var version by remember { mutableIntStateOf(0) }
    LaunchedEffect(usage, allFiles, version) {
        breakdown = c.storage.breakdown()
        tree = null
        tree = c.storage.scan { n -> scanned = n }
    }
    BackHandler(enabled = folder.isNotEmpty()) { folder = FolderTree.parentOf(folder) }

    fun recycle(entry: FileEntry) = scope.launch {
        val moved = withContext(Dispatchers.IO) { c.recycleBin.moveIn(listOf(c.storage.fileOf(entry))) }
        if (moved.isNotEmpty()) {
            ActionLog.record(c.db, ActionKind.MOVED_TO_RECYCLE_BIN, "Moved ${FolderTree.nameOf(entry.path)} to the recycle bin", 1, ActionPayload(binned = moved))
            Toast.makeText(context, "Moved to the recycle bin. You can put it back from History.", Toast.LENGTH_LONG).show()
            version++
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (folder.isEmpty()) "Storage" else FolderTree.nameOf(folder)) },
                navigationIcon = {
                    IconButton(onClick = { if (folder.isEmpty()) onBack() else folder = FolderTree.parentOf(folder) }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (folder.isEmpty()) {
                item { breakdown?.let { Overview(it) } }
                if (!usage || !allFiles) {
                    item {
                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text("See more", style = MaterialTheme.typography.titleSmall)
                                if (!usage) {
                                    Text("Usage access shows how much apps, photos, videos and audio take.", style = MaterialTheme.typography.bodySmall)
                                    OutlinedButton(onClick = { context.startActivity(AdvancedAccess.usageAccessIntent(context)) }) { Text("Allow usage access") }
                                }
                                if (!allFiles) {
                                    Text("All files access lists every folder, not only photos, videos and audio.", style = MaterialTheme.typography.bodySmall)
                                    OutlinedButton(onClick = { context.startActivity(AdvancedAccess.allFilesIntent(context)) }) { Text("Allow all files access") }
                                }
                            }
                        }
                    }
                }
                item { tools() }
            }
            val t = tree
            if (t == null) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Looking through your files… $scanned", style = MaterialTheme.typography.bodyMedium)
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                }
            } else {
                val folderSize = t.size(folder).coerceAtLeast(1)
                item { Text("Folders · ${formatBytes(t.size(folder))}", style = MaterialTheme.typography.titleMedium) }
                items(t.subfolders(folder), key = { "d-" + it.first }) { (path, size) ->
                    SizeRow(FolderTree.nameOf(path), size, size.toFloat() / folderSize, folderIcon = true) { folder = path }
                }
                val files = if (folder.isEmpty()) t.largestFiles(30) else t.filesIn(folder).take(100)
                if (files.isNotEmpty()) {
                    item {
                        Text(
                            if (folder.isEmpty()) "Largest files" else "Files",
                            style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp),
                        )
                    }
                    items(files, key = { "f-" + it.path }) { f ->
                        SizeRow(
                            if (folder.isEmpty()) f.path else FolderTree.nameOf(f.path), f.sizeBytes, f.sizeBytes.toFloat() / folderSize,
                            folderIcon = false, onDelete = if (allFiles) ({ recycle(f) }) else null,
                        ) { open(context, c.storage.fileOf(f)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun Overview(b: StorageBreakdown) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("${formatBytes(b.used)} used of ${formatBytes(b.total)} · ${formatBytes(b.free)} free", style = MaterialTheme.typography.titleMedium)
            Row(Modifier.fillMaxWidth().height(14.dp).clip(RoundedCornerShape(7.dp)).background(MaterialTheme.colorScheme.surfaceVariant)) {
                b.segments.forEachIndexed { i, s ->
                    val w = s.bytes.toFloat() / b.total
                    if (w > 0.002f) Box(Modifier.weight(w).fillMaxHeight().background(SEGMENT_COLORS[i % SEGMENT_COLORS.size]))
                }
                val free = b.free.toFloat() / b.total
                if (free > 0.002f) Box(Modifier.weight(free).fillMaxHeight())
            }
            b.segments.forEachIndexed { i, s ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(10.dp).clip(CircleShape).background(SEGMENT_COLORS[i % SEGMENT_COLORS.size]))
                    Text("  ${s.label}", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    Text(formatBytes(s.bytes), style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}

@Composable
private fun SizeRow(name: String, bytes: Long, share: Float, folderIcon: Boolean, onDelete: (() -> Unit)? = null, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(if (folderIcon) Icons.Filled.Folder else Icons.Outlined.Description, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            LinearProgressIndicator(progress = { share.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
        }
        Text(formatBytes(bytes), style = MaterialTheme.typography.bodySmall)
        if (onDelete != null) {
            IconButton(onClick = onDelete) { Icon(Icons.Filled.Delete, contentDescription = "Move to the recycle bin") }
        }
    }
}

/** Opens a file through Android's media database (raw file paths can't be shared with other apps). */
private fun open(context: Context, file: File) {
    val uri = context.contentResolver.query(
        MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL),
        arrayOf(MediaStore.MediaColumns._ID),
        "${MediaStore.MediaColumns.DATA} = ?", arrayOf(file.absolutePath), null,
    )?.use { c -> if (c.moveToFirst()) android.content.ContentUris.withAppendedId(MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL), c.getLong(0)) else null }
    if (uri == null) {
        Toast.makeText(context, "This file can't be opened from here.", Toast.LENGTH_SHORT).show()
        return
    }
    val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension.lowercase()) ?: "*/*"
    runCatching {
        context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
    }.onFailure { Toast.makeText(context, "No app can open this file.", Toast.LENGTH_SHORT).show() }
}
