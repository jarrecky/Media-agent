package com.jarrecky.mediaagent.ui

import android.app.PendingIntent
import android.content.Context
import android.widget.Toast
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.IntentSenderRequest
import com.jarrecky.mediaagent.platform.MediaActions

/**
 * Shows Android's confirmation dialog for changing or trashing the user's files. If Android
 * refuses to create or show it, the user gets a message saying why and [onFailed] runs: the app
 * never closes because of it.
 */
fun launchConsent(
    context: Context,
    launcher: ActivityResultLauncher<IntentSenderRequest>,
    onFailed: () -> Unit,
    build: () -> PendingIntent,
) {
    try {
        launcher.launch(IntentSenderRequest.Builder(build().intentSender).build())
    } catch (e: MediaActions.NothingLeft) {
        Toast.makeText(context, "These files are no longer on the phone. Nothing was changed.", Toast.LENGTH_LONG).show()
        onFailed()
    } catch (e: Exception) {
        Toast.makeText(context, "Android didn't accept the request (${e.javaClass.simpleName}: ${e.message}). Nothing was changed.", Toast.LENGTH_LONG).show()
        onFailed()
    }
}
