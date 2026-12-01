package com.media.companion

import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

/**
 * Safety net that makes the auto-reply independent of "how many days it has been running".
 * Every ~15 minutes (WorkManager survives battery saver, Doze and reboots) it:
 *  1. tries to bring the monitor service back if the phone stopped it,
 *  2. answers any call that arrived while the service was down,
 *  3. refreshes the rules from Media.
 */
class WatchdogWorker(context: Context, params: WorkerParameters) : Worker(context, params) {

    override fun doWork(): Result {
        val ctx = applicationContext
        val cfg = Config(ctx)
        if (!cfg.isConfigured()) return Result.success()

        if (!CallMonitorService.isRunning) {
            // Android may refuse to start a foreground service from the background — that is fine,
            // the catch-up below still sends the replies.
            runCatching {
                val svc = Intent(ctx, CallMonitorService::class.java)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) ctx.startForegroundService(svc)
                else ctx.startService(svc)
            }
        }
        runCatching { cfg.sync(timeoutMs = 8000) }
        runCatching { CallCatchUp.run(ctx, viaService = false) }
        return Result.success()
    }

    companion object {
        private const val NAME = "media_watchdog"

        fun schedule(context: Context) {
            runCatching {
                val req = PeriodicWorkRequestBuilder<WatchdogWorker>(15, TimeUnit.MINUTES).build()
                WorkManager.getInstance(context)
                    .enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.KEEP, req)
            }
        }
    }
}
