import { FieldValue, getFirestore } from "firebase-admin/firestore";
import { logger } from "firebase-functions/v2";
import { defineInt } from "firebase-functions/params";
import { HttpsError, onCall } from "firebase-functions/v2/https";
import * as functionsV1 from "firebase-functions/v1";
import {
  CURRENCY_CODE,
  computeTransferBalances,
  formatMinorCurrency,
  validateTransferInput,
} from "./walletCore";
import { dispatchPaymentFailedNotification, dispatchPaymentSuccessNotifications } from "./notifications";

const DEMO_STARTING_BALANCE_MINOR = defineInt("DEMO_STARTING_BALANCE_MINOR", {
  default: 100_000,
  description: "Starting simulated wallet balance in minor units (100000 = 1,000.00 DEMO).",
});

async function initializeWalletIfMissing(uid: string): Promise<void> {
  const db = getFirestore();
  const walletRef = db.collection("wallets").doc(uid);
  const startingBalance = DEMO_STARTING_BALANCE_MINOR.value();

  await db.runTransaction(async (tx) => {
    const snap = await tx.get(walletRef);
    if (snap.exists) return;
    tx.set(walletRef, {
      userId: uid,
      balanceMinor: startingBalance,
      currencyCode: CURRENCY_CODE,
      createdAt: FieldValue.serverTimestamp(),
      updatedAt: FieldValue.serverTimestamp(),
    });
  });
}

/**
 * Auth trigger: creates `wallets/{uid}` with the configured demo starting balance
 * whenever a new Firebase user signs up.
 */
export const createWalletOnSignup = functionsV1.auth.user().onCreate(async (user) => {
  await initializeWalletIfMissing(user.uid);
  logger.info("Initialized simulated wallet on signup", { uid: user.uid });
});

/**
 * Callable fallback so the app can ensure a wallet exists for the signed-in user
 * even if the user signed up before Functions deployment.
 */
export const ensureWallet = onCall(async (request) => {
  const uid = request.auth?.uid;
  if (!uid) {
    throw new HttpsError("unauthenticated", "Authentication is required.");
  }
  await initializeWalletIfMissing(uid);
  return { ok: true };
});

/**
 * Atomic, idempotent simulated money transfer between two registered users.
 */
