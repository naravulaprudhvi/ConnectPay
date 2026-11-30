import assert from "node:assert/strict";
import test from "node:test";

const HOST = process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8080";
const PROJECT_ID = "connectpay-78ce0";
const BASE_V1 = `http://${HOST}/v1/projects/${PROJECT_ID}/databases/(default)/documents`;
const OWNER_TOKEN = "owner";

function fakeFirebaseJwt(uid) {
  const header = Buffer.from(JSON.stringify({ alg: "none", typ: "JWT" })).toString("base64url");
  const nowSec = Math.floor(Date.now() / 1000);
  const payload = Buffer.from(
    JSON.stringify({
      iss: `https://securetoken.google.com/${PROJECT_ID}`,
      aud: PROJECT_ID,
      auth_time: nowSec,
      user_id: uid,
      sub: uid,
      iat: nowSec,
      exp: nowSec + 3600,
    })
  ).toString("base64url");
  return `${header}.${payload}.`;
}

async function seedDoc(docPath, fields) {
  const res = await fetch(`${BASE_V1}/${docPath}`, {
    method: "PATCH",
    headers: {
      Authorization: `Bearer ${OWNER_TOKEN}`,
      "Content-Type": "application/json",
    },
    body: JSON.stringify({ fields }),
  });
  assert.equal(res.status, 200, `Failed to seed ${docPath}: ${await res.text()}`);
}

async function clearEmulator() {
  const res = await fetch(
    `http://${HOST}/emulator/v1/projects/${PROJECT_ID}/databases/(default)/documents`,
    { method: "DELETE" }
  );
  assert.ok(res.ok);
}

async function fsGet(docPath, uid = null) {
  const headers = uid ? { Authorization: `Bearer ${fakeFirebaseJwt(uid)}` } : {};
  return fetch(`${BASE_V1}/${docPath}`, { method: "GET", headers });
}

async function fsList(colPath, uid = null, pageSize = 1) {
  const headers = uid ? { Authorization: `Bearer ${fakeFirebaseJwt(uid)}` } : {};
  return fetch(`${BASE_V1}/${colPath}?pageSize=${pageSize}`, { method: "GET", headers });
}

async function fsPatch(docPath, fields, uid = null) {
  const headers = {
    "Content-Type": "application/json",
    ...(uid ? { Authorization: `Bearer ${fakeFirebaseJwt(uid)}` } : {}),
  };
  return fetch(`${BASE_V1}/${docPath}`, {
    method: "PATCH",
    headers,
    body: JSON.stringify({ fields }),
  });
}

async function fsCommit(writes, uid) {
  return fetch(`${BASE_V1}:commit`, {
    method: "POST",
    headers: {
      "Content-Type": "application/json",
      Authorization: `Bearer ${fakeFirebaseJwt(uid)}`,
    },
    body: JSON.stringify({ writes }),
  });
}

function docName(docPath) {
  return `projects/${PROJECT_ID}/databases/(default)/documents/${docPath}`;
}

