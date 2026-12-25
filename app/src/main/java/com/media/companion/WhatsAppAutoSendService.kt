package com.media.companion

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Taps WhatsApp's "Send" button, and ONLY that, and ONLY in the few seconds right after this app
 * opened a chat to send a business reply (WhatsAppSender arms it). It is scoped to the WhatsApp
 * packages, reads no other app, and performs no other action. The user turns it on by hand in
 * Settings → Accessibility and can turn it off at any time.
 *
 * The Send button is found by its stable view id (com.whatsapp:id/send), so it works regardless
 * of the phone's language — unlike matching the English word "Send".
 */
class WhatsAppAutoSendService : AccessibilityService() {

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        event ?: return
        val pkg = event.packageName?.toString() ?: return
        if (pkg !in WhatsAppSender.PACKAGES) return
        if (!WhatsAppSender.isArmed()) return

        val root = rootInActiveWindow ?: return
        val send = root.findAccessibilityNodeInfosByViewId("$pkg:id/send")
            ?.firstOrNull { it.isVisibleToUser && (it.isClickable || it.isEnabled) }
            ?: return

        val clicked = send.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        if (clicked) {
            WhatsAppSender.disarm()
            // Record the send and let the next queued message (if any) go out.
            runCatching { WhatsAppOutbox.markHeadSent(applicationContext) }
            // Return toward the previous screen so the phone doesn't sit on WhatsApp.
            runCatching { performGlobalAction(GLOBAL_ACTION_BACK) }
        }
    }

    override fun onInterrupt() {}

    companion object {
        /** True if the user has turned this specific accessibility service on. */
        fun isEnabled(ctx: Context): Boolean {
            val flat = Settings.Secure.getString(
                ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: return false
            val fq = ctx.packageName + "/" + WhatsAppAutoSendService::class.java.name
            val short = ctx.packageName + "/.WhatsAppAutoSendService"
            return flat.split(':').any { it.equals(fq, true) || it.equals(short, true) }
        }
    }
}
