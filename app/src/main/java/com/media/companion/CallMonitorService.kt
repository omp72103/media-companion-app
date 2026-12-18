package com.media.companion

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.database.ContentObserver
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.CallLog
import android.telephony.PhoneStateListener
import android.telephony.TelephonyCallback
import android.telephony.TelephonyManager
import java.util.concurrent.Executors

/**
 * Foreground service that watches the Android CallLog for new incoming calls.
 * The moment a missed/rejected call lands, it hands it to SmsEngine which
 * evaluates the rules, sends the SMS via the phone's own SIM, and reports to
 * the dashboard. Fully automatic after install — no user interaction.
 */
class CallMonitorService : Service() {

    companion object {
        /** Read by the setup screen's status panel to show if monitoring is live. */
        @Volatile var isRunning = false
    }

    private val executor = Executors.newSingleThreadExecutor()
    private var observer: ContentObserver? = null
    private lateinit var cfg: Config

    // ── Ring tracking ──
    // Some phones (Realme/Oppo/ColorOS) write their own call-log "type" codes,
    // so an OUTGOING call could be read as missed/rejected and get a reply.
    // We record every moment the phone actually RINGS: a call-log entry with
    // no ring around its start time was not an incoming call → outgoing.
    private var telephonyCallback: Any? = null
    private var phoneListener: PhoneStateListener? = null

    private fun onCallState(state: Int) {
        if (state == TelephonyManager.CALL_STATE_RINGING) cfg.recordRing(System.currentTimeMillis())
    }

    private fun startRingTracking() {
        if (telephonyCallback != null || phoneListener != null) return
        val tm = getSystemService(TelephonyManager::class.java) ?: return
        runCatching {
            if (android.os.Build.VERSION.SDK_INT >= 31) {
                val cb = object : TelephonyCallback(), TelephonyCallback.CallStateListener {
                    override fun onCallStateChanged(state: Int) = onCallState(state)
                }
                tm.registerTelephonyCallback(mainExecutor, cb)
                telephonyCallback = cb
            } else {
                @Suppress("DEPRECATION")
                val l = object : PhoneStateListener() {
                    @Deprecated("Deprecated in Java")
                    override fun onCallStateChanged(state: Int, phoneNumber: String?) = onCallState(state)
                }
                @Suppress("DEPRECATION") tm.listen(l, PhoneStateListener.LISTEN_CALL_STATE)
                phoneListener = l
            }
            cfg.ringTrackingSince = System.currentTimeMillis()
        }
    }

    private fun stopRingTracking() {
        val tm = getSystemService(TelephonyManager::class.java) ?: return
        runCatching {
            if (android.os.Build.VERSION.SDK_INT >= 31) (telephonyCallback as? TelephonyCallback)?.let { tm.unregisterTelephonyCallback(it) }
            @Suppress("DEPRECATION") phoneListener?.let { tm.listen(it, PhoneStateListener.LISTEN_NONE) }
        }
        telephonyCallback = null; phoneListener = null
    }

    override fun onCreate() {
        super.onCreate()
        cfg = Config(this)
        createChannel()
        startForeground(1, buildNotification("Monitoring missed calls…"))
        isRunning = true
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Start the "already handled" marker at now on first start, so the
        // very first call after install gets a reply instead of being used
        // only to initialise the marker.
        if (cfg.lastCallTs == 0L) cfg.lastCallTs = System.currentTimeMillis()
        runAsync { cfg.sync() }
        startRingTracking()
        registerObserver()
        // Catch-up: anything that rang while this service was dead (killed by the phone,
        // reboot, update) is picked up now instead of being lost.
        runAsync { CallScanner.scan(this) }
        // Make sure the 15-minute safety-net worker exists.
        Scheduler.ensureScheduled(this)
        return START_STICKY
    }

    /** Runs work on the single worker thread; an exception can never crash the app. */
    private fun runAsync(block: () -> Unit) {
        try {
            executor.execute { runCatching(block) }
        } catch (e: Exception) {
            // executor already shut down
        }
    }

    /** The user swiped the app away: some phones kill the service with it — scan once more and re-arm. */
    override fun onTaskRemoved(rootIntent: Intent?) {
        runAsync { CallScanner.scan(this) }
        Scheduler.scanSoon(this)
        super.onTaskRemoved(rootIntent)
    }

    private fun registerObserver() {
        if (observer != null) return
        observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                runAsync { CallScanner.scan(this@CallMonitorService) }
            }
        }
        contentResolver.registerContentObserver(CallLog.Calls.CONTENT_URI, true, observer!!)
    }

    override fun onDestroy() {
        isRunning = false
        stopRingTracking()
        observer?.let { contentResolver.unregisterContentObserver(it) }
        observer = null
        executor.shutdownNow()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createChannel() {
        val ch = NotificationChannel("media_call", "Media Companion", NotificationManager.IMPORTANCE_LOW)
        getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
    }

    private fun buildNotification(text: String): Notification {
        val b = Notification.Builder(this, "media_call")
            .setContentTitle("Media Companion")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.stat_sys_phone_call)
            .setOngoing(true)
            .setContentIntent(PendingIntent.getActivity(
                this, 0, Intent(this, MainActivity::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
        return if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) b.build()
        else @Suppress("DEPRECATION") b.notification
    }
}