test("Two-account end-to-end flow under live Firestore rules: register, search, open profile, start 1:1 chat, message, reply, receipts, and delete", async () => {
  await clearEmulator();

  // 1. Account A registers via client batch write (users + publicProfiles + publicUsernameIndex with server timestamps).
  const regA = await fsCommit(
    [
      {
        update: {
          name: docName("users/acctA"),
          fields: {
            uid: { stringValue: "acctA" },
            username: { stringValue: "AlicePay" },
            usernameLower: { stringValue: "alicepay" },
            email: { stringValue: "alicepay@example.com" },
            photoUrl: { nullValue: null },
          },
        },
        updateTransforms: [{ fieldPath: "createdAt", setToServerValue: "REQUEST_TIME" }],
      },
      {
        update: {
          name: docName("publicProfiles/acctA"),
          fields: {
            uid: { stringValue: "acctA" },
            username: { stringValue: "AlicePay" },
            usernameLower: { stringValue: "alicepay" },
            photoUrl: { nullValue: null },
          },
        },
        updateTransforms: [{ fieldPath: "updatedAt", setToServerValue: "REQUEST_TIME" }],
      },
      {
        update: {
          name: docName("publicUsernameIndex/alicepay"),
          fields: {
            uid: { stringValue: "acctA" },
            username: { stringValue: "AlicePay" },
            photoUrl: { nullValue: null },
          },
        },
        updateTransforms: [{ fieldPath: "updatedAt", setToServerValue: "REQUEST_TIME" }],
      },
    ],
    "acctA"
  );
  assert.equal(regA.status, 200, `Account A registration failed: ${await regA.clone().text()}`);

  // 2. Account B registers identically.
  const regB = await fsCommit(
    [
      {
        update: {
          name: docName("users/acctB"),
          fields: {
            uid: { stringValue: "acctB" },
            username: { stringValue: "BobPay" },
            usernameLower: { stringValue: "bobpay" },
            email: { stringValue: "bobpay@example.com" },
            photoUrl: { nullValue: null },
          },
        },
        updateTransforms: [{ fieldPath: "createdAt", setToServerValue: "REQUEST_TIME" }],
      },
      {
        update: {
          name: docName("publicProfiles/acctB"),
          fields: {
            uid: { stringValue: "acctB" },
            username: { stringValue: "BobPay" },
            usernameLower: { stringValue: "bobpay" },
            photoUrl: { nullValue: null },
          },
        },
        updateTransforms: [{ fieldPath: "updatedAt", setToServerValue: "REQUEST_TIME" }],
      },
      {
        update: {
          name: docName("publicUsernameIndex/bobpay"),
          fields: {
            uid: { stringValue: "acctB" },
            username: { stringValue: "BobPay" },
            photoUrl: { nullValue: null },
          },
        },
        updateTransforms: [{ fieldPath: "updatedAt", setToServerValue: "REQUEST_TIME" }],
      },
    ],
    "acctB"
  );
  assert.equal(regB.status, 200, `Account B registration failed: ${await regB.clone().text()}`);

  // 3. Account A searches Account B by exact username & opens public profile (private user doc stays 403).
  const searchB = await fsGet("publicUsernameIndex/bobpay", "acctA");
  assert.equal(searchB.status, 200);
  const searchBJson = await searchB.json();
  assert.equal(searchBJson.fields.uid.stringValue, "acctB");
  assert.equal(searchBJson.fields.username.stringValue, "BobPay");
  assert.equal((await fsGet("publicProfiles/acctB", "acctA")).status, 200);
  assert.equal((await fsGet("users/acctB", "acctA")).status, 403);

  // 4. Account A checks canonical conversation acctA_acctB (does not exist -> allowed) and starts conversation.
  const cid = "acctA_acctB";
  assert.equal((await fsGet(`conversations/${cid}`, "acctA")).status, 404);
  const createConv = await fsCommit(
    [
      {
        update: {
          name: docName(`conversations/${cid}`),
          fields: {
            type: { stringValue: "direct" },
            participantIds: { arrayValue: { values: [{ stringValue: "acctA" }, { stringValue: "acctB" }] } },
            lastMessagePreview: { nullValue: null },
            lastMessageSenderId: { nullValue: null },
            unreadCounts: {
              mapValue: {
                fields: {
                  acctA: { integerValue: "0" },
                  acctB: { integerValue: "0" },
                },
              },
            },
          },
        },
        updateTransforms: [
          { fieldPath: "createdAt", setToServerValue: "REQUEST_TIME" },
          { fieldPath: "updatedAt", setToServerValue: "REQUEST_TIME" },
        ],
      },
    ],
    "acctA"
  );
  assert.equal(createConv.status, 200, `Create conversation failed: ${await createConv.clone().text()}`);
  assert.equal((await fsGet(`conversations/${cid}`, "charlie")).status, 403);

  // 5. Account A sends message m1 and increments Account B's unread count.
  const sendM1 = await fsCommit(
    [
      {
        update: {
          name: docName(`conversations/${cid}/messages/m1`),
          fields: {
            messageId: { stringValue: "m1" },
            conversationId: { stringValue: cid },
            senderId: { stringValue: "acctA" },
            receiverId: { stringValue: "acctB" },
            text: { stringValue: "Hi Bob, ready for test transfer?" },
            content: { stringValue: "Hi Bob, ready for test transfer?" },
            deliveredAt: { nullValue: null },
            readAt: { nullValue: null },
            status: { stringValue: "sent" },
            imageUrl: { nullValue: null },
          },
        },
        updateTransforms: [{ fieldPath: "sentAt", setToServerValue: "REQUEST_TIME" }],
      },
      {
        update: {
          name: docName(`conversations/${cid}`),
          fields: {
            lastMessagePreview: { stringValue: "Hi Bob, ready for test transfer?" },
            lastMessageSenderId: { stringValue: "acctA" },
            unreadCounts: {
              mapValue: {
                fields: {
                  acctA: { integerValue: "0" },
                  acctB: { integerValue: "1" },
                },
              },
            },
          },
        },
        updateMask: { fieldPaths: ["lastMessagePreview", "lastMessageSenderId", "unreadCounts.acctB"] },
        updateTransforms: [{ fieldPath: "updatedAt", setToServerValue: "REQUEST_TIME" }],
      },
    ],
    "acctA"
  );
  assert.equal(sendM1.status, 200, `Account A send m1 failed: ${await sendM1.clone().text()}`);

  // 6. Account B receives m1, marks read, and resets unreadCounts.acctB to 0.
  const readM1ByB = await fsGet(`conversations/${cid}/messages/m1`, "acctB");
  assert.equal(readM1ByB.status, 200);
  const markRead = await fsCommit(
    [
      {
        update: {
          name: docName(`conversations/${cid}/messages/m1`),
          fields: {
            status: { stringValue: "read" },
          },
        },
        updateMask: { fieldPaths: ["status"] },
        updateTransforms: [
          { fieldPath: "deliveredAt", setToServerValue: "REQUEST_TIME" },
          { fieldPath: "readAt", setToServerValue: "REQUEST_TIME" },
        ],
      },
      {
        update: {
          name: docName(`conversations/${cid}`),
          fields: {
            unreadCounts: {
              mapValue: {
                fields: {
                  acctB: { integerValue: "0" },
                },
              },
            },
          },
        },
        updateMask: { fieldPaths: ["unreadCounts.acctB"] },
      },
    ],
    "acctB"
  );
  assert.equal(markRead.status, 200, `Account B read receipt failed: ${await markRead.clone().text()}`);

  // 7. Account B replies m2 -> Account A receives it.
  const replyM2 = await fsCommit(
    [
      {
        update: {
          name: docName(`conversations/${cid}/messages/m2`),
          fields: {
            messageId: { stringValue: "m2" },
            conversationId: { stringValue: cid },
            senderId: { stringValue: "acctB" },
            receiverId: { stringValue: "acctA" },
            text: { stringValue: "Yes Alice, received!" },
            content: { stringValue: "Yes Alice, received!" },
            deliveredAt: { nullValue: null },
            readAt: { nullValue: null },
            status: { stringValue: "sent" },
            imageUrl: { nullValue: null },
          },
        },
        updateTransforms: [{ fieldPath: "sentAt", setToServerValue: "REQUEST_TIME" }],
      },
      {
        update: {
          name: docName(`conversations/${cid}`),
          fields: {
            lastMessagePreview: { stringValue: "Yes Alice, received!" },
            lastMessageSenderId: { stringValue: "acctB" },
            unreadCounts: {
              mapValue: {
                fields: {
                  acctA: { integerValue: "1" },
                },
              },
            },
          },
        },
        updateMask: { fieldPaths: ["lastMessagePreview", "lastMessageSenderId", "unreadCounts.acctA"] },
        updateTransforms: [{ fieldPath: "updatedAt", setToServerValue: "REQUEST_TIME" }],
      },
    ],
    "acctB"
  );
  assert.equal(replyM2.status, 200, `Account B reply failed: ${await replyM2.clone().text()}`);
  const readM2ByA = await fsGet(`conversations/${cid}/messages/m2`, "acctA");
  assert.equal(readM2ByA.status, 200);

  // 8. Delete for me (A hides m2) & Delete for everyone (sender A allowed on m1; receiver B blocked on m1).
  const deleteForMe = await fsCommit(
    [
      {
        update: {
          name: docName(`conversations/${cid}/messages/m2`),
          fields: {
            deletedFor: { mapValue: { fields: { acctA: { booleanValue: true } } } },
          },
        },
        updateMask: { fieldPaths: ["deletedFor.acctA"] },
      },
    ],
    "acctA"
  );
  assert.equal(deleteForMe.status, 200);

  const illegalDeleteAllByB = await fsCommit(
    [
      {
        update: {
          name: docName(`conversations/${cid}/messages/m1`),
          fields: {
            deletedForEveryone: { booleanValue: true },
            content: { stringValue: "This message was deleted" },
            text: { stringValue: "This message was deleted" },
            imageUrl: { nullValue: null },
          },
        },
        updateMask: { fieldPaths: ["deletedForEveryone", "content", "text", "imageUrl"] },
        updateTransforms: [{ fieldPath: "deletedAt", setToServerValue: "REQUEST_TIME" }],
      },
    ],
    "acctB"
  );
  assert.equal(illegalDeleteAllByB.status, 403);

  const senderDeleteAllByA = await fsCommit(
    [
      {
        update: {
          name: docName(`conversations/${cid}/messages/m1`),
          fields: {
            deletedForEveryone: { booleanValue: true },
            content: { stringValue: "This message was deleted" },
            text: { stringValue: "This message was deleted" },
            imageUrl: { nullValue: null },
          },
        },
        updateMask: { fieldPaths: ["deletedForEveryone", "content", "text", "imageUrl"] },
        updateTransforms: [{ fieldPath: "deletedAt", setToServerValue: "REQUEST_TIME" }],
      },
    ],
    "acctA"
  );
  assert.equal(senderDeleteAllByA.status, 200);
});

