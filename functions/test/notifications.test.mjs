import assert from "node:assert/strict";
import test from "node:test";
import {
  CHANNEL_DIRECT_MESSAGES,
  CHANNEL_GROUP_MESSAGES,
  buildHighPriorityDataMulticastMessage,
  buildMessageNotification,
  classifyTokenSendResponses,
  resolveMessageRecipients,
} from "../lib/notificationCore.js";

test("resolveMessageRecipients excludes sender and blocks deleted or invalid conversations", () => {
  assert.deepEqual(
    resolveMessageRecipients({
      conversationExists: true,
      conversationType: "direct",
      participantIds: ["alice", "bob"],
      senderId: "alice",
      storedReceiverId: "bob",
    }),
    ["bob"]
  );

  assert.deepEqual(
    resolveMessageRecipients({
      conversationExists: true,
      conversationType: "group",
      participantIds: ["alice", "bob", "carol", "alice"],
      senderId: "alice",
      storedReceiverId: "",
    }),
    ["bob", "carol"]
  );

  assert.deepEqual(
    resolveMessageRecipients({
      conversationExists: false,
      conversationType: "direct",
      participantIds: [],
      senderId: "alice",
      storedReceiverId: "bob",
    }),
    []
  );

  assert.deepEqual(
    resolveMessageRecipients({
      conversationExists: true,
      conversationType: "direct",
      participantIds: ["bob", "carol"],
      senderId: "alice",
      storedReceiverId: "bob",
    }),
    []
  );

  assert.deepEqual(
    resolveMessageRecipients({
      conversationExists: true,
      conversationType: "direct",
      participantIds: ["alice", "bob"],
      senderId: "alice",
      storedReceiverId: "alice",
    }),
    []
  );
});

test("buildMessageNotification includes sender name title, preview body, and messageId data", () => {
  const direct = buildMessageNotification({
    conversationId: "alice_bob",
    conversationType: "direct",
    messageId: "msg-101",
    senderId: "alice",
    senderName: "Alice",
    receiverId: "bob",
    content: "Hey Bob, payment sent!",
    hasImage: false,
    showPreview: true,
  });

  assert.equal(direct.title, "Alice");
  assert.equal(direct.body, "Hey Bob, payment sent!");
  assert.equal(direct.channelId, CHANNEL_DIRECT_MESSAGES);
  assert.equal(direct.data.type, "NEW_MESSAGE");
  assert.equal(direct.data.conversationId, "alice_bob");
  assert.equal(direct.data.messageId, "msg-101");
  assert.equal(direct.data.senderId, "alice");
  assert.equal(direct.data.channelId, CHANNEL_DIRECT_MESSAGES);

  const groupPrivate = buildMessageNotification({
    conversationId: "grp_99",
    conversationType: "group",
    groupTitle: "Roommates",
    messageId: "msg-102",
    senderId: "alice",
    senderName: "Alice",
    receiverId: "carol",
    content: "Secret dinner code",
    hasImage: false,
    showPreview: false,
  });

  assert.equal(groupPrivate.title, "Alice • Roommates");
  assert.equal(groupPrivate.body, "New message in Roommates");
  assert.equal(groupPrivate.channelId, CHANNEL_GROUP_MESSAGES);
  assert.equal(groupPrivate.data.messageId, "msg-102");
});

test("classifyTokenSendResponses supports multiple devices and flags invalid tokens for cleanup", () => {
  const result = classifyTokenSendResponses(
    ["tokHash1", "tokHash2", "tokHash3"],
    [
      { success: true },
      { success: false, error: { code: "messaging/registration-token-not-registered" } },
      { success: false, error: { code: "messaging/unavailable" } },
    ]
  );

  assert.deepEqual(result.succeededIds, ["tokHash1"]);
  assert.deepEqual(result.invalidTokenIds, ["tokHash2"]);
  assert.deepEqual(result.failureCodes, [
    "messaging/registration-token-not-registered",
    "messaging/unavailable",
  ]);
});

test("buildHighPriorityDataMulticastMessage emits strictly high-priority data payload with title and body", () => {
  const msg = buildHighPriorityDataMulticastMessage({
    tokens: ["tok-1"],
    title: "Alice",
    body: "Sent ₹500.00",
    data: {
      type: "MONEY_RECEIVED",
      notificationId: "tx_recv_1",
      channelId: "connectpay_payments_v2",
    },
    collapseKey: "tx_recv_1",
  });

  assert.equal("notification" in msg, false);
  assert.equal("notification" in msg.android, false);
  assert.equal(msg.android.priority, "high");
  assert.equal(msg.android.collapseKey, "tx_recv_1");
  assert.equal(msg.data.title, "Alice");
  assert.equal(msg.data.body, "Sent ₹500.00");
  assert.equal(msg.data.type, "MONEY_RECEIVED");
});
