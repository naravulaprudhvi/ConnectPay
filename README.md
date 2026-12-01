# ConnectPay

ConnectPay is an Android demonstration application and companion backend combining **real-time private and group messaging**, a **simulated digital wallet (`₹10,000` demo balance)**, **peer-to-peer transfers**, **QR-powered group collections and payment requests**, **ConnectPay Pro (`₹1` / 30-day QR demo subscription)**, and **dual-provider Android push notifications (FCM + OneSignal)** on a Firebase Spark (free) + Render architecture.

> **Educational Demo Notice:** All balances and transactions use simulated `₹` (`INR` demo) funds. ConnectPay does **not** connect to real bank accounts, UPI rails, or production payment gateways.

---

## Documentation Index

| Document | Purpose |
|---|---|
| [`REQUIREMENTS.md`](REQUIREMENTS.md) | Hardware, OS, SDK, tooling, cloud accounts, and exact dependency versions |
| [`SETUP.md`](SETUP.md) | Step-by-step fresh-machine setup (Windows PowerShell + macOS/Linux), verification, and troubleshooting |
| [`ENVIRONMENT.md`](ENVIRONMENT.md) | Exhaustive reference of every config file, build property, secret, and environment variable |
| [`DEPLOYMENT.md`](DEPLOYMENT.md) | Local vs. production builds, signed APK/AAB release, Firebase, Render, and GitHub Actions CI/CD |
| [`docs/CONFIGURATION.md`](docs/CONFIGURATION.md) | Quick reference for local template files and Firestore TTL notes |
| [`docs/ONESIGNAL_SETUP.md`](docs/ONESIGNAL_SETUP.md) | Step-by-step OneSignal + FCM setup and device diagnostics |

---

## Core Features

| Area | Implemented Behavior |
|---|---|
| **Authentication & User Discovery** | Firebase Email/Password sign-up & login, owner-isolated private `users/{uid}` profiles, and exact-identifier search (username or email) backed by `publicProfiles/{uid}`, `publicUsernameIndex/{usernameLower}`, and `POST /api/users/lookup`. Starting a 1:1 chat requires no friend request or pre-added contact. |
| **1:1 & Group Chat** | Canonical 1:1 chats (`min(a,b)_max(a,b)`) preventing duplicate threads, multi-member groups (`grp_*`), image sharing (`chatMedia/`), WhatsApp-style `sent` → `delivered` → `read` status ticks, **Delete for me** / **Delete for everyone**, **Clear chat**, and chat conversation insights/export. |
| **15-Day Message Retention** | Messages include `expiresAt = sentAt + 15 days` (`MESSAGE_RETENTION_DAYS = 15`). `cleanupExpiredMessages` removes expired messages and chat media without deleting `wallets` or `transactions`. |
| **Simulated ₹10,000 Demo Wallet** | Atomic server-side wallet provisioning (`/api/wallet/ensure` on Render + `ensureWallet` Cloud Function) credits `₹10,000.00` (`1,000,000` paise) once per eligible account and logs a permanent `DEMO_CREDIT` entry. |
| **P2P Transfers, Collections & QR Pay** | Atomic P2P transfers, **Group Collections** (signed HMAC-SHA256 QR codes + share links), **Payment Requests** (Equal Split / Flexible Contribution with 10-minute expiry), and **CameraX + ML Kit** QR scanning with **ZXing** QR generation. |
| **ConnectPay Pro (Demo Subscription)** | Simulated **₹1 / 30-day** Pro subscription purchased via an app-generated QR code + hosted Render checkout webpage (`/pro/pay/:paymentId`), activating live **Pro** badges in Profile & Chat/Contacts views and handling renewal/expiry cleanly. |
| **Dual Push Notifications** | 6 high-importance Android notification channels (`*_v2`), Render Firestore listeners + direct notification triggers dispatching via **OneSignal** (`external_id = uid`) and **Firebase Cloud Messaging**, transactional deduplication (`notificationDeliveries`), foreground suppression (`ActiveChatTracker`), deep links (`connectpay://...`), and **Notification Diagnostics**. |
| **Hardened Security Rules** | `firebase/firestore.rules` & `firebase/storage.rules` isolate private `users/{uid}` documents, block client writes to `wallets`, `transactions`, `idempotencyKeys`, `groupCollections`, `paymentRequests`, and `proPayments`, and prevent full collection enumeration. |

---

## Architecture Overview

```text
+-----------------------------------+        HTTPS + Firebase ID Token        +--------------------------------------+
|     ConnectPay Android App        | --------------------------------------> |   render-notification-server         |
|  Kotlin + Jetpack Compose (MVVM)  |                                         |   Node.js 20 + Express + TypeScript  |
|  Firebase Auth / Firestore / FCM  | <-------------------------------------- |   Firebase Admin SDK + OneSignal API |
|  OneSignal v5 SDK + CameraX/MLKit |      Push (OneSignal + FCM Data/Alert)  |   Firestore Push Listeners + Pro Web |
+-----------------------------------+                                         +--------------------------------------+
                 |                                                                               |
                 | Client Auth, Real-Time Reads, Chat Writes, Storage Media                      | Atomic Admin Transactions
                 v                                                                               v
+---------------------------------------------------------------------------------------------------------------------+
|                               Firebase Project (Auth, Firestore, Storage, FCM)                                      |
|   + optional functions/ (Cloud Functions v2 mirror for Blaze plans + scheduled cleanup/expiry jobs)                 |
+---------------------------------------------------------------------------------------------------------------------+
```

