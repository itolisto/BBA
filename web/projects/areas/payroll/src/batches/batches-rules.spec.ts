import { describe, expect, it } from 'vitest';
import { batchPage, batchSort, batchYears, isWaiting } from './batches-rules';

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

  it('calls a closed run the one that waits for its payment', () => {
    expect([isWaiting('CERRADA'), isWaiting('PAGADA')]).toEqual([true, false]);
  });

  it('calls an approved advance a batch that waits, and an approved ordinary run one that does not', () => {
    expect([isWaiting('APROBADA', 'ANTICIPO'), isWaiting('APROBADA', 'ORDINARIA'), isWaiting('PAGADA', 'ANTICIPO')]).toEqual([
      true,
      false,
      false
    ]);
  });
});
