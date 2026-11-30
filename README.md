# ConnectPay

Android fintech demonstration application combining real-time private and group messaging, WhatsApp-style read receipts, a **simulated ₹5,000** digital wallet, peer-to-peer transfers, group QR payment requests (10-minute server expiry), CameraX + ML Kit QR scanning, automatic 15-day message expiration, and Android heads-up push notifications.

> Educational portfolio project. All balances use simulated `₹` (`INR` demo) funds. No real banking, UPI, or payment providers are connected.

---

## Key Capabilities

| Module | Implementation |
|---|---|
| **Fintech UI/UX** | Material 3 Navy Blue (`#0F294A`) design system with light/dark theme support, tabular currency formatting (`Long` paise), structured ledger cards, and accessible contrast. |
| **Authentication** | Firebase Auth Email/Password login & registration, `users/{uid}` profile creation/backfill, reactive `AuthStateListener`, field validation, and FCM token cleanup on sign-out. |
| **Notification System** | 5 versioned high-importance Android notification channels (`*_v2` with sound, vibration, and heads-up capability), synchronous background/terminated FCM handling (`ConnectPayMessagingService`), persistent duplicate suppression (`ActiveChatTracker`), privacy-safe previews (off by default), deep-link click routing, and an in-app **Notification Diagnostics** dialog. |
| **Initial ₹5,000 Demo Credit** | `createWalletOnSignup` & idempotent `ensureWallet` Cloud Functions credit `₹5,000.00` (`500,000` paise) exactly once per account and record an immutable `DEMO_CREDIT` transaction (`transactions/demo_credit_{uid}`). |
| **Private & Group Chat** | Canonical 1:1 chats (`min(a,b)_max(a,b)`), multi-member group chats (`grp_*`), image sharing (`chatMedia/`), single grey tick (`sent`) vs. double coloured ticks (`read` + `readAt`) for 1:1 chats, and separate `readBy` receipts for group chats. Messages are never marked read from notification delivery. |
| **15-Day Message Auto-Deletion** | `onMessageCreated` Cloud Function stamps server-authoritative `expiresAt = sentAt + 15 days`. `cleanupExpiredMessages` deletes expired message documents and `chatMedia/` files hourly while permanently preserving `wallets` and `transactions`. |
| **Group Payment Requests (QR)** | Create requests inside group chats in **Equal Split** (exact paise distribution) or **Flexible Contribution** mode. Generates opaque `connectpay://pay?requestId=<id>` QR codes with ZXing, live 10-minute server-authoritative countdown, real-time participant status (`Pending`, `Paid`, `Expired`), and creator/participant notifications. |
| **Scan & Pay (CameraX + ML Kit)** | Runtime `CAMERA` permission handling, CameraX preview + ML Kit QR barcode analysis, server validation via `getPaymentRequestDetails`, explicit payment confirmation screen, atomic `payGroupPaymentRequest` execution with idempotency keys, and manual retry on invalid/expired QRs. |
| **Security & Data Integrity** | Hardened `firebase/firestore.rules` & `firebase/storage.rules`: clients cannot write `wallets`, `transactions`, `idempotencyKeys`, or `paymentRequests`; conversations & requests are restricted to authorized members. |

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

1. **Demo Credit & Ledger**: Register User A on Device 1 and User B on Device 2 -> confirm both receive `₹5,000.00` once with a `DEMO_CREDIT` ledger entry, and logging out/in or reinstalling does not double-credit.
2. **Notifications**: Use the **Notification Diagnostics** icon (`Notifications` screen) to confirm all 5 channels are `High (Heads-up enabled)` and test heads-up pop-up delivery in foreground, background, and terminated states.
3. **Private Chat & Read Receipts**: Send a message from User A -> verify single grey tick on Device 1; wait without opening chat on Device 2 (remains single tick even after notification); open chat on Device 2 -> verify double coloured ticks on Device 1.
4. **Group Chat & QR Payment Request**: Create a group in **Contacts**, tap the QR icon in Group Chat, create both **Equal Split** and **Flexible Contribution** requests, verify the 10-minute countdown timer, scan the QR from Device 2 via **Scan & Pay**, confirm payment, and verify real-time participant status (`Paid`) + creator notification.
5. **Expiry & Retention**: Verify requests reject payments after 10 minutes (`Expired`), and verify chat messages carry a 15-day `expiresAt` while `transactions/` remain permanent.
