import { Firestore, Timestamp, getFirestore } from "firebase-admin/firestore";
import { Messaging, getMessaging } from "firebase-admin/messaging";
import { DEFAULT_CATCHUP_WINDOW_MS } from "./chatNotificationCore";
import { NotificationServiceDeps, processChatMessageNotification } from "./chatNotificationService";
import { processPaymentRequestNotification, processTransactionNotification } from "./paymentNotificationService";

export interface FirestoreListenersStatus {
  active: boolean;
  lastCatchUpAt: string | null;
  lastError: string | null;
}

export interface FirestoreListenersController {
  getStatus: () => FirestoreListenersStatus;
  runCatchUp: () => Promise<{ messagesChecked: number; transactionsChecked: number; paymentRequestsChecked: number }>;
  stop: () => void;
}

/**
 * Starts Firestore-driven push delivery (real-time onSnapshot listeners + startup catch-up)
 * so notifications do not depend on the sender's Android device staying open or reaching Render.
 */
export function startFirestorePushListeners(options?: {
  db?: Firestore;
  messaging?: Messaging;
  catchUpWindowMs?: number;
}): FirestoreListenersController {
  const db = options?.db ?? getFirestore();
  const messaging = options?.messaging ?? getMessaging();
  const catchUpWindowMs = options?.catchUpWindowMs ?? DEFAULT_CATCHUP_WINDOW_MS;
  const serviceDeps: NotificationServiceDeps = { db, messaging };

  const status: FirestoreListenersStatus = {
    active: false,
    lastCatchUpAt: null,
    lastError: null,
  };

  let catchUpInFlight: Promise<{ messagesChecked: number; transactionsChecked: number; paymentRequestsChecked: number }> | null = null;
  const recentMessagesPerConversation = 20;

  async function processConversationMessages(convDoc: FirebaseFirestore.QueryDocumentSnapshot | FirebaseFirestore.DocumentSnapshot): Promise<number> {
    const messagesSnap = await convDoc.ref
      .collection("messages")
      .orderBy("sentAt", "desc")
      .limit(recentMessagesPerConversation)
      .get();

    let checked = 0;
    for (const msgDoc of messagesSnap.docs) {
      if (msgDoc.get("pushSentAt") instanceof Timestamp) continue;
      const senderId = typeof msgDoc.get("senderId") === "string" ? String(msgDoc.get("senderId")) : "";
      if (!senderId) continue;

      checked += 1;
      await processChatMessageNotification(
        {
          authenticatedUid: senderId,
          conversationId: convDoc.id,
          messageId: msgDoc.id,
        },
        serviceDeps
      ).catch((err) => {
        console.warn("Listener message dispatch failed cleanly", {
          conversationId: convDoc.id,
          messageId: msgDoc.id,
          error: err instanceof Error ? err.message : String(err),
        });
      });
    }
    return checked;
  }

  async function runCatchUp(): Promise<{ messagesChecked: number; transactionsChecked: number; paymentRequestsChecked: number }> {
    if (catchUpInFlight) {
      return catchUpInFlight;
    }

    catchUpInFlight = (async () => {
      const since = Timestamp.fromMillis(Date.now() - catchUpWindowMs);
      let messagesChecked = 0;
      let transactionsChecked = 0;
      let paymentRequestsChecked = 0;

      try {
        const [convSnap, txSnap, reqSnap] = await Promise.all([
          db.collection("conversations").where("updatedAt", ">=", since).get(),
          db.collection("transactions").where("createdAt", ">=", since).get(),
          db.collection("paymentRequests").where("createdAt", ">=", since).get(),
        ]);

        for (const convDoc of convSnap.docs) {
          messagesChecked += await processConversationMessages(convDoc);
        }

        for (const txDoc of txSnap.docs) {
          if (txDoc.get("pushSentAt") instanceof Timestamp) continue;
          transactionsChecked += 1;
          await processTransactionNotification(txDoc.id, serviceDeps).catch((err) => {
            console.warn("Catch-up transaction notification failed cleanly", {
              transactionId: txDoc.id,
              error: err instanceof Error ? err.message : String(err),
            });
          });
        }

        for (const reqDoc of reqSnap.docs) {
          const reqStatus = typeof reqDoc.get("status") === "string" ? String(reqDoc.get("status")).toUpperCase() : "ACTIVE";
          const alreadyStamped =
            (reqStatus === "ACTIVE" && reqDoc.get("pushSentAt") instanceof Timestamp) ||
            (reqStatus === "EXPIRED" && reqDoc.get("expiryPushSentAt") instanceof Timestamp);
          if (alreadyStamped) continue;
          paymentRequestsChecked += 1;
          await processPaymentRequestNotification(reqDoc.id, serviceDeps).catch((err) => {
            console.warn("Catch-up payment request notification failed cleanly", {
              requestId: reqDoc.id,
              error: err instanceof Error ? err.message : String(err),
            });
          });
        }

        status.lastCatchUpAt = new Date().toISOString();
        status.lastError = null;
        console.info("Firestore notification catch-up completed", {
          messagesChecked,
          transactionsChecked,
          paymentRequestsChecked,
        });
      } catch (err) {
        status.lastError = err instanceof Error ? err.message : String(err);
        console.error("Firestore catch-up failed", { error: status.lastError });
      } finally {
        catchUpInFlight = null;
      }

      return { messagesChecked, transactionsChecked, paymentRequestsChecked };
    })();

    return catchUpInFlight;
  }

  const listenerSince = Timestamp.fromMillis(Date.now() - Math.min(catchUpWindowMs, 10 * 60 * 1000));

  const unsubConversations = db
    .collection("conversations")
    .where("updatedAt", ">=", listenerSince)
    .onSnapshot(
      (snapshot) => {
        status.active = true;
        for (const change of snapshot.docChanges()) {
          if (change.type === "removed") continue;
          void processConversationMessages(change.doc).catch((err) => {
            console.error("Conversation snapshot handler failed", {
              conversationId: change.doc.id,
              error: err instanceof Error ? err.message : String(err),
            });
          });
        }
      },
      (err) => {
        status.active = false;
        status.lastError = err.message;
        console.error("Conversation Firestore listener error", { error: err.message });
      }
    );

  const unsubTransactions = db
    .collection("transactions")
    .where("createdAt", ">=", listenerSince)
    .onSnapshot(
      (snapshot) => {
        status.active = true;
        for (const change of snapshot.docChanges()) {
          if (change.type === "removed") continue;
          if (change.doc.get("pushSentAt") instanceof Timestamp) continue;
          void processTransactionNotification(change.doc.id, serviceDeps).catch((err) => {
            console.error("Transaction snapshot handler failed", {
              transactionId: change.doc.id,
              error: err instanceof Error ? err.message : String(err),
            });
          });
        }
      },
      (err) => {
        status.active = false;
        status.lastError = err.message;
        console.error("Transaction Firestore listener error", { error: err.message });
      }
    );

  const unsubPaymentRequests = db
    .collection("paymentRequests")
    .where("createdAt", ">=", listenerSince)
    .onSnapshot(
      (snapshot) => {
        status.active = true;
        for (const change of snapshot.docChanges()) {
          if (change.type === "removed") continue;
          void processPaymentRequestNotification(change.doc.id, serviceDeps).catch((err) => {
            console.error("Payment request snapshot handler failed", {
              requestId: change.doc.id,
              error: err instanceof Error ? err.message : String(err),
            });
          });
        }
      },
      (err) => {
        status.active = false;
        status.lastError = err.message;
        console.error("Payment request Firestore listener error", { error: err.message });
      }
    );

  status.active = true;
  void runCatchUp();

  return {
    getStatus: () => ({ ...status }),
    runCatchUp,
    stop: () => {
      unsubConversations();
      unsubTransactions();
      unsubPaymentRequests();
      status.active = false;
    },
  };
}
