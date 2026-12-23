package com.media.companion

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit

/**
 * The "watchdog": schedules background work that keeps the app alive and reporting even
 * when Android has killed the foreground service. WorkManager survives reboots and
 * force-stops of the process; it is the one thing phones reliably still run.
 */
object Scheduler {
    private const val PERIODIC = "media_monitor_periodic"
    private const val ONCE = "media_monitor_once"

    /** Every ~15 minutes (Android's minimum): restart service, scan calls, heartbeat, upload queue, update check. */
    fun ensureScheduled(ctx: Context) {
        runCatching {
            val req = PeriodicWorkRequestBuilder<MonitorWorker>(15, TimeUnit.MINUTES).build()
            // UPDATE keeps one schedule and replaces it with this definition after an app update.
            WorkManager.getInstance(ctx.applicationContext)
                .enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.UPDATE, req)
        }
        // Second, independent safety net that Battery Saver does not defer (see Watchdog).
        Watchdog.ensureArmed(ctx)
    }

    /**
     * Runs one extra pass a few seconds from now (after a call ends, after boot…). The short
     * delay matters: Android writes the call-log row a moment AFTER the call ends, so a scan
     * that ran instantly could find nothing and the call would wait for the next 15-min pass.
     */
    fun scanSoon(ctx: Context) {
        runCatching {
            val req = OneTimeWorkRequestBuilder<MonitorWorker>()
                .setConstraints(Constraints.NONE)
                .setInitialDelay(10, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(ctx.applicationContext)
                .enqueueUniqueWork(ONCE, ExistingWorkPolicy.APPEND_OR_REPLACE, req)
        }
    }

    /**
     * Starts the foreground service if the owner wants monitoring and it isn't running.
     * Android 12+ forbids starting a foreground service from the background unless the app is
     * exempt from battery optimisation — in that case this simply fails quietly and the
     * worker keeps doing the job (scan + upload) without the service.
     */
    fun ensureService(ctx: Context) {
        val app = ctx.applicationContext
        val cfg = Config(app)
        if (!cfg.isConfigured() || !cfg.consentGiven() || !cfg.monitorWanted()) return
        if (CallMonitorService.isRunning) return
        runCatching {
            ContextCompat.startForegroundService(app, Intent(app, CallMonitorService::class.java))
        }
    }
}
