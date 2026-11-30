import { getAuth } from "firebase-admin/auth";
import { FieldValue, getFirestore } from "firebase-admin/firestore";
import { logger } from "firebase-functions/v2";
import { defineBoolean, defineInt, defineString } from "firebase-functions/params";
import { HttpsError, onCall } from "firebase-functions/v2/https";
import * as functionsV1 from "firebase-functions/v1";
import {
  CURRENCY_CODE,
  DEFAULT_DEMO_STARTING_BALANCE_MINOR,
  DEFAULT_NEW_ACCOUNT_CUTOFF_ISO,
  computeTransferBalances,
  formatMinorCurrency,
  isEligibleForWelcomeCredit,
  validateTransferInput,
} from "./walletCore";
import {
  dispatchAccountActivityNotification,
  dispatchPaymentFailedNotification,
  dispatchPaymentSuccessNotifications,
} from "./notifications";

const DEMO_STARTING_BALANCE_MINOR = defineInt("DEMO_STARTING_BALANCE_MINOR", {
  default: DEFAULT_DEMO_STARTING_BALANCE_MINOR,
  description: "Starting simulated wallet balance in paise (1000000 = ₹10,000.00).",
});

const DEMO_MODE_ENABLED = defineBoolean("DEMO_MODE_ENABLED", {
  default: true,
  description: "Enable simulated ₹10,000 demo wallet credits for eligible test accounts.",
});

const NEW_ACCOUNT_CUTOFF_ISO = defineString("NEW_ACCOUNT_CUTOFF_ISO", {
  default: "",
  description:
    "Optional ISO-8601 timestamp separating existing pre-reset Auth accounts from newly registered accounts.",
});

export interface WalletInitResult {
  credited: boolean;
  recoveryNeeded: boolean;
}

/**
 * Credits ₹10,000 exactly once for a newly created eligible test account inside an atomic transaction
 * when demo mode is enabled. Never duplicates if called multiple times.
 */
async function creditNewAccountWelcomeBonus(uid: string): Promise<WalletInitResult> {
  const db = getFirestore();
  const walletRef = db.collection("wallets").doc(uid);
  const demoCreditTxRef = db.collection("transactions").doc(`demo_credit_${uid}`);
  const demoModeEnabled = DEMO_MODE_ENABLED.value();
  const startingBalance = demoModeEnabled ? DEMO_STARTING_BALANCE_MINOR.value() : 0;

  const credited = await db.runTransaction(async (tx) => {
    const [walletSnap, creditSnap] = await Promise.all([
      tx.get(walletRef),
      tx.get(demoCreditTxRef),
    ]);

    if (creditSnap.exists || walletSnap.exists) {
      return false;
    }

    tx.set(walletRef, {
      userId: uid,
      balanceMinor: startingBalance,
      currencyCode: CURRENCY_CODE,
      initialized: true,
      initialDemoCredited: demoModeEnabled && startingBalance > 0,
      demoMode: demoModeEnabled,
      recoveryNeeded: false,
      createdAt: FieldValue.serverTimestamp(),
      updatedAt: FieldValue.serverTimestamp(),
    });

    if (demoModeEnabled && startingBalance > 0) {
      tx.set(demoCreditTxRef, {
        userId: uid,
        type: "DEMO_CREDIT",
        senderId: "SYSTEM_DEMO",
        receiverId: uid,
        participantIds: [uid],
        amountMinor: startingBalance,
        currencyCode: CURRENCY_CODE,
        status: "COMPLETED",
        isTestTransaction: true,
        description: "Demo Wallet Credit",
        createdAt: FieldValue.serverTimestamp(),
      });
      return true;
    }
    return false;
  });

  if (credited) {
    await dispatchAccountActivityNotification({
      uid,
      activityId: `demo_credit_${uid}`,
      title: "Demo Wallet Credited",
      body: `Your ConnectPay demo wallet has been credited with ${formatMinorCurrency(startingBalance)} in simulated test funds.`,
    });
  }
  return { credited, recoveryNeeded: false };
}

/**
 * Safely provisions a ₹0.00 recovery wallet record for an existing pre-reset account
 * whose Firestore data was wiped, without inventing a balance or duplicating DEMO_CREDIT.
 */
async function provisionPreResetRecoveryWallet(uid: string): Promise<WalletInitResult> {
  const db = getFirestore();
  const walletRef = db.collection("wallets").doc(uid);
  const demoCreditTxRef = db.collection("transactions").doc(`demo_credit_${uid}`);

  await db.runTransaction(async (tx) => {
    const [walletSnap, creditSnap] = await Promise.all([
      tx.get(walletRef),
      tx.get(demoCreditTxRef),
    ]);
    if (walletSnap.exists || creditSnap.exists) return;

    tx.set(walletRef, {
      userId: uid,
      balanceMinor: 0,
      currencyCode: CURRENCY_CODE,
      initialized: true,
      initialDemoCredited: false,
      recoveryNeeded: true,
      recoveryReason: "PRE_RESET_ACCOUNT_MISSING_WALLET",
      createdAt: FieldValue.serverTimestamp(),
      updatedAt: FieldValue.serverTimestamp(),
    });
  });

  return { credited: false, recoveryNeeded: true };
}

