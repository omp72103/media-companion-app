package com.media.companion

import android.content.Context
import android.content.Intent
import android.net.Uri

/**
 * Opens WhatsApp (or WhatsApp Business) on a chat with the caller, with the reply text already
 * typed in, and "arms" the accessibility service to tap Send. This is the only way to auto-send
 * on consumer WhatsApp — there is no API — so it is optional, off by default, and must only be
 * enabled on a phone with no UPI apps OR a build installed from the Play Store (a sideloaded
 * build + accessibility makes Google Pay/PhonePe show "Payments blocked").
 *
 * One send at a time: WhatsApp is a UI, so we launch one chat, let the service tap Send, then
 * the next queued message goes (see WhatsAppOutbox).
 */
object WhatsAppSender {
    /** Consumer WhatsApp first, then WhatsApp Business. */
    val PACKAGES = listOf("com.whatsapp", "com.whatsapp.w4b")

    /** After a launch, the service may auto-tap Send until this time (ms). */
    @Volatile private var armedUntil = 0L
    @Volatile private var inFlightNumber: String? = null
    @Volatile private var inFlightAt = 0L
    private const val ARM_MS = 25_000L

    fun installedPackage(ctx: Context): String? =
        PACKAGES.firstOrNull {
            runCatching { ctx.packageManager.getPackageInfo(it, 0); true }.getOrDefault(false)
        }

    /** The service only taps Send while this is true (right after we opened a chat). */
    fun isArmed(): Boolean = System.currentTimeMillis() < armedUntil

    fun disarm() { armedUntil = 0L; inFlightNumber = null }

    /** A launch is in progress and recent — don't start a second one on top of it. */
    fun busy(): Boolean = inFlightNumber != null && System.currentTimeMillis() - inFlightAt < ARM_MS

    /**
     * Opens WhatsApp to [number] (10-digit Indian number) with [message] pre-filled and arms the
     * auto-tap. Returns true if the launch was dispatched. Note: launching an activity from the
     * background is restricted by Android — this is most reliable when the app is battery-exempt
     * with its foreground service running, or when the screen is on; otherwise the message stays
     * queued and WhatsAppOutbox retries it on the next pass / when the app is opened.
     */
    fun launch(ctx: Context, number: String, message: String): Boolean {
        val pkg = installedPackage(ctx) ?: return false
        val digits = number.replace(Regex("\\D"), "").takeLast(10)
        if (digits.length < 10) return false
        val uri = Uri.parse("https://api.whatsapp.com/send?phone=91$digits&text=" + Uri.encode(message))
        val intent = Intent(Intent.ACTION_VIEW, uri)
            .setPackage(pkg)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching {
            armedUntil = System.currentTimeMillis() + ARM_MS
            inFlightNumber = digits
            inFlightAt = System.currentTimeMillis()
            ctx.applicationContext.startActivity(intent)
            true
        }.getOrElse { disarm(); false }
    }
}
