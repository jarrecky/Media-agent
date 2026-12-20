@file:OptIn(ExperimentalMaterial3Api::class)

package com.jarrecky.mediaagent.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import android.widget.Toast
import com.jarrecky.mediaagent.BuildConfig
import com.jarrecky.mediaagent.MediaAgentApp
import com.jarrecky.mediaagent.platform.AdvancedAccess
import com.jarrecky.mediaagent.platform.RecycleBin
import com.jarrecky.mediaagent.domain.cleanup.CleanupSchedule
import com.jarrecky.mediaagent.domain.cleanup.ScheduleFrequency
import com.jarrecky.mediaagent.work.ScheduledCleanup
import com.jarrecky.mediaagent.data.settings.IgnoredPlaces
import com.jarrecky.mediaagent.data.settings.UserSettings
import com.jarrecky.mediaagent.platform.ai.AiModel
import com.jarrecky.mediaagent.platform.ai.ModelStatus
import com.jarrecky.mediaagent.ui.formatBytes
import com.jarrecky.mediaagent.domain.HomeDetector
import com.jarrecky.mediaagent.domain.compression.VideoAction
import com.jarrecky.mediaagent.domain.compression.PhotoLevel
import com.jarrecky.mediaagent.ui.label
import com.jarrecky.mediaagent.ui.theme.TabHeader
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.heading
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.material3.ScaffoldDefaults
import com.jarrecky.mediaagent.work.WorkScheduler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

