/*
 * Easy TV — a large-print IPTV player derived from OpenTV (https://github.com/opentvproject/opentv).
 * Portions Copyright (C) 2026 The OpenTV Contributors.
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.easytv.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.IntentCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Downloads a new Easy TV and installs it over the current one.
 *
 * It streams the download straight into Android's package installer, so nothing is saved to
 * storage. On newer Android (12+) an app updating itself can skip the confirmation screen
 * after its first self-update. Elsewhere Android shows its own "Install" screen, and the
 * viewer presses Install once.
 */
class Updater(private val http: OkHttpClient) {

    /** Android 8+ needs a one-time "allow Easy TV to install apps" switch. */
    fun canInstall(context: Context): Boolean =
        Build.VERSION.SDK_INT < 26 || context.packageManager.canRequestPackageInstalls()

    /** Opens the settings page holding that switch (falls back to the main settings screen). */
    fun openInstallPermissionSettings(context: Context) {
        val direct = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val fallback = Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(direct) }.onFailure { runCatching { context.startActivity(fallback) } }
    }

    /** Downloads and hands the app to Android to install. [onProgress] gets 0f..1f, or -1f if unknown. */
    suspend fun install(
        context: Context,
        update: UpdateChecker.Update,
        onProgress: (Float) -> Unit,
    ) = withContext(Dispatchers.IO) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            if (Build.VERSION.SDK_INT >= 31) {
                setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            }
        }
        val sessionId = installer.createSession(params)
        val session = installer.openSession(sessionId)
        try {
            val request = Request.Builder().url(update.apkUrl).header("User-Agent", "EasyTV").build()
            http.newCall(request).execute().use { response ->
                if (!response.isSuccessful) error("Download failed (${response.code})")
                val body = response.body ?: error("Empty download")
                val total = if (update.sizeBytes > 0) update.sizeBytes else body.contentLength()
                session.openWrite("EasyTV.apk", 0, if (total > 0) total else -1).use { out ->
                    val input = body.byteStream()
                    val buffer = ByteArray(64 * 1024)
                    var written = 0L
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        out.write(buffer, 0, read)
                        written += read
                        onProgress(if (total > 0) written.toFloat() / total else -1f)
                    }
                    session.fsync(out)
                }
            }
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
            val callback = PendingIntent.getBroadcast(
                context,
                sessionId,
                Intent(context, InstallResultReceiver::class.java),
                flags,
            )
            session.commit(callback.intentSender)
        } catch (e: Exception) {
            runCatching { session.abandon() }
            throw e
        } finally {
            session.close()
        }
    }

    companion object {
        /** Set when Android reports that an install failed, so the screen can say so. */
        val installFailure = MutableStateFlow<String?>(null)
    }
}

/**
 * Hears back from Android's installer. If Android wants the viewer to confirm, this shows its
 * confirmation screen. On success Android replaces the app, which closes it.
 */
class InstallResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirm = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)
                if (confirm != null) {
                    confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    runCatching { context.startActivity(confirm) }
                }
            }
            PackageInstaller.STATUS_SUCCESS -> Unit
            PackageInstaller.STATUS_FAILURE_ABORTED -> Updater.installFailure.value = "The update was cancelled."
            PackageInstaller.STATUS_FAILURE_CONFLICT, PackageInstaller.STATUS_FAILURE_INCOMPATIBLE ->
                Updater.installFailure.value =
                    "This update can't be installed over the current Easy TV. Please ask for help."
            PackageInstaller.STATUS_FAILURE_STORAGE ->
                Updater.installFailure.value = "There isn't enough space on this device for the update."
            else -> Updater.installFailure.value = "The update didn't install. Please try again later."
        }
    }
}
