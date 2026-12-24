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
        // Alarms are cleared on reboot even if the saved due time looks valid.
        Watchdog.arm(context)
        Scheduler.ensureScheduled(context)
        // Best-effort foreground recovery, with a delayed scan as the fallback if Android
        // denies a background service start. The current app targets API 34.
        Scheduler.ensureService(context)
        Scheduler.scanSoon(context)
    }
}