@Composable
fun SettingsScreen(onBack: (() -> Unit)? = null, onOpenCategories: () -> Unit) {
    val context = LocalContext.current
    val c = remember { MediaAgentApp.container(context) }
    val s by c.settings.settings.collectAsState(initial = null)
    val scope = rememberCoroutineScope()
    fun update(t: (UserSettings) -> UserSettings) = scope.launch { c.settings.update(t) }
    var choosingHome by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            if (onBack == null) {
                TabHeader("Settings")
            } else {
                TopAppBar(
                    title = { Text("Settings") },
                    navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") } },
                )
            }
        },
        contentWindowInsets = if (onBack == null) WindowInsets(0) else ScaffoldDefaults.contentWindowInsets,
    ) { padding ->
        val st = s ?: return@Scaffold
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            CrashReportRow()
            Section("Finding events")
            Text(
                "Home: ${st.homeLabel ?: if (st.home != null) "set" else "not detected yet"}" + if (st.homeSetManually) " (chosen by you)" else " (automatic)",
                style = MaterialTheme.typography.bodyLarge,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { choosingHome = true }) { Text("Choose home") }
                if (st.homeSetManually) {
                    TextButton(onClick = {
                        scope.launch {
                            c.settings.update { it.copy(homeSetManually = false) }
                            c.settings.updateScanState { it.copy(homeComputedAt = 0) }
                            WorkScheduler.scanNow(context)
                        }
                    }) { Text("Use automatic") }
                }
            }
            SliderSetting(
                title = "Minimum distance from home",
                value = st.minDistanceKm.toFloat(), range = 0.5f..50f,
                display = { String.format(Locale.US, "%.1f km", it) },
                help = "Small values also catch a visit to a friend's place in your own city.",
            ) { v -> update { it.copy(minDistanceKm = v.toDouble()) } }
            SliderSetting(
                title = "Minimum photos and videos per event",
                value = st.minItems.toFloat(), range = 1f..50f, steps = 48,
                display = { "${it.toInt()}" },
            ) { v -> update { it.copy(minItems = v.toInt()) } }

            Section("Advanced access")
            AdvancedAccessSection()
            UndoBackupsRow()

            Section("Protected files")
            Text(
                "Never suggested for removal or compression and never changed by automatic rules. You can still " +
                    "act on them by hand.",
                style = MaterialTheme.typography.bodySmall,
            )
            SwitchSetting("Protect favourites", st.protectFavorites, help = "Photos and videos you marked as favourite in your gallery.") { v ->
                scope.launch {
                    c.settings.update { it.copy(protectFavorites = v) }
                    c.db.media().resetRuleChecked()
                }
            }
            ProtectedFolders(st.protectedFolders)
            Text(
                "Video categories can be protected too: open Video categories below and switch on \"Protect\".",
                style = MaterialTheme.typography.bodySmall,
            )

            Section("Screenshots")
            SwitchSetting(
                "Suggest removing old screenshots",
                st.screenshotsEnabled,
                help = "Once a week at most, a notification lists screenshots older than ${st.screenshotDays} days. " +
                    "Those with a QR code or barcode (tickets, passes) are set aside and kept unless you remove them.",
            ) { v -> update { it.copy(screenshotsEnabled = v) } }
            if (st.screenshotsEnabled) {
                SliderSetting(
                    title = "Older than",
                    value = st.screenshotDays.toFloat(), range = 7f..180f, steps = 0,
                    display = { "${it.toInt()} days" },
                ) { v -> update { it.copy(screenshotDays = v.toInt()) } }
            }

            Section("Temporary photos")
            SwitchSetting(
                "Suggest removing temporary photos",
                st.temporaryEnabled,
                help = "Photos taken only to remember something: parking spots, price tags, timetables, whiteboards " +
                    "(recognised by smart detection), and photos you mark yourself with Share → \"Temporary (Media Agent)\". " +
                    "Receipts and documents are never treated as temporary.",
            ) { v -> update { it.copy(temporaryEnabled = v) } }
            if (st.temporaryEnabled) {
                SliderSetting(
                    title = "Ask after",
                    value = st.temporaryDays.toFloat(), range = 1f..60f, steps = 0,
                    display = { "${it.toInt()} days" },
                ) { v -> update { it.copy(temporaryDays = v.toInt()) } }
            }

            Section("Duplicates")
            SwitchSetting(
                "Suggest removing duplicates",
                st.duplicatesEnabled,
                help = "The same picture stored more than once anywhere on the phone, e.g. from the camera and again " +
                    "from WhatsApp. The camera original (or the biggest, sharpest copy) is kept. At most one " +
                    "notification a week.",
            ) { v -> update { it.copy(duplicatesEnabled = v) } }

            Section("Motion photos")
            SwitchSetting(
                "Suggest removing the video from old motion photos",
                st.motionEnabled,
                help = "Motion photos carry a few seconds of video (often 2–4 MB). The photo itself, its date, location " +
                    "and album stay unchanged. Favourites are protected and stay moving.",
            ) { v -> update { it.copy(motionEnabled = v) } }
            if (st.motionEnabled) {
                SliderSetting(
                    title = "Older than",
                    value = st.motionMonths.toFloat(), range = 0f..24f, steps = 23,
                    display = { "${it.toInt()} months" },
                ) { v -> update { it.copy(motionMonths = v.toInt()) } }
                AutoSlimSetting(
                    "Do it in the background while charging",
                    st.motionAuto,
                    "No review needed: favourites and protected folders are skipped as always, and History can undo for 7 days.",
                    onlyWhenIdle = st.compressOnlyWhenIdle,
                ) { v -> update { it.copy(motionAuto = v) } }
            }

            Section("Old photos")
            SwitchSetting(
                "Compress old photos",
                st.photosEnabled,
                help = "Big JPEG photos are recompressed in place: same file, name, album, date and location. " +
                    "Unlike the other cleanups this lowers quality a little, so it's off until you turn it on. " +
                    "Nothing happens before you review the photos; History can undo for 7 days.",
            ) { v -> update { it.copy(photosEnabled = v) } }
            if (st.photosEnabled) {
                SliderSetting(
                    title = "Older than",
                    value = st.photoMonths.toFloat(), range = 3f..60f, steps = 56,
                    display = { "${it.toInt()} months" },
                ) { v -> update { it.copy(photoMonths = v.toInt()) } }
                PhotoLevelSetting(st.photoLevel) { v -> update { it.copy(photoLevel = v) } }
                AutoSlimSetting(
                    "Do it in the background while charging",
                    st.photosAuto,
                    "Photos are compressed without showing them to you first. History can undo for 7 days.",
                    onlyWhenIdle = st.compressOnlyWhenIdle,
                ) { v -> update { it.copy(photosAuto = v) } }
            }

            Section("Scheduled cleanups")
            ScheduleSection(st.schedule) { new ->
                scope.launch {
                    c.settings.update { it.copy(schedule = new) }
                    WorkScheduler.scheduleAutoCleanup(context, new)
                }
            }

            Section("Places not suggested")
            if (st.ignoredPlaces.isEmpty()) {
                Text(
                    "None. In an event, tap \"Don't suggest … again\" for places you visit often.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            st.ignoredPlaces.forEach { place ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(place.label, style = MaterialTheme.typography.bodyLarge)
                        Text(
                            if (place.radiusKm >= 10) "Whole area, within ${place.radiusKm.toInt()} km" else "Within ${place.radiusKm} km",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    TextButton(onClick = {
                        scope.launch {
                            IgnoredPlaces.remove(c, place)
                            WorkScheduler.scanNow(context)
                        }
                    }) { Text("Suggest again") }
                }
            }

            Section("Smart detection (on-device AI)")
            SwitchSetting(
                "Use smart detection",
                st.aiEnabled,
                help = "Downloads ${formatBytes(c.models.totalBytes)} once, on Wi-Fi. The models run only on your phone; no photo leaves it.",
            ) { v ->
                scope.launch {
                    c.settings.update { it.copy(aiEnabled = v) }
                    if (v) WorkScheduler.downloadModels(context)
                }
            }
            if (st.aiEnabled) ModelsStatus()
            VideoCategoriesEntry(onOpenCategories)
            LearnedVideos()
            SwitchSetting(
                "Leave screenshots and documents out of albums",
                st.leaveOutScreenshots,
                help = "Pre-selected only; you can still add them in the review screen.",
            ) { v -> update { it.copy(leaveOutScreenshots = v) } }

            Section("Older photos")
            SliderSetting(
                title = "Months of old photos to scan per day",
                value = st.backlogMonthsPerDay.toFloat(), range = 1f..6f, steps = 4,
                display = { "${it.toInt()}" },
            ) { v -> update { it.copy(backlogMonthsPerDay = v.toInt()) } }
            SliderSetting(
                title = "Notifications per day about old events",
                value = st.maxBacklogNotificationsPerDay.toFloat(), range = 0f..5f, steps = 4,
                display = { "${it.toInt()}" },
                help = "Events found beyond this limit still appear in the app's list.",
            ) { v -> update { it.copy(maxBacklogNotificationsPerDay = v.toInt()) } }

            Section("Default choices for each event")
            SwitchSetting("Put photos into an album", st.defaultCreateAlbum) { v -> update { it.copy(defaultCreateAlbum = v) } }
            SwitchSetting("Pre-select blurry photos for removal", st.defaultRemoveBlurry) { v -> update { it.copy(defaultRemoveBlurry = v) } }
            SwitchSetting("Pre-select duplicates for removal", st.defaultRemoveDuplicates) { v -> update { it.copy(defaultRemoveDuplicates = v) } }
            VideoActionSetting(title = "Videos", current = st.defaultVideoAction, showHelp = true) { v -> update { it.copy(defaultVideoAction = v) } }

            if (BuildConfig.DEBUG) DeveloperTools()

            Section("Old videos")
            SwitchSetting(
                "Compress old videos automatically",
                st.ageRuleEnabled,
                help = "Every video taken more than ${st.ageRuleMonths} months ago, also outside events, that matches none " +
                    "of your video categories (those get the category's level). Videos in events you review are pre-set " +
                    "instead. Originals go to the trash only after you confirm.",
            ) { v ->
                scope.launch {
                    c.settings.update { it.copy(ageRuleEnabled = v) }
                    c.db.media().resetRuleChecked()
                    if (v) WorkScheduler.scanNow(context)
                }
            }
            if (st.ageRuleEnabled) {
                SliderSetting(
                    title = "Older than",
                    value = st.ageRuleMonths.toFloat(), range = 3f..60f, steps = 56,
                    display = { "${it.toInt()} months" },
                ) { v ->
                    scope.launch {
                        c.settings.update { it.copy(ageRuleMonths = v.toInt()) }
                        c.db.media().resetRuleChecked()
                    }
                }
                SliderSetting(
                    title = "Videos per day",
                    value = st.ageRuleBatchSize.toFloat(), range = 1f..50f, steps = 48,
                    display = { "${it.toInt()}" },
                    help = "Each day's batch is compressed overnight; then a notification lets you check them.",
                ) { v -> update { it.copy(ageRuleBatchSize = v.toInt()) } }
                VideoActionSetting(
                    title = "Compress them to",
                    current = st.ageRuleAction,
                    options = listOf(VideoAction.COMPRESS_LIGHT, VideoAction.COMPRESS_MEDIUM, VideoAction.COMPRESS_HIGH),
                ) { v ->
                    scope.launch {
                        c.settings.update { it.copy(ageRuleAction = v) }
                        c.db.media().resetRuleChecked()
                    }
                }
                Text(
                    "Older parts of your library are scanned gradually (one month per day by default), so very old " +
                        "videos are picked up over time.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }

            Section("Compression")
            SwitchSetting(
                "Only when the phone is idle",
                st.compressOnlyWhenIdle,
                help = "Compression always waits for the charger. With this on it also waits until the phone has not been used for a while, usually at night.",
            ) { v ->
                scope.launch {
                    c.settings.update { it.copy(compressOnlyWhenIdle = v) }
                    WorkScheduler.schedulePeriodic(context, v)
                }
            }
            Text(
                "Place names: towns from GeoNames (geonames.org, CC BY 4.0) and Android's geocoder.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.outline,
                modifier = Modifier.padding(top = 16.dp),
            )
        }
    }

    if (choosingHome) HomePicker(onDismiss = { choosingHome = false })
}

