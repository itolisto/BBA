import { randomUuid } from './random-uuid';

/**
 * The `Idempotency-Key` of one create (backend/API_CONVENTIONS.md, section 8). A form makes one when it opens and keeps it on every
 * retry of the same intention, so the server never runs the work twice. **A failure never changes it**, whatever the failure: the
 * server stores a key only with a success, so after a refusal the key is still free, and after a lost answer the retry gets the
 * stored answer back, or `422 IDEMPOTENCY_KEY_REUSED` if the data changed in between (the first request was saved; a new key would
 * save a second one). The one exception is an endpoint that commits its first step and then refuses: a sale's void answering
 * `SAL_FEL_CANCEL_REFUSED` has spent its key. The id comes from `randomUuid`, which works on plain HTTP (the AWS demo), where
 * `crypto.randomUUID` is undefined.
 */
export class IdempotencyKey {
  private value = randomUuid();

  /** The key to send now. */
  current(): string {
    return this.value;
  }

  /** A new key, for the next request: after a success, or when the form is reset or turns to another record. Never after a failure. */
  renew(): void {
    this.value = randomUuid();
  }
}
