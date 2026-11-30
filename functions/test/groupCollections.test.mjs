import assert from "node:assert/strict";
import test from "node:test";
import {
  buildCollectionQrPayload,
  buildCollectionShareUrl,
  computeCollectionContribution,
  getQrSigningSecret,
  parseCollectionQrPayload,
  signCollectionQrToken,
  validateCreateCollectionInput,
  verifyCollectionQrToken,
} from "../lib/groupCollectionCore.js";

test("getQrSigningSecret is mandatory and rejects missing or short/placeholder secrets", () => {
  const prev = process.env.QR_SIGNING_SECRET;
  try {
    delete process.env.QR_SIGNING_SECRET;
    assert.throws(() => getQrSigningSecret(), /QR_SIGNING_SECRET_NOT_CONFIGURED/);

    process.env.QR_SIGNING_SECRET = "too-short";
    assert.throws(() => getQrSigningSecret(), /QR_SIGNING_SECRET_NOT_CONFIGURED/);

    process.env.QR_SIGNING_SECRET = "replace-with-at-least-32-character-secret";
    assert.throws(() => getQrSigningSecret(), /QR_SIGNING_SECRET_NOT_CONFIGURED/);

    process.env.QR_SIGNING_SECRET = "0123456789abcdef0123456789abcdef01234567";
    assert.equal(getQrSigningSecret(), "0123456789abcdef0123456789abcdef01234567");
  } finally {
    if (prev === undefined) delete process.env.QR_SIGNING_SECRET;
    else process.env.QR_SIGNING_SECRET = prev;
  }
});

test("signCollectionQrToken and verifyCollectionQrToken validate authentic QR payloads", () => {
  const id = "col_Trip2026";
  const secret = "unit-test-secret";
  const token = signCollectionQrToken(id, secret);
  const qr = buildCollectionQrPayload(id, token);

  const parsed = parseCollectionQrPayload(qr);
  assert.ok(parsed);
  assert.equal(parsed.collectionId, id);
  assert.equal(parsed.qrToken, token);
  assert.equal(verifyCollectionQrToken(id, parsed.qrToken, secret), true);
  assert.equal(verifyCollectionQrToken(id, "deadbeef00000000deadbeef", secret), false);
});

test("parseCollectionQrPayload accepts collect deep-links and share URLs while rejecting foreign links", () => {
  assert.deepEqual(
    parseCollectionQrPayload("connectpay://collect?id=col_12345678&t=abcdef1234567890"),
    { collectionId: "col_12345678", qrToken: "abcdef1234567890", requiresTokenVerification: true }
  );
  assert.deepEqual(parseCollectionQrPayload(buildCollectionShareUrl("col_12345678", "abcdef1234567890")), {
    collectionId: "col_12345678",
    qrToken: "abcdef1234567890",
    requiresTokenVerification: true,
  });
  assert.equal(parseCollectionQrPayload("https://evil.example/collect/col_12345678"), null);
  assert.equal(parseCollectionQrPayload("connectpay://pay?requestId=req_12345678"), null);
});

test("validateCreateCollectionInput validates targets, optional suggestion, deadline, and visibility", () => {
  const now = 1_700_000_000_000;
  const ok = validateCreateCollectionInput(
    {
      creatorId: "alice",
      title: "College Event Donation",
      description: "Collecting shared funds for annual fest.",
      category: "Event",
      targetAmountMinor: 500_000,
      suggestedAmountMinor: 50_000,
      expiresAtMillis: now + 86_400_000,
      visibility: "OPEN_LINK",
      contributorPrivacy: "CREATOR_ONLY",
    },
    now
  );
  assert.equal(ok.targetAmountMinor, 500_000);
  assert.equal(ok.suggestedAmountMinor, 50_000);
  assert.equal(ok.allowMultipleContributions, false);

  assert.throws(
    () =>
      validateCreateCollectionInput(
        {
          creatorId: "alice",
          title: "Bad",
          description: "Desc",
          targetAmountMinor: 10_000,
          suggestedAmountMinor: 20_000,
        },
        now
      ),
    /INVALID_SUGGESTED_AMOUNT/
  );

  assert.throws(
    () =>
      validateCreateCollectionInput(
        {
          creatorId: "alice",
          title: "Private",
          description: "Missing invited",
          targetAmountMinor: 10_000,
          visibility: "INVITED_ONLY",
          invitedMemberIds: [],
        },
        now
      ),
    /INVITED_MEMBERS_REQUIRED/
  );
});

test("computeCollectionContribution updates totals atomically and enforces completion, expiry, cancellation, and duplicate guards", () => {
  const now = 1_700_000_000_000;
  const baseState = {
    status: "ACTIVE",
    targetAmountMinor: 500_000,
    collectedAmountMinor: 200_000,
    remainingAmountMinor: 300_000,
    contributorCount: 1,
    contributionCount: 1,
    expiresAtMillis: now + 60_000,
    allowMultipleContributions: false,
  };

  // Partial contribution keeps ACTIVE and increments contributor count
  const partial = computeCollectionContribution({
    state: baseState,
    amountMinor: 100_000,
    isFirstContributionByUser: true,
    nowMillis: now,
  });
  assert.equal(partial.newCollectedAmountMinor, 300_000);
  assert.equal(partial.newRemainingAmountMinor, 200_000);
  assert.equal(partial.newContributorCount, 2);
  assert.equal(partial.newStatus, "ACTIVE");

  // Completing final remaining amount transitions status to COMPLETED
  const complete = computeCollectionContribution({
    state: {
      ...baseState,
      collectedAmountMinor: partial.newCollectedAmountMinor,
      remainingAmountMinor: partial.newRemainingAmountMinor,
      contributorCount: partial.newContributorCount,
      contributionCount: partial.newContributionCount,
    },
    amountMinor: 200_000,
    isFirstContributionByUser: true,
    nowMillis: now,
  });
  assert.equal(complete.newCollectedAmountMinor, 500_000);
  assert.equal(complete.newRemainingAmountMinor, 0);
  assert.equal(complete.newContributorCount, 3);
  assert.equal(complete.newStatus, "COMPLETED");

  // Reject duplicate user contribution when allowMultipleContributions is false
  assert.throws(
    () =>
      computeCollectionContribution({
        state: baseState,
        amountMinor: 50_000,
        isFirstContributionByUser: false,
        nowMillis: now,
      }),
    /DUPLICATE_CONTRIBUTION_FORBIDDEN/
  );

  // Reject after expiry
  assert.throws(
    () =>
      computeCollectionContribution({
        state: baseState,
        amountMinor: 50_000,
        isFirstContributionByUser: true,
        nowMillis: now + 60_001,
      }),
    /COLLECTION_EXPIRED/
  );

  // Reject cancelled
  assert.throws(
    () =>
      computeCollectionContribution({
        state: { ...baseState, status: "CANCELLED" },
        amountMinor: 50_000,
        isFirstContributionByUser: true,
        nowMillis: now,
      }),
    /COLLECTION_CANCELLED/
  );

  // Reject completed
  assert.throws(
    () =>
      computeCollectionContribution({
        state: { ...baseState, status: "COMPLETED", remainingAmountMinor: 0 },
        amountMinor: 50_000,
        isFirstContributionByUser: true,
        nowMillis: now,
      }),
    /COLLECTION_COMPLETED/
  );
});
