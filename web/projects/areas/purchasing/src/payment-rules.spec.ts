import type { BankAccountResponse, DteRowResponse, SupplierPaymentResponse } from '@bba/api';
import {
  PAYMENT_METHODS,
  adjustmentComplete,
  adjustmentsNet,
  bankAmountOf,
  destinationBankFault,
  parsePrefixes,
  prefixesText,
  availableOf,
  defaultBankAccount,
  defaultMethod,
  draftIsrTotal,
  draftNetTotal,
  draftPaymentTotal,
  dteExclusion,
  dtePrefill,
  invoiceVoidable,
  isPaid,
  isrAdjusted,
  isrSubject,
  isrSuggestionOf,
  methodAllowed,
  minimumPaymentDate,
  paymentActionsOf,
  paymentBody,
  paymentListQuery,
  paymentStatusFilterOf,
  paymentTimeline,
  payingAccounts,
  referenceFault,
  referenceRequired
} from './payment-rules';

const ID = '00000000-0000-7000-8000-000000000001';
const BANK = '00000000-0000-7000-8000-0000000000b1';
const LEDGER = '00000000-0000-7000-8000-0000000000c1';
const ME = '00000000-0000-7000-8000-0000000000e1';
const OTHER = '00000000-0000-7000-8000-0000000000e2';

const bank = (id: string, ledger: string, active = true, currency = 'GTQ') =>
  ({ id, active, currency, ledgerAccount: { id: ledger, code: '111020101', name: 'Banco' } }) as unknown as BankAccountResponse;

describe('paymentStatusFilterOf', () => {
  it('lands an approver on "Por aprobar", and nobody else', () => {
    expect(paymentStatusFilterOf({}, true)).toEqual(['PENDIENTE_APROBACION']);
    expect(paymentStatusFilterOf({}, false)).toEqual([]);
  });

  it('shows every status to an approver who arrived for a supplier, a bank account or a search', () => {
    expect(paymentStatusFilterOf({ proveedor: ID }, true)).toEqual([]);
    expect(paymentStatusFilterOf({ cuenta: ID }, true)).toEqual([]);
    expect(paymentStatusFilterOf({ q: 'TRF' }, true)).toEqual([]);
  });

  it('reads the chips, and "todos" as every status on purpose', () => {
    expect(paymentStatusFilterOf({ estado: 'ANULADO,CONTABILIZADO,APLICADO' }, true)).toEqual(['CONTABILIZADO', 'ANULADO']);
    expect(paymentStatusFilterOf({ estado: 'todos' }, true)).toEqual([]);
  });
});

describe('paymentListQuery', () => {
  it('maps the URL to the API, leaving out what it would refuse', () => {
    expect(
      paymentListQuery(
        { estado: 'RECHAZADO', proveedor: ID, cuenta: 'abc', desde: '2026-11-10', hasta: '2026-11-01', q: '  trf ', orden: 'total' },
        false,
        50
      )
    ).toEqual({ status: ['RECHAZADO'], supplierId: ID, from: '2026-11-10', q: 'trf', sort: 'total', page: 1, size: 50 });
    expect(paymentListQuery({ orden: 'supplier', pagina: '3' }, false, 10)).toEqual({ sort: '-paymentDate', page: 3, size: 10 });
  });
});

describe('the figures of an invoice', () => {
  it('says what is available, paid and voidable', () => {
    expect(availableOf({ balance: 100_000, pendingPayments: 60_000 })).toBe(40_000);
    expect(availableOf({ balance: 100_000, pendingPayments: 120_000 })).toBe(0);
    expect(isPaid({ status: 'CONTABILIZADA', balance: 0 })).toBe(true);
    expect(isPaid({ status: 'ANULADA', balance: 0 })).toBe(false);
    expect(invoiceVoidable({ status: 'CONTABILIZADA', balance: 100, payable: 100, pendingPayments: 0 })).toBe(true);
    // An advance paid part of it: the balance is of the payable part (slice 14c-1); one it paid whole leaves 0 of 0.
    expect(invoiceVoidable({ status: 'CONTABILIZADA', balance: 40, payable: 40, pendingPayments: 0 })).toBe(true);
    expect(invoiceVoidable({ status: 'CONTABILIZADA', balance: 0, payable: 0, pendingPayments: 0 })).toBe(true);
    expect(invoiceVoidable({ status: 'CONTABILIZADA', balance: 60, payable: 100, pendingPayments: 0 })).toBe(false);
    expect(invoiceVoidable({ status: 'CONTABILIZADA', balance: 100, payable: 100, pendingPayments: 1 })).toBe(false);
  });
});

