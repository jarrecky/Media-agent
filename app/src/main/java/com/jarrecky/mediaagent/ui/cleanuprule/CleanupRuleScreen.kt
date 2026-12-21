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
import com.jarrecky.mediaagent.ui.theme.MediaThumb
import com.jarrecky.mediaagent.domain.compression.PhotoLevel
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
import com.jarrecky.mediaagent.platform.SlimBatch
import com.jarrecky.mediaagent.platform.MediaActions
import androidx.compose.runtime.mutableIntStateOf
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalView
import com.jarrecky.mediaagent.work.SlimTransforms
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.jarrecky.mediaagent.ui.formatBytes
import com.jarrecky.mediaagent.ui.launchConsent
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
    var photoLevel by remember { mutableStateOf<PhotoLevel?>(null) }

    LaunchedEffect(rule) {
        photoLevel = c.settings.current().photoLevel
        val loaded = withContext(Dispatchers.IO) { withoutVanished(c, c.cleanup.sections(rule)) }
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

    // Android accepts at most a limited number of files per confirmation (2,000 on current
    // versions), so a big selection is done in parts, each with its own confirmation and its own
    // History entry.
    var pendingRemoval by remember { mutableStateOf<List<MediaEntity>>(emptyList()) }
    var remainingParts by remember { mutableStateOf<List<List<MediaEntity>>>(emptyList()) }
    var partNumber by remember { mutableIntStateOf(0) }
    var partCount by remember { mutableIntStateOf(0) }
    var handled by remember { mutableStateOf<Set<Long>>(emptySet()) }
    var chosenAll by remember { mutableStateOf<Set<Long>>(emptySet()) }
    var totalTrashed by remember { mutableIntStateOf(0) }
    var totalSlim by remember { mutableStateOf(SlimBatch.Result(0, 0, 0, false)) }
    val slim = rule.action == CleanupAction.SLIM
    var progress by remember { mutableStateOf("") }
    // Assigned below, once both launchers exist (each part's result starts the next part).
    var startNextPart: () -> Unit = {}

    /** All parts done, or the user stopped confirming: report and leave if anything happened. */
    fun finish(stoppedEarly: Boolean) {
        scope.launch {
            // Only files the user left unmarked become "keep"; marked ones not reached stay suggested.
            runCatching { withContext(Dispatchers.IO) { if (handled.isNotEmpty()) rememberKept(chosenAll) } }
            val left = if (stoppedEarly) " The rest was left as it is." else ""
            val message = when {
                slim && (totalSlim.done > 0 || totalSlim.skipped > 0) ->
                    SlimBatch.summary(totalSlim, "files") + (if (totalSlim.done > 0) " Undo in History for $BACKUP_DAYS days." else "") + left
                !slim && totalTrashed > 0 -> "Moved $totalTrashed to the trash (restorable for 30 days).$left"
                else -> null
            }
            message?.let { Toast.makeText(context, it, Toast.LENGTH_LONG).show() }
            applying = false
            progress = ""
            if (message != null) onBack()
        }
    }

    val trashLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        val removed = pendingRemoval
        if (result.resultCode != Activity.RESULT_OK) {
            finish(stoppedEarly = true)
            return@rememberLauncherForActivityResult
        }
        scope.launch {
            // The files are in the trash already; bookkeeping problems must not close the app.
            runCatching {
                ActionLog.record(
                    c.db, ActionKind.TRASHED, "Moved ${removed.size} ${rule.title.lowercase()} to the trash",
                    removed.size, ActionPayload(uris = removed.map { it.uri }),
                )
                c.db.media().delete(removed.map { it.id })
            }
            totalTrashed += removed.size
            handled = handled + removed.map { it.id }
            startNextPart()
        }
    }

    // "Make smaller in place": needs write access first, then edits each file with a backup.
    val writeLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        val chosen = pendingRemoval
        if (result.resultCode != Activity.RESULT_OK) {
            finish(stoppedEarly = true)
            return@rememberLauncherForActivityResult
        }
        scope.launch {
            val transform = SlimTransforms.forRule(rule, c.settings.current().photoLevel, context.cacheDir)
            if (transform == null) {
                finish(stoppedEarly = true)
                return@launch
            }
            val part = if (partCount > 1) "part $partNumber of $partCount: " else ""
            val r = withContext(Dispatchers.IO) {
                c.slimBatch.run(
                    chosen, rule,
                    allowResize = rule == CleanupRule.OLD_PHOTOS,
                    title = { n, saved -> SlimBatch.historyTitle(rule, n, saved) },
                    onProgress = { i -> progress = "$part${i + 1} / ${chosen.size}" },
                    transform = transform,
                )
            }
            totalSlim = SlimBatch.Result(totalSlim.done + r.done, totalSlim.skipped + r.skipped, totalSlim.saved + r.saved, r.stoppedForSpace)
            handled = handled + chosen.map { it.id }
            if (r.stoppedForSpace) finish(stoppedEarly = true) else startNextPart()
        }
    }

    startNextPart = {
        val next = remainingParts.firstOrNull()
        if (next == null) {
            finish(stoppedEarly = false)
        } else {
            remainingParts = remainingParts.drop(1)
            partNumber++
            pendingRemoval = next
            progress = if (partCount > 1) "part $partNumber of $partCount" else ""
            launchConsent(context, if (slim) writeLauncher else trashLauncher, onFailed = { finish(stoppedEarly = partNumber > 1) }) {
                val uris = next.map { Uri.parse(it.uri) }
                if (slim) c.actions.writeRequest(uris) else c.actions.trashRequest(uris)
            }
        }
    }

    // A long batch runs while this screen is open: keep the screen on and don't let Back cancel it.
    val view = LocalView.current
    DisposableEffect(applying) {
        view.keepScreenOn = applying
        onDispose { view.keepScreenOn = false }
    }
    BackHandler(enabled = applying) { }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(rule.title) },
                navigationIcon = { IconButton(onClick = onBack, enabled = !applying) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") } },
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
                                // Everything shown is either handled or kept: the kept ones are remembered at the end.
                                remainingParts = toRemove.chunked(MediaActions.MAX_PER_REQUEST)
                                partCount = remainingParts.size
                                partNumber = 0
                                handled = emptySet()
                                chosenAll = toRemove.map { it.id }.toSet()
                                totalTrashed = 0
                                totalSlim = SlimBatch.Result(0, 0, 0, false)
                                startNextPart()
                            }
                        },
                    ) {
                        val savings = sections.orEmpty().sumOf { s -> s.items.filter { it.id in marked }.sumOf { s.savings(it) } }
                        Text(
                            when {
                                applying && progress.isNotEmpty() -> "Working… $progress"
                                applying -> "Working…"
                                toRemove.isEmpty() -> "Keep all"
                                rule == CleanupRule.MOTION_PHOTOS -> "Remove motion from ${toRemove.size} (saves ${formatBytes(savings)}), keep the rest"
                                rule == CleanupRule.OLD_PHOTOS -> "Compress ${toRemove.size} (saves about ${formatBytes(savings)}), keep the rest"
                                slim -> "Make ${toRemove.size} smaller (saves ${formatBytes(savings)}), keep the rest"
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
                    else if (slim) slimExplanation(rule, photoLevel)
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
                            TextButton(onClick = { marked = marked + section.items.map { it.id } }) { Text(if (slim) "Mark all" else "Remove all") }
                            TextButton(onClick = { marked = marked - section.items.map { it.id }.toSet() }) { Text(if (slim) "Leave all as they are" else "Keep all") }
                        }
                    }
                }
                section.reference?.let { ref ->
                    item(key = "ref-${ref.id}") {
                        Column {
                            Box(Modifier.aspectRatio(1f).clip(PrintShape).clickable { view(context, ref) }) {
                                MediaThumb(ref.uri, ref.displayName, Modifier.fillMaxSize())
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
                            MediaThumb(m.uri, m.displayName, Modifier.fillMaxSize())
                            if (slim) {
                                // Slimming isn't removal, so no cross: the print gets an ink caption instead.
                                if (removed) PrintCaption(slimVerb(rule), Modifier.align(Alignment.BottomStart))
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
                                        slim -> slimVerb(rule)
                                        removed -> "Keep"
                                        else -> "Remove"
                                    },
                                    tint = if (removed) (if (slim) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
                                    else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            if (slim) {
                                val saving = section.savings(m)
                                Text(
                                    if (rule == CleanupRule.MOTION_PHOTOS) "video −${formatBytes(saving)}"
                                    else "${formatBytes(m.sizeBytes)} → ~${formatBytes(m.sizeBytes - saving)}",
                                    style = MaterialTheme.typography.labelSmall,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** What happens to a marked file, in the words used on its caption and button. */
private fun slimVerb(rule: CleanupRule): String = when (rule) {
    CleanupRule.MOTION_PHOTOS -> "Remove motion"
    CleanupRule.OLD_PHOTOS -> "Compress"
    else -> "Make smaller"
}

private fun slimExplanation(rule: CleanupRule, level: PhotoLevel?): String {
    val what = when (rule) {
        CleanupRule.MOTION_PHOTOS ->
            "Only the few seconds of video are removed from each marked photo. The photo itself isn't re-saved: same picture, quality, name, album, date and location."
        CleanupRule.OLD_PHOTOS -> {
            val q = level?.let { " at JPEG quality ${it.quality}%" }.orEmpty()
            val cap = level?.let { " Photos bigger than ${it.maxMegapixels.toInt()} MP are also scaled down to ${it.maxMegapixels.toInt()} MP." }.orEmpty()
            "Each marked photo is saved again$q, so it takes less space but loses a little quality.$cap Name, album, date and location stay. " +
                "Motion photos aren't in this list; removing their motion is a separate cleanup."
        }
        else -> "Files are made smaller in place: same name, album, date and location."
    }
    return "$what History can undo it for $BACKUP_DAYS days. Photos you leave unmarked won't be suggested again."
}

/**
 * Drops files that are gone from the gallery since the last scan (deleted or moved to the trash
 * by another app): they can't be shown or changed, and Android would refuse the whole request.
 */
private suspend fun withoutVanished(c: com.jarrecky.mediaagent.AppContainer, sections: List<CleanupSection>): List<CleanupSection> {
    val all = sections.flatMap { it.items }
    if (all.isEmpty()) return sections
    val present = c.actions.existing(all.map { Uri.parse(it.uri) }).map { it.toString() }.toSet()
    val gone = all.filter { it.uri !in present }
    if (gone.isEmpty()) return sections
    runCatching { c.db.media().delete(gone.map { it.id }) }
    return sections.map { s -> s.copy(items = s.items.filter { it.uri in present }) }.filter { it.items.isNotEmpty() }
}

private fun view(context: android.content.Context, m: MediaEntity) {
    runCatching {
        context.startActivity(
            Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(m.uri), m.mimeType.ifBlank { if (m.isVideo) "video/*" else "image/*" }).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
        )
    }
}
