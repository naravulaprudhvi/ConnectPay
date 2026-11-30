import { FieldValue, Timestamp, getFirestore } from "firebase-admin/firestore";
import { logger } from "firebase-functions/v2";
import { HttpsError, onCall } from "firebase-functions/v2/https";
import {
  buildCollectionQrPayload,
  buildCollectionShareUrl,
  computeCollectionContribution,
  parseCollectionQrPayload,
  signCollectionQrToken,
  validateCreateCollectionInput,
  verifyCollectionQrToken,
} from "./groupCollectionCore";
import { dispatchAccountActivityNotification, dispatchPaymentFailedNotification } from "./notifications";
import { initializeWalletIfMissing } from "./wallet";
import {
  CURRENCY_CODE,
  MAX_TRANSFER_MINOR,
  computeTransferBalances,
  formatMinorCurrency,
} from "./walletCore";

async function markCollectionExpiredIfNeeded(
  collectionRef: FirebaseFirestore.DocumentReference,
  data: FirebaseFirestore.DocumentData
): Promise<boolean> {
  if (data.status !== "ACTIVE") return data.status === "EXPIRED";
  const expiresAt = data.expiresAt as Timestamp | undefined;
  if (!expiresAt || Date.now() <= expiresAt.toMillis()) {
    return false;
  }
  await collectionRef.update({
    status: "EXPIRED",
    updatedAt: FieldValue.serverTimestamp(),
  });
  return true;
}

/**
 * Creates a Group Collection (fundraiser/event/trip/donation) with a customizable target,
 * optional suggested contribution, deadline, visibility/privacy settings, and signed QR code.
 */
export const createGroupCollection = onCall(async (request) => {
  const creatorId = request.auth?.uid;
  if (!creatorId) {
    throw new HttpsError("unauthenticated", "Authentication is required.");
  }

  let validated;
  try {
    validated = validateCreateCollectionInput({
      creatorId,
      title: request.data?.title,
      description: request.data?.description,
      category: request.data?.category,
      targetAmountMinor: request.data?.targetAmountMinor,
      suggestedAmountMinor: request.data?.suggestedAmountMinor,
      expiresAtMillis: request.data?.expiresAtMillis,
      visibility: request.data?.visibility,
      contributorPrivacy: request.data?.contributorPrivacy,
      allowMultipleContributions: request.data?.allowMultipleContributions,
      conversationId: request.data?.conversationId,
      invitedMemberIds: request.data?.invitedMemberIds,
    });
  } catch (err) {
    const code = err instanceof Error ? err.message : "INVALID_ARGUMENT";
    const msgs: Record<string, string> = {
      INVALID_TITLE: "Collection title must be 2–80 characters.",
      INVALID_DESCRIPTION: "Description must be 2–300 characters.",
      INVALID_TARGET_AMOUNT: "Enter a valid positive target amount.",
      INVALID_SUGGESTED_AMOUNT: "Suggested contribution must be positive and not exceed the target.",
      INVALID_DEADLINE: "Choose a valid future deadline (5 minutes to 90 days).",
      INVITED_MEMBERS_REQUIRED: "Select at least one member for an invited-only collection.",
    };
    throw new HttpsError("invalid-argument", msgs[code] || "Invalid collection details.");
  }

  const db = getFirestore();
  await initializeWalletIfMissing(creatorId);

  const creatorDoc = await db.collection("users").doc(creatorId).get();
  const creatorName = (creatorDoc.get("username") as string | undefined) || "ConnectPay Organizer";

  if (validated.conversationId) {
    const convSnap = await db.collection("conversations").doc(validated.conversationId).get();
    if (!convSnap.exists) {
      throw new HttpsError("not-found", "Selected conversation not found.");
    }
    const members = (convSnap.get("participantIds") as string[] | undefined) ?? [];
    if (!members.includes(creatorId)) {
      throw new HttpsError("permission-denied", "You are not a member of that conversation.");
    }
  }

  const collectionRef = db.collection("groupCollections").doc();
  let qrToken: string;
  try {
    qrToken = signCollectionQrToken(collectionRef.id);
  } catch {
    throw new HttpsError("failed-precondition", "QR signing secret is not configured on the server.");
  }
  const qrPayload = buildCollectionQrPayload(collectionRef.id, qrToken);
  const shareUrl = buildCollectionShareUrl(collectionRef.id, qrToken);

  await collectionRef.set({
    id: collectionRef.id,
    title: validated.title,
    description: validated.description,
    category: validated.category,
    creatorId,
    creatorName,
    conversationId: validated.conversationId,
    invitedMemberIds: validated.invitedMemberIds,
    visibility: validated.visibility,
    contributorPrivacy: validated.contributorPrivacy,
    allowMultipleContributions: validated.allowMultipleContributions,
    targetAmountMinor: validated.targetAmountMinor,
    suggestedAmountMinor: validated.suggestedAmountMinor,
    collectedAmountMinor: 0,
    remainingAmountMinor: validated.targetAmountMinor,
    contributorCount: 0,
    contributionCount: 0,
    currencyCode: CURRENCY_CODE,
    status: "ACTIVE",
    qrPayload,
    shareUrl,
    isDemoCollection: true,
    createdAt: Timestamp.now(),
    expiresAt: Timestamp.fromMillis(validated.expiresAtMillis),
    cancelledAt: null,
    completedAt: null,
    updatedAt: FieldValue.serverTimestamp(),
  });

  return {
    collectionId: collectionRef.id,
    qrPayload,
    shareUrl,
    expiresAtMillis: validated.expiresAtMillis,
  };
});

