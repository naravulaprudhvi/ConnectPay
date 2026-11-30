import test from "node:test";
import assert from "node:assert/strict";
import http from "node:http";
import { FieldValue, Timestamp } from "firebase-admin/firestore";
import {
  CHANNEL_DIRECT,
  CHANNEL_GROUP,
  DEFAULT_LOCK_TIMEOUT_MS,
  HttpError,
  buildChatNotificationPayload,
  buildHighPriorityDataMulticastMessage,
  buildPaymentNotificationPayload,
  classifyFcmBatchResponses,
  computeExpiresAtMillis,
  deriveAuthorizedRecipients,
  evaluateDeliveryClaim,
  validateChatNotificationInput,
} from "../dist/services/chatNotificationCore.js";
import {
  processChatMessageNotification,
  sendDebugPushToUid,
} from "../dist/services/chatNotificationService.js";
import { processTransactionNotification } from "../dist/services/paymentNotificationService.js";
import { startFirestorePushListeners } from "../dist/services/firestoreListeners.js";
import { createApp } from "../dist/index.js";

function createDeferred() {
  let resolve;
  let reject;
  const promise = new Promise((res, rej) => {
    resolve = res;
    reject = rej;
  });
  return { promise, resolve, reject };
}

function cloneFirestoreValue(val) {
  if (val instanceof Timestamp || val === null || typeof val !== "object") {
    return val;
  }
  if (Array.isArray(val)) {
    return val.map(cloneFirestoreValue);
  }
  const out = {};
  for (const [k, v] of Object.entries(val)) {
    out[k] = cloneFirestoreValue(v);
  }
  return out;
}

/**
 * In-memory Firestore mock supporting optimistic transaction version checks + retries,
 * async yields during tx.get() to exercise real competing claims, arrayUnion, delete(), and serverTimestamp.
 */
