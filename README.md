# ConnectPay

Android fintech demo application combining real-time chat, a **simulated** wallet, automatic 15-day message expiration, and push notifications (Kotlin, Jetpack Compose, Material 3, MVVM, Firebase).

> Educational project. No real money, bank accounts, or payment providers are involved. All balances use simulated `DEMO` currency units.

## Implemented Features

| Area | Details |
|---|---|
| **Foundation & UI** | Material 3 theme (Light, Dark, System), blue/purple fintech palette, `MoneyFormatter` (`Long` minor units), DataStore preferences, reusable cards/avatars/ledger rows. |
| **Authentication** | Firebase Auth registration & login, `users/{uid}` profile creation, reactive `AuthStateListener`, field validation, friendly error messages, sign-out with FCM token cleanup. |
| **Home & Contacts** | Live wallet card, unread notification badge, recent conversations, recent transactions, registered user directory with real-time username/email search, quick Chat & Pay actions. |
| **Real-time Chat** | 1:1 conversations (`min(a,b)_max(a,b)`), live Firestore listeners, server timestamps, `sent` / `delivered` / `read` status ticks, image upload to Firebase Storage (`chatMedia/`), client-side expiry filtering. |
| **15-Day Message Auto-Deletion** | `onMessageCreated` Cloud Function stamps server-authoritative `expiresAt = sentAt + 15 days`. `cleanupExpiredMessages` scheduled function deletes expired message docs & `chatMedia` files while preserving wallets & transactions permanently. |
| **Simulated Wallet & Transfers** | `createWalletOnSignup` & `ensureWallet` initialize `wallets/{uid}` with `DEMO_STARTING_BALANCE_MINOR` (default `100000` = `1,000.00 DEMO`). `transferMoney` runs an atomic Firestore transaction with balance validation, idempotency keys (`idempotencyKeys/`), and immutable `transactions/` records. |
| **Push & In-App Notifications** | FCM data-only pushes (`ConnectPayMessagingService`), Android 13+ `POST_NOTIFICATIONS` permission flow, SHA-256 token registration (`users/{uid}/fcmTokens`), foreground/background/terminated handling, duplicate suppression, privacy-safe previews (hidden by default), and `NotificationsScreen`. |
| **Profile & Settings** | Editable username, profile photo upload (`profilePhotos/{uid}/avatar.jpg`), UID copy, Light/Dark/System theme selector, message/payment notification toggles, and preview privacy toggle. |
| **Security Rules** | `firebase/firestore.rules` & `firebase/storage.rules` lock down private conversations, disallow client writes to `wallets`, `transactions`, `idempotencyKeys`, and enforce participant/owner checks. |

## Architecture

- **MVVM + Unidirectional State**: `Compose Screen` -> `ViewModel (StateFlow)` -> `Repository (interface)` -> `Firebase / DataStore`.
- **Packages**: `core/{common,firebase,preferences}`, `navigation/`, `ui/{theme,components}`, `feature/<name>/{data,domain,presentation}`.
- **Dependency Injection**: Manual DI via `AppContainer`.
- **Cloud Functions** (`functions/src/`):
  - `retention.ts`: `onMessageCreated`, `cleanupExpiredMessages`
  - `wallet.ts`: `createWalletOnSignup`, `ensureWallet`, `transferMoney`
  - `notifications.ts`: push + in-app notification writers & invalid token pruning

## Setup & Deployment

### 1. Prerequisites
- Android Studio with JDK 17+ and Android SDK Platform 34
- Node.js 20+ and Firebase CLI (`npm i -g firebase-tools`)

### 2. Firebase Project Configuration
1. Open the Firebase Console for your project (`connectpay-78ce0` or your own project).
2. Enable **Authentication** -> **Email/Password**.
3. Enable **Cloud Firestore** and **Cloud Storage** (click **Get Started** in Storage).
4. Upgrade the project to the **Blaze** plan (required for Cloud Functions & scheduled cleanup).
5. Place `app/google-services.json` (git-ignored) and `.firebaserc` (copy `.firebaserc.example`).

### 3. Deploy Rules, Indexes & Cloud Functions
```bash
# Deploy Firestore rules, indexes, and Storage rules
firebase deploy --only firestore:rules,firestore:indexes,storage

# Install, test, and deploy Cloud Functions
cd functions
npm install
npm test
cd ..
firebase deploy --only functions
```

### 4. Build, Test & Release Signing

#### Debug build & unit tests
```bash
./gradlew testDebugUnitTest assembleDebug
```

#### Release APK & AAB signing
Create a keystore outside the repository and reference it in a git-ignored `keystore.properties` at the project root:
```properties
storeFile=C:/path/to/connectpay-release.jks
storePassword=YOUR_STORE_PASSWORD
keyAlias=connectpay
keyPassword=YOUR_KEY_PASSWORD
```
Then build the signed release artifacts:
```bash
./gradlew assembleRelease bundleRelease
```
Outputs:
- Debug APK: `app/build/outputs/apk/debug/app-debug.apk`
- Signed Release APK: `app/build/outputs/apk/release/app-release.apk`
- Signed Release AAB: `app/build/outputs/bundle/release/app-release.aab`

## Two-Device Verification Checklist

1. Install the app on **Phone 1** and **Phone 2** and allow notification permissions.
2. Register **User A** on Phone 1 and **User B** on Phone 2 (both start with `1,000.00 DEMO`).
3. User A finds User B in **Contacts** and sends a chat message; User B receives it in real time and gets a privacy-safe notification.
4. User A opens **Send Money** (from Wallet, Contacts, or Chat) and transfers `25.00 DEMO` to User B.
5. Verify both users receive payment notifications, balances update (`975.00 DEMO` and `1,025.00 DEMO`), and permanent records appear in **Transaction History**.
6. Attempt a transfer exceeding User A's balance to verify insufficient-balance protection and failure notification.
7. Verify messages carry an `expiresAt` timestamp 15 days after creation while transactions remain permanent.