describe('the defaults of the prepare page', () => {
  it('allows an electronic method only with verified bank details', () => {
    expect(methodAllowed('TRANSFERENCIA', false)).toBe(false);
    expect(methodAllowed('CHEQUE', false)).toBe(true);
    expect(defaultMethod({ paymentMethod: 'ACH', bankVerified: true })).toBe('ACH');
    expect(defaultMethod({ paymentMethod: 'ACH', bankVerified: false })).toBe('CHEQUE');
    expect(defaultMethod({ paymentMethod: 'TRANSFERENCIA', bankVerified: true })).toBe('ELECTRONICO');
    expect(defaultMethod({ paymentMethod: 'TRANSFERENCIA', bankVerified: false })).toBe('CHEQUE');
  });

  it("offers active GTQ bank accounts and proposes the one on the supplier's payment ledger account, or the bank role's", () => {
    const accounts = [bank(BANK, LEDGER), bank(ID, ID, false), bank(OTHER, OTHER, true, 'USD')];
    expect(payingAccounts(accounts).map((account) => account.id)).toEqual([BANK]);
    expect(defaultBankAccount({ paymentAccount: { id: LEDGER } as never }, null, payingAccounts(accounts))).toBe(BANK);
    expect(defaultBankAccount({ paymentAccount: null }, LEDGER, payingAccounts(accounts))).toBe(BANK);
    expect(defaultBankAccount({ paymentAccount: null }, null, accounts)).toBeNull();
    expect(defaultBankAccount({ paymentAccount: { id: ID } as never }, LEDGER, payingAccounts(accounts))).toBeNull();
  });

  it('keeps the date on or after the latest invoice', () => {
    expect(minimumPaymentDate([])).toBe('2026-01-01');
    expect(minimumPaymentDate(['2026-11-02', '2026-11-10', '2025-12-31'])).toBe('2026-11-10');
  });
});

describe('paymentBody', () => {
  it('sends the invoices with an amount, and maps each sent line to its row', () => {
    const { body, rows } = paymentBody(
      { supplierId: ID, bankAccountId: BANK, method: 'CHEQUE', reference: ' 000123 ', paymentDate: '2026-11-23', notes: '  ' },
      [
        { invoiceId: 'a', amount: null },
        { invoiceId: 'b', amount: 649_600 },
        { invoiceId: 'c', amount: 0 },
        { invoiceId: 'd', amount: 200_000 }
      ]
    );
    expect(body).toEqual({
      supplierId: ID,
      bankAccountId: BANK,
      method: 'CHEQUE',
      reference: '000123',
      paymentDate: '2026-11-23',
      lines: [
        { invoiceId: 'b', amount: 649_600 },
        { invoiceId: 'd', amount: 200_000 }
      ]
    });
    expect(rows).toEqual([1, 3]);
    expect(
      draftPaymentTotal([
        { invoiceId: 'a', amount: null },
        { invoiceId: 'b', amount: 649_600 }
      ])
    ).toBe(649_600);
  });
});

const payment = (status: SupplierPaymentResponse['status'], round: Partial<SupplierPaymentResponse['round']> = {}) =>
  ({
    status,
    round: { number: 1, status: 'OPEN', stepCount: 1, submittedBy: OTHER, ...round },
    preparedBy: { id: OTHER, name: 'Tesorería Demo' },
    createdAt: '2026-11-23T15:00:00Z',
    decidedBy: null,
    decidedAt: null
  }) as unknown as SupplierPaymentResponse;