@Composable
private fun PhotoLevelSetting(current: PhotoLevel, onChange: (PhotoLevel) -> Unit) {
    Column {
        Text("Compression", style = MaterialTheme.typography.bodyLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            PhotoLevel.entries.forEach { level ->
                androidx.compose.material3.FilterChip(
                    selected = level == current,
                    onClick = { onChange(level) },
                    label = { Text(level.name.lowercase().replaceFirstChar { it.uppercase() }) },
                )
            }
        }
        Text(
            when (current) {
                PhotoLevel.LIGHT -> "JPEG quality 90, up to 24 MP. Hardly visible; saves least."
                PhotoLevel.MEDIUM -> "JPEG quality 82, up to 16 MP. Fine for viewing and printing; typically halves the size."
                PhotoLevel.HIGH -> "JPEG quality 75, up to 8 MP. Fine on a phone screen; saves most."
            },
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

/** Off / daily / weekly, the hour, which cleanups, and "Run now". */
@Composable
private fun ScheduleSection(schedule: CleanupSchedule, onChange: (CleanupSchedule) -> Unit) {
    val context = LocalContext.current
    val c = remember { MediaAgentApp.container(context) }
    val scope = rememberCoroutineScope()
    var running by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            "Runs the chosen cleanups on its own, without asking. Everything goes to the app's recycle bin first " +
                "(${RecycleBin.KEEP_DAYS} days, put back from History). Protected files and files you chose to keep are never touched. " +
                "Needs all files access. App caches can't be cleared automatically: Android always asks.",
            style = MaterialTheme.typography.bodySmall,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            ScheduleFrequency.entries.forEach { f ->
                androidx.compose.material3.FilterChip(
                    selected = schedule.frequency == f,
                    onClick = { onChange(schedule.copy(frequency = f)) },
                    label = { Text(f.name.lowercase().replaceFirstChar { it.uppercase() }) },
                )
            }
        }
        if (schedule.frequency != ScheduleFrequency.OFF) {
            SliderSetting(
                title = "At", value = schedule.hour.toFloat(), range = 0f..23f, steps = 22,
                display = { "%02d:00".format(it.toInt()) },
            ) { v -> onChange(schedule.copy(hour = v.toInt())) }
            SwitchSetting("Old screenshots", schedule.screenshots) { onChange(schedule.copy(screenshots = it)) }
            SwitchSetting("Expired temporary photos", schedule.temporary) { onChange(schedule.copy(temporary = it)) }
            SwitchSetting("Leftovers of removed apps", schedule.leftovers, help = "Only folders certainly left by an uninstalled app.") {
                onChange(schedule.copy(leftovers = it))
            }
            SwitchSetting("Duplicate photos", schedule.photoDuplicates, help = "The same picture stored twice; the best copy stays.") {
                onChange(schedule.copy(photoDuplicates = it))
            }
            SwitchSetting("Duplicate files", schedule.fileDuplicates, help = "Identical byte for byte; the first copy stays.") {
                onChange(schedule.copy(fileDuplicates = it))
            }
        }
        OutlinedButton(enabled = !running, onClick = {
            running = true
            scope.launch {
                val outcome = ScheduledCleanup(c).run()
                running = false
                Toast.makeText(
                    context,
                    when {
                        outcome.needsAccess -> "Needs all files access (see Advanced access above)."
                        outcome.moved == 0 -> "Nothing to clean up right now."
                        else -> "Moved ${outcome.moved} items (${formatBytes(outcome.bytes)}) to the recycle bin."
                    },
                    Toast.LENGTH_LONG,
                ).show()
            }
        }) { Text(if (running) "Cleaning up…" else "Run now") }
    }
}

/** Status of the two special accesses, buttons to grant them, and the app's recycle bin. */
@Composable
private fun AdvancedAccessSection() {
    val context = LocalContext.current
    val c = remember { MediaAgentApp.container(context) }
    val scope = rememberCoroutineScope()
    var refresh by remember { mutableStateOf(0) }
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) { refresh++; onPauseOrDispose { } }
    val allFiles = remember(refresh) { AdvancedAccess.hasAllFiles() }
    val usage = remember(refresh) { AdvancedAccess.hasUsageAccess(context) }
    var binBytes by remember { mutableStateOf<Long?>(null) }
    androidx.compose.runtime.LaunchedEffect(refresh, allFiles) {
        binBytes = if (allFiles) withContext(Dispatchers.IO) { c.recycleBin.sizeBytes() } else null
    }
    var confirmEmpty by remember { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        AccessRow(
            "All files access",
            "Needed for the storage analysis, leftovers of uninstalled apps, duplicate files of any type, clearing app " +
                "caches and scheduled cleanups. Files the app removes then go to its own recycle bin first.",
            granted = allFiles,
        ) { context.startActivity(AdvancedAccess.allFilesIntent(context)) }
        AccessRow(
            "Usage access",
            "Lets the app see how much space each app and its cache take, and when you last used each app.",
            granted = usage,
        ) { context.startActivity(AdvancedAccess.usageAccessIntent(context)) }
        if (allFiles) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Recycle bin", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        "${binBytes?.let { formatBytes(it) } ?: "…"} · files stay ${RecycleBin.KEEP_DAYS} days and can be put back from History.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                if ((binBytes ?: 0) > 0) TextButton(onClick = { confirmEmpty = true }) { Text("Empty now") }
            }
        }
    }
    if (confirmEmpty) {
        AlertDialog(
            onDismissRequest = { confirmEmpty = false },
            title = { Text("Empty the recycle bin?") },
            text = { Text("Files in it are deleted for good and can't be put back from History.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmEmpty = false
                    scope.launch { withContext(Dispatchers.IO) { c.recycleBin.emptyNow() }; refresh++ }
                }) { Text("Empty") }
            },
            dismissButton = { TextButton(onClick = { confirmEmpty = false }) { Text("Cancel") } },
        )
    }
}

