package com.jarrecky.mediaagent.ui.onboarding

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.jarrecky.mediaagent.MediaAgentApp
import com.jarrecky.mediaagent.ui.Permissions
import com.jarrecky.mediaagent.work.WorkScheduler
import kotlinx.coroutines.launch

@Composable
fun OnboardingScreen(onDone: () -> Unit) {
    val context = LocalContext.current
    val container = remember { MediaAgentApp.container(context) }
    val scope = rememberCoroutineScope()
    // Bumped on resume so the checkmarks refresh after returning from system settings.
    var refresh by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) { refresh++; onPauseOrDispose { } }

    val mediaGranted = remember(refresh) { Permissions.granted(context, Permissions.media) }
    val notifGranted = remember(refresh) { Permissions.granted(context, Permissions.notifications) }
    val manageMedia = remember(refresh) { container.actions.canManageMediaWithoutAsking() }

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { refresh++ }

    Column(
        Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text("Media Agent", style = MaterialTheme.typography.headlineLarge)
        Text(
            "Set it up once and it works in the background: it spots trips and events in your photos, " +
                "then asks you whether to make an album, drop blurry or duplicate shots, and shrink videos " +
                "overnight while your phone charges. Nothing leaves your phone.",
            style = MaterialTheme.typography.bodyLarge,
        )

        Step(
            done = mediaGranted,
            title = "Photos and videos",
            text = "Needed to find events. Choose \"Allow all\"; the location permission lets the app read where each photo was taken.",
            action = "Allow",
            onClick = { launcher.launch(Permissions.media) },
        )
        if (Permissions.notifications.isNotEmpty()) {
            Step(
                done = notifGranted,
                title = "Notifications",
                text = "So the app can tell you when it found an event.",
                action = "Allow",
                onClick = { launcher.launch(Permissions.notifications) },
            )
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Step(
            done = manageMedia,
            title = "Media management (optional)",
            text = "Lets the app move files into albums and to the trash after you confirm in the app, without an extra system dialog each time.",
            action = "Open settings",
            onClick = {
                context.startActivity(
                    Intent(Settings.ACTION_REQUEST_MANAGE_MEDIA, Uri.parse("package:${context.packageName}")),
                )
            },
        )

        Spacer(Modifier.height(8.dp))
        Button(
            enabled = mediaGranted,
            modifier = Modifier.fillMaxWidth(),
            onClick = {
                scope.launch {
                    container.settings.update { it.copy(onboardingDone = true) }
                    val s = container.settings.current()
                    WorkScheduler.schedulePeriodic(context, s.compressOnlyWhenIdle)
                    WorkScheduler.scanNow(context)
                    if (s.aiEnabled) WorkScheduler.downloadModels(context)
                    onDone()
                }
            },
        ) { Text("Start") }
        Text(
            "The first scan looks at the last 30 days. Older photos are then checked one month per day, " +
                "with at most 2 notifications a day about them. On Wi-Fi the app also downloads its " +
                "smart detection models once (about 100 MB); you can turn this off in Settings.",
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
private fun Step(done: Boolean, title: String, text: String, action: String, onClick: () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(
                if (done) Icons.Filled.CheckCircle else Icons.Filled.RadioButtonUnchecked,
                contentDescription = null,
                tint = if (done) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
            )
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(text, style = MaterialTheme.typography.bodyMedium)
                if (!done) OutlinedButton(onClick = onClick) { Text(action) }
            }
        }
    }
}
