import type { SatPaymentResponse } from '@bba/api';
import {
  certificateOffered,
  chosenMonth,
  defaultTaxMonth,
  isrListQuery,
  minimumSatDate,
  monthFilterOf,
  monthOf,
  monthPayable,
  monthText,
  referenceTextFault,
  satActionsOf,
  satBody,
  satListQuery,
  satStatusFilterOf,
  satTaxBody
} from './isr-rules';

const ID = '00000000-0000-7000-8000-000000000001';
const ME = '00000000-0000-7000-8000-0000000000e1';
const OTHER = '00000000-0000-7000-8000-0000000000e2';

const can =
  (...codes: string[]) =>
  (code: string) =>
    codes.includes(code);

const payment = (status: SatPaymentResponse['status'], submittedBy: string | null = ME) =>
  ({ status, round: { submittedBy }, preparedBy: { id: ME } }) as unknown as SatPaymentResponse;

describe('months', () => {
  it('reads a YYYY-MM and writes MM/YYYY', () => {
    expect(monthFilterOf('2026-12')).toBe('2026-12');
    expect(monthFilterOf('2026-13')).toBeNull();
    expect(monthFilterOf('12/2026')).toBeNull();
    expect(monthFilterOf(undefined)).toBeNull();
    expect(monthOf('2026-12-01')).toBe('2026-12');
    expect(monthText('2026-12')).toBe('12/2026');
  });

  it('opens the preparation on the month asked for, else on the oldest with withholdings', () => {
    const months = [{ month: '2026-12-01' }, { month: '2026-10-01' }];
    expect(chosenMonth('2026-12', months)).toBe('2026-12');
    expect(chosenMonth('2026-11', months)).toBe('2026-10');
    expect(chosenMonth(null, months)).toBe('2026-10');
    expect(chosenMonth('2026-12', [])).toBeNull();
  });
});

describe('isrListQuery', () => {
  it('leaves out what the URL holds malformed and defaults the sort and the page', () => {
    expect(isrListQuery({ mes: 'x', proveedor: 'y', estado: 'NADA', orden: 'zzz', pagina: '0' }, 50)).toEqual({
      sort: '-withholdingDate',
      page: 1,
      size: 50
    });
  });

  it('carries the statuses in order, the month, the supplier, the overdue ones and the search', () => {
    expect(
      isrListQuery(
        { estado: 'PAGADA_SAT,PENDIENTE_SAT', mes: '2026-12', proveedor: ID, vencidas: '1', q: ' ISR-1 ', orden: 'dueDate', pagina: '2' },
        50
      )
    ).toEqual({
      status: ['PENDIENTE_SAT', 'PAGADA_SAT'],
      month: '2026-12',
      supplierId: ID,
      overdue: true,
      q: 'ISR-1',
      sort: 'dueDate',
      page: 2,
      size: 50
    });
  });
});

describe('satStatusFilterOf and satListQuery', () => {
  it('lands an approver on "Por aprobar", unless they arrived for a month or a search', () => {
    expect(satStatusFilterOf({}, true)).toEqual(['PENDIENTE_APROBACION']);
    expect(satStatusFilterOf({}, false)).toEqual([]);
    expect(satStatusFilterOf({ mes: '2026-12' }, true)).toEqual([]);
    expect(satStatusFilterOf({ q: 'PSA' }, true)).toEqual([]);
    expect(satStatusFilterOf({ estado: 'todos' }, true)).toEqual([]);
  });

  it('drops an end date before the start and keeps the rest', () => {
    expect(satListQuery({ desde: '2026-12-10', hasta: '2026-12-01', mes: '2026-12', cuenta: ID }, false, 50)).toEqual({
      month: '2026-12',
      bankAccountId: ID,
      from: '2026-12-10',
      sort: '-paymentDate',
      page: 1,
      size: 50
    });
  });
});

