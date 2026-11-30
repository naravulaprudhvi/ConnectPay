import assert from "node:assert/strict";
import http from "node:http";
import test from "node:test";
import { Timestamp } from "firebase-admin/firestore";
import { createApp } from "../dist/index.js";
import { processChatMessageNotification } from "../dist/services/chatNotificationService.js";
import {
  buildOneSignalNotificationRequest,
  buildPrivacySafeOneSignalCopy,
  classifyOneSignalApiResponse,
  deterministicUuidFromId,
  resolveOneSignalEnvConfig,
} from "../dist/services/oneSignalCore.js";
import { sendOneSignalNotification } from "../dist/services/oneSignalService.js";
import {
  processPaymentRequestNotification,
  processTransactionNotification,
} from "../dist/services/paymentNotificationService.js";

const TEST_APP_ID = "11111111-2222-4333-8444-555555555555";
const TEST_REST_KEY = "os_v2_test_secret_rest_api_key_123456";

function createMockDb(initialDocs = {}) {
  const store = new Map(Object.entries(initialDocs));

  function docRef(path) {
    const id = path.split("/").pop();
    return {
      id,
      path,
      collection(sub) {
        return collectionRef(`${path}/${sub}`);
      },
      async get() {
        const val = store.get(path);
        return {
          id,
          ref: docRef(path),
          exists: val !== undefined,
          data: () => (val ? { ...val } : undefined),
          get: (field) => (val ? val[field] : undefined),
        };
      },
      async create(data) {
        if (store.has(path)) {
          const err = new Error("ALREADY_EXISTS");
          err.code = 6;
          throw err;
        }
        store.set(path, { ...data });
      },
      async set(data, opts) {
        const base = opts?.merge ? store.get(path) || {} : {};
        store.set(path, { ...base, ...data });
      },
      async update(data) {
        if (!store.has(path)) throw new Error(`Missing doc: ${path}`);
        store.set(path, { ...store.get(path), ...data });
      },
    };
  }

  function collectionRef(path) {
    return {
      doc: (id) => docRef(`${path}/${id}`),
      async get() {
        const prefix = `${path}/`;
        const docs = [];
        for (const [docPath, val] of store.entries()) {
          if (docPath.startsWith(prefix) && !docPath.slice(prefix.length).includes("/")) {
            docs.push({
              id: docPath.slice(prefix.length),
              ref: docRef(docPath),
              exists: true,
              data: () => ({ ...val }),
              get: (field) => val[field],
            });
          }
        }
        return { docs };
      },
    };
  }

  return {
    store,
    db: {
      collection: (name) => collectionRef(name),
      batch: () => ({ delete() {}, async commit() {} }),
      async runTransaction(fn) {
        const writes = [];
        const tx = {
          get: (ref) => ref.get(),
          set: (ref, data, opts) => writes.push(() => ref.set(data, opts)),
          update: (ref, data) => writes.push(() => ref.update(data)),
        };
        const result = await fn(tx);
        for (const w of writes) await w();
        return result;
      },
    },
  };
}

test("resolveOneSignalEnvConfig validates missing/placeholder env vars securely", () => {
  const empty = resolveOneSignalEnvConfig({});
  assert.equal(empty.configured, false);
  assert.deepEqual(empty.missingVars, ["ONESIGNAL_APP_ID", "ONESIGNAL_REST_API_KEY"]);

  const placeholder = resolveOneSignalEnvConfig({
    ONESIGNAL_APP_ID: "YOUR_ONESIGNAL_APP_ID",
    ONESIGNAL_REST_API_KEY: "REPLACE_ME",
  });
  assert.equal(placeholder.configured, false);
  assert.deepEqual(placeholder.missingVars, ["ONESIGNAL_APP_ID", "ONESIGNAL_REST_API_KEY"]);

  const valid = resolveOneSignalEnvConfig({
    ONESIGNAL_APP_ID: TEST_APP_ID,
    ONESIGNAL_REST_API_KEY: TEST_REST_KEY,
  });
  assert.equal(valid.configured, true);
  assert.deepEqual(valid.missingVars, []);
});

