# ConnectPay Project Requirements

This document lists every tool, SDK, account, permission, and dependency version required to build, test, run, and deploy **ConnectPay** on a clean machine.

---

## 1. Workstation & System Requirements

| Requirement | Supported / Verified Specification | Notes |
|---|---|---|
| **Operating System** | Windows 10/11 (primary tested), macOS, or Linux | Commands in [`SETUP.md`](SETUP.md) provide Windows PowerShell primary examples plus macOS/Linux equivalents. |
| **Java Development Kit (JDK)** | **JDK 17** for Gradle (`jvmTarget = "17"`); **Java 21+** required if running `firebase-tools` local emulators | `app/build.gradle.kts` compiles with `JavaVersion.VERSION_17`; recent `firebase-tools` emulators require Java 21+ (Android Studio's bundled `jbr` works cleanly). |
| **Android Studio** | Android Studio Ladybug / Koala or newer (with AGP `8.5.2` support) | Optional for CLI builds, recommended for device debugging and Compose previews. |
| **Android SDK** | **Compile/Target SDK 34** (Android 14), **Min SDK 26** (Android 8.0), Android SDK Platform-Tools (`adb`), Build-Tools matching SDK 34 | Set `sdk.dir` in git-ignored `local.properties`. |
| **Gradle** | **Gradle Wrapper `8.7`** (`gradle/wrapper/gradle-wrapper.properties`) | Bundled via `gradlew.bat` / `./gradlew`; no separate global Gradle install needed. |
| **Node.js & npm** | **Node.js `>=20`** (recommended Node 20 LTS) + matching `npm` | Verified in `render-notification-server/package.json`, `functions/package.json`, and `.github/workflows/ci-deploy.yml`. |
| **Git** | Git 2.30+ | Used for cloning and workspace status checks. |
| **Firebase CLI** | `firebase-tools` (latest via `npm install -g firebase-tools`) | Needed for deploying Firestore/Storage rules & indexes and running `firebase emulators:exec`. |

---

## 2. Mobile Device / Emulator Requirements

- **OS Level:** Android 8.0 (API 26) or higher (`minSdk = 26`).
- **Google Play Services:** Required for Firebase Authentication, Cloud Firestore, Firebase Cloud Messaging (FCM), OneSignal push delivery, and ML Kit Barcode Scanning.
- **Physical Device Recommended:** CameraX + ML Kit QR scanning (`QrScannerScreen`) and real background/killed-state FCM + OneSignal push notifications are best verified on a physical Android device running Android 10–15.
- **Android 13+ (API 33+):** Requires granting the runtime `POST_NOTIFICATIONS` permission for heads-up alerts.

---

## 3. Cloud Accounts & Plan Requirements

| Service | Plan Needed | Purpose |
|---|---|---|
| **Firebase** | **Spark (Free)** works with `render-notification-server` | Provides Firebase Auth (Email/Password), Cloud Firestore, Cloud Storage, FCM, and Admin SDK service account credentials. |
| **Firebase Blaze Plan** | Optional (only for `functions/`) | Required **only** if deploying Cloud Functions (`functions/src/`) and scheduled Cloud Scheduler jobs (`cleanupExpiredMessages`, `expirePaymentRequests`). |
| **Render** | **Free Web Service** (`render.yaml`) | Hosts `render-notification-server` (HTTP API, Pro hosted QR payment webpage, Firestore push listeners, OneSignal + FCM dispatch). |
| **OneSignal** | Free tier | Delivers high-reliability Android push notifications linked via Firebase Service Account credentials. |
| **GitHub** | Optional | Automated CI builds/tests and manual `workflow_dispatch` Firebase deployment via `.github/workflows/ci-deploy.yml`. |

---

## 4. Android App Dependencies (`gradle/libs.versions.toml`)

| Category | Library / Plugin | Exact Version |
|---|---|---|
| Build Plugins | Android Gradle Plugin (`com.android.application`), Kotlin Android / Compose (`2.0.21`), Google Services (`4.4.2`) | AGP `8.5.2`, Kotlin `2.0.21`, Google Services `4.4.2` |
| AndroidX & Compose | `androidx.core:core-ktx`, `lifecycle-*`, `activity-compose`, `compose-bom`, `navigation-compose`, `datastore-preferences` | Core `1.13.1`, Lifecycle `2.8.7`, Activity `1.9.3`, Compose BOM `2024.10.01`, Nav `2.8.3`, DataStore `1.1.1` |
| Firebase | `com.google.firebase:firebase-bom` (`auth`, `firestore`, `messaging`, `storage`, `functions`) | Firebase BOM `33.5.1` |
| Push Notifications | `com.onesignal:OneSignal` | `5.1.37` |
| Camera, QR & Images | CameraX (`core`, `camera2`, `lifecycle`, `view`), ML Kit Barcode Scanning, ZXing Core, Guava Android, Coil Compose | CameraX `1.4.0`, ML Kit `17.3.0`, ZXing `3.5.3`, Guava `33.3.1-android`, Coil `2.7.0` |
| Coroutines & Testing | `kotlinx-coroutines-android`, `kotlinx-coroutines-play-services`, `kotlinx-coroutines-test`, `junit` | Coroutines `1.9.0`, JUnit `4.13.2` |

### Declared Android Permissions (`app/src/main/AndroidManifest.xml`)

- `android.permission.INTERNET` — Firebase services, Render backend HTTPS calls, FCM, and OneSignal.
- `android.permission.POST_NOTIFICATIONS` — Runtime permission on Android 13+ for heads-up alerts.
- `android.permission.WAKE_LOCK` — Bounded wake lock during background FCM handling (`ConnectPayMessagingService`).
- `android.permission.CAMERA` — Runtime permission for QR scanning (`hardware.camera` is `required="false"`).
- `android.permission.VIBRATE` — High-importance notification channel vibration.

---

## 5. Backend & Rules Dependencies

### `render-notification-server/package.json`

- **Runtime:** Node.js `>=20`
- **Dependencies:**
  - `express` (`^4.21.1`)
  - `express-rate-limit` (`^7.4.1`)
  - `firebase-admin` (`^12.6.0`)
  - `helmet` (`^8.0.0`)
  - `typescript` (`^5.6.0`)
  - `@types/express` (`^4.17.21`)
  - `@types/node` (`^22.0.0`)

### `functions/package.json` (Optional Blaze Deployment & CI)

- **Runtime:** Node.js `20`
- **Dependencies:**
  - `firebase-admin` (`^12.6.0`)
  - `firebase-functions` (`^6.0.1`)
- **DevDependencies:**
  - `typescript` (`^5.6.0`)

### Security & Index Configuration (`firebase/`)

- `firebase/firestore.rules` — Enforces private user isolation, server-only writes to financial/notification collections, and participant-scoped chat access.
- `firebase/storage.rules` — Protects `/profilePhotos/{uid}/` (2 MB max image) and `/chatMedia/{conversationId}/` (5 MB max image, chat participants only).
- `firebase/firestore.indexes.json` — Composite indexes (`conversations`, `transactions`, `paymentRequests`, `groupCollections`, `contributions`) and single-field `messages` overrides (`expiresAt`, `sentAt` ascending/descending & collection-group).
