import { getApps } from "firebase-admin/app";
import { getAuth } from "firebase-admin/auth";
import { FieldValue, Firestore, getFirestore } from "firebase-admin/firestore";
import { HttpError } from "./chatNotificationCore";

const UID_REGEX = /^[A-Za-z0-9_-]{3,128}$/;

export interface PublicProfileDto {
  uid: string;
  username: string;
  photoUrl: string | null;
}

export interface LookupUserResult {
  found: boolean;
  isSelf?: boolean;
  profile: PublicProfileDto | null;
}

export interface UserLookupDeps {
  db?: Firestore;
  getUserByEmail?: (email: string) => Promise<{ uid: string; displayName?: string | null } | null>;
}

async function resolveAuthUserByEmail(email: string): Promise<{ uid: string; displayName?: string | null } | null> {
  if (getApps().length === 0) return null;
  try {
    const record = await getAuth().getUserByEmail(email);
    return { uid: record.uid, displayName: record.displayName };
  } catch {
    return null;
  }
}

export async function lookupUserByExactIdentifierServer(
  params: { authenticatedUid: string; query: unknown },
  deps?: UserLookupDeps
): Promise<LookupUserResult> {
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

  let targetUid: string | null = null;
  let username: string | undefined;
  let photoUrl: string | null = null;

  if (normalized.includes("@")) {
    let snap = await usersCol.where("email", "==", normalized).limit(1).get();
    if (snap.empty && trimmed !== normalized) {
      snap = await usersCol.where("email", "==", trimmed).limit(1).get();
    }
    const doc = snap.docs[0];
    if (doc && doc.exists) {
      targetUid = doc.id;
      username = (doc.get("username") as string | undefined)?.trim();
      photoUrl = (doc.get("photoUrl") as string | undefined) || null;
    } else {
      const lookupAuth = deps?.getUserByEmail ?? resolveAuthUserByEmail;
      const authUser = await lookupAuth(normalized);
      if (authUser) {
        targetUid = authUser.uid;
        const userDoc = await usersCol.doc(authUser.uid).get();
        if (userDoc.exists) {
          username = (userDoc.get("username") as string | undefined)?.trim();
          photoUrl = (userDoc.get("photoUrl") as string | undefined) || null;
        } else {
          const pubDoc = await db.collection("publicProfiles").doc(authUser.uid).get();
          username =
            (pubDoc.get("username") as string | undefined)?.trim() ||
            authUser.displayName?.trim() ||
            normalized.split("@")[0];
          photoUrl = (pubDoc.get("photoUrl") as string | undefined) || null;
        }
      }
    }
  } else {
    let snap = await usersCol.where("usernameLower", "==", normalized).limit(1).get();
    if (snap.empty) {
      snap = await usersCol.where("username", "==", trimmed).limit(1).get();
    }
    const doc = snap.docs[0];
    if (doc && doc.exists) {
      targetUid = doc.id;
      username = (doc.get("username") as string | undefined)?.trim();
      photoUrl = (doc.get("photoUrl") as string | undefined) || null;
    }
  }

  if (!targetUid) {
    return { found: false, profile: null };
  }
  if (targetUid === params.authenticatedUid) {
    return { found: false, isSelf: true, profile: null };
  }

  const resolvedUsername = username?.trim();
  if (!resolvedUsername) {
    return { found: false, profile: null };
  }

  // Ensure separate publicProfiles/{uid} and exact-username index stay populated.
  await Promise.all([
    db
      .collection("publicProfiles")
      .doc(targetUid)
      .set(
        {
          uid: targetUid,
          username: resolvedUsername,
          usernameLower: resolvedUsername.toLowerCase(),
          photoUrl,
          updatedAt: FieldValue.serverTimestamp(),
        },
        { merge: true }
      )
      .catch(() => undefined),
    db
      .collection("publicUsernameIndex")
      .doc(resolvedUsername.toLowerCase())
      .set(
        {
          uid: targetUid,
          username: resolvedUsername,
          photoUrl,
          updatedAt: FieldValue.serverTimestamp(),
        },
        { merge: true }
      )
      .catch(() => undefined),
  ]);

  return {
    found: true,
    profile: {
      uid: targetUid,
      username: resolvedUsername,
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
