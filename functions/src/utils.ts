export const MESSAGE_RETENTION_DAYS = 15;
export const MESSAGE_RETENTION_MS = MESSAGE_RETENTION_DAYS * 24 * 60 * 60 * 1000;

/**
 * Computes message expiration epoch millis (15 days after creation).
 */
export function computeExpiresAtMillis(sentAtMillis: number): number {
  return sentAtMillis + MESSAGE_RETENTION_MS;
}

/**
 * Extracts the Firebase Storage object path from a download URL or gs:// URI.
 * Returns null if the URL does not match a known Storage URL format.
 */
export function extractStorageObjectPath(imageUrl: string): string | null {
  if (!imageUrl) return null;

  if (imageUrl.startsWith("gs://")) {
    const withoutScheme = imageUrl.slice("gs://".length);
    const slashIdx = withoutScheme.indexOf("/");
    if (slashIdx === -1 || slashIdx === withoutScheme.length - 1) return null;
    return withoutScheme.slice(slashIdx + 1);
  }

  try {
    const parsed = new URL(imageUrl);
    // Format: https://firebasestorage.googleapis.com/v0/b/<bucket>/o/<encodedPath>?alt=media...
    const marker = "/o/";
    const idx = parsed.pathname.indexOf(marker);
    if (idx === -1) return null;
    const encodedPath = parsed.pathname.slice(idx + marker.length);
    if (!encodedPath) return null;
    return decodeURIComponent(encodedPath);
  } catch {
    return null;
  }
}
