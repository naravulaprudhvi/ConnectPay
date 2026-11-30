import { createHash } from "node:crypto";

export const ONESIGNAL_NOTIFICATIONS_ENDPOINT = "https://api.onesignal.com/notifications";
export const DEFAULT_ONESIGNAL_TIMEOUT_MS = 15_000;

export type ConnectPayNotificationType =
  | "NEW_MESSAGE"
  | "GROUP_MESSAGE"
  | "MONEY_RECEIVED"
  | "PAYMENT_SENT"
  | "PAYMENT_FAILED"
  | "PAYMENT_REQUEST_CREATED"
  | "PAYMENT_REQUEST_PAID"
  | "PAYMENT_REQUEST_EXPIRED"
  | "ACCOUNT_ACTIVITY";

export interface OneSignalEnvConfig {
  configured: boolean;
  appId: string;
  restApiKey: string;
  missingVars: string[];
}

export interface OneSignalEventInput {
  notificationId: string;
  type: ConnectPayNotificationType;
  recipientUid: string;
  title: string;
  message: string;
  relevantUserId?: string;
  relatedId?: string;
  conversationId?: string;
  messageId?: string;
  senderName?: string;
  groupTitle?: string;
  unreadCount?: number;
  requestId?: string;
  transactionId?: string;
  deepLink?: string;
}

export interface OneSignalRestPayload {
  app_id: string;
  target_channel: "push";
  include_aliases: {
    external_id: string[];
  };
  idempotency_key: string;
  headings: { en: string };
  contents: { en: string };
  small_icon: string;
  android_accent_color: string;
  existing_android_channel_id: string;
  android_group?: string;
  priority: number;
  collapse_id?: string;
  data: Record<string, string>;
}

export interface OneSignalApiClassification {
  ok: boolean;
  outcome: "sent" | "unsubscribed" | "transient_error" | "permanent_error";
  oneSignalNotificationId?: string;
  invalidExternalIds: string[];
  retryable: boolean;
  errorMessage?: string;
}

const CHANNEL_BY_TYPE: Record<ConnectPayNotificationType, string> = {
  NEW_MESSAGE: "connectpay_messages_v2",
  GROUP_MESSAGE: "connectpay_group_messages_v2",
  MONEY_RECEIVED: "connectpay_payments_v2",
  PAYMENT_SENT: "connectpay_payments_v2",
  PAYMENT_FAILED: "connectpay_payments_v2",
  PAYMENT_REQUEST_CREATED: "connectpay_requests_v2",
  PAYMENT_REQUEST_PAID: "connectpay_requests_v2",
  PAYMENT_REQUEST_EXPIRED: "connectpay_requests_v2",
  ACCOUNT_ACTIVITY: "connectpay_account_v2",
};

const PREFERENCE_FIELD_BY_TYPE: Record<ConnectPayNotificationType, string> = {
  NEW_MESSAGE: "messageNotificationsEnabled",
  GROUP_MESSAGE: "groupNotificationsEnabled",
  MONEY_RECEIVED: "paymentNotificationsEnabled",
  PAYMENT_SENT: "paymentNotificationsEnabled",
  PAYMENT_FAILED: "paymentNotificationsEnabled",
  PAYMENT_REQUEST_CREATED: "requestNotificationsEnabled",
  PAYMENT_REQUEST_PAID: "requestNotificationsEnabled",
  PAYMENT_REQUEST_EXPIRED: "requestNotificationsEnabled",
  ACCOUNT_ACTIVITY: "accountNotificationsEnabled",
};

export function isValidOneSignalAppId(appId: string | undefined): boolean {
  const trimmed = (appId || "").trim();
  if (!trimmed || /YOUR_|PLACEHOLDER|REPLACE_ME/i.test(trimmed)) return false;
  return /^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$/.test(
    trimmed
  );
}

export function isValidOneSignalRestApiKey(key: string | undefined): boolean {
  const trimmed = (key || "").trim();
  if (!trimmed || /YOUR_|PLACEHOLDER|REPLACE_ME/i.test(trimmed)) return false;
  return trimmed.length >= 16;
}

/**
 * Validates ONESIGNAL_APP_ID and ONESIGNAL_REST_API_KEY from environment variables
 * without ever exposing their values in error strings or logs.
 */