- **Spark Plan Compatibility:** Core backend workflows (account directory lookup, atomic wallet funding/transfers, Group Collections, ConnectPay Pro payments, and real-time push listeners) run in `render-notification-server` using Firebase Admin SDK, allowing the project to run on Firebase's free **Spark** plan.
- **Optional Cloud Functions (`functions/`):** Mirrors wallet, user lookup, group collection, payment request, FCM trigger, and scheduled message retention (`cleanupExpiredMessages`) logic for Firebase **Blaze** deployments.

---

## Repository Structure

```text
ConnectPay/
├── .github/workflows/ci-deploy.yml   # GitHub Actions CI tests, debug APK build, optional Firebase deploy
├── app/                              # Android Kotlin + Jetpack Compose application (com.connectpay.app)
│   ├── src/main/java/com/connectpay/app/
│   │   ├── core/                     # Common formatters, Firebase provider/paths, ConnectPayApiClient, DataStore
│   │   ├── feature/                  # authentication, chat, collections, home, notifications, pro, profile, requests, scanner, settings, transactions, wallet
│   │   ├── navigation/               # Compose Navigation routes & ConnectPayNavHost
│   │   └── ui/                       # Material 3 theme (Navy #0F294A) & reusable Compose components
│   ├── src/test/                     # JVM unit tests
│   ├── build.gradle.kts              # Module Gradle configuration & BuildConfig fields
│   └── google-services.json.example  # Template for git-ignored app/google-services.json
├── docs/                             # Focused configuration and OneSignal setup notes
├── firebase/                         # Firestore rules, Storage rules, Firestore indexes, and emulator rules tests
├── functions/                        # Optional Firebase Cloud Functions v2 codebase (Node 20 + TypeScript)
├── gradle/                           # Gradle version catalog (libs.versions.toml) & wrapper (8.7)
├── render-notification-server/       # Express + TypeScript Render backend (notifications, wallet, collections, Pro)
│   ├── src/                          # Routes, Firebase Admin bootstrap, Firestore listeners, services, core logic
│   ├── test/                         # Node test runner suites
│   └── .env.example                  # Environment variable template for local / Render runs
├── .firebaserc.example               # Template for git-ignored .firebaserc
├── firebase.json                     # Firebase CLI configuration (Firestore rules/indexes, Storage, Functions)
├── local.properties.example          # Template for git-ignored local.properties
└── render.yaml                       # Render free Web Service blueprint
```

---

## Technology Stack (Verified)

| Layer | Stack & Versions |
|---|---|
| **Android App** | Kotlin `2.0.21`, AGP `8.5.2`, Gradle Wrapper `8.7`, JDK `17`, `minSdk 26`, `targetSdk 34`, `compileSdk 34`, Jetpack Compose BOM `2024.10.01`, Material 3, Navigation Compose `2.8.3`, DataStore `1.1.1`, Coroutines `1.9.0`, Coil `2.7.0`, CameraX `1.4.0`, ML Kit Barcode `17.3.0`, ZXing `3.5.3`, OneSignal `5.1.37`, Firebase BOM `33.5.1` |
| **Render Backend** | Node.js `>=20`, TypeScript `5.6.0`, Express `4.21.1`, `firebase-admin ^12.6.0`, `helmet ^8.0.0`, `express-rate-limit ^7.4.1` |
| **Cloud Functions** | Node.js `20`, TypeScript `5.6.0`, `firebase-admin ^12.6.0`, `firebase-functions ^6.0.1` (`us-central1`) |
| **Database & Rules** | Cloud Firestore, Firebase Storage, Firebase Auth, Firebase Cloud Messaging |

---

## Quick Start

1. Read [`REQUIREMENTS.md`](REQUIREMENTS.md) and install JDK 17, Android SDK (API 34), Node.js 20+, and Firebase CLI.
2. Follow [`SETUP.md`](SETUP.md) to configure Firebase, OneSignal, `render-notification-server/.env`, `app/google-services.json`, `.firebaserc`, and `local.properties`.
3. Run the verification suites from the repository root (Windows PowerShell):

```powershell
# 1. Render backend build + unit tests
npm.cmd --prefix render-notification-server test

# 2. Cloud Functions build + unit tests
npm.cmd --prefix functions test

# 3. Android unit tests & debug APK
.\gradlew.bat testDebugUnitTest assembleDebug --no-daemon

# 4. Firestore security rules tests (requires Firebase CLI + Java)
firebase.cmd emulators:exec --only firestore --project YOUR_FIREBASE_PROJECT_ID "node --test firebase/test/firestoreRules.test.mjs"
```

macOS / Linux users use `npm` and `./gradlew` instead of `npm.cmd` and `.\gradlew.bat`.

---

## Next Steps After Cloning

- **First-time local run:** Start with [`SETUP.md`](SETUP.md).
- **Configuring `.env` / secrets / CI:** Check [`ENVIRONMENT.md`](ENVIRONMENT.md).
- **Shipping an APK or deploying Render/Firebase:** Follow [`DEPLOYMENT.md`](DEPLOYMENT.md).
