export const CURRENCY_CODE = "INR";
export const DEFAULT_DEMO_STARTING_BALANCE_MINOR = 500_000; // ₹5,000.00 in paise
export const MAX_TRANSFER_MINOR = 10_000_000_00; // ₹10,000,000.00
export const DEFAULT_NEW_ACCOUNT_CUTOFF_ISO = "2026-11-29T09:00:00.000Z";

export interface TransferValidationInput {
  senderId: string;
  receiverId: unknown;
  amountMinor: unknown;
  idempotencyKey: unknown;
}

export interface ValidatedTransferInput {
  senderId: string;
  receiverId: string;
  amountMinor: number;
  idempotencyKey: string;
  idempotencyDocId: string;
}

/**
 * Determines whether an account with missing Firestore wallet data is a genuinely new
 * account eligible for the ₹5,000 welcome credit, versus an existing pre-reset account
 * whose wallet record was lost when Firestore was recreated.
 */
export function isEligibleForWelcomeCredit(
  authCreationMillis: number | null | undefined,
  cutoffMillis: number
): boolean {
  if (typeof authCreationMillis !== "number" || !Number.isFinite(authCreationMillis)) {
    return false;
  }
  return authCreationMillis >= cutoffMillis;
}

export function validateTransferInput(input: TransferValidationInput): ValidatedTransferInput {
  if (!input.senderId) {
    throw new Error("UNAUTHENTICATED");
  }
  if (typeof input.receiverId !== "string" || input.receiverId.trim().length === 0) {
    throw new Error("INVALID_RECEIVER");
  }
  const receiverId = input.receiverId.trim();
  if (receiverId === input.senderId) {
    throw new Error("SELF_TRANSFER");
  }
  if (
    typeof input.amountMinor !== "number" ||
    !Number.isSafeInteger(input.amountMinor) ||
    input.amountMinor <= 0 ||
    input.amountMinor > MAX_TRANSFER_MINOR
  ) {
    throw new Error("INVALID_AMOUNT");
  }
  if (
    typeof input.idempotencyKey !== "string" ||
    input.idempotencyKey.trim().length < 8 ||
    input.idempotencyKey.trim().length > 128
  ) {
    throw new Error("INVALID_IDEMPOTENCY_KEY");
  }
  const cleanKey = input.idempotencyKey.trim().replace(/[^a-zA-Z0-9_-]/g, "_");
  return {
    senderId: input.senderId,
    receiverId,
    amountMinor: input.amountMinor,
    idempotencyKey: input.idempotencyKey.trim(),
    idempotencyDocId: `${input.senderId}_${cleanKey}`,
  };
}

export function computeTransferBalances(
  senderBalanceMinor: number,
  receiverBalanceMinor: number,
  amountMinor: number
): { newSenderBalanceMinor: number; newReceiverBalanceMinor: number } {
  if (senderBalanceMinor < amountMinor) {
    throw new Error("INSUFFICIENT_BALANCE");
  }
  return {
    newSenderBalanceMinor: senderBalanceMinor - amountMinor,
    newReceiverBalanceMinor: receiverBalanceMinor + amountMinor,
  };
}

export function formatMinorCurrency(amountMinor: number, _currencyCode = CURRENCY_CODE): string {
  const abs = Math.abs(amountMinor);
  const major = Math.floor(abs / 100);
  const paise = abs % 100;
  const formattedMajor = major.toLocaleString("en-IN");
  const sign = amountMinor < 0 ? "-" : "";
  return `${sign}₹${formattedMajor}.${paise.toString().padStart(2, "0")}`;
}
