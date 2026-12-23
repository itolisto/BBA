import { describe, expect, it } from 'vitest';
import { RecordConflict, type Snapshot, changedFields, conflictRows, nextNotice } from './record-conflict';

interface Sample {
  version: number | null;
  name: string | null;
  amount: number | null;
}

const fields = (sample: Sample): Snapshot => [
  { id: 'name', label: 'Nombre', value: sample.name, text: sample.name ?? '—' },
  { id: 'amount', label: 'Monto', value: sample.amount, text: sample.amount === null ? '—' : String(sample.amount) }
];

const opening: Sample = { version: 1, name: 'a', amount: 10 };
const conflictOf = (initial: Sample = opening) => new RecordConflict<Sample>(initial, (sample) => sample.version, fields);

describe('a version conflict in a payroll dialog (GEN-9, GEN-11)', () => {
  it('finds the fields that moved, appeared and went', () => {
    expect(changedFields(fields(opening), fields(opening))).toEqual([]);
    expect(changedFields(fields(opening), fields({ ...opening, amount: 11 }))).toEqual(['amount']);
    const one: Snapshot = [{ id: 'x', label: 'X', value: 1, text: '1' }];
    expect(changedFields([], one)).toEqual(['x']);
    expect(changedFields(one, [])).toEqual(['x']);
    // A field that is only absent or empty on both sides did not change.
    expect(changedFields([], [{ id: 'x', label: 'X', value: null, text: '—' }])).toEqual([]);
    expect(changedFields([{ id: 'x', label: 'X', value: null, text: '—' }], [])).toEqual([]);
  });

  it('says "unchanged" when nothing of the record moved, and keeps an unanswered notice asking', () => {
    expect(nextNotice(null, fields(opening), fields(opening), 1)).toEqual({ seq: 1, kind: 'unchanged', fields: [] });
    const first = nextNotice(null, fields(opening), fields({ ...opening, amount: 11 }), 1);
    expect(first).toEqual({ seq: 1, kind: 'changed', fields: ['amount'] });
    expect(nextNotice(first, fields(opening), fields(opening), 2)).toEqual({ seq: 2, kind: 'changed', fields: ['amount'] });
    expect(nextNotice(first, fields(opening), fields({ ...opening, name: 'b' }), 2).fields).toEqual(['amount', 'name']);
  });

  it('lays out the rows with a dash for the side that has no such field', () => {
    expect(conflictRows(['amount'], fields(opening), [])).toEqual([{ id: 'amount', label: 'Monto', first: '10', second: '—' }]);
    expect(conflictRows(['amount'], [], fields(opening))).toEqual([{ id: 'amount', label: 'Monto', first: '—', second: '10' }]);
  });

  it('takes the version of the record it read, and compares a second refusal with that read', async () => {
    const conflict = conflictOf();
    expect(conflict.ifMatch()).toBe('"1"');
    expect(await conflict.refresh(async () => ({ version: 5, name: 'a', amount: 10 }))).toBeNull();
    expect(conflict.version()).toBe(5);
    expect(conflict.notice()?.kind).toBe('unchanged');

    expect(await conflict.refresh(async () => ({ version: 7, name: 'a', amount: 20 }))).toBeNull();
    expect(conflict.ifMatch()).toBe('"7"');
    expect(conflict.notice()).toMatchObject({ kind: 'changed', fields: ['amount'] });
    expect(conflict.before().amount).toBe(10);
    expect(conflict.stored().amount).toBe(20);

    const seq = conflict.notice()?.seq ?? 0;
    expect(await conflict.refresh(async () => ({ version: 8, name: 'z', amount: 20 }))).toBeNull();
    expect(conflict.notice()).toMatchObject({ kind: 'changed', fields: ['amount', 'name'], seq: seq + 1 });
  });

  it('keeps the old version when the read fails or the record is gone, so the next press is refused again', async () => {
    const conflict = conflictOf();
    expect(await conflict.refresh(() => Promise.reject(new Error('offline')))).toEqual({ key: 'payroll.conflict.unread', params: {} });
    expect(await conflict.refresh(async () => null)).toEqual({ key: 'payroll.conflict.gone', params: {} });
    expect(conflict.ifMatch()).toBe('"1"');
    expect(conflict.notice()).toBeNull();
    expect(conflict.stored()).toBe(opening);
  });

  it('sends no If-Match for a record that does not exist yet, and one once it appeared', async () => {
    const conflict = conflictOf({ version: null, name: null, amount: null });
    expect(conflict.ifMatch()).toBe('');
    await conflict.refresh(async () => ({ version: 0, name: 'a', amount: 1 }));
    expect(conflict.ifMatch()).toBe('"0"');
    await conflict.refresh(async () => ({ version: null, name: null, amount: null }));
    expect(conflict.ifMatch()).toBe('');
    expect(conflict.notice()?.kind).toBe('changed');
  });

  it('drops the notice on "Usar lo guardado" and on another record', async () => {
    const conflict = conflictOf();
    await conflict.refresh(async () => ({ version: 2, name: 'b', amount: 10 }));
    expect(conflict.accept().name).toBe('b');
    expect(conflict.notice()).toBeNull();
    expect(conflict.version()).toBe(2);
    await conflict.refresh(async () => ({ version: 3, name: 'c', amount: 10 }));
    conflict.reset(opening);
    expect(conflict.notice()).toBeNull();
    expect(conflict.version()).toBe(1);
  });
});