describe('paymentActionsOf', () => {
  const can = (held: string[]) => (permission: string) => held.includes(permission);

  it('offers approve and reject on a pending payment, barred for its preparer', () => {
    const actions = paymentActionsOf(payment('PENDIENTE_APROBACION'), ME, can(['payment.approve']));
    expect(actions.approve).toEqual({ show: true, barred: null });
    expect(actions.void).toEqual({ show: false });
    const own = paymentActionsOf(payment('PENDIENTE_APROBACION', { submittedBy: ME }), ME, can(['payment.approve']));
    expect(own.reject).toEqual({ show: true, barred: 'PREPARER' });
    expect(paymentActionsOf(payment('PENDIENTE_APROBACION'), ME, can([])).approve).toEqual({ show: false });
  });

  it('offers the void on a posted payment only, barred for its preparer (BR-APR-007)', () => {
    expect(paymentActionsOf(payment('CONTABILIZADO', { status: 'APPROVED' }), ME, can(['payment.void'])).void).toEqual({
      show: true,
      barred: null
    });
    const own = { ...payment('CONTABILIZADO', { status: 'APPROVED' }), preparedBy: { id: ME, name: 'Yo' } } as SupplierPaymentResponse;
    expect(paymentActionsOf(own, ME, can(['payment.void'])).void).toEqual({ show: true, barred: 'PREPARER' });
    expect(paymentActionsOf(payment('ANULADO', { status: 'APPROVED' }), ME, can(['payment.void', 'payment.approve']))).toEqual({
      approve: { show: false },
      reject: { show: false },
      void: { show: false },
      reference: { show: false }
    });
  });

  it('offers the late reference on a posted ACH or electronic payment only (UC-PAY-025)', () => {
    const posted = (method: string) =>
      ({ ...payment('CONTABILIZADO', { status: 'APPROVED' }), method, preparedBy: { id: ME, name: 'Yo' } }) as SupplierPaymentResponse;
    for (const method of ['ACH', 'ELECTRONICO']) {
      expect(paymentActionsOf(posted(method), ME, can(['payment_reference.update'])).reference).toEqual({ show: true, barred: null });
    }
    for (const method of ['CHEQUE', 'TRANSFERENCIA']) {
      expect(paymentActionsOf(posted(method), ME, can(['payment_reference.update'])).reference).toEqual({ show: false });
    }
    expect(paymentActionsOf(posted('ACH'), ME, can([])).reference).toEqual({ show: false });
    const pending = { ...payment('PENDIENTE_APROBACION'), method: 'ACH' } as SupplierPaymentResponse;
    expect(paymentActionsOf(pending, ME, can(['payment_reference.update'])).reference).toEqual({ show: false });
  });
});

describe('referenceRequired', () => {
  it('lets an ACH or electronic payment wait for its reference (UC-PAY-008 A6)', () => {
    expect(referenceRequired('ACH')).toBe(false);
    expect(referenceRequired('ELECTRONICO')).toBe(false);
    expect(referenceRequired('CHEQUE')).toBe(true);
    expect(referenceRequired('TRANSFERENCIA')).toBe(true);
    expect(referenceRequired(null)).toBe(true);
  });
});

describe('paymentTimeline', () => {
  const texts = {
    prepared: 'Preparación',
    approval: 'Aprobación',
    by: (name: string | null | undefined, when: string | null | undefined) => `${name ?? '?'} · ${when ?? '?'}`,
    waiting: 'Espera'
  };

  it('shows the preparation, then the approval waiting, done or rejected with its reason', () => {
    expect(paymentTimeline(payment('PENDIENTE_APROBACION'), texts)).toEqual([
      { label: 'Preparación', state: 'done', detail: 'Tesorería Demo · 2026-11-23T15:00:00Z' },
      { label: 'Aprobación', state: 'current', detail: 'Espera' }
    ]);
    const rejected = paymentTimeline(payment('RECHAZADO', { status: 'REJECTED', rejectionReason: 'Otra cuenta' }), texts);
    expect(rejected[1]).toEqual({ label: 'Aprobación', state: 'rejected', detail: '? · ?', note: 'Otra cuenta' });
    expect(paymentTimeline(payment('ANULADO', { status: 'APPROVED' }), texts)[1].state).toBe('done');
  });
});

describe('referenceFault', () => {
  it('takes a cheque number of 1 to 20 digits only (BR-PAY-016, 2026-11-24)', () => {
    expect(referenceFault('CHEQUE', '000123')).toBeNull();
    expect(referenceFault('CHEQUE', ' 0 ')).toBeNull();
    expect(referenceFault('CHEQUE', '9'.repeat(20))).toBeNull();
    for (const bad of ['12A', '12 3', '123-4', '9'.repeat(21)]) expect(referenceFault('CHEQUE', bad)).toBe('cheque');
    expect(referenceFault('CHEQUE', '')).toBeNull();
  });

  it('keeps the reference format for the other methods', () => {
    expect(referenceFault('TRANSFERENCIA', 'TRF 000/12-A')).toBeNull();
    expect(referenceFault('TRANSFERENCIA', 'A#1')).toBe('format');
    expect(referenceFault(null, '12A')).toBeNull();
  });
});

