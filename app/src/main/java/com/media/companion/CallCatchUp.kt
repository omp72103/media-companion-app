package com.media.companion

import android.content.Context
import android.provider.CallLog

/**
 * Reads the call log and hands every new call to SmsEngine.
 *
 * Used by the live service (the moment the call log changes) AND by the watchdog
 * worker (every ~15 min), so a reply is still sent even if the phone's battery saver
 * or a reboot stopped the service. One lock keeps the two from ever replying twice.
 */
object CallCatchUp {

    /** Calls older than this are never answered (avoids a burst of late SMS after a long gap). */
    private const val MAX_AGE_MS = 2 * 3600_000L

    @Synchronized
    fun run(context: Context, viaService: Boolean) {
        val cfg = Config(context)
        if (!cfg.isConfigured()) return
        val now = System.currentTimeMillis()
        if (viaService) cfg.lastHeartbeat = now

        var since = cfg.lastCallTs
        // First-ever run: don't replay the entire call history — start from now.
        if (since == 0L) {
            cfg.lastCallTs = now
            return
        }

        val proj = arrayOf(
            CallLog.Calls.NUMBER,
            CallLog.Calls.TYPE,
            CallLog.Calls.DURATION,
            CallLog.Calls.DATE,
            CallLog.Calls.CACHED_NAME
        )
        val cur = runCatching {
            context.contentResolver.query(
                CallLog.Calls.CONTENT_URI, proj,
                "${CallLog.Calls.DATE} > ?",
                arrayOf(since.toString()),
                "${CallLog.Calls.DATE} ASC"
            )
        }.getOrNull() ?: return

        var maxTs = since
        cur.use {
            while (it.moveToNext()) {
                val rawNumber = it.getString(0) ?: continue
                val number = rawNumber.replace(Regex("\\D"), "").takeLast(10)
                val type = it.getInt(1)
                val duration = it.getLong(2)
                val date = it.getLong(3)
                if (date > maxTs) maxTs = date
                if (number.length < 10) continue
                // Too old to be worth a reply now (service was down for a long time).
                if (now - date > MAX_AGE_MS) continue

                // Saved in the phone's contacts? (call log caches the contact name)
                val savedName = it.getString(4)?.trim().orEmpty()

                var callType = when (type) {
                    CallLog.Calls.OUTGOING_TYPE -> "outgoing"
                    CallLog.Calls.MISSED_TYPE -> "missed"
                    5 /* REJECTED_TYPE */ -> "rejected"
                    6 /* BLOCKED_TYPE */ -> "blocked"
                    CallLog.Calls.INCOMING_TYPE -> if (duration == 0L) "missed" else "answered"
                    // Unknown OEM code: decide by whether the phone rang (below).
                    else -> "unknown"
                }
                // Never reply to a call the phone didn't ring for — that was an outgoing call,
                // whatever type code the phone wrote. Only trust this when the ring tracker was
                // really alive at that moment (heartbeat), otherwise a call that came while the
                // service was down would wrongly look like an outgoing one.
                if (callType != "outgoing" && callType != "blocked" &&
                    cfg.ringTrackingWorks() &&
                    cfg.ringTrackingSince in 1 until date - 2000 && !cfg.rangNear(date) &&
                    cfg.lastHeartbeat >= date) {
                    callType = "outgoing"
                }
                if (callType == "unknown") callType = if (duration == 0L) "missed" else "answered"
                if (callType == "blocked") continue
                SmsEngine.handle(context, SmsEngine.Call(number, callType, date, duration, savedName.isNotEmpty()))
            }
        }
        cfg.lastCallTs = maxTs
    }
}
