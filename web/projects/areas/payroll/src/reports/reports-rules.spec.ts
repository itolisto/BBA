import { describe, expect, it } from 'vitest';
import { LOAN_SORTS, REPORT_KINDS, RECONCILIATION_TONE, isInsight, isLedgerMonth, reconciliationState, yearChoices } from './reports-rules';

describe('reports-rules', () => {
  it('the loans report is a component of its own, like the three of T-PRL P4', () => {
    expect(REPORT_KINDS).toContain('LOANS');
    for (const kind of ['PROVISIONS', 'BENEFITS', 'EVENTS', 'LOANS']) expect(isInsight(kind)).toBe(true);
    for (const kind of ['SALARY_BOOK', 'IGSS', 'ISR', 'CERTIFICATE']) expect(isInsight(kind)).toBe(false);
    expect(isInsight(null)).toBe(false);
  });

  it('the loans report reads newest first by default, and in the three orders the endpoint sorts by', () => {
    expect(LOAN_SORTS[0]).toBe('-createdAt');
    expect([...LOAN_SORTS]).toEqual(['-createdAt', '-balance', 'employeeCode']);
  });

  it('lists the last years newest first', () => {
    expect(yearChoices('2026-12-18', 3)).toEqual(['2026', '2025', '2024']);
  });

  it('the advance ledger is an insight report that takes a month of YYYY-MM only', () => {
    expect(REPORT_KINDS).toContain('ADVANCES');
    expect(isInsight('ADVANCES')).toBe(true);
    for (const month of ['2026-11', '2026-01', '2026-12']) expect(isLedgerMonth(month)).toBe(true);
    for (const month of ['2026-13', '2026-00', '2026-1', '11/2026', '2026-11-01', '', null, undefined])
      expect(isLedgerMonth(month)).toBe(false);
  });

  it('an account is reconciled or shows a difference, never colour alone', () => {
    expect(reconciliationState(true)).toBe('RECONCILED');
    expect(reconciliationState(false)).toBe('DIFFERENCE');
    expect(RECONCILIATION_TONE).toEqual({ RECONCILED: 'success', DIFFERENCE: 'danger' });
  });
});
