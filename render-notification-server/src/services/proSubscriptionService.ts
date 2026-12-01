import { randomUUID } from "node:crypto";
import { FieldValue, Firestore, Timestamp, getFirestore } from "firebase-admin/firestore";
import { getMessaging } from "firebase-admin/messaging";
import {
  CHANNEL_ACCOUNT,
  HttpError,
  buildHighPriorityDataMulticastMessage,
} from "./chatNotificationCore";
import {
  ensureInAppNotificationCreated,
  pruneInvalidTokenRefs,
} from "./chatNotificationService";
import { sendOneSignalNotification } from "./oneSignalService";
import {
  PRO_CURRENCY_CODE,
  PRO_DURATION_DAYS,
  PRO_PLAN_ID,
  PRO_PLAN_NAME,
  PRO_PRICE_DISPLAY,
  PRO_PRICE_MINOR,
  PRO_QR_EXPIRY_MS,
  ProPaymentRecordStatus,
  ResolvedSubscriptionState,
  buildHostedProPaymentUrl,
  computeProActivation,
  escapeHtml,
  formatUtcDateDisplay,
  isValidProPaymentId,
  resolveEffectiveSubscriptionState,
} from "./proSubscriptionCore";

export interface ProServiceDeps {
  db?: Firestore;
  now?: () => number;
  baseUrl?: string;
  skipNotifications?: boolean;
}

export interface CreateProPaymentResult {
  paymentId: string;
  paymentUrl: string;
  plan: string;
  planName: string;
  amountMinor: number;
  priceDisplay: string;
  currencyCode: string;
  durationDays: number;
  status: "PENDING";
  isDemoPayment: true;
  createdAtMillis: number;
  expiresAtMillis: number;
}

export interface ProPaymentDetailsResult {
  paymentId: string;
  uid: string;
  accountName: string;
  planName: string;
  amountMinor: number;
  priceDisplay: string;
  currencyCode: string;
  durationDays: number;
  status: ProPaymentRecordStatus;
  isDemoPayment: true;
  createdAtMillis: number;
  expiresAtMillis: number;
  completedAtMillis: number | null;
  transactionId: string | null;
  subscriptionExpiresAtMillis: number | null;
}

export interface CompleteProPaymentResult {
  ok: boolean;
  alreadyCompleted: boolean;
  paymentId: string;
  transactionId: string;
  status: "COMPLETED";
  isRenewal: boolean;
  amountMinor: number;
  priceDisplay: string;
  planName: string;
  subscriptionStatus: "ACTIVE";
  subscriptionStartedAtMillis: number;
  subscriptionExpiresAtMillis: number;
}

export interface ProStatusApiResult extends ResolvedSubscriptionState {
  planName: string;
  priceMinor: number;
  priceDisplay: string;
  durationDays: number;
}

function readTimestampMillis(raw: unknown): number | null {
  if (raw instanceof Timestamp) return raw.toMillis();
  if (raw && typeof raw === "object" && "toMillis" in raw && typeof (raw as { toMillis: () => number }).toMillis === "function") {
    return (raw as { toMillis: () => number }).toMillis();
  }
  if (typeof raw === "number" && Number.isFinite(raw)) return raw;
  return null;
}

