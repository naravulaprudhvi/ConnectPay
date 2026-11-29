export const CURRENCY_CODE = "DEMO";
export const MAX_TRANSFER_MINOR = 10_000_000_00; // 10,000,000.00 DEMO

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

export function formatMinorCurrency(amountMinor: number, currencyCode = CURRENCY_CODE): string {
  const major = Math.floor(Math.abs(amountMinor) / 100);
  const cents = Math.abs(amountMinor) % 100;
  const formattedMajor = major.toLocaleString("en-US");
  return `${formattedMajor}.${cents.toString().padStart(2, "0")} ${currencyCode}`;
}
