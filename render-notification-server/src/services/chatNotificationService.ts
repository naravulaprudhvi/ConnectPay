import { randomUUID } from "node:crypto";
import { FieldValue, Firestore, Timestamp, getFirestore } from "firebase-admin/firestore";
import { Messaging, getMessaging } from "firebase-admin/messaging";
import {
  DEFAULT_FCM_TIMEOUT_MS,
  DEFAULT_LOCK_TIMEOUT_MS,
  HttpError,
  StoredDeliveryRecord,
  TokenTarget,
  buildChatNotificationPayload,
  buildHighPriorityDataMulticastMessage,
  classifyFcmBatchResponses,
  computeExpiresAtMillis,
  deriveAuthorizedRecipients,
  evaluateDeliveryClaim,
} from "./chatNotificationCore";
import { OneSignalServiceDeps, sendOneSignalNotification } from "./oneSignalService";

export interface RecipientDeliveryOutcome {
  receiverId: string;
  outcome:
    | "sent"
    | "already_sent"
    | "in_flight"
    | "disabled_by_preference"
    | "no_tokens"
    | "partial_failure"
    | "failed";
}

export interface NotificationServiceDeps {
  db?: Firestore;
  messaging?: Messaging;
  now?: () => number;
  lockTimeoutMs?: number;
  fcmTimeoutMs?: number;
  oneSignalDeps?: OneSignalServiceDeps;
  dispatchOneSignal?: typeof sendOneSignalNotification;
}

export interface ChatNotificationDispatchResult {
  conversationId: string;
  messageId: string;
  expiresAtStamped: boolean;
  deliveries: RecipientDeliveryOutcome[];
}

function getLockTimeoutMs(override?: number): number {
  if (typeof override === "number" && Number.isFinite(override) && override > 0) {
    return override;
  }
  const parsed = Number(process.env.NOTIFICATION_LOCK_TIMEOUT_MS);
  return Number.isFinite(parsed) && parsed >= 5_000 ? parsed : DEFAULT_LOCK_TIMEOUT_MS;
}

function getFcmTimeoutMs(override?: number): number {
  if (typeof override === "number" && Number.isFinite(override) && override > 0) {
    return override;
  }
  const parsed = Number(process.env.FCM_REQUEST_TIMEOUT_MS);
  return Number.isFinite(parsed) && parsed >= 1_000 ? parsed : DEFAULT_FCM_TIMEOUT_MS;
}

export function withTimeout<T>(promise: Promise<T>, timeoutMs: number, errorCode: string): Promise<T> {
  // Prevent unhandled rejection warnings if timeout fires before the underlying SDK call settles.
  promise.catch(() => {});

  return new Promise<T>((resolve, reject) => {
    const timer = setTimeout(() => {
      const err = new Error(`Operation timed out after ${timeoutMs}ms`);
      (err as { code?: string }).code = errorCode;
      reject(err);
    }, timeoutMs);

    promise.then(
      (value) => {
        clearTimeout(timer);
        resolve(value);
      },
      (err) => {
        clearTimeout(timer);
        reject(err);
      }
    );
  });
}

function isAlreadyExistsError(err: unknown): boolean {
  if (!err || typeof err !== "object") return false;
  const code = (err as { code?: unknown }).code;
  return code === 6 || code === "ALREADY_EXISTS" || code === "already-exists";
}

/**
 * Authoritatively verifies sender membership + message ownership from Firestore,
 * stamps missing 15-day expiresAt, enforces per-recipient transactional idempotency,
 * and sends FCM notifications honoring receiver preferences.
 */
