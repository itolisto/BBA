/**
 * A product's photo in the browser (UC-INV-016, UC-INV-017, BR-INV-019): the checks before sending, the thumbnail drawn on a
 * canvas, and the bare `PUT` of a file to its presigned link (ADR-0019).
 */

export const PHOTO_TYPES = ['image/jpeg', 'image/png', 'image/webp'] as const;
export const PHOTO_EXTENSIONS = ['.jpg', '.jpeg', '.png', '.webp'] as const;
/** Bytes, as the API counts them (BR-INV-019). */
export const PHOTO_MAX = 10_000_000;
export const THUMBNAIL_MAX = 200_000;
/** The thumbnail's longest side, in pixels of the image (not of the screen). */
export const THUMBNAIL_SIDE = 240;

/** The thumbnail's size: the longest side at most [side], never enlarged, at least one pixel. */
export function thumbnailSize(width: number, height: number, side = THUMBNAIL_SIDE): { width: number; height: number } {
  const ratio = Math.min(1, side / Math.max(width, height));
  return { width: Math.max(1, Math.round(width * ratio)), height: Math.max(1, Math.round(height * ratio)) };
}

/** A type the API takes for the photo (the browser's guess; the API reads the bytes). */
export function photoTypeAllowed(type: string): boolean {
  return (PHOTO_TYPES as readonly string[]).includes(type);
}

/**
 * The thumbnail of [file]: upright (the camera's orientation applied), on white, at most 240 px, a JPEG at quality 0.8, or 0.6 when
 * that is over 200 KB. Rejects when the browser cannot read the image or the result is still too heavy.
 */
export async function makeThumbnail(file: Blob): Promise<Blob> {
  const bitmap = await createImageBitmap(file, { imageOrientation: 'from-image' });
  try {
    const size = thumbnailSize(bitmap.width, bitmap.height);
    const canvas = document.createElement('canvas');
    canvas.width = size.width;
    canvas.height = size.height;
    const context = canvas.getContext('2d');
    if (!context) throw new Error('no 2d context');
    context.fillStyle = 'white';
    context.fillRect(0, 0, size.width, size.height);
    context.drawImage(bitmap, 0, 0, size.width, size.height);
    for (const quality of [0.8, 0.6]) {
      const blob = await new Promise<Blob | null>((resolve) => canvas.toBlob(resolve, 'image/jpeg', quality));
      if (blob && blob.size <= THUMBNAIL_MAX) return blob;
    }
    throw new Error('thumbnail too heavy');
  } finally {
    bitmap.close();
  }
}

/**
 * Sends [body] to a presigned link (ADR-0019): a bare request, outside the app's HttpClient, so no cookie, XSRF header or
 * `If-Match` goes to the store, with exactly the headers the API signed.
 */
export async function sendToStore(url: string, headers: Record<string, string>, body: Blob): Promise<void> {
  const answer = await fetch(url, { method: 'PUT', headers, body, credentials: 'omit', mode: 'cors', cache: 'no-store' });
  if (!answer.ok) throw new Error(`store answered ${answer.status}`);
}

/** True when a link that stops working at [expiresAt] has less than [margin] ms left. */
export function linkExpired(expiresAt: string, now = Date.now(), margin = 30_000): boolean {
  return Date.parse(expiresAt) - margin <= now;
}
