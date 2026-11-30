@file:OptIn(ExperimentalMaterial3Api::class)

package com.jarrecky.mediaagent.ui.review

import android.app.Activity
import android.app.Application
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
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.RestoreFromTrash
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import coil3.compose.AsyncImage
import com.jarrecky.mediaagent.data.db.MediaEntity
import com.jarrecky.mediaagent.data.db.Suggestion
import com.jarrecky.mediaagent.domain.ai.VideoActionLearner
import com.jarrecky.mediaagent.domain.ai.VideoCategoryMatcher
import com.jarrecky.mediaagent.domain.compression.VideoAction
import com.jarrecky.mediaagent.ui.formatBytes
import com.jarrecky.mediaagent.ui.formatDateRange
import com.jarrecky.mediaagent.ui.formatDuration
import com.jarrecky.mediaagent.ui.label

@Composable
fun ReviewScreen(eventId: Long, onBack: () -> Unit) {
    val app = LocalContext.current.applicationContext as Application
    val vm: ReviewViewModel = viewModel(
        key = "review-$eventId",
        factory = viewModelFactory { initializer { ReviewViewModel(app, eventId) } },
    )
    val state by vm.state.collectAsState()
    val consent by vm.consent.collectAsState()
    val snackbar = remember { SnackbarHostState() }

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
        vm.onConsentResult(it.resultCode == Activity.RESULT_OK)
    }
    LaunchedEffect(consent) {
        consent?.let { launcher.launch(IntentSenderRequest.Builder(it.intentSender).build()) }
    }
    LaunchedEffect(state.message) {
        state.message?.let { snackbar.showSnackbar(it); vm.dismissMessage() }
        if (state.finished) onBack()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(state.event?.title ?: "Event") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") } },
                actions = {
                    var menu by remember { mutableStateOf(false) }
                    IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, contentDescription = "More") }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(text = { Text("Leave this event as is") }, onClick = { menu = false; vm.ignoreEvent() })
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            if (!state.loading) {
                Box(Modifier.fillMaxWidth().padding(16.dp)) {
                    Button(onClick = vm::apply, enabled = !state.applying, modifier = Modifier.fillMaxWidth()) {
                        if (state.applying) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp) else Text(applyLabel(state))
                    }
                }
            }
        },
    ) { padding ->
        if (state.loading) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            return@Scaffold
        }
        var showAllAlbum by rememberSaveable { mutableStateOf(false) }
        LazyVerticalGrid(
            columns = GridCells.Adaptive(96.dp),
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            val full: (androidx.compose.foundation.lazy.grid.LazyGridItemSpanScope.() -> GridItemSpan) = { GridItemSpan(maxLineSpan) }
            item(span = full) { Summary(state) }
            item(span = full) { AlbumSection(state, vm) }
            // Every photo and video of the event: leave items out of the album or move them to the trash.
            if (!state.createAlbum) {
                item(span = full) { SectionHeader("All photos and videos", "Tap one to move it to the trash.") }
            }
            val all = state.media
            val shown = if (showAllAlbum || all.size <= ALBUM_PREVIEW) all else all.take(ALBUM_PREVIEW)
            val removed = state.removedIds()
            items(shown, key = { "all-${it.id}" }) { m ->
                MediaTile(
                    m,
                    inAlbumMode = state.createAlbum,
                    excluded = m.id in state.excludeFromAlbum,
                    removed = m.id in removed,
                    onToggleAlbum = { vm.toggleInAlbum(m.id) },
                    onSetRemoved = { vm.setRemoved(m, it) },
                )
            }
            if (all.size > ALBUM_PREVIEW) {
                item(span = full) {
                    TextButton(onClick = { showAllAlbum = !showAllAlbum }) {
                        Text(if (showAllAlbum) "Show fewer" else "Show all ${all.size}")
                    }
                }
            }

            item(span = full) { SectionHeader("Photos to remove", photosSubtitle(state)) }
            if (state.suggested.isNotEmpty()) {
                item(span = full) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = { vm.setAllSuggested(true) }) { Text("Select all") }
                        TextButton(onClick = { vm.setAllSuggested(false) }) { Text("Keep all") }
                    }
                }
                items(state.suggested, key = { it.id }) { m ->
                    PhotoTile(m, selected = m.id in state.removeIds, onClick = { vm.toggleRemove(m.id) })
                }
            }

            if (state.videos.isNotEmpty()) {
                item(span = full) { SectionHeader("Videos", "${state.videos.size} videos · ${formatBytes(state.videos.sumOf { it.sizeBytes })}") }
                item(span = full) { AllVideosChips(onPick = vm::setAllVideos) }
                items(state.videos, key = { it.id }, span = { GridItemSpan(maxLineSpan) }) { v ->
                    VideoRow(
                        v,
                        state.videoActions[v.id] ?: VideoAction.KEEP_ORIGINAL,
                        state.learned[v.id],
                        state.categoryMatch[v.id],
                        oldByRule = v.id in state.oldByRule,
                        ageRuleMonths = state.ageRuleMonths,
                        onSetRemoved = { vm.setRemoved(v, it) },
                    ) { vm.setVideoAction(v.id, it) }
                }
            }
        }
    }
}

