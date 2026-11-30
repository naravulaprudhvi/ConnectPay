import { FieldValue, Timestamp, getFirestore } from "firebase-admin/firestore";
import { logger } from "firebase-functions/v2";
import { HttpsError, onCall } from "firebase-functions/v2/https";
import { onSchedule } from "firebase-functions/v2/scheduler";
import {
  REQUEST_VALIDITY_MS,
  RequestMode,
  calculateEqualSplit,
  isRequestExpired,
  parseQrRequestId,
} from "./paymentRequestCore";
import { initializeWalletIfMissing } from "./wallet";
import {
  CURRENCY_CODE,
  MAX_TRANSFER_MINOR,
  computeTransferBalances,
  formatMinorCurrency,
} from "./walletCore";
import {
  dispatchGroupRequestCreatedNotifications,
  dispatchGroupRequestExpiredNotifications,
  dispatchGroupRequestPaidNotifications,
  dispatchPaymentFailedNotification,
} from "./notifications";

interface ParticipantStateDoc {
  uid: string;
  username: string;
  expectedAmountMinor: number | null;
  paidAmountMinor: number;
  status: "PENDING" | "PAID" | "EXPIRED";
  paidAt: Timestamp | null;
  transactionId: string | null;
}

async function markRequestExpiredIfNeeded(
  reqRef: FirebaseFirestore.DocumentReference,
  data: FirebaseFirestore.DocumentData
): Promise<boolean> {
  if (data.status !== "ACTIVE") return data.status === "EXPIRED";
  const expiresAt = data.expiresAt as Timestamp | undefined;
  if (!expiresAt || !isRequestExpired(expiresAt.toMillis(), Date.now())) {
    return false;
  }

  const participants = (data.participants ?? {}) as Record<string, ParticipantStateDoc>;
  const updatedParticipants: Record<string, ParticipantStateDoc> = {};
  for (const [uid, p] of Object.entries(participants)) {
    updatedParticipants[uid] =
      p.status === "PENDING" ? { ...p, status: "EXPIRED" } : p;
  }

  await reqRef.update({
    status: "EXPIRED",
    participants: updatedParticipants,
    updatedAt: FieldValue.serverTimestamp(),
  });

  await dispatchGroupRequestExpiredNotifications({
    requestId: reqRef.id,
    conversationId: String(data.conversationId ?? ""),
    creatorId: String(data.creatorId ?? ""),
    participantIds: Array.isArray(data.participantIds) ? data.participantIds : [],
    description: String(data.description ?? "Group payment request"),
  });

  return true;
}

/**
 * Creates a group payment request with either EQUAL_SPLIT or FLEXIBLE mode,
 * server-authoritative 10-minute expiration, and opaque QR payload.
 */
