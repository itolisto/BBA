import { describe, expect, it } from 'vitest';
import {
  EMPLOYEE_MARK_TONE,
  LOAN_SORTS,
  PAYMENT_STATES,
  PAYMENT_STATE_TONE,
  REPORT_KINDS,
  RECONCILIATION_TONE,
  employeeMark,
  isInsight,
  isLedgerMonth,
  kindsFor,
  reconciliationState,
  runChoice,
  yearChoices
} from './reports-rules';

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

  it('payment control is an insight report that only the permission opens, never payroll.read alone', () => {
    expect(isInsight('PAYMENT_CONTROL')).toBe(true);
    const only = (...codes: string[]) => kindsFor((code) => codes.includes(code));
    expect(only('payroll.read')).not.toContain('PAYMENT_CONTROL');
    expect(only('payroll.read')).toContain('ADVANCES');
    expect(only('payroll.read', 'payroll.payment_control')).toEqual([...REPORT_KINDS]);
    // The code alone opens that report and none of the salary ones.
    expect(only('payroll.payment_control')).toEqual(['PAYMENT_CONTROL']);
    expect(only()).toEqual([]);
  });

  it('every state of the report has a tone, and a missing lot or a difference is danger', () => {
    expect(Object.keys(PAYMENT_STATE_TONE).sort()).toEqual([...PAYMENT_STATES].sort());
    expect(PAYMENT_STATE_TONE.PAID).toBe('success');
    expect(PAYMENT_STATE_TONE.DIFFERENCE).toBe('danger');
    expect(PAYMENT_STATE_TONE.PENDING_LOT).toBe('danger');
    expect(PAYMENT_STATE_TONE.PARTIAL_PAYMENT).toBe('warning');
  });

  it('an employee is held, different, reconciled or still open, in that order of precedence', () => {
    const row = { authorised: 440000, batched: 440000, difference: 0 };
    expect(employeeMark(row, false)).toBe('RECONCILED');
    expect(employeeMark({ ...row, difference: 440000 }, false)).toBe('OPEN');
    expect(employeeMark({ ...row, batched: null, difference: 440000 }, false)).toBe('OPEN');
    expect(employeeMark({ ...row, batched: 439999 }, false)).toBe('DIFFERENCE');
    expect(employeeMark({ ...row, batched: 439999 }, true)).toBe('HELD');
    expect(EMPLOYEE_MARK_TONE).toEqual({ HELD: 'warning', DIFFERENCE: 'danger', RECONCILED: 'success', OPEN: 'neutral' });
  });

  it('the picker names a run by its number and period', () => {
    expect(
      runChoice({ number: 'NOM-2026-000123', periodStart: '2026-12-01', periodEnd: '2026-12-31' }, (iso) =>
        iso.split('-').reverse().join('/')
      )
    ).toBe('NOM-2026-000123 · 01/12/2026 - 31/12/2026');
  });
});
