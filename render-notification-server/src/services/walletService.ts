import { getAuth } from "firebase-admin/auth";
import { FieldValue, Firestore, getFirestore } from "firebase-admin/firestore";
import { HttpError } from "./chatNotificationCore";
import {
  CURRENCY_CODE,
  DEFAULT_NEW_ACCOUNT_CUTOFF_ISO,
  computeTransferBalances,
  getDemoStartingBalanceMinor,
  isDemoModeEnabled,
  isEligibleForWelcomeCredit,
  validateTransferInput,
} from "./walletCore";

export interface WalletEnsureResult {
  credited: boolean;
  recoveryNeeded: boolean;
  demoMode: boolean;
  balanceMinor: number;
}

export interface WalletTransferResult {
  transactionId: string;
  duplicate: boolean;
}

export interface WalletServiceDeps {
  db?: Firestore;
  getUserCreationMillis?: (uid: string) => Promise<number | null>;
}

async function resolveAuthCreationMillis(uid: string): Promise<number | null> {
  const userRecord = await getAuth().getUser(uid);
  const raw = userRecord.metadata.creationTime;
  if (!raw) return null;
  const parsed = Date.parse(raw);
  return Number.isFinite(parsed) ? parsed : null;
}

export async function ensureWalletServer(
  uid: string,
  deps?: WalletServiceDeps
): Promise<WalletEnsureResult> {
  if (!uid) throw new HttpError(401, "Authentication is required.");
  const db = deps?.db ?? getFirestore();
  const walletRef = db.collection("wallets").doc(uid);
  const existing = await walletRef.get();
  if (existing.exists) {
    return {
      credited: false,
      recoveryNeeded: existing.get("recoveryNeeded") === true,
      demoMode: existing.get("demoMode") !== false,
      balanceMinor: Number(existing.get("balanceMinor") ?? 0),
    };
  }

  const getCreation = deps?.getUserCreationMillis ?? resolveAuthCreationMillis;
  let creationMillis: number | null;
  try {
    creationMillis = await getCreation(uid);
  } catch {
    throw new HttpError(503, "Unable to verify account creation timestamp cleanly. Please retry.");
  }
  const rawCutoff = process.env.NEW_ACCOUNT_CUTOFF_ISO?.trim() || "";
  const parsedCutoff = rawCutoff ? Date.parse(rawCutoff) : 0;
  const cutoffMillis = rawCutoff && Number.isFinite(parsedCutoff) ? parsedCutoff : 0;

  const demoEnabled = isDemoModeEnabled();
  const startingBalance = getDemoStartingBalanceMinor();
  const eligible =
    demoEnabled &&
    (cutoffMillis > 0
      ? isEligibleForWelcomeCredit(creationMillis, cutoffMillis)
      : creationMillis !== null && Number.isFinite(creationMillis));
  const creditTxRef = db.collection("transactions").doc(`demo_credit_${uid}`);

  return db.runTransaction(async (tx) => {
    const [walletSnap, creditSnap] = await Promise.all([
      tx.get(walletRef),
      tx.get(creditTxRef),
    ]);

    if (walletSnap.exists) {
      return {
        credited: false,
        recoveryNeeded: walletSnap.get("recoveryNeeded") === true,
        demoMode: walletSnap.get("demoMode") !== false,
        balanceMinor: Number(walletSnap.get("balanceMinor") ?? 0),
      };
    }

    if (!eligible || creditSnap.exists) {
      const recovery = demoEnabled && !creditSnap.exists && creationMillis !== null;
      tx.set(walletRef, {
        userId: uid,
        balanceMinor: 0,
        currencyCode: CURRENCY_CODE,
        initialized: true,
        initialDemoCredited: creditSnap.exists,
        demoMode: demoEnabled,
        recoveryNeeded: recovery,
        ...(recovery ? { recoveryReason: "PRE_RESET_ACCOUNT_MISSING_WALLET" } : {}),
        createdAt: FieldValue.serverTimestamp(),
        updatedAt: FieldValue.serverTimestamp(),
      });
      return { credited: false, recoveryNeeded: recovery, demoMode: demoEnabled, balanceMinor: 0 };
    }

    tx.set(walletRef, {
      userId: uid,
      balanceMinor: startingBalance,
      currencyCode: CURRENCY_CODE,
      initialized: true,
      initialDemoCredited: true,
      demoMode: true,
      recoveryNeeded: false,
      createdAt: FieldValue.serverTimestamp(),
      updatedAt: FieldValue.serverTimestamp(),
    });

    tx.set(creditTxRef, {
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

    return { credited: true, recoveryNeeded: false, demoMode: true, balanceMinor: startingBalance };
  });
}

export async function executeWalletTransferServer(
  params: {
    senderId: string;
    receiverId: unknown;
    amountMinor: unknown;
    idempotencyKey: unknown;
    description?: unknown;
  },
  deps?: WalletServiceDeps
): Promise<WalletTransferResult> {
  const db = deps?.db ?? getFirestore();

  let validated;
  try {
    validated = validateTransferInput(params);
  } catch (err) {
    const code = err instanceof Error ? err.message : "INVALID_ARGUMENT";
    const msgs: Record<string, string> = {
      INVALID_RECEIVER: "Please select a valid recipient.",
      SELF_TRANSFER: "You cannot send money to yourself.",
      INVALID_AMOUNT: "Enter a valid positive transfer amount.",
      INVALID_IDEMPOTENCY_KEY: "Missing or invalid idempotency key.",
    };
    throw new HttpError(400, msgs[code] || "Invalid transfer request.");
  }

  const receiverUserSnap = await db.collection("users").doc(validated.receiverId).get();
  if (!receiverUserSnap.exists) {
    throw new HttpError(404, "Recipient account not found.");
  }

  await Promise.all([
    ensureWalletServer(validated.senderId, deps),
    ensureWalletServer(validated.receiverId, deps),
  ]);

  const senderWalletRef = db.collection("wallets").doc(validated.senderId);
  const receiverWalletRef = db.collection("wallets").doc(validated.receiverId);
  const idempotencyRef = db.collection("idempotencyKeys").doc(validated.idempotencyDocId);
  const txRef = db.collection("transactions").doc();

  try {
    return await db.runTransaction(async (tx) => {
      const idemSnap = await tx.get(idempotencyRef);
      if (idemSnap.exists) {
        const existingTxId = idemSnap.get("transactionId") as string;
        const matchesParams =
          idemSnap.get("senderId") === validated.senderId &&
          idemSnap.get("receiverId") === validated.receiverId &&
          Number(idemSnap.get("amountMinor")) === validated.amountMinor;
        if (!matchesParams) {
          throw new HttpError(409, "Idempotency key already used with different transfer details.");
        }
        if (idemSnap.get("status") === "completed" && existingTxId) {
          return { transactionId: existingTxId, duplicate: true };
        }
        throw new HttpError(409, "This transfer request already failed.");
      }

      const [senderWalletSnap, receiverWalletSnap] = await Promise.all([
        tx.get(senderWalletRef),
        tx.get(receiverWalletRef),
      ]);

      const senderBalance = Number(senderWalletSnap.get("balanceMinor") ?? 0);
      const receiverBalance = Number(receiverWalletSnap.get("balanceMinor") ?? 0);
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
    if (err instanceof HttpError) throw err;
    if (err instanceof Error && err.message === "INSUFFICIENT_BALANCE") {
      throw new HttpError(400, "Insufficient wallet balance.");
    }
    throw err;
  }
}