describe('satBody', () => {
  it('writes BancaSAT as the method, trims, and leaves out an empty reference and notes', () => {
    const draft = { month: '2026-12', bankAccountId: ID, paymentDate: '2026-12-31', total: 50_000, count: 2, reference: ' ', notes: '' };
    expect(satBody(draft)).toEqual({
      month: '2026-12',
      bankAccountId: ID,
      paymentDate: '2026-12-31',
      total: 50_000,
      count: 2,
      method: 'BANCASAT'
    });
    expect(satBody({ ...draft, reference: ' BS-7001 ', notes: ' nota ' })).toMatchObject({ reference: 'BS-7001', notes: 'nota' });
  });

  it('dates the payment no earlier than 2026-01-01 or the latest withholding', () => {
    expect(minimumSatDate([])).toBe('2026-01-01');
    expect(minimumSatDate(['2026-11-03', '2026-12-05', '2025-12-31'])).toBe('2026-12-05');
  });
});

describe('satTaxBody and defaultTaxMonth (slice 14h)', () => {
  const draft = {
    taxType: 'IVA',
    month: '2026-11',
    bankAccountId: ID,
    paymentDate: '2026-12-11',
    amount: 10_000,
    accountId: null,
    reference: '',
    notes: ' '
  };

  it("sends the kind IMPUESTO with the amount, and no account when the type's own is kept", () => {
    expect(satTaxBody(draft)).toEqual({
      kind: 'IMPUESTO',
      taxType: 'IVA',
      month: '2026-11',
      bankAccountId: ID,
      paymentDate: '2026-12-11',
      amount: 10_000,
      method: 'BANCASAT'
    });
    expect(satTaxBody({ ...draft, accountId: OTHER, reference: ' BS-1 ' })).toMatchObject({ accountId: OTHER, reference: 'BS-1' });
  });

  it("offers the month before the payment's, never before January 2026", () => {
    expect(defaultTaxMonth('2026-12-11')).toBe('2026-11');
    expect(defaultTaxMonth('2027-01-15')).toBe('2026-12');
    expect(defaultTaxMonth('2026-01-20')).toBe('2026-01');
  });
});

describe('what is offered', () => {
  it('offers the certificate on a row that is not annulled, to who updates withholdings', () => {
    expect(certificateOffered({ status: 'PENDIENTE_SAT' }, can('isr_withholding.update'))).toBe(true);
    expect(certificateOffered({ status: 'PAGADA_SAT' }, can('isr_withholding.update'))).toBe(true);
    expect(certificateOffered({ status: 'ANULADA' }, can('isr_withholding.update'))).toBe(false);
    expect(certificateOffered({ status: 'PENDIENTE_SAT' }, can('payment.read'))).toBe(false);
  });

  it('offers "Pagar a SAT" on a month with something pending, to who prepares payments', () => {
    expect(monthPayable({ count: 2, total: 100 }, can('payment.prepare'))).toBe(true);
    expect(monthPayable({ count: 0, total: 0 }, can('payment.prepare'))).toBe(false);
    expect(monthPayable({ count: 2, total: 100 }, can('payment.read'))).toBe(false);
  });

  it('disables the decision for the preparer and the void for who prepared it', () => {
    const approver = can('payment.approve', 'payment.void', 'payment_reference.update');
    expect(satActionsOf(payment('PENDIENTE_APROBACION'), ME, approver).approve).toEqual({ show: true, barred: 'PREPARER' });
    expect(satActionsOf(payment('PENDIENTE_APROBACION'), OTHER, approver).reject).toEqual({ show: true, barred: null });
    expect(satActionsOf(payment('PENDIENTE_APROBACION'), OTHER, approver).void).toEqual({ show: false });
    const posted = satActionsOf(payment('CONTABILIZADO'), ME, approver);
    expect(posted.void).toEqual({ show: true, barred: 'PREPARER' });
    expect(posted.approve).toEqual({ show: false });
    expect(posted.reference).toBe(true);
    expect(satActionsOf(payment('CONTABILIZADO'), OTHER, can('payment.void')).reference).toBe(false);
    expect(satActionsOf(payment('RECHAZADO'), OTHER, approver).reference).toBe(false);
  });
});

describe('referenceTextFault', () => {
  it('accepts letters, digits, dashes, slashes and spaces, and says nothing of an empty text', () => {
    expect(referenceTextFault('BS-7001/A 2')).toBeNull();
    expect(referenceTextFault('  ')).toBeNull();
    expect(referenceTextFault('BS_7001')).toBe('format');
  });
});