test("buildPrivacySafeOneSignalCopy omits balances and buildOneSignalNotificationRequest sets idempotency_key", () => {
  const incoming = buildPrivacySafeOneSignalCopy({
    type: "MONEY_RECEIVED",
    title: "Money received",
    body: "You received ₹500.00 from Alice",
    counterpartyName: "Alice",
  });
  assert.equal(incoming.title, "Incoming payment");
  assert.equal(incoming.message.includes("500"), false);

  const req = buildOneSignalNotificationRequest(TEST_APP_ID, {
    notificationId: "tx_recv_100",
    type: "MONEY_RECEIVED",
    recipientUid: "bob",
    title: incoming.title,
    message: incoming.message,
    relevantUserId: "alice",
    relatedId: "tx-100",
    transactionId: "tx-100",
  });
  assert.equal(req.app_id, TEST_APP_ID);
  assert.equal(req.target_channel, "push");
  assert.deepEqual(req.include_aliases.external_id, ["bob"]);
  assert.equal(req.idempotency_key, deterministicUuidFromId("tx_recv_100"));
  assert.equal(req.existing_android_channel_id, "connectpay_payments_v2");
  assert.equal(req.data.deepLink, "connectpay://transactions");
});

test("sendOneSignalNotification prevents duplicate sends, honors preferences, and classifies API errors", async () => {
  const { db } = createMockDb({
    "users/bob": { username: "Bob", paymentNotificationsEnabled: true },
    "users/carol": { username: "Carol", paymentNotificationsEnabled: false },
  });

  const sentCalls = [];
  const okFetch = async (url, init) => {
    sentCalls.push({ url, headers: init.headers, body: JSON.parse(init.body) });
    return { status: 200, async json() { return { id: "os-notif-1" }; } };
  };

  const env = { ONESIGNAL_APP_ID: TEST_APP_ID, ONESIGNAL_REST_API_KEY: TEST_REST_KEY };
  const event = {
    notificationId: "tx_recv_dup_1",
    type: "MONEY_RECEIVED",
    recipientUid: "bob",
    title: "Incoming payment",
    message: "You received a payment from Alice.",
    transactionId: "dup_1",
  };

  const first = await sendOneSignalNotification(event, { db, env, fetchImpl: okFetch });
  assert.equal(first.outcome, "sent");
  assert.equal(first.oneSignalNotificationId, "os-notif-1");
  assert.equal(sentCalls.length, 1);
  assert.equal(sentCalls[0].headers.Authorization, `Key ${TEST_REST_KEY}`);

  // Second call for the same notificationId must deduplicate without calling OneSignal again.
  const second = await sendOneSignalNotification(event, { db, env, fetchImpl: okFetch });
  assert.equal(second.outcome, "already_sent");
  assert.equal(sentCalls.length, 1);

  // Disabled preference skips OneSignal API call.
  const disabled = await sendOneSignalNotification(
    { ...event, notificationId: "tx_recv_carol", recipientUid: "carol" },
    { db, env, fetchImpl: okFetch }
  );
  assert.equal(disabled.outcome, "disabled_by_preference");
  assert.equal(sentCalls.length, 1);

  // Unsubscribed recipient and network failure handling.
  const unsubFetch = async () => ({
    status: 200,
    async json() {
      return { id: "", errors: { invalid_aliases: { external_id: ["bob"] } } };
    },
  });
  const unsub = await sendOneSignalNotification(
    { ...event, notificationId: "tx_recv_unsub" },
    { db, env, fetchImpl: unsubFetch }
  );
  assert.equal(unsub.outcome, "unsubscribed");

  const failingFetch = async () => {
    throw new Error("Network unreachable");
  };
  const failed = await sendOneSignalNotification(
    { ...event, notificationId: "tx_recv_fail" },
    { db, env, fetchImpl: failingFetch }
  );
  assert.equal(failed.outcome, "failed");

  const rateLimited = classifyOneSignalApiResponse(429, { errors: ["Too many requests"] });
  assert.equal(rateLimited.retryable, true);
  assert.equal(rateLimited.outcome, "transient_error");
});