export async function createProPaymentServer(
  params: { uid: string; baseUrl?: string },
  deps?: ProServiceDeps
): Promise<CreateProPaymentResult> {
  if (!params.uid) {
    throw new HttpError(401, "Authentication is required.");
  }
  const db = deps?.db ?? getFirestore();
  const now = deps?.now ?? Date.now;
  const nowMillis = now();
  const expiresAtMillis = nowMillis + PRO_QR_EXPIRY_MS;

  const userSnap = await db.collection("users").doc(params.uid).get();
  const username = ((userSnap.get("username") as string | undefined) || "ConnectPay User").trim();

  const paymentId = `pro_${randomUUID().replace(/-/g, "").slice(0, 16)}`;
  const paymentRef = db.collection("proPayments").doc(paymentId);

  await paymentRef.set({
    paymentId,
    uid: params.uid,
    accountName: username,
    plan: PRO_PLAN_ID,
    planName: PRO_PLAN_NAME,
    amountMinor: PRO_PRICE_MINOR,
    currencyCode: PRO_CURRENCY_CODE,
    durationDays: PRO_DURATION_DAYS,
    status: "PENDING",
    paymentType: "DEMO",
    isDemoPayment: true,
    transactionId: null,
    createdAt: Timestamp.fromMillis(nowMillis),
    expiresAt: Timestamp.fromMillis(expiresAtMillis),
    completedAt: null,
    updatedAt: FieldValue.serverTimestamp(),
  });

  const resolvedBaseUrl =
    (params.baseUrl || deps?.baseUrl || process.env.PUBLIC_BACKEND_URL || "https://connectpay.onrender.com").trim();

  return {
    paymentId,
    paymentUrl: buildHostedProPaymentUrl(resolvedBaseUrl, paymentId),
    plan: PRO_PLAN_ID,
    planName: PRO_PLAN_NAME,
    amountMinor: PRO_PRICE_MINOR,
    priceDisplay: PRO_PRICE_DISPLAY,
    currencyCode: PRO_CURRENCY_CODE,
    durationDays: PRO_DURATION_DAYS,
    status: "PENDING",
    isDemoPayment: true,
    createdAtMillis: nowMillis,
    expiresAtMillis,
  };
}

export async function getProPaymentDetailsServer(
  paymentId: unknown,
  deps?: ProServiceDeps
): Promise<ProPaymentDetailsResult> {
  if (!isValidProPaymentId(paymentId)) {
    throw new HttpError(400, "Invalid payment reference ID.");
  }
  const cleanId = paymentId.trim();
  const db = deps?.db ?? getFirestore();
  const nowMillis = (deps?.now ?? Date.now)();

  const paymentRef = db.collection("proPayments").doc(cleanId);
  const snap = await paymentRef.get();
  if (!snap.exists) {
    throw new HttpError(404, "Demo payment request not found.");
  }

  const data = snap.data() || {};
  const createdAtMillis = readTimestampMillis(data.createdAt) ?? nowMillis;
  const expiresAtMillis = readTimestampMillis(data.expiresAt) ?? (createdAtMillis + PRO_QR_EXPIRY_MS);
  const completedAtMillis = readTimestampMillis(data.completedAt);
  let status = (typeof data.status === "string" ? data.status.toUpperCase() : "PENDING") as ProPaymentRecordStatus;

  if (status === "PENDING" && nowMillis > expiresAtMillis) {
    status = "EXPIRED";
    await paymentRef
      .update({ status: "EXPIRED", updatedAt: FieldValue.serverTimestamp() })
      .catch(() => undefined);
  }

  return {
    paymentId: cleanId,
    uid: String(data.uid || ""),
    accountName: String(data.accountName || "ConnectPay User"),
    planName: String(data.planName || PRO_PLAN_NAME),
    amountMinor: Number(data.amountMinor ?? PRO_PRICE_MINOR),
    priceDisplay: PRO_PRICE_DISPLAY,
    currencyCode: String(data.currencyCode || PRO_CURRENCY_CODE),
    durationDays: Number(data.durationDays ?? PRO_DURATION_DAYS),
    status,
    isDemoPayment: true,
    createdAtMillis,
    expiresAtMillis,
    completedAtMillis,
    transactionId: typeof data.transactionId === "string" ? data.transactionId : null,
    subscriptionExpiresAtMillis: readTimestampMillis(data.subscriptionExpiresAt),
  };
}

