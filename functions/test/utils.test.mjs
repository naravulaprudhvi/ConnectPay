import assert from "node:assert/strict";
import test from "node:test";
import {
  MESSAGE_RETENTION_MS,
  computeExpiresAtMillis,
  extractStorageObjectPath,
} from "../lib/utils.js";

test("computeExpiresAtMillis adds exactly 15 days", () => {
  const sentAt = 1_700_000_000_000;
  assert.equal(computeExpiresAtMillis(sentAt), sentAt + 15 * 24 * 60 * 60 * 1000);
  assert.equal(MESSAGE_RETENTION_MS, 1_296_000_000);
});

test("extractStorageObjectPath parses Firebase download URL and gs:// URI", () => {
  const downloadUrl =
    "https://firebasestorage.googleapis.com/v0/b/connectpay-78ce0.firebasestorage.app/o/chatMedia%2Fa_b%2Fphoto.jpg?alt=media&token=123";
  assert.equal(extractStorageObjectPath(downloadUrl), "chatMedia/a_b/photo.jpg");

  assert.equal(
    extractStorageObjectPath("gs://connectpay-78ce0.firebasestorage.app/chatMedia/a_b/photo.jpg"),
    "chatMedia/a_b/photo.jpg"
  );
  assert.equal(extractStorageObjectPath("not-a-url"), null);
});
