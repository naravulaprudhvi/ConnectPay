export const REQUEST_VALIDITY_MINUTES = 10;
export const REQUEST_VALIDITY_MS = REQUEST_VALIDITY_MINUTES * 60 * 1000;

export type RequestMode = "EQUAL_SPLIT" | "FLEXIBLE";

/**
 * Splits `totalAmountMinor` evenly in paise among `participantIds`, distributing
 * remainder paise (+1) to the first `totalAmountMinor % n` participants so
 * the exact sum always equals `totalAmountMinor`.
 */
export function calculateEqualSplit(
  totalAmountMinor: number,
  participantIds: string[]
): Record<string, number> {
  if (!Number.isSafeInteger(totalAmountMinor) || totalAmountMinor <= 0) {
    throw new Error("INVALID_AMOUNT");
  }
  if (!Array.isArray(participantIds) || participantIds.length === 0) {
    throw new Error("INVALID_PARTICIPANTS");
  }
  const n = participantIds.length;
  if (totalAmountMinor < n) {
    throw new Error("AMOUNT_TOO_SMALL_TO_SPLIT");
  }
  const base = Math.floor(totalAmountMinor / n);
  const remainder = totalAmountMinor % n;
  const shares: Record<string, number> = {};
  participantIds.forEach((uid, idx) => {
    shares[uid] = base + (idx < remainder ? 1 : 0);
  });
  return shares;
}

/**
 * Parses an opaque ConnectPay QR payload (`connectpay://pay?requestId=<id>`)
 * or raw request ID into a validated requestId, returning null if invalid.
 */
export function parseQrRequestId(rawPayload: string): string | null {
  if (typeof rawPayload !== "string") return null;
  const trimmed = rawPayload.trim();
  if (!trimmed) return null;

  if (trimmed.startsWith("connectpay://")) {
    try {
      const url = new URL(trimmed);
      if (url.hostname !== "pay") return null;
      const reqId = url.searchParams.get("requestId")?.trim() ?? "";
      return /^[A-Za-z0-9_-]{8,64}$/.test(reqId) ? reqId : null;
    } catch {
      return null;
    }
  }

  return /^[A-Za-z0-9_-]{8,64}$/.test(trimmed) ? trimmed : null;
}

export function isRequestExpired(expiresAtMillis: number, nowMillis: number): boolean {
  return nowMillis > expiresAtMillis;
}
