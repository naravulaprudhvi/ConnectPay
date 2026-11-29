import { initializeApp } from "firebase-admin/app";
import { onCall } from "firebase-functions/v2/https";

initializeApp();

/**
 * Connectivity check only. Lets you confirm the Functions deployment is reachable from the app.
 */
export const ping = onCall((request) => ({
  ok: true,
  authenticated: request.auth !== undefined,
  serverTime: new Date().toISOString(),
}));

export { onMessageCreated, cleanupExpiredMessages } from "./retention";
export { createWalletOnSignup, ensureWallet, transferMoney } from "./wallet";
