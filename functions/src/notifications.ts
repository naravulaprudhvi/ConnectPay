import { FieldValue, getFirestore } from "firebase-admin/firestore";
import { getMessaging } from "firebase-admin/messaging";
import { logger } from "firebase-functions/v2";
import { buildMessageNotification, classifyTokenSendResponses } from "./notificationCore";

export interface MessagePushPayload {
  conversationId: string;
  conversationType: "direct" | "group";
  groupTitle?: string;
  messageId: string;
  senderId: string;
  receiverIds: string[];
  content: string;
  hasImage: boolean;
}

export interface PaymentSuccessPayload {
  transactionId: string;
  senderId: string;
  receiverId: string;
  amountMinor: number;
  amountFormatted: string;
}

export interface PaymentFailedPayload {
  senderId: string;
  receiverId: string;
  amountFormatted: string;
  reason: string;
  idempotencyDocId: string;
}

export interface GroupRequestCreatedPayload {
  requestId: string;
  conversationId: string;
  groupTitle: string;
  creatorId: string;
  creatorName: string;
  participantIds: string[];
  description: string;
  totalFormatted: string;
}

export interface GroupRequestPaidPayload {
  requestId: string;
  conversationId: string;
  creatorId: string;
  payerId: string;
  payerName: string;
  amountFormatted: string;
  transactionId: string;
  description: string;
}

export interface GroupRequestExpiredPayload {
  requestId: string;
  conversationId: string;
  creatorId: string;
  participantIds: string[];
  description: string;
}

export interface AccountActivityPayload {
  uid: string;
  activityId: string;
  title: string;
  body: string;
}

export async function dispatchNewMessageNotification(payload: MessagePushPayload): Promise<void> {
  const db = getFirestore();
  const senderDoc = await db.collection("users").doc(payload.senderId).get();
  const senderName = (senderDoc.get("username") as string | undefined) || "ConnectPay User";

  await Promise.all(
    payload.receiverIds
      .filter((uid) => uid && uid !== payload.senderId)
      .map(async (receiverId) => {
        try {
          const [receiverDoc, tokensSnap] = await Promise.all([
            db.collection("users").doc(receiverId).get(),
            db.collection("users").doc(receiverId).collection("fcmTokens").get(),
          ]);

          logger.info("Fetched receiver notification state and tokens", {
            conversationId: payload.conversationId,
            messageId: payload.messageId,
            receiverId,
            tokenCount: tokensSnap.size,
          });

          const allowPush =
            payload.conversationType === "group"
              ? receiverDoc.get("groupNotificationsEnabled") !== false
              : receiverDoc.get("messageNotificationsEnabled") !== false;
          const showPreview = receiverDoc.get("showMessagePreviewInNotifications") === true;

          const built = buildMessageNotification({
            conversationId: payload.conversationId,
            conversationType: payload.conversationType,
            groupTitle: payload.groupTitle,
            messageId: payload.messageId,
            senderId: payload.senderId,
            senderName,
            receiverId,
            content: payload.content,
            hasImage: payload.hasImage,
            showPreview,
          });

          await writeInAppNotification(receiverId, built.notificationId, {
            type: built.type,
            title: built.title,
            body: built.body,
            relatedId: payload.conversationId,
          });

          if (!allowPush) {
            logger.info("Skipped push due to receiver notification preference", {
              receiverId,
              type: built.type,
            });
            return;
          }

          // Duplicate Cloud Function trigger protection (Eventarc at-least-once guard).
          const triggerClaimRef = db.collection("notificationDeliveries").doc(built.notificationId);
          const claimed = await db
            .runTransaction(async (tx) => {
              const snap = await tx.get(triggerClaimRef);
              if (snap.exists && snap.get("status") === "sent") {
                return false;
              }
              if (
                snap.exists &&
                snap.get("status") === "processing" &&
                Date.now() - Number(snap.get("lockedAtMillis") || 0) < 90_000
              ) {
                return false;
              }
              tx.set(
                triggerClaimRef,
                {
                  notificationId: built.notificationId,
                  conversationId: payload.conversationId,
                  messageId: payload.messageId,
                  senderId: payload.senderId,
                  receiverId,
                  status: "processing",
                  lockedAtMillis: Date.now(),
                  updatedAt: FieldValue.serverTimestamp(),
                },
                { merge: true }
              );
              return true;
            });

          if (!claimed) {
            logger.info("Skipped duplicate Cloud Function notification trigger", {
              notificationId: built.notificationId,
              receiverId,
            });
            return;
          }

          const sendResult = await sendMulticastPush(receiverId, tokensSnap.docs, built.title, built.body, built.data);
          await triggerClaimRef.update({
            status: sendResult.successCount > 0 || sendResult.tokenCount === 0 ? "sent" : "failed",
            updatedAt: FieldValue.serverTimestamp(),
          });
        } catch (err) {
          logger.error("Failed dispatching chat notification for receiver", {
            conversationId: payload.conversationId,
            messageId: payload.messageId,
            receiverId,
            error: err instanceof Error ? err.message : String(err),
          });
        }
      })
  );
}

