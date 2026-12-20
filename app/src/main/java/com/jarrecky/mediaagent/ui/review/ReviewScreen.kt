@file:OptIn(ExperimentalMaterial3Api::class)

package com.jarrecky.mediaagent.ui.review

import android.app.Activity
import android.widget.Toast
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PhotoAlbum
import androidx.compose.material.icons.outlined.PhotoAlbum
import androidx.compose.material.icons.filled.RestoreFromTrash
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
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
import androidx.compose.material3.Surface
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
import androidx.compose.ui.text.style.TextOverflow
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
import com.jarrecky.mediaagent.ui.theme.Figure
import com.jarrecky.mediaagent.ui.theme.KeepMark
import com.jarrecky.mediaagent.ui.theme.Sheet
import com.jarrecky.mediaagent.ui.theme.PrintCaption
import com.jarrecky.mediaagent.ui.theme.PrintShape
import com.jarrecky.mediaagent.ui.theme.SetAsideFilter
import com.jarrecky.mediaagent.ui.theme.StrikeMark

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
        consent?.let {
            // If Android can't show its dialog, treat it as "not confirmed" instead of closing the app.
            runCatching { launcher.launch(IntentSenderRequest.Builder(it.intentSender).build()) }.onFailure { vm.onConsentResult(false) }
        }
    }
    // Leaving the screen happens exactly once, keyed only on "finished". (It used to share an
    // effect with the message; clearing the message restarted it and navigated back a second
    // time, which could pop the events screen too and leave a blank screen.)
    val context = LocalContext.current
    LaunchedEffect(state.finished) {
        if (state.finished) {
            // The screen is closing, so a snackbar wouldn't be seen; a toast outlives it.
            state.message?.let { Toast.makeText(context, it, Toast.LENGTH_LONG).show() }
            onBack()
        }
    }
    LaunchedEffect(state.message) {
        if (!state.finished) state.message?.let { snackbar.showSnackbar(it); vm.dismissMessage() }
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
            // Photos: one grid, suggested ones first, each with one-tap buttons underneath.
            val photos = state.media.filter { !it.isVideo }
            if (photos.isNotEmpty()) {
                val suggestedIds = state.suggested.map { it.id }.toSet()
                val ordered = photos.filter { it.id in suggestedIds } + photos.filter { it.id !in suggestedIds }
                val shown = if (showAllAlbum || ordered.size <= ALBUM_PREVIEW) ordered else ordered.take(ALBUM_PREVIEW)
                val removed = state.removedIds()
                val albumControls = state.createAlbum || state.albumAutoOff
                item(span = full) { SectionHeader("Photos (${photos.size})", photosSubtitle(state, albumControls)) }
                if (state.suggested.isNotEmpty()) {
                    item(span = full) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = { vm.setAllSuggested(true) }) { Text("Remove all ${state.suggested.size} suggested") }
                            TextButton(onClick = { vm.setAllSuggested(false) }) { Text("Keep all") }
                        }
                    }
                }
                items(shown, key = { "photo-${it.id}" }) { m ->
                    PhotoCell(
                        m,
                        isProtected = m.id in state.protectedIds,
                        removed = m.id in removed,
                        albumControls = albumControls,
                        inAlbum = m.id !in state.excludeFromAlbum,
                        onToggleRemove = { vm.setRemoved(m, m.id !in removed) },
                        onToggleAlbum = { vm.toggleInAlbum(m.id) },
                    )
                }
                if (ordered.size > ALBUM_PREVIEW) {
                    item(span = full) {
                        TextButton(onClick = { showAllAlbum = !showAllAlbum }) {
                            Text(if (showAllAlbum) "Show fewer" else "Show all ${ordered.size} photos")
                        }
                    }
                }
            }

            if (state.videos.isNotEmpty()) {
                item(span = full) { SectionHeader("Videos (${state.videos.size})", "${formatBytes(state.videos.sumOf { it.sizeBytes })} in total. Pick what happens to each one.") }
                item(span = full) { AllVideosChips(onPick = vm::setAllVideos) }
                items(state.videos, key = { it.id }, span = { GridItemSpan(maxLineSpan) }) { v ->
                    VideoRow(
                        v,
                        state.videoActions[v.id] ?: VideoAction.KEEP_ORIGINAL,
                        state.learned[v.id],
                        state.categoryMatch[v.id],
                        oldByRule = v.id in state.oldByRule && v.id !in state.protectedIds,
                        isProtected = v.id in state.protectedIds,
                        ageRuleMonths = state.ageRuleMonths,
                        onSetRemoved = { vm.setRemoved(v, it) },
                        albumControls = state.createAlbum || state.albumAutoOff,
                        inAlbum = v.id !in state.excludeFromAlbum,
                        onToggleAlbum = { vm.toggleInAlbum(v.id) },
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
        if (s.createAlbum && s.albumItems().isNotEmpty()) add("make album")
        if (s.removeIds.isNotEmpty() || removeVideos > 0) add("remove ${s.removeIds.size + removeVideos}")
        if (s.videoActions.values.any { it.level != null }) add("compress videos")
    }
    return if (parts.isEmpty()) "Done" else "Apply: " + parts.joinToString(", ")
}

private fun photosSubtitle(s: ReviewState, albumControls: Boolean): String {
    val blurry = s.suggested.count { it.suggestion == Suggestion.BLURRY }
    val dup = s.suggested.count { it.suggestion == Suggestion.DUPLICATE }
    val eyes = s.suggested.count { it.suggestion == Suggestion.EYES_CLOSED }
    val found = buildList {
        if (blurry > 0) add("$blurry look blurry")
        if (dup > 0) add("$dup are near-duplicates (the best shot of each burst is kept)")
        if (eyes > 0) add("$eyes have closed eyes and a better shot of the same moment exists")
    }
    val how = if (albumControls) "Under each photo: remove it, or leave it out of the album." else "Under each photo: remove it."
    val head = if (found.isEmpty()) "No blurry or duplicate photos found." else found.joinToString(", ") + "; they're shown first and marked for removal."
    return "$head $how Tap a photo to view it. Removed photos go to the trash for 30 days."
}

@Composable
private fun Summary(s: ReviewState) {
    val e = s.event ?: return
    Column(Modifier.padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(formatDateRange(e.startAt, e.endAt), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(horizontalArrangement = Arrangement.spacedBy(28.dp)) {
            Figure("${e.photoCount}", if (e.photoCount == 1) "photo" else "photos")
            if (e.videoCount > 0) Figure("${e.videoCount}", if (e.videoCount == 1) "video" else "videos")
            Figure(formatBytes(e.totalBytes), "in total")
        }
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
    Sheet(Modifier.padding(vertical = 8.dp)) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Put into an album", style = MaterialTheme.typography.titleMedium)
                    Text("Moves the files into ${s.albumBase}/<album name>.", style = MaterialTheme.typography.bodySmall)
                }
                Switch(checked = s.createAlbum, enabled = s.albumItems().isNotEmpty(), onCheckedChange = vm::setCreateAlbum)
            }
            if (s.albumItems().isEmpty()) {
                Text(
                    "Turned off: everything is marked for removal or left out, so there's nothing to put in an album.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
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
                        append(". Use the album button under a photo or next to a video to leave it out; it then stays where it is now.")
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
internal fun PhotoCell(
    m: MediaEntity,
    isProtected: Boolean,
    removed: Boolean,
    albumControls: Boolean,
    inAlbum: Boolean,
    onToggleRemove: () -> Unit,
    onToggleAlbum: () -> Unit,
) {
    val context = LocalContext.current
    val setAside = albumControls && !inAlbum && !removed
    Column {
        Box(Modifier.aspectRatio(1f).clip(PrintShape).clickable { viewMedia(context, m) }) {
            AsyncImage(
                model = m.uri, contentDescription = m.displayName, contentScale = ContentScale.Crop,
                colorFilter = if (setAside) SetAsideFilter else null,
                alpha = if (setAside) 0.55f else 1f,
                modifier = Modifier.fillMaxSize(),
            )
            val badge = when {
                m.suggestion == Suggestion.BLURRY -> "Blurry"
                m.suggestion == Suggestion.EYES_CLOSED -> "Eyes closed"
                m.suggestion == Suggestion.DUPLICATE -> "Duplicate"
                m.contentKind == "SCREENSHOT" -> "Screenshot"
                m.contentKind == "DOCUMENT" -> "Document"
                else -> null
            }
            // A suggested photo the user decided to keep gets the yellow loop: "looked at, stays".
            KeepMark(visible = m.suggestion != null && !removed && !isProtected, seed = m.id)
            StrikeMark(visible = removed, seed = m.id)
            if (isProtected) {
                Icon(
                    Icons.Filled.Lock, contentDescription = "Protected", tint = Color.White,
                    modifier = Modifier.align(Alignment.TopEnd).padding(4.dp).background(Color(0xB31E3348), CircleShape).padding(3.dp).size(14.dp),
                )
            }
            badge?.let { PrintCaption(it, Modifier.align(Alignment.BottomStart)) }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            IconButton(onClick = onToggleRemove, modifier = Modifier.size(40.dp)) {
                Icon(
                    if (removed) Icons.Filled.RestoreFromTrash else Icons.Filled.Delete,
                    contentDescription = if (removed) "Keep this photo" else "Remove this photo",
                    tint = if (removed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (albumControls) {
                IconButton(onClick = onToggleAlbum, enabled = !removed, modifier = Modifier.size(40.dp)) {
                    Icon(
                        if (inAlbum) Icons.Filled.PhotoAlbum else Icons.Outlined.PhotoAlbum,
                        contentDescription = if (inAlbum) "In the album; tap to leave it out" else "Left out of the album; tap to add it",
                        tint = if (inAlbum && !removed) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                    )
                }
            }
        }
    }
}

private fun viewMedia(context: android.content.Context, m: MediaEntity) {
    runCatching {
        context.startActivity(
            android.content.Intent(android.content.Intent.ACTION_VIEW)
                .setDataAndType(android.net.Uri.parse(m.uri), if (m.isVideo) "video/*" else "image/*")
                .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION),
        )
    }
}

@Composable
private fun SectionHeader(title: String, subtitle: String) {
    Column(Modifier.padding(top = 20.dp, bottom = 4.dp)) {
        Text(title, style = MaterialTheme.typography.headlineSmall)
        Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
    isProtected: Boolean,
    onSetRemoved: (Boolean) -> Unit,
    albumControls: Boolean,
    inAlbum: Boolean,
    onToggleAlbum: () -> Unit,
    onChange: (VideoAction) -> Unit,
) {
    val context = LocalContext.current
    // Two lines: picture and details get the full width; the buttons have their own row, so the
    // text is never squeezed into a narrow column between the thumbnail and the buttons.
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerLow) {
      Column(Modifier.padding(10.dp)) {
        Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            AsyncImage(
                model = v.uri, contentDescription = v.displayName, contentScale = ContentScale.Crop,
                modifier = Modifier.size(72.dp).clip(PrintShape).clickable { viewMedia(context, v) },
            )
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (isProtected) Icon(Icons.Filled.Lock, contentDescription = "Protected", modifier = Modifier.size(14.dp).padding(end = 2.dp))
                    Text(v.displayName, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (isProtected) {
                    Text("Protected: kept as is unless you change it", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                }
                Text("${formatDuration(v.durationMs)} · ${formatBytes(v.sizeBytes)}", style = MaterialTheme.typography.bodySmall)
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
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.End) {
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
            if (albumControls) {
                IconButton(onClick = onToggleAlbum, enabled = !deleting) {
                    Icon(
                        if (inAlbum) Icons.Filled.PhotoAlbum else Icons.Outlined.PhotoAlbum,
                        contentDescription = if (inAlbum) "In the album; tap to leave it out" else "Left out of the album; tap to add it",
                        tint = if (inAlbum && !deleting) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                    )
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
}

private fun VideoAction.shortLabel() = when (this) {
    VideoAction.KEEP_ORIGINAL -> "Original"
    VideoAction.COMPRESS_LIGHT -> "Light"
    VideoAction.COMPRESS_MEDIUM -> "Medium"
    VideoAction.COMPRESS_HIGH -> "High"
    VideoAction.DELETE -> "Delete"
}
