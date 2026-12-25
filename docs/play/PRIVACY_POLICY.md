# Privacy Policy — Media Companion

_Last updated: 25 December 2026_

Media Companion ("the app") is a missed-call auto-reply tool installed by a business
on its own phone. This policy explains what the app accesses, why, and what it shares.

## Who this is for
The app is set up and operated by a business owner on a phone they own or are
authorised to configure. It is not intended for personal/consumer use.

## What the app accesses, and why
- **Call log (READ_CALL_LOG).** The app reads this phone's call log to detect incoming,
  missed, rejected, answered and outgoing calls, so it can send the auto-reply the owner
  configured. It reads caller number, call type, time and duration.
- **Phone state (READ_PHONE_STATE).** Used to know when a call rings/ends and to tell an
  incoming call apart from an outgoing one.
- **Send SMS (SEND_SMS).** Used to send the automatic reply text from this phone's own SIM,
  to the call types the owner selected.
- **Accessibility service (optional, off by default).** If and only if the owner turns it on,
  the app uses the accessibility service solely to tap "send" in WhatsApp so an auto-reply
  can also go out on WhatsApp. It is scoped to the WhatsApp package, reads nothing else, and
  can be turned off at any time. The app never uses it to read screen content from other apps.
- **Notifications (POST_NOTIFICATIONS).** To show the persistent "service running" notice and
  status messages.

## What is shared
If the owner connects the app to their business dashboard, the app sends a record of each
handled call and each SMS/WhatsApp reply (caller number, call type, time, duration, and
whether a reply was sent) to **that business's own dashboard server** so the owner can see
activity. Nothing is sent anywhere else.

## What is NOT done
- The app does **not** sell or share data with advertisers or third parties.
- The app does **not** upload the phone's contact list.
- The app does **not** read messages or screens of other apps.
- The accessibility service is **not** used for any purpose other than sending the WhatsApp
  auto-reply the owner explicitly enabled.

## Data retention and control
Call/SMS records sent to the business dashboard are retained by that business. On the phone,
the owner can press **Stop** to end all automatic replies, revoke any Android permission in
Settings, or uninstall the app to stop all processing.

## Children
The app is a business tool and is not directed at children.

## Contact
Om M. Patil — pom72103@gmail.com
