export const CHANNEL_DIRECT_MESSAGES = "connectpay_messages_v2";
export const CHANNEL_GROUP_MESSAGES = "connectpay_group_messages_v2";

const PERMANENT_INVALID_TOKEN_CODES = new Set([
  "messaging/registration-token-not-registered",
  "messaging/invalid-registration-token",
]);

export interface ResolveMessageRecipientsInput {
  conversationExists: boolean;
  conversationType: "direct" | "group";
  participantIds: string[];
  senderId: string;
  storedReceiverId?: string;
}

/**
 * Validates conversation membership and derives unique recipient UIDs while
 * blocking self-notifications and cross-user leaks on missing/invalid conversations.
 */
export function resolveMessageRecipients(input: ResolveMessageRecipientsInput): string[] {
  if (!input.conversationExists || !input.senderId) {
    return [];
  }

  const uniqueParticipants = Array.from(
    new Set(input.participantIds.filter((uid) => typeof uid === "string" && uid.length > 0))
  );

  if (!uniqueParticipants.includes(input.senderId)) {
    return [];
  }

  if (input.conversationType === "direct" && input.storedReceiverId) {
    if (
      input.storedReceiverId === input.senderId ||
      !uniqueParticipants.includes(input.storedReceiverId)
    ) {
      return [];
    }
    return [input.storedReceiverId];
  }

  return uniqueParticipants.filter((uid) => uid !== input.senderId);
}

export interface BuildMessageNotificationInput {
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
}

export interface BuiltMessageNotification {
  notificationId: string;
  type: "NEW_MESSAGE" | "GROUP_MESSAGE";
  channelId: string;
  title: string;
  body: string;
  data: Record<string, string>;
}

/**
 * Builds the notification + string data payload expected by Android FCM & ConnectPayMessagingService.
 * Uses sender name as the notification title and message preview (or privacy-safe summary) as body.
 */
export function buildMessageNotification(
  input: BuildMessageNotificationInput
): BuiltMessageNotification {
  const isGroup = input.conversationType === "group";
  const type = isGroup ? "GROUP_MESSAGE" : "NEW_MESSAGE";
  const channelId = isGroup ? CHANNEL_GROUP_MESSAGES : CHANNEL_DIRECT_MESSAGES;
  const safeSenderName = input.senderName.trim() || "ConnectPay User";
  const safeGroupTitle = (input.groupTitle || "").trim();

  const title = isGroup && safeGroupTitle
    ? `${safeSenderName} • ${safeGroupTitle}`
    : safeSenderName;

  const trimmedContent = input.content.trim().slice(0, 120);
  const body = input.hasImage
    ? isGroup && safeGroupTitle
      ? `Shared a photo in ${safeGroupTitle}`
      : "Sent you a photo"
    : input.showPreview && trimmedContent
    ? trimmedContent
    : isGroup && safeGroupTitle
    ? `New message in ${safeGroupTitle}`
    : "Sent you a new message";

  const notificationId = `msg_${input.messageId}_${input.receiverId}`;

  return {
    notificationId,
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
      senderName: safeSenderName,
      groupTitle: safeGroupTitle,
      title,
      body,
      channelId,
    },
  };
}

export function classifyTokenSendResponses(
  tokenIds: string[],
  responses: Array<{ success: boolean; error?: { code?: string } }>
): {
  succeededIds: string[];
  invalidTokenIds: string[];
  failureCodes: string[];
} {
  const succeededIds: string[] = [];
  const invalidTokenIds: string[] = [];
  const failureCodes: string[] = [];

  tokenIds.forEach((id, idx) => {
    const res = responses[idx];
    if (res?.success) {
      succeededIds.push(id);
      return;
    }
    const code = res?.error?.code || "UNKNOWN";
    failureCodes.push(code);
    if (PERMANENT_INVALID_TOKEN_CODES.has(code)) {
      invalidTokenIds.push(id);
    }
  });

  return { succeededIds, invalidTokenIds, failureCodes };
}