export const createGroupPaymentRequest = onCall(async (request) => {
  const creatorId = request.auth?.uid;
  if (!creatorId) {
    throw new HttpsError("unauthenticated", "Authentication is required.");
  }

  const conversationId =
    typeof request.data?.conversationId === "string" ? request.data.conversationId.trim() : "";
  const description =
    typeof request.data?.description === "string" ? request.data.description.trim() : "";
  const mode = request.data?.mode as RequestMode;
  const totalAmountMinor = request.data?.totalAmountMinor;
  const rawParticipants = Array.isArray(request.data?.participantIds)
    ? (request.data.participantIds as unknown[])
    : [];

  if (!conversationId) {
    throw new HttpsError("invalid-argument", "Conversation ID is required.");
  }
  if (description.length < 2 || description.length > 120) {
    throw new HttpsError("invalid-argument", "Description must be 2-120 characters.");
  }
  if (mode !== "EQUAL_SPLIT" && mode !== "FLEXIBLE") {
    throw new HttpsError("invalid-argument", "Invalid payment request mode.");
  }
  if (
    typeof totalAmountMinor !== "number" ||
    !Number.isSafeInteger(totalAmountMinor) ||
    totalAmountMinor <= 0 ||
    totalAmountMinor > MAX_TRANSFER_MINOR
  ) {
    throw new HttpsError("invalid-argument", "Enter a valid total amount.");
  }

  const participantIds = Array.from(
    new Set(
      rawParticipants
        .filter((x): x is string => typeof x === "string" && x.trim().length > 0)
        .map((x) => x.trim())
        .filter((uid) => uid !== creatorId)
    )
  );
  if (participantIds.length === 0) {
    throw new HttpsError("invalid-argument", "Select at least one group member.");
  }

  const db = getFirestore();
  const convSnap = await db.collection("conversations").doc(conversationId).get();
  if (!convSnap.exists) {
    throw new HttpsError("not-found", "Group conversation not found.");
  }
  if (convSnap.get("type") !== "group") {
    throw new HttpsError("failed-precondition", "Payment requests can only be created inside group chats.");
  }
  const convMembers = (convSnap.get("participantIds") as string[] | undefined) ?? [];
  if (!convMembers.includes(creatorId)) {
    throw new HttpsError("permission-denied", "You are not a member of this group.");
  }
  const allMembersValid = participantIds.every((uid) => convMembers.includes(uid));
  if (!allMembersValid) {
    throw new HttpsError("invalid-argument", "All selected participants must belong to this group.");
  }

  const shares =
    mode === "EQUAL_SPLIT" ? calculateEqualSplit(totalAmountMinor, participantIds) : null;

  const userDocs = await Promise.all(
    [creatorId, ...participantIds].map((uid) => db.collection("users").doc(uid).get())
  );
  const nameMap: Record<string, string> = {};
  userDocs.forEach((doc) => {
    nameMap[doc.id] = (doc.get("username") as string | undefined) || "ConnectPay User";
  });

  const participantsMap: Record<string, ParticipantStateDoc> = {};
  participantIds.forEach((uid) => {
    participantsMap[uid] = {
      uid,
      username: nameMap[uid] || "ConnectPay User",
      expectedAmountMinor: shares ? shares[uid] : null,
      paidAmountMinor: 0,
      status: "PENDING",
      paidAt: null,
      transactionId: null,
    };
  });

  const reqRef = db.collection("paymentRequests").doc();
  const nowMillis = Date.now();
  const createdAt = Timestamp.fromMillis(nowMillis);
  const expiresAt = Timestamp.fromMillis(nowMillis + REQUEST_VALIDITY_MS);
  const qrPayload = `connectpay://pay?requestId=${reqRef.id}`;
  const groupTitle = (convSnap.get("title") as string | undefined) || "Group Chat";

  await reqRef.set({
    id: reqRef.id,
    conversationId,
    groupTitle,
    creatorId,
    creatorName: nameMap[creatorId] || "ConnectPay User",
    description,
    mode,
    totalAmountMinor,
    collectedAmountMinor: 0,
    remainingAmountMinor: totalAmountMinor,
    currencyCode: CURRENCY_CODE,
    status: "ACTIVE",
    participantIds,
    participants: participantsMap,
    qrPayload,
    createdAt,
    expiresAt,
    updatedAt: FieldValue.serverTimestamp(),
  });

  await dispatchGroupRequestCreatedNotifications({
    requestId: reqRef.id,
    conversationId,
    groupTitle,
    creatorId,
    creatorName: nameMap[creatorId] || "ConnectPay User",
    participantIds,
    description,
    totalFormatted: formatMinorCurrency(totalAmountMinor),
  });

  return {
    requestId: reqRef.id,
    qrPayload,
    expiresAtMillis: expiresAt.toMillis(),
  };
});

/**
 * Validates a scanned QR payload or requestId on the backend and returns
 * sanitized payment confirmation details for the signed-in user.
 */
