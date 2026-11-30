import assert from "node:assert/strict";
import test from "node:test";
import {
  REQUEST_VALIDITY_MS,
  calculateEqualSplit,
  isRequestExpired,
  parseQrRequestId,
} from "../lib/paymentRequestCore.js";

test("calculateEqualSplit handles exact paise division and remainders", () => {
  const even = calculateEqualSplit(10_000, ["u1", "u2"]);
  assert.deepEqual(even, { u1: 5_000, u2: 5_000 });

  const odd = calculateEqualSplit(10_000, ["u1", "u2", "u3"]);
  assert.deepEqual(odd, { u1: 3_334, u2: 3_333, u3: 3_333 });
  assert.equal(odd.u1 + odd.u2 + odd.u3, 10_000);
});

test("parseQrRequestId accepts ConnectPay URLs and valid IDs, rejects foreign payloads", () => {
  assert.equal(parseQrRequestId("connectpay://pay?requestId=req_12345678"), "req_12345678");
  assert.equal(parseQrRequestId("abcDEF123456"), "abcDEF123456");
  assert.equal(parseQrRequestId("https://evil.example/pay?requestId=abc12345"), null);
  assert.equal(parseQrRequestId("connectpay://other?requestId=abc12345"), null);
  assert.equal(parseQrRequestId("bad"), null);
});

test("isRequestExpired enforces 10-minute server deadline", () => {
  const created = 1_700_000_000_000;
  const expires = created + REQUEST_VALIDITY_MS;
  assert.equal(REQUEST_VALIDITY_MS, 600_000);
  assert.equal(isRequestExpired(expires, expires), false);
  assert.equal(isRequestExpired(expires, expires + 1), true);
});