function createMockFirebase(initialDocs = {}, options = {}) {
  const store = new Map();
  const versions = new Map();

  for (const [path, value] of Object.entries(initialDocs)) {
    store.set(path, cloneFirestoreValue(value));
    versions.set(path, 1);
  }

  function applyFieldValueUpdates(target, updates) {
    const out = { ...target };
    const sentinelDelete = FieldValue.delete();
    const sentinelTimestamp = FieldValue.serverTimestamp();

    for (const [k, v] of Object.entries(updates)) {
      if (v === sentinelDelete || (v && typeof v === "object" && v.constructor?.name === "DeleteTransform")) {
        delete out[k];
      } else if (v === sentinelTimestamp || (v && v.constructor?.name === "ServerTimestampTransform")) {
        out[k] = Timestamp.fromMillis(Date.now());
      } else if (v && typeof v === "object" && Array.isArray(v.elements)) {
        const existing = Array.isArray(out[k]) ? out[k] : [];
        out[k] = Array.from(new Set([...existing, ...v.elements]));
      } else {
        out[k] = v;
      }
    }
    return out;
  }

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
          data: () => (val ? cloneFirestoreValue(val) : undefined),
          get: (field) => (val ? val[field] : undefined),
        };
      },
      async create(data) {
        if (options.failCreatePaths?.has(path)) {
          const err = new Error("Simulated notification create failure");
          err.code = "UNAVAILABLE";
          throw err;
        }
        if (store.has(path)) {
          const err = new Error("ALREADY_EXISTS");
          err.code = 6;
          throw err;
        }
        store.set(path, applyFieldValueUpdates({}, data));
        versions.set(path, (versions.get(path) || 0) + 1);
      },
      async set(data, opts) {
        const base = opts?.merge ? store.get(path) || {} : {};
        store.set(path, applyFieldValueUpdates(base, data));
        versions.set(path, (versions.get(path) || 0) + 1);
      },
      async update(data) {
        if (options.failMessageExpiresAtUpdate && path.includes("/messages/") && "expiresAt" in data) {
          throw new Error("Simulated expiresAt update failure");
        }
        if (!store.has(path)) {
          throw new Error(`Missing doc: ${path}`);
        }
        store.set(path, applyFieldValueUpdates(store.get(path), data));
        versions.set(path, (versions.get(path) || 0) + 1);
      },
    };
  }

  function collectionRef(path, queryOpts = {}) {
    function listRawDocs() {
      const prefix = `${path}/`;
      const docs = [];
      for (const [docPath, val] of store.entries()) {
        if (docPath.startsWith(prefix) && !docPath.slice(prefix.length).includes("/")) {
          const id = docPath.slice(prefix.length);
          docs.push({
            id,
            ref: docRef(docPath),
            exists: true,
            data: () => cloneFirestoreValue(val),
            get: (field) => val[field],
          });
        }
      }
      return docs;
    }

    function applyQuery(docs) {
      let filtered = docs;
      if (queryOpts.filterField) {
        const threshold =
          queryOpts.filterValue && typeof queryOpts.filterValue.toMillis === "function"
            ? queryOpts.filterValue.toMillis()
            : queryOpts.filterValue;
        filtered = filtered.filter((d) => {
          const raw = d.get(queryOpts.filterField);
          const val = raw && typeof raw.toMillis === "function" ? raw.toMillis() : raw;
          if (queryOpts.filterOp === ">=") return typeof val === "number" && val >= threshold;
          return val === threshold;
        });
      }
      if (queryOpts.orderField) {
        filtered = [...filtered].sort((a, b) => {
          const av = a.get(queryOpts.orderField);
          const bv = b.get(queryOpts.orderField);
          const am = av && typeof av.toMillis === "function" ? av.toMillis() : Number(av || 0);
          const bm = bv && typeof bv.toMillis === "function" ? bv.toMillis() : Number(bv || 0);
          return queryOpts.orderDir === "desc" ? bm - am : am - bm;
        });
      }
      if (typeof queryOpts.limitCount === "number") {
        filtered = filtered.slice(0, queryOpts.limitCount);
      }
      return filtered;
    }

    return {
      doc(id) {
        return docRef(`${path}/${id}`);
      },
      where(field, op, value) {
        return collectionRef(path, { ...queryOpts, filterField: field, filterOp: op, filterValue: value });
      },
      orderBy(field, dir = "asc") {
        return collectionRef(path, { ...queryOpts, orderField: field, orderDir: dir });
      },
      limit(count) {
        return collectionRef(path, { ...queryOpts, limitCount: count });
      },
      onSnapshot(onNext) {
        const docs = applyQuery(listRawDocs());
        queueMicrotask(() => {
          onNext({
            docChanges: () => docs.map((d) => ({ type: "added", doc: d })),
          });
        });
        return () => {};
      },
      async get() {
        return { docs: applyQuery(listRawDocs()) };
      },
    };
  }

  let transactionRetries = 0;

  const db = {
    collection: (name) => collectionRef(name),
    batch() {
      const ops = [];
      return {
        delete(ref) {
          ops.push(() => {
            store.delete(ref.path);
            versions.set(ref.path, (versions.get(ref.path) || 0) + 1);
          });
        },
        async commit() {
          ops.forEach((op) => op());
        },
      };
    },
    async runTransaction(fn) {
      for (let attempt = 0; attempt < 8; attempt++) {
        const readVersions = new Map();
        const stagedWrites = [];

        const tx = {
          async get(ref) {
            const ver = versions.get(ref.path) || 0;
            if (!readVersions.has(ref.path)) {
              readVersions.set(ref.path, ver);
            }
            const snap = await docRef(ref.path).get();
            if (options.onTxGetAfterRead) {
              await options.onTxGetAfterRead(ref.path, attempt);
            }
            return snap;
          },
          set(ref, data, opts) {
            stagedWrites.push({ kind: "set", path: ref.path, data, opts });
          },
          update(ref, data) {
            stagedWrites.push({ kind: "update", path: ref.path, data });
          },
        };

        const result = await fn(tx);

        let conflict = false;
        for (const [path, seenVer] of readVersions.entries()) {
          if ((versions.get(path) || 0) !== seenVer) {
            conflict = true;
            break;
          }
        }

        if (conflict) {
          transactionRetries += 1;
          continue;
        }

        for (const write of stagedWrites) {
          if (write.kind === "set") {
            const base = write.opts?.merge ? store.get(write.path) || {} : {};
            store.set(write.path, applyFieldValueUpdates(base, write.data));
          } else {
            const current = store.get(write.path);
            if (!current) throw new Error(`Missing doc in tx.update: ${write.path}`);
            store.set(write.path, applyFieldValueUpdates(current, write.data));
          }
          versions.set(write.path, (versions.get(write.path) || 0) + 1);
        }

        return result;
      }
      throw new Error("Transaction aborted after max retries");
    },
    getTransactionRetries: () => transactionRetries,
  };

  return { store, db };
}

test("default lock timeout is 90 seconds and validateChatNotificationInput rejects extra fields", () => {
  assert.equal(DEFAULT_LOCK_TIMEOUT_MS, 90_000);
  const parsed = validateChatNotificationInput({
    conversationId: "uidA_uidB",
    messageId: "msg123",
  });
  assert.deepEqual(parsed, { conversationId: "uidA_uidB", messageId: "msg123" });

  assert.throws(
    () =>
      validateChatNotificationInput({
        conversationId: "uidA_uidB",
        messageId: "msg123",
        receiverId: "spoofed",
      }),
    (err) => err instanceof HttpError && err.statusCode === 400
  );
});

test("deriveAuthorizedRecipients enforces membership and message ownership", () => {
  assert.deepEqual(
    deriveAuthorizedRecipients({
      conversationType: "direct",
      participantIds: ["alice", "bob"],
      authenticatedUid: "alice",
      messageSenderId: "alice",
      storedReceiverId: "bob",
    }),
    ["bob"]
  );

  assert.throws(
    () =>
      deriveAuthorizedRecipients({
        conversationType: "direct",
        participantIds: ["bob", "carol"],
        authenticatedUid: "alice",
        messageSenderId: "alice",
      }),
    (err) => err instanceof HttpError && err.statusCode === 403
  );
});

