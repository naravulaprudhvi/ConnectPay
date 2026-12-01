# ConnectPay Environment & Configuration Reference

This guide documents **every configuration file, build property, secret, and environment variable** across the Android app, Render notification server, optional Firebase Cloud Functions, and GitHub Actions CI.

> **Security Rule:** Never commit real credentials, API keys, keystores, `google-services.json`, `.firebaserc`, `local.properties`, or `.env` files. All sensitive files listed below are excluded by `.gitignore`.

---

## 1. Configuration Files Overview

| File Path | Status in Git | Purpose | Template Provided |
|---|---|---|---|
| `local.properties` | **Git-ignored** (local developer config) | Android SDK location (`sdk.dir`) + local `NOTIFICATION_BACKEND_URL` and `ONESIGNAL_APP_ID` | `local.properties.example` |
| `app/google-services.json` | **Git-ignored** (Firebase config) | Android Firebase client configuration for `com.connectpay.app` | `app/google-services.json.example` |
| `keystore.properties` | **Git-ignored** (release secret) | Signing store path, alias, and passwords for `assembleRelease` / `bundleRelease` | Documented in [`DEPLOYMENT.md`](DEPLOYMENT.md) |
| `.firebaserc` | **Git-ignored** (CLI binding) | Default Firebase project ID used by `firebase` CLI commands | `.firebaserc.example` |
| `render-notification-server/.env` | **Git-ignored** (server secrets) | Local environment variables for running the Express server on Node 20 | `render-notification-server/.env.example` |
| `firebase/firestore.rules`, `firebase/storage.rules`, `firebase/firestore.indexes.json` | **Tracked** | Database/Storage security rules and Firestore indexes | — |
| `render.yaml` | **Tracked** | Render Blueprint declaring service settings and required secret keys (`sync: false`) | — |
| `.gradle/`, `.kotlin/`, `app/build/`, `dist/`, `lib/`, `node_modules/` | **Git-ignored** (generated) | Build caches, compiled TypeScript outputs, APKs/AABs, and installed packages | — |

---

## 2. Android Client Variables (`app/build.gradle.kts`)

### 2.1 Configurable Properties & Environment Overrides

`app/build.gradle.kts` reads `NOTIFICATION_BACKEND_URL` and `ONESIGNAL_APP_ID` in the following **priority order**:
1. Gradle project property (`-PKEY=value`)
2. Root `local.properties` (`KEY=value`)
3. Process environment variable (`System.getenv("KEY")`)
4. Empty string fallback `""`

| Variable / Key | Required? | Secret? | Default / Example | Used By |
|---|---|---|---|---|
| `sdk.dir` | **Required** (local IDE/Gradle unless `ANDROID_HOME` is set) | No (machine path) | `C:\\Users\\<you>\\AppData\\Local\\Android\\Sdk` | Android Gradle Plugin (`local.properties` only) |
| `NOTIFICATION_BACKEND_URL` | **Required** for wallet, user lookup, Pro & Render pushes | No (public URL) | `https://your-render-service.onrender.com` (or `http://10.0.2.2:3000` on Android emulator) | `ConnectPayApiClient`, `NotificationBackendClient`, `RenderProRepository`, `NotificationDiagnostics` |
| `ONESIGNAL_APP_ID` | Optional (safe no-op if blank) | Public App UUID | `xxxxxxxx-xxxx-xxxx-xxxx-xxxxxxxxxxxx` | `ConnectPayApp` -> `OneSignalManager` |
| `storeFile` | Required for release signing only | Path | `C:/path/to/connectpay-release.jks` | `keystore.properties` |
| `storePassword` | Required for release signing only | **Secret** | `YOUR_STORE_PASSWORD` | `keystore.properties` |
| `keyAlias` | Required for release signing only | No | `connectpay` | `keystore.properties` |
| `keyPassword` | Required for release signing only | **Secret** | `YOUR_KEY_PASSWORD` | `keystore.properties` |

