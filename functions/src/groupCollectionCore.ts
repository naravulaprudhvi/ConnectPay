import { createHmac, timingSafeEqual } from "node:crypto";
import { MAX_TRANSFER_MINOR } from "./walletCore";

export type CollectionVisibility = "OPEN_LINK" | "INVITED_ONLY";
export type ContributorPrivacy = "CREATOR_ONLY" | "PUBLIC_FIRST_NAME";
export type CollectionStatus = "ACTIVE" | "COMPLETED" | "EXPIRED" | "CANCELLED";

export const ALLOWED_CATEGORIES = [
  "General",
  "Event",
  "Trip",
  "Donation",
  "Birthday",
  "Charity",
  "Community",
] as const;

export const MIN_COLLECTION_DEADLINE_MS = 5 * 60 * 1000; // 5 minutes
export const MAX_COLLECTION_DEADLINE_MS = 90 * 24 * 60 * 60 * 1000; // 90 days
export const DEFAULT_COLLECTION_DEADLINE_MS = 7 * 24 * 60 * 60 * 1000; // 7 days

const COLLECTION_ID_REGEX = /^[A-Za-z0-9_-]{8,64}$/;
const UID_REGEX = /^[A-Za-z0-9_-]{3,128}$/;
const TOKEN_HEX_REGEX = /^[a-f0-9]{16,64}$/i;
export const MIN_QR_SIGNING_SECRET_LENGTH = 32;

export function getQrSigningSecret(): string {
  const secret = process.env.QR_SIGNING_SECRET?.trim() ?? "";
  if (
    secret.length < MIN_QR_SIGNING_SECRET_LENGTH ||
    /replace|changeme|placeholder|example/i.test(secret)
  ) {
    throw new Error("QR_SIGNING_SECRET_NOT_CONFIGURED");
  }
  return secret;
}

export function signCollectionQrToken(
  collectionId: string,
  secret: string = getQrSigningSecret()
): string {
  return createHmac("sha256", secret)
    .update(`connectpay:collect:v1:${collectionId}`)
    .digest("hex")
    .slice(0, 24);
}

export function verifyCollectionQrToken(
  collectionId: string,
  providedToken: string | null | undefined,
  secret: string = getQrSigningSecret()
): boolean {
  if (!providedToken || !TOKEN_HEX_REGEX.test(providedToken)) {
    return false;
  }
  const expected = signCollectionQrToken(collectionId, secret);
  const a = Buffer.from(expected.toLowerCase(), "utf8");
  const b = Buffer.from(providedToken.trim().toLowerCase(), "utf8");
  return a.length === b.length && timingSafeEqual(a, b);
}

export function buildCollectionQrPayload(collectionId: string, qrToken: string): string {
  return `connectpay://collect?id=${encodeURIComponent(collectionId)}&t=${encodeURIComponent(qrToken)}`;
}

export function buildCollectionShareUrl(collectionId: string, qrToken?: string): string {
  const base = `https://connectpay.app/collect/${encodeURIComponent(collectionId)}`;
  return qrToken ? `${base}?t=${encodeURIComponent(qrToken)}` : base;
}

export interface ParsedCollectionQr {
  collectionId: string;
  qrToken: string | null;
  requiresTokenVerification: boolean;
}

