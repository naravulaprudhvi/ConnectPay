import test from "node:test";
import assert from "node:assert/strict";
import { once } from "node:events";
import { FieldValue, Timestamp } from "firebase-admin/firestore";
import { createApp } from "../dist/index.js";
import { createVerifyAuth } from "../dist/middleware/verifyAuth.js";
import {
  PRO_DURATION_MS,
  PRO_PRICE_MINOR,
  computeProActivation,
  resolveEffectiveSubscriptionState,
} from "../dist/services/proSubscriptionCore.js";
import {
  completeProPaymentServer,
  createProPaymentServer,
  getProPaymentDetailsServer,
  getProStatusServer,
} from "../dist/services/proSubscriptionService.js";

function createProTestDb(initialDocs = {}) {
  const store = new Map();
  for (const [p, v] of Object.entries(initialDocs)) {
    store.set(p, { ...v });
  }

  function applyFieldValues(target, updates) {
    const out = { ...target };
    const delSentinel = FieldValue.delete();
    const tsSentinel = FieldValue.serverTimestamp();
    for (const [k, v] of Object.entries(updates)) {
      if (v === delSentinel || v?.constructor?.name === "DeleteTransform") {
        delete out[k];
      } else if (v === tsSentinel || v?.constructor?.name === "ServerTimestampTransform") {
        out[k] = Timestamp.fromMillis(Date.now());
      } else {
        out[k] = v;
      }
    }
    return out;
  }

  function makeSnap(path) {
    const val = store.get(path);
    const id = path.split("/").pop();
    return {
      id,
      ref: docRef(path),
      exists: val !== undefined,
      data: () => (val ? { ...val } : undefined),
      get: (field) => (val ? val[field] : undefined),
    };
  }

  function docRef(path) {
    return {
      id: path.split("/").pop(),
      path,
      collection(sub) {
        return {
          async get() {
            return { docs: [] };
          },
          doc(subId) {
            return docRef(`${path}/${sub}/${subId}`);
          },
        };
      },
      async get() {
        return makeSnap(path);
      },
      async set(data, options) {
        if (options?.merge && store.has(path)) {
          store.set(path, applyFieldValues(store.get(path), data));
        } else {
          store.set(path, applyFieldValues({}, data));
        }
      },
      async update(updates) {
        const cur = store.get(path) ?? {};
        store.set(path, applyFieldValues(cur, updates));
      },
    };
  }

  const db = {
    collection(name) {
      return {
        doc(id) {
          return docRef(`${name}/${id}`);
        },
      };
    },
    async runTransaction(fn) {
      const staged = [];
      const tx = {
        async get(ref) {
          return makeSnap(ref.path);
        },
        set(ref, data, options) {
          staged.push(() => {
            if (options?.merge && store.has(ref.path)) {
              store.set(ref.path, applyFieldValues(store.get(ref.path), data));
            } else {
              store.set(ref.path, applyFieldValues({}, data));
            }
          });
        },
        update(ref, updates) {
          staged.push(() => {
            const cur = store.get(ref.path) ?? {};
            store.set(ref.path, applyFieldValues(cur, updates));
          });
        },
      };
      const result = await fn(tx);
      staged.forEach((op) => op());
      return result;
    },
  };

  return { store, db };
}

test("computeProActivation and resolveEffectiveSubscriptionState handle new, active renewal, and expired Pro", () => {
  const base = 1_760_000_000_000;

  // 1. Free user -> New purchase activates for 30 days
  const fresh = computeProActivation(undefined, base);
  assert.equal(fresh.isRenewal, false);
  assert.equal(fresh.startedAtMillis, base);
  assert.equal(fresh.expiresAtMillis, base + PRO_DURATION_MS);

  // 2. Active Pro with 12 days remaining -> Renewal adds 30 days onto existing expiry (42 days left)
  const tenDaysIn = base + 18 * 24 * 60 * 60 * 1000;
  const renewed = computeProActivation(
    {
      subscriptionPlan: "CONNECTPAY_PRO",
      subscriptionStatus: "ACTIVE",
      subscriptionStartedAtMillis: base,
      subscriptionExpiresAtMillis: base + PRO_DURATION_MS,
      lastPaymentId: "pro_first",
    },
    tenDaysIn
  );
  assert.equal(renewed.isRenewal, true);
  assert.equal(renewed.startedAtMillis, base);
  assert.equal(renewed.expiresAtMillis, base + 2 * PRO_DURATION_MS);

  // 3. Expired Pro resolves back to EXPIRED / Free access
  const afterExpiry = base + PRO_DURATION_MS + 1000;
  const expired = resolveEffectiveSubscriptionState(
    {
      subscriptionPlan: "CONNECTPAY_PRO",
      subscriptionStatus: "ACTIVE",
      subscriptionStartedAtMillis: base,
      subscriptionExpiresAtMillis: base + PRO_DURATION_MS,
      lastPaymentId: "pro_first",
    },
    afterExpiry
  );
  assert.equal(expired.status, "EXPIRED");
  assert.equal(expired.isProActive, false);
  assert.equal(expired.plan, "FREE");
  assert.equal(expired.lastPaymentId, "pro_first");
});

