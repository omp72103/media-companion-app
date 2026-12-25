# Play Store publishing plan — Media Companion

**Goal:** get the app onto the Google Play Store so the phones install it from a *trusted
source*. That is what stops Google Pay / UPI being blocked — the block is triggered by a
**sideloaded** app using accessibility + SMS, not by WhatsApp itself. A Play-installed app
is exempt.

## Who does what

### Only you can do these (needs your Google account / ID / payment)
1. **Create a Google Play Developer account** — https://play.google.com/console/signup
   - One-time US$25 fee. Requires identity verification (government ID); for a business
     account, org verification too. **Start this first — verification can take 1–3 days.**
2. **Accept** the Play Developer Distribution Agreement.
3. **Create the app** in the Console, and **upload** the signed `.aab` (I produce this in CI).
4. **Decide signing** (see below) and complete the Data safety, Content rating, and
   Permissions declaration forms (text is written for you in STORE_LISTING_AND_DECLARATIONS.md).
5. **Host the privacy policy** and paste its URL into the listing (see below).
6. **Submit for review** and, once approved, **install the app from Play on the phones**
   (uninstall the sideloaded APK first — see signing note).

### I have done / will do (code, config, documents)
- [x] CI now also builds a **signed `.aab`** (Play's required format) — same keystore as the APK.
- [x] Privacy policy drafted — `PRIVACY_POLICY.md`.
- [x] Store listing, Data safety answers, and the SMS + Accessibility **declarations** drafted
      — `STORE_LISTING_AND_DECLARATIONS.md`.
- [ ] Re-implement the WhatsApp accessibility feature (OFF by default; only safe once installed
      from Play). Staged — build it after your account is underway.
- [ ] Mirror SMS controls/analytics for WhatsApp in the Base44 dashboard — blocked until the
      Base44 credits are topped up.

## The signing decision (important — affects self-update)
The app currently **self-updates by downloading APKs from GitHub**, signed with your keystore.
On Play this needs a decision, because of **Play App Signing**:

- **Recommended: let Play manage updates for the Play build.** Enroll your current keystore as
  the *upload key*; Play re-signs and distributes updates through the Store. On the Play build,
  the GitHub self-updater should be **disabled** (Play does updates). Phones that install from
  Play get updates from Play automatically.
- Consequence: a Play-installed app and a GitHub-sideloaded app have **different signatures**,
  so you cannot update one over the other. Pick **one** channel per phone. For the trusted-source
  benefit, the business phones must be on the **Play** channel (uninstall the sideloaded APK,
  then install from Play).

I will gate the self-updater so it's inert on the Play build before we ship WhatsApp.

## Hosting the privacy policy (quick options)
Play needs a public URL. Easiest:
- Enable **GitHub Pages** on this repo (Settings → Pages → deploy from `main`/`docs`), then the
  URL becomes `https://omp72103.github.io/media-companion-app/play/PRIVACY_POLICY` (rendered),
  **or**
- Paste the text into a free host (e.g. a public Google Doc set to "anyone with link", or a
  one-page site). Any stable public URL is fine.

## Realistic risk
The SMS-only app should pass review cleanly. The **accessibility/WhatsApp** part is a policy
grey zone (accessibility is officially for disability use). Plan: **ship SMS-only to Play
first** (gets the phones onto the trusted channel and ends the payment-block problem for the
SMS app), then add WhatsApp as an update. If that update is rejected, the fallback is the
**WhatsApp Cloud API** (server-side), which never needs accessibility and never blocks payments.

## Order of operations
1. You: start the Developer account + ID verification (today — longest lead time).
2. Me: finish the WhatsApp feature on a branch (gated off), keep CI producing the `.aab`.
3. You: host privacy policy, create the app, upload the `.aab`, fill forms, submit (SMS-only first).
4. Once approved: install from Play on the phones, uninstall the sideloaded APK.
5. Add WhatsApp as a Play update; if rejected, switch that piece to the Cloud API.
