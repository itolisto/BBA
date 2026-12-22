import type { DecisionBoardRow } from '@bba/api';
import { describe, expect, it } from 'vitest';
import {
  type Choice,
  type DraftValues,
  batchStanding,
  buildBatch,
  chosenOf,
  decidedOf,
  decisionsOf,
  fieldPathOf,
  problemOf,
  reconcile,
  refusalOf,
  resultKey,
  rowKey,
  staleRefusal,
  validSort
} from './decisions-rules';

function row(type: DecisionBoardRow['type'], id: string, extra: Partial<DecisionBoardRow> = {}): DecisionBoardRow {
  return {
    type,
    id,
    version: 1,
    employeeId: 'e1',
    employeeCode: 'EM-D01',
    kind: type === 'PAY_CHANGE' ? 'COMISION' : 'IDENTIDAD',
    proposedBy: { id: 'u1', name: 'Ana' },
    proposedAt: '2026-12-15T14:00:00Z',
    own: false,
    decidable: true,
    salaryTypedBack: false,
    review: {} as never,
    ...extra
  };
}

const draft = (decision: DraftValues['decision'], note = '', salary: number | null = null): DraftValues => ({ decision, note, salary });
const choice = (r: DecisionBoardRow, d: DraftValues): Choice => ({ row: r, draft: d });

describe('the decisions each kind offers', () => {
  it('offers a staff document an authorisation or a return, never a close', () => {
    expect(decisionsOf('STAFF_DOCUMENT')).toEqual(['AUTORIZAR', 'DEVOLVER']);
    expect(decisionsOf('PAY_CHANGE')).toEqual(['AUTORIZAR', 'DEVOLVER', 'CERRAR']);
    expect(decisionsOf('FILE_CHANGE')).toEqual(['AUTORIZAR', 'DEVOLVER', 'CERRAR']);
  });
});

describe('what keeps a row from being saved', () => {
  const salary = row('PAY_CHANGE', 'p1', { kind: 'SUELDO', salaryTypedBack: true });

  it('requires a note to return or close, of 3 characters or more', () => {
    const file = row('FILE_CHANGE', 'f1');
    expect(problemOf(file, draft('DEVOLVER'))).toBe('NOTE_REQUIRED');
    expect(problemOf(file, draft('CERRAR', '  no '))).toBe('NOTE_REQUIRED');
    expect(problemOf(file, draft('DEVOLVER', 'Falta el respaldo'))).toBeNull();
  });

  it('leaves the note of an authorisation optional, but refuses a long or multi-line one', () => {
    const file = row('FILE_CHANGE', 'f1');
    expect(problemOf(file, draft('AUTORIZAR'))).toBeNull();
    expect(problemOf(file, draft('AUTORIZAR', 'x'.repeat(301)))).toBe('NOTE_TOO_LONG');
    expect(problemOf(file, draft('AUTORIZAR', 'una\notra'))).toBe('NOTE_MULTILINE');
  });

  it('asks the salary typed back to authorise a salary change, and only then', () => {
    expect(problemOf(salary, draft('AUTORIZAR'))).toBe('SALARY_REQUIRED');
    expect(problemOf(salary, draft('AUTORIZAR', '', 0))).toBe('SALARY_OUT_OF_RANGE');
    expect(problemOf(salary, draft('AUTORIZAR', '', 450_000))).toBeNull();
    expect(problemOf(salary, draft('DEVOLVER', 'Revisar el monto'))).toBeNull();
    expect(problemOf(row('PAY_CHANGE', 'p2'), draft('AUTORIZAR'))).toBeNull();
  });

  it('has no problem while nothing is chosen', () => {
    expect(problemOf(salary, draft(null))).toBeNull();
  });
});

