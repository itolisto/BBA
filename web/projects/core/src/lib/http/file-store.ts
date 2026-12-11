/**
 * Sends a file to the store with the presigned `PUT` the API answered (ADR-0019; `API_CONVENTIONS.md`, section 10): the headers it
 * named, no cookie. Promoted here with its third caller (slice 14b stage 2, the non-FEL document's support in `widgets`), beside
 * `inventory`'s product photo and `partners`' supplier documents.
 */
export async function sendToStore(url: string, headers: Record<string, string>, body: Blob): Promise<void> {
  const answer = await fetch(url, { method: 'PUT', headers, body, credentials: 'omit', mode: 'cors', cache: 'no-store' });
  if (!answer.ok) throw new Error(`store answered ${answer.status}`);
}