/**
 * Photos made smaller in place keep their original bytes for undo for a week; only then is the
 * space really free. After a big batch the user may prefer the space now.
 */
@Composable
private fun UndoBackupsRow() {
    val context = LocalContext.current
    val c = remember { MediaAgentApp.container(context) }
    val scope = rememberCoroutineScope()
    var version by remember { mutableStateOf(0) }
    var bytes by remember { mutableStateOf<Long?>(null) }
    androidx.compose.runtime.LaunchedEffect(version) { bytes = withContext(Dispatchers.IO) { c.inPlace.backupsSize() } }
    var confirm by remember { mutableStateOf(false) }
    val size = bytes ?: return
    if (size == 0L) return
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Undo backups", style = MaterialTheme.typography.bodyLarge)
            Text(
                "${formatBytes(size)} kept so photos made smaller can be restored from History. Deleted automatically after ${com.jarrecky.mediaagent.data.log.BACKUP_DAYS} days.",
                style = MaterialTheme.typography.bodySmall,
            )
        }
        TextButton(onClick = { confirm = true }) { Text("Free now") }
    }
    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text("Free ${formatBytes(size)} now?") },
            text = { Text("The photos stay as they are now (smaller). Their earlier versions are deleted, so History can't restore them any more.") },
            confirmButton = {
                TextButton(onClick = {
                    confirm = false
                    scope.launch { withContext(Dispatchers.IO) { c.inPlace.deleteAllBackups() }; version++ }
                }) { Text("Free now") }
            },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun CrashReportRow() {
    val context = LocalContext.current
    var report by remember { mutableStateOf(com.jarrecky.mediaagent.platform.CrashReport.last(context)) }
    val text = report ?: return
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("The app closed unexpectedly", style = MaterialTheme.typography.bodyLarge)
            Text("A report of what went wrong is kept on this phone. Share it so the problem can be fixed.", style = MaterialTheme.typography.bodySmall)
        }
        Column {
            TextButton(onClick = { context.startActivity(com.jarrecky.mediaagent.platform.CrashReport.shareIntent(text)) }) { Text("Share") }
            TextButton(onClick = { com.jarrecky.mediaagent.platform.CrashReport.clear(context); report = null }) { Text("Dismiss") }
        }
    }
}

