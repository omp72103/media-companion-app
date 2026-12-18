package com.media.companion

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.telephony.TelephonyManager
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Self-update. Every push to `main` makes GitHub Actions publish a signed APK as a GitHub
 * Release plus a tiny `update.json` (version, SHA-256, download URL). This class checks that
 * file every ~6 hours (from the background worker, and when the app is opened), downloads
 * the new APK, verifies its size + SHA-256, and hands it to Android's package installer.
 *
 * Honest limits (Android rules, not ours):
 *  - The very first update needs the owner to allow "Install unknown apps" for this app once
 *    and to tap Install once.
 *  - After that, Android 12+ can install updates without a prompt when this app installed the
 *    current version itself. Some phone brands (Xiaomi/Oppo/Realme/Vivo) still show a prompt —
 *    then the app posts a notification and the owner taps Install.
 *  - Updates only work if every build is signed with the SAME key.
 */
object UpdateManager {
    const val FEED_URL = "https://github.com/omp72103/media-companion-app/releases/latest/download/update.json"
    // Only APKs hosted in THIS repository's releases are ever downloaded.
    private const val ALLOWED_PREFIX = "https://github.com/omp72103/media-companion-app/releases/download/"
    private const val CHECK_EVERY_MS = 6 * 3600_000L
    private const val MAX_APK_BYTES = 120L * 1024 * 1024
    const val ACTION_RESULT = "com.media.companion.INSTALL_RESULT"
    private const val CHANNEL = "media_update"

    enum class Outcome { UP_TO_DATE, INSTALLING, NEED_PERMISSION, BUSY, FAILED }

    @Volatile private var running = false

    /** Background entry point: does nothing unless 6 hours passed since the last check. */
    fun checkIfDue(ctx: Context) {
        val cfg = Config(ctx.applicationContext)
        if (!cfg.isConfigured()) return
        if (System.currentTimeMillis() - cfg.lastUpdateCheckAt < CHECK_EVERY_MS) return
        checkAndInstall(ctx, userInitiated = false)
    }

    /** Blocking — call from a background thread. [onProgress] gets short status text. */
    fun checkAndInstall(ctx: Context, userInitiated: Boolean, onProgress: (String) -> Unit = {}): Outcome {
        val app = ctx.applicationContext
        val cfg = Config(app)
        synchronized(this) { if (running) return Outcome.BUSY; running = true }
        try {
            onProgress("Checking for a new version…")
            val feed = try {
                JSONObject(httpGetText(FEED_URL))
            } catch (e: Exception) {
                // Offline or no release published yet — try again later, don't show an error.
                if (userInitiated) cfg.updateNote = "Couldn't reach the update server. Try again when online."
                return Outcome.FAILED
            }
            cfg.lastUpdateCheckAt = System.currentTimeMillis()

            val newCode = feed.optLong("versionCode", 0L)
            val newName = feed.optString("versionName", "")
            val apkUrl = feed.optString("apkUrl", "")
            val sha = feed.optString("sha256", "").lowercase()
            val size = feed.optLong("size", 0L)
            val minSdk = feed.optInt("minSdk", 26)

            if (newCode <= cfg.appVersionCode()) {
                cfg.updateNote = "App is up to date (v${cfg.appVersionName()})."
                return Outcome.UP_TO_DATE
            }
            if (Build.VERSION.SDK_INT < minSdk) {
                cfg.updateNote = "New version v$newName needs a newer Android."
                return Outcome.FAILED
            }
            if (!apkUrl.startsWith(ALLOWED_PREFIX) || sha.length != 64 || !sha.all { it in "0123456789abcdef" } ||
                size <= 0 || size > MAX_APK_BYTES) {
                cfg.updateNote = "Update feed looked invalid — ignored."
                return Outcome.FAILED
            }

            // Needs the one-time "Install unknown apps" permission for this app.
            if (!app.packageManager.canRequestPackageInstalls()) {
                cfg.updateNote = "Update v$newName is ready — allow “Install unknown apps” for this app."
                nagForPermission(app, cfg, newName, userInitiated)
                return Outcome.NEED_PERMISSION
            }

            // Don't interrupt a live call: installing restarts the app process.
            if (!userInitiated && callActive(app)) return Outcome.BUSY

            onProgress("Downloading v$newName…")
            val dir = File(app.cacheDir, "updates").apply { mkdirs() }
            dir.listFiles()?.forEach { it.delete() }
            val apk = File(dir, "update-$newCode.apk")
            if (!download(apkUrl, apk, sha, size)) {
                apk.delete()
                cfg.updateNote = "Download failed or didn't match the expected checksum — will retry."
                return Outcome.FAILED
            }

            onProgress("Installing v$newName…")
            cfg.updateNote = "Installing v$newName…"
            install(app, apk)
            return Outcome.INSTALLING
        } catch (e: Exception) {
            cfg.updateNote = "Update failed: ${e.javaClass.simpleName}"
            return Outcome.FAILED
        } finally {
            running = false
        }
    }

