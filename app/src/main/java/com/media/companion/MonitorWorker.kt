package com.media.companion

import android.content.Context
import androidx.work.Worker
import androidx.work.WorkerParameters

/**
 * The WorkManager safety net. Runs about every 15 minutes (and after every call), whether or
 * not the foreground service is alive. It does the same full pass as the alarm watchdog
 * (see Watchdog.runPass): refresh rules, restart the service, scan calls, heartbeat, upload
 * queued reports, check for an update. Having both means Battery Saver would have to defer
 * WorkManager AND the alarm to stop the app.
 */
class MonitorWorker(ctx: Context, params: WorkerParameters) : Worker(ctx, params) {
    override fun doWork(): Result {
        val app = applicationContext
        if (!Config(app).isConfigured()) return Result.success()
        Watchdog.runPass(app)
        // Keep the alarm chain alive too (a no-op while one is already armed).
        Watchdog.ensureArmed(app)
        return Result.success()
    }
}
