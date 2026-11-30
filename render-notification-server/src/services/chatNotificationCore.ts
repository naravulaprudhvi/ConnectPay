import { randomUUID } from "node:crypto";

export const MESSAGE_RETENTION_DAYS = 15;
export const MESSAGE_RETENTION_MS = MESSAGE_RETENTION_DAYS * 24 * 60 * 60 * 1000;
export const DEFAULT_LOCK_TIMEOUT_MS = 90_000;
export const DEFAULT_FCM_TIMEOUT_MS = 25_000;

export const CHANNEL_DIRECT = "connectpay_messages_v2";
export const CHANNEL_GROUP = "connectpay_group_messages_v2";
export const CHANNEL_PAYMENTS = "connectpay_payments_v2";
export const CHANNEL_REQUESTS = "connectpay_requests_v2";
export const CHANNEL_ACCOUNT = "connectpay_account_v2";
export const DEFAULT_CATCHUP_WINDOW_MS = 24 * 60 * 60 * 1000;

const DOC_ID_PATTERN = /^[A-Za-z0-9_-]{1,128}$/;

export class HttpError extends Error {
  constructor(
    public readonly statusCode: number,
    message: string
  ) {
    super(message);
    this.name = "HttpError";
  }
}

export interface ChatNotificationRequestInput {
  conversationId: string;
  messageId: string;
}

export type DeliveryStatus = "processing" | "sent" | "partial" | "failed";

export interface StoredDeliveryRecord {
  status?: DeliveryStatus;
  lockOwnerId?: string;
  lockedAtMillis?: number;
  attempts?: number;
  sentTokenHashes?: string[];
}

export type DeliveryClaimDecision =
  | { action: "claim"; nextAttempts: number; sentTokenHashes: string[]; lockOwnerId: string }
  | { action: "skip_sent" }
  | { action: "skip_in_flight" };

/**
 * Computes message expiration epoch millis (15 days after creation),
 * matching functions/src/utils.ts.
 */
export function computeExpiresAtMillis(sentAtMillis: number): number {
  return sentAtMillis + MESSAGE_RETENTION_MS;
}

/**
 * Accepts only `conversationId` and `messageId` and rejects unexpected or malformed fields.
 */
export function validateChatNotificationInput(rawBody: unknown): ChatNotificationRequestInput {
  if (!rawBody || typeof rawBody !== "object" || Array.isArray(rawBody)) {
    throw new HttpError(400, "Request body must be a JSON object.");
  }

  const record = rawBody as Record<string, unknown>;
  const keys = Object.keys(record);
  const allowedKeys = new Set(["conversationId", "messageId"]);
  if (keys.some((k) => !allowedKeys.has(k))) {
    throw new HttpError(400, "Only conversationId and messageId are accepted.");
  }

  const conversationId = typeof record.conversationId === "string" ? record.conversationId.trim() : "";
  const messageId = typeof record.messageId === "string" ? record.messageId.trim() : "";

  if (!DOC_ID_PATTERN.test(conversationId) || !DOC_ID_PATTERN.test(messageId)) {
    throw new HttpError(400, "Valid conversationId and messageId are required.");
  }

  return { conversationId, messageId };
}

export interface RecipientAuthorizationParams {
  conversationType: "direct" | "group";
  participantIds: string[];
  authenticatedUid: string;
  messageSenderId: string;
  storedReceiverId?: string;
}

/**
 * Verifies conversation membership + message ownership and derives recipients from Firestore state.
 */
export function deriveAuthorizedRecipients(params: RecipientAuthorizationParams): string[] {
  const {
    conversationType,
    participantIds,
    authenticatedUid,
    messageSenderId,
    storedReceiverId = "",
  } = params;

  const uniqueParticipants = Array.from(
    new Set(participantIds.filter((uid) => typeof uid === "string" && uid.length > 0))
  );

  if (!uniqueParticipants.includes(authenticatedUid)) {
    throw new HttpError(403, "Forbidden: caller is not a participant in this conversation.");
  }

  if (!messageSenderId || messageSenderId !== authenticatedUid) {
    throw new HttpError(403, "Forbidden: message sender does not match authenticated user.");
  }

  if (conversationType === "direct" && storedReceiverId) {
    if (storedReceiverId === messageSenderId || !uniqueParticipants.includes(storedReceiverId)) {
      throw new HttpError(400, "Stored receiverId does not match conversation participants.");
    }
    return [storedReceiverId];
  }

  return uniqueParticipants.filter((uid) => uid !== messageSenderId);
}