/**
 * Validates a scanned collection QR payload or link on the backend and returns sanitized
 * collection summary and contribution eligibility for the signed-in user.
 */
export const getGroupCollectionDetails = onCall(async (request) => {
  const uid = request.auth?.uid;
  if (!uid) {
    throw new HttpsError("unauthenticated", "Authentication is required.");
  }

  const raw =
    typeof request.data?.qrPayload === "string"
      ? request.data.qrPayload
      : typeof request.data?.collectionId === "string"
      ? request.data.collectionId
      : "";
  const parsed = parseCollectionQrPayload(raw);
  if (!parsed) {
    throw new HttpsError("invalid-argument", "Unrecognized ConnectPay Group Collection QR code.");
  }

  try {
    if (parsed.requiresTokenVerification && !verifyCollectionQrToken(parsed.collectionId, parsed.qrToken)) {
      throw new HttpsError("permission-denied", "Invalid or missing Group Collection QR signature.");
    }
  } catch (err) {
    if (err instanceof HttpsError) throw err;
    throw new HttpsError("failed-precondition", "QR signing secret is not configured on the server.");
  }

  const db = getFirestore();
  const collectionRef = db.collection("groupCollections").doc(parsed.collectionId);
  const snap = await collectionRef.get();
  if (!snap.exists) {
    throw new HttpsError("not-found", "Group Collection not found.");
  }

  const data = snap.data()!;
  const isCreator = data.creatorId === uid;
  const invited = Array.isArray(data.invitedMemberIds) ? (data.invitedMemberIds as string[]) : [];
  const visibility = String(data.visibility ?? "OPEN_LINK");
  if (visibility === "INVITED_ONLY" && !isCreator && !invited.includes(uid)) {
    throw new HttpsError("permission-denied", "This collection is private to invited members only.");
  }

  const expired = await markCollectionExpiredIfNeeded(collectionRef, data);
  const freshSnap = expired ? await collectionRef.get() : snap;
  const fresh = freshSnap.data()!;
  const status = String(fresh.status ?? "ACTIVE");

  const contributorTrackerSnap = await collectionRef.collection("contributors").doc(uid).get();
  const alreadyContributed = contributorTrackerSnap.exists;
  const allowMultiple = fresh.allowMultipleContributions === true;

  let blockReason: string | null = null;
  if (isCreator) blockReason = "You organized this collection and cannot contribute to it.";
  else if (status === "CANCELLED") blockReason = "This collection has been cancelled by the organizer.";
  else if (status === "COMPLETED" || Number(fresh.remainingAmountMinor ?? 0) <= 0) {
    blockReason = "This collection has reached its target amount.";
  } else if (status === "EXPIRED" || expired) {
    blockReason = "This collection deadline has expired.";
  } else if (!allowMultiple && alreadyContributed) {
    blockReason = "You have already contributed to this collection.";
  }

  return {
    collectionId: freshSnap.id,
    title: String(fresh.title ?? ""),
    description: String(fresh.description ?? ""),
    category: String(fresh.category ?? "General"),
    creatorId: String(fresh.creatorId ?? ""),
    creatorName: String(fresh.creatorName ?? "Organizer"),
    visibility,
    contributorPrivacy: String(fresh.contributorPrivacy ?? "CREATOR_ONLY"),
    allowMultipleContributions: allowMultiple,
    targetAmountMinor: Number(fresh.targetAmountMinor ?? 0),
    suggestedAmountMinor:
      typeof fresh.suggestedAmountMinor === "number" ? Number(fresh.suggestedAmountMinor) : null,
    collectedAmountMinor: Number(fresh.collectedAmountMinor ?? 0),
    remainingAmountMinor: Number(fresh.remainingAmountMinor ?? 0),
    contributorCount: Number(fresh.contributorCount ?? 0),
    contributionCount: Number(fresh.contributionCount ?? 0),
    currencyCode: String(fresh.currencyCode ?? CURRENCY_CODE),
    status,
    qrPayload: String(fresh.qrPayload ?? ""),
    shareUrl: String(fresh.shareUrl ?? ""),
    createdAtMillis: (fresh.createdAt as Timestamp).toMillis(),
    expiresAtMillis: (fresh.expiresAt as Timestamp).toMillis(),
    canContribute: blockReason === null,
    alreadyContributed,
    blockReason,
  };
});