    private fun callActive(ctx: Context): Boolean = runCatching {
        ctx.getSystemService(TelephonyManager::class.java)?.callState != TelephonyManager.CALL_STATE_IDLE
    }.getOrDefault(false)

    private fun httpGetText(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15000; c.readTimeout = 20000
        c.instanceFollowRedirects = true
        c.setRequestProperty("Accept", "application/json")
        try {
            if (c.responseCode !in 200..299) throw java.io.IOException("HTTP ${c.responseCode}")
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally {
            c.disconnect()
        }
    }

    /** Downloads [url] to [dest]; true only if the size and SHA-256 match the feed. */
    private fun download(url: String, dest: File, expectedSha: String, expectedSize: Long): Boolean {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 20000; c.readTimeout = 60000
        c.instanceFollowRedirects = true
        try {
            if (c.responseCode !in 200..299) return false
            val md = MessageDigest.getInstance("SHA-256")
            var total = 0L
            c.inputStream.use { input ->
                dest.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        total += n
                        if (total > MAX_APK_BYTES) return false
                        md.update(buf, 0, n); out.write(buf, 0, n)
                    }
                }
            }
            val got = md.digest().joinToString("") { "%02x".format(it) }
            return total == expectedSize && got == expectedSha
        } finally {
            c.disconnect()
        }
    }

    private fun install(ctx: Context, apk: File) {
        val installer = ctx.packageManager.packageInstaller
        // Clear any half-finished sessions from an earlier attempt.
        installer.mySessions.forEach { runCatching { installer.abandonSession(it.sessionId) } }

        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(ctx.packageName)
        if (Build.VERSION.SDK_INT >= 31) {
            // Ask Android to install without a prompt when it is allowed to (see class doc).
            params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            apk.inputStream().use { input ->
                session.openWrite("app.apk", 0, apk.length()).use { out ->
                    input.copyTo(out)
                    session.fsync(out)
                }
            }
            val intent = Intent(ctx, InstallResultReceiver::class.java).setAction(ACTION_RESULT)
            // Must be MUTABLE: the installer adds the status into this intent.
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
            val pending = PendingIntent.getBroadcast(ctx, id, intent, flags)
            session.commit(pending.intentSender)
        }
    }

    // ── Notifications ──

    private fun channel(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "App updates", NotificationManager.IMPORTANCE_DEFAULT))
    }

    fun notify(ctx: Context, notifId: Int, title: String, text: String, tap: PendingIntent?) {
        runCatching {
            channel(ctx)
            val b = android.app.Notification.Builder(ctx, CHANNEL)
                .setContentTitle(title).setContentText(text)
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setAutoCancel(true)
            if (tap != null) b.setContentIntent(tap)
            ctx.getSystemService(NotificationManager::class.java)?.notify(notifId, b.build())
        }
    }

    /** At most one reminder a day (or immediately when the owner pressed "Check for update"). */
    private fun nagForPermission(ctx: Context, cfg: Config, version: String, force: Boolean) {
        val now = System.currentTimeMillis()
        if (!force && now - cfg.lastPermNagAt < 24 * 3600_000L) return
        cfg.lastPermNagAt = now
        val settings = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val tap = PendingIntent.getActivity(ctx, 7, settings, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        notify(ctx, 2001, "Media Companion update $version",
            "Tap to allow installing updates for this app (one-time).", tap)
    }
}