export interface ChatPayloadBuildInput {
  conversationId: string;
  conversationType: "direct" | "group";
  groupTitle?: string;
  messageId: string;
  senderId: string;
  senderName: string;
  receiverId: string;
  content: string;
  hasImage: boolean;
  showPreview: boolean;
  unreadCount?: number;
}

export interface BuiltChatNotification {
  notificationId: string;
  collapseTag: string;
  type: "NEW_MESSAGE" | "GROUP_MESSAGE";
  channelId: string;
  title: string;
  body: string;
  data: Record<string, string>;
}

/**
 * Builds the exact FCM notification and string-only data map expected by ConnectPayMessagingService.kt.
 */
export function buildChatNotificationPayload(input: ChatPayloadBuildInput): BuiltChatNotification {
  const isGroup = input.conversationType === "group";
  const type = isGroup ? "GROUP_MESSAGE" : "NEW_MESSAGE";
  const channelId = isGroup ? CHANNEL_GROUP : CHANNEL_DIRECT;
  const safeSenderName = input.senderName.trim() || "ConnectPay User";
  const safeGroupTitle = (input.groupTitle || "").trim();
  const title = isGroup && safeGroupTitle ? `${safeSenderName} • ${safeGroupTitle}` : safeSenderName;

  const body = input.hasImage
    ? isGroup
      ? `${safeSenderName} shared a photo in ${safeGroupTitle || "group"}`
      : `${safeSenderName} sent you a photo`
    : input.showPreview && input.content
    ? `${safeSenderName}: ${input.content.slice(0, 80)}`
    : isGroup
    ? `New message in ${safeGroupTitle || "Group chat"} from ${safeSenderName}`
    : `${safeSenderName} sent you a new message`;

  const notificationId = `msg_${input.messageId}_${input.receiverId}`;
  const collapseTag = `chat_${input.conversationId}`.slice(0, 64);
  const safeUnread =
    typeof input.unreadCount === "number" && Number.isFinite(input.unreadCount) && input.unreadCount > 0
      ? Math.round(input.unreadCount)
      : 1;

  return {
    notificationId,
    collapseTag,
    type,
    channelId,
    title,
    body,
    data: {
      type,
      notificationId,
      conversationId: input.conversationId,
      messageId: input.messageId,
      senderId: input.senderId,
      recipientUid: input.receiverId,
      senderName: safeSenderName,
      groupTitle: safeGroupTitle,
      isGroup: String(isGroup),
      unreadCount: String(safeUnread),
      title,
      body,
      channelId,
    },
  };
}

export interface BuiltHighPriorityDataMulticastMessage {
  tokens: string[];
  data: Record<string, string>;
  android: {
    priority: "high";
    ttl: number;
    collapseKey?: string;
  };
}

/**
 * Builds a strict high-priority data-only FCM multicast payload containing custom
 * `title` and `body` fields (no `notification` or `android.notification` blocks)
 * so Android always wakes ConnectPayMessagingService.onMessageReceived while backgrounded.
 */
export function buildHighPriorityDataMulticastMessage(params: {
  tokens: string[];
  title: string;
  body: string;
  data: Record<string, string>;
  collapseKey?: string;
  ttlMillis?: number;
}): BuiltHighPriorityDataMulticastMessage {
  const safeTitle = (params.data.title || params.title || "").trim() || "ConnectPay";
  const safeBody = (params.data.body || params.body || "").trim() || "You have a new update";

  const sanitizedData: Record<string, string> = {};
  for (const [key, value] of Object.entries(params.data)) {
    if (typeof value === "string") {
      sanitizedData[key] = value;
    } else if (value !== undefined && value !== null) {
      sanitizedData[key] = String(value);
    }
  }
  sanitizedData.title = safeTitle;
  sanitizedData.body = safeBody;

  return {
    tokens: params.tokens,
    data: sanitizedData,
    android: {
      priority: "high",
      ttl: params.ttlMillis ?? 3600 * 1000,
      ...(params.collapseKey ? { collapseKey: params.collapseKey } : {}),
    },
  };
}

