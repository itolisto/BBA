import { IdempotencyKey } from '@bba/core';

/**
 * One `Idempotency-Key` per record written from the same form (GEN-10): a retry on a record sends its key again whatever failed,
 * even after another record was tried in between; another record is another request.
 */
export class RecordKeys {
  private readonly keys = new Map<string, IdempotencyKey>();

  /** The key to send for [record]. */
  of(record: string): string {
    const key = this.keys.get(record) ?? new IdempotencyKey();
    this.keys.set(record, key);
    return key.current();
  }

  /** After a success, so the same record written again is a new request. */
  forget(record: string): void {
    this.keys.delete(record);
  }

  clear(): void {
    this.keys.clear();
  }
}
