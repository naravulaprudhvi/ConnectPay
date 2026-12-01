import { timingSafeEqual } from "node:crypto";
import express, { NextFunction, Request, RequestHandler, Response } from "express";
import rateLimit from "express-rate-limit";
import { getApps } from "firebase-admin/app";
import helmet from "helmet";
import { EXPECTED_PROJECT_ID, ensureFirebaseAdminInitialized } from "./firebaseAdmin";
import { AuthenticatedRequest, verifyAuth } from "./middleware/verifyAuth";
import { HttpError, validateChatNotificationInput } from "./services/chatNotificationCore";
import {
  ChatNotificationDispatchResult,
  DebugPushResult,
  processChatMessageNotification,
  sendDebugPushToUid,
} from "./services/chatNotificationService";
import {
  FirestoreListenersStatus,
  startFirestorePushListeners,
} from "./services/firestoreListeners";
import { resolveOneSignalEnvConfig } from "./services/oneSignalCore";
import { OneSignalDispatchResult, sendOneSignalNotification } from "./services/oneSignalService";
import {
  cancelGroupCollectionServer,
  contributeToGroupCollectionServer,
  createGroupCollectionServer,
  getGroupCollectionDetailsServer,
} from "./services/groupCollectionService";
import {
  getPublicProfilesBatchServer,
  lookupUserByExactIdentifierServer,
} from "./services/userLookupService";
import { WalletEnsureResult, ensureWalletServer, executeWalletTransferServer } from "./services/walletService";
import {
  CompleteProPaymentResult,
  CreateProPaymentResult,
  ProPaymentDetailsResult,
  ProStatusApiResult,
  completeProPaymentServer,
  createProPaymentServer,
  getProPaymentDetailsServer,
  getProStatusServer,
  renderProPaymentWebpageHtml,
} from "./services/proSubscriptionService";
import { escapeHtml } from "./services/proSubscriptionCore";

export interface CreateAppOptions {
  authMiddleware?: RequestHandler;
  dispatchNotification?: (params: {
    authenticatedUid: string;
    conversationId: string;
    messageId: string;
  }) => Promise<ChatNotificationDispatchResult>;
  dispatchOneSignalTest?: (uid: string) => Promise<OneSignalDispatchResult>;
  sendDebugPush?: (params: { uid: string; title?: string; body?: string }) => Promise<DebugPushResult>;
  ensureWallet?: (uid: string) => Promise<WalletEnsureResult>;
  createProPayment?: (params: { uid: string; baseUrl?: string }) => Promise<CreateProPaymentResult>;
  getProPaymentDetails?: (paymentId: unknown) => Promise<ProPaymentDetailsResult>;
  completeProPayment?: (params: {
    paymentId: unknown;
    authenticatedUid?: string;
  }) => Promise<CompleteProPaymentResult>;
  getProStatus?: (uid: string) => Promise<ProStatusApiResult>;
  getListenersStatus?: () => FirestoreListenersStatus;
  getOneSignalConfigured?: () => boolean;
  onHealthPing?: () => void;
  rateLimitMax?: number;
  adminDebugSecret?: string;
  nodeEnv?: string;
  enableDebugPush?: boolean;
}

function secretsMatch(expected: string, provided: string | undefined): boolean {
  if (!expected || !provided) return false;
  const a = Buffer.from(expected, "utf8");
  const b = Buffer.from(provided, "utf8");
  if (a.length !== b.length) return false;
  return timingSafeEqual(a, b);
}

