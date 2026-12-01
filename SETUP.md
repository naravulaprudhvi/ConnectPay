# ConnectPay Local & End-to-End Setup Guide

Follow these steps to clone **ConnectPay** onto a new machine, configure Firebase, OneSignal, and the Render Node.js backend, build the Android app, and verify every feature.

> **Primary Shell:** Windows PowerShell commands are shown first (`npm.cmd`, `.\gradlew.bat`, `firebase.cmd`). Where macOS/Linux commands differ, the Bash equivalent is noted right below.

---

## Step 1: Clone the Repository & Verify Prerequisites

Install all tools listed in [`REQUIREMENTS.md`](REQUIREMENTS.md), then verify your local environment:

### Windows (PowerShell)
```powershell
git clone https://github.com/naravulaprudhvi/ConnectPay.git
cd ConnectPay

java -version
node -v
npm.cmd -v
firebase.cmd --version
```

### macOS / Linux (Bash)
```bash
git clone https://github.com/naravulaprudhvi/ConnectPay.git
cd ConnectPay

java -version        # Expect Java 17
node -v              # Expect v20.x or newer
npm -v
firebase --version
```

Ensure Android SDK Platform **34** (`compileSdk = 34`, `targetSdk = 34`) is installed via Android Studio **SDK Manager**.

---

## Step 2: Configure Firebase Project (Spark Free Plan Compatible)

ConnectPay works on Firebase's free **Spark** plan when paired with `render-notification-server`.