export const getPaymentRequestDetails = onCall(async (request) => {
  const uid = request.auth?.uid;
  if (!uid) {
    throw new HttpsError("unauthenticated", "Authentication is required.");
  }

  const rawInput =
    typeof request.data?.qrPayload === "string"
      ? request.data.qrPayload
      : typeof request.data?.requestId === "string"
      ? request.data.requestId
      : "";
  const requestId = parseQrRequestId(rawInput);
  if (!requestId) {
    throw new HttpsError("invalid-argument", "Invalid ConnectPay payment QR code.");
  }

  const db = getFirestore();
  const reqRef = db.collection("paymentRequests").doc(requestId);
  const snap = await reqRef.get();
  if (!snap.exists) {
    throw new HttpsError("not-found", "Payment request not found.");
  }
  const data = snap.data()!;
  const convSnap = await db.collection("conversations").doc(String(data.conversationId)).get();
  const convMembers = (convSnap.get("participantIds") as string[] | undefined) ?? [];

  if (!convMembers.includes(uid) && data.creatorId !== uid) {
    throw new HttpsError("permission-denied", "You are not authorized to view this group payment request.");
  }

  const expired = await markRequestExpiredIfNeeded(reqRef, data);
  const freshSnap = expired ? await reqRef.get() : snap;
  const fresh = freshSnap.data()!;
  const participants = (fresh.participants ?? {}) as Record<string, ParticipantStateDoc>;
  const myPart = participants[uid];

  const isCreator = fresh.creatorId === uid;
  const isParticipant = Boolean(myPart);
  const alreadyPaid = myPart?.status === "PAID";
  const status = String(fresh.status ?? "ACTIVE");
  const canPay = !isCreator && isParticipant && !alreadyPaid && status === "ACTIVE" && !expired;

  return {
    requestId: freshSnap.id,
    conversationId: String(fresh.conversationId ?? ""),
    groupTitle: String(fresh.groupTitle ?? "Group Chat"),
    creatorId: String(fresh.creatorId ?? ""),
    creatorName: String(fresh.creatorName ?? "ConnectPay User"),
    description: String(fresh.description ?? ""),
    mode: String(fresh.mode ?? "EQUAL_SPLIT"),
    totalAmountMinor: Number(fresh.totalAmountMinor ?? 0),
    collectedAmountMinor: Number(fresh.collectedAmountMinor ?? 0),
    remainingAmountMinor: Number(fresh.remainingAmountMinor ?? 0),
    currencyCode: String(fresh.currencyCode ?? CURRENCY_CODE),
    status,
    isExpired: expired || status === "EXPIRED",
    expiresAtMillis: (fresh.expiresAt as Timestamp).toMillis(),
    isCreator,
    isParticipant,
    alreadyPaid,
    canPay,
    expectedAmountMinor: myPart?.expectedAmountMinor ?? null,
  };
});

/**
 * Atomically executes a participant's payment toward a group payment request,
 * enforcing 10-minute server-side expiration, membership, idempotency, and balance checks.
 */
