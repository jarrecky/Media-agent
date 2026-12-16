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
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Compress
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
import com.jarrecky.mediaagent.ui.theme.KeepMark
import com.jarrecky.mediaagent.ui.theme.PrintCaption
import com.jarrecky.mediaagent.ui.theme.PrintShape
import com.jarrecky.mediaagent.ui.theme.StrikeMark
import com.jarrecky.mediaagent.MediaAgentApp
import com.jarrecky.mediaagent.data.db.MediaEntity
import com.jarrecky.mediaagent.data.db.ReviewDecisionEntity
import com.jarrecky.mediaagent.data.log.ActionKind
import com.jarrecky.mediaagent.data.log.ActionLog
import com.jarrecky.mediaagent.data.log.ActionPayload
import com.jarrecky.mediaagent.domain.cleanup.CleanupRule
import com.jarrecky.mediaagent.domain.cleanup.CleanupAction
import com.jarrecky.mediaagent.data.log.BACKUP_DAYS
import com.jarrecky.mediaagent.data.log.Replaced
import com.jarrecky.mediaagent.platform.InPlaceEditor
import com.jarrecky.mediaagent.work.SlimTransforms
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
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

    // "Make smaller in place": needs write access first, then edits each file with a backup.
    val slim = rule.action == CleanupAction.SLIM
    var progress by remember { mutableStateOf("") }
    val writeLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        val chosen = pendingRemoval
        if (result.resultCode != Activity.RESULT_OK) {
            applying = false
            return@rememberLauncherForActivityResult
        }
        scope.launch {
            val transform = SlimTransforms.forRule(rule, c.settings.current().photoLevel, context.cacheDir) ?: return@launch
            val done = mutableListOf<Replaced>()
            var saved = 0L
            withContext(Dispatchers.IO) {
                for ((i, m) in chosen.withIndex()) {
                    progress = "${i + 1} / ${chosen.size}"
                    when (val outcome = c.inPlace.edit(Uri.parse(m.uri), m.id, allowResize = rule == CleanupRule.OLD_PHOTOS, transform = transform)) {
                        is InPlaceEditor.Outcome.Done -> {
                            done += Replaced(m.id, m.uri, outcome.backup.absolutePath, rule.name)
                            saved += m.sizeBytes - outcome.newSize
                            c.db.media().setSize(m.id, outcome.newSize)
                            if (rule == CleanupRule.MOTION_PHOTOS) c.db.media().setMotion(m.id, false, null)
                            if (rule == CleanupRule.OLD_PHOTOS) c.db.media().setSlimmed(m.id, true)
                        }
                        // Not changed (e.g. not really smaller): don't suggest it again.
                        is InPlaceEditor.Outcome.Skipped ->
                            c.db.reviewDecisions().upsert(listOf(ReviewDecisionEntity(m.id, rule.name, "KEEP", System.currentTimeMillis())))
                    }
                }
                if (done.isNotEmpty()) {
                    ActionLog.record(
                        c.db, ActionKind.REPLACED_IN_PLACE, "${rule.title}: made ${done.size} smaller, saved ${formatBytes(saved)}",
                        done.size, ActionPayload(replaced = done),
                    )
                }
                rememberKept(chosen.map { it.id }.toSet())
            }
            val skipped = chosen.size - done.size
            Toast.makeText(
                context,
                "Saved ${formatBytes(saved)} on ${done.size} files" + (if (skipped > 0) "; $skipped left unchanged" else "") +
                    ". Undo in History for ${BACKUP_DAYS} days.",
                Toast.LENGTH_LONG,
            ).show()
            applying = false
            onBack()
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
                            } else if (slim) {
                                pendingRemoval = toRemove
                                val request = c.actions.writeRequest(toRemove.map { Uri.parse(it.uri) })
                                writeLauncher.launch(IntentSenderRequest.Builder(request.intentSender).build())
                            } else {
                                pendingRemoval = toRemove
                                val request = c.actions.trashRequest(toRemove.map { Uri.parse(it.uri) })
                                trashLauncher.launch(IntentSenderRequest.Builder(request.intentSender).build())
                            }
                        },
                    ) {
                        val savings = sections.orEmpty().sumOf { s -> s.items.filter { it.id in marked }.sumOf { s.savings(it) } }
                        Text(
                            when {
                                applying && slim -> "Working… $progress"
                                toRemove.isEmpty() -> "Keep all"
                                slim -> "Slim ${toRemove.size} (saves ${formatBytes(savings)}), keep the rest"
                                else -> "Remove ${toRemove.size} (${formatBytes(savings)}), keep the rest"
                            },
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
                    else if (slim) "Files are made smaller in place: same name, album, date and location. History can undo it for $BACKUP_DAYS days. Files you keep as they are won't be suggested again."
                    else "Removed files go to the trash for 30 days, and History can restore them. Files you keep won't be suggested again.",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            for (section in loaded) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Column(Modifier.padding(top = 12.dp, bottom = 4.dp)) {
                        Text("${section.title} (${section.items.size})", style = MaterialTheme.typography.titleLarge)
                        Text(section.subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Row {
                            TextButton(onClick = { marked = marked + section.items.map { it.id } }) { Text("Remove all") }
                            TextButton(onClick = { marked = marked - section.items.map { it.id }.toSet() }) { Text("Keep all") }
                        }
                    }
                }
                section.reference?.let { ref ->
                    item(key = "ref-${ref.id}") {
                        Column {
                            Box(Modifier.aspectRatio(1f).clip(PrintShape).clickable { view(context, ref) }) {
                                AsyncImage(model = ref.uri, contentDescription = ref.displayName, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                                KeepMark(visible = true, seed = ref.id)
                                PrintCaption("Kept", Modifier.align(Alignment.BottomStart))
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
                        Box(Modifier.aspectRatio(1f).clip(PrintShape).clickable { view(context, m) }) {
                            AsyncImage(model = m.uri, contentDescription = m.displayName, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                            if (slim) {
                                // Slimming isn't removal, so no cross: the print gets an ink caption instead.
                                if (removed) PrintCaption("Make smaller", Modifier.align(Alignment.BottomStart))
                            } else {
                                StrikeMark(visible = removed, seed = m.id)
                            }
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                            IconButton(onClick = { marked = if (removed) marked - m.id else marked + m.id }, modifier = Modifier.size(40.dp)) {
                                Icon(
                                    when {
                                        slim && removed -> Icons.AutoMirrored.Filled.Undo
                                        slim -> Icons.Filled.Compress
                                        removed -> Icons.Filled.RestoreFromTrash
                                        else -> Icons.Filled.Delete
                                    },
                                    contentDescription = when {
                                        slim && removed -> "Keep as is"
                                        slim -> "Make smaller"
                                        removed -> "Keep"
                                        else -> "Remove"
                                    },
                                    tint = if (removed) (if (slim) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
                                    else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            if (slim) Text("−" + formatBytes(section.savings(m)), style = MaterialTheme.typography.labelSmall)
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
