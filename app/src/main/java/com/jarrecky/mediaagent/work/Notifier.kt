package com.jarrecky.mediaagent.work

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.jarrecky.mediaagent.MainActivity
import com.jarrecky.mediaagent.R
import com.jarrecky.mediaagent.data.db.EventEntity
import com.jarrecky.mediaagent.domain.cleanup.CleanupRule
import com.jarrecky.mediaagent.ui.formatBytes
import com.jarrecky.mediaagent.ui.formatDateRange

class Notifier(private val context: Context) {

    fun createChannels() {
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_EVENTS, "Detected events", NotificationManager.IMPORTANCE_DEFAULT)
                .apply { description = "Asks what to do with the photos and videos of a trip or event" },
        )
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_REVIEW, "Ready for review", NotificationManager.IMPORTANCE_DEFAULT)
                .apply { description = "Old videos the app compressed automatically and that wait for you to check them" },
        )
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_COMPRESSION, "Video compression", NotificationManager.IMPORTANCE_LOW)
                .apply { description = "Progress and results of compressing videos overnight" },
        )
    }

    fun notifyEvent(event: EventEntity): Boolean {
        val text = buildString {
            append(formatDateRange(event.startAt, event.endAt))
            append(" · ${event.photoCount} photos")
            if (event.videoCount > 0) append(", ${event.videoCount} videos (${formatBytes(event.videoBytes)})")
        }
        val notification = NotificationCompat.Builder(context, CHANNEL_EVENTS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("New event found: ${event.title}")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText("$text\nTap to choose an album, clean up blurry shots and shrink videos."))
            .setContentIntent(openApp(MainActivity.EXTRA_EVENT_ID, event.id, event.id.toInt()))
            .setAutoCancel(true)
            .build()
        return post(NOTIFICATION_EVENT_BASE + event.id.toInt(), notification)
    }

    fun notifyCompressionFinished(compressed: Int, kept: Int, savedBytes: Long) {
        val title = when {
            compressed == 0 -> "$kept ${plural(kept, "video")} kept as they were"
            kept == 0 -> "Compressed $compressed ${plural(compressed, "video")}"
            else -> "Compressed $compressed ${plural(compressed, "video")}, kept $kept as they were"
        }
        val text = if (compressed > 0) "Tap to move the originals to trash and free ${formatBytes(savedBytes)}"
        else "Compressing would not have saved space. Tap for details."
        val notification = NotificationCompat.Builder(context, CHANNEL_COMPRESSION)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(openApp(MainActivity.EXTRA_OPEN_CLEANUP, 1, REQUEST_CLEANUP))
            .setAutoCancel(true)
            .build()
        post(NOTIFICATION_COMPRESSION_DONE, notification)
    }

    fun scanning() =
        NotificationCompat.Builder(context, CHANNEL_COMPRESSION)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Looking for events in your photos")
            .setOngoing(true)
            .setSilent(true)
            .setProgress(0, 0, true)
            .build()

    fun modelDownload() =
        NotificationCompat.Builder(context, CHANNEL_COMPRESSION)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Downloading smart detection models")
            .setContentText("About 100 MB, once. Everything runs on your phone.")
            .setOngoing(true)
            .setSilent(true)
            .setProgress(0, 0, true)
            .build()

    fun notifyOldVideosReady(count: Int, savedBytes: Long) {
        val title = "I reduced the size of $count old ${plural(count, "video")}"
        val text = "Saved ${formatBytes(savedBytes)}. Tap to check them: keep, undo, delete or pick another level."
        val notification = NotificationCompat.Builder(context, CHANNEL_REVIEW)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(openApp(MainActivity.EXTRA_OPEN_OLD_VIDEOS, 1, REQUEST_OLD_VIDEOS))
            .setAutoCancel(true)
            .build()
        post(NOTIFICATION_OLD_VIDEOS, notification)
    }

    /** "23 old screenshots to review" and similar, for the library-wide cleanup rules. */
    fun notifyCleanup(rule: CleanupRule, count: Int, bytes: Long): Boolean {
        val title = when (rule) {
            CleanupRule.SCREENSHOTS -> "$count old ${plural(count, "screenshot")} to review"
            CleanupRule.TEMPORARY -> "$count temporary ${plural(count, "photo")} can go"
            CleanupRule.DUPLICATES -> "$count exact ${plural(count, "copy", "copies")} of photos or videos found"
            CleanupRule.MOTION_PHOTOS -> "$count old motion ${plural(count, "photo")} could be slimmed"
            CleanupRule.OLD_PHOTOS -> "$count old ${plural(count, "photo")} could take less space"
        }
        val text = "${formatBytes(bytes)} could be freed. Tap to check them; nothing is removed without you."
        val notification = NotificationCompat.Builder(context, CHANNEL_REVIEW)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(openAppWithRule(rule))
            .setAutoCancel(true)
            .build()
        return post(NOTIFICATION_CLEANUP_BASE + rule.ordinal, notification)
    }

    private fun openAppWithRule(rule: CleanupRule): PendingIntent {
        val intent = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .putExtra(MainActivity.EXTRA_OPEN_CLEANUP_RULE, rule.name)
        return PendingIntent.getActivity(context, REQUEST_CLEANUP_RULE_BASE + rule.ordinal, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    fun notifyAutoCleanup(count: Int, bytes: Long) {
        val notification = NotificationCompat.Builder(context, CHANNEL_REVIEW)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Scheduled cleanup freed ${formatBytes(bytes)}")
            .setContentText("Moved $count items to the recycle bin. Tap to see them in History; anything can be put back for 30 days.")
            .setStyle(NotificationCompat.BigTextStyle().bigText("Moved $count items to the recycle bin. Tap to see them in History; anything can be put back for 30 days."))
            .setContentIntent(openApp(MainActivity.EXTRA_OPEN_HISTORY, 1, REQUEST_HISTORY))
            .setAutoCancel(true)
            .build()
        post(NOTIFICATION_AUTO_CLEANUP, notification)
    }

    fun notifyAutoCleanupNeedsAccess() {
        val notification = NotificationCompat.Builder(context, CHANNEL_REVIEW)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Scheduled cleanup didn't run")
            .setContentText("It needs \"All files access\" to move files to the recycle bin. Tap to open Settings.")
            .setContentIntent(openApp(MainActivity.EXTRA_OPEN_SETTINGS, 1, REQUEST_SETTINGS))
            .setAutoCancel(true)
            .build()
        post(NOTIFICATION_AUTO_CLEANUP, notification)
    }

    fun slimProgress(what: String, current: Int, total: Int) =
        NotificationCompat.Builder(context, CHANNEL_COMPRESSION)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("$what ($current/$total)")
            .setContentText("While the phone charges. Undo in History for ${com.jarrecky.mediaagent.data.log.BACKUP_DAYS} days.")
            .setOngoing(true)
            .setSilent(true)
            .setProgress(total, current, false)
            .build()

    fun notifySlimDone(title: String, text: String) {
        val notification = NotificationCompat.Builder(context, CHANNEL_REVIEW)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(openApp(MainActivity.EXTRA_OPEN_HISTORY, 1, REQUEST_HISTORY))
            .setAutoCancel(true)
            .build()
        post(NOTIFICATION_SLIM_DONE, notification)
    }

    fun compressionProgress(current: Int, total: Int, name: String) =
        NotificationCompat.Builder(context, CHANNEL_COMPRESSION)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Compressing videos ($current/$total)")
            .setContentText(name)
            .setOngoing(true)
            .setSilent(true)
            .setProgress(total, current - 1, false)
            .build()

    fun cancelEvent(eventId: Long) = NotificationManagerCompat.from(context).cancel(NOTIFICATION_EVENT_BASE + eventId.toInt())

    fun cancelAll() = NotificationManagerCompat.from(context).cancelAll()

    private fun plural(n: Int, word: String, many: String = "${word}s") = if (n == 1) word else many

    private fun openApp(extra: String, value: Long, requestCode: Int): PendingIntent {
        val intent = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .putExtra(extra, value)
        return PendingIntent.getActivity(context, requestCode, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    private fun post(id: Int, notification: android.app.Notification): Boolean {
        val granted = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        if (!granted || !NotificationManagerCompat.from(context).areNotificationsEnabled()) return false
        NotificationManagerCompat.from(context).notify(id, notification)
        return true
    }

    companion object {
        const val CHANNEL_EVENTS = "events"
        const val CHANNEL_COMPRESSION = "compression"
        const val CHANNEL_REVIEW = "review"
        const val NOTIFICATION_COMPRESSION_PROGRESS = 1
        const val NOTIFICATION_COMPRESSION_DONE = 2
        const val NOTIFICATION_MODEL_DOWNLOAD = 3
        const val NOTIFICATION_SCAN = 4
        const val NOTIFICATION_OLD_VIDEOS = 5
        const val NOTIFICATION_AUTO_CLEANUP = 6
        const val NOTIFICATION_SLIM_PROGRESS = 7
        const val NOTIFICATION_SLIM_DONE = 8
        private const val REQUEST_HISTORY = -3
        private const val REQUEST_SETTINGS = -4
        private const val NOTIFICATION_CLEANUP_BASE = 100
        private const val REQUEST_CLEANUP_RULE_BASE = -100
        private const val REQUEST_OLD_VIDEOS = -2
        private const val NOTIFICATION_EVENT_BASE = 1000
        private const val REQUEST_CLEANUP = -1
    }
}
