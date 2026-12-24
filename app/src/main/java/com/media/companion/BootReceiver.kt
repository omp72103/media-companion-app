package com.media.companion

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Brings the monitor back after a reboot, a dead battery, or an app update (including
 * our own self-update). This receiver is declared in the manifest — previously it was
 * not, so after any restart nothing ran until someone opened the app by hand.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            "android.intent.action.QUICKBOOT_POWERON",
            "com.htc.intent.action.QUICKBOOT_POWERON" -> Unit
            else -> return
        }
        val cfg = Config(context)
        if (!cfg.isConfigured() || !cfg.consentGiven() || !cfg.monitorWanted()) return
        Scheduler.ensureScheduled(context)
        // Android restricts dataSync foreground-service starts from boot on newer releases.
        // Use scheduled recovery rather than assuming the service can start at boot.
        // Pick up calls that came in while the phone was off / the app was being updated.
        Scheduler.scanSoon(context)
    }
}
