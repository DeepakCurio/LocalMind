package dev.localmind.data.files

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings

/**
 * All-files access, as a real check rather than a stored flag.
 *
 * The project folder normally arrives through the Storage Access Framework, which
 * grants exactly one tree and is the right default. It is not enough for every
 * folder: a project inside `Download/` or under `Android/data` on some OEM builds
 * lists as empty through SAF, and the Project screen then shows "0 files" for a
 * folder that plainly has files in it.
 *
 * This permission is special access. It is never requested at launch and there is
 * no automatic prompt: the user taps a row in Settings, this class reports whether
 * it is granted, and the system screen does the granting. A stored boolean would
 * drift the moment the user revoked it in system settings, so the answer always
 * comes from the platform.
 */
object StorageAccess {

    /** True when the app may read the shared storage tree directly. */
    fun hasAllFiles(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching { Environment.isExternalStorageManager() }.getOrDefault(false)
        } else {
            false
        }

    /**
     * The system screen for this app's all-files access.
     *
     * Falls back to the general list when the per-app screen is unavailable, which
     * happens on a few OEM builds.
     */
    fun allFilesIntent(context: Context): Intent {
        val perApp = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION)
            .setData(Uri.parse("package:${context.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val resolvable = context.packageManager.resolveActivity(perApp, 0) != null
        return if (resolvable) {
            perApp
        } else {
            Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    /** A one-line status for the settings row. */
    fun describe(): String = if (hasAllFiles()) "Granted" else "Not granted"
}
