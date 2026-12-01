export const PRO_PLAN_ID = "CONNECTPAY_PRO";
export const FREE_PLAN_ID = "FREE";
export const PRO_PLAN_NAME = "ConnectPay Pro";
export const PRO_PRICE_MINOR = 100; // ₹1.00 in paise
export const PRO_PRICE_DISPLAY = "₹1";
export const PRO_CURRENCY_CODE = "INR";
export const PRO_DURATION_DAYS = 30;
export const DAY_MS = 24 * 60 * 60 * 1000;
export const PRO_DURATION_MS = PRO_DURATION_DAYS * DAY_MS;
export const PRO_QR_EXPIRY_MS = 15 * 60 * 1000; // 15 minutes

const PAYMENT_ID_PATTERN = /^[A-Za-z0-9_-]{8,64}$/;

export type EffectiveSubscriptionStatus = "FREE" | "ACTIVE" | "EXPIRED";
export type ProPaymentRecordStatus = "PENDING" | "COMPLETED" | "EXPIRED" | "FAILED";

export interface ExistingSubscriptionInput {
  subscriptionPlan?: string | null;
  subscriptionStatus?: string | null;
  subscriptionStartedAtMillis?: number | null;
  subscriptionExpiresAtMillis?: number | null;
  lastPaymentId?: string | null;
}

export interface ResolvedSubscriptionState {
  plan: typeof PRO_PLAN_ID | typeof FREE_PLAN_ID;
  status: EffectiveSubscriptionStatus;
  isProActive: boolean;
  startedAtMillis: number | null;
  expiresAtMillis: number | null;
  remainingDays: number;
  lastPaymentId: string | null;
}

export interface ComputedProActivation {
  plan: typeof PRO_PLAN_ID;
  status: "ACTIVE";
  startedAtMillis: number;
  expiresAtMillis: number;
  isRenewal: boolean;
}

export function isValidProPaymentId(paymentId: unknown): paymentId is string {
  return typeof paymentId === "string" && PAYMENT_ID_PATTERN.test(paymentId.trim());
}

/**
 * Resolves the effective subscription state at `nowMillis`:
 * - Active subscriptions whose expiry is in the past automatically resolve to EXPIRED (Free access).
 * - Preserves `lastPaymentId` and expiry timestamps for history clarity.
 */
export function resolveEffectiveSubscriptionState(
  existing: ExistingSubscriptionInput | undefined,
  nowMillis: number = Date.now()
): ResolvedSubscriptionState {
  const startedAtMillis =
    typeof existing?.subscriptionStartedAtMillis === "number" &&
    Number.isFinite(existing.subscriptionStartedAtMillis) &&
    existing.subscriptionStartedAtMillis > 0
      ? existing.subscriptionStartedAtMillis
      : null;

  const expiresAtMillis =
    typeof existing?.subscriptionExpiresAtMillis === "number" &&
    Number.isFinite(existing.subscriptionExpiresAtMillis) &&
    existing.subscriptionExpiresAtMillis > 0
      ? existing.subscriptionExpiresAtMillis
      : null;

  const lastPaymentId =
    typeof existing?.lastPaymentId === "string" && existing.lastPaymentId.trim().length > 0
      ? existing.lastPaymentId.trim()
      : null;

  const rawStatus = (existing?.subscriptionStatus || "").trim().toUpperCase();

  if (expiresAtMillis !== null && expiresAtMillis > nowMillis && rawStatus === "ACTIVE") {
    const remainingDays = Math.max(1, Math.ceil((expiresAtMillis - nowMillis) / DAY_MS));
    return {
      plan: PRO_PLAN_ID,
      status: "ACTIVE",
      isProActive: true,
      startedAtMillis,
      expiresAtMillis,
      remainingDays,
      lastPaymentId,
    };
  }

  if (expiresAtMillis !== null && (rawStatus === "ACTIVE" || rawStatus === "EXPIRED")) {
    return {
      plan: FREE_PLAN_ID,
      status: "EXPIRED",
      isProActive: false,
      startedAtMillis,
      expiresAtMillis,
      remainingDays: 0,
      lastPaymentId,
    };
  }

  return {
    plan: FREE_PLAN_ID,
    status: "FREE",
    isProActive: false,
    startedAtMillis: null,
    expiresAtMillis: null,
    remainingDays: 0,
    lastPaymentId,
  };
}

/**
 * Computes activation timestamps:
 * - New or expired users receive `nowMillis + 30 days`.
 * - Currently active Pro users receive `existingExpiresAtMillis + 30 days` (no remaining days lost).
 */
export function computeProActivation(
  existing: ExistingSubscriptionInput | undefined,
  nowMillis: number = Date.now()
): ComputedProActivation {
  const resolved = resolveEffectiveSubscriptionState(existing, nowMillis);
  if (resolved.isProActive && resolved.expiresAtMillis !== null) {
    return {
      plan: PRO_PLAN_ID,
      status: "ACTIVE",
      startedAtMillis: resolved.startedAtMillis ?? nowMillis,
      expiresAtMillis: resolved.expiresAtMillis + PRO_DURATION_MS,
      isRenewal: true,
    };
  }

  return {
    plan: PRO_PLAN_ID,
    status: "ACTIVE",
    startedAtMillis: nowMillis,
    expiresAtMillis: nowMillis + PRO_DURATION_MS,
    isRenewal: false,
  };
}

export function buildHostedProPaymentUrl(baseUrl: string, paymentId: string): string {
  const cleanBase = baseUrl.trim().replace(/\/+$/, "");
  return `${cleanBase}/pro/pay/${encodeURIComponent(paymentId)}`;
}

export function escapeHtml(raw: string): string {
  return raw
    .replace(/&/g, "&amp;")
    .replace(/</g, "&lt;")
    .replace(/>/g, "&gt;")
    .replace(/"/g, "&quot;")
    .replace(/'/g, "&#39;");
}

export function formatUtcDateDisplay(millis: number | null | undefined): string {
  if (typeof millis !== "number" || !Number.isFinite(millis) || millis <= 0) {
    return "—";
  }
  return new Date(millis).toLocaleString("en-IN", {
    timeZone: "Asia/Kolkata",
    day: "2-digit",
    month: "short",
    year: "numeric",
    hour: "2-digit",
    minute: "2-digit",
  }) + " IST";
}
