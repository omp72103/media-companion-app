package com.media.companion

import android.content.Context
import android.os.Build
import android.os.PowerManager
import androidx.core.content.pm.PackageInfoCompat
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Holds the pairing config (App URL, Device ID, Token) and the cached
 * synced rules/template/contacts pulled from nativeDeviceSync.
 *
 * Everything the phone needs to decide-and-send a missed-call SMS ENTIRELY
 * locally is cached here — so a call can be detected and texted even if the
 * phone is briefly offline at that exact moment (sending SMS itself never
 * needs internet; only this sync and the later nativeCallLog report do).
 */
class Config(val ctx: Context) {
    companion object { const val DEFAULT_URL = "https://media-agency.in" }

    private val prefs = ctx.getSharedPreferences("media_companion", Context.MODE_PRIVATE)

    // The agency's own domain. Phones paired with the old base44.app address
    // are moved over automatically (both point at the same backend).
    fun baseUrl(): String {
        val v = prefs.getString("baseUrl", DEFAULT_URL) ?: DEFAULT_URL
        return if (v.contains("base44.app")) DEFAULT_URL else v
    }
    fun deviceId(): String = prefs.getString("deviceId", "") ?: ""
    fun token(): String = prefs.getString("token", "") ?: ""
    fun isConfigured(): Boolean = deviceId().isNotEmpty() && token().isNotEmpty()

    // ── Whether the business owner has explicitly agreed to the on-device
    // consent screen that discloses exactly what this app reads and sends,
    // before any OS permission dialog is shown. Required before requestPerms()
    // or the monitor service may start.
    fun consentGiven(): Boolean = prefs.getBoolean("consentGiven", false)
    fun setConsentGiven(v: Boolean) { prefs.edit().putBoolean("consentGiven", v).apply() }

    // ── Which SIM to send from on a dual-SIM phone. -1 = use Android's
    // system default SMS SIM; otherwise an explicit subscriptionId, so the
    // app never silently relies on whichever SIM the phone happens to have
    // set as default (which can be the wrong/empty-balance one).
    fun simSubscriptionId(): Int = prefs.getInt("simSubId", -1)
    fun setSimSubscriptionId(id: Int) { prefs.edit().putInt("simSubId", id).apply() }

    // ── Rules + message are owned by the Media web app ──
    // Triggers (missed / rejected / answered / outgoing), recipients, cooldown
    // and the message text are all set in Media and pulled by sync(). The
    // phone no longer has its own copy, so there is exactly one place to
    // change them and Media's switches can never be silently overridden.

    // ── Optional follow-up SMS: if the caller hasn't called again within N
    // hours of the first auto-reply, send one more nudge. Off by default.
    fun localFollowupEnabled(): Boolean = prefs.getBoolean("l_fu", false)
    fun localFollowupHours(): Int = prefs.getInt("l_fu_h", 12).coerceIn(1, 168)

    // ── Optional WhatsApp channel. Off by default. When on (and the accessibility
    // service is enabled), the same reply is also sent on WhatsApp. Kept off a
    // sideloaded build matters: accessibility + sideload blocks UPI apps.
    fun whatsappEnabled(): Boolean = prefs.getBoolean("waEnabled", false)
    fun setWhatsappEnabled(v: Boolean) { prefs.edit().putBoolean("waEnabled", v).apply() }

    fun saveFollowup(enabled: Boolean, hours: Int) {
        prefs.edit()
            .putBoolean("l_fu", enabled)
            .putInt("l_fu_h", hours.coerceIn(1, 168))
            .apply()
    }

    fun save(base: String, dev: String, tok: String) {
        prefs.edit()
            .putString("baseUrl", base.ifEmpty { DEFAULT_URL }.trimEnd('/').let { if (it.contains("base44.app")) DEFAULT_URL else it })
            .putString("deviceId", dev)
            .putString("token", tok)
            .apply()
    }

    // ── Cached synced config ──
    fun cachedSettings(): JSONObject? {
        val s = prefs.getString("settings", null) ?: return null
        return runCatching { JSONObject(s) }.getOrNull()
    }
    fun cachedTemplate(): String? = prefs.getString("templateMessage", null)
    fun cachedContacts(): Set<String> = prefs.getStringSet("contacts", emptySet()) ?: emptySet()
    fun businessName(): String = prefs.getString("businessName", "us") ?: "us"
    fun callbackNumber(): String = prefs.getString("callbackNumber", "") ?: ""
    fun devicePhone(): String = prefs.getString("devicePhone", "") ?: ""