describe('the batch', () => {
  const salary = row('PAY_CHANGE', 'p1', { kind: 'SUELDO', salaryTypedBack: true, version: 3 });
  const file = row('FILE_CHANGE', 'f1', { version: 2 });
  const doc = row('STAFF_DOCUMENT', 'd1');
  const own = row('PAY_CHANGE', 'p9', { own: true, decidable: false });

  it('holds only the rows with a choice that the person may decide, in the board order, with their versions', () => {
    const choices = [
      choice(salary, draft('AUTORIZAR', ' Verificado ', 450_000)),
      choice(file, draft('DEVOLVER', 'Falta el documento que respalda')),
      choice(doc, draft('AUTORIZAR', 'nota que no va')),
      choice(row('PAY_CHANGE', 'p2'), draft(null)),
      choice(own, draft('AUTORIZAR'))
    ];
    expect(chosenOf(choices)).toHaveLength(3);
    expect(buildBatch(choices)).toEqual([
      { type: 'PAY_CHANGE', id: 'p1', version: 3, decision: 'AUTORIZAR', note: 'Verificado', salary: 450_000 },
      { type: 'FILE_CHANGE', id: 'f1', version: 2, decision: 'DEVOLVER', note: 'Falta el documento que respalda' },
      { type: 'STAFF_DOCUMENT', id: 'd1', version: 1, decision: 'AUTORIZAR' }
    ]);
  });

  it('sends no salary except on the authorisation of a salary change, and no empty optional note', () => {
    const items = buildBatch([
      choice(salary, draft('DEVOLVER', 'Monto equivocado', 450_000)),
      choice(file, draft('AUTORIZAR', '   ', 5)),
      choice(row('PAY_CHANGE', 'p2'), draft('AUTORIZAR', '', 100))
    ]);
    expect(items[0]).toEqual({ type: 'PAY_CHANGE', id: 'p1', version: 3, decision: 'DEVOLVER', note: 'Monto equivocado' });
    expect(items[1]).toEqual({ type: 'FILE_CHANGE', id: 'f1', version: 2, decision: 'AUTORIZAR' });
    expect(items[2]).toEqual({ type: 'PAY_CHANGE', id: 'p2', version: 1, decision: 'AUTORIZAR' });
  });

  it('counts the choices and those that cannot be sent', () => {
    const standing = batchStanding([
      choice(salary, draft('AUTORIZAR')),
      choice(file, draft('DEVOLVER', 'Falta el documento')),
      choice(doc, draft(null))
    ]);
    expect(standing).toEqual({ count: 2, problems: 1, tooMany: false });
    const many = Array.from({ length: 101 }, (_, index) => choice(row('FILE_CHANGE', `f${index}`), draft('AUTORIZAR')));
    expect(batchStanding(many).tooMany).toBe(true);
  });
});

describe('the answers the board reads', () => {
  it('reads the item a refusal names, and a field path of an item', () => {
    expect(refusalOf({ item: 1, type: 'FILE_CHANGE', id: 'f1', current: 3 })).toEqual({ item: 1, type: 'FILE_CHANGE', id: 'f1' });
    expect(refusalOf({})).toEqual({ item: null, type: null, id: null });
    expect(refusalOf({ item: 0 }).item).toBe(0);
    expect(fieldPathOf('items[2].note')).toEqual({ item: 2, field: 'note' });
    expect(fieldPathOf('items')).toBeNull();
  });

  it('tells the refusals that say the board is out of date', () => {
    for (const code of ['VERSION_CONFLICT', 'PRL_REQUEST_STALE', 'PRL_CHANGE_STATUS_INVALID', 'RESOURCE_NOT_FOUND']) {
      expect(staleRefusal(code)).toBe(true);
    }
    for (const code of ['APR_SEGREGATION_OF_DUTIES', 'PRL_CHANGE_CONFIRMATION_MISMATCH', 'PRL_DECISION_NOTE_INVALID']) {
      expect(staleRefusal(code)).toBe(false);
    }
  });

  it('picks the sentence of a result, the bank details apart', () => {
    expect(resultKey({ status: 'APROBADO' })).toBe('APROBADO');
    expect(resultKey({ status: 'AUTORIZADA', bankVerified: null })).toBe('AUTORIZADA');
    expect(resultKey({ status: 'AUTORIZADA', bankVerified: false })).toBe('AUTORIZADA_BANK_UNVERIFIED');
    expect(resultKey({ status: 'AUTORIZADA', bankVerified: true })).toBe('AUTORIZADA_BANK_VERIFIED');
  });

  it('reads the decided items of the answer, and nothing from a shape it does not know', () => {
    expect(
      decidedOf({ decided: [{ type: 'PAY_CHANGE', id: 'p1', decision: 'AUTORIZAR', status: 'APROBADO', version: 2 }, 5, null] })
    ).toHaveLength(1);
    expect(decidedOf(null)).toEqual([]);
    expect(decidedOf({ decided: 'x' })).toEqual([]);
  });

  it('keeps a sort the board takes, else the oldest first', () => {
    expect(validSort('-employeeCode')).toBe('-employeeCode');
    expect(validSort('bogus')).toBe('proposedAt');
    expect(validSort(null)).toBe('proposedAt');
  });
});

describe('the choices when the board is read again', () => {
  const rows = [row('PAY_CHANGE', 'p1', { version: 2 }), row('FILE_CHANGE', 'f1', { version: 2 })];
  const held = new Map([
    [rowKey({ type: 'PAY_CHANGE', id: 'p1' }), 1],
    [rowKey({ type: 'FILE_CHANGE', id: 'f1' }), 2],
    [rowKey({ type: 'STAFF_DOCUMENT', id: 'd1' }), 1]
  ]);

  it('drops the choice of a row that moved and, when the whole board was read, of one that is gone', () => {
    const result = reconcile(held, rows, true);
    expect([...result.keep]).toEqual(['FILE_CHANGE:f1']);
    expect(result.changed).toEqual(['PAY_CHANGE:p1']);
    expect(result.gone).toEqual(['STAFF_DOCUMENT:d1']);
  });

  it('keeps the choice of a row on a page not read now', () => {
    const result = reconcile(held, rows, false);
    expect(result.keep.has('STAFF_DOCUMENT:d1')).toBe(true);
    expect(result.gone).toEqual([]);
  });
});
