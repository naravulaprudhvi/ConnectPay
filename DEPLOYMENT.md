# ConnectPay Build, Deployment & CI/CD Guide

This document explains how to separate local development from production, build Debug and Signed Release Android artifacts, deploy Firebase rules/indexes/storage (and optional Cloud Functions), and deploy the companion backend to **Render**.

> **Important Safety Rule:** Do not commit release keystores (`*.jks`, `*.keystore`), `keystore.properties`, `app/google-services.json`, `.firebaserc`, or `.env` files to Git.

---

## 1. Local Development vs. Production Separation

| Concern | Local Development | Production / Demo Cloud |
|---|---|---|
| **Backend URL (`NOTIFICATION_BACKEND_URL`)** | `http://10.0.2.2:3000` (emulator) or LAN HTTP (debug builds only) | `https://<your-render-service>.onrender.com` (**HTTPS required** in release builds) |
| **Node Environment (`NODE_ENV`)** | `development` | `production` (`render.yaml`) |
| **Debug Push Route (`POST /debug/push`)** | Enabled when `NODE_ENV !== "production"` | **Blocked** unless `ENABLE_DEBUG_PUSH=true` AND `x-admin-debug-secret` matches `ADMIN_DEBUG_SECRET` |
| **Demo Funds (`DEMO_MODE_ENABLED`)** | `true` (credits `₹10,000.00` once per new account) | Keep `true` for student/portfolio demos; set `false` to disable welcome credits |
| **Android Signing** | Automatic debug keystore | Signed release `.jks` referenced by git-ignored `keystore.properties` with R8 minification & resource shrinking enabled |
| **Pro Hosted Checkout URL (`PUBLIC_BACKEND_URL`)** | Request host / `http://10.0.2.2:3000` | Explicit `https://<your-render-service>.onrender.com` |

---

## 2. Android Builds (Debug APK, Release APK, and Play Store AAB)

### 2.1 Debug APK (Testing & QA)

```powershell
# Windows PowerShell
.\gradlew.bat clean testDebugUnitTest assembleDebug --no-daemon

# Or override backend/OneSignal at build time without editing local.properties:
.\gradlew.bat assembleDebug -PNOTIFICATION_BACKEND_URL="https://connectpay.onrender.com" -PONESIGNAL_APP_ID="<your-uuid>"
```
Output: `app/build/outputs/apk/debug/app-debug.apk`

### 2.2 Generate a Release Keystore (One-Time)

Store the keystore **outside** the repository folder (for example `C:\keys\connectpay-release.jks`):

```powershell
keytool -genkeypair -v -keystore C:\keys\connectpay-release.jks -alias connectpay -keyalg RSA -keysize 2048 -validity 10000
```

Create git-ignored `keystore.properties` at the repository root:

```properties
storeFile=C:/keys/connectpay-release.jks
storePassword=YOUR_KEYSTORE_PASSWORD
keyAlias=connectpay
keyPassword=YOUR_KEY_PASSWORD
```

### 2.3 Build Signed Release APK & AAB

Release builds in `app/build.gradle.kts` enable `isMinifyEnabled = true`, `isShrinkResources = true`, and `proguard-rules.pro` (preserving Firebase model classes and OneSignal SDK v5 symbols), and **enforce HTTPS** for `NOTIFICATION_BACKEND_URL`.

1. Verify `local.properties` (or `-P` flags) sets an **`https://`** `NOTIFICATION_BACKEND_URL` and valid `ONESIGNAL_APP_ID`.
2. Ensure `app/google-services.json` is present and matches `com.connectpay.app`.
3. Build artifacts:

```powershell
.\gradlew.bat testDebugUnitTest assembleRelease bundleRelease --no-daemon
```

Generated release artifacts:
- **Release APK:** `app/build/outputs/apk/release/app-release.apk`
- **Android App Bundle (Play Store):** `app/build/outputs/bundle/release/app-release.aab`

---

## 3. Firebase Deployment

### 3.1 Spark (Free) Plan — Security Rules, Indexes & Storage Rules