    // ── Remote on/off from the dashboard (per device). The dashboard's
    // "Disable Auto SMS" / inactive status is a hard master switch that the
    // app must obey. Defaults to enabled so a never-synced/offline device
    // keeps working (fail-open) until a sync says otherwise.
    fun deviceRemoteEnabled(): Boolean = prefs.getBoolean("deviceEnabled", true)
    fun deviceStatus(): String = prefs.getString("deviceStatus", "active") ?: "active"
    fun deviceRemotelyOn(): Boolean = deviceRemoteEnabled() && deviceStatus() == "active"
    fun isAdmin(): Boolean = prefs.getBoolean("isAdmin", false)

    // ── Effective config = exactly what Media synced ──
    // If the phone has never synced, fall back to the same defaults the
    // server uses for a business that never saved its rules.
    fun effectiveSettings(): JSONObject {
        cachedSettings()?.let { return it }
        return JSONObject().apply {
            put("enabled", true)
            put("triggerMissed", true); put("triggerRejected", true)
            put("triggerAnswered", false); put("triggerOutgoing", false)
            put("recipientAll", true); put("recipientUnknown", false); put("recipientContacts", false)
            put("businessHoursEnabled", false)
            put("cooldownHours", 6)
        }
    }

    fun effectiveTemplate(): String = cachedTemplate() ?: ""

    /** Updates the cached copy right away so the next call uses the new switch even before sync. */
    fun putCachedSetting(key: String, value: Any) {
        val s = effectiveSettings()
        s.put(key, value)
        prefs.edit().putString("settings", s.toString()).apply()
    }

    /** Saves call-type switches to Media (nativeUpdateRules). Returns true on success. */
    fun pushRules(values: Map<String, Any>): Boolean {
        if (!isConfigured()) return false
        return runCatching {
            val body = JSONObject().apply {
                put("device", deviceId()); put("token", token())
                values.forEach { (k, v) -> put(k, v) }
            }
            val conn = (URL("${baseUrl()}/functions/nativeUpdateRules").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"; connectTimeout = 15000; readTimeout = 15000
                doOutput = true; setRequestProperty("Content-Type", "application/json")
            }
            try {
                java.io.OutputStreamWriter(conn.outputStream).use { it.write(body.toString()) }
                conn.responseCode in 200..299
            } finally { conn.disconnect() }
        }.getOrDefault(false)
    }
    /**
     * Numbers the business owner blocked in the Media app (last 10 digits). A blocked number
     * never gets an auto SMS — not the reply and not the follow-up. Comes from the synced
     * settings, so it is also enforced while the phone is offline.
     */
    fun blockedNumbers(): Set<String> {
        val arr = cachedSettings()?.optJSONArray("blockedNumbers") ?: return emptySet()
        val out = HashSet<String>()
        for (i in 0 until arr.length()) {
            val n = arr.optString(i).replace(Regex("\\D"), "").takeLast(10)
            if (n.length >= 5) out.add(n)
        }
        return out
    }
    fun isBlockedNumber(number: String): Boolean {
        val n = number.replace(Regex("\\D"), "").takeLast(10)
        return n.isNotEmpty() && blockedNumbers().contains(n)
    }

    fun effectiveBusinessName(): String = businessName()
    fun effectiveCallback(): String = callbackNumber().ifEmpty { devicePhone() }
    fun lastSyncAt(): Long = prefs.getLong("lastSyncAt", 0L)

    // ── Ring tracking (to tell incoming from outgoing on any phone) ──
    var ringTrackingSince: Long
        get() = prefs.getLong("ringSince", 0L)
        set(v) { prefs.edit().putLong("ringSince", v).apply() }

    fun recordRing(ts: Long) {
        val list = (prefs.getString("rings", "") ?: "").split(',').mapNotNull { it.toLongOrNull() }
            .filter { ts - it < 24 * 3600_000L }.takeLast(60) + ts
        prefs.edit().putString("rings", list.joinToString(",")).apply()
    }

