/** The store's presigned `PUT`, `core`'s since slice 14b (its third caller). */
export { sendToStore } from '@bba/core';

/** True when a link that stops working at [expiresAt] has less than [margin] ms left. */
export function linkExpired(expiresAt: string, now = Date.now(), margin = 30_000): boolean {
  return Date.parse(expiresAt) - margin <= now;
}