test("buildChatNotificationPayload builds privacy-safe direct and group FCM payloads", () => {
  const directHidden = buildChatNotificationPayload({
    conversationId: "alice_bob",
    conversationType: "direct",
    messageId: "m1",
    senderId: "alice",
    senderName: "Alice",
    receiverId: "bob",
    content: "Secret OTP 9999",
    hasImage: false,
    showPreview: false,
  });

  assert.equal(directHidden.type, "NEW_MESSAGE");
  assert.equal(directHidden.channelId, CHANNEL_DIRECT);
  assert.equal(directHidden.notificationId, "msg_m1_bob");
  assert.equal(directHidden.title, "Alice");
  assert.equal(directHidden.body, "Alice sent you a new message");
  assert.equal(directHidden.data.messageId, "m1");

  const groupPhoto = buildChatNotificationPayload({
    conversationId: "grp_123",
    conversationType: "group",
    groupTitle: "Trip Split",
    messageId: "m2",
    senderId: "alice",
    senderName: "Alice",
    receiverId: "carol",
    content: "Sent a photo",
    hasImage: true,
    showPreview: false,
  });

  assert.equal(groupPhoto.type, "GROUP_MESSAGE");
  assert.equal(groupPhoto.channelId, CHANNEL_GROUP);
  assert.equal(groupPhoto.title, "Alice • Trip Split");
  assert.equal(groupPhoto.data.messageId, "m2");
});

test("A) two simultaneous competing requests claim only one active worker and send FCM once", async () => {
  let firstReadCount = 0;
  const bothReadGate = createDeferred();
  const { store, db } = createMockFirebase(
    {
      "conversations/alice_bob": { type: "direct", participantIds: ["alice", "bob"] },
      "conversations/alice_bob/messages/m_race": {
        senderId: "alice",
        receiverId: "bob",
        content: "Concurrent hello",
        sentAt: Timestamp.fromMillis(1_700_000_000_000),
      },
      "users/alice": { username: "Alice" },
      "users/bob": { username: "Bob" },
      "users/bob/fcmTokens/hash_dev1": { token: "tok-dev1" },
    },
    {
      // Barrier forces both workers to read version=0 simultaneously so one hits a real transaction conflict.
      async onTxGetAfterRead(path, attempt) {
        if (path === "notificationDeliveries/msg_m_race_bob" && attempt === 0) {
          firstReadCount += 1;
          if (firstReadCount === 2) {
            bothReadGate.resolve();
          }
          await bothReadGate.promise;
        }
      },
    }
  );

  const fcmGate = createDeferred();
  let fcmSendCount = 0;

  const messaging = {
    async sendEachForMulticast() {
      fcmSendCount += 1;
      await fcmGate.promise;
      return {
        successCount: 1,
        failureCount: 0,
        responses: [{ success: true }],
      };
    },
  };

  const p1 = processChatMessageNotification(
    { authenticatedUid: "alice", conversationId: "alice_bob", messageId: "m_race" },
    { db, messaging, lockTimeoutMs: 90_000 }
  );
  const p2 = processChatMessageNotification(
    { authenticatedUid: "alice", conversationId: "alice_bob", messageId: "m_race" },
    { db, messaging, lockTimeoutMs: 90_000 }
  );

  // Allow both competing claims to contend before releasing FCM.
  await new Promise((r) => setTimeout(r, 40));
  assert.equal(fcmSendCount, 1);
  fcmGate.resolve();

  const [res1, res2] = await Promise.all([p1, p2]);
  const outcomes = [res1.deliveries[0].outcome, res2.deliveries[0].outcome].sort();
  assert.deepEqual(outcomes, ["in_flight", "sent"]);
  assert.ok(db.getTransactionRetries() >= 1);

  const delivery = store.get("notificationDeliveries/msg_m_race_bob");
  assert.equal(delivery.status, "sent");
  assert.equal(delivery.lockOwnerId, undefined);
  assert.deepEqual(delivery.sentTokenHashes, ["hash_dev1"]);
});

test("B) stale worker losing lockOwnerId cannot overwrite newer worker's sent status", async () => {
  let currentClock = 1_700_000_000_000;
  const { store, db } = createMockFirebase({
    "conversations/alice_bob": { type: "direct", participantIds: ["alice", "bob"] },
    "conversations/alice_bob/messages/m_stale": {
      senderId: "alice",
      receiverId: "bob",
      content: "Stale lock test",
      sentAt: Timestamp.fromMillis(1_700_000_000_000),
    },
    "users/alice": { username: "Alice" },
    "users/bob": { username: "Bob" },
    "users/bob/fcmTokens/hash_dev1": { token: "tok-dev1" },
  });

  const workerAGate = createDeferred();
  let callIndex = 0;
  const messaging = {
    async sendEachForMulticast() {
      callIndex += 1;
      if (callIndex === 1) {
        // Worker A hangs, then fails after Worker B already reclaimed and completed.
        await workerAGate.promise;
        return {
          successCount: 0,
          failureCount: 1,
          responses: [{ success: false, error: { code: "messaging/internal-error" } }],
        };
      }
      // Worker B succeeds cleanly.
      return {
        successCount: 1,
        failureCount: 0,
        responses: [{ success: true }],
      };
    },
  };

  // Start Worker A and wait until it enters FCM call with lockOwnerId.
  const workerAPromise = processChatMessageNotification(
    { authenticatedUid: "alice", conversationId: "alice_bob", messageId: "m_stale" },
    { db, messaging, now: () => currentClock, lockTimeoutMs: 5_000, fcmTimeoutMs: 4_000 }
  );
  await new Promise((r) => setTimeout(r, 15));

  const lockAfterA = store.get("notificationDeliveries/msg_m_stale_bob");
  assert.equal(lockAfterA.status, "processing");
  assert.ok(typeof lockAfterA.lockOwnerId === "string" && lockAfterA.lockOwnerId.length > 0);

  // Advance clock past 5s lock timeout so Worker B reclaims ownership cleanly.
  currentClock += 6_000;
  const workerBResult = await processChatMessageNotification(
    { authenticatedUid: "alice", conversationId: "alice_bob", messageId: "m_stale" },
    { db, messaging, now: () => currentClock, lockTimeoutMs: 5_000, fcmTimeoutMs: 4_000 }
  );
  assert.deepEqual(workerBResult.deliveries, [{ receiverId: "bob", outcome: "sent" }]);
  assert.equal(store.get("notificationDeliveries/msg_m_stale_bob").status, "sent");

  // Wake stale Worker A with its FCM failure; Worker A MUST NOT overwrite Worker B's `sent` status.
  workerAGate.resolve();
  const workerAResult = await workerAPromise;
  assert.deepEqual(workerAResult.deliveries, [{ receiverId: "bob", outcome: "already_sent" }]);

  const finalDelivery = store.get("notificationDeliveries/msg_m_stale_bob");
  assert.equal(finalDelivery.status, "sent");
  assert.equal(finalDelivery.lastErrorCode, undefined);
  assert.equal(finalDelivery.lockOwnerId, undefined);
  assert.deepEqual(finalDelivery.sentTokenHashes, ["hash_dev1"]);
});