    /** Ring tracking is proven to work on this phone (at least one ring recorded). */
    fun ringTrackingWorks(): Boolean =
        (prefs.getString("rings", "") ?: "").split(',').any { it.toLongOrNull() != null }

    /** True if the phone rang within a minute before / 20 s after [callStart]. */
    fun rangNear(callStart: Long): Boolean =
        (prefs.getString("rings", "") ?: "").split(',').mapNotNull { it.toLongOrNull() }
            .any { it in (callStart - 60_000L)..(callStart + 20_000L) }

    // ── Cooldown tracking (per caller number) ──
    fun lastSentAt(number: String): Long = prefs.getLong("cd_$number", 0L)
    fun markSent(number: String, ts: Long) { prefs.edit().putLong("cd_$number", ts).apply() }

    // ── Last processed call-log timestamp (prevents re-processing history) ──
    var lastCallTs: Long
        get() = prefs.getLong("lastCallTs", 0L)
        set(v) { prefs.edit().putLong("lastCallTs", v).apply() }

    // ── Keep-alive bookkeeping ──

    /**
     * Whether the owner WANTS the monitor running. True after "Save & Start", false after
     * "Stop auto-reply". The background watchdog only revives the monitor while this is true,
     * so pressing Stop is respected. Phones paired before this flag existed fall back to
     * "configured = wanted".
     */
    fun monitorWanted(): Boolean =
        if (prefs.contains("monitorWanted")) prefs.getBoolean("monitorWanted", false) else isConfigured()
    fun setMonitorWanted(v: Boolean) { prefs.edit().putBoolean("monitorWanted", v).apply() }

    var lastUpdateCheckAt: Long
        get() = prefs.getLong("updChecked", 0L)
        set(v) { prefs.edit().putLong("updChecked", v).apply() }
    var lastPermNagAt: Long
        get() = prefs.getLong("updPermNag", 0L)
        set(v) { prefs.edit().putLong("updPermNag", v).apply() }
    /** Short human-readable result of the last self-update attempt, shown in the status panel. */
    var updateNote: String
        get() = prefs.getString("updNote", "") ?: ""
        set(v) { prefs.edit().putString("updNote", v).apply() }

    /** When the AlarmManager watchdog is next due (epoch ms). Used to re-arm it only when needed. */
    var watchdogDueAt: Long
        get() = prefs.getLong("wdDue", 0L)
        set(v) { prefs.edit().putLong("wdDue", v).apply() }
    /** Last time a full safety pass (scan + heartbeat) completed, from any trigger. */
    var lastPassAt: Long
        get() = prefs.getLong("lastPass", 0L)
        set(v) { prefs.edit().putLong("lastPass", v).apply() }

    fun lastSyncError(): String = prefs.getString("syncErr", "") ?: ""
    private fun setSyncError(msg: String) { prefs.edit().putString("syncErr", msg.take(160)).apply() }

