import { App, cert, getApps, initializeApp, ServiceAccount } from "firebase-admin/app";

interface RawServiceAccount {
  project_id?: string;
  client_email?: string;
  private_key?: string;
}

export function getConfiguredProjectId(): string | null {
  const existing = getApps();
  if (existing.length > 0 && existing[0].options.projectId) {
    return existing[0].options.projectId;
  }
  return process.env.FIREBASE_PROJECT_ID?.trim() || null;
}

/**
 * Validates environment configuration and initializes the Firebase Admin SDK once from
 * FIREBASE_SERVICE_ACCOUNT_JSON or FIREBASE_PROJECT_ID + FIREBASE_CLIENT_EMAIL + FIREBASE_PRIVATE_KEY.
 * Never logs or rethrows secret values.
 */
export function ensureFirebaseAdminInitialized(): App {
  const existing = getApps();
  if (existing.length > 0) {
    return existing[0];
  }

  const envProjectId = process.env.FIREBASE_PROJECT_ID?.trim();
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
      throw new Error("Startup config error: FIREBASE_SERVICE_ACCOUNT_JSON is not valid JSON.");
    }

    const parsedProjectId = parsed.project_id?.trim();
    if (envProjectId && parsedProjectId && envProjectId !== parsedProjectId) {
      throw new Error(
        `Startup config error: FIREBASE_PROJECT_ID (${envProjectId}) does not match service account project_id (${parsedProjectId}).`
      );
    }

    projectId = parsedProjectId || envProjectId;
    clientEmail = parsed.client_email?.trim();
    privateKey = parsed.private_key?.replace(/\\n/g, "\n").trim();
  } else {
    projectId = envProjectId;
    clientEmail = process.env.FIREBASE_CLIENT_EMAIL?.trim();
    privateKey = process.env.FIREBASE_PRIVATE_KEY?.replace(/\\n/g, "\n").trim();
  }

  if (!projectId) {
    throw new Error(
      "Startup config error: FIREBASE_PROJECT_ID is missing (or not present in FIREBASE_SERVICE_ACCOUNT_JSON)."
    );
  }
  if (!clientEmail || !clientEmail.includes("@")) {
    throw new Error(
      "Startup config error: valid service account client_email / FIREBASE_CLIENT_EMAIL is required."
    );
  }
  if (!privateKey || !privateKey.includes("BEGIN") || !privateKey.includes("PRIVATE KEY")) {
    throw new Error(
      "Startup config error: valid PEM private_key / FIREBASE_PRIVATE_KEY is required."
    );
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