export const transferMoney = onCall(async (request) => {
  const senderId = request.auth?.uid;
  if (!senderId) {
    throw new HttpsError("unauthenticated", "You must be signed in to send money.");
  }

  let validated;
  try {
    validated = validateTransferInput({
      senderId,
      receiverId: request.data?.receiverId,
      amountMinor: request.data?.amountMinor,
      idempotencyKey: request.data?.idempotencyKey,
    });
  } catch (err) {
    const code = err instanceof Error ? err.message : "INVALID_ARGUMENT";
    const messages: Record<string, string> = {
      INVALID_RECEIVER: "Please select a valid recipient.",
      SELF_TRANSFER: "You cannot send money to yourself.",
      INVALID_AMOUNT: "Enter a valid positive transfer amount.",
      INVALID_IDEMPOTENCY_KEY: "Missing or invalid idempotency key.",
    };
    throw new HttpsError("invalid-argument", messages[code] || "Invalid transfer request.");
  }

  const db = getFirestore();
  const receiverUserSnap = await db.collection("users").doc(validated.receiverId).get();
  if (!receiverUserSnap.exists) {
    throw new HttpsError("not-found", "Recipient account not found.");
  }

  const senderWalletRef = db.collection("wallets").doc(validated.senderId);
  const receiverWalletRef = db.collection("wallets").doc(validated.receiverId);
  const idempotencyRef = db.collection("idempotencyKeys").doc(validated.idempotencyDocId);
  const txRef = db.collection("transactions").doc();
  const startingBalance = DEMO_STARTING_BALANCE_MINOR.value();

  let outcome: { transactionId: string; duplicate: boolean };
  try {
    outcome = await db.runTransaction(async (tx) => {
      const idemSnap = await tx.get(idempotencyRef);
      if (idemSnap.exists) {
        const existingTxId = idemSnap.get("transactionId") as string;
        const existingStatus = idemSnap.get("status") as string;
        if (existingStatus === "completed" && existingTxId) {
          return { transactionId: existingTxId, duplicate: true };
        }
        throw new HttpsError("failed-precondition", "This transfer request already failed.");
      }

      const [senderWalletSnap, receiverWalletSnap] = await Promise.all([
        tx.get(senderWalletRef),
        tx.get(receiverWalletRef),
      ]);

      const senderBalance = senderWalletSnap.exists
        ? (senderWalletSnap.get("balanceMinor") as number) ?? 0
        : startingBalance;
      const receiverBalance = receiverWalletSnap.exists
        ? (receiverWalletSnap.get("balanceMinor") as number) ?? 0
        : startingBalance;

      const { newSenderBalanceMinor, newReceiverBalanceMinor } = computeTransferBalances(
        senderBalance,
        receiverBalance,
        validated.amountMinor
      );

      if (senderWalletSnap.exists) {
        tx.update(senderWalletRef, {
          balanceMinor: newSenderBalanceMinor,
          updatedAt: FieldValue.serverTimestamp(),
        });
      } else {
        tx.set(senderWalletRef, {
          userId: validated.senderId,
          balanceMinor: newSenderBalanceMinor,
          currencyCode: CURRENCY_CODE,
          createdAt: FieldValue.serverTimestamp(),
          updatedAt: FieldValue.serverTimestamp(),
        });
      }

      if (receiverWalletSnap.exists) {
        tx.update(receiverWalletRef, {
          balanceMinor: newReceiverBalanceMinor,
          updatedAt: FieldValue.serverTimestamp(),
        });
      } else {
        tx.set(receiverWalletRef, {
          userId: validated.receiverId,
          balanceMinor: newReceiverBalanceMinor,
          currencyCode: CURRENCY_CODE,
          createdAt: FieldValue.serverTimestamp(),
          updatedAt: FieldValue.serverTimestamp(),
        });
      }

      tx.set(txRef, {
        senderId: validated.senderId,
        receiverId: validated.receiverId,
        participantIds: [validated.senderId, validated.receiverId],
        amountMinor: validated.amountMinor,
        currencyCode: CURRENCY_CODE,
        status: "completed",
        idempotencyKey: validated.idempotencyKey,
        createdAt: FieldValue.serverTimestamp(),
      });

      tx.set(idempotencyRef, {
        transactionId: txRef.id,
        senderId: validated.senderId,
        receiverId: validated.receiverId,
        amountMinor: validated.amountMinor,
        status: "completed",
        createdAt: FieldValue.serverTimestamp(),
      });

      return { transactionId: txRef.id, duplicate: false };
    });
  } catch (err) {
    if (err instanceof HttpsError) throw err;
    if (err instanceof Error && err.message === "INSUFFICIENT_BALANCE") {
      const formattedAmount = formatMinorCurrency(validated.amountMinor);
      await dispatchPaymentFailedNotification({
        senderId: validated.senderId,
        receiverId: validated.receiverId,
        amountFormatted: formattedAmount,
        reason: "Insufficient wallet balance.",
        idempotencyDocId: validated.idempotencyDocId,
      });
      throw new HttpsError("failed-precondition", "Insufficient wallet balance.");
    }
    logger.error("transferMoney failed unexpectedly", { err, senderId: validated.senderId });
    throw new HttpsError("internal", "Transfer failed. Please try again.");
  }

  if (!outcome.duplicate) {
    await dispatchPaymentSuccessNotifications({
      transactionId: outcome.transactionId,
      senderId: validated.senderId,
      receiverId: validated.receiverId,
      amountMinor: validated.amountMinor,
      amountFormatted: formatMinorCurrency(validated.amountMinor),
    });
  }

  return outcome;
});
