import { initializeApp } from "firebase-admin/app";
import { setGlobalOptions } from "firebase-functions/v2";
import { onCall } from "firebase-functions/v2/https";

initializeApp();
setGlobalOptions({ region: "us-central1" });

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
export {
  createGroupPaymentRequest,
  getPaymentRequestDetails,
  payGroupPaymentRequest,
  expirePaymentRequests,
} from "./paymentRequests";
export {
  createGroupCollection,
  getGroupCollectionDetails,
  contributeToGroupCollection,
  cancelGroupCollection,
} from "./groupCollections";
export { lookupUserByIdentifier, getPublicProfiles } from "./users";