### 2.2 Fixed BuildConfig Constants (`app/build.gradle.kts`)

| BuildConfig Field | Type | Value | Meaning |
|---|---|---|---|
| `DEMO_STARTING_BALANCE_MINOR` | `long` | `1000000L` | ₹10,000.00 in paise displayed in demo onboarding/wallet copy |
| `MESSAGE_RETENTION_DAYS` | `int` | `15` | 15-day message retention window shown in Settings and enforced on message expiry |

> **Important Release Rule:** `ConnectPayApiClient` and `NotificationBackendClient` allow `http://` **only** in debug builds (`BuildConfig.DEBUG == true`) for local emulator/LAN testing. Release builds reject non-HTTPS backend URLs.

---

## 3. Render Notification Server Environment Variables (`render-notification-server`)

Configure these in `render-notification-server/.env` for local development or in the **Render Dashboard -> Environment** for production.

| Variable | Required? | Secret? | Default / Example | Purpose |
|---|---|---|---|---|
| `PORT` | Optional | No | `3000` | HTTP port bound by Express (`render-notification-server/src/index.ts`). Render injects `PORT` automatically. |
| `NODE_ENV` | Recommended (`production` on Render) | No | `development` / `production` | Controls production guards (such as disabling `/debug/push` unless explicitly overridden). |
| `FIREBASE_PROJECT_ID` | **Required** | No | `connectpay-78ce0` | Must match your Firebase project and `EXPECTED_PROJECT_ID` in `render-notification-server/src/firebaseAdmin.ts`. |
| `FIREBASE_SERVICE_ACCOUNT_JSON` | **Required** (unless split keys below are set) | **Secret** | Single-line Firebase Admin Service Account JSON | Authenticates Firebase Admin SDK (`Auth`, `Firestore`, `Messaging`). |
| `FIREBASE_CLIENT_EMAIL` | Alternative to `FIREBASE_SERVICE_ACCOUNT_JSON` | **Secret** | `firebase-adminsdk-xxxx@project.iam.gserviceaccount.com` | Split service account client email (`firebaseAdmin.ts`). |
| `FIREBASE_PRIVATE_KEY` | Alternative to `FIREBASE_SERVICE_ACCOUNT_JSON` | **Secret** | `"-----BEGIN PRIVATE KEY-----\n...\n-----END PRIVATE KEY-----\n"` | Split private key (`\\n` escapes are normalized automatically). |
| `ONESIGNAL_APP_ID` | Required for OneSignal push | Public App UUID | `xxxxxxxx-xxxx-xxxx-xxxx-xxxxxxxxxxxx` | Validated by `resolveOneSignalEnvConfig()` (`oneSignalCore.ts`). |
| `ONESIGNAL_REST_API_KEY` | Required for OneSignal push | **Secret** | OneSignal REST API Key (`>=16` chars) | Authorizes server calls to `https://api.onesignal.com/notifications`. Never exposed to Android or `/health`. |
| `ONESIGNAL_REQUEST_TIMEOUT_MS` | Optional | No | `15000` | Timeout (ms, min 1000) for OneSignal REST API requests (`oneSignalService.ts`). |
| `NOTIFICATION_LOCK_TIMEOUT_MS` | Optional | No | `90000` | Stale-lock recovery window (ms, min 5000) in `notificationDeliveries` transactions. |
| `FCM_REQUEST_TIMEOUT_MS` | Optional | No | `25000` | Timeout (ms, min 5000) for FCM multicast sends. |
| `QR_SIGNING_SECRET` | **Required** for Group Collections | **Secret** | Random `>=32` character string | Signs & verifies Group Collection QR payloads (`groupCollectionCore.ts`). |
| `DEMO_MODE_ENABLED` | Optional | No | `true` | Enables initial simulated demo credit when `!= "false" / "0" / "off"` (`walletCore.ts`). |
| `DEMO_STARTING_BALANCE_MINOR` | Optional | No | `1000000` | Starting simulated wallet credit in paise (`walletCore.ts`). |
| `NEW_ACCOUNT_CUTOFF_ISO` | Optional | No | `""` (empty) | Optional ISO-8601 timestamp gating welcome credits by Auth creation time (`walletService.ts`). |
| `PUBLIC_BACKEND_URL` | Recommended in production | No | `https://your-render-service.onrender.com` | Public base URL embedded in ConnectPay Pro QR payment links (`/pro/pay/:paymentId`). |
| `ENABLE_DEBUG_PUSH` | Optional | No | `false` | Enables `POST /debug/push` in non-dev environments when set to `"true"`. |
| `ADMIN_DEBUG_SECRET` | Required if `ENABLE_DEBUG_PUSH=true` in production | **Secret** | Random string | Shared header secret checked on `POST /debug/push` (`x-admin-debug-secret`). |