export function parseCollectionQrPayload(rawPayload: string): ParsedCollectionQr | null {
  if (typeof rawPayload !== "string") return null;
  const trimmed = rawPayload.trim();
  if (!trimmed) return null;

  if (trimmed.startsWith("connectpay://")) {
    try {
      const url = new URL(trimmed);
      if (url.hostname !== "collect") return null;
      const collectionId = url.searchParams.get("id")?.trim() ?? "";
      const token = url.searchParams.get("t")?.trim() || null;
      if (!COLLECTION_ID_REGEX.test(collectionId)) return null;
      return { collectionId, qrToken: token, requiresTokenVerification: true };
    } catch {
      return null;
    }
  }

  if (trimmed.startsWith("https://connectpay.app/collect/")) {
    try {
      const url = new URL(trimmed);
      const segments = url.pathname.split("/").filter(Boolean);
      if (segments.length !== 2 || segments[0] !== "collect") return null;
      const collectionId = decodeURIComponent(segments[1]).trim();
      const token = url.searchParams.get("t")?.trim() || null;
      if (!COLLECTION_ID_REGEX.test(collectionId)) return null;
      return { collectionId, qrToken: token, requiresTokenVerification: token !== null };
    } catch {
      return null;
    }
  }

  return COLLECTION_ID_REGEX.test(trimmed)
    ? { collectionId: trimmed, qrToken: null, requiresTokenVerification: false }
    : null;
}

export interface CreateCollectionInput {
  creatorId: string;
  title: unknown;
  description: unknown;
  category?: unknown;
  targetAmountMinor: unknown;
  suggestedAmountMinor?: unknown;
  expiresAtMillis?: unknown;
  visibility?: unknown;
  contributorPrivacy?: unknown;
  allowMultipleContributions?: unknown;
  conversationId?: unknown;
  invitedMemberIds?: unknown;
}

export interface ValidatedCreateCollectionInput {
  creatorId: string;
  title: string;
  description: string;
  category: string;
  targetAmountMinor: number;
  suggestedAmountMinor: number | null;
  expiresAtMillis: number;
  visibility: CollectionVisibility;
  contributorPrivacy: ContributorPrivacy;
  allowMultipleContributions: boolean;
  conversationId: string | null;
  invitedMemberIds: string[];
}

export function validateCreateCollectionInput(
  input: CreateCollectionInput,
  nowMillis: number = Date.now()
): ValidatedCreateCollectionInput {
  if (!input.creatorId) throw new Error("UNAUTHENTICATED");

  const title = typeof input.title === "string" ? input.title.trim() : "";
  if (title.length < 2 || title.length > 80) throw new Error("INVALID_TITLE");

  const description = typeof input.description === "string" ? input.description.trim() : "";
  if (description.length < 2 || description.length > 300) throw new Error("INVALID_DESCRIPTION");

  const rawCategory = typeof input.category === "string" ? input.category.trim() : "General";
  const category = (ALLOWED_CATEGORIES as readonly string[]).includes(rawCategory)
    ? rawCategory
    : "General";

  if (
    typeof input.targetAmountMinor !== "number" ||
    !Number.isSafeInteger(input.targetAmountMinor) ||
    input.targetAmountMinor <= 0 ||
    input.targetAmountMinor > MAX_TRANSFER_MINOR
  ) {
    throw new Error("INVALID_TARGET_AMOUNT");
  }

  let suggestedAmountMinor: number | null = null;
  if (input.suggestedAmountMinor !== undefined && input.suggestedAmountMinor !== null) {
    if (
      typeof input.suggestedAmountMinor !== "number" ||
      !Number.isSafeInteger(input.suggestedAmountMinor) ||
      input.suggestedAmountMinor <= 0 ||
      input.suggestedAmountMinor > input.targetAmountMinor
    ) {
      throw new Error("INVALID_SUGGESTED_AMOUNT");
    }
    suggestedAmountMinor = input.suggestedAmountMinor;
  }

  let expiresAtMillis = nowMillis + DEFAULT_COLLECTION_DEADLINE_MS;
  if (input.expiresAtMillis !== undefined && input.expiresAtMillis !== null) {
    if (
      typeof input.expiresAtMillis !== "number" ||
      !Number.isFinite(input.expiresAtMillis) ||
      input.expiresAtMillis < nowMillis + MIN_COLLECTION_DEADLINE_MS ||
      input.expiresAtMillis > nowMillis + MAX_COLLECTION_DEADLINE_MS
    ) {
      throw new Error("INVALID_DEADLINE");
    }
    expiresAtMillis = Math.round(input.expiresAtMillis);
  }

  const visibility: CollectionVisibility =
    input.visibility === "INVITED_ONLY" ? "INVITED_ONLY" : "OPEN_LINK";
  const contributorPrivacy: ContributorPrivacy =
    input.contributorPrivacy === "PUBLIC_FIRST_NAME" ? "PUBLIC_FIRST_NAME" : "CREATOR_ONLY";
  const allowMultipleContributions = input.allowMultipleContributions === true;

  const rawConversationId =
    typeof input.conversationId === "string" && input.conversationId.trim().length > 0
      ? input.conversationId.trim()
      : null;
  if (rawConversationId && !COLLECTION_ID_REGEX.test(rawConversationId)) {
    throw new Error("INVALID_CONVERSATION_ID");
  }
  const conversationId = rawConversationId;

  const invitedMemberIds = Array.isArray(input.invitedMemberIds)
    ? Array.from(
        new Set(
          input.invitedMemberIds
            .filter((x): x is string => typeof x === "string" && UID_REGEX.test(x.trim()))
            .map((x) => x.trim())
            .filter((uid) => uid !== input.creatorId)
        )
      )
    : [];

  if (visibility === "INVITED_ONLY" && invitedMemberIds.length === 0) {
    throw new Error("INVITED_MEMBERS_REQUIRED");
  }

  return {
    creatorId: input.creatorId,
    title,
    description,
    category,
    targetAmountMinor: input.targetAmountMinor,
    suggestedAmountMinor,
    expiresAtMillis,
    visibility,
    contributorPrivacy,
    allowMultipleContributions,
    conversationId,
    invitedMemberIds,
  };
}