export async function processChatMessageNotification(
  params: {
    authenticatedUid: string;
    conversationId: string;
    messageId: string;
  },
  deps?: NotificationServiceDeps
): Promise<ChatNotificationDispatchResult> {
  const db = deps?.db ?? getFirestore();
  const messaging = deps?.messaging ?? getMessaging();
  const { authenticatedUid, conversationId, messageId } = params;

  const convRef = db.collection("conversations").doc(conversationId);
  const msgRef = convRef.collection("messages").doc(messageId);

  const [convSnap, msgSnap] = await Promise.all([convRef.get(), msgRef.get()]);

  if (!convSnap.exists) {
    throw new HttpError(404, "Conversation not found.");
  }
  if (!msgSnap.exists) {
    throw new HttpError(404, "Message not found.");
  }

  const convType = convSnap.get("type") === "group" ? "group" : "direct";
  const groupTitle = (convSnap.get("title") as string | undefined) || undefined;
  const rawParticipants = convSnap.get("participantIds");
  const participantIds = Array.isArray(rawParticipants)
    ? rawParticipants.filter((uid): uid is string => typeof uid === "string")
    : [];

  const msgData = msgSnap.data() || {};
  if (msgData.deletedForEveryone === true) {
    return { conversationId, messageId, expiresAtStamped: false, deliveries: [] };
  }
  const messageSenderId = typeof msgData.senderId === "string" ? msgData.senderId : "";
  const storedReceiverId = typeof msgData.receiverId === "string" ? msgData.receiverId : "";

  const receiverIds = deriveAuthorizedRecipients({
    conversationType: convType,
    participantIds,
    authenticatedUid,
    messageSenderId,
    storedReceiverId,
  });

  // Stamp server-authoritative 15-day expiresAt if missing (Spark retention parity).
  let expiresAtStamped = false;
  if (!(msgData.expiresAt instanceof Timestamp)) {
    const sentAt: Timestamp =
      msgData.sentAt instanceof Timestamp ? msgData.sentAt : Timestamp.now();
    const expiresAt = Timestamp.fromMillis(computeExpiresAtMillis(sentAt.toMillis()));
    await msgRef
      .update({ expiresAt })
      .then(() => {
        expiresAtStamped = true;
      })
      .catch((err) => {
        console.warn("Failed to stamp expiresAt for message", { conversationId, messageId, err: String(err) });
      });
  }

  if (receiverIds.length === 0) {
    return { conversationId, messageId, expiresAtStamped, deliveries: [] };
  }

  const content =
    typeof msgData.content === "string"
      ? msgData.content
      : typeof msgData.text === "string"
      ? msgData.text
      : "";
  const hasImage = typeof msgData.imageUrl === "string" && msgData.imageUrl.length > 0;

  const senderDoc = await db.collection("users").doc(messageSenderId).get();
  const senderName = (senderDoc.get("username") as string | undefined) || "ConnectPay User";

  console.info("Authorized chat push dispatch", {
    conversationId,
    messageId,
    senderId: messageSenderId,
    conversationType: convType,
    recipientCount: receiverIds.length,
  });

  const now = deps?.now ?? Date.now;
  const lockTimeoutMs = getLockTimeoutMs(deps?.lockTimeoutMs);
  const fcmTimeoutMs = Math.min(
    getFcmTimeoutMs(deps?.fcmTimeoutMs),
    Math.max(lockTimeoutMs - 10, 10)
  );

  const deliveries = await Promise.all(
    receiverIds.map(async (receiverId): Promise<RecipientDeliveryOutcome> => {
      try {
        const [receiverDoc, tokensSnap] = await Promise.all([
          db.collection("users").doc(receiverId).get(),
          db.collection("users").doc(receiverId).collection("fcmTokens").get(),
        ]);

        const allowPush =
          convType === "group"
            ? receiverDoc.get("groupNotificationsEnabled") !== false
            : receiverDoc.get("messageNotificationsEnabled") !== false;
        const showPreview = receiverDoc.get("showMessagePreviewInNotifications") === true;

        const rawUnreadCounts = convSnap.get("unreadCounts") as Record<string, unknown> | undefined;
        const rawUnread =
          rawUnreadCounts && typeof rawUnreadCounts[receiverId] === "number"
            ? Number(rawUnreadCounts[receiverId])
            : 1;
        const unreadCount = Number.isFinite(rawUnread) && rawUnread > 0 ? Math.round(rawUnread) : 1;

        const built = buildChatNotificationPayload({
          conversationId,
          conversationType: convType,
          groupTitle,
          messageId,
          senderId: messageSenderId,
          senderName,
          receiverId,
          content,
          hasImage,
          showPreview,
          unreadCount,
        });

        // Chat messages are delivered via push & unread chat badges; they are excluded from the
        // in-app Notifications feed (`users/{uid}/notifications`).
        if (!allowPush) {
          console.info("Chat push skipped by receiver preference", {
            conversationId,
            messageId,
            receiverId,
            type: built.type,
          });
          return { receiverId, outcome: "disabled_by_preference" };
        }

        const oneSignalFn = deps?.dispatchOneSignal ?? sendOneSignalNotification;
        const oneSignalPromise = oneSignalFn(
          {
            notificationId: built.notificationId,
            type: built.type,
            recipientUid: receiverId,
            title: built.title,
            message: built.body,
            relevantUserId: messageSenderId,
            relatedId: conversationId,
            conversationId,
            messageId,
            senderName,
            groupTitle,
            unreadCount,
            deepLink: `connectpay://chat/${encodeURIComponent(conversationId)}`,
          },
          { db, ...(deps?.oneSignalDeps ?? {}) }
        ).catch((err) => {
          console.warn("OneSignal chat dispatch failed safely", {
            conversationId,
            messageId,
            receiverId,
            error: err instanceof Error ? err.name : "ONESIGNAL_ERROR",
          });
          return { notificationId: built.notificationId, recipientUid: receiverId, outcome: "failed" as const };
        });

        const deliveryRef = db.collection("notificationDeliveries").doc(built.notificationId);
        const claim = await db.runTransaction(async (tx) => {
          const snap = await tx.get(deliveryRef);
          const existing = snap.exists ? (snap.data() as StoredDeliveryRecord) : undefined;
          const nowMillis = now();
          const decision = evaluateDeliveryClaim(existing, nowMillis, lockTimeoutMs, randomUUID());

          if (decision.action !== "claim") {
            return decision;
          }

          tx.set(
            deliveryRef,
            {
              notificationId: built.notificationId,
              conversationId,
              messageId,
              senderId: messageSenderId,
              receiverId,
              status: "processing",
              lockOwnerId: decision.lockOwnerId,
              lockedAtMillis: nowMillis,
              attempts: decision.nextAttempts,
              sentTokenHashes: decision.sentTokenHashes,
              updatedAt: FieldValue.serverTimestamp(),
            },
            { merge: true }
          );
          return decision;
        });

        if (claim.action === "skip_sent") {
          await oneSignalPromise;
          return { receiverId, outcome: "already_sent" };
        }
        if (claim.action === "skip_in_flight") {
          await oneSignalPromise;
          return { receiverId, outcome: "in_flight" };
        }

        const validDocs = tokensSnap.docs.filter((d) => {
          const token = (d.get("token") as string | undefined) || d.id;
          return typeof token === "string" && token.length > 0;
        });

        if (validDocs.length === 0) {
          const oneSignalRes = await oneSignalPromise;
          console.info("Chat push skipped FCM: no FCM tokens registered for receiver", {
            conversationId,
            messageId,
            receiverId,
            oneSignalOutcome: oneSignalRes.outcome,
          });
          const outcome = await commitFencedDeliveryUpdate({
            db,
            deliveryRef,
            expectedLockOwnerId: claim.lockOwnerId,
            succeededHashes: [],
            desiredOutcome: oneSignalRes.outcome === "sent" ? "sent" : "no_tokens",
            transientFailureCount: 0,
            errorCode: oneSignalRes.outcome === "sent" ? undefined : "NO_TOKENS",
          });
          return { receiverId, outcome };
        }

        const alreadySentSet = new Set(claim.sentTokenHashes);
        const pendingDocs = validDocs.filter((d) => !alreadySentSet.has(d.id));

        if (pendingDocs.length === 0) {
          await oneSignalPromise;
          const outcome = await commitFencedDeliveryUpdate({
            db,
            deliveryRef,
            expectedLockOwnerId: claim.lockOwnerId,
            succeededHashes: [],
            desiredOutcome: "already_sent",
            transientFailureCount: 0,
          });
          return { receiverId, outcome };
        }

        const pendingTargets: TokenTarget[] = pendingDocs.map((d) => ({
          hash: d.id,
          token: (d.get("token") as string | undefined) || d.id,
        }));
        const docByHash = new Map(pendingDocs.map((d) => [d.id, d]));

        try {
          const response = await withTimeout(
            messaging.sendEachForMulticast(
              buildHighPriorityDataMulticastMessage({
                tokens: pendingTargets.map((t) => t.token),
                title: built.title,
                body: built.body,
                data: built.data,
                collapseKey: built.collapseTag,
              })
            ),
            fcmTimeoutMs,
            "FCM_TIMEOUT"
          );

          const classified = classifyFcmBatchResponses(pendingTargets, response.responses);
          await oneSignalPromise;

          console.info("FCM chat multicast batch processed", {
            conversationId,
            messageId,
            receiverId,
            pendingTokens: pendingTargets.length,
            succeededCount: classified.succeededHashes.length,
            invalidCount: classified.permanentlyInvalidHashes.length,
            transientFailureCodes: classified.transientFailureCodes,
          });

          if (classified.permanentlyInvalidHashes.length > 0) {
            await pruneInvalidTokenRefs(
              db,
              receiverId,
              classified.permanentlyInvalidHashes
                .map((h) => docByHash.get(h)?.ref)
                .filter((r): r is FirebaseFirestore.DocumentReference => r !== undefined)
            ).catch((pruneErr) => {
              console.warn("Failed to prune invalid FCM tokens", { receiverId, err: String(pruneErr) });
            });
          }

          const totalDeliveredCount = claim.sentTokenHashes.length + classified.succeededHashes.length;

          if (classified.transientFailureCodes.length === 0) {
            if (totalDeliveredCount > 0) {
              const outcome = await commitFencedDeliveryUpdate({
                db,
                deliveryRef,
                expectedLockOwnerId: claim.lockOwnerId,
                succeededHashes: classified.succeededHashes,
                desiredOutcome: "sent",
                transientFailureCount: 0,
              });
              return { receiverId, outcome };
            }

            const outcome = await commitFencedDeliveryUpdate({
              db,
              deliveryRef,
              expectedLockOwnerId: claim.lockOwnerId,
              succeededHashes: [],
              desiredOutcome: "no_tokens",
              transientFailureCount: 0,
              errorCode: "ALL_TOKENS_INVALID",
            });
            return { receiverId, outcome };
          }

          const outcome = await commitFencedDeliveryUpdate({
            db,
            deliveryRef,
            expectedLockOwnerId: claim.lockOwnerId,
            succeededHashes: classified.succeededHashes,
            desiredOutcome: totalDeliveredCount > 0 ? "partial_failure" : "failed",
            transientFailureCount: classified.transientFailureCodes.length,
            errorCode: classified.transientFailureCodes[0],
          });
          return { receiverId, outcome };
        } catch (err) {
          await oneSignalPromise;
          const errorCode =
            err && typeof err === "object" && "code" in err
              ? String((err as { code?: unknown }).code)
              : "FCM_EXCEPTION";
          const outcome = await commitFencedDeliveryUpdate({
            db,
            deliveryRef,
            expectedLockOwnerId: claim.lockOwnerId,
            succeededHashes: [],
            desiredOutcome: claim.sentTokenHashes.length > 0 ? "partial_failure" : "failed",
            transientFailureCount: 1,
            errorCode,
          }).catch((commitErr) => {
            console.warn("Failed to commit fallback delivery failure state", {
              conversationId,
              messageId,
              receiverId,
              error: String(commitErr),
            });
            return (claim.sentTokenHashes.length > 0 ? "partial_failure" : "failed") as RecipientDeliveryOutcome["outcome"];
          });
          return { receiverId, outcome };
        }
      } catch (err) {
        console.warn("Per-recipient notification processing failed safely", {
          conversationId,
          messageId,
          receiverId,
          error: err instanceof Error ? err.message : "unknown",
        });
        return { receiverId, outcome: "failed" };
      }
    })
  );

  const hasRetryableFailure = deliveries.some(
    (d) => d.outcome === "failed" || d.outcome === "partial_failure"
  );
  if (!hasRetryableFailure && !(msgData.pushSentAt instanceof Timestamp)) {
    await msgRef
      .update({ pushSentAt: FieldValue.serverTimestamp() })
      .catch((err) => {
        console.warn("Failed to stamp pushSentAt on message", {
          conversationId,
          messageId,
          error: String(err),
        });
      });
  }

  return {
    conversationId,
    messageId,
    expiresAtStamped,
    deliveries,
  };
}

