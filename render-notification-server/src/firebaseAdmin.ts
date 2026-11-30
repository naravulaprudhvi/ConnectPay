import { App, cert, getApps, initializeApp, ServiceAccount } from "firebase-admin/app";

export const EXPECTED_PROJECT_ID = "connectpay-78ce0";

interface RawServiceAccount {
  project_id?: string;
  client_email?: string;
  private_key?: string;
}

/**
 * Initializes the Firebase Admin SDK once from FIREBASE_SERVICE_ACCOUNT_JSON
 * or split FIREBASE_PROJECT_ID / FIREBASE_CLIENT_EMAIL / FIREBASE_PRIVATE_KEY env vars.
 * Never logs or rethrows credential fields.
 */
export function ensureFirebaseAdminInitialized(): App {
  const existing = getApps();
  if (existing.length > 0) {
    return existing[0];
  }

  const envProjectId = process.env.FIREBASE_PROJECT_ID?.trim() || EXPECTED_PROJECT_ID;
  let rawJson = process.env.FIREBASE_SERVICE_ACCOUNT_JSON?.trim() || "";
  if (
    (rawJson.startsWith("'") && rawJson.endsWith("'")) ||
    (rawJson.startsWith('"') && rawJson.endsWith('"'))
  ) {
    rawJson = rawJson.slice(1, -1).trim();
  }

  let projectId: string | undefined;
  let clientEmail: string | undefined;
  let privateKey: string | undefined;

  if (rawJson) {
    let parsed: RawServiceAccount;
    try {
      parsed = JSON.parse(rawJson) as RawServiceAccount;
    } catch {
      throw new Error("FIREBASE_SERVICE_ACCOUNT_JSON is not valid JSON.");
    }
    projectId = parsed.project_id?.trim() || envProjectId;
    clientEmail = parsed.client_email?.trim();
    privateKey = parsed.private_key?.replace(/\\n/g, "\n");
  } else {
    projectId = envProjectId;
    clientEmail = process.env.FIREBASE_CLIENT_EMAIL?.trim();
    privateKey = process.env.FIREBASE_PRIVATE_KEY?.replace(/\\n/g, "\n");
  }

  if (!projectId || !clientEmail || !privateKey) {
    throw new Error(
      "Firebase Admin credentials missing: set FIREBASE_SERVICE_ACCOUNT_JSON or FIREBASE_CLIENT_EMAIL + FIREBASE_PRIVATE_KEY."
    );
  }

  if (projectId !== EXPECTED_PROJECT_ID) {
    throw new Error(`Service account project_id mismatch; expected ${EXPECTED_PROJECT_ID}.`);
  }

  const serviceAccount: ServiceAccount = {
    projectId,
    clientEmail,
    privateKey,
  };

  return initializeApp({
    credential: cert(serviceAccount),
    projectId,
  });
}