test("ConnectPay Pro end-to-end HTTP lifecycle: create QR -> hosted webpage -> complete -> duplicate guard -> renewal -> expiry", async () => {
  let clock = 1_760_000_000_000;
  const { store, db } = createProTestDb({
    "users/alice": { username: "Alice", email: "alice@example.com" },
    "users/bob": { username: "Bob", email: "bob@example.com" },
  });

  const authMiddleware = createVerifyAuth(async (token) => {
    if (token === "token-alice") return { uid: "alice" };
    if (token === "token-bob") return { uid: "bob" };
    throw new Error("auth/invalid");
  });

  const deps = { db, now: () => clock, skipNotifications: true };
  const app = createApp({
    authMiddleware,
    createProPayment: (params) => createProPaymentServer(params, deps),
    getProPaymentDetails: (paymentId) => getProPaymentDetailsServer(paymentId, deps),
    completeProPayment: (params) => completeProPaymentServer(params, deps),
    getProStatus: (uid) => getProStatusServer(uid, deps),
  });

  const server = app.listen(0);
  await once(server, "listening");
  const port = server.address().port;
  const baseUrl = `http://127.0.0.1:${port}`;

  try {
    // 1. Unauthenticated /api/pro/create-payment and /api/pro/status fail with 401
    const unauthCreate = await fetch(`${baseUrl}/api/pro/create-payment`, { method: "POST" });
    assert.equal(unauthCreate.status, 401);

    // 2. Initial status for Alice is FREE
    const initialStatusRes = await fetch(`${baseUrl}/api/pro/status`, {
      headers: { Authorization: "Bearer token-alice" },
    });
    assert.equal(initialStatusRes.status, 200);
    const initialStatus = await initialStatusRes.json();
    assert.equal(initialStatus.status, "FREE");
    assert.equal(initialStatus.isProActive, false);

    // 3. Create ₹1 demo payment request -> returns paymentId + hosted webpage URL
    const createRes = await fetch(`${baseUrl}/api/pro/create-payment`, {
      method: "POST",
      headers: { Authorization: "Bearer token-alice", "Content-Type": "application/json" },
      body: "{}",
    });
    assert.equal(createRes.status, 200);
    const created = await createRes.json();
    assert.equal(created.amountMinor, PRO_PRICE_MINOR);
    assert.equal(created.durationDays, 30);
    assert.equal(created.status, "PENDING");
    assert.ok(created.paymentUrl.endsWith(`/pro/pay/${created.paymentId}`));
    assert.equal(store.get(`proPayments/${created.paymentId}`).status, "PENDING");

    // 4. Google Lens opens hosted webpage GET /pro/pay/:paymentId
    const pageRes = await fetch(`${baseUrl}/pro/pay/${created.paymentId}`);
    assert.equal(pageRes.status, 200);
    const html = await pageRes.text();
    assert.ok(html.includes("ConnectPay Pro"));
    assert.ok(html.includes("DEMO PAYMENT"));
    assert.ok(html.includes("Complete Demo Payment"));
    assert.ok(html.includes("This is a simulated demo payment. No real money is transferred."));

    // 5. User submits Complete Demo Payment -> activates Pro for 30 days & stores transaction
    const formBody = new URLSearchParams({
      paymentId: created.paymentId,
      responseMode: "html",
    });
    const completeHtmlRes = await fetch(`${baseUrl}/api/pro/complete-payment`, {
      method: "POST",
      headers: { "Content-Type": "application/x-www-form-urlencoded" },
      body: formBody.toString(),
    });
    assert.equal(completeHtmlRes.status, 200);
    const completedHtml = await completeHtmlRes.text();
    assert.ok(completedHtml.includes("Payment Successful!"));

    const firstExpiry = clock + PRO_DURATION_MS;
    const aliceUser = store.get("users/alice");
    assert.equal(aliceUser.subscriptionPlan, "CONNECTPAY_PRO");
    assert.equal(aliceUser.subscriptionStatus, "ACTIVE");
    assert.equal(aliceUser.subscriptionExpiresAt.toMillis(), firstExpiry);
    assert.equal(aliceUser.lastPaymentId, created.paymentId);
    const txDoc = store.get(`transactions/pro_tx_${created.paymentId}`);
    assert.equal(txDoc.type, "PRO_SUBSCRIPTION");
    assert.equal(txDoc.amountMinor, 100);
    assert.equal(txDoc.isTestTransaction, true);

    // 6. Duplicate completion for SAME paymentId is blocked and NEVER extends expiry twice
    const dupRes = await fetch(`${baseUrl}/api/pro/complete-payment`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ paymentId: created.paymentId }),
    });
    assert.equal(dupRes.status, 409);
    const dupJson = await dupRes.json();
    assert.equal(dupJson.alreadyCompleted, true);
    assert.equal(store.get("users/alice").subscriptionExpiresAt.toMillis(), firstExpiry);

    // 7. Reinstall / Login persistence: GET /api/pro/status returns active Pro + remaining days
    clock += 10 * 24 * 60 * 60 * 1000; // 10 days later
    const statusMid = await (
      await fetch(`${baseUrl}/api/pro/status`, {
        headers: { Authorization: "Bearer token-alice" },
      })
    ).json();
    assert.equal(statusMid.status, "ACTIVE");
    assert.equal(statusMid.isProActive, true);
    assert.equal(statusMid.remainingDays, 20);

    // 8. Active Pro renewal adds 30 days onto existing expiry (does NOT lose remaining 20 days)
    const renewCreate = await (
      await fetch(`${baseUrl}/api/pro/create-payment`, {
        method: "POST",
        headers: { Authorization: "Bearer token-alice", "Content-Type": "application/json" },
        body: "{}",
      })
    ).json();
    const renewComplete = await fetch(`${baseUrl}/api/pro/complete-payment`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ paymentId: renewCreate.paymentId }),
    });
    assert.equal(renewComplete.status, 200);
    const renewJson = await renewComplete.json();
    assert.equal(renewJson.isRenewal, true);
    assert.equal(renewJson.subscriptionExpiresAtMillis, firstExpiry + PRO_DURATION_MS);

    // 9. Expired QR payment request is rejected (410)
    const expCreate = await (
      await fetch(`${baseUrl}/api/pro/create-payment`, {
        method: "POST",
        headers: { Authorization: "Bearer token-bob", "Content-Type": "application/json" },
        body: "{}",
      })
    ).json();
    clock += 20 * 60 * 1000; // 20 minutes > 15 minute QR validity
    const expComplete = await fetch(`${baseUrl}/api/pro/complete-payment`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ paymentId: expCreate.paymentId }),
    });
    assert.equal(expComplete.status, 410);
    assert.equal(store.get("users/bob").subscriptionStatus, undefined);

    // 10. Expired subscription automatically downgrades Alice to Free while preserving payment record
    clock = firstExpiry + PRO_DURATION_MS + 5_000;
    const expiredStatus = await (
      await fetch(`${baseUrl}/api/pro/status`, {
        headers: { Authorization: "Bearer token-alice" },
      })
    ).json();
    assert.equal(expiredStatus.status, "EXPIRED");
    assert.equal(expiredStatus.isProActive, false);
    assert.equal(expiredStatus.plan, "FREE");
    assert.equal(store.get("users/alice").subscriptionStatus, "EXPIRED");
    assert.ok(store.get(`transactions/pro_tx_${created.paymentId}`));
  } finally {
    server.close();
  }
});