export interface CollectionStateSnapshot {
  status: CollectionStatus;
  targetAmountMinor: number;
  collectedAmountMinor: number;
  remainingAmountMinor: number;
  contributorCount: number;
  contributionCount: number;
  expiresAtMillis: number;
  allowMultipleContributions: boolean;
}

export function computeCollectionContribution(params: {
  state: CollectionStateSnapshot;
  amountMinor: number;
  isFirstContributionByUser: boolean;
  nowMillis: number;
}): {
  newCollectedAmountMinor: number;
  newRemainingAmountMinor: number;
  newContributorCount: number;
  newContributionCount: number;
  newStatus: CollectionStatus;
} {
  const { state, amountMinor, isFirstContributionByUser, nowMillis } = params;

  if (state.status === "CANCELLED") throw new Error("COLLECTION_CANCELLED");
  if (state.status === "COMPLETED" || state.remainingAmountMinor <= 0) {
    throw new Error("COLLECTION_COMPLETED");
  }
  if (state.status === "EXPIRED" || nowMillis > state.expiresAtMillis) {
    throw new Error("COLLECTION_EXPIRED");
  }
  if (!state.allowMultipleContributions && !isFirstContributionByUser) {
    throw new Error("DUPLICATE_CONTRIBUTION_FORBIDDEN");
  }
  if (!Number.isSafeInteger(amountMinor) || amountMinor <= 0) {
    throw new Error("INVALID_AMOUNT");
  }
  if (amountMinor > state.remainingAmountMinor) {
    throw new Error("EXCEEDS_REMAINING_TARGET");
  }

  const newCollectedAmountMinor = state.collectedAmountMinor + amountMinor;
  const newRemainingAmountMinor = Math.max(0, state.remainingAmountMinor - amountMinor);
  const newContributorCount = state.contributorCount + (isFirstContributionByUser ? 1 : 0);
  const newContributionCount = state.contributionCount + 1;
  const newStatus: CollectionStatus = newRemainingAmountMinor === 0 ? "COMPLETED" : "ACTIVE";

  return {
    newCollectedAmountMinor,
    newRemainingAmountMinor,
    newContributorCount,
    newContributionCount,
    newStatus,
  };
}
