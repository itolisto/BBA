import { describe, expect, it } from 'vitest';
import {
  canCompleteReference,
  confirmMessageKey,
  fromBatches,
  latestDiscount,
  methodOfMedium,
  monthEnd,
  payrollStateOf,
  referenceProblem,
  salaryAdvanceBody
} from './salary-advance-rules';

describe('salary advance rules (UC-PAY-071, UC-PAY-072)', () => {
  it('reads the medium of payroll batches', () => {
    expect(methodOfMedium('transferencia')).toBe('ACH');
    expect(methodOfMedium('cheque')).toBe('CHEQUE');
    expect(methodOfMedium(undefined)).toBe('CHEQUE');
    expect(methodOfMedium('otro')).toBe('CHEQUE');
    expect(fromBatches('lotes')).toBe(true);
    expect(fromBatches(undefined)).toBe(false);
  });

  it('finds the end of the month and the latest discount date', () => {
    expect(monthEnd('2026-12-19')).toBe('2026-12-31');
    expect(monthEnd('2028-02-03')).toBe('2028-02-29');
    expect(monthEnd('2026-04-30')).toBe('2026-04-30');
    expect(latestDiscount('2026-12-19')).toBe('2027-12-19');
  });

  it('asks a cheque for its number and lets a transfer wait for its reference', () => {
    expect(referenceProblem('CHEQUE', '')).toBe('required');
    expect(referenceProblem('CHEQUE', '12AB')).toBe('format');
    expect(referenceProblem('CHEQUE', '1234')).toBeNull();
    expect(referenceProblem('ACH', '')).toBeNull();
    expect(referenceProblem('ACH', 'ACH-0001/2')).toBeNull();
    expect(referenceProblem('ACH', 'a;b')).toBe('format');
  });

  it('builds the body, leaving out what is empty', () => {
    const body = salaryAdvanceBody({
      employeeId: 'e',
      branchId: 'b',
      bankAccountId: 'k',
      method: 'ACH',
      reference: ' ',
      advanceDate: '2026-12-19',
      discountDate: '2026-12-31',
      amount: 30000,
      purpose: ''
    });
    expect(body).toEqual({
      employeeId: 'e',
      branchId: 'b',
      bankAccountId: 'k',
      method: 'ACH',
      advanceDate: '2026-12-19',
      discountDate: '2026-12-31',
      amount: 30000
    });
  });

  it('labels payroll state', () => {
    expect(payrollStateOf(null)).toBeNull();
    expect(payrollStateOf({ status: 'SIN_CONFIRMAR' })?.key).toBe('purchasing.salaryAdvance.state.SIN_CONFIRMAR');
    expect(payrollStateOf({ status: 'EN_CORRIDA', decision: 'DIFERIR' })?.key).toBe('purchasing.salaryAdvance.state.DIFERIDO');
    expect(payrollStateOf({ status: 'EN_CORRIDA', decision: 'DESCONTAR' })?.key).toBe('purchasing.salaryAdvance.state.EN_CORRIDA');
    expect(payrollStateOf({ status: 'DESCONTADO' })?.tone).toBe('success');
  });

  it('offers the late reference on a posted transfer of a salary advance only', () => {
    const can = (code: string) => code === 'payment_reference.update';
    const base = { status: 'CONTABILIZADO', method: 'ACH', advances: [{ kind: 'SUELDO' }] };
    expect(canCompleteReference(base, can)).toBe(true);
    expect(canCompleteReference({ ...base, method: 'CHEQUE' }, can)).toBe(false);
    expect(canCompleteReference({ ...base, status: 'PENDIENTE_APROBACION' }, can)).toBe(false);
    expect(canCompleteReference({ ...base, advances: [{ kind: 'EMPLEADO' }] }, can)).toBe(false);
    expect(canCompleteReference(base, () => false)).toBe(false);
  });

  it('says a salary advance is cancelled, not left waiting, when its payment is rejected or voided', () => {
    const salary = { advances: [{ kind: 'SUELDO' }] };
    const ordinary = { advances: [{ kind: 'EMPLEADO' }] };
    expect(confirmMessageKey('reject', salary)).toBe('purchasing.employeePaymentPage.confirm.reject.messageSalary');
    expect(confirmMessageKey('void', salary)).toBe('purchasing.employeePaymentPage.confirm.void.messageSalary');
    expect(confirmMessageKey('reject', ordinary)).toBe('purchasing.employeePaymentPage.confirm.reject.message');
    expect(confirmMessageKey('void', { advances: [] })).toBe('purchasing.employeePaymentPage.confirm.void.message');
  });
});
