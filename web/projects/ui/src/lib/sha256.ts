/**
 * SHA-256 as 64 lower-case hexadecimal characters, through `crypto.subtle`, which needs a secure context (HTTPS or localhost;
 * web/CLAUDE.md). One copy for the imports' file hash (`csv.ts`) and the association's loan terms hash (BR-ASO-018).
 */
export async function sha256Hex(bytes: Uint8Array<ArrayBuffer>): Promise<string> {
  const digest = new Uint8Array(await crypto.subtle.digest('SHA-256', bytes));
  return Array.from(digest, (byte) => byte.toString(16).padStart(2, '0')).join('');
}