test("C) partial FCM failure retries only failed device and FCM timeout bounds worker wait", async () => {
  const { store, db } = createMockFirebase({
    "conversations/alice_bob": { type: "direct", participantIds: ["alice", "bob"] },
    "conversations/alice_bob/messages/m_partial": {
      senderId: "alice",
      receiverId: "bob",
      content: "Partial test",
      sentAt: Timestamp.fromMillis(1_700_000_000_000),
    },
    "conversations/alice_bob/messages/m_timeout": {
      senderId: "alice",
      receiverId: "bob",
      content: "Timeout test",
      sentAt: Timestamp.fromMillis(1_700_000_000_000),
    },
    "users/alice": { username: "Alice" },
    "users/bob": { username: "Bob" },
    "users/bob/fcmTokens/hash_devA": { token: "tok-devA" },
    "users/bob/fcmTokens/hash_devB": { token: "tok-devB" },
  });

  const sentBatches = [];
  let attempt = 0;
  const messaging = {
    async sendEachForMulticast(msg) {
      attempt += 1;
      sentBatches.push(msg.tokens);
      if (attempt === 1) {
        return {
          successCount: 1,
          failureCount: 1,
          responses: [
            { success: true },
            { success: false, error: { code: "messaging/server-unavailable" } },
          ],
        };
      }
      return {
        successCount: 1,
        failureCount: 0,
        responses: [{ success: true }],
      };
    },
  };

  const first = await processChatMessageNotification(
    { authenticatedUid: "alice", conversationId: "alice_bob", messageId: "m_partial" },
    { db, messaging }
  );
  assert.deepEqual(first.deliveries, [{ receiverId: "bob", outcome: "partial_failure" }]);
  assert.equal(store.get("notificationDeliveries/msg_m_partial_bob").status, "partial");
  assert.equal(store.get("notificationDeliveries/msg_m_partial_bob").lockOwnerId, undefined);

  const retry = await processChatMessageNotification(
    { authenticatedUid: "alice", conversationId: "alice_bob", messageId: "m_partial" },
    { db, messaging }
  );
  assert.deepEqual(retry.deliveries, [{ receiverId: "bob", outcome: "sent" }]);
  assert.deepEqual(sentBatches, [["tok-devA", "tok-devB"], ["tok-devB"]]);
  assert.deepEqual(store.get("notificationDeliveries/msg_m_partial_bob").sentTokenHashes, [
    "hash_devA",
    "hash_devB",
  ]);

  // Bounded FCM timeout test: hanging SDK promise times out safely and releases lock.
  const hangingMessaging = {
    sendEachForMulticast: () => new Promise(() => {}),
  };
  const timedOut = await processChatMessageNotification(
    { authenticatedUid: "alice", conversationId: "alice_bob", messageId: "m_timeout" },
    { db, messaging: hangingMessaging, lockTimeoutMs: 100, fcmTimeoutMs: 20 }
  );
  assert.deepEqual(timedOut.deliveries, [{ receiverId: "bob", outcome: "failed" }]);
  assert.equal(store.get("notificationDeliveries/msg_m_timeout_bob").lastErrorCode, "FCM_TIMEOUT");
  assert.equal(store.get("notificationDeliveries/msg_m_timeout_bob").lockOwnerId, undefined);
});