export async function completeProPaymentServer(
  params: { paymentId: unknown; authenticatedUid?: string },
  deps?: ProServiceDeps
): Promise<CompleteProPaymentResult> {
  if (!isValidProPaymentId(params.paymentId)) {
    throw new HttpError(400, "Invalid payment reference ID.");
  }
  const cleanId = params.paymentId.trim();
  const db = deps?.db ?? getFirestore();
  const nowMillis = (deps?.now ?? Date.now)();

  const paymentRef = db.collection("proPayments").doc(cleanId);
  const txId = `pro_tx_${cleanId}`;
  const txRef = db.collection("transactions").doc(txId);

  let targetUid = "";
  const txResult = await db.runTransaction(async (tx) => {
    const paymentSnap = await tx.get(paymentRef);
    if (!paymentSnap.exists) {
      throw new HttpError(404, "Demo payment request not found.");
    }
    const pData = paymentSnap.data() || {};
    const ownerUid = typeof pData.uid === "string" ? pData.uid.trim() : "";
    if (!ownerUid) {
      throw new HttpError(400, "Payment request is missing an account owner.");
    }
    if (params.authenticatedUid && params.authenticatedUid !== ownerUid) {
      throw new HttpError(403, "Forbidden: payment request belongs to another user.");
    }
    targetUid = ownerUid;

    const amountMinor = Number(pData.amountMinor ?? 0);
    if (amountMinor !== PRO_PRICE_MINOR) {
      throw new HttpError(400, "Invalid demo subscription amount.");
    }

    const rawStatus = typeof pData.status === "string" ? pData.status.toUpperCase() : "PENDING";
    if (rawStatus === "COMPLETED") {
      const userSnap = await tx.get(db.collection("users").doc(ownerUid));
      return {
        alreadyCompleted: true,
        isRenewal: pData.isRenewal === true,
        startedAtMillis:
          readTimestampMillis(userSnap.get("subscriptionStartedAt")) ?? nowMillis,
        expiresAtMillis:
          readTimestampMillis(pData.subscriptionExpiresAt) ??
          readTimestampMillis(userSnap.get("subscriptionExpiresAt")) ??
          (nowMillis + PRO_DURATION_DAYS * 86_400_000),
      };
    }

    const expiresAtMillis = readTimestampMillis(pData.expiresAt) ?? 0;
    if (rawStatus === "EXPIRED" || (expiresAtMillis > 0 && nowMillis > expiresAtMillis)) {
      tx.update(paymentRef, {
        status: "EXPIRED",
        updatedAt: FieldValue.serverTimestamp(),
      });
      throw new HttpError(410, "This QR payment request has expired. Generate a new QR code in ConnectPay.");
    }
    if (rawStatus !== "PENDING") {
      throw new HttpError(400, `Payment request cannot be completed in status ${rawStatus}.`);
    }

    const userRef = db.collection("users").doc(ownerUid);
    const [userSnap, existingTxSnap] = await Promise.all([
      tx.get(userRef),
      tx.get(txRef),
    ]);

    const activation = computeProActivation(
      userSnap.exists
        ? {
            subscriptionPlan: userSnap.get("subscriptionPlan") as string | undefined,
            subscriptionStatus: userSnap.get("subscriptionStatus") as string | undefined,
            subscriptionStartedAtMillis: readTimestampMillis(userSnap.get("subscriptionStartedAt")),
            subscriptionExpiresAtMillis: readTimestampMillis(userSnap.get("subscriptionExpiresAt")),
            lastPaymentId: userSnap.get("lastPaymentId") as string | undefined,
          }
        : undefined,
      nowMillis
    );

    const startedTs = Timestamp.fromMillis(activation.startedAtMillis);
    const expiresTs = Timestamp.fromMillis(activation.expiresAtMillis);
    const completedTs = Timestamp.fromMillis(nowMillis);

    tx.set(
      userRef,
      {
        subscriptionPlan: activation.plan,
        subscriptionStatus: activation.status,
        subscriptionStartedAt: startedTs,
        subscriptionExpiresAt: expiresTs,
        lastPaymentId: cleanId,
      },
      { merge: true }
    );

    tx.update(paymentRef, {
      status: "COMPLETED",
      transactionId: txId,
      isRenewal: activation.isRenewal,
      completedAt: completedTs,
      subscriptionStartedAt: startedTs,
      subscriptionExpiresAt: expiresTs,
      updatedAt: FieldValue.serverTimestamp(),
    });

    if (!existingTxSnap.exists) {
      tx.set(txRef, {
        userId: ownerUid,
        type: "PRO_SUBSCRIPTION",
        senderId: ownerUid,
        receiverId: "CONNECTPAY_PRO",
        participantIds: [ownerUid],
        amountMinor: PRO_PRICE_MINOR,
        currencyCode: PRO_CURRENCY_CODE,
        status: "COMPLETED",
        isTestTransaction: true,
        paymentId: cleanId,
        description: activation.isRenewal
          ? "ConnectPay Pro Renewal (+30 Days) — DEMO PAYMENT"
          : "ConnectPay Pro (30 Days) — DEMO PAYMENT",
        createdAt: FieldValue.serverTimestamp(),
      });
    }

    return {
      alreadyCompleted: false,
      isRenewal: activation.isRenewal,
      startedAtMillis: activation.startedAtMillis,
      expiresAtMillis: activation.expiresAtMillis,
    };
  });

  if (!txResult.alreadyCompleted && !deps?.skipNotifications && targetUid) {
    void dispatchProActivatedNotification(db, targetUid, cleanId, txResult.expiresAtMillis, txResult.isRenewal)
      .catch((err) => {
        console.warn("Pro activation notification skipped safely", {
          paymentId: cleanId,
          uid: targetUid,
          error: err instanceof Error ? err.message : String(err),
        });
      });
  }

  return {
    ok: !txResult.alreadyCompleted,
    alreadyCompleted: txResult.alreadyCompleted,
    paymentId: cleanId,
    transactionId: txId,
    status: "COMPLETED",
    isRenewal: txResult.isRenewal,
    amountMinor: PRO_PRICE_MINOR,
    priceDisplay: PRO_PRICE_DISPLAY,
    planName: PRO_PLAN_NAME,
    subscriptionStatus: "ACTIVE",
    subscriptionStartedAtMillis: txResult.startedAtMillis,
    subscriptionExpiresAtMillis: txResult.expiresAtMillis,
  };
}

