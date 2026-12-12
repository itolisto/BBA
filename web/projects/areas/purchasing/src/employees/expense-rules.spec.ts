import { describe, expect, it } from 'vitest';
import {
  type DraftReceipt,
  balanceLeft,
  employeeAdvanceActionsOf,
  employeeAdvanceBody,
  employeePaymentActionsOf,
  employeePaymentBody,
  expenseReportActionsOf,
  expenseReportBody,
  expenseReportListQuery,
  liveReportsOf,
  receiptComplete,
  receiptsTotal,
  reportMinDate
} from './expense-rules';

const ID = '0b6d3c55-6f7e-4f0a-9d3c-1c2b3a4d5e6f';
const all = () => true;
const only =
  (...codes: string[]) =>
  (code: string) =>
    codes.includes(code);

const receipt = (over: Partial<DraftReceipt> = {}): DraftReceipt => ({
  description: ' Almuerzo ',
  documentRef: ' REC-1 ',
  documentDate: '2026-12-01',
  issuerName: ' ',
  accountId: 'acc',
  branchId: 'br',
  costCenterId: null,
  businessLineId: 'bl',
  projectId: null,
  amount: 12_500,
  ...over
});

describe('expenseReportListQuery (UC-PAY-041)', () => {
  it('reads the URL, dropping what the API would refuse', () => {
    expect(expenseReportListQuery({}, 50)).toEqual({ sort: '-reportDate', page: 1, size: 50 });
    expect(
      expenseReportListQuery({ estado: 'CONTABILIZADO,NADA', anticipo: ID, desde: '2026-12-01', hasta: '2026-11-01', q: ' GAS ', orden: 'total' }, 20)
    ).toEqual({ status: ['CONTABILIZADO'], advanceId: ID, from: '2026-12-01', q: 'GAS', sort: 'total', page: 1, size: 20 });
    expect(expenseReportListQuery({ anticipo: '1', orden: 'reason', pagina: '3' }, 50)).toEqual({ sort: '-reportDate', page: 3, size: 50 });
  });
});

describe('receipts (UC-PAY-043)', () => {
  it('knows when a receipt has what it must', () => {
    expect(receiptComplete(receipt())).toBe(true);
    expect(receiptComplete(receipt({ description: '  ' }))).toBe(false);
    expect(receiptComplete(receipt({ accountId: null }))).toBe(false);
    expect(receiptComplete(receipt({ amount: null }))).toBe(false);
    expect(receiptComplete(receipt({ documentDate: '' }))).toBe(false);
  });

  it('adds the receipts and tells what is left of the advance', () => {
    const receipts = [receipt({ amount: 10_000 }), receipt({ amount: null }), receipt({ amount: 5_000 })];
    expect(receiptsTotal(receipts)).toBe(15_000);
    expect(balanceLeft(20_000, receipts)).toBe(5_000);
    expect(balanceLeft(15_000, receipts)).toBe(0);
    expect(balanceLeft(10_000, receipts)).toBe(-5_000);
  });

  it('builds the body with the texts trimmed and the empty fields left out', () => {
    expect(expenseReportBody('adv', '2026-12-10', [receipt()])).toEqual({
      advanceId: 'adv',
      reportDate: '2026-12-10',
      lines: [
        {
          description: 'Almuerzo',
          documentRef: 'REC-1',
          documentDate: '2026-12-01',
          accountId: 'acc',
          branchId: 'br',
          businessLineId: 'bl',
          amount: 12_500
        }
      ]
    });
    expect(expenseReportBody('adv', '2026-12-10', []).lines).toEqual([]);
  });

  it('dates a report from the advance, or from 2026-01-01', () => {
    expect(reportMinDate({ advanceDate: '2026-12-01' })).toBe('2026-12-01');
    expect(reportMinDate({ advanceDate: '2025-12-31' })).toBe('2026-01-01');
  });
});

