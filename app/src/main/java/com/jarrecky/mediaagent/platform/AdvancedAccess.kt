package com.jarrecky.mediaagent.platform

import android.app.AppOpsManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.os.Process
import android.provider.Settings

/**
 * The two special accesses some features need. Both are switched on by the user in Android's
 * settings; the app only opens the right page.
 * - "All files access": the whole shared storage (not only photos and videos), e.g. for the
 *   storage analysis, leftovers of uninstalled apps, duplicate files, the app's own recycle bin
 *   and cleanups that run on a schedule.
 * - "Usage access": app sizes, cache sizes and when each app was last used.
 */
object AdvancedAccess {
    fun hasAllFiles(): Boolean = Environment.isExternalStorageManager()

    fun allFilesIntent(context: Context): Intent =
        Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:${context.packageName}"))

    fun hasUsageAccess(context: Context): Boolean {
        val ops = context.getSystemService(AppOpsManager::class.java)
        return ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName) ==
            AppOpsManager.MODE_ALLOWED
    }

    fun usageAccessIntent(context: Context): Intent =
        Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS, Uri.parse("package:${context.packageName}"))
}
