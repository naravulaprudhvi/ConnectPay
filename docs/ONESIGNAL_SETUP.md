# ConnectPay OneSignal Integration Guide

This guide explains how ConnectPay integrates **OneSignal** push notifications using the Android app and the Render notification server (`render-notification-server`) without requiring the Firebase Blaze plan or Firebase Secret Manager.

---

## 1. Create a OneSignal Application & Connect Firebase (FCM)

1. Sign in to the [OneSignal Dashboard](https://dashboard.onesignal.com/) and create an app named **ConnectPay**.
2. Select **Google Android (FCM)** as the platform.
3. In the **Firebase Console** (`Project Settings -> Service accounts`), generate a Firebase Admin SDK private key JSON file for `connectpay-78ce0`.
4. Upload that Service Account JSON in OneSignal's Android platform setup so OneSignal can deliver push notifications through FCM.
5. Copy your **OneSignal App ID** (UUID format) and **REST API Key** from **Settings -> Keys & IDs**.

---

## 2. Configure the OneSignal App ID (Android Client)

**Never commit real keys or App IDs to git.**

Add `ONESIGNAL_APP_ID` to your git-ignored `local.properties` file (see `local.properties.example`):

```properties
ONESIGNAL_APP_ID=xxxxxxxx-xxxx-xxxx-xxxx-xxxxxxxxxxxx
```

Alternatively, pass it at build time via Gradle property or environment variable:

```bash
./gradlew assembleDebug -PONESIGNAL_APP_ID=xxxxxxxx-xxxx-xxxx-xxxx-xxxxxxxxxxxx
```

How it works in the Android app:
- `app/build.gradle.kts` exposes `BuildConfig.ONESIGNAL_APP_ID`.
- `ConnectPayApp.onCreate()` calls `container.oneSignalManager.initialize(this)` once (safe no-op if `ONESIGNAL_APP_ID` is blank or a placeholder).
- `AppContainer` binds the authenticated Firebase UID via `OneSignal.login(uid)` on sign-in and clears it via `OneSignal.logout()` on sign-out.
- `OneSignalManager` handles notification permission prompts, push subscription opt-in/out (`SettingsScreen`), foreground preference/duplicate filtering, and notification click deep-linking via `NotificationDeepLinkParser`.

---

## 3. Configure Render Notification Server Environment Variables

In the **Render Dashboard** for `render-notification-server` (or using `render.yaml`), configure:

- `FIREBASE_PROJECT_ID=connectpay-78ce0`
- `FIREBASE_SERVICE_ACCOUNT_JSON=<single-line Firebase Admin service account JSON>`
- `ONESIGNAL_APP_ID=<your OneSignal App ID UUID>`
- `ONESIGNAL_REST_API_KEY=<your OneSignal REST API Key>`

Security & reliability guarantees on `render-notification-server`:
- `ONESIGNAL_REST_API_KEY` is read strictly from `process.env` on Render and never exposed to Android or `/health`.
- `GET /health` returns `oneSignalConfigured` as a boolean only.
- `POST /api/notifications/chat-message` and `POST /api/notifications/onesignal/test` require a verified Firebase ID token (`Authorization: Bearer <token>`), and test pushes reject targeting any UID other than `req.authenticatedUid`.
- Duplicate sends are prevented via transactional Firestore locks (`notificationDeliveries/onesignal_{notificationId}`) and deterministic UUID `idempotency_key` headers sent to OneSignal.

---

## 4. How to Test Notifications on an Android Device

1. Install the debug APK built with `ONESIGNAL_APP_ID` and `app/google-services.json` on a physical Android device with Google Play Services.
2. Sign in with a ConnectPay account and grant **Notifications** permission when prompted.
3. Open **Notifications -> Notification Diagnostics** (bug icon) and verify:
   - `Notifications Permission: Granted` and `OneSignal: Subscribed (...)`
   - `Render Backend: https://...` and all notification channels show `High (Heads-up enabled)`.
   > For full project setup, environment variables, and troubleshooting, see [`SETUP.md`](../SETUP.md) and [`ENVIRONMENT.md`](../ENVIRONMENT.md).
4. Check `GET https://<your-render-url>/health` and confirm `firebaseAdminReady: true` and `oneSignalConfigured: true`.
5. Send a message, P2P transfer, or group payment request between two test accounts (or call `POST /api/notifications/onesignal/test` with a valid Firebase ID token) and verify deep-link navigation in foreground, background, and killed states.