ConnectPay runs fully on Firebase's free **Spark** plan when `render-notification-server` handles server-side operations. Always deploy rules & indexes together:

```powershell
npm.cmd --prefix functions test
firebase.cmd emulators:exec --only firestore --project YOUR_FIREBASE_PROJECT_ID "node --test firebase/test/firestoreRules.test.mjs"
firebase.cmd deploy --only firestore:rules,firestore:indexes,storage
```

What this deploys (`firebase.json`):
- `firebase/firestore.rules` — Owner-only `users/{uid}`, private subcollections, participant-only chat/messages, server-only wallets/transactions/collections/requests/proPayments.
- `firebase/firestore.indexes.json` — Composite indexes and `messages` single-field `expiresAt` & `sentAt` overrides.
- `firebase/storage.rules` — Authenticated `profilePhotos/` (2 MB max) and participant-only `chatMedia/` (5 MB max).

### 3.2 Blaze Plan (Optional) — Cloud Functions v2 (`functions/`)

If you upgrade your Firebase project to **Blaze** and want Cloud Functions callable mirrors + scheduled jobs (`cleanupExpiredMessages`, `expirePaymentRequests`):

```powershell
cd functions
npm.cmd ci
npm.cmd test
cd ..
firebase.cmd deploy --only functions
```
*(Remember to configure `QR_SIGNING_SECRET` for Functions if using Group Collections exclusively via Cloud Functions.)*

---

## 4. Render Backend Deployment (`render-notification-server`)

The repository includes [`render.yaml`](render.yaml) defining the `connectpay-notification-server` Node.js Web Service:
- **Root Directory:** `render-notification-server`
- **Build Command:** `npm install && npm run build`
- **Start Command:** `npm start` (`node dist/index.js`)
- **Health Check Path:** `/health`
- **Plan:** `free`

### 4.1 Deploy via Render Blueprint or Dashboard

1. Push your repository to GitHub (never commit `.env` or keys).
2. In **Render Dashboard**, create a **Blueprint** from `render.yaml` or create a **Web Service** targeting `render-notification-server`.
3. Configure these environment variables in Render -> **Environment** (see [`ENVIRONMENT.md`](ENVIRONMENT.md)):
   - `NODE_ENV=production`
   - `FIREBASE_PROJECT_ID=connectpay-78ce0` *(or match your modified `EXPECTED_PROJECT_ID`)*
   - `FIREBASE_SERVICE_ACCOUNT_JSON=<single-line Firebase Admin JSON>`
   - `ONESIGNAL_APP_ID=<your OneSignal App ID UUID>`
   - `ONESIGNAL_REST_API_KEY=<your OneSignal REST API Key>`
   - `QR_SIGNING_SECRET=<random 32+ char secret>`
   - `PUBLIC_BACKEND_URL=https://<your-render-service>.onrender.com`
   - `DEMO_MODE_ENABLED=true` *(set `false` if disabling ₹10,000 starter demo balance)*
   - `NOTIFICATION_LOCK_TIMEOUT_MS=90000`, `FCM_REQUEST_TIMEOUT_MS=25000`, `ONESIGNAL_REQUEST_TIMEOUT_MS=15000`
4. Deploy and verify `GET https://<your-render-service>.onrender.com/health` returns HTTP `200` with:
   - `"firebaseAdminReady": true`
   - `"firestoreListeners": { "active": true, "lastError": null, ... }`
   - `"oneSignalConfigured": true`

### 4.2 Implemented Backend Endpoints Reference

