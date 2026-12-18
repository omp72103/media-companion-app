package com.media.companion

import android.content.Context
import androidx.work.Worker
import androidx.work.WorkerParameters

/**
 * The safety net. Runs about every 15 minutes (and after every call), whether or not the
 * foreground service is alive:
 *  1. restarts the monitor service if it died,
 *  2. scans the call log for anything it missed,
 *  3. tells Media "I'm alive" + health info (so the dashboard shows the true state),
 *  4. uploads reports that are queued from earlier network failures,
 *  5. checks for a new version of the app.
 */
class MonitorWorker(ctx: Context, params: WorkerParameters) : Worker(ctx, params) {
    override fun doWork(): Result {
        val app = applicationContext
        val cfg = Config(app)
        if (!cfg.isConfigured()) return Result.success()
        try {
            if (cfg.consentGiven() && cfg.monitorWanted()) {
                Scheduler.ensureService(app)
                CallScanner.scan(app)
            }
            // Refresh rules at most once an hour (the heartbeat below is the frequent ping).
            if (System.currentTimeMillis() - cfg.lastSyncAt() > 55 * 60_000L) cfg.sync(timeoutMs = 10000)
            Outbox.flush(app, cfg)
            cfg.heartbeat()
            UpdateManager.checkIfDue(app)
        } catch (e: Exception) {
            // Never fail the periodic chain — the next run is in 15 minutes.
        }
        return Result.success()
    }
}
