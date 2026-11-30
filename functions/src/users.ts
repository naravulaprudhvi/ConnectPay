import { getAuth } from "firebase-admin/auth";
import { FieldValue, getFirestore } from "firebase-admin/firestore";
import { HttpsError, onCall } from "firebase-functions/v2/https";

const UID_REGEX = /^[A-Za-z0-9_-]{3,128}$/;

export interface PublicProfileDto {
  uid: string;
  username: string;
  photoUrl: string | null;
}

/**
 * Trusted server-side exact user search. Never exposes private email addresses
 * or allows client-side directory enumeration of `users/{uid}`.
 */
export const lookupUserByIdentifier = onCall(async (request) => {
  const callerUid = request.auth?.uid;
  if (!callerUid) {
    throw new HttpsError("unauthenticated", "Authentication is required.");
  }

  const trimmed = typeof request.data?.query === "string" ? request.data.query.trim() : "";
  const normalized = trimmed.toLowerCase();
  if (normalized.length < 2 || normalized.length > 120) {
    throw new HttpsError("invalid-argument", "Enter an exact username or email address.");
  }

  const db = getFirestore();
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
      const authUser = await getAuth().getUserByEmail(normalized).catch(() => null);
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
  if (targetUid === callerUid) {
    return { found: false, isSelf: true, profile: null };
  }

  const resolvedUsername = username?.trim();
  if (!resolvedUsername) {
    return { found: false, profile: null };
  }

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
    profile: { uid: targetUid, username: resolvedUsername, photoUrl } satisfies PublicProfileDto,
  };
});

export const getPublicProfiles = onCall(async (request) => {
  const callerUid = request.auth?.uid;
  if (!callerUid) {
    throw new HttpsError("unauthenticated", "Authentication is required.");
  }
  const rawUids = Array.isArray(request.data?.uids) ? (request.data.uids as unknown[]) : [];
  const validUids = Array.from(
    new Set(
      rawUids
        .filter((x): x is string => typeof x === "string" && UID_REGEX.test(x.trim()))
        .map((x) => x.trim())
    )
  ).slice(0, 50);

  const db = getFirestore();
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
});
