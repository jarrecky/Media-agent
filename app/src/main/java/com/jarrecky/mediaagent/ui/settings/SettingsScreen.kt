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
import com.jarrecky.mediaagent.MediaAgentApp
import com.jarrecky.mediaagent.data.settings.UserSettings
import com.jarrecky.mediaagent.domain.HomeDetector
import com.jarrecky.mediaagent.domain.compression.VideoAction
import com.jarrecky.mediaagent.ui.label
import com.jarrecky.mediaagent.work.WorkScheduler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

@Composable
fun SettingsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val c = remember { MediaAgentApp.container(context) }
    val s by c.settings.settings.collectAsState(initial = null)
    val scope = rememberCoroutineScope()
    fun update(t: (UserSettings) -> UserSettings) = scope.launch { c.settings.update(t) }
    var choosingHome by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Settings") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") } },
            )
        },
    ) { padding ->
        val st = s ?: return@Scaffold
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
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
            VideoActionSetting(st.defaultVideoAction) { v -> update { it.copy(defaultVideoAction = v) } }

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
        }
    }

    if (choosingHome) HomePicker(onDismiss = { choosingHome = false })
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
    Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 8.dp))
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
private fun VideoActionSetting(current: VideoAction, onChange: (VideoAction) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Column {
        Text("Videos", style = MaterialTheme.typography.bodyLarge)
        Box {
            OutlinedButton(onClick = { open = true }) { Text(current.label()) }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                VideoAction.entries.forEach { a -> DropdownMenuItem(text = { Text(a.label()) }, onClick = { open = false; onChange(a) }) }
            }
        }
        Text(
            "Light keeps full HD for showcases; Medium (720p) is usually plenty for class recaps; High (480p) saves the most.",
            style = MaterialTheme.typography.bodySmall,
        )
    }
}
