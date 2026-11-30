# Configuration guide

Nothing in this repository contains real keys or credentials. Everything below is configured locally.

## 1. `app/google-services.json` (required to use Firebase)

- Source: Firebase console -> Project settings -> Your apps -> Android -> download config.
- Location: `app/google-services.json` (git-ignored).
- Template: `app/google-services.json.example` (fake values; it is never read by the build).
- Package name must be `com.connectpay.app`, or update `namespace`/`applicationId` in `app/build.gradle.kts`.
- Without this file the app still builds and runs, but shows the "Firebase setup needed" screen.
- After adding or removing the file, run **File > Sync Project with Gradle Files**.

## 2. `local.properties`

Created by Android Studio (contains `sdk.dir`). Git-ignored. Do not commit.

## 3. Release signing (when you need it)

Create a keystore outside the repository and reference it from a git-ignored `keystore.properties`.
Never commit `*.jks`, `*.keystore` or passwords.

## 4. Firebase CLI

- `.firebaserc.example` -> copy to `.firebaserc` and set `YOUR_FIREBASE_PROJECT_ID`.
- `firebase.json` points at `firebase/firestore.rules`, `firebase/storage.rules` and `functions/` (optional; Cloud Functions require Blaze).
- Render Notification Server (`render-notification-server/.env.example`): configure `FIREBASE_PROJECT_ID` and `FIREBASE_SERVICE_ACCOUNT_JSON` on Render for Spark-plan push notifications.

## 5. Cloud Functions

- Node 20, TypeScript, `functions/src/index.ts`.
- Do not put secrets in code. Use Firebase params/secrets (`firebase functions:secrets:set`) when needed.
- Never commit service-account JSON files (git-ignored).

## 6. Firestore TTL (optional, later)

After a function stamps `expiresAt` on messages, you may add a TTL policy on that field as a
secondary cleanup. The app and scheduled function must not depend on exact-time deletion.