| Method & Path | Auth | Purpose |
|---|---|---|
| `GET /health` | Public | Health check, Firebase Admin status, Firestore listener state, boolean `oneSignalConfigured` |
| `GET /pro/pay/:paymentId` | Public | Hosted mobile-friendly ConnectPay Pro demo QR payment webpage (`₹1` / 30 days) |
| `POST /api/pro/complete-payment` | Web checkout / Session | Completes a pending ConnectPay Pro QR payment atomically and activates 30-day Pro |
| `POST /api/pro/create-payment` | Firebase ID Token | Creates a 15-minute `PENDING` Pro QR payment session |
| `GET /api/pro/status` | Firebase ID Token | Resolves effective Pro status (`FREE` / `ACTIVE` / `EXPIRED`) |
| `GET /api/pro/payment/:paymentId` | Firebase ID Token | Reads Pro payment session status |
| `POST /api/users/lookup` | Firebase ID Token | Exact username/email public profile lookup |
| `POST /api/users/public-batch` | Firebase ID Token | Batch public profile fetch by UIDs |
| `POST /api/wallet/ensure` | Firebase ID Token | Idempotent wallet creation & eligible `₹10,000` demo credit |
| `POST /api/wallet/transfer` | Firebase ID Token | Atomic P2P wallet transfer with idempotency key |
| `POST /api/collections/create` | Firebase ID Token | Create signed Group Collection |
| `POST /api/collections/details` | Firebase ID Token | Verify & inspect Group Collection details |
| `POST /api/collections/contribute` | Firebase ID Token | Atomic contribution to a Group Collection |
| `POST /api/collections/cancel` | Firebase ID Token | Cancel creator's open Group Collection |
| `POST /api/notifications/chat-message` | Firebase ID Token | Dispatch chat push (OneSignal + FCM) for sender-authored message |
| `POST /api/notifications/onesignal/test` | Firebase ID Token | Send a test OneSignal notification to the authenticated caller only |
| `POST /debug/push` | Dev / `x-admin-debug-secret` | Debug push utility (disabled in production by default) |

---

## 5. GitHub Actions CI/CD (`.github/workflows/ci-deploy.yml`)

Every push or pull request to `main` / `master` runs three parallel jobs:
1. **`functions-test`**: `cd functions && npm ci && npm test`
2. **`render-server-test`**: `cd render-notification-server && npm ci && npm test`
3. **`android-build-test`**: `./gradlew testDebugUnitTest --no-daemon`, `./gradlew assembleDebug --no-daemon`, and uploads `connectpay-debug-apk`.

Manual **`workflow_dispatch`** optionally runs **`firebase-deploy`** (`deploy_firebase=true` and optional `deploy_functions=true`) when `FIREBASE_SERVICE_ACCOUNT` is configured in GitHub Secrets.

---

## 6. Deployment Checklist & Troubleshooting

### Pre-Release Checklist
- [ ] `render-notification-server` `/health` reports `firebaseAdminReady: true`, `oneSignalConfigured: true`, `lastError: null`.
- [ ] `NOTIFICATION_BACKEND_URL` uses `https://` for release builds (`assembleRelease` / `bundleRelease`).
- [ ] `NODE_ENV=production` and `ENABLE_DEBUG_PUSH` is unset or `false` on Render.
- [ ] `firebase/firestore.rules`, `firebase/firestore.indexes.json`, and `firebase/storage.rules` are deployed and active.
- [ ] All automated tests (`render-notification-server`, `functions`, `firebase` rules, Android unit tests) pass cleanly.
- [ ] `git status` confirms no `.env`, `google-services.json`, `.firebaserc`, `keystore.properties`, or `.jks` files are staged or tracked.

### Deployment Issues
- **Render `/health` shows `lastError: "9 FAILED_PRECONDITION: ... sentAt"`:** Deploy updated `firebase/firestore.indexes.json` (`firebase.cmd deploy --only firestore:indexes`) and wait a few minutes for single-field `messages.sentAt` collection/collection-group indexes to finish building.
- **Release APK fails to reach backend with HTTPS/cleartext error:** Rebuild release APK with an `https://` `NOTIFICATION_BACKEND_URL`; `http://` URLs are deliberately blocked when `BuildConfig.DEBUG == false`.
- **Render returns `Firebase Admin credentials missing` or `project_id mismatch`:** Check `FIREBASE_SERVICE_ACCOUNT_JSON` is valid single-line JSON and `project_id` matches `EXPECTED_PROJECT_ID` (`connectpay-78ce0` unless updated in `render-notification-server/src/firebaseAdmin.ts`).
