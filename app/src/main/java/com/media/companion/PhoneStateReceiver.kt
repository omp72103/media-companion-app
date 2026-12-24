package com.media.companion

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.telephony.TelephonyManager

/**
 * Registered in the manifest, so Android wakes the app for every phone-state change even
 * if the foreground service was killed. It records rings (for the outgoing-call check) and,
 * when a call ends, schedules an immediate call-log scan, so a missed call is still answered
 * even with the service dead.
 */
class PhoneStateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != TelephonyManager.ACTION_PHONE_STATE_CHANGED) return
        val cfg = Config(context)
        if (!cfg.isConfigured() || !cfg.consentGiven() || !cfg.monitorWanted()) return
        when (intent.getStringExtra(TelephonyManager.EXTRA_STATE)) {
            TelephonyManager.EXTRA_STATE_RINGING -> {
                // Only when the service isn't already recording rings itself (avoid double entries).
                if (!CallMonitorService.isRunning) cfg.recordRing(System.currentTimeMillis())
            }
            TelephonyManager.EXTRA_STATE_IDLE -> {
                Scheduler.ensureScheduled(context)
                Scheduler.ensureService(context)
                // The call-log row is written a moment after the call ends — scan shortly after.
                Scheduler.scanSoon(context)
                // Do not spend the receiver's short execution budget sleeping.
                // Scan immediately and let the delayed WorkManager job catch late call-log rows.
                val app = context.applicationContext
                val pending = goAsync()
                Thread {
                    try { Watchdog.runPassQuick(app) }
                    catch (_: Exception) { }
                    finally { pending.finish() }
                }.start()
            }
        }
    }
}
