package com.media.companion

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Second, independent safety net next to WorkManager.
 *
 * Battery Saver and OEM battery managers (ColorOS / OPPO, Realme, Vivo, Xiaomi, Samsung…)
 * freeze or delay WorkManager jobs and kill the foreground service. An AlarmManager alarm set
 * with setAndAllowWhileIdle is still delivered while Battery Saver / Doze is on, and the
 * receiver wakes the app even if its process was killed. Every alarm runs one full safety
 * pass and then arms the next one, so the chain keeps going by itself.
 *
 * It needs no extra permission (it is deliberately NOT an exact alarm).
 */
object Watchdog {
    private const val REQ = 7731
    private const val INTERVAL_MS = 10 * 60_000L

    private fun pending(app: Context): PendingIntent =
        PendingIntent.getBroadcast(
            app, REQ, Intent(app, WatchdogReceiver::class.java).setAction("com.media.companion.WATCHDOG"),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

    /** Arms the next alarm [delayMs] from now (replaces any alarm already armed). */
    fun arm(ctx: Context, delayMs: Long = INTERVAL_MS) {
        runCatching {
            val app = ctx.applicationContext
            val due = System.currentTimeMillis() + delayMs
            val am = app.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, due, pending(app))
            Config(app).watchdogDueAt = due
        }
    }

    /** Arms the alarm only if none is pending (never pushes an armed alarm further out). */
    fun ensureArmed(ctx: Context) {
        val cfg = Config(ctx.applicationContext)
        if (!cfg.isConfigured() || !cfg.consentGiven() || !cfg.monitorWanted()) return
        val now = System.currentTimeMillis()
        val due = cfg.watchdogDueAt
        // Missing, already past (the alarm was lost, e.g. after a reboot) or absurdly far away.
        // A persisted timestamp is not proof an alarm survived device reboot.
        // Replacing our single PendingIntent is safe and avoids duplicate alarms.
        val app = ctx.applicationContext
        val active = PendingIntent.getBroadcast(
            app, REQ, Intent(app, WatchdogReceiver::class.java).setAction("com.media.companion.WATCHDOG"),
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
        )
        if (active == null || due <= now || due > now + INTERVAL_MS + 60_000L) arm(ctx)
    }

    /** Just the part that sends replies: scan the call log (used right after a call ends). */
    fun runPassQuick(ctx: Context) {
        val app = ctx.applicationContext
        val cfg = Config(app)
        if (!cfg.isConfigured() || !cfg.consentGiven() || !cfg.monitorWanted()) return
        runCatching { CallScanner.scan(app) }
        runCatching { WhatsAppOutbox.drain(app) }
    }

    /**
     * One full safety pass. Blocking: call from a background thread or a worker.
     * Order matters: fresh rules first (so an owner's new block-list applies before anything is
     * sent), then the call scan (the part that actually sends SMS), then reporting.
     */
    fun runPass(ctx: Context) {
        val app = ctx.applicationContext
        val cfg = Config(app)
        if (!cfg.isConfigured()) return
        try {
            if (System.currentTimeMillis() - cfg.lastSyncAt() > 8 * 60_000L) cfg.sync(timeoutMs = 8000)
            if (cfg.consentGiven() && cfg.monitorWanted()) {
                Scheduler.ensureService(app)
                CallScanner.scan(app)
                WhatsAppOutbox.drain(app)
            }
            cfg.lastPassAt = System.currentTimeMillis()
            cfg.heartbeat()
            Outbox.flush(app, cfg)
            UpdateManager.checkIfDue(app)
        } catch (e: Exception) {
            // Never break the chain — the next alarm / worker run is already scheduled.
        }
    }
}

/** Receives the watchdog alarm: re-arms first (so the chain never breaks), then runs a pass. */
class WatchdogReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext
        val cfg = Config(app)
        if (!cfg.isConfigured() || !cfg.consentGiven() || !cfg.monitorWanted()) return
        Watchdog.arm(app)
        val pending = goAsync()
        Thread {
            try { Watchdog.runPass(app) } finally { pending.finish() }
        }.start()
    }
}