/** A background switch for in-place cleanups; only effective with "All files access". */
@Composable
private fun AutoSlimSetting(title: String, checked: Boolean, help: String, onlyWhenIdle: Boolean, onChange: (Boolean) -> Unit) {
    val context = LocalContext.current
    val allFiles = remember { AdvancedAccess.hasAllFiles() }
    SwitchSetting(
        title, checked,
        help = if (allFiles) help else "$help Needs \"All files access\" (Advanced access below): without it Android asks for a confirmation on screen for every change, so you review them in Clean up instead.",
    ) { v ->
        onChange(v)
        if (v && allFiles) WorkScheduler.queueInPlaceSlim(context, onlyWhenIdle)
    }
}

@Composable
private fun AccessRow(title: String, help: String, granted: Boolean, onGrant: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title + if (granted) " · on" else "", style = MaterialTheme.typography.bodyLarge)
            Text(help, style = MaterialTheme.typography.bodySmall)
        }
        if (!granted) OutlinedButton(onClick = onGrant) { Text("Allow") }
    }
}

@Composable
private fun ProtectedFolders(folders: List<String>) {
    val context = LocalContext.current
    val c = remember { MediaAgentApp.container(context) }
    val scope = rememberCoroutineScope()
    var picking by remember { mutableStateOf(false) }
    fun save(list: List<String>) = scope.launch {
        c.settings.update { it.copy(protectedFolders = list) }
        c.db.media().resetRuleChecked()
    }
    Column {
        Text("Protected folders", style = MaterialTheme.typography.bodyLarge)
        if (folders.isEmpty()) Text("None.", style = MaterialTheme.typography.bodySmall)
        folders.forEach { f ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(f, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                TextButton(onClick = { save(folders - f) }) { Text("Remove") }
            }
        }
        OutlinedButton(onClick = { picking = true }) { Text("Add folder") }
    }
    if (picking) {
        var all by remember { mutableStateOf<List<Pair<String, Int>>?>(null) }
        androidx.compose.runtime.LaunchedEffect(Unit) { all = c.protection.folders() }
        AlertDialog(
            onDismissRequest = { picking = false },
            confirmButton = { TextButton(onClick = { picking = false }) { Text("Cancel") } },
            title = { Text("Protect a folder") },
            text = {
                val list = all
                if (list == null) {
                    Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                } else {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        list.filter { it.first !in folders }.forEach { (path, count) ->
                            Text(
                                "$path · $count",
                                modifier = Modifier.fillMaxWidth().clickable { picking = false; save(folders + path) }.padding(vertical = 10.dp),
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            HorizontalDivider()
                        }
                    }
                }
            },
        )
    }
}

