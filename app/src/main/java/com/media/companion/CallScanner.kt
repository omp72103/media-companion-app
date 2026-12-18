package com.media.companion

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CallLog

/**
 * Reads the phone's call log for calls we haven't handled yet and passes each one to
 * SmsEngine. Used by BOTH the live monitor service (instantly, via a call-log observer)
 * and the background worker (a safety net every ~15 minutes and right after every call),
 * so a call is never lost just because Android killed the service.
 *
 * A lock makes sure two callers can never handle the same call twice.
 */
object CallScanner {
    private val lock = Any()

    /**
     * A call only noticed this long after it happened (phone was off, or the app was frozen
     * for hours) is logged on the dashboard but NOT texted — a "sorry we missed your call"
     * arriving the next morning would only confuse the caller.
     */
    private const val MAX_REPLY_AGE_MS = 12 * 3600_000L

    /** A call scanned within this time of happening is "live": the ring tracker is trustworthy for it. */
    private const val LIVE_WINDOW_MS = 3 * 60_000L

    private class Row(val number: String, val type: Int, val duration: Long, val date: Long, val saved: Boolean)

    /** Returns how many calls were handled. Never throws. */
    fun scan(ctx: Context): Int {
        return try {
            synchronized(lock) { scanLocked(ctx.applicationContext) }
        } catch (e: Exception) {
            0
        }
    }

    private fun scanLocked(app: Context): Int {
        val cfg = Config(app)
        if (!cfg.consentGiven() || !cfg.monitorWanted()) return 0
        // Permission can be revoked at any time (Android auto-resets unused apps) — don't crash.
        if (app.checkSelfPermission(Manifest.permission.READ_CALL_LOG) != PackageManager.PERMISSION_GRANTED) return 0

        val since = cfg.lastCallTs
        val now = System.currentTimeMillis()
        // First-ever run: don't replay the entire call history — start from now.
        if (since == 0L) { cfg.lastCallTs = now; return 0 }

        val rows = ArrayList<Row>()
        try {
            app.contentResolver.query(
                CallLog.Calls.CONTENT_URI,
                arrayOf(
                    CallLog.Calls.NUMBER, CallLog.Calls.TYPE, CallLog.Calls.DURATION,
                    CallLog.Calls.DATE, CallLog.Calls.CACHED_NAME
                ),
                "${CallLog.Calls.DATE} > ?", arrayOf(since.toString()),
                "${CallLog.Calls.DATE} ASC"
            )?.use { c ->
                while (c.moveToNext()) {
                    val number = (c.getString(0) ?: "").replace(Regex("\\D"), "").takeLast(10)
                    // Saved in the phone's contacts? (the call log caches the contact name)
                    val saved = c.getString(4)?.trim().orEmpty().isNotEmpty()
                    rows.add(Row(number, c.getInt(1), c.getLong(2), c.getLong(3), saved))
                }
            }
        } catch (e: Exception) {
            return 0
        }
        if (rows.isEmpty()) return 0

        // One fresh pull of the rules for the whole batch (if offline, the last copy is used).
        cfg.sync(timeoutMs = 6000)

        var handled = 0
        for (r in rows) {
            try {
                if (r.number.length >= 10) {
                    var callType = when (r.type) {
                        CallLog.Calls.OUTGOING_TYPE -> "outgoing"
                        CallLog.Calls.MISSED_TYPE -> "missed"
                        5 /* REJECTED_TYPE */ -> "rejected"
                        6 /* BLOCKED_TYPE */ -> "blocked"
                        CallLog.Calls.INCOMING_TYPE -> if (r.duration == 0L) "missed" else "answered"
                        // Unknown OEM code: decide by whether the phone rang (below).
                        else -> "unknown"
                    }
                    // Never reply to a call the phone didn't ring for — that was an outgoing
                    // call, whatever type code the phone wrote (Realme/Oppo do this).
                    // Ring evidence only proves "didn't ring" while we were listening, so for a
                    // call found late (catch-up) we only apply it to unknown type codes.
                    val live = now - r.date < LIVE_WINDOW_MS
                    val noRing = cfg.ringTrackingWorks() &&
                        cfg.ringTrackingSince in 1 until r.date - 2000 && !cfg.rangNear(r.date)
                    if (callType != "outgoing" && callType != "blocked" && noRing && (live || callType == "unknown")) {
                        callType = "outgoing"
                    }
                    if (callType == "unknown") callType = if (r.duration == 0L) "missed" else "answered"

                    if (callType != "blocked") {
                        val call = SmsEngine.Call(r.number, callType, r.date, r.duration, r.saved)
                        if (now - r.date > MAX_REPLY_AGE_MS) {
                            SmsEngine.logSkipped(app, call, "too_old_after_downtime")
                        } else {
                            SmsEngine.handle(app, call, syncFirst = false)
                        }
                        handled++
                    }
                }
            } catch (e: Exception) {
                // One bad row must never stop the rest (or the marker moving forward).
            }
            cfg.lastCallTs = r.date
        }
        return handled
    }
}
