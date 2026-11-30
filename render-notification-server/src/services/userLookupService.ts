import { FieldValue, Firestore, getFirestore } from "firebase-admin/firestore";
import { HttpError } from "./chatNotificationCore";

const UID_REGEX = /^[A-Za-z0-9_-]{3,128}$/;

export interface PublicProfileDto {
  uid: string;
  username: string;
  photoUrl: string | null;
}

export async function lookupUserByExactIdentifierServer(
  params: { authenticatedUid: string; query: unknown },
  deps?: { db?: Firestore }
): Promise<{ found: boolean; profile: PublicProfileDto | null }> {
  if (!params.authenticatedUid) {
    throw new HttpError(401, "Authentication is required.");
  }
  const trimmed = typeof params.query === "string" ? params.query.trim() : "";
  const normalized = trimmed.toLowerCase();
  if (normalized.length < 2 || normalized.length > 120) {
    throw new HttpError(400, "Enter an exact username or email address.");
  }

  const db = deps?.db ?? getFirestore();
  const usersCol = db.collection("users");

  let snap;
  if (normalized.includes("@")) {
    snap = await usersCol.where("email", "==", normalized).limit(1).get();
  } else {
    snap = await usersCol.where("usernameLower", "==", normalized).limit(1).get();
    if (snap.empty) {
      snap = await usersCol.where("username", "==", trimmed).limit(1).get();
    }
  }

  const doc = snap.docs[0];
  if (!doc || !doc.exists || doc.id === params.authenticatedUid) {
    return { found: false, profile: null };
  }

  const username = (doc.get("username") as string | undefined)?.trim();
  if (!username) {
    return { found: false, profile: null };
  }
  const photoUrl = (doc.get("photoUrl") as string | undefined) || null;

  // Ensure separate publicProfiles/{uid} record stays populated for direct UID reads.
  await db
    .collection("publicProfiles")
    .doc(doc.id)
    .set(
      {
        uid: doc.id,
        username,
        usernameLower: username.toLowerCase(),
        photoUrl,
        updatedAt: FieldValue.serverTimestamp(),
      },
      { merge: true }
    )
    .catch(() => undefined);

  return {
    found: true,
    profile: {
      uid: doc.id,
      username,
      photoUrl,
    },
  };
}

export async function getPublicProfilesBatchServer(
  params: { authenticatedUid: string; uids: unknown },
  deps?: { db?: Firestore }
): Promise<{ profiles: Record<string, PublicProfileDto> }> {
  if (!params.authenticatedUid) {
    throw new HttpError(401, "Authentication is required.");
  }
  if (!Array.isArray(params.uids)) {
    throw new HttpError(400, "uids array is required.");
  }
  const validUids = Array.from(
    new Set(
      params.uids
        .filter((x): x is string => typeof x === "string" && UID_REGEX.test(x.trim()))
        .map((x) => x.trim())
    )
  ).slice(0, 50);

  const db = deps?.db ?? getFirestore();
  const profiles: Record<string, PublicProfileDto> = {};

  await Promise.all(
    validUids.map(async (uid) => {
      const pubSnap = await db.collection("publicProfiles").doc(uid).get();
      if (pubSnap.exists) {
        const username = (pubSnap.get("username") as string | undefined)?.trim();
        if (username) {
          profiles[uid] = {
            uid,
            username,
            photoUrl: (pubSnap.get("photoUrl") as string | undefined) || null,
          };
          return;
        }
      }
      const userSnap = await db.collection("users").doc(uid).get();
      if (!userSnap.exists) return;
      const username = (userSnap.get("username") as string | undefined)?.trim();
      if (!username) return;
      const photoUrl = (userSnap.get("photoUrl") as string | undefined) || null;
      profiles[uid] = { uid, username, photoUrl };

      await db
        .collection("publicProfiles")
        .doc(uid)
        .set(
          {
            uid,
            username,
            usernameLower: username.toLowerCase(),
            photoUrl,
            updatedAt: FieldValue.serverTimestamp(),
          },
          { merge: true }
        )
        .catch(() => undefined);
    })
  );

  return { profiles };
}