export async function dispatchPaymentSuccessNotifications(
  payload: PaymentSuccessPayload
): Promise<void> {
  const db = getFirestore();
  const [senderDoc, receiverDoc, senderTokensSnap, receiverTokensSnap] = await Promise.all([
    db.collection("users").doc(payload.senderId).get(),
    db.collection("users").doc(payload.receiverId).get(),
    db.collection("users").doc(payload.senderId).collection("fcmTokens").get(),
    db.collection("users").doc(payload.receiverId).collection("fcmTokens").get(),
  ]);

  const senderName = (senderDoc.get("username") as string | undefined) || "ConnectPay User";
  const receiverName = (receiverDoc.get("username") as string | undefined) || "ConnectPay User";

  const senderTitle = "Money sent";
  const senderBody = `You sent ${payload.amountFormatted} to ${receiverName}`;
  const senderNotifId = `tx_sent_${payload.transactionId}`;

  const receiverTitle = "Money received";
  const receiverBody = `You received ${payload.amountFormatted} from ${senderName}`;
  const receiverNotifId = `tx_recv_${payload.transactionId}`;

  await Promise.all([
    writeInAppNotification(payload.senderId, senderNotifId, {
      type: "PAYMENT_SENT",
      title: senderTitle,
      body: senderBody,
      relatedId: payload.transactionId,
    }),
    writeInAppNotification(payload.receiverId, receiverNotifId, {
      type: "MONEY_RECEIVED",
      title: receiverTitle,
      body: receiverBody,
      relatedId: payload.transactionId,
    }),
  ]);

  await Promise.all([
    senderDoc.get("paymentNotificationsEnabled") !== false
      ? sendMulticastPush(payload.senderId, senderTokensSnap.docs, senderTitle, senderBody, {
          type: "PAYMENT_SENT",
          notificationId: senderNotifId,
          transactionId: payload.transactionId,
          title: senderTitle,
          body: senderBody,
          channelId: "connectpay_payments_v2",
        })
      : Promise.resolve(),
    receiverDoc.get("paymentNotificationsEnabled") !== false
      ? sendMulticastPush(payload.receiverId, receiverTokensSnap.docs, receiverTitle, receiverBody, {
          type: "MONEY_RECEIVED",
          notificationId: receiverNotifId,
          transactionId: payload.transactionId,
          title: receiverTitle,
          body: receiverBody,
          channelId: "connectpay_payments_v2",
        })
      : Promise.resolve(),
  ]);
}

export async function dispatchPaymentFailedNotification(
  payload: PaymentFailedPayload
): Promise<void> {
  const db = getFirestore();
  const [senderDoc, receiverDoc, senderTokensSnap] = await Promise.all([
    db.collection("users").doc(payload.senderId).get(),
    db.collection("users").doc(payload.receiverId).get(),
    db.collection("users").doc(payload.senderId).collection("fcmTokens").get(),
  ]);

  const receiverName = (receiverDoc.get("username") as string | undefined) || "ConnectPay User";
  const title = "Payment failed";
  const body = `Transfer of ${payload.amountFormatted} to ${receiverName} failed: ${payload.reason}`;
  const notifId = `tx_fail_${payload.idempotencyDocId}`;

  await writeInAppNotification(payload.senderId, notifId, {
    type: "PAYMENT_FAILED",
    title,
    body,
    relatedId: payload.receiverId,
  });

  if (senderDoc.get("paymentNotificationsEnabled") === false) return;

  await sendMulticastPush(payload.senderId, senderTokensSnap.docs, title, body, {
    type: "PAYMENT_FAILED",
    notificationId: notifId,
    title,
    body,
    channelId: "connectpay_payments_v2",
  });
}

