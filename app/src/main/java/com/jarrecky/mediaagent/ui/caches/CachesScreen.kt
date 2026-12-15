@file:OptIn(ExperimentalMaterial3Api::class)

package com.jarrecky.mediaagent.ui.caches

import android.content.Intent
import android.net.Uri
import android.os.storage.StorageManager
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.jarrecky.mediaagent.MediaAgentApp
import com.jarrecky.mediaagent.domain.apps.AppInfo
import com.jarrecky.mediaagent.domain.apps.Caches
import com.jarrecky.mediaagent.platform.AdvancedAccess
import com.jarrecky.mediaagent.ui.formatBytes

/**
 * App caches: what each app keeps as cache, and Android's own "clear all app caches" window.
 * Without root Android doesn't let one app clear another's cache directly; this system window
 * is the supported way, and it needs "All files access".
 */
@Composable
fun CachesScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val c = remember { MediaAgentApp.container(context) }
    var apps by remember { mutableStateOf<List<AppInfo>?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) { refresh++; onPauseOrDispose { } }
    LaunchedEffect(refresh) { apps = c.apps.load() }
    val usage = remember(refresh) { AdvancedAccess.hasUsageAccess(context) }
    val allFiles = remember(refresh) { AdvancedAccess.hasAllFiles() }
    var totalBefore by remember { mutableStateOf<Long?>(null) }
    // Total before the last "clear all", to report what was freed once the list is recounted.
    var lastBefore by remember { mutableStateOf<Long?>(null) }

    val clearAll = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        val before = totalBefore ?: return@rememberLauncherForActivityResult
        totalBefore = null
        // Recount; the effect below reports what was freed.
        lastBefore = before
        refresh++
    }
    LaunchedEffect(apps) {
        val before = lastBefore ?: return@LaunchedEffect
        val now = apps?.let { Caches.summary(it).second } ?: return@LaunchedEffect
        lastBefore = null
        Toast.makeText(context, "Freed ${formatBytes((before - now).coerceAtLeast(0))}.", Toast.LENGTH_LONG).show()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("App caches") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") } },
            )
        },
    ) { padding ->
        val all = apps
        if (all == null) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            return@Scaffold
        }
        val (listed, total) = Caches.summary(all)
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (!usage) {
                            Text("Cache sizes need usage access.", style = MaterialTheme.typography.bodyMedium)
                            OutlinedButton(onClick = { context.startActivity(AdvancedAccess.usageAccessIntent(context)) }) { Text("Allow usage access") }
                        } else {
                            Text("Apps keep ${formatBytes(total)} as cache", style = MaterialTheme.typography.titleMedium)
                        }
                        Text(
                            "Caches are temporary copies apps make to work faster; apps rebuild them when needed, so " +
                                "clearing them loses nothing (an app may load a bit slower once).",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        if (allFiles) {
                            Button(onClick = {
                                totalBefore = total
                                clearAll.launch(Intent(StorageManager.ACTION_CLEAR_APP_CACHE))
                            }) { Text("Clear all app caches") }
                        } else {
                            Text("Clearing all caches at once needs all files access.", style = MaterialTheme.typography.bodySmall)
                            OutlinedButton(onClick = { context.startActivity(AdvancedAccess.allFilesIntent(context)) }) { Text("Allow all files access") }
                        }
                    }
                }
            }
            if (listed.isNotEmpty()) {
                item { Text("Largest caches · tap \"App info\" to clear one app", style = MaterialTheme.typography.titleSmall) }
            }
            items(listed, key = { it.packageName }) { app ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(app.label, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(formatBytes(app.cacheBytes ?: 0), style = MaterialTheme.typography.bodySmall)
                    }
                    TextButton(onClick = {
                        context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${app.packageName}")))
                    }) { Text("App info") }
                }
            }
        }
    }
}
