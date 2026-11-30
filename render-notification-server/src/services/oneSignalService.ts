import { randomUUID } from "node:crypto";
import { FieldValue, Firestore, getFirestore } from "firebase-admin/firestore";
import { DEFAULT_LOCK_TIMEOUT_MS, StoredDeliveryRecord, evaluateDeliveryClaim } from "./chatNotificationCore";
import {
  DEFAULT_ONESIGNAL_TIMEOUT_MS,
  ONESIGNAL_NOTIFICATIONS_ENDPOINT,
  OneSignalApiClassification,
  OneSignalEventInput,
  buildOneSignalNotificationRequest,
  classifyOneSignalApiResponse,
  preferenceFieldForNotificationType,
  resolveOneSignalEnvConfig,
} from "./oneSignalCore";

export type OneSignalDispatchOutcome =
  | "sent"
  | "not_configured"
  | "already_sent"
  | "in_flight"
  | "disabled_by_preference"
  | "unsubscribed"
  | "failed";

export interface OneSignalDispatchResult {
  notificationId: string;
  recipientUid: string;
  outcome: OneSignalDispatchOutcome;
  oneSignalNotificationId?: string;
  errorCode?: string;
}

export interface OneSignalServiceDeps {
  db?: Firestore;
  fetchImpl?: typeof fetch;
  now?: () => number;
  lockTimeoutMs?: number;
  timeoutMs?: number;
  env?: Record<string, string | undefined>;
}

function getOneSignalTimeoutMs(override?: number, env: Record<string, string | undefined> = process.env): number {
  if (typeof override === "number" && Number.isFinite(override) && override >= 500) {
    return override;
  }
  const parsed = Number(env.ONESIGNAL_REQUEST_TIMEOUT_MS);
  return Number.isFinite(parsed) && parsed >= 1_000 ? parsed : DEFAULT_ONESIGNAL_TIMEOUT_MS;
}

function getLockTimeoutMs(override?: number, env: Record<string, string | undefined> = process.env): number {
  if (typeof override === "number" && Number.isFinite(override) && override >= 50) {
    return override;
  }
  const parsed = Number(env.NOTIFICATION_LOCK_TIMEOUT_MS);
  return Number.isFinite(parsed) && parsed >= 5_000 ? parsed : DEFAULT_LOCK_TIMEOUT_MS;
}

/**
 * Dispatches a push notification through the OneSignal REST API using `external_id`
 * (Firebase UID), enforcing user notification preferences and fenced Firestore
 * transactional deduplication so retries never emit duplicate notifications.
 */