private const val ALBUM_PREVIEW = 30

private fun applyLabel(s: ReviewState): String {
    val removeVideos = s.videoActions.count { it.value == VideoAction.DELETE }
    val parts = buildList {
        if (s.createAlbum) add("make album")
        if (s.removeIds.isNotEmpty() || removeVideos > 0) add("remove ${s.removeIds.size + removeVideos}")
        if (s.videoActions.values.any { it.level != null }) add("compress videos")
    }
    return if (parts.isEmpty()) "Done" else "Apply: " + parts.joinToString(", ")
}

private fun photosSubtitle(s: ReviewState): String {
    val blurry = s.suggested.count { it.suggestion == Suggestion.BLURRY }
    val dup = s.suggested.count { it.suggestion == Suggestion.DUPLICATE }
    val eyes = s.suggested.count { it.suggestion == Suggestion.EYES_CLOSED }
    if (s.suggested.isEmpty()) return "No blurry or duplicate photos found."
    val parts = buildList {
        if (blurry > 0) add("$blurry look blurry")
        if (dup > 0) add("$dup are near-duplicates (the best shot of each burst is kept)")
        if (eyes > 0) add("$eyes have closed eyes and a better shot of the same moment exists")
    }
    return parts.joinToString(", ") + ". Tap to change. Removed photos go to the trash for 30 days."
}