    @Suppress("DEPRECATION")
    fun appVersionName(): String =
        runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "" }.getOrDefault("")
    @Suppress("DEPRECATION")
    fun appVersionCode(): Long =
        runCatching { PackageInfoCompat.getLongVersionCode(ctx.packageManager.getPackageInfo(ctx.packageName, 0)) }.getOrDefault(0L)

    /** True if Android has been told not to battery-optimise (kill) this app. */
    fun batteryUnrestricted(): Boolean =
        runCatching { ctx.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(ctx.packageName) == true }
            .getOrDefault(false)

    /** Battery Saver (power-save mode) is switched on right now. */
    fun batterySaverOn(): Boolean =
        runCatching { ctx.getSystemService(PowerManager::class.java)?.isPowerSaveMode == true }.getOrDefault(false)

    /** The user (or the phone's battery manager) put this app on "Restricted" background usage. */
    fun backgroundRestricted(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P)
            runCatching { ctx.getSystemService(android.app.ActivityManager::class.java)?.isBackgroundRestricted == true }.getOrDefault(false)
        else false

    /**
     * The owner has opened the OEM "Auto-start" screen at least once. Android gives no way to
     * read the Auto-start toggle itself (it is a private OEM list), so this only records that
     * we sent them there — used to stop re-nagging once both power settings are handled.
     */
    fun autostartAcknowledged(): Boolean = prefs.getBoolean("autostartAck", false)
    fun setAutostartAcknowledged(v: Boolean) { prefs.edit().putBoolean("autostartAck", v).apply() }

    /**
     * POSTs JSON to a Media backend function. Returns the HTTP status code, or -1 when the
     * network failed (offline, timeout, DNS…). Never throws.
     */
    fun postJson(function: String, body: JSONObject, timeoutMs: Int = 15000): Int {
        return try {
            val conn = (URL("${baseUrl()}/functions/$function").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"; connectTimeout = timeoutMs; readTimeout = timeoutMs
                doOutput = true; setRequestProperty("Content-Type", "application/json")
            }
            try {
                OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(body.toString()) }
                val code = conn.responseCode
                runCatching { (if (code in 200..299) conn.inputStream else conn.errorStream)?.use { it.readBytes() } }
                code
            } finally {
                conn.disconnect()
            }
        } catch (e: Exception) {
            -1
        }
    }

    /**
     * Lightweight "I'm alive" ping + health report (app version, is the monitor running,
     * reports waiting to upload, battery exemption) → nativeHeartbeat. Sent by the background
     * worker every ~15 minutes so the dashboard can see a phone that has stopped working.
     */
    fun heartbeat(): Boolean {
        if (!isConfigured()) return false
        val body = JSONObject().apply {
            put("device", deviceId()); put("token", token())
            put("appVersionName", appVersionName()); put("appVersionCode", appVersionCode())
            put("serviceRunning", CallMonitorService.isRunning)
            put("pendingReports", Outbox.pending(ctx))
            put("batteryUnrestricted", batteryUnrestricted())
            put("androidSdk", Build.VERSION.SDK_INT)
            put("phoneModel", "${Build.MANUFACTURER} ${Build.MODEL}".take(60))
            put("lastError", lastSyncError())
            put("batterySaverOn", batterySaverOn())
            put("backgroundRestricted", backgroundRestricted())
            put("lastPassAt", lastPassAt)
        }
        return postJson("nativeHeartbeat", body, 12000) in 200..299
    }

    private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")

    /** Pulls rules + template + contacts from nativeDeviceSync. Returns true on success. */
    fun sync(timeoutMs: Int = 15000): Boolean {
        if (!isConfigured()) return false
        val url = "${baseUrl()}/functions/nativeDeviceSync?device=${enc(deviceId())}&token=${enc(token())}"
        return try {
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"; connectTimeout = timeoutMs; readTimeout = timeoutMs
            }
            try {
                val code = conn.responseCode
                if (code !in 200..299) {
                    setSyncError(if (code == 401) "Device ID / token rejected (401)" else "Server error $code")
                    return false
                }
                val raw = BufferedReader(InputStreamReader(conn.inputStream)).use { it.readText() }
                val json = JSONObject(raw)
                if (!json.optBoolean("success")) { setSyncError("Server did not accept the sync"); return false }
                val s = json.optJSONObject("settings") ?: JSONObject()
                val tpl = json.optJSONObject("template")
                val biz = json.optJSONObject("business") ?: JSONObject()
                val dev = json.optJSONObject("device") ?: JSONObject()
                val contacts: Set<String> = json.optJSONArray("savedContacts")?.let { arr ->
                    (0 until arr.length()).map { arr.optString(it) }.toSet()
                } ?: emptySet()
                prefs.edit()
                    .putString("settings", s.toString())
                    .putString("templateMessage", tpl?.optString("message") ?: "")
                    .putString("businessName", biz.optString("businessName"))
                    .putString("callbackNumber", s.optString("callbackNumber"))
                    .putString("devicePhone", dev.optString("phoneNumber"))
                    .putBoolean("deviceEnabled", dev.optBoolean("autoSmsEnabled", true))
                    .putString("deviceStatus", dev.optString("status", "active"))
                    .putBoolean("isAdmin", dev.optBoolean("isAdmin", false))
                    .putStringSet("contacts", contacts)
                    .putLong("lastSyncAt", System.currentTimeMillis())
                    .putString("syncErr", "")
                    .apply()
                true
            } finally {
                conn.disconnect()
            }
        } catch (e: Exception) {
            setSyncError("Can't reach Media: ${e.javaClass.simpleName}")
            false
        }
    }
}