describe('the ISR of a payment line (BR-PAY-026)', () => {
  const withIsr = (suggested: number) => ({ isr: { mode: 'AUTO', base: 1_000_000, suggested, withheld: 0 } }) as never;

  it('is a subject of withholding only when the suggestion is above 0', () => {
    expect(isrSuggestionOf(withIsr(50_000))).toBe(50_000);
    expect(isrSubject(withIsr(50_000))).toBe(true);
    expect(isrSubject(withIsr(0))).toBe(false);
    expect(isrSubject({ isr: null } as never)).toBe(false);
    expect(isrSuggestionOf({} as never)).toBe(0);
  });

  it('asks the reason when the amount withheld is not the suggestion', () => {
    expect(isrAdjusted(50_000, 50_000)).toBe(false);
    expect(isrAdjusted(40_000, 50_000)).toBe(true);
    expect(isrAdjusted(0, 50_000)).toBe(true);
    expect(isrAdjusted(null, 50_000)).toBe(false);
  });

  it('adds the ISR of the typed lines and leaves the net to the bank', () => {
    const lines = [
      { invoiceId: 'a', amount: 1_120_000, isrAmount: 50_000 },
      { invoiceId: 'b', amount: 100_000 },
      { invoiceId: 'c', amount: null, isrAmount: 30_000 }
    ];
    expect(draftIsrTotal(lines)).toBe(50_000);
    expect(draftPaymentTotal(lines)).toBe(1_220_000);
    expect(draftNetTotal(lines)).toBe(1_170_000);
  });

  it('sends the ISR amount and the reason of a line, a reason only when written', () => {
    const header = {
      supplierId: 's',
      bankAccountId: 'b',
      method: 'CHEQUE' as const,
      reference: '1',
      paymentDate: '2026-12-10',
      notes: ''
    };
    const { body } = paymentBody(header, [
      { invoiceId: 'a', amount: 1_120_000, isrAmount: 40_000, isrReason: ' Exención parcial ' },
      { invoiceId: 'b', amount: 1_120_000, isrAmount: 50_000, isrReason: '' },
      { invoiceId: 'c', amount: 100_000 }
    ]);
    expect(body.lines).toEqual([
      { invoiceId: 'a', amount: 1_120_000, isrAmount: 40_000, isrReason: 'Exención parcial' },
      { invoiceId: 'b', amount: 1_120_000, isrAmount: 50_000 },
      { invoiceId: 'c', amount: 100_000 }
    ]);
  });
});

describe('the DTEs offered on "Registrar factura y pagar" (UC-PAY-003 A6, slice 14b stage 2)', () => {
  const row = (fields: Partial<DteRowResponse> = {}) =>
    ({
      status: 'LISTA',
      issues: [],
      issueDate: '2026-12-01',
      dteType: 'FACT',
      series: 'A',
      number: '77',
      authorization: ID,
      total: 112_000,
      vat: 12_000,
      idp: null,
      ...fields
    }) as unknown as DteRowResponse;
  const goods = { usualPurchaseType: 'GASTO' as const };

  it('offers a ready DTE dated on or before the payment', () => {
    expect(dteExclusion(row(), goods, '2026-12-01')).toBeNull();
  });

  it('leaves to Compras a DTE with an order open for invoicing', () => {
    expect(dteExclusion(row({ status: 'CON_OC' }), goods, '2026-12-05')).toBe('ORDER');
    expect(dteExclusion(row({ issues: [{ code: 'OPEN_ORDERS', params: { count: 1 } }] }), goods, '2026-12-05')).toBe('ORDER');
  });

  it("leaves to Compras an asset supplier's DTE (c-54 a)", () => {
    expect(dteExclusion(row(), { usualPurchaseType: 'ACTIVO' }, '2026-12-05')).toBe('ASSET');
  });

  it('leaves out a DTE dated after the payment (UC-PAY-008 E2)', () => {
    expect(dteExclusion(row({ issueDate: '2026-12-06' }), goods, '2026-12-05')).toBe('DATE');
    expect(dteExclusion(row({ issueDate: '2026-12-06' }), goods, '')).toBeNull();
  });

  it('prefills the form from the picked DTE: one line of its total less its IDP', () => {
    const prefill = dtePrefill(row({ idp: 4_000, total: 116_000 }), ID);
    expect(prefill).toMatchObject({ supplierId: ID, dteType: 'FACT', dteSeries: 'A', dteNumber: '77', dteAuthorization: ID });
    expect(prefill.vatCredit).toBe(true);
    expect(prefill.line).toEqual({ description: 'FACT A-77', total: 112_000 });
    expect(prefill.idp).toBe(4_000);
  });

  it("gives no IVA credit on a small taxpayer's DTE or one SAT gives with no IVA", () => {
    expect(dtePrefill(row({ dteType: 'FPEQ' }), ID)).toMatchObject({ vatCredit: false, vatCreditOff: 'SMALL_TAXPAYER' });
    expect(dtePrefill(row({ vat: 0 }), ID)).toMatchObject({ vatCredit: false, vatCreditOff: 'FILE_VAT_ZERO' });
  });
});

