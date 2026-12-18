package com.media.companion

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import java.io.File

/** Receives the outcome of a self-update install from Android's package installer. */
class InstallResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val cfg = Config(context)
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val detail = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()

        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                // Android wants a tap (normal for the first update, and on some phone brands always).
                @Suppress("DEPRECATION")
                val confirm: Intent? = if (Build.VERSION.SDK_INT >= 33)
                    intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                else intent.getParcelableExtra(Intent.EXTRA_INTENT)
                cfg.updateNote = "Update ready — tap Install when Android asks."
                if (confirm != null) {
                    confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    if (MainActivity.foreground) {
                        runCatching { context.startActivity(confirm) }
                    } else {
                        val tap = PendingIntent.getActivity(
                            context, 8, confirm, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
                        UpdateManager.notify(context, 2002, "Media Companion update ready",
                            "Tap to install the new version.", tap)
                    }
                }
            }
            PackageInstaller.STATUS_SUCCESS -> {
                cfg.updateNote = "Updated successfully."
                File(context.cacheDir, "updates").listFiles()?.forEach { it.delete() }
            }
            else -> {
                val d = detail.lowercase()
                cfg.updateNote = when {
                    "incompatible" in d || "signature" in d || "signatures" in d ->
                        "Update was signed with a different key. Uninstall the app once and install the latest APK from the download page."
                    status == PackageInstaller.STATUS_FAILURE_STORAGE -> "Update failed: not enough storage."
                    status == PackageInstaller.STATUS_FAILURE_BLOCKED -> "Update was blocked by the phone (Play Protect or a security app)."
                    status == PackageInstaller.STATUS_FAILURE_ABORTED -> "Update was cancelled."
                    else -> "Update failed (${detail.take(80).ifEmpty { "code $status" }})."
                }
                File(context.cacheDir, "updates").listFiles()?.forEach { it.delete() }
            }
        }
    }
}