/**
 * Atomically executes a contributor payment to a Group Collection using demo wallet funds,
 * enforcing idempotency, balance validation, collection status/deadline, and audit ledger records.
 */
export const contributeToGroupCollection = onCall(async (request) => {
  const contributorId = request.auth?.uid;
  if (!contributorId) {
    throw new HttpsError("unauthenticated", "Authentication is required.");
  }

  const rawIdOrQr =
    typeof request.data?.qrPayload === "string"
      ? request.data.qrPayload
      : typeof request.data?.collectionId === "string"
      ? request.data.collectionId
      : "";
  const parsed = parseCollectionQrPayload(rawIdOrQr);
  if (!parsed) {
    throw new HttpsError("invalid-argument", "Invalid Group Collection reference.");
  }
  const suppliedToken =
    typeof request.data?.qrToken === "string" && request.data.qrToken.trim().length > 0
      ? request.data.qrToken.trim()
      : parsed.qrToken;
  try {
    if (!suppliedToken || !verifyCollectionQrToken(parsed.collectionId, suppliedToken)) {
      throw new HttpsError("permission-denied", "Missing or invalid Group Collection QR signature.");
    }
  } catch (err) {
    if (err instanceof HttpsError) throw err;
    throw new HttpsError("failed-precondition", "QR signing secret is not configured on the server.");
  }

  const amountMinor = request.data?.amountMinor;
  if (
    typeof amountMinor !== "number" ||
    !Number.isSafeInteger(amountMinor) ||
    amountMinor <= 0 ||
    amountMinor > MAX_TRANSFER_MINOR
  ) {
    throw new HttpsError("invalid-argument", "Enter a valid positive contribution amount.");
  }

  const idempotencyKey =
    typeof request.data?.idempotencyKey === "string" ? request.data.idempotencyKey.trim() : "";
  if (idempotencyKey.length < 8 || idempotencyKey.length > 128) {
    throw new HttpsError("invalid-argument", "Invalid idempotency key.");
  }

  const rawNote = typeof request.data?.note === "string" ? request.data.note.trim().slice(0, 100) : "";
  const anonymousToOthers = request.data?.anonymousToOthers === true;

  const db = getFirestore();
  const collectionRef = db.collection("groupCollections").doc(parsed.collectionId);
  const preSnap = await collectionRef.get();
  if (!preSnap.exists) {
    throw new HttpsError("not-found", "Group Collection not found.");
  }
  const preData = preSnap.data()!;
  const creatorId = String(preData.creatorId ?? "");
  if (contributorId === creatorId) {
    throw new HttpsError("failed-precondition", "You cannot contribute to your own collection.");
  }

  await Promise.all([initializeWalletIfMissing(contributorId), initializeWalletIfMissing(creatorId)]);

  const cleanKey = idempotencyKey.replace(/[^a-zA-Z0-9_-]/g, "_");
  const idempotencyDocId = `${contributorId}_col_${parsed.collectionId}_${cleanKey}`;
  const idempotencyRef = db.collection("idempotencyKeys").doc(idempotencyDocId);
  const contributorWalletRef = db.collection("wallets").doc(contributorId);
  const creatorWalletRef = db.collection("wallets").doc(creatorId);
  const trackerRef = collectionRef.collection("contributors").doc(contributorId);
  const contributionRef = collectionRef.collection("contributions").doc();
  const txRef = db.collection("transactions").doc();

  let outcome: { transactionId: string; contributionId: string; duplicate: boolean };
  try {
    outcome = await db.runTransaction(async (tx) => {
      const idemSnap = await tx.get(idempotencyRef);
      if (idemSnap.exists) {
        const existingTxId = idemSnap.get("transactionId") as string;
        const existingContributionId = (idemSnap.get("contributionId") as string | undefined) || "";
        const matchesParams =
          idemSnap.get("senderId") === contributorId &&
          idemSnap.get("collectionId") === parsed.collectionId &&
          Number(idemSnap.get("amountMinor")) === amountMinor;
        if (!matchesParams) {
          throw new HttpsError("already-exists", "Idempotency key already used with different contribution details.");
        }
        if (idemSnap.get("status") === "completed" && existingTxId) {
          return {
            transactionId: existingTxId,
            contributionId: existingContributionId,
            duplicate: true,
          };
        }
        throw new HttpsError("failed-precondition", "Duplicate contribution attempt failed.");
      }

      const [colSnap, contribWalletSnap, creatorWalletSnap, trackerSnap, contributorUserSnap] =
        await Promise.all([
          tx.get(collectionRef),
          tx.get(contributorWalletRef),
          tx.get(creatorWalletRef),
          tx.get(trackerRef),
          tx.get(db.collection("users").doc(contributorId)),
        ]);

      if (!colSnap.exists) {
        throw new HttpsError("not-found", "Group Collection not found.");
      }
      const colData = colSnap.data()!;
      if (String(colData.creatorId ?? "") === contributorId) {
        throw new HttpsError("failed-precondition", "You cannot contribute to your own collection.");
      }
      const invited = Array.isArray(colData.invitedMemberIds)
        ? (colData.invitedMemberIds as string[])
        : [];
      if (colData.visibility === "INVITED_ONLY" && !invited.includes(contributorId)) {
        throw new HttpsError("permission-denied", "This collection is private to invited members.");
      }

      const nowMillis = Date.now();
      const updatedState = computeCollectionContribution({
        state: {
          status: (colData.status as "ACTIVE" | "COMPLETED" | "EXPIRED" | "CANCELLED") ?? "ACTIVE",
          targetAmountMinor: Number(colData.targetAmountMinor ?? 0),
          collectedAmountMinor: Number(colData.collectedAmountMinor ?? 0),
          remainingAmountMinor: Number(colData.remainingAmountMinor ?? 0),
          contributorCount: Number(colData.contributorCount ?? 0),
          contributionCount: Number(colData.contributionCount ?? 0),
          expiresAtMillis: (colData.expiresAt as Timestamp).toMillis(),
          allowMultipleContributions: colData.allowMultipleContributions === true,
        },
        amountMinor,
        isFirstContributionByUser: !trackerSnap.exists,
        nowMillis,
      });

      const payerBalance = (contribWalletSnap.get("balanceMinor") as number | undefined) ?? 0;
      const creatorBalance = (creatorWalletSnap.get("balanceMinor") as number | undefined) ?? 0;
      const { newSenderBalanceMinor, newReceiverBalanceMinor } = computeTransferBalances(
        payerBalance,
        creatorBalance,
        amountMinor
      );

      const contributorName =
        (contributorUserSnap.get("username") as string | undefined) || "ConnectPay User";

      tx.update(contributorWalletRef, {
        balanceMinor: newSenderBalanceMinor,
        updatedAt: FieldValue.serverTimestamp(),
      });
      tx.update(creatorWalletRef, {
        balanceMinor: newReceiverBalanceMinor,
        updatedAt: FieldValue.serverTimestamp(),
      });
      tx.update(collectionRef, {
        collectedAmountMinor: updatedState.newCollectedAmountMinor,
        remainingAmountMinor: updatedState.newRemainingAmountMinor,
        contributorCount: updatedState.newContributorCount,
        contributionCount: updatedState.newContributionCount,
        status: updatedState.newStatus,
        ...(updatedState.newStatus === "COMPLETED"
          ? { completedAt: FieldValue.serverTimestamp() }
          : {}),
        updatedAt: FieldValue.serverTimestamp(),
      });

      tx.set(
        trackerRef,
        {
          uid: contributorId,
          creatorId,
          totalContributedMinor:
            Number(trackerSnap.get("totalContributedMinor") ?? 0) + amountMinor,
          contributionCount: Number(trackerSnap.get("contributionCount") ?? 0) + 1,
          lastContributedAt: FieldValue.serverTimestamp(),
        },
        { merge: true }
      );

      tx.set(contributionRef, {
        id: contributionRef.id,
        collectionId: parsed.collectionId,
        collectionTitle: String(colData.title ?? "Group Collection"),
        creatorId,
        contributorId,
        contributorName,
        anonymousToOthers,
        amountMinor,
        currencyCode: CURRENCY_CODE,
        transactionId: txRef.id,
        status: "COMPLETED",
        note: rawNote || null,
        isTestTransaction: true,
        createdAt: FieldValue.serverTimestamp(),
      });

      tx.set(txRef, {
        type: "GROUP_COLLECTION_CONTRIBUTION",
        collectionId: parsed.collectionId,
        contributionId: contributionRef.id,
        senderId: contributorId,
        receiverId: creatorId,
        participantIds: [contributorId, creatorId],
        amountMinor,
        currencyCode: CURRENCY_CODE,
        status: "completed",
        isTestTransaction: true,
        description: rawNote
          ? `${colData.title}: ${rawNote}`
          : `Group Collection: ${colData.title}`,
        idempotencyKey,
        createdAt: FieldValue.serverTimestamp(),
      });

      tx.set(idempotencyRef, {
        transactionId: txRef.id,
        contributionId: contributionRef.id,
        senderId: contributorId,
        receiverId: creatorId,
        collectionId: parsed.collectionId,
        amountMinor,
        status: "completed",
        createdAt: FieldValue.serverTimestamp(),
      });

      return { transactionId: txRef.id, contributionId: contributionRef.id, duplicate: false };
    });
  } catch (err) {
    if (err instanceof HttpsError) throw err;
    const code = err instanceof Error ? err.message : "";
    if (code === "INSUFFICIENT_BALANCE") {
      await dispatchPaymentFailedNotification({
        senderId: contributorId,
        receiverId: creatorId,
        amountFormatted: formatMinorCurrency(amountMinor),
        reason: "Insufficient wallet balance.",
        idempotencyDocId,
      });
      throw new HttpsError("failed-precondition", "Insufficient wallet balance.");
    }
    const preconditions: Record<string, string> = {
      COLLECTION_CANCELLED: "This collection was cancelled.",
      COLLECTION_COMPLETED: "This collection has already reached its target.",
      COLLECTION_EXPIRED: "This collection deadline has expired.",
      DUPLICATE_CONTRIBUTION_FORBIDDEN: "You have already contributed to this collection.",
      EXCEEDS_REMAINING_TARGET: "Contribution exceeds the remaining collection target.",
    };
    if (preconditions[code]) {
      throw new HttpsError("failed-precondition", preconditions[code]);
    }
    logger.error("contributeToGroupCollection failed", { err, contributorId, collectionId: parsed.collectionId });
    throw new HttpsError("internal", "Could not complete contribution. Please try again.");
  }

  if (!outcome.duplicate) {
    const contributorSnap = await db.collection("users").doc(contributorId).get();
    const payerName = (contributorSnap.get("username") as string | undefined) || "A contributor";
    await dispatchAccountActivityNotification({
      uid: creatorId,
      activityId: `collection_contrib_${outcome.contributionId}`,
      title: `Contribution to ${String(preData.title ?? "Group Collection")}`,
      body: `${payerName} contributed ${formatMinorCurrency(amountMinor)} (Test Funds).`,
    });
  }

  return outcome;
});