export async function getProStatusServer(
  uid: string,
  deps?: ProServiceDeps
): Promise<ProStatusApiResult> {
  if (!uid) {
    throw new HttpError(401, "Authentication is required.");
  }
  const db = deps?.db ?? getFirestore();
  const nowMillis = (deps?.now ?? Date.now)();

  const userRef = db.collection("users").doc(uid);
  const userSnap = await userRef.get();
  const rawStatus = userSnap.exists
    ? (userSnap.get("subscriptionStatus") as string | undefined)
    : undefined;

  const resolved = resolveEffectiveSubscriptionState(
    userSnap.exists
      ? {
          subscriptionPlan: userSnap.get("subscriptionPlan") as string | undefined,
          subscriptionStatus: rawStatus,
          subscriptionStartedAtMillis: readTimestampMillis(userSnap.get("subscriptionStartedAt")),
          subscriptionExpiresAtMillis: readTimestampMillis(userSnap.get("subscriptionExpiresAt")),
          lastPaymentId: userSnap.get("lastPaymentId") as string | undefined,
        }
      : undefined,
    nowMillis
  );

  // Automatically downgrade expired Pro records back to FREE plan in Firestore while keeping payment history.
  if (userSnap.exists && rawStatus === "ACTIVE" && resolved.status === "EXPIRED") {
    await userRef
      .update({
        subscriptionPlan: "FREE",
        subscriptionStatus: "EXPIRED",
      })
      .catch(() => undefined);
  }

  return {
    ...resolved,
    planName: PRO_PLAN_NAME,
    priceMinor: PRO_PRICE_MINOR,
    priceDisplay: PRO_PRICE_DISPLAY,
    durationDays: PRO_DURATION_DAYS,
  };
}