export const payGroupPaymentRequest = onCall(async (request) => {
  const payerId = request.auth?.uid;
  if (!payerId) {
    throw new HttpsError("unauthenticated", "Authentication is required.");
  }

  const requestId =
    typeof request.data?.requestId === "string" ? parseQrRequestId(request.data.requestId) : null;
  const amountMinor = request.data?.amountMinor;
  const idempotencyKey =
    typeof request.data?.idempotencyKey === "string" ? request.data.idempotencyKey.trim() : "";

  if (!requestId) {
    throw new HttpsError("invalid-argument", "Invalid payment request ID.");
  }
  if (
    typeof amountMinor !== "number" ||
    !Number.isSafeInteger(amountMinor) ||
    amountMinor <= 0 ||
    amountMinor > MAX_TRANSFER_MINOR
  ) {
    throw new HttpsError("invalid-argument", "Enter a valid positive amount.");
  }
  if (idempotencyKey.length < 8 || idempotencyKey.length > 128) {
    throw new HttpsError("invalid-argument", "Invalid idempotency key.");
  }

  const db = getFirestore();
  const reqRef = db.collection("paymentRequests").doc(requestId);
  const preSnap = await reqRef.get();
  if (!preSnap.exists) {
    throw new HttpsError("not-found", "Payment request not found.");
  }
  const preData = preSnap.data()!;
  const creatorId = String(preData.creatorId ?? "");
  if (payerId === creatorId) {
    throw new HttpsError("failed-precondition", "You cannot pay your own payment request.");
  }

  const expiredBeforeTx = await markRequestExpiredIfNeeded(reqRef, preData);
  if (expiredBeforeTx) {
    throw new HttpsError("failed-precondition", "This payment request has expired after 10 minutes.");
  }

  await Promise.all([initializeWalletIfMissing(payerId), initializeWalletIfMissing(creatorId)]);

  const cleanKey = idempotencyKey.replace(/[^a-zA-Z0-9_-]/g, "_");
  const idempotencyDocId = `${payerId}_req_${requestId}_${cleanKey}`;
  const idempotencyRef = db.collection("idempotencyKeys").doc(idempotencyDocId);
  const payerWalletRef = db.collection("wallets").doc(payerId);
  const creatorWalletRef = db.collection("wallets").doc(creatorId);
  const txRef = db.collection("transactions").doc();

  let outcome: { transactionId: string; duplicate: boolean };
  try {
    outcome = await db.runTransaction(async (tx) => {
      const idemSnap = await tx.get(idempotencyRef);
      if (idemSnap.exists) {
        const existingTxId = idemSnap.get("transactionId") as string;
        if (idemSnap.get("status") === "completed" && existingTxId) {
          return { transactionId: existingTxId, duplicate: true };
        }
        throw new HttpsError("failed-precondition", "Duplicate payment attempt already failed.");
      }

      const [reqSnap, payerWalletSnap, creatorWalletSnap, payerUserSnap] = await Promise.all([
        tx.get(reqRef),
        tx.get(payerWalletRef),
        tx.get(creatorWalletRef),
        tx.get(db.collection("users").doc(payerId)),
      ]);

      if (!reqSnap.exists) {
        throw new HttpsError("not-found", "Payment request not found.");
      }
      const reqData = reqSnap.data()!;
      if (String(reqData.creatorId ?? "") === payerId) {
        throw new HttpsError("failed-precondition", "You cannot pay your own payment request.");
      }
      const expiresAt = reqData.expiresAt as Timestamp;
      if (reqData.status !== "ACTIVE" || isRequestExpired(expiresAt.toMillis(), Date.now())) {
        throw new HttpsError("failed-precondition", "This payment request is no longer active or has expired.");
      }

      const participants = (reqData.participants ?? {}) as Record<string, ParticipantStateDoc>;
      const myPart = participants[payerId];
      if (!myPart) {
        throw new HttpsError("permission-denied", "You are not listed in this payment request.");
      }
      if (myPart.status === "PAID") {
        throw new HttpsError("failed-precondition", "You have already paid this request.");
      }

      const remaining = Number(reqData.remainingAmountMinor ?? 0);
      if (reqData.mode === "EQUAL_SPLIT") {
        if (myPart.expectedAmountMinor !== amountMinor) {
          throw new HttpsError("invalid-argument", "Amount must match your exact equal split share.");
        }
      } else {
        if (amountMinor > remaining) {
          throw new HttpsError("failed-precondition", "Contribution exceeds the remaining target amount.");
        }
      }

      const payerBalance = (payerWalletSnap.get("balanceMinor") as number | undefined) ?? 0;
      const creatorBalance = (creatorWalletSnap.get("balanceMinor") as number | undefined) ?? 0;

      const { newSenderBalanceMinor, newReceiverBalanceMinor } = computeTransferBalances(
        payerBalance,
        creatorBalance,
        amountMinor
      );

      const newCollected = Number(reqData.collectedAmountMinor ?? 0) + amountMinor;
      const newRemaining = Math.max(0, remaining - amountMinor);
      const updatedParticipants: Record<string, ParticipantStateDoc> = {
        ...participants,
        [payerId]: {
          ...myPart,
          username: (payerUserSnap.get("username") as string | undefined) || myPart.username,
          paidAmountMinor: amountMinor,
          status: "PAID",
          paidAt: Timestamp.now(),
          transactionId: txRef.id,
        },
      };
      const allPaid = Object.values(updatedParticipants).every((p) => p.status === "PAID");
      const newStatus = newRemaining === 0 || allPaid ? "COMPLETED" : "ACTIVE";

      tx.update(payerWalletRef, {
        balanceMinor: newSenderBalanceMinor,
        updatedAt: FieldValue.serverTimestamp(),
      });
      tx.update(creatorWalletRef, {
        balanceMinor: newReceiverBalanceMinor,
        updatedAt: FieldValue.serverTimestamp(),
      });
      tx.update(reqRef, {
        collectedAmountMinor: newCollected,
        remainingAmountMinor: newRemaining,
        status: newStatus,
        participants: updatedParticipants,
        updatedAt: FieldValue.serverTimestamp(),
      });

      tx.set(txRef, {
        type: "GROUP_REQUEST_PAYMENT",
        requestId,
        senderId: payerId,
        receiverId: creatorId,
        participantIds: [payerId, creatorId],
        amountMinor,
        currencyCode: CURRENCY_CODE,
        status: "completed",
        description: String(reqData.description ?? "Group payment"),
        idempotencyKey,
        createdAt: FieldValue.serverTimestamp(),
      });

      tx.set(idempotencyRef, {
        transactionId: txRef.id,
        senderId: payerId,
        receiverId: creatorId,
        requestId,
        amountMinor,
        status: "completed",
        createdAt: FieldValue.serverTimestamp(),
      });

      return { transactionId: txRef.id, duplicate: false };
    });
  } catch (err) {
    if (err instanceof HttpsError) throw err;
    if (err instanceof Error && err.message === "INSUFFICIENT_BALANCE") {
      await dispatchPaymentFailedNotification({
        senderId: payerId,
        receiverId: creatorId,
        amountFormatted: formatMinorCurrency(amountMinor),
        reason: "Insufficient wallet balance.",
        idempotencyDocId,
      });
      throw new HttpsError("failed-precondition", "Insufficient wallet balance.");
    }
    logger.error("payGroupPaymentRequest failed", { err, payerId, requestId });
    throw new HttpsError("internal", "Could not complete payment. Please try again.");
  }

  if (!outcome.duplicate) {
    const payerSnap = await db.collection("users").doc(payerId).get();
    const payerName = (payerSnap.get("username") as string | undefined) || "ConnectPay User";
    await dispatchGroupRequestPaidNotifications({
      requestId,
      conversationId: String(preData.conversationId ?? ""),
      creatorId,
      payerId,
      payerName,
      amountFormatted: formatMinorCurrency(amountMinor),
      transactionId: outcome.transactionId,
      description: String(preData.description ?? "Group request"),
    });
  }

  return outcome;
});

/**
 * Scheduled job that marks expired group payment requests (`expiresAt <= now`)
 * as EXPIRED and notifies creator & pending participants.
 */
export const expirePaymentRequests = onSchedule("every 5 minutes", async () => {
  const db = getFirestore();
  const now = Timestamp.now();
  const snap = await db
    .collection("paymentRequests")
    .where("status", "==", "ACTIVE")
    .where("expiresAt", "<=", now)
    .limit(100)
    .get();

  let expiredCount = 0;
  for (const doc of snap.docs) {
    const didExpire = await markRequestExpiredIfNeeded(doc.ref, doc.data());
    if (didExpire) expiredCount++;
  }
  logger.info("expirePaymentRequests complete", { expiredCount });
});