/**
 * Resolves wallet initialization idempotently for any signed-in user:
 * - If wallet already exists, returns immediately with no additional credit.
 * - If wallet is missing, verifies Firebase Auth `creationTime` against `NEW_ACCOUNT_CUTOFF_ISO`
 *   so only genuinely new accounts receive ₹5,000, while existing pre-reset accounts receive a
 *   safe recovery state with ₹0.00 and no fabricated balance.
 */
export async function initializeWalletIfMissing(uid: string): Promise<WalletInitResult> {
  const db = getFirestore();
  const existingWallet = await db.collection("wallets").doc(uid).get();
  if (existingWallet.exists) {
    return {
      credited: false,
      recoveryNeeded: existingWallet.get("recoveryNeeded") === true,
    };
  }

  const userRecord = await getAuth().getUser(uid);
  const creationMillis = userRecord.metadata.creationTime
    ? Date.parse(userRecord.metadata.creationTime)
    : null;
  const rawCutoff = NEW_ACCOUNT_CUTOFF_ISO.value().trim();
  const parsedCutoff = rawCutoff ? Date.parse(rawCutoff) : 0;
  const cutoffMillis = rawCutoff && Number.isFinite(parsedCutoff) ? parsedCutoff : 0;
  const eligible =
    cutoffMillis > 0
      ? isEligibleForWelcomeCredit(creationMillis, cutoffMillis)
      : creationMillis !== null && Number.isFinite(creationMillis);

  if (eligible) {
    return creditNewAccountWelcomeBonus(uid);
  }

  logger.warn("Pre-reset account missing wallet in recreated Firestore; skipping welcome credit", {
    uid,
    creationTime: userRecord.metadata.creationTime,
  });
  return provisionPreResetRecoveryWallet(uid);
}

/**
 * Auth trigger: runs once when a new Firebase Auth user is created, crediting ₹5,000
 * and creating the `DEMO_CREDIT` ledger record.
 */
export const createWalletOnSignup = functionsV1
  .region("us-central1")
  .auth.user()
  .onCreate(async (user) => {
    const result = await creditNewAccountWelcomeBonus(user.uid);
    logger.info("createWalletOnSignup executed", { uid: user.uid, ...result });
  });

/**
 * Idempotent callable that checks/initializes `wallets/{uid}` safely on registration or login.
 */
export const ensureWallet = onCall(async (request) => {
  const uid = request.auth?.uid;
  if (!uid) {
    throw new HttpsError("unauthenticated", "Authentication is required.");
  }
  const result = await initializeWalletIfMissing(uid);
  return { ok: true, ...result };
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
      description: request.data?.description,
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

  await Promise.all([
    initializeWalletIfMissing(validated.senderId),
    initializeWalletIfMissing(validated.receiverId),
  ]);

  const senderWalletRef = db.collection("wallets").doc(validated.senderId);
  const receiverWalletRef = db.collection("wallets").doc(validated.receiverId);
  const idempotencyRef = db.collection("idempotencyKeys").doc(validated.idempotencyDocId);
  const txRef = db.collection("transactions").doc();

  let outcome: { transactionId: string; duplicate: boolean };
  try {
    outcome = await db.runTransaction(async (tx) => {
      const idemSnap = await tx.get(idempotencyRef);
      if (idemSnap.exists) {
        const existingTxId = idemSnap.get("transactionId") as string;
        const existingStatus = idemSnap.get("status") as string;
        const matchesParams =
          idemSnap.get("senderId") === validated.senderId &&
          idemSnap.get("receiverId") === validated.receiverId &&
          Number(idemSnap.get("amountMinor")) === validated.amountMinor;
        if (!matchesParams) {
          throw new HttpsError("already-exists", "Idempotency key was already used with different transfer details.");
        }
        if (existingStatus === "completed" && existingTxId) {
          return { transactionId: existingTxId, duplicate: true };
        }
        throw new HttpsError("failed-precondition", "This transfer request already failed.");
      }

      const [senderWalletSnap, receiverWalletSnap] = await Promise.all([
        tx.get(senderWalletRef),
        tx.get(receiverWalletRef),
      ]);

      const senderBalance = (senderWalletSnap.get("balanceMinor") as number | undefined) ?? 0;
      const receiverBalance = (receiverWalletSnap.get("balanceMinor") as number | undefined) ?? 0;

      const { newSenderBalanceMinor, newReceiverBalanceMinor } = computeTransferBalances(
        senderBalance,
        receiverBalance,
        validated.amountMinor
      );

      tx.update(senderWalletRef, {
        balanceMinor: newSenderBalanceMinor,
        updatedAt: FieldValue.serverTimestamp(),
      });

      tx.update(receiverWalletRef, {
        balanceMinor: newReceiverBalanceMinor,
        updatedAt: FieldValue.serverTimestamp(),
      });

      tx.set(txRef, {
        type: "P2P_TRANSFER",
        senderId: validated.senderId,
        receiverId: validated.receiverId,
        participantIds: [validated.senderId, validated.receiverId],
        amountMinor: validated.amountMinor,
        currencyCode: CURRENCY_CODE,
        status: "completed",
        isTestTransaction: true,
        description: validated.description,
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
