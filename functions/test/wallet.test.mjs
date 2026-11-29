import assert from "node:assert/strict";
import test from "node:test";
import {
  computeTransferBalances,
  formatMinorCurrency,
  validateTransferInput,
} from "../lib/walletCore.js";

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
  const updated = computeTransferBalances(100_000, 50_000, 25_000);
  assert.equal(updated.newSenderBalanceMinor, 75_000);
  assert.equal(updated.newReceiverBalanceMinor, 75_000);

  assert.throws(() => computeTransferBalances(1_000, 50_000, 2_000), /INSUFFICIENT_BALANCE/);
});

test("formatMinorCurrency formats demo minor units", () => {
  assert.equal(formatMinorCurrency(100_000), "1,000.00 DEMO");
  assert.equal(formatMinorCurrency(250), "2.50 DEMO");
});
