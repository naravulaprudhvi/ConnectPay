import { FieldValue, getFirestore } from "firebase-admin/firestore";
import { getMessaging } from "firebase-admin/messaging";
import { logger } from "firebase-functions/v2";

export interface MessagePushPayload {
  conversationId: string;
  messageId: string;
  senderId: string;
  receiverId: string;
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

export async function dispatchNewMessageNotification(payload: MessagePushPayload): Promise<void> {
  const db = getFirestore();
  const [senderDoc, receiverDoc, tokensSnap] = await Promise.all([
    db.collection("users").doc(payload.senderId).get(),
    db.collection("users").doc(payload.receiverId).get(),
    db.collection("users").doc(payload.receiverId).collection("fcmTokens").get(),
  ]);

  const senderName = (senderDoc.get("username") as string | undefined) || "ConnectPay User";
  const allowMessageNotifs = receiverDoc.get("messageNotificationsEnabled") !== false;
  const showPreview = receiverDoc.get("showMessagePreviewInNotifications") === true;

  // Privacy-safe default: never expose private message text unless the receiver opted in.
  const privateBody = payload.hasImage
    ? `${senderName} sent you a photo`
    : showPreview && payload.content
    ? `${senderName}: ${payload.content.slice(0, 80)}`
    : `${senderName} sent you a new message`;

  const notificationId = `msg_${payload.messageId}`;
  await writeInAppNotification(payload.receiverId, notificationId, {
    type: "NEW_MESSAGE",
    title: "New message",
    body: privateBody,
    relatedId: payload.conversationId,
  });

  if (!allowMessageNotifs) return;

  await sendMulticastPush(payload.receiverId, tokensSnap.docs, {
    type: "NEW_MESSAGE",
    notificationId,
    conversationId: payload.conversationId,
    senderId: payload.senderId,
    senderName,
    title: "New message",
    body: privateBody,
    channelId: "messages",
  });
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

  const senderTitle = "Payment sent";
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

  const senderPushAllowed = senderDoc.get("paymentNotificationsEnabled") !== false;
  const receiverPushAllowed = receiverDoc.get("paymentNotificationsEnabled") !== false;

  await Promise.all([
    senderPushAllowed
      ? sendMulticastPush(payload.senderId, senderTokensSnap.docs, {
          type: "PAYMENT_SENT",
          notificationId: senderNotifId,
          transactionId: payload.transactionId,
          title: senderTitle,
          body: senderBody,
          channelId: "payments",
        })
      : Promise.resolve(),
    receiverPushAllowed
      ? sendMulticastPush(payload.receiverId, receiverTokensSnap.docs, {
          type: "MONEY_RECEIVED",
          notificationId: receiverNotifId,
          transactionId: payload.transactionId,
          title: receiverTitle,
          body: receiverBody,
          channelId: "payments",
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

  await sendMulticastPush(payload.senderId, senderTokensSnap.docs, {
    type: "PAYMENT_FAILED",
    notificationId: notifId,
    title,
    body,
    channelId: "payments",
  });
}

async function writeInAppNotification(
  uid: string,
  notificationId: string,
  data: { type: string; title: string; body: string; relatedId: string }
): Promise<void> {
  const db = getFirestore();
  await db
    .collection("users")
    .doc(uid)
    .collection("notifications")
    .doc(notificationId)
    .set(
      {
        type: data.type,
        title: data.title,
        body: data.body,
        relatedId: data.relatedId,
        read: false,
        createdAt: FieldValue.serverTimestamp(),
      },
      { merge: true }
    );
}

async function sendMulticastPush(
  uid: string,
  tokenDocs: FirebaseFirestore.QueryDocumentSnapshot[],
  data: Record<string, string>
): Promise<void> {
  const tokens = tokenDocs
    .map((d) => (d.get("token") as string | undefined) || d.id)
    .filter((t) => typeof t === "string" && t.length > 0);

  if (tokens.length === 0) return;

  const response = await getMessaging().sendEachForMulticast({
    tokens,
    data,
    android: {
      priority: "high",
    },
  });

  await pruneInvalidTokens(uid, tokens, response.responses);
}

export async function pruneInvalidTokens(
  uid: string,
  tokens: string[],
  responses: Array<{ success: boolean; error?: { code?: string } }>
): Promise<void> {
  const db = getFirestore();
  const invalidTokens: string[] = [];
  responses.forEach((res, idx) => {
    const code = res.error?.code;
    if (
      !res.success &&
      (code === "messaging/registration-token-not-registered" ||
        code === "messaging/invalid-registration-token")
    ) {
      invalidTokens.push(tokens[idx]);
    }
  });
  if (invalidTokens.length === 0) return;
  const batch = db.batch();
  invalidTokens.forEach((token) => {
    batch.delete(db.collection("users").doc(uid).collection("fcmTokens").doc(token));
  });
  await batch.commit();
  logger.info("Pruned invalid FCM tokens", { uid, count: invalidTokens.length });
}
