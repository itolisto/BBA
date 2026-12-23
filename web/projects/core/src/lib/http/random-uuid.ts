/**
 * A random RFC 4122 version 4 UUID. `crypto.randomUUID` exists only in a secure context (HTTPS or localhost); the AWS demo is
 * served over plain HTTP on an IP, where it is undefined while `crypto.getRandomValues` still works, so this falls back to
 * building the UUID from those bytes (temporary until TLS, docs/backlog.md B-074). Never `Math.random`: a colliding
 * Idempotency-Key would replay another request's stored answer.
 */
export function randomUuid(): string {
  if (typeof crypto.randomUUID === 'function') return crypto.randomUUID();
  const bytes = crypto.getRandomValues(new Uint8Array(16));
  bytes[6] = (bytes[6] & 0x0f) | 0x40; // version 4
  bytes[8] = (bytes[8] & 0x3f) | 0x80; // variant 10xx
  const hex = Array.from(bytes, (byte) => byte.toString(16).padStart(2, '0')).join('');
  return `${hex.slice(0, 8)}-${hex.slice(8, 12)}-${hex.slice(12, 16)}-${hex.slice(16, 20)}-${hex.slice(20)}`;
}