export async function commitFencedDeliveryUpdate(params: {
  db: Firestore;
  deliveryRef: FirebaseFirestore.DocumentReference;
  expectedLockOwnerId: string;
  succeededHashes: string[];
  desiredOutcome: "sent" | "partial_failure" | "failed" | "no_tokens" | "already_sent";
  transientFailureCount: number;
  errorCode?: string;
}): Promise<RecipientDeliveryOutcome["outcome"]> {
  const {
    db,
    deliveryRef,
    expectedLockOwnerId,
    succeededHashes,
    desiredOutcome,
    transientFailureCount,
    errorCode,
  } = params;

  return db.runTransaction(async (tx) => {
    const snap = await tx.get(deliveryRef);
    const current = snap.exists ? (snap.data() as StoredDeliveryRecord) : undefined;

    // Fencing check: a stale worker that lost lockOwnerId must NEVER overwrite the newer worker's status.
    if (!current || current.lockOwnerId !== expectedLockOwnerId) {
      if (current && current.status !== "sent" && succeededHashes.length > 0) {
        tx.update(deliveryRef, {
          sentTokenHashes: FieldValue.arrayUnion(...succeededHashes),
          updatedAt: FieldValue.serverTimestamp(),
        });
      }
      if (current?.status === "sent") return "already_sent";
      if (current?.status === "processing") return "in_flight";
      return current?.status === "partial" ? "partial_failure" : "failed";
    }

    const existingHashes = Array.isArray(current.sentTokenHashes)
      ? current.sentTokenHashes.filter((h): h is string => typeof h === "string" && h.length > 0)
      : [];
    const mergedDeliveredCount = new Set([...existingHashes, ...succeededHashes]).size;
    const sentHashesUpdate =
      succeededHashes.length > 0
        ? { sentTokenHashes: FieldValue.arrayUnion(...succeededHashes) }
        : {};

    if (desiredOutcome === "sent" || desiredOutcome === "already_sent") {
      tx.update(deliveryRef, {
        status: "sent",
        sentAt: FieldValue.serverTimestamp(),
        lockOwnerId: FieldValue.delete(),
        lockedAtMillis: FieldValue.delete(),
        ...sentHashesUpdate,
        transientFailureCount: 0,
        lastErrorCode: FieldValue.delete(),
        updatedAt: FieldValue.serverTimestamp(),
      });
      return desiredOutcome;
    }

    if (desiredOutcome === "no_tokens") {
      tx.update(deliveryRef, {
        status: "failed",
        lockOwnerId: FieldValue.delete(),
        lockedAtMillis: FieldValue.delete(),
        transientFailureCount: 0,
        lastErrorCode: errorCode || "NO_TOKENS",
        updatedAt: FieldValue.serverTimestamp(),
      });
      return "no_tokens";
    }

    const nextStatus = mergedDeliveredCount > 0 ? "partial" : "failed";
    tx.update(deliveryRef, {
      status: nextStatus,
      lockOwnerId: FieldValue.delete(),
      lockedAtMillis: FieldValue.delete(),
      ...sentHashesUpdate,
      transientFailureCount,
      lastErrorCode: errorCode || "FCM_SEND_FAILED",
      updatedAt: FieldValue.serverTimestamp(),
    });
    return mergedDeliveredCount > 0 ? "partial_failure" : "failed";
  });
}

