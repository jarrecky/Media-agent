package com.jarrecky.mediaagent

import android.content.ContentUris
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import com.jarrecky.mediaagent.data.db.ReviewDecisionEntity
import com.jarrecky.mediaagent.domain.cleanup.CleanupRule
import com.jarrecky.mediaagent.work.WorkScheduler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * "Share → Media Agent: temporary" from any gallery: marks the shared photos as taken only
 * for a moment. After the set number of days the app asks whether to remove them. No screen
 * of its own: it shows a short message and closes.
 */
class MarkTemporaryActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val uris = sharedUris(intent)
        val c = MediaAgentApp.container(this)
        lifecycleScope.launch {
            val ids = withContext(Dispatchers.IO) { uris.mapNotNull(::mediaIdOf).distinct() }
            if (ids.isNotEmpty()) {
                val now = System.currentTimeMillis()
                c.db.reviewDecisions().upsert(ids.map { ReviewDecisionEntity(it, CleanupRule.TEMPORARY.name, "MARKED", now) })
                // Photos taken a moment ago may not be known to the app yet; a scan picks them up.
                WorkScheduler.scanNow(this@MarkTemporaryActivity)
            }
            val days = c.settings.current().temporaryDays
            val message = when {
                ids.isEmpty() -> "These photos can't be marked: share them from the phone's gallery, not from the cloud."
                ids.size < uris.size -> "Marked ${ids.size} of ${uris.size} as temporary. You'll be asked about them in $days days."
                else -> "Marked ${ids.size} as temporary. You'll be asked about them in $days days."
            }
            Toast.makeText(this@MarkTemporaryActivity, message, Toast.LENGTH_LONG).show()
            finish()
        }
    }

    private fun sharedUris(intent: Intent): List<Uri> = when (intent.action) {
        Intent.ACTION_SEND -> listOfNotNull(
            if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            else @Suppress("DEPRECATION") intent.getParcelableExtra(Intent.EXTRA_STREAM),
        )
        Intent.ACTION_SEND_MULTIPLE ->
            if (Build.VERSION.SDK_INT >= 33) intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
            else @Suppress("DEPRECATION") intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM).orEmpty()
        else -> emptyList()
    }

    /** Galleries usually share MediaStore links; document links can be converted. Cloud items can't. */
    private fun mediaIdOf(uri: Uri): Long? {
        if (uri.authority == MediaStore.AUTHORITY) return runCatching { ContentUris.parseId(uri) }.getOrNull()?.takeIf { it > 0 }
        return runCatching { MediaStore.getMediaUri(this, uri)?.let(ContentUris::parseId) }.getOrNull()
    }
}