test("D) group recipient delivery failure is isolated, retry recovers, and no in-app notification docs are created for chat messages", async () => {
  const { store, db } = createMockFirebase({
    "conversations/grp_1": {
      type: "group",
      title: "Team Trip",
      participantIds: ["alice", "bob", "carol"],
    },
    "conversations/grp_1/messages/mgrp": {
      senderId: "alice",
      receiverId: "",
      content: "Group hello",
      sentAt: Timestamp.fromMillis(1_700_000_000_000),
    },
    "users/alice": { username: "Alice" },
    "users/bob": { username: "Bob" },
    "users/carol": { username: "Carol" },
    "users/bob/fcmTokens/hash_bob": { token: "tok-bob" },
    "users/carol/fcmTokens/hash_carol": { token: "tok-carol" },
  });

  let bobShouldFailOnce = true;
  const sentToTokens = [];
  const messaging = {
    async sendEachForMulticast(msg) {
      return {
        successCount: msg.tokens.filter((t) => !(t === "tok-bob" && bobShouldFailOnce)).length,
        failureCount: msg.tokens.filter((t) => t === "tok-bob" && bobShouldFailOnce).length,
        responses: msg.tokens.map((t) => {
          if (t === "tok-bob" && bobShouldFailOnce) {
            return { success: false, error: { code: "messaging/server-unavailable" } };
          }
          sentToTokens.push(t);
          return { success: true };
        }),
      };
    },
  };

  const first = await processChatMessageNotification(
    { authenticatedUid: "alice", conversationId: "grp_1", messageId: "mgrp" },
    { db, messaging }
  );
  assert.deepEqual(first.deliveries, [
    { receiverId: "bob", outcome: "failed" },
    { receiverId: "carol", outcome: "sent" },
  ]);
  assert.deepEqual(sentToTokens, ["tok-carol"]);

  // Clear Bob's transient delivery failure and retry: only Bob sends, Carol is already_sent.
  bobShouldFailOnce = false;
  const retry = await processChatMessageNotification(
    { authenticatedUid: "alice", conversationId: "grp_1", messageId: "mgrp" },
    { db, messaging }
  );
  assert.deepEqual(retry.deliveries, [
    { receiverId: "bob", outcome: "sent" },
    { receiverId: "carol", outcome: "already_sent" },
  ]);
  assert.deepEqual(sentToTokens, ["tok-carol", "tok-bob"]);
  assert.equal(store.has("users/bob/notifications/msg_mgrp_bob"), false);
  assert.equal(store.has("users/carol/notifications/msg_mgrp_carol"), false);
});

test("invalid tokens are pruned and failed expiresAt update reports false", async () => {
  const { store, db } = createMockFirebase(
    {
      "conversations/alice_bob": { type: "direct", participantIds: ["alice", "bob"] },
      "conversations/alice_bob/messages/m3": {
        senderId: "alice",
        receiverId: "bob",
        content: "Prune test",
        sentAt: Timestamp.fromMillis(1_700_000_000_000),
      },
      "users/alice": { username: "Alice" },
      "users/bob": { username: "Bob" },
      "users/bob/fcmTokens/hash_good": { token: "tok-good" },
      "users/bob/fcmTokens/hash_dead": { token: "tok-dead" },
    },
    { failMessageExpiresAtUpdate: true }
  );

  const messaging = {
    async sendEachForMulticast() {
      return {
        successCount: 1,
        failureCount: 1,
        responses: [
          { success: true },
          { success: false, error: { code: "messaging/registration-token-not-registered" } },
        ],
      };
    },
  };

  const result = await processChatMessageNotification(
    { authenticatedUid: "alice", conversationId: "alice_bob", messageId: "m3" },
    { db, messaging }
  );

  assert.equal(result.expiresAtStamped, false);
  assert.deepEqual(result.deliveries, [{ receiverId: "bob", outcome: "sent" }]);
  assert.equal(store.has("users/bob/fcmTokens/hash_dead"), false);
  assert.equal(store.has("users/bob/fcmTokens/hash_good"), true);
});

test("HTTP 503 on failures, HTTP 200 on no_tokens/disabled, and UID-based rate limiting", async () => {
  let mode = "failed";
  const app = createApp({
    authMiddleware: (req, _res, next) => {
      req.authenticatedUid = req.header("x-test-uid") || "userA";
      next();
    },
    dispatchNotification: async ({ conversationId, messageId }) => {
      if (mode === "failed") {
        return {
          conversationId,
          messageId,
          expiresAtStamped: true,
          deliveries: [{ receiverId: "bob", outcome: "failed" }],
        };
      }
      if (mode === "disabled_and_no_tokens") {
        return {
          conversationId,
          messageId,
          expiresAtStamped: true,
          deliveries: [
            { receiverId: "bob", outcome: "disabled_by_preference" },
            { receiverId: "carol", outcome: "no_tokens" },
          ],
        };
      }
      return {
        conversationId,
        messageId,
        expiresAtStamped: true,
        deliveries: [{ receiverId: "bob", outcome: "sent" }],
      };
    },
    rateLimitMax: 2,
  });

  const server = http.createServer(app);
  await new Promise((resolve) => server.listen(0, "127.0.0.1", resolve));

  try {
    const port = server.address().port;
    const healthRes = await fetch(`http://127.0.0.1:${port}/health`);
    assert.equal(healthRes.status, 200);
    const healthBody = await healthRes.json();
    assert.equal(healthBody.ok, true);
    assert.equal(healthBody.projectId, "connectpay-78ce0");
    assert.equal(typeof healthBody.firebaseAdminReady, "boolean");

    const baseUrl = `http://127.0.0.1:${port}/api/notifications/chat-message`;

    mode = "failed";
    const r503 = await fetch(baseUrl, {
      method: "POST",
      headers: { "Content-Type": "application/json", "x-test-uid": "userA" },
      body: JSON.stringify({ conversationId: "c1", messageId: "m1" }),
    });
    assert.equal(r503.status, 503);

    mode = "disabled_and_no_tokens";
    const r200 = await fetch(baseUrl, {
      method: "POST",
      headers: { "Content-Type": "application/json", "x-test-uid": "userA" },
      body: JSON.stringify({ conversationId: "c1", messageId: "m2" }),
    });
    assert.equal(r200.status, 200);

    mode = "sent";
    const r429UserA = await fetch(baseUrl, {
      method: "POST",
      headers: { "Content-Type": "application/json", "x-test-uid": "userA" },
      body: JSON.stringify({ conversationId: "c1", messageId: "m3" }),
    });
    assert.equal(r429UserA.status, 429);

    const r200UserB = await fetch(baseUrl, {
      method: "POST",
      headers: { "Content-Type": "application/json", "x-test-uid": "userB" },
      body: JSON.stringify({ conversationId: "c1", messageId: "m4" }),
    });
    assert.equal(r200UserB.status, 200);
  } finally {
    await new Promise((resolve) => server.close(resolve));
  }
});