export async function dispatchGroupRequestCreatedNotifications(
  payload: GroupRequestCreatedPayload
): Promise<void> {
  const db = getFirestore();
  const title = "Group payment request";
  const body = `${payload.creatorName} requested ${payload.totalFormatted} in ${payload.groupTitle}: ${payload.description}`;

  await Promise.all(
    payload.participantIds
      .filter((uid) => uid !== payload.creatorId)
      .map(async (uid) => {
        try {
          const [userDoc, tokensSnap] = await Promise.all([
            db.collection("users").doc(uid).get(),
            db.collection("users").doc(uid).collection("fcmTokens").get(),
          ]);
          const notifId = `req_new_${payload.requestId}_${uid}`;
          await writeInAppNotification(uid, notifId, {
            type: "PAYMENT_REQUEST_CREATED",
            title,
            body,
            relatedId: payload.requestId,
          });
          if (userDoc.get("requestNotificationsEnabled") === false) return;
          await sendMulticastPush(uid, tokensSnap.docs, title, body, {
            type: "PAYMENT_REQUEST_CREATED",
            notificationId: notifId,
            requestId: payload.requestId,
            conversationId: payload.conversationId,
            title,
            body,
            channelId: "connectpay_requests_v2",
          });
        } catch (err) {
          logger.error("Failed group payment request notification", {
            requestId: payload.requestId,
            uid,
            error: err instanceof Error ? err.message : String(err),
          });
        }
      })
  );
}

export async function dispatchGroupRequestPaidNotifications(
  payload: GroupRequestPaidPayload
): Promise<void> {
  const db = getFirestore();
  const [creatorDoc, payerDoc, creatorTokensSnap, payerTokensSnap] = await Promise.all([
    db.collection("users").doc(payload.creatorId).get(),
    db.collection("users").doc(payload.payerId).get(),
    db.collection("users").doc(payload.creatorId).collection("fcmTokens").get(),
    db.collection("users").doc(payload.payerId).collection("fcmTokens").get(),
  ]);

  const creatorName = (creatorDoc.get("username") as string | undefined) || "Request creator";

  const creatorNotifId = `req_paid_${payload.requestId}_${payload.transactionId}_creator`;
  const creatorTitle = "Group payment received";
  const creatorBody = `${payload.payerName} paid ${payload.amountFormatted} for ${payload.description}`;

  const payerNotifId = `req_paid_${payload.requestId}_${payload.transactionId}_payer`;
  const payerTitle = "Group payment sent";
  const payerBody = `You paid ${payload.amountFormatted} to ${creatorName} for ${payload.description}`;

  await Promise.all([
    writeInAppNotification(payload.creatorId, creatorNotifId, {
      type: "PAYMENT_REQUEST_PAID",
      title: creatorTitle,
      body: creatorBody,
      relatedId: payload.requestId,
    }),
    writeInAppNotification(payload.payerId, payerNotifId, {
      type: "PAYMENT_SENT",
      title: payerTitle,
      body: payerBody,
      relatedId: payload.transactionId,
    }),
  ]);

  await Promise.all([
    creatorDoc.get("requestNotificationsEnabled") !== false
      ? sendMulticastPush(payload.creatorId, creatorTokensSnap.docs, creatorTitle, creatorBody, {
          type: "PAYMENT_REQUEST_PAID",
          notificationId: creatorNotifId,
          requestId: payload.requestId,
          conversationId: payload.conversationId,
          transactionId: payload.transactionId,
          title: creatorTitle,
          body: creatorBody,
          channelId: "connectpay_requests_v2",
        })
      : Promise.resolve(),
    payerDoc.get("paymentNotificationsEnabled") !== false
      ? sendMulticastPush(payload.payerId, payerTokensSnap.docs, payerTitle, payerBody, {
          type: "PAYMENT_SENT",
          notificationId: payerNotifId,
          requestId: payload.requestId,
          conversationId: payload.conversationId,
          transactionId: payload.transactionId,
          title: payerTitle,
          body: payerBody,
          channelId: "connectpay_payments_v2",
        })
      : Promise.resolve(),
  ]);
}

export async function dispatchGroupRequestExpiredNotifications(
  payload: GroupRequestExpiredPayload
): Promise<void> {
  const db = getFirestore();
  const recipients = Array.from(new Set([payload.creatorId, ...payload.participantIds]));
  const title = "Payment request expired";
  const body = `The group payment request "${payload.description}" has expired after 10 minutes.`;

  await Promise.all(
    recipients.map(async (uid) => {
      try {
        const [userDoc, tokensSnap] = await Promise.all([
          db.collection("users").doc(uid).get(),
          db.collection("users").doc(uid).collection("fcmTokens").get(),
        ]);
        const notifId = `req_exp_${payload.requestId}_${uid}`;
        await writeInAppNotification(uid, notifId, {
          type: "PAYMENT_REQUEST_EXPIRED",
          title,
          body,
          relatedId: payload.requestId,
        });
        if (userDoc.get("requestNotificationsEnabled") === false) return;
        await sendMulticastPush(uid, tokensSnap.docs, title, body, {
          type: "PAYMENT_REQUEST_EXPIRED",
          notificationId: notifId,
          requestId: payload.requestId,
          conversationId: payload.conversationId,
          title,
          body,
          channelId: "connectpay_requests_v2",
        });
      } catch (err) {
        logger.error("Failed group request expiry notification", {
          requestId: payload.requestId,
          uid,
          error: err instanceof Error ? err.message : String(err),
        });
      }
    })
  );
}

