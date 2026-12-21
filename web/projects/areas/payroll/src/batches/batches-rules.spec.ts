import { describe, expect, it } from 'vitest';
import { BATCH_STATUSES, batchNumber, batchPage, batchRoute, batchSort, batchTone, batchYears, isWaiting } from './batches-rules';

describe('Lotes de nómina on screen (UC-PRL-050)', () => {
  it('sorts by the whitelisted columns only, newest number first by default', () => {
    expect(batchSort(null)).toBe('-number');
    expect(batchSort('number')).toBe('number');
    expect(batchSort('-periodStart')).toBe('-periodStart');
    expect(batchSort('netTotal')).toBe('-number');
    expect(batchSort('-foo')).toBe('-number');
  });

  it('reads the page as a positive whole number', () => {
    expect([batchPage(null), batchPage('3'), batchPage('0'), batchPage('x'), batchPage('1.5')]).toEqual([1, 3, 1, 1, 1]);
  });

  it('offers the current year and the three before it', () => {
    expect(batchYears(2026)).toEqual([2026, 2025, 2024, 2023]);
  });

  it('lists the lots by their two states and calls the unpaid one the batch that waits (RUN-1)', () => {
    expect([...BATCH_STATUSES]).toEqual(['POR_PAGAR', 'PAGADO']);
    expect([isWaiting('POR_PAGAR'), isWaiting('PAGADO')]).toEqual([true, false]);
    expect([batchTone('POR_PAGAR'), batchTone('PAGADO')]).toEqual(['warning', 'success']);
  });

  it('opens the lot of a row that has one, and the run of a row built before the lots', () => {
    expect(batchRoute({ lotId: 'l1', runId: 'r1' })).toEqual(['/nomina/lotes', 'l1']);
    expect(batchRoute({ lotId: null, runId: 'r1' })).toEqual(['/nomina/planillas', 'r1']);
    expect(batchNumber({ lotNumber: 'LOT-2026-000001', number: 'NOM-1' })).toBe('LOT-2026-000001');
    expect(batchNumber({ lotNumber: null, number: 'NOM-1' })).toBe('NOM-1');
  });
});