test("evaluateDeliveryClaim transitions and computeExpiresAtMillis parity", () => {
  const now = 1_700_000_000_000;
  const claim = evaluateDeliveryClaim(undefined, now, 90_000, "fixed-uuid");
  assert.deepEqual(claim, {
    action: "claim",
    nextAttempts: 1,
    sentTokenHashes: [],
    lockOwnerId: "fixed-uuid",
  });
  assert.equal(computeExpiresAtMillis(now), now + 15 * 24 * 60 * 60 * 1000);

  const classified = classifyFcmBatchResponses(
    [{ hash: "h1", token: "t1" }],
    [{ success: false, error: { code: "messaging/invalid-registration-token" } }]
  );
  assert.deepEqual(classified.permanentlyInvalidHashes, ["h1"]);
});

test("chat collapseTag and payment notification payloads match Android expectations", () => {
  const chat = buildChatNotificationPayload({
    conversationId: "alice_bob",
    conversationType: "direct",
    messageId: "m55",
    senderId: "alice",
    senderName: "Alice",
    receiverId: "bob",
    content: "Ping",
    hasImage: false,
    showPreview: true,
  });
  assert.equal(chat.collapseTag, "chat_alice_bob");

  const received = buildPaymentNotificationPayload({
    transactionId: "tx-1",
    kind: "MONEY_RECEIVED",
    counterpartyName: "Alice",
    amountMinor: 25050,
  });
  assert.equal(received.type, "MONEY_RECEIVED");
  assert.equal(received.channelId, "connectpay_payments_v2");
  assert.equal(received.body, "You received ₹250.50 from Alice");
  assert.equal(received.data.transactionId, "tx-1");

  const failed = buildPaymentNotificationPayload({
    transactionId: "tx-2",
    kind: "PAYMENT_FAILED",
    counterpartyName: "Bob",
    amountMinor: 10000,
    reason: "Insufficient balance",
  });
  assert.equal(failed.type, "PAYMENT_FAILED");
  assert.ok(failed.body.includes("₹100.00"));
});

test("processTransactionNotification notifies sender & receiver, skips pushSentAt, and prunes bad tokens", async () => {
  const { store, db } = createMockFirebase({
    "transactions/tx100": {
      type: "P2P_TRANSFER",
      status: "completed",
      senderId: "alice",
      receiverId: "bob",
      amountMinor: 50000,
      createdAt: Timestamp.fromMillis(Date.now()),
    },
    "users/alice": { username: "Alice", paymentNotificationsEnabled: true },
    "users/bob": { username: "Bob", paymentNotificationsEnabled: true },
    "users/alice/fcmTokens/h_alice": { token: "tok-alice" },
    "users/bob/fcmTokens/h_bob_good": { token: "tok-bob-good" },
    "users/bob/fcmTokens/h_bob_dead": { token: "tok-bob-dead" },
  });

  const sentBatches = [];
  const messaging = {
    async sendEachForMulticast(msg) {
      assert.equal("notification" in msg, false);
      assert.equal("notification" in msg.android, false);
      assert.equal(msg.android.priority, "high");
      assert.ok(typeof msg.data.title === "string" && msg.data.title.length > 0);
      assert.ok(typeof msg.data.body === "string" && msg.data.body.length > 0);
      sentBatches.push({ tokens: msg.tokens, type: msg.data.type, channelId: msg.data.channelId });
      if (msg.tokens.includes("tok-bob-dead")) {
        return {
          successCount: 1,
          failureCount: 1,
          responses: [
            { success: true },
            { success: false, error: { code: "messaging/registration-token-not-registered" } },
          ],
        };
      }
      return { successCount: 1, failureCount: 0, responses: [{ success: true }] };
    },
  };

  const first = await processTransactionNotification("tx100", { db, messaging });
  assert.equal(first.pushSentStamped, true);
  assert.equal(first.deliveries.length, 2);
  assert.equal(store.has("users/bob/fcmTokens/h_bob_dead"), false);
  assert.ok(store.get("transactions/tx100").pushSentAt instanceof Timestamp);

  // Calling again skips because pushSentAt is already stamped.
  const second = await processTransactionNotification("tx100", { db, messaging });
  assert.equal(second.deliveries.length, 0);
  assert.equal(sentBatches.length, 2);
});