> **Portability Note (`firebaseAdmin.ts`):** `render-notification-server/src/firebaseAdmin.ts` currently validates `projectId === EXPECTED_PROJECT_ID` (`"connectpay-78ce0"`). If you clone ConnectPay onto your own Firebase project with a different project ID, update `EXPECTED_PROJECT_ID` in `render-notification-server/src/firebaseAdmin.ts` and `FIREBASE_PROJECT_ID` in `.env` / `render.yaml`.

---

## 4. Firebase Cloud Functions Parameters (`functions/`)

If you deploy Cloud Functions on a **Blaze** plan, `functions/src/wallet.ts` and `functions/src/groupCollectionCore.ts` use:

| Parameter / Env Key | Type | Default | Description |
|---|---|---|---|
| `DEMO_STARTING_BALANCE_MINOR` | `defineInt` | `1000000` | Starting simulated wallet credit in paise (`₹10,000.00`). |
| `DEMO_MODE_ENABLED` | `defineBoolean` | `true` | Enables demo starting credit on eligible accounts. |
| `NEW_ACCOUNT_CUTOFF_ISO` | `defineString` | `""` | Optional ISO-8601 cutoff separating legacy pre-reset accounts. |
| `QR_SIGNING_SECRET` | `process.env` / Functions Secret | `""` | HMAC-SHA256 signing secret for Group Collection QR codes (`firebase functions:secrets:set QR_SIGNING_SECRET`). |

---

## 5. GitHub Actions CI/CD Secrets & Variables (`.github/workflows/ci-deploy.yml`)

| GitHub Setting | Kind | Required? | Purpose |
|---|---|---|---|
| `GOOGLE_SERVICES_JSON_BASE64` | Secret | Optional (only if you want CI APK to include Firebase config) | Base64-encoded `app/google-services.json` decoded before `assembleDebug`. |
| `NOTIFICATION_BACKEND_URL` | Secret | Optional (defaults to `https://connectpay.onrender.com`) | Injected into Gradle during `testDebugUnitTest` and `assembleDebug`. |
| `ONESIGNAL_APP_ID` | Secret | Optional (defaults to `""`) | Injected into Gradle during `testDebugUnitTest` and `assembleDebug`. |
| `FIREBASE_SERVICE_ACCOUNT` | Secret | Required only for manual `workflow_dispatch` with `deploy_firebase=true` | Authorizes `firebase deploy` in CI. |
| `FIREBASE_PROJECT_ID` | Repository Variable | Optional (defaults to `connectpay-78ce0`) | Target project written into temporary `.firebaserc` during CI deploy. |

---

## 6. Safe Dummy Templates

### Root `local.properties` (example)
```properties
sdk.dir=C\:\\Users\\YOUR_USER\\AppData\\Local\\Android\\Sdk
NOTIFICATION_BACKEND_URL=https://your-render-service.onrender.com
ONESIGNAL_APP_ID=00000000-0000-0000-0000-000000000000
```

### Root `.firebaserc` (example)
```json
{
  "projects": {
    "default": "your-firebase-project-id"
  }
}
```
