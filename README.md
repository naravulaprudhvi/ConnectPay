# ConnectPay

ConnectPay is an Android Kotlin + Jetpack Compose application combining real-time 1:1 and group messaging with a simulated ₹ (`INR`) digital wallet, QR group payment requests, CameraX + ML Kit QR scanning, 15-day message retention, and Android push notifications.

> **Educational portfolio project.** All wallet balances and transfers use simulated demo funds (`₹` / paise). No real banking or payment providers are connected.

---

## Feature Status (Firebase Spark Free Plan vs. Blaze)

| Feature | Status on Spark (Free) | Notes |
| --- | --- | --- |
| **Firebase Auth (Register / Login / Logout)** | Ready | Email/Password + `users/{uid}` profile creation. |
| **1:1 & Group Chat + Read Receipts** | Ready | Real-time Firestore listeners (`limit(50)` / `limitToLast(100)`), single/double ticks (`readAt`), group `readBy`, image sharing (`Storage`). |
| **Chat & Transaction Push Notifications** | Ready via Render | Handled by `render-notification-server/` using Firebase Admin SDK Firestore listeners + startup catch-up + FCM multicast (`POST /debug/push` disabled in prod by default). |
| **Android High-Importance Channels & Deep Links** | Ready | 5 `IMPORTANCE_HIGH` channels (`*_v2`), API 33+ `POST_NOTIFICATIONS` permission, conversation collapse tags (`chat_<cid>`), token rotation & logout cleanup. |
| **Initial ₹5,000 Demo Wallet, P2P Transfers, QR Group Payment Requests & Hourly Cleanup** | Needs Blaze (or external host) | Client UI & Firestore rules are complete, but callable/trigger Cloud Functions (`functions/`) require the Firebase **Blaze** plan to deploy. Client UI hides expired messages (>15 days) automatically as a fallback. |

---

## Architecture

* **Android (`app/`)**: Kotlin, Jetpack Compose, Material 3, MVVM (`StateFlow` + Coroutines), Navigation Compose, DataStore Preferences, CameraX + ML Kit Barcode Scanning, ZXing QR generation, Coil.
* **Render Notification Server (`render-notification-server/`)**: Node.js 20 + Express + TypeScript service deployed on Render Free tier. Connects to Firestore via Firebase Admin SDK (`onSnapshot` listeners + 24h startup catch-up), verifies ID tokens, enforces per-device `notificationDeliveries` transactional locks (`lockOwnerId`, `sentTokenHashes`), stamps `pushSentAt` + `expiresAt`, prunes invalid FCM tokens, and exposes `GET /health`.
* **Firebase Config (`firebase/`)**: Hardened Firestore & Storage security rules and composite indexes ([firestore.rules](firebase/firestore.rules), [storage.rules](firebase/storage.rules), [firestore.indexes.json](firebase/firestore.indexes.json)).
* **Optional Cloud Functions (`functions/`)**: **Optional — requires Firebase Blaze plan.** Contains `createWalletOnSignup`, `ensureWallet`, `transferMoney`, `createGroupPaymentRequest`, `getPaymentRequestDetails`, `payGroupPaymentRequest`, `expirePaymentRequests`, `onMessageCreated`, and `cleanupExpiredMessages`.

---

## Prerequisites

* **Android**: Android Studio Ladybug+ (or Gradle CLI) with **JDK 17** and Android SDK (`compileSdk 34`, `minSdk 26`).
* **Backend**: **Node.js 20+** and `npm`.
* **Firebase Project**: A Firebase project (works on **Spark Free** for Auth, Firestore, Storage, FCM, and Render notifications).
* **Render**: Free Render account for hosting `render-notification-server/`.

---

## Running the Android App Locally