test("Firestore listener + startup catch-up delivers unsent messages & transactions without sender app HTTP", async () => {
  const recentTs = Timestamp.fromMillis(Date.now() - 1000);
  const { store, db } = createMockFirebase({
    "conversations/alice_bob": {
      type: "direct",
      participantIds: ["alice", "bob"],
      updatedAt: recentTs,
    },
    "conversations/alice_bob/messages/msg_unsent": {
      senderId: "alice",
      receiverId: "bob",
      content: "Offline-synced message",
      sentAt: recentTs,
    },
    "conversations/alice_bob/messages/msg_already": {
      senderId: "alice",
      receiverId: "bob",
      content: "Already notified",
      sentAt: Timestamp.fromMillis(Date.now() - 5000),
      pushSentAt: Timestamp.fromMillis(Date.now() - 4000),
    },
    "transactions/tx_unsent": {
      type: "DEMO_CREDIT",
      status: "SUCCESS",
      senderId: "SYSTEM_DEMO",
      receiverId: "bob",
      amountMinor: 500000,
      createdAt: recentTs,
    },
    "users/alice": { username: "Alice" },
    "users/bob": { username: "Bob", messageNotificationsEnabled: true, accountNotificationsEnabled: true },
    "users/bob/fcmTokens/h_bob": { token: "tok-bob" },
  });

  const pushedIds = [];
  const messaging = {
    async sendEachForMulticast(msg) {
      pushedIds.push(msg.data.notificationId);
      return { successCount: 1, failureCount: 0, responses: [{ success: true }] };
    },
  };

  const controller = startFirestorePushListeners({ db, messaging });
  try {
    await new Promise((r) => setTimeout(r, 40));
    assert.ok(pushedIds.includes("msg_msg_unsent_bob"));
    assert.ok(pushedIds.includes("tx_demo_tx_unsent"));
    assert.equal(pushedIds.includes("msg_msg_already_bob"), false);
    assert.ok(store.get("conversations/alice_bob/messages/msg_unsent").pushSentAt instanceof Timestamp);
    assert.ok(store.get("transactions/tx_unsent").pushSentAt instanceof Timestamp);
  } finally {
    controller.stop();
  }
});

test("POST /debug/push is disabled in production by default, enforces ADMIN_DEBUG_SECRET, and returns per-token results", async () => {
  const { store, db } = createMockFirebase({
    "users/bob/fcmTokens/h_good": { token: "raw-secret-fcm-token-1" },
    "users/bob/fcmTokens/h_bad": { token: "raw-secret-fcm-token-2" },
  });

  const messaging = {
    async sendEachForMulticast() {
      return {
        successCount: 1,
        failureCount: 1,
        responses: [
          { success: true },
          { success: false, error: { code: "messaging/invalid-registration-token" } },
        ],
      };
    },
  };

  // Production default: disabled -> 404
  const prodApp = createApp({
    nodeEnv: "production",
    adminDebugSecret: "top-secret-123",
    sendDebugPush: (p) => sendDebugPushToUid(p, { db, messaging }),
  });
  const prodServer = http.createServer(prodApp);
  await new Promise((resolve) => prodServer.listen(0, "127.0.0.1", resolve));
  try {
    const resProd = await fetch(`http://127.0.0.1:${prodServer.address().port}/debug/push`, {
      method: "POST",
      headers: { "Content-Type": "application/json", "x-admin-debug-secret": "top-secret-123" },
      body: JSON.stringify({ uid: "bob" }),
    });
    assert.equal(resProd.status, 404);
  } finally {
    await new Promise((resolve) => prodServer.close(resolve));
  }

  // Enabled in non-production with valid ADMIN_DEBUG_SECRET
  const devApp = createApp({
    nodeEnv: "development",
    adminDebugSecret: "top-secret-123",
    sendDebugPush: (p) => sendDebugPushToUid(p, { db, messaging }),
  });
  const devServer = http.createServer(devApp);
  await new Promise((resolve) => devServer.listen(0, "127.0.0.1", resolve));
  try {
    const baseUrl = `http://127.0.0.1:${devServer.address().port}/debug/push`;

    const resUnauth = await fetch(baseUrl, {
      method: "POST",
      headers: { "Content-Type": "application/json", "x-admin-debug-secret": "wrong" },
      body: JSON.stringify({ uid: "bob" }),
    });
    assert.equal(resUnauth.status, 401);

    const resOk = await fetch(baseUrl, {
      method: "POST",
      headers: { "Content-Type": "application/json", "x-admin-debug-secret": "top-secret-123" },
      body: JSON.stringify({ uid: "bob", title: "Ping", body: "Check" }),
    });
    assert.equal(resOk.status, 200);
    const body = await resOk.json();
    assert.equal(body.tokenCount, 2);
    assert.deepEqual(body.results, [
      { tokenHash: "h_good", success: true },
      { tokenHash: "h_bad", success: false, errorCode: "messaging/invalid-registration-token" },
    ]);
    // Raw FCM tokens must never appear in API responses.
    assert.equal(JSON.stringify(body).includes("raw-secret-fcm-token"), false);
    assert.equal(store.has("users/bob/fcmTokens/h_bad"), false);
  } finally {
    await new Promise((resolve) => devServer.close(resolve));
  }
});