@Composable
private fun Summary(s: ReviewState) {
    val e = s.event ?: return
    Column(Modifier.padding(bottom = 8.dp)) {
        Text(formatDateRange(e.startAt, e.endAt), style = MaterialTheme.typography.titleMedium)
        Text("${e.photoCount} photos · ${e.videoCount} videos · ${formatBytes(e.totalBytes)}", style = MaterialTheme.typography.bodyMedium)
        if (s.aiPending) {
            Text(
                "Smart detection is still downloading; suggestions will improve automatically once it's ready.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

@Composable
private fun AlbumSection(s: ReviewState, vm: ReviewViewModel) {
    Card(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Put into an album", style = MaterialTheme.typography.titleMedium)
                    Text("Moves the files into ${s.albumBase}/<album name>.", style = MaterialTheme.typography.bodySmall)
                }
                Switch(checked = s.createAlbum, onCheckedChange = vm::setCreateAlbum)
            }
            var askIgnore by remember { mutableStateOf(false) }
            TextButton(onClick = { askIgnore = true }) { Text("Don't suggest ${s.event?.placeName ?: "this place"} again") }
            if (askIgnore) IgnorePlaceDialog(s.event?.placeName ?: "this place", onDismiss = { askIgnore = false }) { radius ->
                askIgnore = false
                vm.ignorePlace(radius)
            }
            if (s.createAlbum) {
                OutlinedTextField(
                    value = s.albumName, onValueChange = vm::setAlbumName,
                    label = { Text("Album name") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                )
                val included = s.albumItems()
                val photos = included.count { !it.isVideo }
                val videos = included.count { it.isVideo }
                val removed = s.removedIds()
                val excluded = s.media.count { it.id in s.excludeFromAlbum && it.id !in removed }
                Text(
                    buildString {
                        append("$photos photos and $videos videos will go into this album")
                        if (excluded > 0) append(" ($excluded left out)")
                        append(". Tap an item below to leave it out of the album (it stays where it is now) or to move it to the trash.")
                        if (s.media.any { it.contentKind in ReviewViewModel.NOT_FOR_ALBUM }) {
                            append(" Screenshots and documents start out left out.")
                        }
                        if (removed.isNotEmpty()) append(" ${removed.size} marked for removal.")
                    },
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

@Composable
private fun MediaTile(
    m: MediaEntity,
    inAlbumMode: Boolean,
    excluded: Boolean,
    removed: Boolean,
    onToggleAlbum: () -> Unit,
    onSetRemoved: (Boolean) -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    Box(Modifier.aspectRatio(1f).clip(RoundedCornerShape(6.dp)).clickable { menu = true }) {
        AsyncImage(model = m.uri, contentDescription = m.displayName, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        val kindLabel = when (m.contentKind) {
            "SCREENSHOT" -> "Screenshot"
            "DOCUMENT" -> "Document"
            else -> null
        }
        if (kindLabel != null) {
            Text(
                kindLabel, color = Color.White, style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.align(Alignment.TopStart).background(Color(0x99000000)).padding(horizontal = 4.dp, vertical = 2.dp),
            )
        }
        if (m.isVideo) {
            Row(
                Modifier.align(Alignment.BottomStart).background(Color(0x99000000)).padding(horizontal = 4.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Filled.PlayArrow, contentDescription = "Video", tint = Color.White, modifier = Modifier.size(12.dp))
                Text(formatDuration(m.durationMs), color = Color.White, style = MaterialTheme.typography.labelSmall)
            }
        }
        when {
            removed -> {
                Box(Modifier.fillMaxSize().background(Color(0xB3B00020)))
                Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Filled.Delete, contentDescription = null, tint = Color.White)
                    Text("Will be removed", color = Color.White, style = MaterialTheme.typography.labelSmall)
                }
            }
            excluded && inAlbumMode -> {
                Box(Modifier.fillMaxSize().background(Color(0xB3000000)))
                Text(
                    "Not in album",
                    color = Color.White,
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.align(Alignment.Center),
                )
            }
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            if (inAlbumMode && !removed) {
                DropdownMenuItem(
                    text = { Text(if (excluded) "Put back into album" else "Leave out of album") },
                    onClick = { menu = false; onToggleAlbum() },
                )
            }
            DropdownMenuItem(
                text = { Text(if (removed) "Keep (don't remove)" else "Move to trash") },
                leadingIcon = { Icon(if (removed) Icons.Filled.RestoreFromTrash else Icons.Filled.Delete, contentDescription = null) },
                onClick = { menu = false; onSetRemoved(!removed) },
            )
        }
    }
}

@Composable
private fun IgnorePlaceDialog(place: String, onDismiss: () -> Unit, onConfirm: (Double) -> Unit) {
    var wholeArea by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Don't suggest $place") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    "Photos taken there will be treated like photos from home: no more events, notifications " +
                        "or album suggestions for it. This event is set aside. You can undo this in Settings.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Row(Modifier.fillMaxWidth().clickable { wholeArea = false }, verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = !wholeArea, onClick = { wholeArea = false })
                    Text("Just this spot (within $SPOT_KM km)")
                }
                Row(Modifier.fillMaxWidth().clickable { wholeArea = true }, verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = wholeArea, onClick = { wholeArea = true })
                    Text("The whole area (within $AREA_KM km)")
                }
            }
        },
        confirmButton = { TextButton(onClick = { onConfirm(if (wholeArea) AREA_KM else SPOT_KM) }) { Text("Don't suggest") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

private const val SPOT_KM = 1.0
private const val AREA_KM = 25.0

@Composable
private fun SectionHeader(title: String, subtitle: String) {
    Column(Modifier.padding(top = 12.dp, bottom = 4.dp)) {
        Text(title, style = MaterialTheme.typography.titleLarge)
        Text(subtitle, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun PhotoTile(m: MediaEntity, selected: Boolean, onClick: () -> Unit) {
    Box(Modifier.aspectRatio(1f).clip(RoundedCornerShape(6.dp)).clickable(onClick = onClick)) {
        AsyncImage(model = m.uri, contentDescription = m.displayName, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        Text(
            when (m.suggestion) {
                Suggestion.BLURRY -> "Blurry"
                Suggestion.EYES_CLOSED -> "Eyes closed"
                else -> "Duplicate"
            },
            color = Color.White,
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.align(Alignment.BottomStart).background(Color(0x99000000)).padding(horizontal = 4.dp, vertical = 2.dp),
        )
        if (selected) {
            Box(Modifier.fillMaxSize().background(Color(0x66000000)))
            Icon(Icons.Filled.CheckCircle, contentDescription = "Will be removed", tint = Color.White, modifier = Modifier.align(Alignment.TopEnd).padding(4.dp))
        }
    }
}

@Composable
private fun AllVideosChips(onPick: (VideoAction) -> Unit) {
    Column {
        Text("Set all videos to:", style = MaterialTheme.typography.labelLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(VideoAction.KEEP_ORIGINAL, VideoAction.COMPRESS_LIGHT, VideoAction.COMPRESS_MEDIUM, VideoAction.COMPRESS_HIGH).forEach { a ->
                FilterChip(selected = false, onClick = { onPick(a) }, label = { Text(a.shortLabel()) })
            }
        }
    }
}

@Composable
private fun VideoRow(
    v: MediaEntity,
    action: VideoAction,
    learned: VideoActionLearner.Suggestion?,
    categoryMatch: VideoCategoryMatcher.Match?,
    oldByRule: Boolean,
    ageRuleMonths: Int,
    onSetRemoved: (Boolean) -> Unit,
    onChange: (VideoAction) -> Unit,
) {
    Card(Modifier.fillMaxWidth()) {
        Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            AsyncImage(
                model = v.uri, contentDescription = v.displayName, contentScale = ContentScale.Crop,
                modifier = Modifier.size(72.dp).clip(RoundedCornerShape(6.dp)),
            )
            Column(Modifier.weight(1f)) {
                Text("${formatDuration(v.durationMs)} · ${formatBytes(v.sizeBytes)}", style = MaterialTheme.typography.bodyMedium)
                val category = categoryMatch?.takeIf { it.category.action == action }
                category?.let {
                    Text(
                        "Matches your category “${it.category.name}”",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                val byAge = category == null && oldByRule
                if (byAge) {
                    Text(
                        "Older than $ageRuleMonths months: your rule for old videos",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                learned?.takeIf { category == null && !byAge && it.action == action }?.let {
                    Text(
                        "Suggested: you chose ${it.action.shortLabel()} for ${it.basedOn} similar ${if (it.basedOn == 1) "video" else "videos"}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                val estimate = action.level?.let { lvl ->
                    val bitrate = if (v.durationMs > 0) (v.sizeBytes * 8_000 / v.durationMs).toInt() else null
                    lvl.estimateBytes(v.durationMs, v.width, v.height, bitrate).coerceAtMost(v.sizeBytes)
                }
                Text(
                    when {
                        action == VideoAction.DELETE -> "Will be moved to the trash (restorable for 30 days)"
                        estimate != null -> "≈ ${formatBytes(estimate)} after compression"
                        else -> "Kept as is"
                    },
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            var open by remember { mutableStateOf(false) }
            val deleting = action == VideoAction.DELETE
            if (!deleting) {
                Box {
                    OutlinedButton(onClick = { open = true }) { Text(action.shortLabel()) }
                    DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                        VideoAction.entries.filter { it != VideoAction.DELETE }.forEach { a ->
                            DropdownMenuItem(text = { Text(a.label()) }, onClick = { open = false; onChange(a) })
                        }
                    }
                }
            }
            IconButton(onClick = { onSetRemoved(!deleting) }) {
                Icon(
                    if (deleting) Icons.Filled.RestoreFromTrash else Icons.Filled.Delete,
                    contentDescription = if (deleting) "Keep this video" else "Move this video to the trash",
                    tint = if (deleting) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

private fun VideoAction.shortLabel() = when (this) {
    VideoAction.KEEP_ORIGINAL -> "Original"
    VideoAction.COMPRESS_LIGHT -> "Light"
    VideoAction.COMPRESS_MEDIUM -> "Medium"
    VideoAction.COMPRESS_HIGH -> "High"
    VideoAction.DELETE -> "Delete"
}