test("Firestore rules: strict user isolation, no enumeration, immutable wallets/transactions, and collection privacy", async () => {
  await clearEmulator();

  const ts = { timestampValue: new Date().toISOString() };
  await seedDoc("users/alice", {
    uid: { stringValue: "alice" },
    username: { stringValue: "Alice" },
    usernameLower: { stringValue: "alice" },
    email: { stringValue: "alice@private.test" },
    createdAt: ts,
  });
  await seedDoc("users/bob", {
    uid: { stringValue: "bob" },
    username: { stringValue: "Bob" },
    usernameLower: { stringValue: "bob" },
    email: { stringValue: "bob@private.test" },
    createdAt: ts,
  });
  await seedDoc("publicProfiles/alice", {
    uid: { stringValue: "alice" },
    username: { stringValue: "Alice" },
    usernameLower: { stringValue: "alice" },
    updatedAt: ts,
  });
  await seedDoc("publicUsernameIndex/alice", {
    uid: { stringValue: "alice" },
    username: { stringValue: "Alice" },
    updatedAt: ts,
  });
  await seedDoc("wallets/alice", {
    userId: { stringValue: "alice" },
    balanceMinor: { integerValue: "1000000" },
    currencyCode: { stringValue: "INR" },
    initialDemoCredited: { booleanValue: true },
  });
  await seedDoc("transactions/tx_alice_bob", {
    senderId: { stringValue: "alice" },
    receiverId: { stringValue: "bob" },
    participantIds: { arrayValue: { values: [{ stringValue: "alice" }, { stringValue: "bob" }] } },
    amountMinor: { integerValue: "50000" },
    status: { stringValue: "completed" },
    createdAt: ts,
  });
  await seedDoc("groupCollections/col_open_1", {
    id: { stringValue: "col_open_1" },
    title: { stringValue: "Fest" },
    creatorId: { stringValue: "alice" },
    visibility: { stringValue: "OPEN_LINK" },
    invitedMemberIds: { arrayValue: { values: [] } },
    collectedAmountMinor: { integerValue: "50000" },
  });
  await seedDoc("groupCollections/col_invited_1", {
    id: { stringValue: "col_invited_1" },
    title: { stringValue: "Private Trip" },
    creatorId: { stringValue: "alice" },
    visibility: { stringValue: "INVITED_ONLY" },
    invitedMemberIds: { arrayValue: { values: [{ stringValue: "bob" }] } },
    collectedAmountMinor: { integerValue: "0" },
  });
  await seedDoc("groupCollections/col_open_1/contributions/contrib_bob", {
    contributorId: { stringValue: "bob" },
    contributorName: { stringValue: "Bob" },
    amountMinor: { integerValue: "50000" },
  });
  await seedDoc("groupCollections/col_open_1/contributions/contrib_carol", {
    contributorId: { stringValue: "carol" },
    contributorName: { stringValue: "Carol" },
    amountMinor: { integerValue: "50000" },
  });
  await seedDoc("groupCollections/col_open_1/contributors/bob", {
    uid: { stringValue: "bob" },
    totalContributedMinor: { integerValue: "50000" },
  });

  // 1. Private users/{uid}: owner can read own doc; other user and unauthenticated cannot get OR list (even limit=1)
  assert.equal((await fsGet("users/alice", "alice")).status, 200);
  assert.equal((await fsGet("users/alice", "bob")).status, 403);
  assert.equal((await fsGet("users/alice", null)).status, 403);
  assert.equal((await fsList("users", "bob", 1)).status, 403);

  // 2. Public profiles & exact username index: direct get allowed when signed in, collection listing denied, email field forbidden
  assert.equal((await fsGet("publicProfiles/alice", "bob")).status, 200);
  assert.equal((await fsList("publicProfiles", "bob", 1)).status, 403);
  assert.equal((await fsGet("publicUsernameIndex/alice", "bob")).status, 200);
  assert.equal((await fsList("publicUsernameIndex", "bob", 1)).status, 403);
  assert.equal(
    (
      await fsPatch(
        "publicUsernameIndex/alice",
        {
          uid: { stringValue: "bob" },
          username: { stringValue: "Alice" },
          updatedAt: ts,
        },
        "bob"
      )
    ).status,
    403
  );
  assert.equal(
    (
      await fsPatch(
        "publicUsernameIndex/bob",
        {
          uid: { stringValue: "bob" },
          username: { stringValue: "Bob" },
          email: { stringValue: "leak@evil.com" },
          updatedAt: ts,
        },
        "bob"
      )
    ).status,
    403
  );
  assert.equal(
    (
      await fsPatch(
        "publicProfiles/bob",
        {
          uid: { stringValue: "bob" },
          username: { stringValue: "Bob" },
          usernameLower: { stringValue: "bob" },
          email: { stringValue: "leak@evil.com" },
          updatedAt: ts,
        },
        "bob"
      )
    ).status,
    403
  );

  // 3. Wallet & Transaction protection: client writes and cross-user reads strictly denied
  assert.equal((await fsGet("wallets/alice", "alice")).status, 200);
  assert.equal((await fsGet("wallets/alice", "bob")).status, 403);
  assert.equal(
    (
      await fsPatch(
        "wallets/alice",
        {
          userId: { stringValue: "alice" },
          balanceMinor: { integerValue: "99999999" },
          initialDemoCredited: { booleanValue: false },
        },
        "alice"
      )
    ).status,
    403
  );
  assert.equal(
    (
      await fsPatch(
        "transactions/tx_forged",
        {
          senderId: { stringValue: "bob" },
          receiverId: { stringValue: "attacker" },
          participantIds: { arrayValue: { values: [{ stringValue: "bob" }, { stringValue: "attacker" }] } },
          amountMinor: { integerValue: "50000" },
        },
        "attacker"
      )
    ).status,
    403
  );
  assert.equal((await fsGet("transactions/tx_alice_bob", "alice")).status, 200);
  assert.equal((await fsGet("transactions/tx_alice_bob", "charlie")).status, 403);

  // 4. Group collections & contribution privacy
  assert.equal((await fsGet("groupCollections/col_open_1", "charlie")).status, 200);
  assert.equal((await fsGet("groupCollections/col_invited_1", "bob")).status, 200);
  assert.equal((await fsGet("groupCollections/col_invited_1", "charlie")).status, 403);
  assert.equal((await fsList("groupCollections", "charlie", 10)).status, 403);

  // Organizer reads all contributions; contributor reads own only; other contributor receipts denied
  assert.equal((await fsGet("groupCollections/col_open_1/contributions/contrib_carol", "alice")).status, 200);
  assert.equal((await fsGet("groupCollections/col_open_1/contributions/contrib_bob", "bob")).status, 200);
  assert.equal((await fsGet("groupCollections/col_open_1/contributions/contrib_carol", "bob")).status, 403);
  assert.equal((await fsGet("groupCollections/col_open_1/contributors/bob", "bob")).status, 403);

  // Client writes to collections/contributions always denied
  assert.equal(
    (
      await fsPatch(
        "groupCollections/col_open_1",
        {
          id: { stringValue: "col_open_1" },
          collectedAmountMinor: { integerValue: "0" },
        },
        "alice"
      )
    ).status,
    403
  );
  assert.equal(
    (
      await fsPatch(
        "groupCollections/col_open_1/contributions/fake_c",
        {
          contributorId: { stringValue: "bob" },
          amountMinor: { integerValue: "50000" },
        },
        "bob"
      )
    ).status,
    403
  );
});
