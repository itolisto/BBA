import { describe, expect, it } from 'vitest';
import { confirmationDifference, depositCandidates, depositStatusOf, lineCandidates, pairFits, pairReason } from './deposit-rules';

describe('deposit rules (UC-POS-021..023)', () => {
  it('reads the status filter, in transit by default', () => {
    expect(depositStatusOf(undefined)).toBe('EN_TRANSITO');
    expect(depositStatusOf('CONFIRMADO')).toBe('CONFIRMADO');
    expect(depositStatusOf('OTRO')).toBe('EN_TRANSITO');
  });

  it('a difference is what the bank credited less the deposit', () => {
    expect(confirmationDifference(99_500, 100_000)).toBe(-500);
    expect(confirmationDifference(100_000, 100_000)).toBe(0);
    expect(confirmationDifference(0, 100_000)).toBe(-100_000);
  });

  it('offers the pending credit lines, nearest the deposit first, then by date and position', () => {
    const line = (id: string, amount: number, date: string, position: number, status = 'PENDIENTE') => ({
      id,
      amount,
      date,
      position,
      status
    });
    const lines = [
      line('far', 50_000, '2026-11-02', 1),
      line('debit', -100_000, '2026-11-02', 2),
      line('done', 100_000, '2026-11-02', 3, 'CONCILIADA'),
      line('late', 99_000, '2026-11-05', 4),
      line('near', 99_000, '2026-11-03', 5),
      line('exact', 100_000, '2026-11-09', 6)
    ];
    expect(lineCandidates(lines, 100_000).map((item) => item.id)).toEqual(['exact', 'near', 'late', 'far']);
  });

  it('offers the deposits in transit, the line account first, then the nearest amount, then the oldest', () => {
    const deposit = (id: string, amount: number, depositDate: string, bank: string | null, status = 'EN_TRANSITO') => ({
      id,
      amount,
      depositDate,
      status,
      bankAccount: bank ? { id: bank, name: bank, bankName: bank } : undefined
    });
    const deposits = [
      deposit('other-exact', 100_000, '2026-11-01', 'B'),
      deposit('own-far', 10_000, '2026-11-01', 'A'),
      deposit('own-near-new', 99_000, '2026-11-04', 'A'),
      deposit('own-near-old', 99_000, '2026-11-02', 'A'),
      deposit('confirmed', 100_000, '2026-11-01', 'A', 'CONFIRMADO'),
      deposit('hidden-bank', 100_000, '2026-11-01', null)
    ];
    expect(depositCandidates(deposits, 'A', 100_000).map((item) => item.id)).toEqual([
      'own-near-old',
      'own-near-new',
      'own-far',
      'hidden-bank',
      'other-exact'
    ]);
  });

  it('a pair fits only when the line is both deposits exactly', () => {
    expect(pairFits(150_000, 100_000, 50_000)).toBe(true);
    expect(pairFits(150_000, 100_000, 40_000)).toBe(false);
    expect(pairFits(150_000, 100_000, null)).toBe(false);
    expect(pairReason('  Un solo crédito ', 'BOL-1', 'BOL-2')).toBe('Un solo crédito (BOL-1 + BOL-2)');
  });
});
