import { signal } from '@angular/core';

/**
 * What a payroll dialog does when its save is refused because the record moved (GEN-9, GEN-11; UC-PRL-008, 013, 014, 041, 053, 077, 088,
 * 089, 095): it reads the record again, compares it with what it knew and tells the person. The version the next press sends moves only
 * with that read, never with the refusal's `params.current`, so nothing is overwritten that was not read and shown first.
 */

/** One field of a record: `value` is compared, `text` is shown. */
export interface Field {
  readonly id: string;
  readonly label: string;
  readonly value: string | number | boolean | null;
  readonly text: string;
}

export type Snapshot = readonly Field[];

export interface ConflictRow {
  readonly id: string;
  readonly label: string;
  readonly first: string;
  readonly second: string;
}

/** `changed` lists the fields another save moved; `unchanged` is a save of something else under the same version. */
export interface Notice {
  readonly seq: number;
  readonly kind: 'changed' | 'unchanged';
  readonly fields: readonly string[];
}

export interface ReadFailure {
  readonly key: 'payroll.conflict.unread' | 'payroll.conflict.gone';
  readonly params: Record<string, unknown>;
}

const EMPTY = '—';

/** The fields whose value differs between the two, and those only one of them has. */
export function changedFields(before: Snapshot, after: Snapshot): string[] {
  const earlier = new Map(before.map((field) => [field.id, field.value]));
  const changed = after.filter((field) => (earlier.get(field.id) ?? null) !== field.value).map((field) => field.id);
  const kept = new Set(after.map((field) => field.id));
  return changed.concat(before.filter((field) => !kept.has(field.id) && field.value !== null).map((field) => field.id));
}

/**
 * The notice after a read. One still unanswered (`changed`) stays and gathers what moved since: a second refusal asks again, it never
 * falls back to a plain save.
 */
export function nextNotice(previous: Notice | null, before: Snapshot, stored: Snapshot, seq: number): Notice {
  const pending = previous?.kind === 'changed' ? previous.fields : [];
  const fields = [...new Set([...pending, ...changedFields(before, stored)])];
  return { seq, kind: fields.length > 0 ? 'changed' : 'unchanged', fields };
}

/** The table's rows: the fields of `ids`, with what each side holds. */
export function conflictRows(ids: readonly string[], first: Snapshot, second: Snapshot): ConflictRow[] {
  return ids.map((id) => {
    const left = first.find((field) => field.id === id);
    const right = second.find((field) => field.id === id);
    return { id, label: (right ?? left)?.label ?? id, first: left?.text ?? EMPTY, second: right?.text ?? EMPTY };
  });
}

/** The concurrency state of one dialog: what is stored as last read, the version to send and the notice. */
export class RecordConflict<R> {
  private readonly record = signal<R | null>(null);
  private readonly state = signal<Notice | null>(null);
  private previous: R;
  private sent: number | null;
  private seq = 0;

  readonly notice = this.state.asReadonly();

  constructor(
    initial: R,
    private readonly versionOf: (record: R) => number | null,
    private readonly snapshot: (record: R) => Snapshot
  ) {
    this.record.set(initial);
    this.previous = initial;
    this.sent = versionOf(initial);
  }

  /** The record as last read (the opening one until then). */
  stored(): R {
    return this.record() as R;
  }

  /** What the record held before the last read: the "Antes" of a decision's table. */
  before(): R {
    return this.previous;
  }

  /** The version the next press sends. */
  version(): number | null {
    return this.sent;
  }

  /** The `If-Match` of the next press; empty sends none. */
  ifMatch(): string {
    return this.sent === null ? '' : `"${this.sent}"`;
  }

  /**
   * After a refusal: reads the record again. Answers what to show when it cannot, and then the old version stays, so the next press is
   * refused again.
   */
  async refresh(read: () => Promise<R | null>): Promise<ReadFailure | null> {
    let found: R | null;
    try {
      found = await read();
    } catch {
      return { key: 'payroll.conflict.unread', params: {} };
    }
    if (found === null) return { key: 'payroll.conflict.gone', params: {} };
    const before = this.stored();
    this.state.set(nextNotice(this.state(), this.snapshot(before), this.snapshot(found), ++this.seq));
    this.previous = before;
    this.record.set(found);
    this.sent = this.versionOf(found);
    return null;
  }

  /** "Usar lo guardado": the notice goes and the stored record, already read, is what the form takes. */
  accept(): R {
    this.state.set(null);
    return this.stored();
  }

  /** Another record in the same dialog (the employee picker), with the version that was read with it. */
  reset(record: R): void {
    this.state.set(null);
    this.previous = record;
    this.record.set(record);
    this.sent = this.versionOf(record);
  }
}