export interface BuiltPaymentNotification {
  notificationId: string;
  type: "PAYMENT_SENT" | "MONEY_RECEIVED" | "PAYMENT_FAILED" | "PAYMENT_REQUEST_PAID" | "ACCOUNT_ACTIVITY";
  channelId: string;
  title: string;
  body: string;
  relatedId: string;
  data: Record<string, string>;
}

export function formatMinorInr(amountMinor: number): string {
  const safeMinor = Number.isFinite(amountMinor) ? Math.max(0, Math.round(amountMinor)) : 0;
  return `₹${(safeMinor / 100).toFixed(2)}`;
}

export function buildPaymentNotificationPayload(params: {
  transactionId: string;
  kind: "PAYMENT_SENT" | "MONEY_RECEIVED" | "PAYMENT_FAILED" | "PAYMENT_REQUEST_PAID" | "DEMO_CREDIT";
  counterpartyName: string;
  amountMinor: number;
  reason?: string;
  requestId?: string;
  recipientUid?: string;
}): BuiltPaymentNotification {
  const formatted = formatMinorInr(params.amountMinor);
  const safeName = params.counterpartyName.trim() || "ConnectPay User";
  const recipientEntry: Record<string, string> = params.recipientUid
    ? { recipientUid: params.recipientUid }
    : {};

  if (params.kind === "PAYMENT_REQUEST_PAID") {
    const notificationId = `req_paid_${params.requestId || params.transactionId}_${params.transactionId}_creator`;
    const title = "Group payment received";
    const body = `${safeName} paid ${formatted} toward your group payment request`;
    return {
      notificationId,
      type: "PAYMENT_REQUEST_PAID",
      channelId: CHANNEL_REQUESTS,
      title,
      body,
      relatedId: params.requestId || params.transactionId,
      data: {
        type: "PAYMENT_REQUEST_PAID",
        notificationId,
        transactionId: params.transactionId,
        ...recipientEntry,
        ...(params.requestId ? { requestId: params.requestId } : {}),
        title,
        body,
        channelId: CHANNEL_REQUESTS,
      },
    };
  }

  if (params.kind === "MONEY_RECEIVED") {
    const notificationId = `tx_recv_${params.transactionId}`;
    const title = "Money received";
    const body = `You received ${formatted} from ${safeName}`;
    return {
      notificationId,
      type: "MONEY_RECEIVED",
      channelId: CHANNEL_PAYMENTS,
      title,
      body,
      relatedId: params.transactionId,
      data: {
        type: "MONEY_RECEIVED",
        notificationId,
        transactionId: params.transactionId,
        ...recipientEntry,
        title,
        body,
        channelId: CHANNEL_PAYMENTS,
      },
    };
  }

  if (params.kind === "PAYMENT_SENT") {
    const notificationId = `tx_sent_${params.transactionId}`;
    const title = "Money sent";
    const body = `You sent ${formatted} to ${safeName}`;
    return {
      notificationId,
      type: "PAYMENT_SENT",
      channelId: CHANNEL_PAYMENTS,
      title,
      body,
      relatedId: params.transactionId,
      data: {
        type: "PAYMENT_SENT",
        notificationId,
        transactionId: params.transactionId,
        ...recipientEntry,
        title,
        body,
        channelId: CHANNEL_PAYMENTS,
      },
    };
  }

  if (params.kind === "PAYMENT_FAILED") {
    const notificationId = `tx_fail_${params.transactionId}`;
    const title = "Payment failed";
    const body = `Transfer of ${formatted} to ${safeName} failed: ${params.reason || "Transfer unsuccessful"}`;
    return {
      notificationId,
      type: "PAYMENT_FAILED",
      channelId: CHANNEL_PAYMENTS,
      title,
      body,
      relatedId: params.transactionId,
      data: {
        type: "PAYMENT_FAILED",
        notificationId,
        transactionId: params.transactionId,
        ...recipientEntry,
        title,
        body,
        channelId: CHANNEL_PAYMENTS,
      },
    };
  }

  const notificationId = `tx_demo_${params.transactionId}`;
  const title = "Welcome to ConnectPay!";
  const body = `Your demo wallet has been credited with ${formatted}.`;
  return {
    notificationId,
    type: "ACCOUNT_ACTIVITY",
    channelId: CHANNEL_ACCOUNT,
    title,
    body,
    relatedId: params.transactionId,
    data: {
      type: "ACCOUNT_ACTIVITY",
      notificationId,
      transactionId: params.transactionId,
      ...recipientEntry,
      title,
      body,
      channelId: CHANNEL_ACCOUNT,
    },
  };
}