1. **Create or select your Firebase project** in the [Firebase Console](https://console.firebase.google.com/).
2. **Enable core Firebase services:**
   - **Authentication** -> **Sign-in method** -> enable **Email/Password**.
   - **Cloud Firestore** -> create database in production mode.
   - **Cloud Storage** -> click **Get Started** to initialize your default storage bucket.
   - **Cloud Messaging** -> enabled by default for Android apps.
3. **Register the Android App (`com.connectpay.app`):**
   - Go to **Project Settings** -> **Your apps** -> **Add app** -> **Android**.
   - Enter Android package name: `com.connectpay.app` (must match `applicationId` in `app/build.gradle.kts`).
   - Download `google-services.json` and place it at:
     ```text
     app/google-services.json
     ```
     *(Never commit this file; it is git-ignored. Do not copy `app/google-services.json.example` directly — it contains dummy placeholders only.)*
4. **Generate a Firebase Admin Service Account Key:**
   - Go to **Project Settings** -> **Service accounts** -> **Generate new private key**.
   - Keep the downloaded JSON file **outside** the repository (or use a git-ignored filename) for Render / OneSignal setup.
5. **Configure Firebase CLI Project Alias & Deploy Rules/Indexes:**

```powershell
# Windows PowerShell
Copy-Item .firebaserc.example .firebaserc
# Edit .firebaserc and replace YOUR_FIREBASE_PROJECT_ID with your Firebase project ID
firebase.cmd login
firebase.cmd deploy --only firestore:rules,firestore:indexes,storage
```

*(macOS/Linux: `cp .firebaserc.example .firebaserc` and use `firebase deploy ...`.)*

> **Custom Firebase Project ID Note:** `render-notification-server/src/firebaseAdmin.ts` checks `projectId === EXPECTED_PROJECT_ID` (`"connectpay-78ce0"`). If you create a new Firebase project with a different ID, update `EXPECTED_PROJECT_ID` in `render-notification-server/src/firebaseAdmin.ts` before starting or deploying the backend.

---

## Step 3: Configure OneSignal (Push Notifications)

For detailed screenshots/notes see [`docs/ONESIGNAL_SETUP.md`](docs/ONESIGNAL_SETUP.md). Summary:

1. Create an app in the [OneSignal Dashboard](https://dashboard.onesignal.com/) and choose **Google Android (FCM)**.
2. Upload your Firebase Admin Service Account JSON from Step 2.4 under OneSignal Android platform settings.
3. From **Settings -> Keys & IDs**, copy:
   - **OneSignal App ID** (UUID format) — used by both Android and Render server.
   - **OneSignal REST API Key** — used **only** by the Render server (never put this in Android).

---

## Step 4: Configure & Run the Backend (`render-notification-server`)

The Render Node.js server handles exact-identifier user lookup, atomic demo wallet funding/transfers, Group Collections, ConnectPay Pro QR payments, and dual FCM + OneSignal push listeners.

### Windows (PowerShell)
```powershell
cd render-notification-server
npm.cmd ci
Copy-Item .env.example .env
```

### macOS / Linux (Bash)
```bash
cd render-notification-server
npm ci
cp .env.example .env
```

Edit `render-notification-server/.env` (git-ignored) and set your real values (see [`ENVIRONMENT.md`](ENVIRONMENT.md) for every variable):
- `FIREBASE_PROJECT_ID` (matches your `.firebaserc`)
- `FIREBASE_SERVICE_ACCOUNT_JSON` (your Service Account JSON compressed onto a single line) **or** `FIREBASE_CLIENT_EMAIL` + `FIREBASE_PRIVATE_KEY`
- `ONESIGNAL_APP_ID` and `ONESIGNAL_REST_API_KEY`
- `QR_SIGNING_SECRET` (generate a strong random string of **at least 32 characters**)
- `DEMO_MODE_ENABLED=true`
- `PUBLIC_BACKEND_URL=http://10.0.2.2:3000` (for local emulator testing; set your `https://...` Render URL in production)

Build, run backend tests, and start the server:

```powershell
# Still inside render-notification-server/
npm.cmd test
npm.cmd start
```

Verify the server is healthy in another terminal:

```powershell
Invoke-RestMethod -Uri "http://localhost:3000/health"
```
Confirm:
- `status: "ok"`
- `firebaseAdminReady: true`
- `firestoreListeners.active: true` and `lastError: null`
- `oneSignalConfigured: true`

---

## Step 5: Configure Cloud Functions Tests & Firestore Rules Emulator (Optional Blaze / Local CI)

Even on the Firebase Spark plan, run the Cloud Functions unit tests and Firestore Security Rules emulator locally to verify shared core logic and rules:

```powershell
# From repository root:
npm.cmd --prefix functions ci
npm.cmd --prefix functions test

# Firestore Rules Emulator suite (requires Java 21+ for recent firebase-tools + Firebase CLI):
firebase.cmd emulators:exec --only firestore --project YOUR_FIREBASE_PROJECT_ID "node --test firebase/test/firestoreRules.test.mjs"
```

---

## Step 6: Configure & Build the Android App

1. From the repository root, create `local.properties` (git-ignored) if Android Studio hasn't generated one yet:

```powershell
Copy-Item local.properties.example local.properties
```

2. Edit `local.properties` with your local SDK path and backend settings:

```properties
sdk.dir=C\:\\Users\\YOUR_USER\\AppData\\Local\\Android\\Sdk
NOTIFICATION_BACKEND_URL=http://10.0.2.2:3000
ONESIGNAL_APP_ID=xxxxxxxx-xxxx-xxxx-xxxx-xxxxxxxxxxxx
```

| Android Target | Recommended `NOTIFICATION_BACKEND_URL` |
|---|---|
| Android Emulator against local Node server | `http://10.0.2.2:3000` (debug builds only) |
| Physical Device against local PC on same Wi-Fi | `http://<YOUR_LAN_IP>:3000` (debug builds only) |
| Emulator or Physical Device against Render | `https://your-service.onrender.com` (required for release builds) |

3. **Run unit tests and build the Debug APK:**

```powershell
# Windows PowerShell
.\gradlew.bat testDebugUnitTest assembleDebug --no-daemon

# macOS / Linux
./gradlew testDebugUnitTest assembleDebug --no-daemon
```

Generated APK path: `app/build/outputs/apk/debug/app-debug.apk`.

> **Safe Build Behavior:** If `app/google-services.json` is missing, `app/build.gradle.kts` skips the `google-services` plugin so the project still compiles and renders `ConfigMissingScreen` ("Firebase setup needed") cleanly instead of crashing.

---

## Step 7: End-to-End Verification Checklist (Two Accounts)

Install `app-debug.apk` on two test devices/emulators (or test with two separate accounts) and verify:

1. **Auth & Welcome Credit:** Register **User A** and **User B**. Confirm both receive `₹10,000.00` once (`DEMO_CREDIT` in Transactions) and signing out/back in does not double-credit.
2. **User Discovery & 1:1 Chat:** Search exact username or email in **Contacts**, open chat directly (no approval needed), send text + image, and confirm real-time delivery/read ticks (`sent` -> `delivered` -> `read`).
3. **Notifications & Diagnostics:** Grant notification permission on Android 13+, open **Notifications -> Diagnostics**, confirm all 6 `*_v2` channels are **High (Heads-up enabled)**, `Render Backend` shows your URL, and `OneSignal` shows **Subscribed**. Test background/killed push notifications.
4. **Wallet, Transfers & Group Collections:** Send `₹100` from User A to User B; create a **Group Collection** or Group Chat payment request, generate QR, scan via **Scan & Pay**, pay, and verify updated balances/ledger on both devices.
5. **ConnectPay Pro Demo Subscription:** Open **Profile -> ConnectPay Pro**, tap **Subscribe to ConnectPay Pro (₹1 Demo)**, scan or open the generated payment URL (`/pro/pay/:paymentId`), tap **Pay ₹1 (Demo)**, return to the app, tap **Check Payment Status**, and confirm **ACTIVE (30 days)** plus the live **Pro** badge.

---

## Troubleshooting

### 1. App shows "Firebase setup needed" (`ConfigMissingScreen`)
- **Cause:** `app/google-services.json` is missing, empty, or does not match `com.connectpay.app`.
- **Fix:** Download a real `google-services.json` from Firebase Console -> Project Settings for `com.connectpay.app`, place it at `app/google-services.json`, and run **Sync Project with Gradle Files** (or re-run `.\gradlew.bat assembleDebug`).

### 2. Gradle fails on Java version, SDK path, or lock errors on Windows
- **Cause:** Wrong JDK (`!= 17`), missing `sdk.dir`, or stale daemon locks.
- **Fix:** Set Android Studio **Gradle JDK** to **17**, verify `sdk.dir` in `local.properties` escapes backslashes (`C\:\\...`) or uses forward slashes (`C:/...`), and pass `--no-daemon` if needed.

### 3. "Wallet initialization backend is unreachable" / `ConnectPayApiClient` errors
- **Cause:** `NOTIFICATION_BACKEND_URL` in `local.properties` is blank, points to `localhost` from an Android device (which refers to the phone itself), Render free tier is asleep, or a **release** build was given an `http://` URL.
- **Fix:**
  - Use `http://10.0.2.2:3000` on an emulator or your deployed `https://...` Render URL for physical devices and release builds.
  - Probe `GET <NOTIFICATION_BACKEND_URL>/health` in a browser or `curl` and verify `firebaseAdminReady: true`.
  - Allow ~30–60 seconds for a Render free-tier instance to wake up from cold sleep (the app also warms `/health` automatically).

### 4. Firestore `FAILED_PRECONDITION: The query requires an index` or `PERMISSION_DENIED`
- **Cause:** `firebase/firestore.rules` or `firebase/firestore.indexes.json` have not been deployed to your Firebase project, or an index is still building.
- **Fix:** Run `firebase.cmd deploy --only firestore:rules,firestore:indexes,storage` and wait until all composite & `messages` single-field overrides (`expiresAt`, `sentAt` ascending/descending/collection-group) finish building in Firebase Console -> Firestore -> Indexes.

### 5. Push Notifications Not Arriving (Foreground / Background / Killed)
- **Fix Checklist:**
  1. Confirm `POST_NOTIFICATIONS` permission is granted on Android 13+.
  2. Confirm `ONESIGNAL_APP_ID` is set in **both** `local.properties` (Android) and Render `.env` (Server), and `ONESIGNAL_REST_API_KEY` is valid on the server.
  3. Confirm you uploaded your Firebase Service Account JSON to OneSignal -> Android (FCM).
  4. Check `GET /health` -> `oneSignalConfigured: true` and `firestoreListeners.active: true`.
  5. Open **Notifications -> Notification Diagnostics** in-app and run a OneSignal/backend check; remember Case A intentionally suppresses chat banners while you are actively viewing that exact open chat.

### 6. `QrSigningSecret` / Collection QR Verification Errors
- **Cause:** `QR_SIGNING_SECRET` is missing or shorter than 32 characters on `render-notification-server`.
- **Fix:** Set `QR_SIGNING_SECRET` to a random string of at least 32 characters in `.env` / Render Dashboard and restart the service.

### 7. ConnectPay Pro Page Shows Expired or Status Doesn't Update in App
- **Cause:** Pro QR payment links expire after 15 minutes (`PRO_QR_EXPIRY_MS`), or `PUBLIC_BACKEND_URL` points to an unreachable host when scanning from another device.
- **Fix:** Generate a fresh QR in **ConnectPay Pro**, verify `PUBLIC_BACKEND_URL` / request host resolves from your browser, complete **Pay ₹1 (Demo)**, then tap **Check Payment Status** (or pull/re-enter the Pro screen) in the app.

### 8. Windows `npm` / `firebase` PowerShell Errors & Emulator Java Version
- **PowerShell script policy:** Run `npm.cmd` and `firebase.cmd` explicitly in PowerShell instead of `npm` or `firebase`.
- **`firebase-tools no longer supports Java version before 21`:** Recent `firebase-tools` releases require Java 21+ to start local emulators (even though `app/build.gradle.kts` compiles Android bytecode targeting Java 17). Temporarily prepend JDK 21+ or Android Studio's JBR `bin` folder to `PATH` before running `firebase.cmd emulators:exec`.
