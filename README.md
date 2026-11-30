# ConnectPay

Android fintech demonstration application combining real-time private and group messaging, WhatsApp-style delivery & read receipts, a **simulated ₹10,000** digital wallet, peer-to-peer transfers, group collections & QR payment requests, CameraX + ML Kit QR scanning, automatic 15-day message expiration, and Android heads-up push notifications (FCM + OneSignal).

> Educational portfolio project. All balances use simulated `₹` (`INR` demo) funds. No real banking, UPI, or payment providers are connected.

---

## Key Capabilities

| Module | Implementation |
|---|---|
| **Fintech UI/UX** | Material 3 Navy Blue (`#0F294A`) design system with light/dark theme support, tabular currency formatting (`Long` paise), structured ledger cards, and accessible contrast. |
| **Authentication & Discovery** | Firebase Auth Email/Password login & registration, private `users/{uid}` isolation, `publicProfiles/{uid}` + `publicUsernameIndex/{usernameLower}` exact-identifier discovery (username or email), and FCM/OneSignal cleanup on sign-out. |
| **Notification System** | 6 versioned high-importance Android notification channels (`*_v2` with sound, vibration, and heads-up capability), dual FCM + OneSignal pipeline with cross-provider deduplication (`ActiveChatTracker`), Case A active-chat suppression, cross-account & self-notification filtering, privacy-safe previews, deep-link routing, and **Notification Diagnostics**. |
| **Initial ₹10,000 Demo Credit** | Idempotent server-side `ensureWallet` (`/api/wallet/ensure` on Render + `ensureWallet` Cloud Function) credits `₹10,000.00` (`1,000,000` paise) once per eligible account and records an immutable `DEMO_CREDIT` transaction. |
| **Private & Group Chat** | Canonical 1:1 chats (`min(a,b)_max(a,b)`), multi-member group chats (`grp_*`), image sharing (`chatMedia/`), WhatsApp-style `sent` -> `delivered` -> `read` ticks, `Delete for me` / `Delete for everyone`, and real-time unread counts. |
| **15-Day Message Auto-Deletion** | Server stamps `expiresAt = sentAt + 15 days`. `cleanupExpiredMessages` deletes expired messages and `chatMedia/` files hourly while permanently preserving `wallets` and `transactions`. |
| **Group Collections & QR Requests** | Create signed QR-enabled group collections and group chat payment requests (`Equal Split` or `Flexible Contribution`), scan via CameraX + ML Kit, and execute atomic server-side contributions with idempotency protection. |
| **Security & Data Integrity** | Hardened `firebase/firestore.rules` & `firebase/storage.rules`: clients cannot write `wallets`, `transactions`, `idempotencyKeys`, `groupCollections`, or `paymentRequests`, and cannot enumerate `users` or `publicProfiles`. |

---

## Required Android Permissions

Declared in `app/src/main/AndroidManifest.xml`:
- `android.permission.INTERNET`: Firebase Auth, Firestore, Storage, Functions, and FCM connectivity.
- `android.permission.POST_NOTIFICATIONS`: Requested at runtime on Android 13+ (API 33+) for heads-up alerts.
- `android.permission.CAMERA`: Requested at runtime when opening **Scan & Pay** (`QrScannerScreen`).
- `android.permission.VIBRATE`: Vibration feedback on high-importance notification channels.

---

## Architecture

- **Pattern**: MVVM + Unidirectional State (`Screen (Compose)` -> `ViewModel (StateFlow)` -> `Repository (Interface)` -> `Firebase / DataStore`).
- **DI**: Manual dependency graph in `AppContainer.kt`.
- **Android Packages**: `core/{common,firebase,preferences}`, `navigation/`, `ui/{theme,components}`, `feature/{authentication,home,chat,wallet,transactions,requests,scanner,notifications,profile,settings}`.
- **Cloud Functions (`functions/src/`)**:
  - `retention.ts`: `onMessageCreated`, `cleanupExpiredMessages`
  - `wallet.ts`: `createWalletOnSignup`, `ensureWallet`, `transferMoney`
  - `paymentRequests.ts`: `createGroupPaymentRequest`, `getPaymentRequestDetails`, `payGroupPaymentRequest`, `expirePaymentRequests`
  - `notifications.ts`: Multi-category FCM + in-app notification writers and stale token pruning

---

## Firebase Setup & Deployment

1. **Firebase Console Configuration**:
   - Enable **Authentication** -> **Email/Password**.
   - Enable **Cloud Firestore**.
   - Enable **Cloud Storage** (open Storage in Console -> click **Get Started**).
   - Enable **Cloud Messaging** (FCM).
   - Upgrade the Firebase project to the **Blaze** plan (required for Cloud Functions & Cloud Scheduler).
2. **Local Config Files**:
   - Place `app/google-services.json` (git-ignored) matching `com.connectpay.app`.
   - Copy `.firebaserc.example` to `.firebaserc` with your project ID (`connectpay-78ce0`).
3. **Deploy Security Rules, Indexes, and Cloud Functions**:
   ```bash
   firebase deploy --only firestore:rules,firestore:indexes,storage
   cd functions
   npm install
   npm test
   cd ..
   firebase deploy --only functions
   ```

---

## Build, Test & Release Artifacts

### Unit Tests
```bash
# Cloud Functions unit tests (TypeScript + node:test)
cd functions && npm test

# Android JVM unit tests
./gradlew testDebugUnitTest
```

### Debug & Release APK / AAB
Create a release keystore outside the repo and reference it in git-ignored `keystore.properties`:
```properties
storeFile=C:/path/to/connectpay-release.jks
storePassword=YOUR_PASSWORD
keyAlias=connectpay
keyPassword=YOUR_PASSWORD
```
Build commands:
```bash
./gradlew clean assembleDebug
./gradlew assembleRelease bundleRelease
```
Generated outputs:
- Debug APK: `app/build/outputs/apk/debug/app-debug.apk`
- Signed Release APK: `app/build/outputs/apk/release/app-release.apk`
- Signed Release AAB: `app/build/outputs/bundle/release/app-release.aab`

---

## Manual Verification Guide (Two Accounts / Devices)

1. **Demo Credit & Ledger**: Register User A on Device 1 and User B on Device 2 -> confirm both receive `₹10,000.00` once with a `DEMO_CREDIT` ledger entry, and logging out/in or reinstalling does not double-credit.
2. **Notifications**: Use the **Notification Diagnostics** icon (`Notifications` screen) to confirm all 6 channels are `High (Heads-up enabled)` and test heads-up pop-up delivery in foreground, background, and terminated states.
3. **Private Chat & Read Receipts**: Send a message from User A -> verify single grey tick on Device 1; wait without opening chat on Device 2 (remains single tick even after notification); open chat on Device 2 -> verify double coloured ticks on Device 1.
4. **Group Chat & QR Payment Request**: Create a group in **Contacts**, tap the QR icon in Group Chat, create both **Equal Split** and **Flexible Contribution** requests, verify the 10-minute countdown timer, scan the QR from Device 2 via **Scan & Pay**, confirm payment, and verify real-time participant status (`Paid`) + creator notification.
5. **Expiry & Retention**: Verify requests reject payments after 10 minutes (`Expired`), and verify chat messages carry a 15-day `expiresAt` while `transactions/` remain permanent.
