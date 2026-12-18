package com.media.companion

import android.content.Context
import org.json.JSONObject
import java.io.File

/**
 * Durable queue for call/SMS reports (nativeCallLog).
 *
 * Before this existed a report was sent once; if the phone had no internet at that moment
 * (or Media was briefly down) it was silently lost — which is why the SMS App Control page
 * showed gaps until someone opened the app. Now every report is attempted immediately and,
 * if that fails, saved to a small file on the phone and retried by the background worker
 * every ~15 minutes until it goes through.
 *
 * Safe to retry: nativeCallLog de-duplicates by eventId on the server.
 * device + token are NOT stored in the file — they're added when sending, so a queued
 * report uses whatever credentials the phone has at that time.
 */
object Outbox {
    private const val FILE = "report_outbox.jsonl"
    private const val MAX_ITEMS = 500
    private const val MAX_AGE_MS = 7L * 24 * 3600_000

    private val fileLock = Any()
    private val flushLock = Any()

    private enum class Sent { OK, RETRY, DROP }

    private fun file(ctx: Context) = File(ctx.applicationContext.filesDir, FILE)

    /** One queued line: {"q": id, "t": queuedAtMs, "b": {report body}} */
    private class Item(val id: String, val queuedAt: Long, val body: JSONObject)

    private fun readAll(ctx: Context): MutableList<Item> {
        val f = file(ctx)
        if (!f.exists()) return mutableListOf()
        val out = mutableListOf<Item>()
        runCatching {
            f.forEachLine { line ->
                if (line.isBlank()) return@forEachLine
                runCatching {
                    val o = JSONObject(line)
                    out.add(Item(o.getString("q"), o.optLong("t"), o.getJSONObject("b")))
                }
            }
        }
        return out
    }

    private fun writeAll(ctx: Context, items: List<Item>) {
        val f = file(ctx)
        val tmp = File(f.parentFile, "$FILE.tmp")
        tmp.bufferedWriter(Charsets.UTF_8).use { w ->
            items.takeLast(MAX_ITEMS).forEach { i ->
                w.write(JSONObject().put("q", i.id).put("t", i.queuedAt).put("b", i.body).toString())
                w.newLine()
            }
        }
        if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
    }

    /** Number of reports still waiting to be uploaded. */
    fun pending(ctx: Context): Int = synchronized(fileLock) { readAll(ctx).size }

    private fun post(cfg: Config, body: JSONObject): Sent {
        val withAuth = JSONObject(body.toString()).apply {
            put("device", cfg.deviceId()); put("token", cfg.token())
        }
        val code = cfg.postJson("nativeCallLog", withAuth)
        return when {
            code in 200..299 -> Sent.OK
            // Server looked at it and said the data itself is bad — retrying never helps.
            code == 400 || code == 413 || code == 422 -> Sent.DROP
            // Offline (-1), 401 (token not valid right now), 404, 429, 5xx … → try again later.
            else -> Sent.RETRY
        }
    }

    /** Sends [body] now; if it can't be delivered it is queued for retry. Unconfigured phones skip reporting. */
    fun submit(cfg: Config, body: JSONObject) {
        if (!cfg.isConfigured()) return
        if (post(cfg, body) == Sent.RETRY) enqueue(cfg.ctx, body)
    }

    private fun enqueue(ctx: Context, body: JSONObject) {
        synchronized(fileLock) {
            val items = readAll(ctx)
            items.add(Item("${System.currentTimeMillis()}-${items.size}-${(0..9999).random()}", System.currentTimeMillis(), body))
            runCatching { writeAll(ctx, items) }
        }
    }

    /**
     * Tries to deliver everything that is queued, oldest first. Stops at the first network
     * failure (no point hammering while offline). Returns how many reports are still queued.
     */
    fun flush(ctx: Context, cfg: Config): Int {
        synchronized(flushLock) {
            if (!cfg.isConfigured()) return pending(ctx)
            val snapshot = synchronized(fileLock) { readAll(ctx) }
            if (snapshot.isEmpty()) return 0

            val now = System.currentTimeMillis()
            val done = HashSet<String>()
            for (item in snapshot) {
                if (now - item.queuedAt > MAX_AGE_MS) { done.add(item.id); continue }
                when (post(cfg, item.body)) {
                    Sent.OK, Sent.DROP -> done.add(item.id)
                    Sent.RETRY -> break
                }
            }
            return synchronized(fileLock) {
                // Re-read: new reports may have been queued while we were sending.
                val left = readAll(ctx).filter { it.id !in done }
                runCatching { writeAll(ctx, left) }
                left.size
            }
        }
    }
}
