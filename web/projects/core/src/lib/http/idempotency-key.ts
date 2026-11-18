/**
 * The `Idempotency-Key` of one create (backend/API_CONVENTIONS.md, section 8). A form makes one when it opens and keeps it on every
 * retry of the same request, including after a 503, a timeout or a `409 IDEMPOTENCY_IN_PROGRESS`, so the server never runs the work
 * twice. It is replaced only after a success (the next entry is a new request) or when the form is reset.
 *
 * A refused request stores nothing on the server, so the key may stay while the user corrects the form; a stored success
 * answered for the same key is replayed, which is exactly what a retry wants.
 */
export class IdempotencyKey {
  private value = crypto.randomUUID();

  /** The key to send now. */
  current(): string {
    return this.value;
  }

  /** A new key, for the next request. */
  renew(): void {
    this.value = crypto.randomUUID();
  }
}