test("buildHighPriorityDataMulticastMessage and chat/debug dispatchers omit notification blocks and enforce high priority", async () => {
  const built = buildHighPriorityDataMulticastMessage({
    tokens: ["tok-1"],
    title: "Custom Title",
    body: "Custom Body",
    data: { type: "NEW_MESSAGE", notificationId: "n1" },
    collapseKey: "chat_c1",
  });
  assert.equal("notification" in built, false);
  assert.equal("notification" in built.android, false);
  assert.equal(built.android.priority, "high");
  assert.equal(built.android.collapseKey, "chat_c1");
  assert.equal(built.data.title, "Custom Title");
  assert.equal(built.data.body, "Custom Body");

  const { db } = createMockFirebase({
    "conversations/alice_bob": { type: "direct", participantIds: ["alice", "bob"] },
    "conversations/alice_bob/messages/m_data": {
      senderId: "alice",
      receiverId: "bob",
      content: "Data-only background message",
      sentAt: Timestamp.fromMillis(1_700_000_000_000),
    },
    "users/alice": { username: "Alice" },
    "users/bob": { username: "Bob", showMessagePreviewInNotifications: true },
    "users/bob/fcmTokens/h_bob": { token: "tok-bob" },
  });

  const capturedPayloads = [];
  const messaging = {
    async sendEachForMulticast(msg) {
      capturedPayloads.push(msg);
      return { successCount: msg.tokens.length, failureCount: 0, responses: msg.tokens.map(() => ({ success: true })) };
    },
  };

  await processChatMessageNotification(
    { authenticatedUid: "alice", conversationId: "alice_bob", messageId: "m_data" },
    { db, messaging }
  );
  await sendDebugPushToUid({ uid: "bob", title: "Ping", body: "Wake test" }, { db, messaging });

  assert.equal(capturedPayloads.length, 2);
  for (const payload of capturedPayloads) {
    assert.equal("notification" in payload, false);
    assert.equal("notification" in payload.android, false);
    assert.equal(payload.android.priority, "high");
    assert.ok(typeof payload.data.title === "string" && payload.data.title.length > 0);
    assert.ok(typeof payload.data.body === "string" && payload.data.body.length > 0);
  }
  assert.equal(capturedPayloads[0].data.title, "Alice");
  assert.equal(capturedPayloads[0].data.body, "Alice: Data-only background message");
  assert.equal(capturedPayloads[1].data.title, "Ping");
  assert.equal(capturedPayloads[1].data.body, "Wake test");
});

test("processChatMessageNotification skips deletedForEveryone messages without dispatching pushes", async () => {
  const { db } = createMockFirebase({
    "conversations/alice_bob": { type: "direct", participantIds: ["alice", "bob"] },
    "conversations/alice_bob/messages/m_deleted": {
      senderId: "alice",
      receiverId: "bob",
      content: "This message was deleted",
      deletedForEveryone: true,
      sentAt: Timestamp.fromMillis(1_700_000_000_000),
    },
    "users/alice": { username: "Alice" },
    "users/bob": { username: "Bob" },
    "users/bob/fcmTokens/h_bob": { token: "tok-bob" },
  });

  let sendCount = 0;
  const messaging = {
    async sendEachForMulticast() {
      sendCount += 1;
      return { successCount: 0, failureCount: 0, responses: [] };
    },
  };

  const result = await processChatMessageNotification(
    { authenticatedUid: "alice", conversationId: "alice_bob", messageId: "m_deleted" },
    { db, messaging }
  );
  assert.deepEqual(result.deliveries, []);
  assert.equal(result.expiresAtStamped, false);
  assert.equal(sendCount, 0);
});

test("startFirestorePushListeners auto-provisions ₹10,000 demo wallet idempotently for newly created users", async () => {
  const recentTs = Timestamp.fromMillis(Date.now() - 10_000);
  const { store, db } = createMockFirebase({
    "users/new_user_1": { username: "NewUser1", createdAt: recentTs },
  });
  const messaging = {
    async sendEachForMulticast() {
      return { successCount: 0, failureCount: 0, responses: [] };
    },
  };

  let ensureCalls = 0;
  const controller = startFirestorePushListeners({
    db,
    messaging,
    ensureUserWallet: async (uid) => {
      ensureCalls += 1;
      store.set(`wallets/${uid}`, {
        userId: uid,
        balanceMinor: 1_000_000,
        currencyCode: "INR",
        initialDemoCredited: true,
        demoMode: true,
      });
    },
  });

  try {
    await new Promise((r) => setTimeout(r, 40));
    assert.equal(ensureCalls, 1);
    assert.equal(store.get("wallets/new_user_1").balanceMinor, 1_000_000);

    // Subsequent catch-up must see wallet exists and skip redundant provisioning.
    await controller.runCatchUp();
    assert.equal(ensureCalls, 1);
  } finally {
    controller.stop();
  }
});