export async function dispatchAccountActivityNotification(
  payload: AccountActivityPayload
): Promise<void> {
  const db = getFirestore();
  const [userDoc, tokensSnap] = await Promise.all([
    db.collection("users").doc(payload.uid).get(),
    db.collection("users").doc(payload.uid).collection("fcmTokens").get(),
  ]);

  await writeInAppNotification(payload.uid, payload.activityId, {
    type: "ACCOUNT_ACTIVITY",
    title: payload.title,
    body: payload.body,
    relatedId: payload.uid,
  });

  if (userDoc.get("accountNotificationsEnabled") === false) return;

  await sendMulticastPush(payload.uid, tokensSnap.docs, payload.title, payload.body, {
    type: "ACCOUNT_ACTIVITY",
    notificationId: payload.activityId,
    title: payload.title,
    body: payload.body,
    channelId: "connectpay_account_v2",
  });
}

async function writeInAppNotification(
  uid: string,
  notificationId: string,
  data: { type: string; title: string; body: string; relatedId: string }
): Promise<void> {
  const db = getFirestore();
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
    const code = err && typeof err === "object" ? (err as { code?: unknown }).code : undefined;
    if (code !== 6 && code !== "ALREADY_EXISTS" && code !== "already-exists") {
      throw err;
    }
  }
}

async function sendMulticastPush(
  uid: string,
  tokenDocs: FirebaseFirestore.QueryDocumentSnapshot[],
  title: string,
  body: string,
  data: Record<string, string>
): Promise<{ tokenCount: number; successCount: number; failureCount: number }> {
  const validDocs = tokenDocs.filter((d) => {
    const token = (d.get("token") as string | undefined) || d.id;
    return typeof token === "string" && token.length > 0;
  });
  const tokens = validDocs.map((d) => (d.get("token") as string | undefined) || d.id);

  if (tokens.length === 0) {
    logger.info("No FCM tokens registered for receiver", { uid, type: data.type });
    return { tokenCount: 0, successCount: 0, failureCount: 0 };
  }

  const tag =
    (data.type === "NEW_MESSAGE" || data.type === "GROUP_MESSAGE") && data.conversationId
      ? `chat_${data.conversationId}`.slice(0, 64)
      : data.notificationId;

  const response = await getMessaging().sendEachForMulticast({
    tokens,
    notification: {
      title,
      body,
    },
    data,
    android: {
      priority: "high",
      ttl: 3600 * 1000,
      ...(tag ? { collapseKey: tag } : {}),
      notification: {
        channelId: data.channelId || "connectpay_messages_v2",
        tag,
        sound: "default",
        defaultSound: true,
        defaultVibrateTimings: true,
        priority: "max",
        visibility: "public",
        color: "#0F294A",
      },
    },
  });

  const classified = classifyTokenSendResponses(
    validDocs.map((d) => d.id),
    response.responses
  );

  logger.info("Sent FCM multicast", {
    uid,
    type: data.type,
    tokenCount: tokens.length,
    successCount: response.successCount,
    failureCount: response.failureCount,
    failureCodes: classified.failureCodes,
  });

  await pruneInvalidTokens(uid, validDocs, response.responses);
  return {
    tokenCount: tokens.length,
    successCount: response.successCount,
    failureCount: response.failureCount,
  };
}

export async function pruneInvalidTokens(
  uid: string,
  tokenDocs: FirebaseFirestore.QueryDocumentSnapshot[],
  responses: Array<{ success: boolean; error?: { code?: string } }>
): Promise<void> {
  const invalidRefs: FirebaseFirestore.DocumentReference[] = [];
  responses.forEach((res, idx) => {
    const code = res.error?.code;
    if (
      !res.success &&
      (code === "messaging/registration-token-not-registered" ||
        code === "messaging/invalid-registration-token")
    ) {
      invalidRefs.push(tokenDocs[idx].ref);
    }
  });
  if (invalidRefs.length === 0) return;
  const db = getFirestore();
  const batch = db.batch();
  invalidRefs.forEach((ref) => batch.delete(ref));
  await batch.commit();
  logger.info("Pruned invalid FCM tokens", { uid, count: invalidRefs.length });
}
