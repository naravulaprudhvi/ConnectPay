import { Timestamp, getFirestore } from "firebase-admin/firestore";
import { getStorage } from "firebase-admin/storage";
import { logger } from "firebase-functions/v2";
import { onDocumentCreated } from "firebase-functions/v2/firestore";
import { onSchedule } from "firebase-functions/v2/scheduler";
import { computeExpiresAtMillis, extractStorageObjectPath } from "./utils";
import { dispatchNewMessageNotification } from "./notifications";

/**
 * Stamps server-authoritative `expiresAt` (sentAt + 15 days) on every new message
 * and triggers push + in-app notification for the receiver.
 */
export const onMessageCreated = onDocumentCreated(
  "conversations/{conversationId}/messages/{messageId}",
  async (event) => {
    const snapshot = event.data;
    if (!snapshot) return;

    const data = snapshot.data();
    const sentAt: Timestamp =
      data.sentAt instanceof Timestamp ? data.sentAt : Timestamp.now();

    if (!(data.expiresAt instanceof Timestamp)) {
      const expiresAt = Timestamp.fromMillis(computeExpiresAtMillis(sentAt.toMillis()));
      await snapshot.ref.update({ expiresAt });
    }

    const { conversationId, messageId } = event.params;
    const senderId = typeof data.senderId === "string" ? data.senderId : "";
    const receiverId = typeof data.receiverId === "string" ? data.receiverId : "";

    if (senderId && receiverId && senderId !== receiverId) {
      await dispatchNewMessageNotification({
        conversationId,
        messageId,
        senderId,
        receiverId,
        content: typeof data.content === "string" ? data.content : "",
        hasImage: typeof data.imageUrl === "string" && data.imageUrl.length > 0,
      });
    }
  }
);

/**
 * Scheduled cleanup that deletes expired chat messages (`expiresAt <= now`)
 * and any associated Storage files under `chatMedia/`.
 * Never touches `wallets` or `transactions`.
 */
export const cleanupExpiredMessages = onSchedule("every 60 minutes", async () => {
  const db = getFirestore();
  const bucket = getStorage().bucket();
  const now = Timestamp.now();

  let totalDeleted = 0;
  let totalMediaDeleted = 0;
  const maxBatches = 20;

  for (let i = 0; i < maxBatches; i++) {
    const expiredSnap = await db
      .collectionGroup("messages")
      .where("expiresAt", "<=", now)
      .limit(250)
      .get();

    if (expiredSnap.empty) break;

    const batch = db.batch();
    const mediaPaths: string[] = [];

    for (const doc of expiredSnap.docs) {
      const imageUrl = doc.get("imageUrl");
      if (typeof imageUrl === "string" && imageUrl.length > 0) {
        const objectPath = extractStorageObjectPath(imageUrl);
        if (objectPath && objectPath.startsWith("chatMedia/")) {
          mediaPaths.push(objectPath);
        }
      }
      batch.delete(doc.ref);
    }

    await batch.commit();
    totalDeleted += expiredSnap.size;

    await Promise.all(
      mediaPaths.map(async (path) => {
        try {
          await bucket.file(path).delete({ ignoreNotFound: true });
          totalMediaDeleted += 1;
        } catch (err) {
          logger.warn("Failed to delete expired chat media", { path, err });
        }
      })
    );

    if (expiredSnap.size < 250) break;
  }

  logger.info("cleanupExpiredMessages complete", {
    totalDeleted,
    totalMediaDeleted,
    checkedAt: now.toDate().toISOString(),
  });
});
