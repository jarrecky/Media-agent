@file:OptIn(ExperimentalMaterial3Api::class)

package com.jarrecky.mediaagent.ui.cleanuprule

import android.app.Activity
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
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.RestoreFromTrash
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.jarrecky.mediaagent.MediaAgentApp
import com.jarrecky.mediaagent.data.db.MediaEntity
import com.jarrecky.mediaagent.data.db.ReviewDecisionEntity
import com.jarrecky.mediaagent.data.log.ActionKind
import com.jarrecky.mediaagent.data.log.ActionLog
import com.jarrecky.mediaagent.data.log.ActionPayload
import com.jarrecky.mediaagent.domain.cleanup.CleanupRule
import com.jarrecky.mediaagent.ui.formatBytes
import com.jarrecky.mediaagent.work.CleanupSection
import kotlinx.coroutines.launch

/**
 * Review screen shared by the library-wide cleanup rules (old screenshots, ...). Everything
 * shown is either moved to the trash (marked) or remembered as "keep" (not marked) on Apply.
 */
@Composable
fun CleanupRuleScreen(rule: CleanupRule, onBack: () -> Unit) {
    val context = LocalContext.current
    val c = remember { MediaAgentApp.container(context) }
    val scope = rememberCoroutineScope()
    var sections by remember { mutableStateOf<List<CleanupSection>?>(null) }
    var marked by remember { mutableStateOf<Set<Long>>(emptySet()) }
    var applying by remember { mutableStateOf(false) }

    LaunchedEffect(rule) {
        val loaded = c.cleanup.sections(rule)
        marked = loaded.filter { it.preselected }.flatMap { s -> s.items.map { it.id } }.toSet()
        sections = loaded
    }
    val shown = sections.orEmpty().flatMap { it.items }

    suspend fun rememberKept(removed: Set<Long>) {
        val now = System.currentTimeMillis()
        c.db.reviewDecisions().upsert(
            shown.filter { it.id !in removed }.map { ReviewDecisionEntity(it.id, rule.name, "KEEP", now) },
        )
    }

    var pendingRemoval by remember { mutableStateOf<List<MediaEntity>>(emptyList()) }
    val trashLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        val removed = pendingRemoval
        scope.launch {
            if (result.resultCode == Activity.RESULT_OK) {
                ActionLog.record(
                    c.db, ActionKind.TRASHED, "Moved ${removed.size} ${rule.title.lowercase()} to the trash",
                    removed.size, ActionPayload(uris = removed.map { it.uri }),
                )
                c.db.media().delete(removed.map { it.id })
                rememberKept(removed.map { it.id }.toSet())
                Toast.makeText(context, "Moved ${removed.size} to the trash (restorable for 30 days).", Toast.LENGTH_LONG).show()
                onBack()
            }
            applying = false
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(rule.title) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") } },
            )
        },
        bottomBar = {
            if (shown.isNotEmpty()) {
                Box(Modifier.fillMaxWidth().padding(16.dp)) {
                    val toRemove = shown.filter { it.id in marked }
                    Button(
                        enabled = !applying,
                        modifier = Modifier.fillMaxWidth(),
                        onClick = {
                            applying = true
                            if (toRemove.isEmpty()) {
                                scope.launch { rememberKept(emptySet()); applying = false; onBack() }
                            } else {
                                pendingRemoval = toRemove
                                val request = c.actions.trashRequest(toRemove.map { Uri.parse(it.uri) })
                                trashLauncher.launch(IntentSenderRequest.Builder(request.intentSender).build())
                            }
                        },
                    ) {
                        Text(
                            if (toRemove.isEmpty()) "Keep all" else "Remove ${toRemove.size} (${formatBytes(toRemove.sumOf { it.sizeBytes })}), keep the rest",
                        )
                    }
                }
            }
        },
    ) { padding ->
        val loaded = sections
        if (loaded == null) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            return@Scaffold
        }
        LazyVerticalGrid(
            columns = GridCells.Adaptive(96.dp),
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Text(
                    if (loaded.isEmpty()) "Nothing to review right now."
                    else "Removed files go to the trash for 30 days, and History can restore them. Files you keep won't be suggested again.",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            for (section in loaded) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Column(Modifier.padding(top = 12.dp, bottom = 4.dp)) {
                        Text("${section.title} · ${section.items.size}", style = MaterialTheme.typography.titleMedium)
                        Text(section.subtitle, style = MaterialTheme.typography.bodySmall)
                        Row {
                            TextButton(onClick = { marked = marked + section.items.map { it.id } }) { Text("Remove all") }
                            TextButton(onClick = { marked = marked - section.items.map { it.id }.toSet() }) { Text("Keep all") }
                        }
                    }
                }
                section.reference?.let { ref ->
                    item(key = "ref-${ref.id}") {
                        Column {
                            Box(Modifier.aspectRatio(1f).clip(RoundedCornerShape(6.dp)).clickable { view(context, ref) }) {
                                AsyncImage(model = ref.uri, contentDescription = ref.displayName, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                                Text(
                                    "Kept", color = Color.White, style = MaterialTheme.typography.labelSmall,
                                    modifier = Modifier.align(Alignment.TopStart).background(Color(0xCC2E7D32)).padding(horizontal = 4.dp, vertical = 2.dp),
                                )
                            }
                            Text(
                                "${ref.width}×${ref.height}", style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp), textAlign = TextAlign.Center,
                            )
                        }
                    }
                }
                items(section.items, key = { it.id }) { m ->
                    val removed = m.id in marked
                    Column {
                        Box(Modifier.aspectRatio(1f).clip(RoundedCornerShape(6.dp)).clickable { view(context, m) }) {
                            AsyncImage(model = m.uri, contentDescription = m.displayName, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                            if (removed) Box(Modifier.fillMaxSize().background(Color(0x99B00020)))
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                            IconButton(onClick = { marked = if (removed) marked - m.id else marked + m.id }, modifier = Modifier.size(40.dp)) {
                                Icon(
                                    if (removed) Icons.Filled.RestoreFromTrash else Icons.Filled.Delete,
                                    contentDescription = if (removed) "Keep" else "Remove",
                                    tint = if (removed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun view(context: android.content.Context, m: MediaEntity) {
    runCatching {
        context.startActivity(
            Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(m.uri), "image/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
        )
    }
}
