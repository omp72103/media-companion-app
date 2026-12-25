package com.media.companion

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * A small on-phone queue of WhatsApp replies waiting to be sent. Because WhatsApp sending drives
 * a UI (open chat → tap Send), a send can fail to fire immediately when Android blocks a
 * background launch (screen locked, app frozen). So each reply is queued and retried: on the next
 * background pass (Watchdog.runPass), when the app is opened, and right after it is enqueued.
 * One message is launched at a time; the accessibility service removes the head once it taps Send.
 * Anything older than 12h is dropped (a WhatsApp reply arriving the next day only confuses people).
 */
object WhatsAppOutbox {
    private const val KEY = "wa_outbox"
    private const val MAX_AGE_MS = 12 * 3600_000L

    private fun prefs(ctx: Context) =
        ctx.applicationContext.getSharedPreferences("media_companion", Context.MODE_PRIVATE)

    @Synchronized
    fun enqueue(ctx: Context, eventId: String, call: SmsEngine.Call, message: String) {
        val arr = read(ctx)
        arr.put(JSONObject().apply {
            put("eventId", eventId); put("number", call.number); put("type", call.type)
            put("startTime", call.startTime); put("duration", call.duration)
            put("saved", call.savedInPhone); put("message", message)
            put("ts", System.currentTimeMillis())
        })
        write(ctx, arr)
        drain(ctx)
    }

    /** Called by the accessibility service after it taps Send: drop the head, report it, send next. */
    @Synchronized
    fun markHeadSent(ctx: Context) {
        val arr = read(ctx)
        if (arr.length() == 0) return
        val head = arr.getJSONObject(0)
        val rest = JSONArray()
        for (i in 1 until arr.length()) rest.put(arr.getJSONObject(i))
        write(ctx, rest)
        runCatching {
            val call = SmsEngine.Call(
                head.getString("number"), head.getString("type"),
                head.getLong("startTime"), head.getLong("duration"), head.optBoolean("saved")
            )
            SmsEngine.reportChannel(ctx, head.getString("eventId"), call, "sent",
                head.optString("message"), "whatsapp")
        }
        drain(ctx)
    }

    /** Try to send the oldest queued message, if we can. Safe to call from anywhere. */
    @Synchronized
    fun drain(ctx: Context) {
        prune(ctx)
        val arr = read(ctx)
        if (arr.length() == 0) return
        if (WhatsAppSender.busy()) return
        if (!WhatsAppAutoSendService.isEnabled(ctx)) return
        if (WhatsAppSender.installedPackage(ctx) == null) return
        val head = arr.getJSONObject(0)
        WhatsAppSender.launch(ctx, head.getString("number"), head.optString("message"))
    }

    fun pending(ctx: Context): Int = read(ctx).length()

    private fun prune(ctx: Context) {
        val arr = read(ctx)
        val now = System.currentTimeMillis()
        val keep = JSONArray()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            if (now - o.optLong("ts") <= MAX_AGE_MS) keep.put(o)
        }
        if (keep.length() != arr.length()) write(ctx, keep)
    }

    private fun read(ctx: Context): JSONArray =
        runCatching { JSONArray(prefs(ctx).getString(KEY, "[]")) }.getOrDefault(JSONArray())

    private fun write(ctx: Context, arr: JSONArray) {
        prefs(ctx).edit().putString(KEY, arr.toString()).apply()
    }
}
