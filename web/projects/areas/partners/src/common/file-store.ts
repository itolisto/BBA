/**
 * Sends a file to the store with the presigned `PUT` the API answered (ADR-0019; `API_CONVENTIONS.md`, section 10): the headers it
 * named, no cookie. The same three lines as `inventory`'s product photo, which this area may not import (`web/CLAUDE.md`); promote
 * both to a shared helper when a third caller appears.
 */
export async function sendToStore(url: string, headers: Record<string, string>, body: Blob): Promise<void> {
  const answer = await fetch(url, { method: 'PUT', headers, body, credentials: 'omit', mode: 'cors', cache: 'no-store' });
  if (!answer.ok) throw new Error(`store answered ${answer.status}`);
}

/** True when a link that stops working at [expiresAt] has less than [margin] ms left. */
export function linkExpired(expiresAt: string, now = Date.now(), margin = 30_000): boolean {
  return Date.parse(expiresAt) - margin <= now;
}