async function dispatchProActivatedNotification(
  db: Firestore,
  uid: string,
  paymentId: string,
  expiresAtMillis: number,
  isRenewal: boolean
): Promise<void> {
  const notificationId = `pro_act_${paymentId}`;
  const title = isRenewal ? "ConnectPay Pro Renewed" : "ConnectPay Pro Activated";
  const body = `Your 30-day ConnectPay Pro demo subscription is active until ${formatUtcDateDisplay(expiresAtMillis)}.`;

  await ensureInAppNotificationCreated(db, uid, notificationId, {
    type: "ACCOUNT_ACTIVITY",
    title,
    body,
    relatedId: uid,
  });

  const [userDoc, tokensSnap] = await Promise.all([
    db.collection("users").doc(uid).get(),
    db.collection("users").doc(uid).collection("fcmTokens").get(),
  ]);
  if (userDoc.get("accountNotificationsEnabled") === false) return;

  void sendOneSignalNotification(
    {
      notificationId,
      type: "ACCOUNT_ACTIVITY",
      recipientUid: uid,
      title,
      message: body,
      relevantUserId: uid,
      relatedId: uid,
      deepLink: "connectpay://pro",
    },
    { db }
  ).catch(() => undefined);

  const validDocs = tokensSnap.docs.filter((d) => {
    const tok = (d.get("token") as string | undefined) || d.id;
    return typeof tok === "string" && tok.length > 0;
  });
  if (validDocs.length === 0) return;

  const response = await getMessaging().sendEachForMulticast(
    buildHighPriorityDataMulticastMessage({
      tokens: validDocs.map((d) => (d.get("token") as string | undefined) || d.id),
      title,
      body,
      data: {
        type: "ACCOUNT_ACTIVITY",
        notificationId,
        recipientUid: uid,
        title,
        body,
        deepLink: "connectpay://pro",
        channelId: CHANNEL_ACCOUNT,
      },
      collapseKey: notificationId,
    })
  );

  const invalidRefs = validDocs
    .filter((_, idx) => {
      const code = response.responses[idx]?.error?.code;
      return (
        !response.responses[idx]?.success &&
        (code === "messaging/registration-token-not-registered" ||
          code === "messaging/invalid-registration-token")
      );
    })
    .map((d) => d.ref);

  if (invalidRefs.length > 0) {
    await pruneInvalidTokenRefs(db, uid, invalidRefs).catch(() => undefined);
  }
}

/**
 * Renders the mobile-friendly hosted demo payment webpage opened when a user scans
 * the ConnectPay Pro QR code via Google Lens or any standard QR scanner.
 */