describe('expenseReportActionsOf (UC-PAY-044..046)', () => {
  const report = (status: 'PENDIENTE_APROBACION' | 'CONTABILIZADO' | 'RECHAZADO') => ({ status, submittedBy: { id: 'u1', name: 'Ana' } });

  it('offers the decision on a pending report, barred for its submitter', () => {
    expect(expenseReportActionsOf(report('PENDIENTE_APROBACION'), 'u2', all)).toMatchObject({
      approve: { show: true, barred: false },
      reject: { show: true, barred: false },
      void: { show: false }
    });
    expect(expenseReportActionsOf(report('PENDIENTE_APROBACION'), 'u1', all).reject).toEqual({ show: true, barred: true });
    expect(expenseReportActionsOf(report('PENDIENTE_APROBACION'), 'u2', only('expense_report.void')).approve).toEqual({ show: false });
  });

  it('offers the void on a posted report, barred for its submitter', () => {
    expect(expenseReportActionsOf(report('CONTABILIZADO'), 'u2', all).void).toEqual({ show: true, barred: false });
    expect(expenseReportActionsOf(report('CONTABILIZADO'), 'u1', all).void).toEqual({ show: true, barred: true });
    expect(expenseReportActionsOf(report('RECHAZADO'), 'u2', all).void).toEqual({ show: false });
  });
});

describe('employee advance (UC-PAY-047, UC-PAY-060, UC-PAY-043)', () => {
  it('offers the payment while it waits and the report once paid with no live report', () => {
    expect(employeeAdvanceActionsOf({ status: 'PENDIENTE_PAGO' }, 0, all)).toEqual({ pay: true, report: false });
    expect(employeeAdvanceActionsOf({ status: 'PAGADO' }, 0, all)).toEqual({ pay: false, report: true });
    expect(employeeAdvanceActionsOf({ status: 'PAGADO' }, 1, all).report).toBe(false);
    expect(employeeAdvanceActionsOf({ status: 'PAGADO' }, 0, only('payment.prepare')).report).toBe(false);
    expect(employeeAdvanceActionsOf({ status: 'LIQUIDADO' }, 0, all)).toEqual({ pay: false, report: false });
  });

  it('counts the reports that still stand', () => {
    expect(liveReportsOf([{ status: 'RECHAZADO' }, { status: 'ANULADO' }, { status: 'PENDIENTE_APROBACION' }, { status: 'CONTABILIZADO' }])).toBe(2);
  });

  it('builds the advance body with the purpose on one line', () => {
    expect(
      employeeAdvanceBody({ employeeId: 'e', branchId: 'b', advanceDate: '2026-12-10', amount: 50_000, purpose: ' Viáticos\n a Escuintla ' })
    ).toEqual({ employeeId: 'e', branchId: 'b', advanceDate: '2026-12-10', amount: 50_000, purpose: 'Viáticos a Escuintla' });
  });
});

describe('employee payment (UC-PAY-060..064)', () => {
  it('leaves an empty reference and notes out', () => {
    expect(
      employeePaymentBody({
        employeeId: 'e',
        advanceId: 'a',
        bankAccountId: 'bk',
        method: 'ACH',
        reference: ' ',
        paymentDate: '2026-12-10',
        notes: ''
      })
    ).toEqual({ employeeId: 'e', advanceIds: ['a'], bankAccountId: 'bk', method: 'ACH', paymentDate: '2026-12-10' });
    expect(
      employeePaymentBody({ employeeId: 'e', advanceId: 'a', bankAccountId: 'bk', method: 'CHEQUE', reference: ' 123 ', paymentDate: '2026-12-10', notes: ' n ' })
    ).toMatchObject({ reference: '123', notes: 'n' });
  });

  it('offers the decision on a pending payment and the void on a posted one by permission', () => {
    expect(employeePaymentActionsOf({ status: 'PENDIENTE_APROBACION' }, all)).toMatchObject({ approve: { show: true }, reject: { show: true }, void: { show: false } });
    expect(employeePaymentActionsOf({ status: 'CONTABILIZADO' }, all)).toMatchObject({ approve: { show: false }, void: { show: true } });
    expect(employeePaymentActionsOf({ status: 'CONTABILIZADO' }, only('payment.read'))).toMatchObject({ void: { show: false } });
  });
});