1. **Clone / open** the repository in Android Studio (or CLI).
2. **Create `local.properties`** (auto-created by Android Studio, git-ignored):
   ```properties
   sdk.dir=C:\\Users\\YOUR_USER\\AppData\\Local\\Android\\Sdk
   # Optional: set only if you want Android to also wake/ping Render immediately on message send
   # NOTIFICATION_BACKEND_URL=https://your-render-service.onrender.com
   ```
3. **Add `app/google-services.json`** (git-ignored):
   * In Firebase Console → **Project Settings → Your apps → Add Android app** with package name `com.connectpay.app`.
   * Download `google-services.json` and place it at `app/google-services.json` (see `app/google-services.json.example` for reference).
   * *Note*: Even without `app/google-services.json`, the project still compiles and passes JVM unit tests cleanly; running it without `google-services.json` displays an informative setup screen.
4. **Enable Firebase services** in Firebase Console:
   * **Authentication** → Sign-in method → enable **Email/Password**.
   * **Cloud Firestore** → Create database.
   * **Cloud Messaging** → Enabled automatically with Firebase.
   * *(Optional for chat/profile images)* **Storage** → Get Started.
5. **Build & install debug APK**:
   ```powershell
   .\gradlew.bat assembleDebug
   adb install -r app\build\outputs\apk\debug\app-debug.apk
   ```

---

## Deploying `render-notification-server/` on Render (Spark Compatible)

1. In Firebase Console → **Project Settings → Service accounts → Generate new private key**, download the Admin SDK JSON key (**never commit it to Git**).
2. On **Render**, create a **New Web Service** connected to your GitHub repository (or use the Blueprint in [render-notification-server/render.yaml](render-notification-server/render.yaml)):
   * **Root Directory**: `render-notification-server`
   * **Runtime**: `Node` (`>= 20`)
   * **Build Command**: `npm ci && npm run build`
   * **Start Command**: `npm start`
   * **Health Check Path**: `/health`
3. Add **Environment Variables** in Render (see `render-notification-server/.env.example`):
   * `NODE_ENV` = `production`
   * `FIREBASE_PROJECT_ID` = `<your-firebase-project-id>`
   * `FIREBASE_SERVICE_ACCOUNT_JSON` = `<single-line contents of downloaded service-account JSON>`
   * `NOTIFICATION_LOCK_TIMEOUT_MS` = `90000`
   * `FCM_REQUEST_TIMEOUT_MS` = `25000`
   * `ENABLE_DEBUG_PUSH` = `false`
4. Verify deployment: open `https://<your-render-service>.onrender.com/health` and confirm `{ "ok": true, "firebaseAdminReady": true, "listeners": { "active": true } }`.
5. **Set up an Uptime Pinger (recommended for Render Free tier)**:
   * Render Free instances sleep after ~15 minutes without inbound HTTP traffic, pausing live `onSnapshot` listeners until woken.
   * Add a free monitor (e.g., UptimeRobot or cron-job.org) pinging `GET https://<your-render-service>.onrender.com/health` every **5–10 minutes** to keep listeners warm and catch up any missed pushes.

---

## Deploying Firestore Rules, Indexes & Optional Blaze Functions

```powershell
copy .firebaserc.example .firebaserc
# Edit .firebaserc to set YOUR_FIREBASE_PROJECT_ID (git-ignored)

# Free on Spark plan:
firebase deploy --only firestore:rules,firestore:indexes

# Optional Storage rules (after enabling Storage in Console):
firebase deploy --only storage

# Optional Cloud Functions (requires Firebase Blaze plan):
cd functions && npm ci && npm test && cd ..
firebase deploy --only functions
```

---

## Running Tests

```powershell
# Android JVM unit tests & Debug APK (works without google-services.json)
.\gradlew.bat testDebugUnitTest assembleDebug --no-daemon

# Render Notification Server TypeScript build & unit tests
cd render-notification-server && npm ci && npm run build && npm test

# Optional Cloud Functions TypeScript build & unit tests
cd functions && npm ci && npm run build && npm test
```

---

## License

MIT — see [LICENSE](LICENSE).
