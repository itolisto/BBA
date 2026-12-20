import { describe, expect, it } from 'vitest';
import { cellCodeKey, cellsOf, lotActions, monthOf, shiftMonth, statusOf } from './lot-rules';

const all = () => true;
const none = () => false;
const clean = { id: 'r', last: true, clean: true } as never;
const dirty = { id: 'r', last: true, clean: false } as never;

describe('the lot of discounts', () => {
  it('reads a month and a status only when the API takes them', () => {
    expect(monthOf('2026-12')).toBe('2026-12');
    expect(monthOf('2026-13')).toBeNull();
    expect(monthOf('1999-12')).toBeNull();
    expect(monthOf(null)).toBeNull();
    expect(statusOf('ENVIADO')).toBe('ENVIADO');
    expect(statusOf('x')).toBeNull();
  });

  it('moves a month across the year', () => {
    expect(shiftMonth('2026-12', 1)).toBe('2027-01');
    expect(shiftMonth('2026-01', -1)).toBe('2025-12');
    expect(shiftMonth('2026-06', 0)).toBe('2026-06');
  });

  it('offers a send only to an issued lot and an apply only after a clean return', () => {
    expect(lotActions({ status: 'EMITIDO', cancelPending: false }, all)).toMatchObject({
      send: true,
      upload: false,
      apply: false,
      cancel: true
    });
    expect(lotActions({ status: 'ENVIADO', cancelPending: false, returns: [] }, all)).toMatchObject({
      send: false,
      upload: true,
      apply: false
    });
    expect(lotActions({ status: 'ENVIADO', cancelPending: false, returns: [dirty] }, all).apply).toBe(false);
    expect(lotActions({ status: 'ENVIADO', cancelPending: false, returns: [clean] }, all).apply).toBe(true);
  });

  it('leaves the decision to a cancellation waiting and takes the lot out of the other actions', () => {
    const waiting = lotActions({ status: 'ENVIADO', cancelPending: true, returns: [clean] }, all);
    expect(waiting).toMatchObject({ send: false, upload: false, apply: false, cancel: false, decideCancel: true });
    expect(lotActions({ status: 'APLICADO', cancelPending: false }, all)).toMatchObject({
      cancel: false,
      decideCancel: false,
      download: true
    });
    expect(lotActions({ status: 'ANULADO', cancelPending: false }, all).download).toBe(true);
  });

  it('offers nothing to who holds no code', () => {
    expect(lotActions({ status: 'EMITIDO', cancelPending: false }, none)).toMatchObject({
      send: false,
      cancel: false,
      decideCancel: false
    });
  });

  it('names the texts of the cell codes and reads the cells of an answer', () => {
    expect(cellCodeKey('OVER_REQUESTED')).toBe('association.lots.cell.OVER_REQUESTED');
    expect(cellCodeKey('SOMETHING_NEW')).toBeNull();
    expect(cellsOf({ cells: [{ cell: 'I7', code: 'NEGATIVE' }, { code: 'NOT_XLSX' }, 3] })).toEqual([
      { cell: 'I7', code: 'NEGATIVE' },
      { cell: null, code: 'NOT_XLSX' }
    ]);
    expect(cellsOf(undefined)).toEqual([]);
  });
});