/**
 * Evaluates idempotency claim transitions so simultaneous duplicates are blocked,
 * fully sent notifications are never re-sent, and failed, partial, or stale locks can retry safely.
 * Each granted claim receives a cryptographically random `lockOwnerId` for post-FCM fencing.
 */
export function evaluateDeliveryClaim(
  existing: StoredDeliveryRecord | undefined,
  nowMillis: number,
  lockTimeoutMs: number = DEFAULT_LOCK_TIMEOUT_MS,
  claimId: string = randomUUID()
): DeliveryClaimDecision {
  if (!existing || !existing.status) {
    return { action: "claim", nextAttempts: 1, sentTokenHashes: [], lockOwnerId: claimId };
  }

  const prevAttempts = typeof existing.attempts === "number" && existing.attempts > 0 ? existing.attempts : 1;
  const sentTokenHashes = Array.isArray(existing.sentTokenHashes)
    ? Array.from(new Set(existing.sentTokenHashes.filter((h): h is string => typeof h === "string" && h.length > 0)))
    : [];

  if (existing.status === "sent") {
    return { action: "skip_sent" };
  }

  if (existing.status === "processing") {
    const lockedAt = typeof existing.lockedAtMillis === "number" ? existing.lockedAtMillis : 0;
    if (nowMillis - lockedAt < lockTimeoutMs) {
      return { action: "skip_in_flight" };
    }
    return { action: "claim", nextAttempts: prevAttempts + 1, sentTokenHashes, lockOwnerId: claimId };
  }

  // status === "failed" or "partial"
  return { action: "claim", nextAttempts: prevAttempts + 1, sentTokenHashes, lockOwnerId: claimId };
}

export interface TokenTarget {
  hash: string;
  token: string;
}

export interface FcmBatchClassification {
  succeededHashes: string[];
  permanentlyInvalidHashes: string[];
  transientFailureCodes: string[];
}

const PERMANENT_INVALID_TOKEN_CODES = new Set([
  "messaging/registration-token-not-registered",
  "messaging/invalid-registration-token",
]);

/**
 * Splits per-token FCM multicast results into succeeded hashes, permanently invalid hashes to prune,
 * and transient error codes that must stay eligible for retry.
 */
export function classifyFcmBatchResponses(
  targets: TokenTarget[],
  responses: Array<{ success: boolean; error?: { code?: string } }>
): FcmBatchClassification {
  const succeededHashes: string[] = [];
  const permanentlyInvalidHashes: string[] = [];
  const transientFailureCodes: string[] = [];

  targets.forEach((target, idx) => {
    const res = responses[idx];
    if (res?.success) {
      succeededHashes.push(target.hash);
      return;
    }

    const code = res?.error?.code ? String(res.error.code) : "FCM_SEND_FAILED";
    if (PERMANENT_INVALID_TOKEN_CODES.has(code)) {
      permanentlyInvalidHashes.push(target.hash);
    } else {
      transientFailureCodes.push(code);
    }
  });

  return {
    succeededHashes,
    permanentlyInvalidHashes,
    transientFailureCodes,
  };
}