export function createApp(options: CreateAppOptions = {}) {
  const app = express();
  const authMiddleware = options.authMiddleware ?? verifyAuth;
  const dispatchNotification = options.dispatchNotification ?? processChatMessageNotification;
  const dispatchOneSignalTest =
    options.dispatchOneSignalTest ??
    ((uid: string) =>
      sendOneSignalNotification({
        notificationId: `onesignal_test_${uid}_${Date.now()}`,
        type: "ACCOUNT_ACTIVITY",
        recipientUid: uid,
        title: "ConnectPay OneSignal Test",
        message: "Your Render -> OneSignal notification pipeline is active.",
        relevantUserId: uid,
        relatedId: uid,
        deepLink: "connectpay://notifications",
      }));
  const sendDebugPush = options.sendDebugPush ?? sendDebugPushToUid;
  const ensureWallet = options.ensureWallet ?? ensureWalletServer;
  const createProPayment = options.createProPayment ?? createProPaymentServer;
  const getProPaymentDetails = options.getProPaymentDetails ?? getProPaymentDetailsServer;
  const completeProPayment = options.completeProPayment ?? completeProPaymentServer;
  const getProStatus = options.getProStatus ?? getProStatusServer;
  const getOneSignalConfigured =
    options.getOneSignalConfigured ?? (() => resolveOneSignalEnvConfig().configured);
  const rateLimitMax = options.rateLimitMax ?? 120;

  app.disable("x-powered-by");
  app.set("trust proxy", 1);

  app.use(helmet());
  app.use(express.json({ limit: "16kb" }));
  app.use(express.urlencoded({ extended: false, limit: "16kb" }));

  const notificationLimiter = rateLimit({
    windowMs: 60 * 1000,
    max: rateLimitMax,
    standardHeaders: true,
    legacyHeaders: false,
    keyGenerator: (req: Request) =>
      (req as AuthenticatedRequest).authenticatedUid || req.ip || "anonymous",
    message: { error: "Too many notification requests. Please slow down." },
  });

  // Strict per-UID rate limiting for user exact lookup to prevent brute-force email probing.
  const lookupLimiter = rateLimit({
    windowMs: 60 * 1000,
    max: Math.min(rateLimitMax, 20),
    standardHeaders: true,
    legacyHeaders: false,
    keyGenerator: (req: Request) =>
      (req as AuthenticatedRequest).authenticatedUid || req.ip || "anonymous",
    message: { error: "Too many user lookup requests. Please wait a minute." },
  });

  app.get("/health", (_req: Request, res: Response) => {
    options.onHealthPing?.();
    res.status(200).json({
      ok: true,
      service: "connectpay-render-notification-server",
      projectId: EXPECTED_PROJECT_ID,
      firebaseAdminReady: getApps().length > 0,
      oneSignalConfigured: getOneSignalConfigured(),
      listeners: options.getListenersStatus?.() ?? {
        active: false,
        lastCatchUpAt: null,
        lastError: null,
      },
      timestamp: new Date().toISOString(),
    });
  });

  app.post(
    "/debug/push",
    async (req: Request, res: Response, next: NextFunction) => {
      try {
        const nodeEnv = options.nodeEnv ?? process.env.NODE_ENV ?? "development";
        const debugEnabled =
          options.enableDebugPush ?? process.env.ENABLE_DEBUG_PUSH === "true";
        const expectedSecret = options.adminDebugSecret ?? process.env.ADMIN_DEBUG_SECRET ?? "";

        if ((nodeEnv === "production" && !debugEnabled) || !expectedSecret) {
          res.status(404).json({ error: "Not found." });
          return;
        }

        const providedSecret = req.header("x-admin-debug-secret");
        if (!secretsMatch(expectedSecret, providedSecret)) {
          res.status(401).json({ error: "Unauthorized debug request." });
          return;
        }

        const body = req.body as Record<string, unknown> | undefined;
        const uid = typeof body?.uid === "string" ? body.uid.trim() : "";
        if (!/^[A-Za-z0-9_-]{1,128}$/.test(uid)) {
          res.status(400).json({ error: "Valid uid is required." });
          return;
        }

        const title = typeof body?.title === "string" ? body.title.slice(0, 100) : undefined;
        const messageBody = typeof body?.body === "string" ? body.body.slice(0, 200) : undefined;

        const result = await sendDebugPush({ uid, title, body: messageBody });
        res.status(200).json({ ok: true, ...result });
      } catch (err) {
        next(err);
      }
    }
  );

  app.post(
    "/api/notifications/chat-message",
    authMiddleware,
    notificationLimiter,
    async (req: AuthenticatedRequest, res: Response, next: NextFunction) => {
      try {
        const authenticatedUid = req.authenticatedUid;
        if (!authenticatedUid) {
          res.status(401).json({ error: "Authentication required." });
          return;
        }

        const input = validateChatNotificationInput(req.body);
        const result = await dispatchNotification({
          authenticatedUid,
          conversationId: input.conversationId,
          messageId: input.messageId,
        });

        const hasRetryableFailure = result.deliveries.some(
          (d) => d.outcome === "failed" || d.outcome === "partial_failure"
        );
        const statusCode = hasRetryableFailure ? 503 : 200;

        res.status(statusCode).json({
          ok: !hasRetryableFailure,
          retryable: hasRetryableFailure,
          conversationId: result.conversationId,
          messageId: result.messageId,
          expiresAtStamped: result.expiresAtStamped,
          deliveries: result.deliveries.map((d) => ({ outcome: d.outcome })),
        });
      } catch (err) {
        next(err);
      }
    }
  );

  app.post(
    "/api/notifications/onesignal/test",
    authMiddleware,
    notificationLimiter,
    async (req: AuthenticatedRequest, res: Response, next: NextFunction) => {
      try {
        const authenticatedUid = req.authenticatedUid;
        if (!authenticatedUid) {
          res.status(401).json({ error: "Authentication required." });
          return;
        }

        const rawBody = req.body as Record<string, unknown> | undefined;
        if (rawBody && typeof rawBody === "object") {
          const requestedTarget =
            typeof rawBody.recipientUid === "string"
              ? rawBody.recipientUid.trim()
              : typeof rawBody.uid === "string"
              ? rawBody.uid.trim()
              : "";
          if (requestedTarget && requestedTarget !== authenticatedUid) {
            res.status(403).json({
              error: "Forbidden: cannot send test notifications to another user.",
            });
            return;
          }
        }

        const result = await dispatchOneSignalTest(authenticatedUid);
        if (result.outcome === "not_configured") {
          res.status(503).json({
            ok: false,
            outcome: result.outcome,
            error: "OneSignal server environment variables are not configured.",
          });
          return;
        }

        const statusCode = result.outcome === "failed" ? 503 : 200;
        res.status(statusCode).json({
          ok: result.outcome === "sent" || result.outcome === "already_sent",
          outcome: result.outcome,
          notificationId: result.notificationId,
        });
      } catch (err) {
        next(err);
      }
    }
  );

  // ----- Private Exact User Lookup (never exposes emails) -----

  app.post(
    "/api/users/lookup",
    authMiddleware,
    lookupLimiter,
    async (req: AuthenticatedRequest, res: Response, next: NextFunction) => {
      try {
        const authenticatedUid = req.authenticatedUid;
        if (!authenticatedUid) {
          res.status(401).json({ error: "Authentication required." });
          return;
        }
        const body = (req.body ?? {}) as Record<string, unknown>;
        const result = await lookupUserByExactIdentifierServer({
          authenticatedUid,
          query: body.query,
        });
        res.status(200).json({ ok: true, ...result });
      } catch (err) {
        next(err);
      }
    }
  );

  app.post(
    "/api/users/public-batch",
    authMiddleware,
    notificationLimiter,
    async (req: AuthenticatedRequest, res: Response, next: NextFunction) => {
      try {
        const authenticatedUid = req.authenticatedUid;
        if (!authenticatedUid) {
          res.status(401).json({ error: "Authentication required." });
          return;
        }
        const body = (req.body ?? {}) as Record<string, unknown>;
        const result = await getPublicProfilesBatchServer({
          authenticatedUid,
          uids: body.uids,
        });
        res.status(200).json({ ok: true, ...result });
      } catch (err) {
        next(err);
      }
    }
  );

  // ----- Demo Wallet, User Transfers & Group Collection APIs -----

  app.post(
    "/api/wallet/ensure",
    authMiddleware,
    notificationLimiter,
    async (req: AuthenticatedRequest, res: Response, next: NextFunction) => {
      try {
        const uid = req.authenticatedUid;
        if (!uid) {
          res.status(401).json({ error: "Authentication required." });
          return;
        }
        const result = await ensureWallet(uid);
        res.status(200).json({ ok: true, ...result });
      } catch (err) {
        next(err);
      }
    }
  );

  app.post(
    "/api/wallet/transfer",
    authMiddleware,
    notificationLimiter,
    async (req: AuthenticatedRequest, res: Response, next: NextFunction) => {
      try {
        const senderId = req.authenticatedUid;
        if (!senderId) {
          res.status(401).json({ error: "Authentication required." });
          return;
        }
        const body = (req.body ?? {}) as Record<string, unknown>;
        const result = await executeWalletTransferServer({
          senderId,
          receiverId: body.receiverId,
          amountMinor: body.amountMinor,
          idempotencyKey: body.idempotencyKey,
          description: body.description,
        });
        res.status(200).json({ ok: true, ...result });
      } catch (err) {
        next(err);
      }
    }
  );

  app.post(
    "/api/collections/create",
    authMiddleware,
    notificationLimiter,
    async (req: AuthenticatedRequest, res: Response, next: NextFunction) => {
      try {
        const creatorId = req.authenticatedUid;
        if (!creatorId) {
          res.status(401).json({ error: "Authentication required." });
          return;
        }
        const body = (req.body ?? {}) as Record<string, unknown>;
        const result = await createGroupCollectionServer({
          creatorId,
          title: body.title,
          description: body.description,
          category: body.category,
          targetAmountMinor: body.targetAmountMinor,
          suggestedAmountMinor: body.suggestedAmountMinor,
          expiresAtMillis: body.expiresAtMillis,
          visibility: body.visibility,
          contributorPrivacy: body.contributorPrivacy,
          allowMultipleContributions: body.allowMultipleContributions,
          conversationId: body.conversationId,
          invitedMemberIds: body.invitedMemberIds,
        });
        res.status(200).json({ ok: true, ...result });
      } catch (err) {
        next(err);
      }
    }
  );

  app.post(
    "/api/collections/details",
    authMiddleware,
    notificationLimiter,
    async (req: AuthenticatedRequest, res: Response, next: NextFunction) => {
      try {
        const uid = req.authenticatedUid;
        if (!uid) {
          res.status(401).json({ error: "Authentication required." });
          return;
        }
        const body = (req.body ?? {}) as Record<string, unknown>;
        const result = await getGroupCollectionDetailsServer({
          uid,
          qrPayload: body.qrPayload,
          collectionId: body.collectionId,
        });
        res.status(200).json({ ok: true, ...result });
      } catch (err) {
        next(err);
      }
    }
  );

  app.post(
    "/api/collections/contribute",
    authMiddleware,
    notificationLimiter,
    async (req: AuthenticatedRequest, res: Response, next: NextFunction) => {
      try {
        const contributorId = req.authenticatedUid;
        if (!contributorId) {
          res.status(401).json({ error: "Authentication required." });
          return;
        }
        const body = (req.body ?? {}) as Record<string, unknown>;
        const result = await contributeToGroupCollectionServer({
          contributorId,
          collectionId: body.collectionId,
          qrPayload: body.qrPayload,
          qrToken: body.qrToken,
          amountMinor: body.amountMinor,
          idempotencyKey: body.idempotencyKey,
          note: body.note,
          anonymousToOthers: body.anonymousToOthers,
        });
        res.status(200).json({ ok: true, ...result });
      } catch (err) {
        next(err);
      }
    }
  );

  app.post(
    "/api/collections/cancel",
    authMiddleware,
    notificationLimiter,
    async (req: AuthenticatedRequest, res: Response, next: NextFunction) => {
      try {
        const uid = req.authenticatedUid;
        if (!uid) {
          res.status(401).json({ error: "Authentication required." });
          return;
        }
        const body = (req.body ?? {}) as Record<string, unknown>;
        const result = await cancelGroupCollectionServer({
          uid,
          collectionId: body.collectionId,
        });
        res.status(200).json(result);
      } catch (err) {
        next(err);
      }
    }
  );

  // ----- ConnectPay Pro (₹1 Demo QR Subscription) -----

  app.post(
    "/api/pro/create-payment",
    authMiddleware,
    notificationLimiter,
    async (req: AuthenticatedRequest, res: Response, next: NextFunction) => {
      try {
        const uid = req.authenticatedUid;
        if (!uid) {
          res.status(401).json({ error: "Authentication required." });
          return;
        }
        const host = req.get("host");
        const proto = req.protocol || "https";
        const requestBaseUrl =
          process.env.PUBLIC_BACKEND_URL?.trim() || (host ? `${proto}://${host}` : undefined);
        const result = await createProPayment({ uid, baseUrl: requestBaseUrl });
        res.status(200).json({ ok: true, ...result });
      } catch (err) {
        next(err);
      }
    }
  );

  app.get(
    "/api/pro/status",
    authMiddleware,
    notificationLimiter,
    async (req: AuthenticatedRequest, res: Response, next: NextFunction) => {
      try {
        const uid = req.authenticatedUid;
        if (!uid) {
          res.status(401).json({ error: "Authentication required." });
          return;
        }
        const status = await getProStatus(uid);
        res.status(200).json({ ok: true, ...status });
      } catch (err) {
        next(err);
      }
    }
  );

  app.get(
    "/api/pro/payment/:paymentId",
    notificationLimiter,
    async (req: Request, res: Response, next: NextFunction) => {
      try {
        const payment = await getProPaymentDetails(req.params.paymentId);
        res.status(200).json({ ok: true, payment });
      } catch (err) {
        next(err);
      }
    }
  );

  app.post(
    "/api/pro/complete-payment",
    notificationLimiter,
    async (req: Request, res: Response, next: NextFunction) => {
      const body = (req.body ?? {}) as Record<string, unknown>;
      const isHtml = body.responseMode === "html";
      const paymentId = body.paymentId;

      try {
        const completion = await completeProPayment({ paymentId });
        if (isHtml) {
          const payment = await getProPaymentDetails(paymentId);
          res
            .status(200)
            .type("html")
            .send(renderProPaymentWebpageHtml({ payment, completion }));
          return;
        }
        if (completion.alreadyCompleted) {
          res.status(409).json({
            ...completion,
            error: "This demo payment was already completed. Subscription was not extended twice.",
          });
          return;
        }
        res.status(200).json(completion);
      } catch (err) {
        if (isHtml && err instanceof HttpError) {
          const payment = await getProPaymentDetails(paymentId).catch(() => null);
          if (payment) {
            res
              .status(err.statusCode)
              .type("html")
              .send(renderProPaymentWebpageHtml({ payment, errorMessage: err.message }));
            return;
          }
        }
        next(err);
      }
    }
  );

  app.get(
    "/pro/pay/:paymentId",
    notificationLimiter,
    async (req: Request, res: Response, next: NextFunction) => {
      try {
        const payment = await getProPaymentDetails(req.params.paymentId);
        res.status(200).type("html").send(renderProPaymentWebpageHtml({ payment }));
      } catch (err) {
        if (err instanceof HttpError) {
          res
            .status(err.statusCode)
            .type("html")
            .send(
              `<!DOCTYPE html><html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1.0"><title>ConnectPay Pro</title></head><body style="font-family:sans-serif;padding:32px;text-align:center;"><h2>ConnectPay Pro Demo Payment</h2><p>${escapeHtml(err.message)}</p></body></html>`
            );
          return;
        }
        next(err);
      }
    }
  );

  app.use((err: unknown, _req: Request, res: Response, _next: NextFunction) => {
    if (err instanceof HttpError) {
      res.status(err.statusCode).json({ error: err.message });
      return;
    }

    if (err && typeof err === "object" && "type" in err && (err as { type?: unknown }).type === "entity.parse.failed") {
      res.status(400).json({ error: "Malformed JSON request body." });
      return;
    }

    console.error("Unhandled notification server error", {
      message: err instanceof Error ? err.message : "unknown",
    });
    res.status(500).json({ error: "Internal notification server error." });
  });

  return app;
}

if (require.main === module) {
  ensureFirebaseAdminInitialized();
  const listeners = startFirestorePushListeners();
  let lastPingCatchUp = 0;

  const port = Number(process.env.PORT) || 3000;
  const app = createApp({
    getListenersStatus: listeners.getStatus,
    onHealthPing: () => {
      const now = Date.now();
      if (now - lastPingCatchUp > 30_000) {
        lastPingCatchUp = now;
        void listeners.runCatchUp();
      }
    },
  });

  const server = app.listen(port, () => {
    console.info(`ConnectPay notification server listening on port ${port}`);
  });

  const shutdown = () => {
    listeners.stop();
    server.close(() => process.exit(0));
  };
  process.on("SIGTERM", shutdown);
  process.on("SIGINT", shutdown);
}