test("chat, group payment, and payment request handlers dispatch OneSignal notifications with unreadCount", async () => {
  const { db } = createMockDb({
    "conversations/alice_bob": {
      type: "direct",
      participantIds: ["alice", "bob"],
      unreadCounts: { bob: 5, alice: 0 },
    },
    "conversations/alice_bob/messages/m_os": {
      senderId: "alice",
      receiverId: "bob",
      content: "Hey Bob!",
      sentAt: Timestamp.now(),
    },
    "transactions/tx_grp_1": {
      type: "GROUP_REQUEST_PAYMENT",
      status: "completed",
      requestId: "req_1",
      senderId: "bob",
      receiverId: "alice",
      amountMinor: 25000,
      createdAt: Timestamp.now(),
    },
    "paymentRequests/req_1": {
      status: "ACTIVE",
      creatorId: "alice",
      creatorName: "Alice",
      groupTitle: "Dinner",
      conversationId: "grp_dinner",
      description: "Pizza split",
      participantIds: ["alice", "bob"],
      createdAt: Timestamp.now(),
    },
    "users/alice": { username: "Alice", requestNotificationsEnabled: true },
    "users/bob": { username: "Bob", messageNotificationsEnabled: true, paymentNotificationsEnabled: true, requestNotificationsEnabled: true },
  });

  const sentEvents = [];
  const env = { ONESIGNAL_APP_ID: TEST_APP_ID, ONESIGNAL_REST_API_KEY: TEST_REST_KEY };
  const fetchImpl = async (_url, init) => {
    sentEvents.push(JSON.parse(init.body));
    return { status: 200, async json() { return { id: `os_${sentEvents.length}` }; } };
  };
  const messaging = {
    async sendEachForMulticast(msg) {
      return { successCount: msg.tokens.length, failureCount: 0, responses: [] };
    },
  };

  const chatRes = await processChatMessageNotification(
    { authenticatedUid: "alice", conversationId: "alice_bob", messageId: "m_os" },
    { db, messaging, oneSignalDeps: { env, fetchImpl } }
  );
  assert.deepEqual(chatRes.deliveries, [{ receiverId: "bob", outcome: "sent" }]);

  const txRes = await processTransactionNotification("tx_grp_1", {
    db,
    messaging,
    oneSignalDeps: { env, fetchImpl },
  });
  assert.equal(txRes.deliveries.length, 2);
  assert.deepEqual(
    txRes.deliveries.map((d) => d.outcome),
    ["sent", "sent"]
  );

  const reqRes = await processPaymentRequestNotification("req_1", {
    db,
    messaging,
    oneSignalDeps: { env, fetchImpl },
  });
  assert.equal(reqRes.eventType, "PAYMENT_REQUEST_CREATED");
  assert.deepEqual(reqRes.deliveries, [{ receiverId: "bob", outcome: "sent" }]);

  assert.equal(sentEvents.length, 4);
  assert.deepEqual(
    sentEvents.map((e) => e.data.type),
    ["NEW_MESSAGE", "PAYMENT_SENT", "PAYMENT_REQUEST_PAID", "PAYMENT_REQUEST_CREATED"]
  );
  assert.equal(sentEvents[0].android_group, "connectpay_chats");
  assert.equal(sentEvents[0].data.unreadCount, "5");
  assert.equal(sentEvents[0].data.messageId, "m_os");
  assert.equal(sentEvents[0].data.senderName, "Alice");
});

test("POST /api/notifications/onesignal/test enforces auth, prevents targeting other users, and /health hides secrets", async () => {
  const dispatched = [];
  const app = createApp({
    authMiddleware: (req, res, next) => {
      const uid = req.header("x-test-uid");
      if (!uid) {
        res.status(401).json({ error: "Authentication required." });
        return;
      }
      req.authenticatedUid = uid;
      next();
    },
    getOneSignalConfigured: () => true,
    dispatchOneSignalTest: async (uid) => {
      dispatched.push(uid);
      return { notificationId: `test_${uid}`, recipientUid: uid, outcome: "sent" };
    },
  });

  const server = http.createServer(app);
  await new Promise((resolve) => server.listen(0, "127.0.0.1", resolve));
  try {
    const port = server.address().port;
    const health = await fetch(`http://127.0.0.1:${port}/health`);
    const healthJson = await health.json();
    assert.equal(healthJson.oneSignalConfigured, true);
    assert.equal("oneSignalAppId" in healthJson, false);
    assert.equal("oneSignalRestApiKey" in healthJson, false);

    const url = `http://127.0.0.1:${port}/api/notifications/onesignal/test`;
    const unauth = await fetch(url, { method: "POST" });
    assert.equal(unauth.status, 401);

    const crossUser = await fetch(url, {
      method: "POST",
      headers: { "Content-Type": "application/json", "x-test-uid": "alice" },
      body: JSON.stringify({ recipientUid: "bob" }),
    });
    assert.equal(crossUser.status, 403);

    const selfOk = await fetch(url, {
      method: "POST",
      headers: { "Content-Type": "application/json", "x-test-uid": "alice" },
      body: JSON.stringify({}),
    });
    assert.equal(selfOk.status, 200);
    assert.deepEqual(dispatched, ["alice"]);
  } finally {
    await new Promise((resolve) => server.close(resolve));
  }
});