export async function ensureInAppNotificationCreated(
  db: Firestore,
  uid: string,
  notificationId: string,
  data: { type: string; title: string; body: string; relatedId: string }
): Promise<void> {
  const ref = db
    .collection("users")
    .doc(uid)
    .collection("notifications")
    .doc(notificationId);

  try {
    await ref.create({
      type: data.type,
      title: data.title,
      body: data.body,
      relatedId: data.relatedId,
      read: false,
      createdAt: FieldValue.serverTimestamp(),
    });
  } catch (err) {
    if (!isAlreadyExistsError(err)) {
      throw err;
    }
  }
}

export async function pruneInvalidTokenRefs(
  db: Firestore,
  uid: string,
  invalidRefs: FirebaseFirestore.DocumentReference[]
): Promise<void> {
  if (invalidRefs.length === 0) return;

  const batch = db.batch();
  invalidRefs.forEach((ref) => batch.delete(ref));
  await batch.commit();
  console.info("Pruned invalid FCM tokens", { uid, count: invalidRefs.length });
}

export interface DebugPushResult {
  uid: string;
  tokenCount: number;
  oneSignalOutcome?: string;
  results: Array<{ tokenHash: string; success: boolean; errorCode?: string }>;
}

/**
 * Protected admin/debug push helper returning per-token status without exposing raw tokens.
 */
