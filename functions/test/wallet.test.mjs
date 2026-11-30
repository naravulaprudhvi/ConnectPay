import assert from "node:assert/strict";
import test from "node:test";
import {
  DEFAULT_DEMO_STARTING_BALANCE_MINOR,
  computeTransferBalances,
  formatMinorCurrency,
  isEligibleForWelcomeCredit,
  validateTransferInput,
} from "../lib/walletCore.js";

test("default demo starting balance is ₹10,000 (1000000 paise)", () => {
  assert.equal(DEFAULT_DEMO_STARTING_BALANCE_MINOR, 1_000_000);
  assert.equal(formatMinorCurrency(DEFAULT_DEMO_STARTING_BALANCE_MINOR), "₹10,000.00");
});

test("isEligibleForWelcomeCredit separates new accounts from pre-reset accounts", () => {
  const cutoff = Date.parse("2026-11-29T09:00:00.000Z");
  assert.equal(isEligibleForWelcomeCredit(cutoff + 1_000, cutoff), true);
  assert.equal(isEligibleForWelcomeCredit(cutoff, cutoff), true);
  assert.equal(isEligibleForWelcomeCredit(cutoff - 1_000, cutoff), false);
  assert.equal(isEligibleForWelcomeCredit(null, cutoff), false);
});

test("validateTransferInput rejects self transfers and invalid amounts", () => {
  assert.throws(
    () =>
      validateTransferInput({
        senderId: "alice",
        receiverId: "alice",
        amountMinor: 500,
        idempotencyKey: "key-12345678",
      }),
    /SELF_TRANSFER/
  );

  assert.throws(
    () =>
      validateTransferInput({
        senderId: "alice",
        receiverId: "bob",
        amountMinor: 0,
        idempotencyKey: "key-12345678",
      }),
    /INVALID_AMOUNT/
  );

  assert.throws(
    () =>
      validateTransferInput({
        senderId: "alice",
        receiverId: "bob",
        amountMinor: 10.5,
        idempotencyKey: "key-12345678",
      }),
    /INVALID_AMOUNT/
  );
});

test("computeTransferBalances debits sender, credits receiver, and rejects insufficient balance", () => {
  const updated = computeTransferBalances(500_000, 50_000, 25_000);
  assert.equal(updated.newSenderBalanceMinor, 475_000);
  assert.equal(updated.newReceiverBalanceMinor, 75_000);

  assert.throws(() => computeTransferBalances(1_000, 50_000, 2_000), /INSUFFICIENT_BALANCE/);
});

test("formatMinorCurrency formats paise into INR", () => {
  assert.equal(formatMinorCurrency(250), "₹2.50");
});