describe('adjustment lines (BR-PAY-043)', () => {
  const debit = { accountId: ID, side: 'DEBITO' as const, description: 'Comisión bancaria', amount: 2_000 };
  const credit = { accountId: ID, side: 'CREDITO' as const, description: 'Descuento obtenido', amount: 500 };

  it('adds the debits and takes off the credits in the bank amount', () => {
    expect(adjustmentsNet([debit, credit])).toBe(1_500);
    expect(bankAmountOf(10_000, 300, [], [debit, credit])).toBe(11_200);
    expect(bankAmountOf(10_000, 300, [])).toBe(9_700);
  });

  it('counts a row only when it is complete', () => {
    expect(adjustmentComplete(debit)).toBe(true);
    expect(adjustmentComplete({ ...debit, accountId: null })).toBe(false);
    expect(adjustmentComplete({ ...debit, amount: null })).toBe(false);
    expect(adjustmentComplete({ ...debit, description: 'corto' + ' ' })).toBe(true);
    expect(adjustmentComplete({ ...debit, description: 'abc' })).toBe(false);
    expect(adjustmentsNet([{ ...debit, amount: null }])).toBe(0);
  });

  it('sends the complete rows after the lines and none when there is none', () => {
    const header = {
      supplierId: ID,
      bankAccountId: BANK,
      method: 'CHEQUE' as const,
      reference: '123',
      paymentDate: '2026-12-11',
      notes: ''
    };
    const line = { invoiceId: ID, amount: 10_000 };
    expect(paymentBody(header, [line], [], [debit, { ...credit, description: 'x' }]).body.adjustments).toEqual([
      { accountId: ID, side: 'DEBITO', description: 'Comisión bancaria', amount: 2_000 }
    ]);
    expect(paymentBody(header, [line]).body.adjustments).toBeUndefined();
  });
});

describe('the destination bank (BR-PAY-042)', () => {
  it('asks another bank for an ACH and the same one for an electronic payment', () => {
    expect(destinationBankFault('ACH', 'BI', 'BI')).toBe('SAME');
    expect(destinationBankFault('ACH', 'BI', 'BAC')).toBeNull();
    expect(destinationBankFault('ELECTRONICO', 'BI', 'BAC')).toBe('DIFFERENT');
    expect(destinationBankFault('ELECTRONICO', 'BI', 'BI')).toBeNull();
  });

  it('says UNKNOWN when either bank has no code, and has nothing to say for a cheque', () => {
    expect(destinationBankFault('ACH', null, 'BI')).toBe('UNKNOWN');
    expect(destinationBankFault('ELECTRONICO', 'BI', undefined)).toBe('UNKNOWN');
    expect(destinationBankFault('CHEQUE', null, null)).toBeNull();
  });

  it('no longer offers TRANSFERENCIA on a new payment', () => {
    expect(PAYMENT_METHODS).toEqual(['CHEQUE', 'ACH', 'ELECTRONICO']);
  });
});

describe('the payment settings prefixes (UC-PAY-039)', () => {
  it('reads digits separated by commas', () => {
    expect(parsePrefixes('111, 211,221')).toEqual(['111', '211', '221']);
    expect(parsePrefixes('')).toEqual([]);
    expect(prefixesText(['111', '211'])).toBe('111, 211');
  });

  it('refuses letters, repeats, 10 digits and more than 20', () => {
    expect(parsePrefixes('11a')).toBeNull();
    expect(parsePrefixes('111,111')).toBeNull();
    expect(parsePrefixes('1234567890')).toBeNull();
    expect(parsePrefixes(Array.from({ length: 21 }, (_, i) => String(i + 1)).join(','))).toBeNull();
  });
});
