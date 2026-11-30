import { NextFunction, Request, Response } from "express";
import { getAuth } from "firebase-admin/auth";

export interface AuthenticatedRequest extends Request {
  authenticatedUid?: string;
}

export type IdTokenVerifier = (idToken: string, checkRevoked: boolean) => Promise<{ uid?: string }>;

/**
 * Creates an Express auth middleware verifying `Authorization: Bearer <token>`
 * and attaching the verified UID to `req.authenticatedUid`.
 */
export function createVerifyAuth(verifyIdTokenFn?: IdTokenVerifier) {
  return async function verifyAuthMiddleware(
    req: AuthenticatedRequest,
    res: Response,
    next: NextFunction
  ): Promise<void> {
    const authHeader = req.header("authorization");
    if (!authHeader || !authHeader.startsWith("Bearer ")) {
      res.status(401).json({ error: "Missing Bearer authorization token." });
      return;
    }

    const idToken = authHeader.slice("Bearer ".length).trim();
    if (!idToken) {
      res.status(401).json({ error: "Missing Bearer authorization token." });
      return;
    }

    try {
      const verifier = verifyIdTokenFn ?? ((tok, revoked) => getAuth().verifyIdToken(tok, revoked));
      const decoded = await verifier(idToken, true);
      if (!decoded.uid) {
        res.status(401).json({ error: "Invalid Firebase authentication token." });
        return;
      }
      req.authenticatedUid = decoded.uid;
      next();
    } catch {
      res.status(401).json({ error: "Invalid or expired Firebase authentication token." });
    }
  };
}

/**
 * Verifies the Firebase ID token from `Authorization: Bearer <token>`
 * and attaches the verified UID to `req.authenticatedUid`.
 */
export const verifyAuth = createVerifyAuth();