/**
 * Allows the collection creator to cancel an ACTIVE collection.
 */
export const cancelGroupCollection = onCall(async (request) => {
  const uid = request.auth?.uid;
  if (!uid) {
    throw new HttpsError("unauthenticated", "Authentication is required.");
  }
  const collectionId =
    typeof request.data?.collectionId === "string" ? request.data.collectionId.trim() : "";
  if (!collectionId) {
    throw new HttpsError("invalid-argument", "Collection ID is required.");
  }

  const db = getFirestore();
  const collectionRef = db.collection("groupCollections").doc(collectionId);
  await db.runTransaction(async (tx) => {
    const snap = await tx.get(collectionRef);
    if (!snap.exists) {
      throw new HttpsError("not-found", "Group Collection not found.");
    }
    const data = snap.data()!;
    if (data.creatorId !== uid) {
      throw new HttpsError("permission-denied", "Only the organizer can cancel this collection.");
    }
    if (data.status === "COMPLETED") {
      throw new HttpsError("failed-precondition", "Completed collections cannot be cancelled.");
    }
    if (data.status === "CANCELLED") return;
    tx.update(collectionRef, {
      status: "CANCELLED",
      cancelledAt: FieldValue.serverTimestamp(),
      updatedAt: FieldValue.serverTimestamp(),
    });
  });

  return { ok: true, status: "CANCELLED" };
});
