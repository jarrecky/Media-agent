@file:OptIn(ExperimentalMaterial3Api::class)

package com.jarrecky.mediaagent.ui.apps

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.jarrecky.mediaagent.MediaAgentApp
import com.jarrecky.mediaagent.domain.apps.AppInfo
import com.jarrecky.mediaagent.domain.apps.AppList
import com.jarrecky.mediaagent.domain.apps.AppSort
import com.jarrecky.mediaagent.platform.AdvancedAccess
import com.jarrecky.mediaagent.ui.formatBytes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Installed apps: size, last use, and uninstall / app info / export. */
@Composable
fun AppsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val c = remember { MediaAgentApp.container(context) }
    val scope = rememberCoroutineScope()
    var apps by remember { mutableStateOf<List<AppInfo>?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    // Coming back from Android's uninstall dialog or settings: reload.
    LifecycleResumeEffect(Unit) { refresh++; onPauseOrDispose { } }
    LaunchedEffect(refresh) { apps = c.apps.load() }
    val usage = remember(refresh) { AdvancedAccess.hasUsageAccess(context) }

    var sort by rememberSaveable { mutableStateOf(AppSort.SIZE) }
    var showSystem by rememberSaveable { mutableStateOf(false) }
    var onlyUnused by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var selected by remember { mutableStateOf<AppInfo?>(null) }
    val now = System.currentTimeMillis()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Apps") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") } },
            )
        },
    ) { padding ->
        val all = apps
        if (all == null) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            return@Scaffold
        }
        val shown = AppList.arrange(all, sort, showSystem, onlyUnused, query, now)
        val unused = all.filter { !it.isSystem && AppList.isUnused(it, now) }
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!usage) {
                item {
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("Sizes and last use need usage access.", style = MaterialTheme.typography.bodyMedium)
                            OutlinedButton(onClick = { context.startActivity(AdvancedAccess.usageAccessIntent(context)) }) { Text("Allow usage access") }
                        }
                    }
                }
            } else if (unused.isNotEmpty()) {
                item {
                    Card(Modifier.fillMaxWidth().clickable { onlyUnused = true; sort = AppSort.SIZE }) {
                        Column(Modifier.padding(16.dp)) {
                            Text("${unused.size} apps not used for ${AppList.UNUSED_DAYS / 30} months", style = MaterialTheme.typography.titleMedium)
                            Text("Together ${formatBytes(unused.sumOf { it.totalBytes ?: 0 })}. Tap to see them.", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
            item {
                OutlinedTextField(value = query, onValueChange = { query = it }, label = { Text("Search") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            }
            item {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    AppSort.entries.forEach { s -> FilterChip(selected = sort == s, onClick = { sort = s }, label = { Text(s.label) }) }
                    FilterChip(selected = onlyUnused, onClick = { onlyUnused = !onlyUnused }, label = { Text("Unused") })
                    FilterChip(selected = showSystem, onClick = { showSystem = !showSystem }, label = { Text("System apps") })
                }
            }
            item { Text("${shown.size} apps · ${formatBytes(shown.sumOf { it.totalBytes ?: 0 })}", style = MaterialTheme.typography.bodySmall) }
            items(shown, key = { it.packageName }) { app -> AppRow(app, now) { selected = app } }
        }
    }

    selected?.let { app ->
        AlertDialog(
            onDismissRequest = { selected = null },
            title = { Text(app.label) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(app.packageName + (app.versionName?.let { " · $it" } ?: ""), style = MaterialTheme.typography.bodySmall)
                    app.appBytes?.let { Text("App ${formatBytes(it)} · data ${formatBytes(app.dataBytes ?: 0)} · cache ${formatBytes(app.cacheBytes ?: 0)}") }
                    Text(AppList.lastUsedText(app.lastUsedAt, now).replaceFirstChar { it.uppercase() })
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        c.apps.launchIntent(app.packageName)?.let { launch -> TextButton(onClick = { context.startActivity(launch) }) { Text("Open") } }
                        TextButton(onClick = {
                            context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${app.packageName}")))
                        }) { Text("App info") }
                        TextButton(onClick = {
                            scope.launch {
                                val path = c.apps.exportApk(app)
                                Toast.makeText(context, path?.let { "Saved to $it" } ?: "Couldn't save the APK.", Toast.LENGTH_LONG).show()
                            }
                        }) { Text("Export APK") }
                    }
                }
            },
            confirmButton = {
                if (!app.isSystem) {
                    TextButton(onClick = {
                        selected = null
                        context.startActivity(Intent(Intent.ACTION_DELETE, Uri.parse("package:${app.packageName}")))
                    }) { Text("Uninstall") }
                }
            },
            dismissButton = { TextButton(onClick = { selected = null }) { Text("Close") } },
        )
    }
}

@Composable
private fun AppRow(app: AppInfo, now: Long, onClick: () -> Unit) {
    val context = LocalContext.current
    val c = remember { MediaAgentApp.container(context) }
    var icon by remember(app.packageName) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(app.packageName) { icon = withContext(Dispatchers.IO) { c.apps.icon(app.packageName)?.asImageBitmap() } }
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        icon?.let { Image(it, contentDescription = null, modifier = Modifier.size(40.dp)) } ?: Box(Modifier.size(40.dp))
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(app.label, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(AppList.lastUsedText(app.lastUsedAt, now) + if (app.isSystem) " · system" else "", style = MaterialTheme.typography.bodySmall)
        }
        app.totalBytes?.let { Text(formatBytes(it), style = MaterialTheme.typography.bodyMedium) }
    }
}
