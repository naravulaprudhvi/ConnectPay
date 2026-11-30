import test from "node:test";
import assert from "node:assert/strict";
import { once } from "node:events";
import { FieldValue, Timestamp } from "firebase-admin/firestore";
import { createApp } from "../dist/index.js";
import { createVerifyAuth } from "../dist/middleware/verifyAuth.js";
import { ensureWalletServer, executeWalletTransferServer } from "../dist/services/walletService.js";
import {
  cancelGroupCollectionServer,
  contributeToGroupCollectionServer,
  createGroupCollectionServer,
  getGroupCollectionDetailsServer,
} from "../dist/services/groupCollectionService.js";
import {
  getPublicProfilesBatchServer,
  lookupUserByExactIdentifierServer,
} from "../dist/services/userLookupService.js";

process.env.QR_SIGNING_SECRET = "audit-test-qr-signing-secret-0123456789abcdef";

function createWalletTestDb(initialDocs = {}) {
  const store = new Map();
  let autoId = 1;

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
        return colRef(`${path}/${sub}`);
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

  function queryChain(basePath, filters = [], limitCount = null) {
    return {
      where(field, op, value) {
        return queryChain(basePath, [...filters, { field, op, value }], limitCount);
      },
      limit(n) {
        return queryChain(basePath, filters, n);
      },
      async get() {
        let matched = [];
        for (const [k, v] of store.entries()) {
          if (!k.startsWith(`${basePath}/`)) continue;
          const rel = k.slice(basePath.length + 1);
          if (rel.includes("/")) continue;
          const ok = filters.every((f) => f.op === "==" && v[f.field] === f.value);
          if (ok) matched.push(makeSnap(k));
        }
        if (typeof limitCount === "number") {
          matched = matched.slice(0, limitCount);
        }
        return {
          empty: matched.length === 0,
          docs: matched,
        };
      },
    };
  }

  function colRef(basePath) {
    return {
      doc(id) {
        const docId = id ?? `col_${String(autoId++).padStart(8, "0")}`;
        return docRef(`${basePath}/${docId}`);
      },
      where(field, op, value) {
        return queryChain(basePath, [{ field, op, value }], null);
      },
    };
  }

  const db = {
    collection(name) {
      return colRef(name);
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

test("initial ₹10,000 demo wallet credit occurs strictly once per eligible account", async () => {
  const { store, db } = createWalletTestDb({
    "users/alice": { username: "Alice" },
  });
  const eligibleCreation = Date.parse("2026-11-30T00:00:00.000Z");

  const first = await ensureWalletServer("alice", {
    db,
    getUserCreationMillis: async () => eligibleCreation,
  });
  assert.equal(first.credited, true);
  assert.equal(first.balanceMinor, 1_000_000);
  assert.equal(store.get("wallets/alice").balanceMinor, 1_000_000);
  assert.equal(store.get("transactions/demo_credit_alice").description, "Demo Wallet Credit");
  assert.equal(store.get("transactions/demo_credit_alice").isTestTransaction, true);

  // Subsequent login/reinstall call must NOT credit ₹10,000 again.
  const second = await ensureWalletServer("alice", {
    db,
    getUserCreationMillis: async () => eligibleCreation,
  });
  assert.equal(second.credited, false);
  assert.equal(store.get("wallets/alice").balanceMinor, 1_000_000);
});

test("User A sends ₹500 to User B atomically, rejects insufficient funds, and deduplicates retries", async () => {
  const { store, db } = createWalletTestDb({
    "users/alice": { username: "Alice" },
    "users/bob": { username: "Bob" },
    "wallets/alice": { userId: "alice", balanceMinor: 1_000_000, currencyCode: "INR", demoMode: true },
    "wallets/bob": { userId: "bob", balanceMinor: 1_000_000, currencyCode: "INR", demoMode: true },
  });

  // ₹500 = 50,000 paise
  const transfer1 = await executeWalletTransferServer(
    {
      senderId: "alice",
      receiverId: "bob",
      amountMinor: 50_000,
      idempotencyKey: "idem-transfer-500-01",
      description: "Dinner split",
    },
    { db }
  );
  assert.equal(transfer1.duplicate, false);
  assert.equal(store.get("wallets/alice").balanceMinor, 950_000);
  assert.equal(store.get("wallets/bob").balanceMinor, 1_050_000);

  // Duplicate retry returns same transactionId and does NOT debit again
  const retry = await executeWalletTransferServer(
    {
      senderId: "alice",
      receiverId: "bob",
      amountMinor: 50_000,
      idempotencyKey: "idem-transfer-500-01",
      description: "Dinner split",
    },
    { db }
  );
  assert.equal(retry.duplicate, true);
  assert.equal(retry.transactionId, transfer1.transactionId);
  assert.equal(store.get("wallets/alice").balanceMinor, 950_000);
  assert.equal(store.get("wallets/bob").balanceMinor, 1_050_000);

  // Insufficient balance fails cleanly without altering balances
  await assert.rejects(
    () =>
      executeWalletTransferServer(
        {
          senderId: "alice",
          receiverId: "bob",
          amountMinor: 2_000_000,
          idempotencyKey: "idem-transfer-fail-02",
        },
        { db }
      ),
    /Insufficient wallet balance/
  );
  assert.equal(store.get("wallets/alice").balanceMinor, 950_000);
  assert.equal(store.get("wallets/bob").balanceMinor, 1_050_000);
});

test("Group collection ₹5,000 target accepts multiple accounts via signed QR, prevents duplicates, and blocks cancelled/expired", async () => {
  const now = 1_750_000_000_000;
  let clock = now;
  const { store, db } = createWalletTestDb({
    "users/alice": { username: "Alice" },
    "users/bob": { username: "Bob" },
    "users/carol": { username: "Carol" },
    "wallets/alice": { userId: "alice", balanceMinor: 1_000_000, currencyCode: "INR" },
    "wallets/bob": { userId: "bob", balanceMinor: 1_000_000, currencyCode: "INR" },
    "wallets/carol": { userId: "carol", balanceMinor: 1_000_000, currencyCode: "INR" },
  });

  const created = await createGroupCollectionServer(
    {
      creatorId: "alice",
      title: "College Event Donation",
      description: "Collecting ₹5,000 for annual fest.",
      category: "Event",
      targetAmountMinor: 500_000,
      suggestedAmountMinor: 200_000,
      expiresAtMillis: now + 3_600_000,
      visibility: "OPEN_LINK",
    },
    { db, now: () => clock }
  );

  // Bob scans QR
  const detailsForBob = await getGroupCollectionDetailsServer(
    { uid: "bob", qrPayload: created.qrPayload },
    { db, now: () => clock }
  );
  assert.equal(detailsForBob.canContribute, true);
  assert.equal(detailsForBob.targetAmountMinor, 500_000);

  // Tampered QR token is rejected
  await assert.rejects(
    () =>
      getGroupCollectionDetailsServer(
        { uid: "bob", qrPayload: `connectpay://collect?id=${created.collectionId}&t=0000111122223333` },
        { db, now: () => clock }
      ),
    /Invalid or missing Group Collection QR signature/
  );

  // Bob contributes ₹2,000 (200,000 paise)
  const bobPay = await contributeToGroupCollectionServer(
    {
      contributorId: "bob",
      qrPayload: created.qrPayload,
      amountMinor: 200_000,
      idempotencyKey: "idem-bob-contrib-01",
      note: "Go team!",
    },
    { db, now: () => clock }
  );
  assert.equal(bobPay.duplicate, false);
  assert.equal(store.get("wallets/bob").balanceMinor, 800_000);
  assert.equal(store.get("wallets/alice").balanceMinor, 1_200_000);
  assert.equal(store.get(`groupCollections/${created.collectionId}`).collectedAmountMinor, 200_000);
  assert.equal(store.get(`groupCollections/${created.collectionId}`).remainingAmountMinor, 300_000);
  assert.equal(store.get(`groupCollections/${created.collectionId}`).contributorCount, 1);

  // Duplicate idempotency key does NOT charge twice
  const bobRetry = await contributeToGroupCollectionServer(
    {
      contributorId: "bob",
      qrPayload: created.qrPayload,
      amountMinor: 200_000,
      idempotencyKey: "idem-bob-contrib-01",
    },
    { db, now: () => clock }
  );
  assert.equal(bobRetry.duplicate, true);
  assert.equal(store.get("wallets/bob").balanceMinor, 800_000);

  // Second contribution from Bob with a different key is rejected when allowMultipleContributions=false
  await assert.rejects(
    () =>
      contributeToGroupCollectionServer(
        {
          contributorId: "bob",
          qrPayload: created.qrPayload,
          amountMinor: 100_000,
          idempotencyKey: "idem-bob-contrib-02",
        },
        { db, now: () => clock }
      ),
    /already contributed/
  );

  // Carol contributes remaining ₹3,000 -> status completes automatically
  await contributeToGroupCollectionServer(
    {
      contributorId: "carol",
      qrPayload: created.qrPayload,
      amountMinor: 300_000,
      idempotencyKey: "idem-carol-contrib-01",
    },
    { db, now: () => clock }
  );
  const completedCol = store.get(`groupCollections/${created.collectionId}`);
  assert.equal(completedCol.collectedAmountMinor, 500_000);
  assert.equal(completedCol.remainingAmountMinor, 0);
  assert.equal(completedCol.contributorCount, 2);
  assert.equal(completedCol.status, "COMPLETED");

  // Create second collection to verify cancellation & expiry guards
  const cancellable = await createGroupCollectionServer(
    {
      creatorId: "alice",
      title: "Trip Fund",
      description: "Trip pool",
      targetAmountMinor: 200_000,
      expiresAtMillis: now + 600_000,
    },
    { db, now: () => clock }
  );
  await cancelGroupCollectionServer({ uid: "alice", collectionId: cancellable.collectionId }, { db });
  await assert.rejects(
    () =>
      contributeToGroupCollectionServer(
        {
          contributorId: "bob",
          qrPayload: cancellable.qrPayload,
          amountMinor: 50_000,
          idempotencyKey: "idem-cancelled-pay",
        },
        { db, now: () => clock }
      ),
    /cancelled/
  );

  // Expiry guard
  const expirable = await createGroupCollectionServer(
    {
      creatorId: "alice",
      title: "Flash Fund",
      description: "Short deadline",
      targetAmountMinor: 200_000,
      expiresAtMillis: now + 600_000,
    },
    { db, now: () => clock }
  );
  clock = now + 700_000;
  await assert.rejects(
    () =>
      contributeToGroupCollectionServer(
        {
          contributorId: "bob",
          collectionId: expirable.collectionId,
          qrToken: new URL(expirable.qrPayload).searchParams.get("t"),
          amountMinor: 50_000,
          idempotencyKey: "idem-expired-pay",
        },
        { db, now: () => clock }
      ),
    /expired/
  );
});

test("security audit: blocks unsigned/tampered QRs, missing QR_SIGNING_SECRET, path-injection UIDs, idempotency replay mismatches, organizer self-pay, and private email leakage", async () => {
  const now = 1_750_000_000_000;
  const { db } = createWalletTestDb({
    "users/alice": { username: "Alice", usernameLower: "alice", email: "alice-private@secret.com" },
    "users/bob": { username: "Bob", usernameLower: "bob", email: "bob-private@secret.com" },
    "users/charlie": { username: "Charlie", usernameLower: "charlie", email: "charlie-private@secret.com" },
    "wallets/alice": { userId: "alice", balanceMinor: 1_000_000, currencyCode: "INR" },
    "wallets/bob": { userId: "bob", balanceMinor: 1_000_000, currencyCode: "INR" },
  });

  // 1. User exact lookup returns ONLY public fields and omits private email; partial match returns found=false.
  const partialLookup = await lookupUserByExactIdentifierServer(
    { authenticatedUid: "alice", query: "Char" },
    { db }
  );
  assert.equal(partialLookup.found, false);
  assert.equal(partialLookup.profile, null);

  const exactLookup = await lookupUserByExactIdentifierServer(
    { authenticatedUid: "alice", query: "charlie-private@secret.com" },
    { db }
  );
  assert.equal(exactLookup.found, true);
  assert.equal(exactLookup.profile?.uid, "charlie");
  assert.equal(exactLookup.profile?.username, "Charlie");
  assert.equal("email" in (exactLookup.profile || {}), false);

  const batch = await getPublicProfilesBatchServer(
    { authenticatedUid: "alice", uids: ["bob", "../wallets/alice"] },
    { db }
  );
  assert.deepEqual(Object.keys(batch.profiles), ["bob"]);
  assert.equal("email" in batch.profiles.bob, false);

  // 2. Path-traversal receiverId & idempotency mismatch rejection on transfers.
  await assert.rejects(
    () =>
      executeWalletTransferServer(
        {
          senderId: "alice",
          receiverId: "../wallets/bob",
          amountMinor: 10_000,
          idempotencyKey: "idem-bad-uid-01",
        },
        { db }
      ),
    /Please select a valid recipient/
  );

  await executeWalletTransferServer(
    {
      senderId: "alice",
      receiverId: "bob",
      amountMinor: 10_000,
      idempotencyKey: "idem-replay-check-01",
    },
    { db }
  );
  await assert.rejects(
    () =>
      executeWalletTransferServer(
        {
          senderId: "alice",
          receiverId: "bob",
          amountMinor: 25_000,
          idempotencyKey: "idem-replay-check-01",
        },
        { db }
      ),
    /different transfer details/
  );

  // 3. Collection creation fails closed when QR_SIGNING_SECRET is missing.
  const savedSecret = process.env.QR_SIGNING_SECRET;
  delete process.env.QR_SIGNING_SECRET;
  await assert.rejects(
    () =>
      createGroupCollectionServer(
        {
          creatorId: "alice",
          title: "Unconfigured Secret",
          description: "Must fail closed",
          targetAmountMinor: 100_000,
          expiresAtMillis: now + 3_600_000,
        },
        { db, now: () => now }
      ),
    /QR signing secret is not configured/
  );
  process.env.QR_SIGNING_SECRET = savedSecret;

  // 4. Signed QR required for contributions; unsigned collectionId and organizer self-contribution are rejected.
  const col = await createGroupCollectionServer(
    {
      creatorId: "alice",
      title: "Security Audit Collection",
      description: "Testing signed QR verification",
      targetAmountMinor: 500_000,
      expiresAtMillis: now + 3_600_000,
      visibility: "INVITED_ONLY",
      invitedMemberIds: ["bob"],
    },
    { db, now: () => now }
  );

  await assert.rejects(
    () =>
      contributeToGroupCollectionServer(
        {
          contributorId: "bob",
          collectionId: col.collectionId,
          amountMinor: 50_000,
          idempotencyKey: "idem-unsigned-qr-01",
        },
        { db, now: () => now }
      ),
    /Missing or invalid Group Collection QR signature/
  );

  await assert.rejects(
    () =>
      contributeToGroupCollectionServer(
        {
          contributorId: "alice",
          qrPayload: col.qrPayload,
          amountMinor: 50_000,
          idempotencyKey: "idem-self-contrib-01",
        },
        { db, now: () => now }
      ),
    /cannot contribute to your own collection/
  );

  // Non-invited user cannot access INVITED_ONLY collection
  await assert.rejects(
    () =>
      getGroupCollectionDetailsServer(
        { uid: "charlie", qrPayload: col.qrPayload },
        { db, now: () => now }
      ),
    /private to invited members only/
  );
});

test("welcome demo credit grants ₹10,000 cleanly across real-world Auth dates when NEW_ACCOUNT_CUTOFF_ISO is unset, and enforces cutoff when set", async () => {
  const savedCutoff = process.env.NEW_ACCOUNT_CUTOFF_ISO;
  delete process.env.NEW_ACCOUNT_CUTOFF_ISO;

  try {
    const { store, db } = createWalletTestDb({
      "users/new_real_user": { username: "RealUser" },
    });
    const realWorldUtc = Date.parse("2026-04-15T10:00:00.000Z");

    const granted = await ensureWalletServer("new_real_user", {
      db,
      getUserCreationMillis: async () => realWorldUtc,
    });
    assert.equal(granted.credited, true);
    assert.equal(granted.recoveryNeeded, false);
    assert.equal(granted.balanceMinor, 1_000_000);
    assert.equal(store.get("transactions/demo_credit_new_real_user").description, "Demo Wallet Credit");

    // Repeated login / reinstall never credits again.
    const repeat = await ensureWalletServer("new_real_user", {
      db,
      getUserCreationMillis: async () => realWorldUtc,
    });
    assert.equal(repeat.credited, false);
    assert.equal(store.get("wallets/new_real_user").balanceMinor, 1_000_000);

    // Explicit cutoff still protects pre-reset accounts cleanly.
    process.env.NEW_ACCOUNT_CUTOFF_ISO = "2026-11-29T09:00:00.000Z";
    const { store: store2, db: db2 } = createWalletTestDb({
      "users/legacy": { username: "Legacy" },
    });
    const preReset = await ensureWalletServer("legacy", {
      db: db2,
      getUserCreationMillis: async () => realWorldUtc,
    });
    assert.equal(preReset.credited, false);
    assert.equal(preReset.recoveryNeeded, true);
    assert.equal(preReset.balanceMinor, 0);
    assert.equal(store2.get("wallets/legacy").balanceMinor, 0);
  } finally {
    if (savedCutoff === undefined) {
      delete process.env.NEW_ACCOUNT_CUTOFF_ISO;
    } else {
      process.env.NEW_ACCOUNT_CUTOFF_ISO = savedCutoff;
    }
  }
});

test("lookupUserByExactIdentifierServer handles self-lookup and Auth email fallback without leaking email", async () => {
  const { store, db } = createWalletTestDb({
    "users/alice": { username: "Alice", usernameLower: "alice", email: "alice@example.com" },
    "users/bob": { username: "Bob", usernameLower: "bob" },
  });

  const selfLookup = await lookupUserByExactIdentifierServer(
    { authenticatedUid: "alice", query: "Alice" },
    { db }
  );
  assert.equal(selfLookup.found, false);
  assert.equal(selfLookup.isSelf, true);
  assert.equal(selfLookup.profile, null);

  const authFallbackLookup = await lookupUserByExactIdentifierServer(
    { authenticatedUid: "alice", query: "Bob@Example.com" },
    {
      db,
      getUserByEmail: async (email) =>
        email === "bob@example.com" ? { uid: "bob", displayName: "Bob" } : null,
    }
  );
  assert.equal(authFallbackLookup.found, true);
  assert.equal(authFallbackLookup.profile?.uid, "bob");
  assert.equal(authFallbackLookup.profile?.username, "Bob");
  assert.equal("email" in (authFallbackLookup.profile || {}), false);
  assert.equal(store.get("publicProfiles/bob").username, "Bob");
});

test("POST /api/wallet/ensure enforces Firebase auth, is idempotent, protects other users, and preserves existing balances", async () => {
  const { store, db } = createWalletTestDb({
    "users/alice": { username: "Alice" },
    "users/existing": { username: "Existing" },
    "wallets/existing": { userId: "existing", balanceMinor: 750_000, currencyCode: "INR", initialDemoCredited: true, demoMode: true },
  });
  const eligibleCreation = Date.parse("2026-11-30T00:00:00.000Z");

  const authMiddleware = createVerifyAuth(async (token) => {
    if (token === "token-alice") return { uid: "alice" };
    if (token === "token-existing") return { uid: "existing" };
    throw new Error("auth/id-token-expired");
  });

  const app = createApp({
    authMiddleware,
    ensureWallet: (uid) =>
      ensureWalletServer(uid, {
        db,
        getUserCreationMillis: async () => eligibleCreation,
      }),
  });

  const server = app.listen(0);
  await once(server, "listening");
  const address = server.address();
  const baseUrl = `http://127.0.0.1:${address.port}`;

  try {
    // 1. Missing token -> 401
    const unauthRes = await fetch(`${baseUrl}/api/wallet/ensure`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: "{}",
    });
    assert.equal(unauthRes.status, 401);

    // 2. Invalid / expired token -> 401
    const expiredRes = await fetch(`${baseUrl}/api/wallet/ensure`, {
      method: "POST",
      headers: {
        "Content-Type": "application/json",
        Authorization: "Bearer expired-or-invalid-jwt",
      },
      body: "{}",
    });
    assert.equal(expiredRes.status, 401);

    // 3. New user with spoofed body targeting another user -> initializes ONLY authenticated alice
    const newRes = await fetch(`${baseUrl}/api/wallet/ensure`, {
      method: "POST",
      headers: {
        "Content-Type": "application/json",
        Authorization: "Bearer token-alice",
      },
      body: JSON.stringify({ uid: "victim", userId: "victim" }),
    });
    assert.equal(newRes.status, 200);
    const newJson = await newRes.json();
    assert.equal(newJson.ok, true);
    assert.equal(newJson.credited, true);
    assert.equal(newJson.balanceMinor, 1_000_000);
    assert.equal(store.get("wallets/alice").balanceMinor, 1_000_000);
    assert.equal(store.get("transactions/demo_credit_alice").amountMinor, 1_000_000);
    assert.equal(store.get("wallets/victim"), undefined);

    // 4. Repeated call for alice -> idempotent, never double-credits
    const repeatRes = await fetch(`${baseUrl}/api/wallet/ensure`, {
      method: "POST",
      headers: {
        "Content-Type": "application/json",
        Authorization: "Bearer token-alice",
      },
      body: "{}",
    });
    assert.equal(repeatRes.status, 200);
    const repeatJson = await repeatRes.json();
    assert.equal(repeatJson.ok, true);
    assert.equal(repeatJson.credited, false);
    assert.equal(repeatJson.balanceMinor, 1_000_000);
    assert.equal(store.get("wallets/alice").balanceMinor, 1_000_000);

    // 5. Existing user -> preserves existing balance (750,000) without re-crediting
    const existingRes = await fetch(`${baseUrl}/api/wallet/ensure`, {
      method: "POST",
      headers: {
        "Content-Type": "application/json",
        Authorization: "Bearer token-existing",
      },
      body: "{}",
    });
    assert.equal(existingRes.status, 200);
    const existingJson = await existingRes.json();
    assert.equal(existingJson.ok, true);
    assert.equal(existingJson.credited, false);
    assert.equal(existingJson.balanceMinor, 750_000);
    assert.equal(store.get("wallets/existing").balanceMinor, 750_000);
  } finally {
    server.close();
  }
});
