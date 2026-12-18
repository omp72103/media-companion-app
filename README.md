# Media Companion App

A tiny Android app that runs on the **business phone** and fully automates the
missed-call → SMS reply. No buttons, no manual steps — install it once and it
runs in the background forever.

## How it works
1. A customer calls the business number and hangs up (missed call) or you reject it.
2. The app detects it instantly from the phone's Call Log.
3. It checks your rules (triggers, business hours, cooldown) cached from the server.
4. It replies with your business info **using the phone's own SMS** — zero cost
   per message (uses the phone's existing SMS pack).
5. It reports the call + SMS to your dashboard so Call/SMS history stays live.

> Sending happens on the phone's own SIM, so there is no per-message charge and
> no paid SMS gateway required.

## One-time setup

### 1. Register a device in your app
- Open your Media app → **Auto Call SMS → Devices → Register**.
- Choose provider **native_android** and save.
- Copy the **Device ID** and **Token** shown for that device.

### 2. Build & install the companion app

**Option A — automatic (recommended, no Android Studio):**
Every push to `main` is built and **signed** by GitHub Actions
(`.github/workflows/build-companion-apk.yml`) and published as a **GitHub Release**:
- Download page file: `https://github.com/omp72103/media-companion-app/releases/latest/download/app-release.apk`
- Update feed the phones read: `.../releases/latest/download/update.json`
- Version numbers are automatic (`versionCode = 1000 + run number`, `versionName = 2.6.<run>`).
- Needs the repo secrets `RELEASE_KEYSTORE_B64`, `RELEASE_KEYSTORE_PASSWORD`, `RELEASE_KEY_ALIAS`.
  **Always use the same keystore** — Android only updates an app signed with the same key.

**Option B — local build:**
- Open this folder in **Android Studio** and run `assembleRelease` / Run on the phone.
  (Any Android 8.0 / API 26+ phone works.)
- On first launch, allow the requested permissions (Phone state, Call log, SMS).

### 3. Pair the app
- In the companion app, paste:
  - **App URL**: `https://media-agency.in`
  - **Device ID** and **Token** from step 1.
- Tap **Save & Start**, then **Sync Now** (should say "Synced ✓").
- That's it. The phone now auto-replies to every missed/rejected call.

## Staying alive (why it no longer stops after a few days)
- **Boot receiver** — after a reboot / dead battery / app update the monitor restarts by itself.
- **Watchdog worker (every ~15 min)** — restarts the service if Android killed it, scans the
  call log for calls it missed, uploads queued reports, and sends a **heartbeat** to Media
  (`nativeHeartbeat`) so the SMS App Control page shows the true state of every phone.
- **Phone-state receiver** — Android wakes the app on every call even if the service is dead.
- **Report outbox** — a report that can't be uploaded (offline / server down) is saved on the
  phone and retried (the server ignores duplicates by `eventId`). Nothing is lost for 7 days.
- **Calls found late** (phone was off for hours) are logged on the dashboard but not texted
  after 12 hours, so customers don't get an out-of-date "sorry we missed you".
- **Battery:** tap **Keep running in background** once on each phone and allow it. On
  Realme / Oppo / Vivo / Xiaomi / Samsung also enable **Auto-start / background activity**.
  No app can override those phone settings.

## Auto-update
- The app checks `update.json` about every 6 hours (and when opened). If the version is newer it
  downloads the APK from this repo's releases, verifies the SHA-256, and installs it.
- First time only: allow **Install unknown apps** for this app and tap **Install** once.
  Later updates are silent on Android 12+ when Android allows it; some phone brands still ask
  for a tap (the app shows a notification).
- Phones still running a version older than 2.6 have no updater: install 2.6+ manually once.
- **Never change the signing key**, and keep `targetSdk` at 34 (35 adds a time limit on this
  type of foreground service).

## Notes
- Rules and templates edited in the Media web app are re-synced to the phone on every call
  and about hourly.
- To change the business phone, install the app on the new phone and re-pair with the same
  Device ID & Token.

## Project structure
```
android-companion-app/
├── settings.gradle.kts
├── build.gradle.kts
├── gradle.properties
└── app/
    ├── build.gradle.kts
    └── src/main/
        ├── AndroidManifest.xml
        ├── res/layout/activity_main.xml
        └── java/com/media/companion/
            ├── MainActivity.kt        # setup screen
            ├── CallMonitorService.kt  # foreground call-log watcher
            ├── SmsEngine.kt           # rule eval + send + report
            ├── Config.kt              # pairing + cached sync + heartbeat
            ├── BootReceiver.kt        # auto-start on boot / after update
            ├── Scheduler.kt           # schedules the 15-min watchdog
            ├── MonitorWorker.kt       # watchdog: restart, scan, heartbeat, upload, update check
            ├── CallScanner.kt         # call-log scan (shared by service + worker)
            ├── PhoneStateReceiver.kt  # wakes the app on every call
            ├── Outbox.kt              # retry queue for reports
            ├── UpdateManager.kt       # self-update from GitHub Releases
            └── InstallResultReceiver.kt