export function renderProPaymentWebpageHtml(params: {
  payment: ProPaymentDetailsResult;
  completion?: CompleteProPaymentResult;
  errorMessage?: string;
}): string {
  const { payment, completion, errorMessage } = params;
  const isCompleted = Boolean(completion) || payment.status === "COMPLETED";
  const isAlreadyCompleted = Boolean(completion?.alreadyCompleted);
  const isExpired = payment.status === "EXPIRED" && !isCompleted;

  const statusBadge = isCompleted
    ? `<span class="badge badge-success">${isAlreadyCompleted ? "ALREADY COMPLETED" : "PAYMENT SUCCESSFUL"}</span>`
    : isExpired
    ? `<span class="badge badge-danger">QR EXPIRED</span>`
    : `<span class="badge badge-demo">DEMO PAYMENT · PENDING</span>`;

  const actionArea = isCompleted
    ? `
      <div class="notice notice-success">
        <strong>${isAlreadyCompleted ? "Already Paid — Duplicate Blocked" : "Payment Successful!"}</strong>
        <p>${
          isAlreadyCompleted
            ? "This demo payment ID was already completed earlier. Your subscription was not extended twice."
            : "ConnectPay Pro is now active for your account. Return to the ConnectPay app — it will refresh automatically."
        }</p>
        <p class="meta">Transaction ID: <code>${escapeHtml(completion?.transactionId || payment.transactionId || "—")}</code></p>
        <p class="meta">Pro valid until: <strong>${escapeHtml(
          formatUtcDateDisplay(completion?.subscriptionExpiresAtMillis ?? payment.subscriptionExpiresAtMillis)
        )}</strong></p>
      </div>
    `
    : isExpired
    ? `
      <div class="notice notice-danger">
        <strong>QR Payment Request Expired</strong>
        <p>${escapeHtml(errorMessage || "This demo QR request has expired. Please open ConnectPay and tap Get Pro to generate a fresh QR.")}</p>
      </div>
    `
    : `
      ${
        errorMessage
          ? `<div class="notice notice-danger"><strong>Unable to Complete</strong><p>${escapeHtml(errorMessage)}</p></div>`
          : ""
      }
      <form method="POST" action="/api/pro/complete-payment">
        <input type="hidden" name="paymentId" value="${escapeHtml(payment.paymentId)}" />
        <input type="hidden" name="responseMode" value="html" />
        <button type="submit" class="btn-primary">Complete Demo Payment (₹1)</button>
      </form>
    `;

  return `<!DOCTYPE html>
<html lang="en">
<head>
  <meta charset="utf-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1.0" />
  <title>ConnectPay Pro — Demo Payment</title>
  <style>
    * { box-sizing: border-box; }
    body {
      margin: 0;
      padding: 20px 16px;
      font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif;
      background: linear-gradient(160deg, #0F294A 0%, #1D4ED8 100%);
      min-height: 100vh;
      display: flex;
      align-items: center;
      justify-content: center;
      color: #0F172A;
    }
    .card {
      width: 100%;
      max-width: 420px;
      background: #FFFFFF;
      border-radius: 20px;
      padding: 24px 20px;
      box-shadow: 0 20px 45px rgba(15, 23, 42, 0.28);
    }
    .brand {
      display: flex;
      align-items: center;
      justify-content: space-between;
      margin-bottom: 16px;
    }
    .brand-name {
      font-size: 20px;
      font-weight: 800;
      color: #0F294A;
      letter-spacing: -0.3px;
    }
    .badge {
      display: inline-block;
      padding: 4px 10px;
      border-radius: 999px;
      font-size: 11px;
      font-weight: 700;
      letter-spacing: 0.4px;
    }
    .badge-demo { background: #EEF2FF; color: #3730A3; }
    .badge-success { background: #DCFCE7; color: #166534; }
    .badge-danger { background: #FEE2E2; color: #991B1B; }
    .plan-box {
      background: #F8FAFC;
      border: 1px solid #E2E8F0;
      border-radius: 14px;
      padding: 16px;
      margin-bottom: 16px;
    }
    .price-row {
      display: flex;
      align-items: baseline;
      justify-content: space-between;
      margin-bottom: 10px;
    }
    .plan-title { font-size: 18px; font-weight: 700; color: #0F294A; }
    .price { font-size: 28px; font-weight: 800; color: #4338CA; }
    .details {
      display: grid;
      gap: 8px;
      font-size: 13px;
      color: #475569;
      border-top: 1px solid #E2E8F0;
      padding-top: 10px;
    }
    .row { display: flex; justify-content: space-between; gap: 12px; }
    .row strong { color: #0F172A; text-align: right; word-break: break-all; }
    .btn-primary {
      width: 100%;
      border: none;
      border-radius: 12px;
      padding: 15px 18px;
      font-size: 16px;
      font-weight: 700;
      color: #FFFFFF;
      background: linear-gradient(135deg, #0F294A 0%, #4338CA 100%);
      cursor: pointer;
    }
    .btn-primary:active { opacity: 0.9; }
    .notice {
      border-radius: 12px;
      padding: 14px;
      font-size: 14px;
      line-height: 1.45;
    }
    .notice p { margin: 6px 0 0; }
    .notice .meta { font-size: 12px; word-break: break-all; }
    .notice-success { background: #ECFDF5; border: 1px solid #A7F3D0; color: #065F46; }
    .notice-danger { background: #FEF2F2; border: 1px solid #FECACA; color: #991B1B; margin-bottom: 12px; }
    .disclaimer {
      margin-top: 16px;
      padding-top: 12px;
      border-top: 1px dashed #CBD5E1;
      text-align: center;
      font-size: 12px;
      color: #64748B;
    }
    code {
      background: rgba(15, 23, 42, 0.08);
      padding: 2px 5px;
      border-radius: 5px;
      font-size: 12px;
    }
  </style>
</head>
<body>
  <main class="card">
    <div class="brand">
      <span class="brand-name">ConnectPay</span>
      ${statusBadge}
    </div>
    <section class="plan-box">
      <div class="price-row">
        <span class="plan-title">${escapeHtml(payment.planName)}</span>
        <span class="price">${escapeHtml(payment.priceDisplay)}</span>
      </div>
      <div class="details">
        <div class="row"><span>Account</span><strong>${escapeHtml(payment.accountName)}</strong></div>
        <div class="row"><span>Subscription duration</span><strong>${payment.durationDays} days</strong></div>
        <div class="row"><span>Payment type</span><strong>DEMO PAYMENT</strong></div>
        <div class="row"><span>Reference ID</span><strong>${escapeHtml(payment.paymentId)}</strong></div>
      </div>
    </section>
    ${actionArea}
    <p class="disclaimer">
      This is a simulated demo payment. No real money is transferred.
    </p>
  </main>
</body>
</html>`;
}
