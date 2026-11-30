import { randomUUID } from "node:crypto";
import { FieldValue, Firestore, Timestamp, getFirestore } from "firebase-admin/firestore";
import { Messaging, getMessaging } from "firebase-admin/messaging";
import {
  BuiltPaymentNotification,
  StoredDeliveryRecord,
  TokenTarget,
  buildPaymentNotificationPayload,
  classifyFcmBatchResponses,
  evaluateDeliveryClaim,
  getFcmTimeoutMs,
  getLockTimeoutMs,
} from "./chatNotificationCore";
import {
  NotificationServiceDeps,
  RecipientDeliveryOutcome,
  commitFencedDeliveryUpdate,
  ensureInAppNotificationCreated,
  pruneInvalidTokenRefs,
  withTimeout,
} from "./chatNotificationService";

export interface TransactionDispatchResult {
  transactionId: string;
  pushSentStamped: boolean;
  deliveries: RecipientDeliveryOutcome[];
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

  const targets: Array<{ uid: string; prefField: string; payload: BuiltPaymentNotification }> = [];

  if (type === "DEMO_CREDIT" && (status === "success" || status === "completed")) {
    targets.push({
      uid: receiverId,
      prefField: "accountNotificationsEnabled",
      payload: buildPaymentNotificationPayload({
        transactionId,
        kind: "DEMO_CREDIT",
        counterpartyName: "ConnectPay",
        amountMinor,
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
        payload: buildPaymentNotificationPayload({
          transactionId,
          kind: "PAYMENT_FAILED",
          counterpartyName: receiverName,
          amountMinor,
          reason: typeof data.failureReason === "string" ? data.failureReason : undefined,
        }),
      });
    } else if (status === "completed" || status === "success") {
      if (senderId && senderId !== "SYSTEM_DEMO" && senderId !== receiverId) {
        targets.push({
          uid: senderId,
          prefField: "paymentNotificationsEnabled",
          payload: buildPaymentNotificationPayload({
            transactionId,
            kind: "PAYMENT_SENT",
            counterpartyName: receiverName,
            amountMinor,
          }),
        });
      }
      targets.push({
        uid: receiverId,
        prefField: "paymentNotificationsEnabled",
        payload: buildPaymentNotificationPayload({
          transactionId,
          kind: "MONEY_RECEIVED",
          counterpartyName: senderName,
          amountMinor,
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

        if (claim.action === "skip_sent") return { receiverId: target.uid, outcome: "already_sent" };
        if (claim.action === "skip_in_flight") return { receiverId: target.uid, outcome: "in_flight" };

        const validDocs = tokensSnap.docs.filter((d) => {
          const tok = (d.get("token") as string | undefined) || d.id;
          return typeof tok === "string" && tok.length > 0;
        });

        if (validDocs.length === 0) {
          const outcome = await commitFencedDeliveryUpdate({
            db,
            deliveryRef,
            expectedLockOwnerId: claim.lockOwnerId,
            succeededHashes: [],
            desiredOutcome: "no_tokens",
            transientFailureCount: 0,
            errorCode: "NO_TOKENS",
          });
          return { receiverId: target.uid, outcome };
        }

        const sentSet = new Set(claim.sentTokenHashes);
        const pendingDocs = validDocs.filter((d) => !sentSet.has(d.id));
        if (pendingDocs.length === 0) {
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
            messaging.sendEachForMulticast({
              tokens: pendingTargets.map((t) => t.token),
              notification: {
                title: target.payload.title,
                body: target.payload.body,
              },
              data: target.payload.data,
              android: {
                priority: "high",
                ttl: 3600 * 1000,
                notification: {
                  channelId: target.payload.channelId,
                  tag: target.payload.notificationId,
                  sound: "default",
                  defaultSound: true,
                  defaultVibrateTimings: true,
                  priority: "max",
                  visibility: "public",
                  color: "#0F294A",
                },
              },
            }),
            fcmTimeoutMs,
            "FCM_TIMEOUT"
          );

          const classified = classifyFcmBatchResponses(pendingTargets, response.responses);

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
