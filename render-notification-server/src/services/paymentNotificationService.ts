import { randomUUID } from "node:crypto";
import { FieldValue, Firestore, Timestamp, getFirestore } from "firebase-admin/firestore";
import { getMessaging } from "firebase-admin/messaging";
import {
  BuiltPaymentNotification,
  CHANNEL_REQUESTS,
  DEFAULT_FCM_TIMEOUT_MS,
  DEFAULT_LOCK_TIMEOUT_MS,
  StoredDeliveryRecord,
  TokenTarget,
  buildHighPriorityDataMulticastMessage,
  buildPaymentNotificationPayload,
  classifyFcmBatchResponses,
  evaluateDeliveryClaim,
} from "./chatNotificationCore";
import {
  NotificationServiceDeps,
  RecipientDeliveryOutcome,
  commitFencedDeliveryUpdate,
  ensureInAppNotificationCreated,
  pruneInvalidTokenRefs,
  withTimeout,
} from "./chatNotificationService";
import { buildPrivacySafeOneSignalCopy } from "./oneSignalCore";
import { sendOneSignalNotification } from "./oneSignalService";

export interface TransactionDispatchResult {
  transactionId: string;
  pushSentStamped: boolean;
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

/**
 * Processes a Firestore transaction document (`P2P_TRANSFER`, `DEMO_CREDIT`, or failed payment)
 * and sends fenced FCM + in-app notifications without Cloud Functions.
 */
export async function processTransactionNotification(
  transactionId: string,
  deps?: NotificationServiceDeps
): Promise<TransactionDispatchResult> {
  const db = deps?.db ?? getFirestore();
  const messaging = deps?.messaging ?? getMessaging();
  const now = deps?.now ?? Date.now;
  const lockTimeoutMs = getLockTimeoutMs(deps?.lockTimeoutMs);
  const fcmTimeoutMs = Math.min(
    getFcmTimeoutMs(deps?.fcmTimeoutMs),
    Math.max(lockTimeoutMs - 10, 10)
  );

  const txRef = db.collection("transactions").doc(transactionId);
  const txSnap = await txRef.get();
  if (!txSnap.exists) {
    return { transactionId, pushSentStamped: false, deliveries: [] };
  }

  const data = txSnap.data() || {};
  if (data.pushSentAt instanceof Timestamp) {
    return { transactionId, pushSentStamped: true, deliveries: [] };
  }

  const type = typeof data.type === "string" ? data.type.toUpperCase() : "";
  const status = typeof data.status === "string" ? data.status.toLowerCase() : "completed";
  const senderId = typeof data.senderId === "string" ? data.senderId : "";
  const receiverId = typeof data.receiverId === "string" ? data.receiverId : "";
  const amountMinor = typeof data.amountMinor === "number" ? data.amountMinor : 0;

  if (!receiverId || amountMinor <= 0) {
    return { transactionId, pushSentStamped: false, deliveries: [] };
  }

  const targets: Array<{
    uid: string;
    prefField: string;
    counterpartyId?: string;
    counterpartyName?: string;
    requestId?: string;
    payload: BuiltPaymentNotification;
  }> = [];

  if (type === "DEMO_CREDIT" && (status === "success" || status === "completed")) {
    targets.push({
      uid: receiverId,
      prefField: "accountNotificationsEnabled",
      counterpartyName: "ConnectPay",
      payload: buildPaymentNotificationPayload({
        transactionId,
        kind: "DEMO_CREDIT",
        counterpartyName: "ConnectPay",
        amountMinor,
        recipientUid: receiverId,
      }),
    });
  } else if (
    (type === "GROUP_REQUEST_PAYMENT" || type === "GROUP_COLLECTION_CONTRIBUTION") &&
    (status === "completed" || status === "success")
  ) {
    const requestId =
      typeof data.requestId === "string"
        ? data.requestId
        : typeof data.collectionId === "string"
        ? data.collectionId
        : "";
    const [payerDoc, creatorDoc] = await Promise.all([
      senderId ? db.collection("users").doc(senderId).get() : Promise.resolve(null),
      db.collection("users").doc(receiverId).get(),
    ]);
    const payerName = (payerDoc?.get("username") as string | undefined) || "ConnectPay User";
    const creatorName = (creatorDoc.get("username") as string | undefined) || "Request creator";

    if (senderId && senderId !== receiverId) {
      targets.push({
        uid: senderId,
        prefField: "paymentNotificationsEnabled",
        counterpartyId: receiverId,
        counterpartyName: creatorName,
        requestId,
        payload: buildPaymentNotificationPayload({
          transactionId,
          kind: "PAYMENT_SENT",
          counterpartyName: creatorName,
          amountMinor,
          requestId,
          recipientUid: senderId,
        }),
      });
    }
    targets.push({
      uid: receiverId,
      prefField: "requestNotificationsEnabled",
      counterpartyId: senderId || undefined,
      counterpartyName: payerName,
      requestId,
      payload: buildPaymentNotificationPayload({
        transactionId,
        kind: "PAYMENT_REQUEST_PAID",
        counterpartyName: payerName,
        amountMinor,
        requestId,
        recipientUid: receiverId,
      }),
    });
  } else if (type === "P2P_TRANSFER" || !type) {
    const [senderDoc, receiverDoc] = await Promise.all([
      senderId && senderId !== "SYSTEM_DEMO" ? db.collection("users").doc(senderId).get() : Promise.resolve(null),
      db.collection("users").doc(receiverId).get(),
    ]);
    const senderName = (senderDoc?.get("username") as string | undefined) || "ConnectPay User";
    const receiverName = (receiverDoc.get("username") as string | undefined) || "ConnectPay User";

    if (status === "failed" && senderId && senderId !== "SYSTEM_DEMO") {
      targets.push({
        uid: senderId,
        prefField: "paymentNotificationsEnabled",
        counterpartyId: receiverId,
        counterpartyName: receiverName,
        payload: buildPaymentNotificationPayload({
          transactionId,
          kind: "PAYMENT_FAILED",
          counterpartyName: receiverName,
          amountMinor,
          reason: typeof data.failureReason === "string" ? data.failureReason : undefined,
          recipientUid: senderId,
        }),
      });
    } else if (status === "completed" || status === "success") {
      if (senderId && senderId !== "SYSTEM_DEMO" && senderId !== receiverId) {
        targets.push({
          uid: senderId,
          prefField: "paymentNotificationsEnabled",
          counterpartyId: receiverId,
          counterpartyName: receiverName,
          payload: buildPaymentNotificationPayload({
            transactionId,
            kind: "PAYMENT_SENT",
            counterpartyName: receiverName,
            amountMinor,
            recipientUid: senderId,
          }),
        });
      }
      targets.push({
        uid: receiverId,
        prefField: "paymentNotificationsEnabled",
        counterpartyId: senderId && senderId !== "SYSTEM_DEMO" ? senderId : undefined,
        counterpartyName: senderName,
        payload: buildPaymentNotificationPayload({
          transactionId,
          kind: "MONEY_RECEIVED",
          counterpartyName: senderName,
          amountMinor,
          recipientUid: receiverId,
        }),
      });
    }
  }

  if (targets.length === 0) {
    return { transactionId, pushSentStamped: false, deliveries: [] };
  }

  const deliveries = await Promise.all(
    targets.map(async (target): Promise<RecipientDeliveryOutcome> => {
      try {
        const [userDoc, tokensSnap] = await Promise.all([
          db.collection("users").doc(target.uid).get(),
          db.collection("users").doc(target.uid).collection("fcmTokens").get(),
        ]);

        await ensureInAppNotificationCreated(db, target.uid, target.payload.notificationId, {
          type: target.payload.type,
          title: target.payload.title,
          body: target.payload.body,
          relatedId: target.payload.relatedId,
        });

        if (userDoc.get(target.prefField) === false) {
          console.info("Payment push skipped by user preference", {
            transactionId,
            receiverUid: target.uid,
            type: target.payload.type,
          });
          return { receiverId: target.uid, outcome: "disabled_by_preference" };
        }

        const deliveryRef = db.collection("notificationDeliveries").doc(target.payload.notificationId);
        const claim = await db.runTransaction(async (tx) => {
          const snap = await tx.get(deliveryRef);
          const existing = snap.exists ? (snap.data() as StoredDeliveryRecord) : undefined;
          const nowMillis = now();
          const decision = evaluateDeliveryClaim(existing, nowMillis, lockTimeoutMs, randomUUID());
          if (decision.action !== "claim") return decision;

          tx.set(
            deliveryRef,
            {
              notificationId: target.payload.notificationId,
              transactionId,
              receiverId: target.uid,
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
          return { receiverId: target.uid, outcome: "already_sent" };
        }
        if (claim.action === "skip_in_flight") {
          return { receiverId: target.uid, outcome: "in_flight" };
        }

        const oneSignalFn = deps?.dispatchOneSignal ?? sendOneSignalNotification;
        const safeCopy = buildPrivacySafeOneSignalCopy({
          type: target.payload.type,
          title: target.payload.title,
          body: target.payload.body,
          counterpartyName: target.counterpartyName,
        });
        const oneSignalPromise = oneSignalFn(
          {
            notificationId: target.payload.notificationId,
            type: target.payload.type,
            recipientUid: target.uid,
            title: safeCopy.title,
            message: safeCopy.message,
            relevantUserId: target.counterpartyId,
            relatedId: target.payload.relatedId,
            requestId: target.requestId,
            transactionId,
            deepLink: target.requestId
              ? `connectpay://group-request/${encodeURIComponent(target.requestId)}`
              : "connectpay://transactions",
          },
          { db, ...(deps?.oneSignalDeps ?? {}) }
        ).catch((err) => {
          console.warn("OneSignal payment dispatch failed safely", {
            transactionId,
            receiverUid: target.uid,
            error: err instanceof Error ? err.name : "ONESIGNAL_ERROR",
          });
          return {
            notificationId: target.payload.notificationId,
            recipientUid: target.uid,
            outcome: "failed" as const,
          };
        });

        const validDocs = tokensSnap.docs.filter((d) => {
          const tok = (d.get("token") as string | undefined) || d.id;
          return typeof tok === "string" && tok.length > 0;
        });

        if (validDocs.length === 0) {
          const oneSignalRes = await oneSignalPromise;
          const outcome = await commitFencedDeliveryUpdate({
            db,
            deliveryRef,
            expectedLockOwnerId: claim.lockOwnerId,
            succeededHashes: [],
            desiredOutcome: oneSignalRes.outcome === "sent" ? "sent" : "no_tokens",
            transientFailureCount: 0,
            errorCode: oneSignalRes.outcome === "sent" ? undefined : "NO_TOKENS",
          });
          return { receiverId: target.uid, outcome };
        }

        const sentSet = new Set(claim.sentTokenHashes);
        const pendingDocs = validDocs.filter((d) => !sentSet.has(d.id));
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
          return { receiverId: target.uid, outcome };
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
                title: target.payload.title,
                body: target.payload.body,
                data: target.payload.data,
                collapseKey: target.payload.notificationId,
              })
            ),
            fcmTimeoutMs,
            "FCM_TIMEOUT"
          );

          const classified = classifyFcmBatchResponses(pendingTargets, response.responses);
          await oneSignalPromise;

          console.info("FCM payment multicast processed", {
            transactionId,
            receiverUid: target.uid,
            type: target.payload.type,
            tokenCount: pendingTargets.length,
            succeededCount: classified.succeededHashes.length,
            invalidCount: classified.permanentlyInvalidHashes.length,
            failureCodes: classified.transientFailureCodes,
          });

          if (classified.permanentlyInvalidHashes.length > 0) {
            await pruneInvalidTokenRefs(
              db,
              target.uid,
              classified.permanentlyInvalidHashes
                .map((h) => docByHash.get(h)?.ref)
                .filter((r): r is FirebaseFirestore.DocumentReference => r !== undefined)
            ).catch((pruneErr) => {
              console.warn("Failed to prune invalid payment FCM tokens", {
                receiverUid: target.uid,
                error: String(pruneErr),
              });
            });
          }

          const totalDelivered = claim.sentTokenHashes.length + classified.succeededHashes.length;
          if (classified.transientFailureCodes.length === 0) {
            const outcome = await commitFencedDeliveryUpdate({
              db,
              deliveryRef,
              expectedLockOwnerId: claim.lockOwnerId,
              succeededHashes: classified.succeededHashes,
              desiredOutcome: totalDelivered > 0 ? "sent" : "no_tokens",
              transientFailureCount: 0,
              errorCode: totalDelivered > 0 ? undefined : "ALL_TOKENS_INVALID",
            });
            return { receiverId: target.uid, outcome };
          }

          const outcome = await commitFencedDeliveryUpdate({
            db,
            deliveryRef,
            expectedLockOwnerId: claim.lockOwnerId,
            succeededHashes: classified.succeededHashes,
            desiredOutcome: totalDelivered > 0 ? "partial_failure" : "failed",
            transientFailureCount: classified.transientFailureCodes.length,
            errorCode: classified.transientFailureCodes[0],
          });
          return { receiverId: target.uid, outcome };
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
            console.warn("Failed to record payment FCM error state", {
              transactionId,
              receiverUid: target.uid,
              error: String(commitErr),
            });
            return (claim.sentTokenHashes.length > 0 ? "partial_failure" : "failed") as RecipientDeliveryOutcome["outcome"];
          });
          return { receiverId: target.uid, outcome };
        }
      } catch (err) {
        console.warn("Per-recipient payment notification failed", {
          transactionId,
          receiverUid: target.uid,
          error: err instanceof Error ? err.message : String(err),
        });
        return { receiverId: target.uid, outcome: "failed" };
      }
    })
  );

  const hasRetryableFailure = deliveries.some(
    (d) => d.outcome === "failed" || d.outcome === "partial_failure"
  );
  let pushSentStamped = false;
  if (!hasRetryableFailure) {
    await txRef
      .update({ pushSentAt: FieldValue.serverTimestamp() })
      .then(() => {
        pushSentStamped = true;
      })
      .catch((err) => {
        console.warn("Failed to stamp pushSentAt on transaction", {
          transactionId,
          error: String(err),
        });
      });
  }

  return { transactionId, pushSentStamped, deliveries };
}