export async function sendOneSignalNotification(
  event: OneSignalEventInput,
  deps?: OneSignalServiceDeps
): Promise<OneSignalDispatchResult> {
  const env = deps?.env ?? process.env;
  const config = resolveOneSignalEnvConfig(env);
  if (!config.configured) {
    return {
      notificationId: event.notificationId,
      recipientUid: event.recipientUid,
      outcome: "not_configured",
    };
  }

  const db = deps?.db ?? getFirestore();
  const fetchImpl = deps?.fetchImpl ?? fetch;
  const now = deps?.now ?? Date.now;
  const lockTimeoutMs = getLockTimeoutMs(deps?.lockTimeoutMs, env);
  const timeoutMs = getOneSignalTimeoutMs(deps?.timeoutMs, env);

  const userDoc = await db.collection("users").doc(event.recipientUid).get();
  const prefField = preferenceFieldForNotificationType(event.type);
  if (userDoc.get(prefField) === false) {
    return {
      notificationId: event.notificationId,
      recipientUid: event.recipientUid,
      outcome: "disabled_by_preference",
    };
  }

  const deliveryRef = db.collection("notificationDeliveries").doc(`onesignal_${event.notificationId}`);
  const claim = await db.runTransaction(async (tx) => {
    const snap = await tx.get(deliveryRef);
    const existing = snap.exists ? (snap.data() as StoredDeliveryRecord) : undefined;
    const nowMillis = now();
    const decision = evaluateDeliveryClaim(existing, nowMillis, lockTimeoutMs, randomUUID());
    if (decision.action !== "claim") return decision;

    tx.set(
      deliveryRef,
      {
        provider: "onesignal",
        notificationId: event.notificationId,
        type: event.type,
        receiverId: event.recipientUid,
        status: "processing",
        lockOwnerId: decision.lockOwnerId,
        lockedAtMillis: nowMillis,
        attempts: decision.nextAttempts,
        updatedAt: FieldValue.serverTimestamp(),
      },
      { merge: true }
    );
    return decision;
  });

  if (claim.action === "skip_sent") {
    return { notificationId: event.notificationId, recipientUid: event.recipientUid, outcome: "already_sent" };
  }
  if (claim.action === "skip_in_flight") {
    return { notificationId: event.notificationId, recipientUid: event.recipientUid, outcome: "in_flight" };
  }

  const payload = buildOneSignalNotificationRequest(config.appId, event);
  let classification: OneSignalApiClassification;

  try {
    const response = await fetchImpl(ONESIGNAL_NOTIFICATIONS_ENDPOINT, {
      method: "POST",
      headers: {
        Authorization: `Key ${config.restApiKey}`,
        "Content-Type": "application/json; charset=utf-8",
      },
      body: JSON.stringify(payload),
      signal: AbortSignal.timeout(timeoutMs),
    });

    const parsedBody = await response.json().catch(() => ({}));
    classification = classifyOneSignalApiResponse(response.status, parsedBody);
  } catch (err) {
    const errName = err instanceof Error ? err.name : "ONESIGNAL_ERROR";
    await commitFencedOneSignalStatus({
      db,
      deliveryRef,
      expectedLockOwnerId: claim.lockOwnerId,
      status: "failed",
      errorCode: errName,
    }).catch(() => {});

    console.warn("OneSignal REST API call failed", {
      notificationId: event.notificationId,
      recipientUid: event.recipientUid,
      type: event.type,
      error: errName,
    });
    return {
      notificationId: event.notificationId,
      recipientUid: event.recipientUid,
      outcome: "failed",
      errorCode: errName,
    };
  }

  if (classification.ok) {
    const fenced = await commitFencedOneSignalStatus({
      db,
      deliveryRef,
      expectedLockOwnerId: claim.lockOwnerId,
      status: "sent",
      oneSignalNotificationId: classification.oneSignalNotificationId,
    });
    return {
      notificationId: event.notificationId,
      recipientUid: event.recipientUid,
      outcome: fenced,
      oneSignalNotificationId: classification.oneSignalNotificationId,
    };
  }

  await commitFencedOneSignalStatus({
    db,
    deliveryRef,
    expectedLockOwnerId: claim.lockOwnerId,
    status: "failed",
    errorCode: classification.outcome.toUpperCase(),
  }).catch(() => {});

  console.warn("OneSignal delivery did not succeed", {
    notificationId: event.notificationId,
    recipientUid: event.recipientUid,
    type: event.type,
    outcome: classification.outcome,
  });

  return {
    notificationId: event.notificationId,
    recipientUid: event.recipientUid,
    outcome: classification.outcome === "unsubscribed" ? "unsubscribed" : "failed",
    errorCode: classification.outcome.toUpperCase(),
  };
}

async function commitFencedOneSignalStatus(params: {
  db: Firestore;
  deliveryRef: FirebaseFirestore.DocumentReference;
  expectedLockOwnerId: string;
  status: "sent" | "failed";
  oneSignalNotificationId?: string;
  errorCode?: string;
}): Promise<OneSignalDispatchOutcome> {
  return params.db.runTransaction(async (tx) => {
    const snap = await tx.get(params.deliveryRef);
    const current = snap.exists ? (snap.data() as StoredDeliveryRecord) : undefined;
    if (!current || current.lockOwnerId !== params.expectedLockOwnerId) {
      if (current?.status === "sent") return "already_sent";
      if (current?.status === "processing") return "in_flight";
      return "failed";
    }

    if (params.status === "sent") {
      tx.update(params.deliveryRef, {
        status: "sent",
        oneSignalNotificationId: params.oneSignalNotificationId || null,
        lockOwnerId: FieldValue.delete(),
        lockedAtMillis: FieldValue.delete(),
        lastErrorCode: FieldValue.delete(),
        sentAt: FieldValue.serverTimestamp(),
        updatedAt: FieldValue.serverTimestamp(),
      });
      return "sent";
    }

    tx.update(params.deliveryRef, {
      status: "failed",
      lockOwnerId: FieldValue.delete(),
      lockedAtMillis: FieldValue.delete(),
      lastErrorCode: params.errorCode || "ONESIGNAL_FAILED",
      updatedAt: FieldValue.serverTimestamp(),
    });
    return "failed";
  });
}