export function resolveOneSignalEnvConfig(
  env: Record<string, string | undefined> = process.env
): OneSignalEnvConfig {
  const appId = (env.ONESIGNAL_APP_ID || "").trim();
  const restApiKey = (env.ONESIGNAL_REST_API_KEY || "").trim();
  const missingVars: string[] = [];

  if (!isValidOneSignalAppId(appId)) {
    missingVars.push("ONESIGNAL_APP_ID");
  }
  if (!isValidOneSignalRestApiKey(restApiKey)) {
    missingVars.push("ONESIGNAL_REST_API_KEY");
  }

  return {
    configured: missingVars.length === 0,
    appId,
    restApiKey,
    missingVars,
  };
}

export function preferenceFieldForNotificationType(type: ConnectPayNotificationType): string {
  return PREFERENCE_FIELD_BY_TYPE[type];
}

export function channelIdForNotificationType(type: ConnectPayNotificationType): string {
  return CHANNEL_BY_TYPE[type];
}

/**
 * Generates a deterministic UUID v4-shaped idempotency key from ConnectPay's
 * notificationId so OneSignal deduplicates retries across its 30-day window.
 */
export function deterministicUuidFromId(notificationId: string): string {
  const hex = createHash("sha256").update(notificationId).digest("hex");
  const p1 = hex.slice(0, 8);
  const p2 = hex.slice(8, 12);
  const p3 = `4${hex.slice(13, 16)}`;
  const variantNibble = ((parseInt(hex.slice(16, 17), 16) & 0x3) | 0x8).toString(16);
  const p4 = `${variantNibble}${hex.slice(17, 20)}`;
  const p5 = hex.slice(20, 32);
  return `${p1}-${p2}-${p3}-${p4}-${p5}`;
}

export function defaultDeepLinkForType(input: {
  type: ConnectPayNotificationType;
  relatedId?: string;
  conversationId?: string;
  requestId?: string;
}): string {
  switch (input.type) {
    case "NEW_MESSAGE":
    case "GROUP_MESSAGE": {
      const cid = (input.conversationId || input.relatedId || "").trim();
      return cid ? `connectpay://chat/${encodeURIComponent(cid)}` : "connectpay://notifications";
    }
    case "PAYMENT_REQUEST_CREATED":
    case "PAYMENT_REQUEST_PAID":
    case "PAYMENT_REQUEST_EXPIRED": {
      const reqId = (input.requestId || input.relatedId || "").trim();
      return reqId
        ? `connectpay://group-request/${encodeURIComponent(reqId)}`
        : "connectpay://notifications";
    }
    case "MONEY_RECEIVED":
    case "PAYMENT_SENT":
    case "PAYMENT_FAILED":
      return "connectpay://transactions";
    case "ACCOUNT_ACTIVITY":
    default:
      return "connectpay://notifications";
  }
}

export function buildOneSignalNotificationRequest(
  appId: string,
  input: OneSignalEventInput
): OneSignalRestPayload {
  if (!isValidOneSignalAppId(appId)) {
    throw new Error("Invalid or unconfigured ONESIGNAL_APP_ID.");
  }
  const recipient = input.recipientUid.trim();
  if (!recipient) {
    throw new Error("Valid recipientUid is required.");
  }

  const safeTitle = input.title.trim().slice(0, 100) || "ConnectPay";
  const safeMessage = input.message.trim().slice(0, 220) || "You have a new update.";
  const deepLink = (input.deepLink || "").trim() || defaultDeepLinkForType(input);
  const relatedId = (
    input.relatedId ||
    input.transactionId ||
    input.requestId ||
    input.conversationId ||
    ""
  ).trim();

  const channelId = channelIdForNotificationType(input.type);
  const data: Record<string, string> = {
    notificationId: input.notificationId,
    type: input.type,
    recipientUid: recipient,
    title: safeTitle,
    body: safeMessage,
    channelId,
    deepLink,
  };
  if (relatedId) data.relatedId = relatedId;
  if (input.relevantUserId) data.relatedUserId = input.relevantUserId;
  if (input.conversationId) data.conversationId = input.conversationId;
  if (input.messageId) data.messageId = input.messageId;
  if (input.senderName) data.senderName = input.senderName;
  if (input.groupTitle) data.groupTitle = input.groupTitle;
  if (typeof input.unreadCount === "number" && input.unreadCount > 0) {
    data.unreadCount = String(Math.round(input.unreadCount));
  }
  if (input.requestId) data.requestId = input.requestId;
  if (input.transactionId) data.transactionId = input.transactionId;

  const isChat = input.type === "NEW_MESSAGE" || input.type === "GROUP_MESSAGE";
  const collapseId =
    isChat && input.conversationId
      ? `chat_${input.conversationId}`.slice(0, 64)
      : input.notificationId.slice(0, 64);

  return {
    app_id: appId.trim(),
    target_channel: "push",
    include_aliases: {
      external_id: [recipient],
    },
    idempotency_key: deterministicUuidFromId(input.notificationId),
    headings: { en: safeTitle },
    contents: { en: safeMessage },
    small_icon: "ic_notification",
    android_accent_color: "FF0F294A",
    existing_android_channel_id: channelId,
    ...(isChat ? { android_group: "connectpay_chats" } : {}),
    priority: 10,
    collapse_id: collapseId,
    data,
  };
}

