# Play Store listing + declarations — Media Companion

This is the text to paste into the Play Console. The **Permissions declaration** section is
the one Play reviews hardest for an auto-messaging app — read the warning there.

---

## Store listing

**App name:** Media Companion — Missed Call Auto Reply

**Short description (max 80 chars):**
Auto-reply by SMS (and WhatsApp) to missed business calls, from this phone's SIM.

**Full description:**
Media Companion helps a business never miss a lead. When a call to the business phone is
missed, rejected, answered or outgoing (you choose which), it automatically sends a reply —
by SMS from the phone's own SIM, and optionally on WhatsApp — using the message you set.

Key features:
- Choose which call types get a reply (missed / rejected / answered / outgoing).
- Reply to all callers, only unknown numbers, or only saved contacts.
- Per-number cooldown so the same caller isn't texted repeatedly.
- Optional follow-up message if the caller hasn't called back within N hours.
- Optional WhatsApp reply (you turn this on; off by default).
- Connect to your dashboard to see every call and reply.

This app is for a business owner to run on a phone they own or are authorised to configure.
A persistent notification stays visible whenever it is active, and you can stop it any time.

**Category:** Business
**Contact email:** pom72103@gmail.com
**Privacy policy URL:** _(host PRIVACY_POLICY.md and paste the public URL — see plan)_

---

## Data safety form (answers)

- **Does your app collect or share user data?** Yes.
- **Data types collected:** Phone number (of callers), call log info, app activity (reply
  sent/not sent). Reason: **App functionality** (sending the auto-reply) and, if the owner
  connects a dashboard, transferring the record to the owner's own server.
- **Is data shared with third parties?** Only with the business's own dashboard server that
  the owner configures. Not with advertisers or data brokers.
- **Is data encrypted in transit?** Yes (HTTPS).
- **Can the user request deletion?** Yes — Stop/uninstall on the phone; dashboard records are
  controlled by the business.

---

## Permissions declaration (the critical one)

Play requires a declaration for **SMS/Call Log** permissions and a separate declaration for
the **AccessibilityService**.

### SMS / Call Log declaration
- **Core purpose:** The app's core purpose is to auto-reply to calls. READ_CALL_LOG is used to
  detect the call to reply to; SEND_SMS is used to send that reply. There is no alternative
  API that provides missed-call detection + reply.
- **Prominent disclosure (shown in-app before any permission):** already implemented — the
  app shows a full consent screen describing exactly what it reads and sends before any
  Android permission dialog appears.

### AccessibilityService declaration
> ⚠️ **This is the likely rejection point. Read this honestly.**
Google's policy is that the AccessibilityService may be used **only** by apps whose core
purpose is to help users with disabilities. Using it to auto-tap WhatsApp's send button is
**not** a disability-accessibility purpose. Apps like CONNECTit currently pass by declaring a
broad "automation for users who can't operate the screen" justification, but Google can
reject this at review or remove the app later. **Plan for the real possibility that the
accessibility feature is rejected even though the SMS app is approved.**

Two ways to handle this:
1. **Submit the app WITHOUT the accessibility/WhatsApp feature first** (SMS-only). It is a
   clean, policy-compliant app and should pass. This gets the phones onto a trusted Play
   install (which is what stops the payment block). Then add WhatsApp in a later update and
   accept the review risk on that update only — the SMS app stays live either way.
2. **Submit with accessibility declared** from the start, with this justification:
   > "Media Companion offers an optional feature, disabled by default and enabled only by the
   > business owner, that sends a pre-written WhatsApp reply to a missed business call. The
   > accessibility service is used solely to confirm sending within WhatsApp; it is strictly
   > scoped to the WhatsApp package, reads no other screen content, performs no other action,
   > and is fully controllable and revocable by the user. A prominent in-app disclosure and
   > consent precede enabling it."

**Recommendation:** Option 1 — get SMS-only on Play first (low risk), then add WhatsApp.
If the WhatsApp update is rejected, fall back to the WhatsApp Cloud API (server-side), which
needs no accessibility and never blocks payments.
