import { FieldValue, Timestamp, getFirestore } from "firebase-admin/firestore";
import { HttpError } from "./chatNotificationCore";
import {
  CollectionStatus,
  buildCollectionQrPayload,
  buildCollectionShareUrl,
  computeCollectionContribution,
  parseCollectionQrPayload,
  signCollectionQrToken,
  validateCreateCollectionInput,
  verifyCollectionQrToken,
} from "./groupCollectionCore";
import { CURRENCY_CODE, MAX_TRANSFER_MINOR, computeTransferBalances } from "./walletCore";
import { WalletServiceDeps, ensureWalletServer } from "./walletService";

async function markCollectionExpiredIfNeeded(
  collectionRef: FirebaseFirestore.DocumentReference,
  data: FirebaseFirestore.DocumentData,
  nowMillis: number
): Promise<boolean> {
  if (data.status !== "ACTIVE") return data.status === "EXPIRED";
  const expiresAt = data.expiresAt as Timestamp | undefined;
  if (!expiresAt || nowMillis <= expiresAt.toMillis()) return false;
  await collectionRef.update({
    status: "EXPIRED",
    updatedAt: FieldValue.serverTimestamp(),
  });
  return true;
}

export async function createGroupCollectionServer(
  params: {
    creatorId: string;
    title: unknown;
    description: unknown;
    category?: unknown;
    targetAmountMinor: unknown;
    suggestedAmountMinor?: unknown;
    expiresAtMillis?: unknown;
    visibility?: unknown;
    contributorPrivacy?: unknown;
    allowMultipleContributions?: unknown;
    conversationId?: unknown;
    invitedMemberIds?: unknown;
  },
  deps?: WalletServiceDeps & { now?: () => number }
) {
  const db = deps?.db ?? getFirestore();
  const nowMillis = (deps?.now ?? Date.now)();

  let validated;
  try {
    validated = validateCreateCollectionInput(params, nowMillis);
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
    throw new HttpError(400, msgs[code] || "Invalid collection details.");
  }

  await ensureWalletServer(validated.creatorId, deps);
  const creatorDoc = await db.collection("users").doc(validated.creatorId).get();
  const creatorName = (creatorDoc.get("username") as string | undefined) || "ConnectPay Organizer";

  if (validated.conversationId) {
    const convSnap = await db.collection("conversations").doc(validated.conversationId).get();
    if (!convSnap.exists) {
      throw new HttpError(404, "Selected conversation not found.");
    }
    const members = (convSnap.get("participantIds") as string[] | undefined) ?? [];
    if (!members.includes(validated.creatorId)) {
      throw new HttpError(403, "You are not a member of that conversation.");
    }
  }

  const collectionRef = db.collection("groupCollections").doc();
  let qrToken: string;
  try {
    qrToken = signCollectionQrToken(collectionRef.id);
  } catch {
    throw new HttpError(503, "QR signing secret is not configured on the server.");
  }
  const qrPayload = buildCollectionQrPayload(collectionRef.id, qrToken);
  const shareUrl = buildCollectionShareUrl(collectionRef.id, qrToken);

  await collectionRef.set({
    id: collectionRef.id,
    title: validated.title,
    description: validated.description,
    category: validated.category,
    creatorId: validated.creatorId,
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
    createdAt: Timestamp.fromMillis(nowMillis),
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
}

export async function getGroupCollectionDetailsServer(
  params: { uid: string; qrPayload?: unknown; collectionId?: unknown },
  deps?: WalletServiceDeps & { now?: () => number }
) {
  if (!params.uid) throw new HttpError(401, "Authentication is required.");
  const raw =
    typeof params.qrPayload === "string"
      ? params.qrPayload
      : typeof params.collectionId === "string"
      ? params.collectionId
      : "";
  const parsed = parseCollectionQrPayload(raw);
  if (!parsed) {
    throw new HttpError(400, "Unrecognized ConnectPay Group Collection QR code.");
  }
  try {
    if (parsed.requiresTokenVerification && !verifyCollectionQrToken(parsed.collectionId, parsed.qrToken)) {
      throw new HttpError(403, "Invalid or missing Group Collection QR signature.");
    }
  } catch (err) {
    if (err instanceof HttpError) throw err;
    throw new HttpError(503, "QR signing secret is not configured on the server.");
  }

  const db = deps?.db ?? getFirestore();
  const nowMillis = (deps?.now ?? Date.now)();
  const collectionRef = db.collection("groupCollections").doc(parsed.collectionId);
  const snap = await collectionRef.get();
  if (!snap.exists) {
    throw new HttpError(404, "Group Collection not found.");
  }

  const data = snap.data()!;
  const isCreator = data.creatorId === params.uid;
  const invited = Array.isArray(data.invitedMemberIds) ? (data.invitedMemberIds as string[]) : [];
  const visibility = String(data.visibility ?? "OPEN_LINK");
  if (visibility === "INVITED_ONLY" && !isCreator && !invited.includes(params.uid)) {
    throw new HttpError(403, "This collection is private to invited members only.");
  }

  const expired = await markCollectionExpiredIfNeeded(collectionRef, data, nowMillis);
  const freshSnap = expired ? await collectionRef.get() : snap;
  const fresh = freshSnap.data()!;
  const status = String(fresh.status ?? "ACTIVE");

  const trackerSnap = await collectionRef.collection("contributors").doc(params.uid).get();
  const alreadyContributed = trackerSnap.exists;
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
}

export async function contributeToGroupCollectionServer(
  params: {
    contributorId: string;
    collectionId?: unknown;
    qrPayload?: unknown;
    qrToken?: unknown;
    amountMinor: unknown;
    idempotencyKey: unknown;
    note?: unknown;
    anonymousToOthers?: unknown;
  },
  deps?: WalletServiceDeps & { now?: () => number }
) {
  if (!params.contributorId) throw new HttpError(401, "Authentication is required.");
  const raw =
    typeof params.qrPayload === "string"
      ? params.qrPayload
      : typeof params.collectionId === "string"
      ? params.collectionId
      : "";
  const parsed = parseCollectionQrPayload(raw);
  if (!parsed) throw new HttpError(400, "Invalid Group Collection reference.");

  const suppliedToken =
    typeof params.qrToken === "string" && params.qrToken.trim().length > 0
      ? params.qrToken.trim()
      : parsed.qrToken;
  try {
    if (!suppliedToken || !verifyCollectionQrToken(parsed.collectionId, suppliedToken)) {
      throw new HttpError(403, "Missing or invalid Group Collection QR signature.");
    }
  } catch (err) {
    if (err instanceof HttpError) throw err;
    throw new HttpError(503, "QR signing secret is not configured on the server.");
  }

  const amountMinor = params.amountMinor;
  if (
    typeof amountMinor !== "number" ||
    !Number.isSafeInteger(amountMinor) ||
    amountMinor <= 0 ||
    amountMinor > MAX_TRANSFER_MINOR
  ) {
    throw new HttpError(400, "Enter a valid positive contribution amount.");
  }

  const idempotencyKey =
    typeof params.idempotencyKey === "string" ? params.idempotencyKey.trim() : "";
  if (idempotencyKey.length < 8 || idempotencyKey.length > 128) {
    throw new HttpError(400, "Invalid idempotency key.");
  }

  const rawNote = typeof params.note === "string" ? params.note.trim().slice(0, 100) : "";
  const anonymousToOthers = params.anonymousToOthers === true;

  const db = deps?.db ?? getFirestore();
  const nowMillis = (deps?.now ?? Date.now)();
  const collectionRef = db.collection("groupCollections").doc(parsed.collectionId);
  const preSnap = await collectionRef.get();
  if (!preSnap.exists) throw new HttpError(404, "Group Collection not found.");

  const preData = preSnap.data()!;
  const creatorId = String(preData.creatorId ?? "");
  if (params.contributorId === creatorId) {
    throw new HttpError(400, "You cannot contribute to your own collection.");
  }

  await Promise.all([
    ensureWalletServer(params.contributorId, deps),
    ensureWalletServer(creatorId, deps),
  ]);

  const cleanKey = idempotencyKey.replace(/[^a-zA-Z0-9_-]/g, "_");
  const idempotencyDocId = `${params.contributorId}_col_${parsed.collectionId}_${cleanKey}`;
  const idempotencyRef = db.collection("idempotencyKeys").doc(idempotencyDocId);
  const contributorWalletRef = db.collection("wallets").doc(params.contributorId);
  const creatorWalletRef = db.collection("wallets").doc(creatorId);
  const trackerRef = collectionRef.collection("contributors").doc(params.contributorId);
  const contributionRef = collectionRef.collection("contributions").doc();
  const txRef = db.collection("transactions").doc();

  try {
    return await db.runTransaction(async (tx) => {
      const idemSnap = await tx.get(idempotencyRef);
      if (idemSnap.exists) {
        const existingTxId = idemSnap.get("transactionId") as string;
        const existingContributionId = (idemSnap.get("contributionId") as string | undefined) || "";
        const matchesParams =
          idemSnap.get("senderId") === params.contributorId &&
          idemSnap.get("collectionId") === parsed.collectionId &&
          Number(idemSnap.get("amountMinor")) === amountMinor;
        if (!matchesParams) {
          throw new HttpError(409, "Idempotency key already used with different contribution details.");
        }
        if (idemSnap.get("status") === "completed" && existingTxId) {
          return {
            transactionId: existingTxId,
            contributionId: existingContributionId,
            duplicate: true,
          };
        }
        throw new HttpError(409, "Duplicate contribution attempt already failed.");
      }

      const [colSnap, contribWalletSnap, creatorWalletSnap, trackerSnap, contributorUserSnap] =
        await Promise.all([
          tx.get(collectionRef),
          tx.get(contributorWalletRef),
          tx.get(creatorWalletRef),
          tx.get(trackerRef),
          tx.get(db.collection("users").doc(params.contributorId)),
        ]);

      if (!colSnap.exists) throw new HttpError(404, "Group Collection not found.");
      const colData = colSnap.data()!;
      if (String(colData.creatorId ?? "") === params.contributorId) {
        throw new HttpError(400, "You cannot contribute to your own collection.");
      }
      const invited = Array.isArray(colData.invitedMemberIds)
        ? (colData.invitedMemberIds as string[])
        : [];
      if (colData.visibility === "INVITED_ONLY" && !invited.includes(params.contributorId)) {
        throw new HttpError(403, "This collection is private to invited members.");
      }

      const updatedState = computeCollectionContribution({
        state: {
          status: (colData.status as CollectionStatus) ?? "ACTIVE",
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

      const payerBalance = Number(contribWalletSnap.get("balanceMinor") ?? 0);
      const creatorBalance = Number(creatorWalletSnap.get("balanceMinor") ?? 0);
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
          uid: params.contributorId,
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
        contributorId: params.contributorId,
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
        senderId: params.contributorId,
        receiverId: creatorId,
        participantIds: [params.contributorId, creatorId],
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
        senderId: params.contributorId,
        receiverId: creatorId,
        collectionId: parsed.collectionId,
        amountMinor,
        status: "completed",
        createdAt: FieldValue.serverTimestamp(),
      });

      return { transactionId: txRef.id, contributionId: contributionRef.id, duplicate: false };
    });
  } catch (err) {
    if (err instanceof HttpError) throw err;
    const code = err instanceof Error ? err.message : "";
    const msgMap: Record<string, string> = {
      INSUFFICIENT_BALANCE: "Insufficient wallet balance.",
      COLLECTION_CANCELLED: "This collection was cancelled.",
      COLLECTION_COMPLETED: "This collection has already reached its target.",
      COLLECTION_EXPIRED: "This collection deadline has expired.",
      DUPLICATE_CONTRIBUTION_FORBIDDEN: "You have already contributed to this collection.",
      EXCEEDS_REMAINING_TARGET: "Contribution exceeds the remaining collection target.",
    };
    if (msgMap[code]) {
      throw new HttpError(400, msgMap[code]);
    }
    throw err;
  }
}

export async function cancelGroupCollectionServer(
  params: { uid: string; collectionId: unknown },
  deps?: WalletServiceDeps
) {
  if (!params.uid) throw new HttpError(401, "Authentication is required.");
  const collectionId =
    typeof params.collectionId === "string" ? params.collectionId.trim() : "";
  if (!collectionId) throw new HttpError(400, "Collection ID is required.");

  const db = deps?.db ?? getFirestore();
  const collectionRef = db.collection("groupCollections").doc(collectionId);
  await db.runTransaction(async (tx) => {
    const snap = await tx.get(collectionRef);
    if (!snap.exists) throw new HttpError(404, "Group Collection not found.");
    const data = snap.data()!;
    if (data.creatorId !== params.uid) {
      throw new HttpError(403, "Only the organizer can cancel this collection.");
    }
    if (data.status === "COMPLETED") {
      throw new HttpError(400, "Completed collections cannot be cancelled.");
    }
    if (data.status === "CANCELLED") return;
    tx.update(collectionRef, {
      status: "CANCELLED",
      cancelledAt: FieldValue.serverTimestamp(),
      updatedAt: FieldValue.serverTimestamp(),
    });
  });

  return { ok: true, status: "CANCELLED" };
}