export function classifyOneSignalApiResponse(
  status: number,
  body: unknown
): OneSignalApiClassification {
  const record = body && typeof body === "object" ? (body as Record<string, unknown>) : {};
  const id = typeof record.id === "string" && record.id.length > 0 ? record.id : undefined;

  const rawErrors = record.errors;
  let invalidExternalIds: string[] = [];
  let errorText = "";

  if (Array.isArray(rawErrors)) {
    errorText = rawErrors.map((e) => String(e)).join("; ");
  } else if (rawErrors && typeof rawErrors === "object") {
    const errObj = rawErrors as Record<string, unknown>;
    const invalidAliases = errObj.invalid_aliases;
    if (invalidAliases && typeof invalidAliases === "object") {
      const ext = (invalidAliases as Record<string, unknown>).external_id;
      if (Array.isArray(ext)) {
        invalidExternalIds = ext.map((x) => String(x));
      }
    }
    errorText = JSON.stringify(errObj);
  }

  if (status >= 200 && status < 300) {
    if (!id && (invalidExternalIds.length > 0 || /not subscribed/i.test(errorText))) {
      return {
        ok: false,
        outcome: "unsubscribed",
        invalidExternalIds,
        retryable: false,
        errorMessage: errorText || "Recipient has no subscribed OneSignal push device.",
      };
    }
    return {
      ok: true,
      outcome: "sent",
      oneSignalNotificationId: id,
      invalidExternalIds,
      retryable: false,
    };
  }

  const retryable = status === 429 || status >= 500;
  return {
    ok: false,
    outcome: retryable ? "transient_error" : "permanent_error",
    invalidExternalIds,
    retryable,
    errorMessage: errorText || `OneSignal API returned HTTP ${status}`,
  };
}

/**
 * Privacy-safe OneSignal message copy for financial events: avoids leaking
 * exact account balances, credentials, or sensitive details on lock screens.
 */
export function buildPrivacySafeOneSignalCopy(params: {
  type: ConnectPayNotificationType;
  title: string;
  body: string;
  counterpartyName?: string;
  groupTitle?: string;
}): { title: string; message: string } {
  const safeName = (params.counterpartyName || "").trim() || "a ConnectPay user";
  switch (params.type) {
    case "MONEY_RECEIVED":
      return {
        title: "Incoming payment",
        message: `You received a payment from ${safeName}. Open ConnectPay to view details.`,
      };
    case "PAYMENT_SENT":
      return {
        title: "Payment successful",
        message: `Your payment to ${safeName} was completed.`,
      };
    case "PAYMENT_FAILED":
      return {
        title: "Payment unsuccessful",
        message: `Your payment to ${safeName} could not be completed. Open ConnectPay for details.`,
      };
    case "PAYMENT_REQUEST_CREATED":
      return {
        title: "New payment request",
        message: `${safeName} created a group payment request${
          params.groupTitle ? ` in ${params.groupTitle}` : ""
        }.`,
      };
    case "PAYMENT_REQUEST_PAID":
      return {
        title: "Payment request contribution",
        message: `${safeName} completed a payment toward your group request.`,
      };
    case "PAYMENT_REQUEST_EXPIRED":
      return {
        title: "Payment request expired",
        message: "A group payment request has expired. Open ConnectPay for details.",
      };
    default:
      return {
        title: params.title,
        message: params.body,
      };
  }
}