/** Debug builds only: start over without reinstalling. */
@Composable
private fun DeveloperTools() {
    val context = LocalContext.current
    val c = remember { MediaAgentApp.container(context) }
    val scope = rememberCoroutineScope()
    var confirm by remember { mutableStateOf(false) }
    var clearing by remember { mutableStateOf(false) }
    Section("Developer (debug builds only)")
    Text(
        "Forgets all scanned media, events, the compression queue and learned video choices, and removes " +
            "the app's notifications. Your settings, ignored places, video categories, downloaded AI models and your actual " +
            "photos and videos are not touched.",
        style = MaterialTheme.typography.bodySmall,
    )
    OutlinedButton(enabled = !clearing, onClick = { confirm = true }) {
        Text(if (clearing) "Clearing…" else "Clear scan data")
    }
    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text("Clear scan data?") },
            text = { Text("The next scan starts from scratch, like after a fresh install.") },
            confirmButton = {
                TextButton(onClick = {
                    confirm = false
                    clearing = true
                    scope.launch {
                        WorkScheduler.cancelAllWork(context)
                        c.scanEngine.clearScanData()
                        val s = c.settings.current()
                        WorkScheduler.schedulePeriodic(context, s.compressOnlyWhenIdle)
                        clearing = false
                        Toast.makeText(context, "Scan data cleared. Tap \"Scan now\" to start over.", Toast.LENGTH_LONG).show()
                    }
                }) { Text("Clear") }
            },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun HomePicker(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val c = remember { MediaAgentApp.container(context) }
    val scope = rememberCoroutineScope()
    var places by remember { mutableStateOf<List<Pair<com.jarrecky.mediaagent.domain.FrequentPlace, String?>>?>(null) }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        places = withContext(Dispatchers.IO) {
            HomeDetector.frequentPlaces(c.scanner.sampleLocations()).map { it to c.placeNamer.cityName(it.center) }
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        title = { Text("Where is home?") },
        text = {
            val list = places
            if (list == null) {
                Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            } else if (list.isEmpty()) {
                Text("No photos with a location were found.")
            } else {
                Column {
                    Text("Places where you take photos most often:", style = MaterialTheme.typography.bodySmall)
                    list.forEach { (place, name) ->
                        Text(
                            "${name ?: String.format(Locale.US, "%.3f, %.3f", place.center.lat, place.center.lon)} · ${place.distinctDays} days",
                            modifier = Modifier.fillMaxWidth().clickable {
                                scope.launch {
                                    c.settings.update { it.copy(home = place.center, homeLabel = name, homeSetManually = true) }
                                    WorkScheduler.scanNow(context)
                                    onDismiss()
                                }
                            }.padding(vertical = 12.dp),
                            style = MaterialTheme.typography.bodyLarge,
                        )
                        HorizontalDivider()
                    }
                }
            }
        },
    )
}