export interface PaymentRequestDispatchResult {
  requestId: string;
  eventType: "PAYMENT_REQUEST_CREATED" | "PAYMENT_REQUEST_EXPIRED" | "NONE";
  deliveries: RecipientDeliveryOutcome[];
}

/**
 * Processes a `paymentRequests/{requestId}` document and dispatches OneSignal + FCM + in-app
 * notifications for newly created (`ACTIVE`) or expired (`EXPIRED`) group payment requests.
 */
export async function processPaymentRequestNotification(
  requestId: string,
  deps?: NotificationServiceDeps
): Promise<PaymentRequestDispatchResult> {
  const db = deps?.db ?? getFirestore();
  const messaging = deps?.messaging ?? getMessaging();
  const now = deps?.now ?? Date.now;
  const lockTimeoutMs = getLockTimeoutMs(deps?.lockTimeoutMs);
  const fcmTimeoutMs = Math.min(
    getFcmTimeoutMs(deps?.fcmTimeoutMs),
    Math.max(lockTimeoutMs - 10, 10)
  );

  const reqRef = db.collection("paymentRequests").doc(requestId);
  const reqSnap = await reqRef.get();
  if (!reqSnap.exists) {
    return { requestId, eventType: "NONE", deliveries: [] };
  }

  const data = reqSnap.data() || {};
  const status = typeof data.status === "string" ? data.status.toUpperCase() : "ACTIVE";
  const creatorId = typeof data.creatorId === "string" ? data.creatorId : "";
  const creatorName = (typeof data.creatorName === "string" ? data.creatorName : "").trim() || "ConnectPay User";
  const groupTitle = (typeof data.groupTitle === "string" ? data.groupTitle : "").trim() || "Group Chat";
  const conversationId = typeof data.conversationId === "string" ? data.conversationId : "";
  const description = (typeof data.description === "string" ? data.description : "").trim() || "Group payment request";
  const rawParticipants = Array.isArray(data.participantIds)
    ? data.participantIds.filter((uid): uid is string => typeof uid === "string" && uid.length > 0)
    : [];

  let eventType: "PAYMENT_REQUEST_CREATED" | "PAYMENT_REQUEST_EXPIRED" | "NONE" = "NONE";
  let recipients: string[] = [];
  let stampField = "";

  if (status === "ACTIVE" && !(data.pushSentAt instanceof Timestamp)) {
    eventType = "PAYMENT_REQUEST_CREATED";
    recipients = Array.from(new Set(rawParticipants.filter((uid) => uid !== creatorId)));
    stampField = "pushSentAt";
  } else if (status === "EXPIRED" && !(data.expiryPushSentAt instanceof Timestamp)) {
    eventType = "PAYMENT_REQUEST_EXPIRED";
    recipients = Array.from(new Set([creatorId, ...rawParticipants].filter((uid) => uid.length > 0)));
    stampField = "expiryPushSentAt";
  }

  if (eventType === "NONE" || recipients.length === 0) {
    return { requestId, eventType: "NONE", deliveries: [] };
  }

  const title = eventType === "PAYMENT_REQUEST_CREATED" ? "Group payment request" : "Payment request expired";
  const body =
    eventType === "PAYMENT_REQUEST_CREATED"
      ? `${creatorName} requested a payment in ${groupTitle}: ${description}`
      : `The group payment request "${description}" has expired.`;

  const oneSignalFn = deps?.dispatchOneSignal ?? sendOneSignalNotification;
  const safeCopy = buildPrivacySafeOneSignalCopy({
    type: eventType,
    title,
    body,
    counterpartyName: creatorName,
    groupTitle,
  });

  const deliveries = await Promise.all(
    recipients.map(async (uid): Promise<RecipientDeliveryOutcome> => {
      try {
        const notificationId =
          eventType === "PAYMENT_REQUEST_CREATED"
            ? `req_new_${requestId}_${uid}`
            : `req_exp_${requestId}_${uid}`;

        const [userDoc, tokensSnap] = await Promise.all([
          db.collection("users").doc(uid).get(),
          db.collection("users").doc(uid).collection("fcmTokens").get(),
        ]);

        await ensureInAppNotificationCreated(db, uid, notificationId, {
          type: eventType,
          title,
          body,
          relatedId: requestId,
        });

        if (userDoc.get("requestNotificationsEnabled") === false) {
          return { receiverId: uid, outcome: "disabled_by_preference" };
        }

        const oneSignalPromise = oneSignalFn(
          {
            notificationId,
            type: eventType,
            recipientUid: uid,
            title: safeCopy.title,
            message: safeCopy.message,
            relevantUserId: creatorId || undefined,
            relatedId: requestId,
            requestId,
            conversationId: conversationId || undefined,
            deepLink: `connectpay://group-request/${encodeURIComponent(requestId)}`,
          },
          { db, ...(deps?.oneSignalDeps ?? {}) }
        ).catch(() => ({ notificationId, recipientUid: uid, outcome: "failed" as const }));

        const deliveryRef = db.collection("notificationDeliveries").doc(notificationId);
        const claim = await db.runTransaction(async (tx) => {
          const snap = await tx.get(deliveryRef);
          const existing = snap.exists ? (snap.data() as StoredDeliveryRecord) : undefined;
          const nowMillis = now();
          const decision = evaluateDeliveryClaim(existing, nowMillis, lockTimeoutMs, randomUUID());
          if (decision.action !== "claim") return decision;

          tx.set(
            deliveryRef,
            {
              notificationId,
              requestId,
              receiverId: uid,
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
          return { receiverId: uid, outcome: "already_sent" };
        }
        if (claim.action === "skip_in_flight") {
          await oneSignalPromise;
          return { receiverId: uid, outcome: "in_flight" };
        }

        const validDocs = tokensSnap.docs.filter((d) => {
          const tok = (d.get("token") as string | undefined) || d.id;
          return typeof tok === "string" && tok.length > 0;
        });

        if (validDocs.length === 0) {
          const oneSignalRes = await oneSignalPromise;
          const outcome = await commitFencedDeliveryUpdate({
            db,
            deliveryRef,
            expectedLockOwnerId: claim.lockOwnerId,
            succeededHashes: [],
            desiredOutcome: oneSignalRes.outcome === "sent" ? "sent" : "no_tokens",
            transientFailureCount: 0,
            errorCode: oneSignalRes.outcome === "sent" ? undefined : "NO_TOKENS",
          });
          return { receiverId: uid, outcome };
        }

        const sentSet = new Set(claim.sentTokenHashes);
        const pendingDocs = validDocs.filter((d) => !sentSet.has(d.id));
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
          return { receiverId: uid, outcome };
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
                title,
                body,
                data: {
                  type: eventType,
                  notificationId,
                  recipientUid: uid,
                  requestId,
                  ...(conversationId ? { conversationId } : {}),
                  title,
                  body,
                  channelId: CHANNEL_REQUESTS,
                },
                collapseKey: notificationId,
              })
            ),
            fcmTimeoutMs,
            "FCM_TIMEOUT"
          );

          const classified = classifyFcmBatchResponses(pendingTargets, response.responses);
          await oneSignalPromise;

          if (classified.permanentlyInvalidHashes.length > 0) {
            await pruneInvalidTokenRefs(
              db,
              uid,
              classified.permanentlyInvalidHashes
                .map((h) => docByHash.get(h)?.ref)
                .filter((r): r is FirebaseFirestore.DocumentReference => r !== undefined)
            ).catch(() => {});
          }

          const totalDelivered = claim.sentTokenHashes.length + classified.succeededHashes.length;
          if (classified.transientFailureCodes.length === 0) {
            const outcome = await commitFencedDeliveryUpdate({
              db,
              deliveryRef,
              expectedLockOwnerId: claim.lockOwnerId,
              succeededHashes: classified.succeededHashes,
              desiredOutcome: totalDelivered > 0 ? "sent" : "no_tokens",
              transientFailureCount: 0,
              errorCode: totalDelivered > 0 ? undefined : "ALL_TOKENS_INVALID",
            });
            return { receiverId: uid, outcome };
          }

          const outcome = await commitFencedDeliveryUpdate({
            db,
            deliveryRef,
            expectedLockOwnerId: claim.lockOwnerId,
            succeededHashes: classified.succeededHashes,
            desiredOutcome: totalDelivered > 0 ? "partial_failure" : "failed",
            transientFailureCount: classified.transientFailureCodes.length,
            errorCode: classified.transientFailureCodes[0],
          });
          return { receiverId: uid, outcome };
        } catch {
          await oneSignalPromise;
          const outcome = await commitFencedDeliveryUpdate({
            db,
            deliveryRef,
            expectedLockOwnerId: claim.lockOwnerId,
            succeededHashes: [],
            desiredOutcome: claim.sentTokenHashes.length > 0 ? "partial_failure" : "failed",
            transientFailureCount: 1,
            errorCode: "FCM_EXCEPTION",
          }).catch(() => (claim.sentTokenHashes.length > 0 ? "partial_failure" : "failed") as RecipientDeliveryOutcome["outcome"]);
          return { receiverId: uid, outcome };
        }
      } catch {
        return { receiverId: uid, outcome: "failed" };
      }
    })
  );

  const hasRetryableFailure = deliveries.some(
    (d) => d.outcome === "failed" || d.outcome === "partial_failure"
  );
  if (!hasRetryableFailure && stampField) {
    await reqRef.update({ [stampField]: FieldValue.serverTimestamp() }).catch(() => {});
  }

  return { requestId, eventType, deliveries };
}