export async function sendDebugPushToUid(
  params: { uid: string; title?: string; body?: string },
  deps?: NotificationServiceDeps
): Promise<DebugPushResult> {
  const db = deps?.db ?? getFirestore();
  const messaging = deps?.messaging ?? getMessaging();
  const fcmTimeoutMs = getFcmTimeoutMs(deps?.fcmTimeoutMs);
  const title = (params.title || "").trim() || "ConnectPay Debug Notification";
  const body = (params.body || "").trim() || "Server push diagnostics test message.";
  const notificationId = `debug_${Date.now()}`;

  const oneSignalFn = deps?.dispatchOneSignal ?? sendOneSignalNotification;
  const oneSignalResult = await oneSignalFn(
    {
      notificationId,
      type: "ACCOUNT_ACTIVITY",
      recipientUid: params.uid,
      title,
      message: body,
      relevantUserId: params.uid,
      relatedId: params.uid,
      deepLink: "connectpay://notifications",
    },
    { db, ...(deps?.oneSignalDeps ?? {}) }
  ).catch(() => ({ outcome: "failed" as const }));

  const tokensSnap = await db.collection("users").doc(params.uid).collection("fcmTokens").get();
  const validDocs = tokensSnap.docs.filter((d) => {
    const token = (d.get("token") as string | undefined) || d.id;
    return typeof token === "string" && token.length > 0;
  });

  if (validDocs.length === 0) {
    console.info("Debug push found no registered FCM tokens", {
      uid: params.uid,
      oneSignalOutcome: oneSignalResult.outcome,
    });
    return { uid: params.uid, tokenCount: 0, oneSignalOutcome: oneSignalResult.outcome, results: [] };
  }

  const targets: TokenTarget[] = validDocs.map((d) => ({
    hash: d.id,
    token: (d.get("token") as string | undefined) || d.id,
  }));

  const response = await withTimeout(
    messaging.sendEachForMulticast(
      buildHighPriorityDataMulticastMessage({
        tokens: targets.map((t) => t.token),
        title,
        body,
        data: {
          type: "ACCOUNT_ACTIVITY",
          notificationId,
          title,
          body,
          channelId: "connectpay_account_v2",
        },
        collapseKey: notificationId,
        ttlMillis: 300 * 1000,
      })
    ),
    fcmTimeoutMs,
    "FCM_TIMEOUT"
  );

  const invalidRefs: FirebaseFirestore.DocumentReference[] = [];
  const results = targets.map((target, idx) => {
    const res = response.responses[idx];
    const code = res?.error?.code ? String(res.error.code) : undefined;
    if (
      !res?.success &&
      (code === "messaging/registration-token-not-registered" ||
        code === "messaging/invalid-registration-token")
    ) {
      invalidRefs.push(validDocs[idx].ref);
    }
    return {
      tokenHash: target.hash,
      success: Boolean(res?.success),
      ...(code ? { errorCode: code } : {}),
    };
  });

  if (invalidRefs.length > 0) {
    await pruneInvalidTokenRefs(db, params.uid, invalidRefs);
  }

  console.info("Debug push executed", {
    uid: params.uid,
    tokenCount: targets.length,
    succeededCount: results.filter((r) => r.success).length,
    prunedCount: invalidRefs.length,
  });

  return {
    uid: params.uid,
    tokenCount: targets.length,
    oneSignalOutcome: oneSignalResult.outcome,
    results,
  };
}