@Composable
private fun Section(title: String) {
    // Condensed section titles, the same voice as headings elsewhere; a hairline above separates groups.
    Column(Modifier.padding(top = 12.dp)) {
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(top = 16.dp).semantics { heading() })
    }
}

@Composable
private fun SwitchSetting(title: String, checked: Boolean, help: String? = null, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            help?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun SliderSetting(
    title: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    steps: Int = 0,
    display: (Float) -> String,
    help: String? = null,
    onCommit: (Float) -> Unit,
) {
    var local by remember(value) { mutableStateOf(value) }
    Column {
        Text("$title: ${display(local)}", style = MaterialTheme.typography.bodyLarge)
        help?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        Slider(value = local, onValueChange = { local = it }, valueRange = range, steps = steps, onValueChangeFinished = { onCommit(local) })
    }
}

@Composable
private fun VideoCategoriesEntry(onOpen: () -> Unit) {
    val context = LocalContext.current
    val c = remember { MediaAgentApp.container(context) }
    val categories by c.db.categories().observeAll().collectAsState(initial = emptyList())
    Column {
        Text("Video categories", style = MaterialTheme.typography.bodyLarge)
        Text(
            if (categories.isEmpty()) "Define categories like \"Dance classes → High\" by picking a few example videos."
            else categories.joinToString(" · ") { "${it.name} → ${VideoAction.valueOf(it.action).label()}" },
            style = MaterialTheme.typography.bodySmall,
        )
        OutlinedButton(onClick = onOpen) { Text(if (categories.isEmpty()) "Set up categories" else "Edit categories") }
    }
}

/** How many video choices the app has learned from, and a way to forget them. */
@Composable
private fun LearnedVideos() {
    val context = LocalContext.current
    val c = remember { MediaAgentApp.container(context) }
    val scope = rememberCoroutineScope()
    val count by c.db.videoChoices().observeCount().collectAsState(initial = 0)
    Column {
        Text("Video compression levels", style = MaterialTheme.typography.bodyLarge)
        Text(
            if (count == 0) {
                "Learns from the levels you apply. Once you've handled a few videos, similar new ones get " +
                    "the level you usually pick; until then your default is used."
            } else {
                "Learned from $count ${if (count == 1) "video" else "videos"}. New videos that look like ones " +
                    "you've handled get the level you chose for those."
            },
            style = MaterialTheme.typography.bodySmall,
        )
        if (count > 0) TextButton(onClick = { scope.launch { c.db.videoChoices().deleteAll() } }) { Text("Forget learned choices") }
    }
}

@Composable
private fun ModelsStatus() {
    val context = LocalContext.current
    val c = remember { MediaAgentApp.container(context) }
    val status by c.models.status.collectAsState()
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        AiModel.entries.forEach { m ->
            Column {
                Text(m.title, style = MaterialTheme.typography.bodyMedium)
                Text(m.purpose, style = MaterialTheme.typography.bodySmall)
                val st = status[m]
                Text(
                    when (st) {
                        ModelStatus.Ready -> "Ready · ${formatBytes(m.sizeBytes)}"
                        is ModelStatus.Downloading -> "Downloading ${st.percent}% of ${formatBytes(m.sizeBytes)}"
                        is ModelStatus.Failed -> "Download failed: ${st.message}. It will be retried."
                        else -> "Waiting for Wi-Fi · ${formatBytes(m.sizeBytes)}"
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
                if (st is ModelStatus.Downloading) {
                    LinearProgressIndicator(progress = { st.percent / 100f }, modifier = Modifier.fillMaxWidth())
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val allReady = status.values.all { it == ModelStatus.Ready }
            val downloading = status.values.any { it is ModelStatus.Downloading }
            if (!allReady && !downloading) {
                OutlinedButton(onClick = { WorkScheduler.downloadModels(context, anyNetwork = true) }) { Text("Download now") }
            }
            if (status.values.any { it == ModelStatus.Ready } && !downloading) {
                TextButton(onClick = { c.models.deleteAll() }) { Text("Delete models") }
            }
        }
        Text(
            "\"Download now\" may use mobile data. Otherwise the download waits for Wi-Fi.",
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
private fun VideoActionSetting(
    title: String,
    current: VideoAction,
    showHelp: Boolean = false,
    options: List<VideoAction> = VideoAction.entries,
    onChange: (VideoAction) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Column {
        Text(title, style = MaterialTheme.typography.bodyLarge)
        Box {
            OutlinedButton(onClick = { open = true }) { Text(current.label()) }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                options.forEach { a -> DropdownMenuItem(text = { Text(a.label()) }, onClick = { open = false; onChange(a) }) }
            }
        }
        if (showHelp) {
            Text(
                "Used until the app has learned your habits, and for videos unlike any you've handled. " +
                    "Light keeps full HD; Medium (720p); High (480p) saves the most.",
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}
