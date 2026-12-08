import {
  AGING_COLORS,
  agingSeries,
  applicationPath,
  balancesAfterReturn,
  returnOffered,
  returnVoidBarred,
  applicationSummary,
  asOfFilterOf,
  daysOverdue,
  isBankForm,
  minimumReceiptDate,
  receiptBody,
  receiptListQuery,
  receivablesQuery,
  receivedInOf,
  referenceValid,
  linesOnAmountChange,
  nextSpreadMode,
  spreadOldestFirst
} from './receipt-rules';
import { collectable, collected, isPaid, saleListQuery } from './sale-rules';

const ID = '0193c1a0-2b00-7a10-8c01-000000000c02';

describe('spreadOldestFirst (UC-SAL-009 step 1, BR-SAL-017)', () => {
  it('fills the oldest due date first, each up to its balance, the second in part (TC-SAL-009-01)', () => {
    const sales = [
      { id: 'a', balance: 1_100_000, collectable: true },
      { id: 'b', balance: 550_000, collectable: true }
    ];
    expect(spreadOldestFirst(1_400_000, sales)).toEqual([1_100_000, 300_000]);
    expect(spreadOldestFirst(500_000, sales)).toEqual([500_000, null]);
    expect(spreadOldestFirst(1_650_000, sales)).toEqual([1_100_000, 550_000]);
  });

  it('leaves what does not fit unapplied and skips a sale that cannot be collected now', () => {
    const sales = [
      { id: 'pending', balance: 100_000, collectable: false },
      { id: 'a', balance: 100_000, collectable: true }
    ];
    expect(spreadOldestFirst(150_000, sales)).toEqual([null, 100_000]);
    expect(spreadOldestFirst(0, sales)).toEqual([null, null]);
  });
});

describe('linesOnAmountChange (UC-SAL-009 step 1, parity P1)', () => {
  const sales = [
    { id: 'a', balance: 1_100_000, collectable: true },
    { id: 'b', balance: 550_000, collectable: true }
  ];

  it('spreads oldest first until a line is typed, then changes no line', () => {
    expect(nextSpreadMode('opened')).toBe('oldest');
    expect(linesOnAmountChange('oldest', 1_400_000, sales, null)).toEqual([1_100_000, 300_000]);
    expect(nextSpreadMode('lineTyped')).toBe('hand');
    expect(linesOnAmountChange('hand', 1_400_000, sales, null)).toBeNull();
    // "Aplicar a las más antiguas" and a new customer go back to the spread.
    expect(nextSpreadMode('applyOldest')).toBe('oldest');
    expect(nextSpreadMode('customerChanged')).toBe('oldest');
  });

  it('keeps a correction of the amount on the sale of &venta=, up to its balance', () => {
    expect(nextSpreadMode('saleChosen')).toBe('sale');
    expect(linesOnAmountChange('sale', 200_000, sales, 'b')).toEqual([null, 200_000]);
    expect(linesOnAmountChange('sale', 900_000, sales, 'b')).toEqual([null, 550_000]);
    expect(linesOnAmountChange('sale', null, sales, 'b')).toEqual([null, null]);
    expect(linesOnAmountChange('sale', 100_000, [{ id: 'b', balance: 550_000, collectable: false }], 'b')).toEqual([null]);
  });
});

describe('applicationSummary (UC-SAL-009 E5)', () => {
  it('says what is applied, what is not and how many sales take an amount', () => {
    expect(applicationSummary(1_400_000, [1_100_000, 300_000, null])).toEqual({ applied: 1_400_000, unapplied: 0, count: 2 });
    expect(applicationSummary(50_000, [40_000])).toEqual({ applied: 40_000, unapplied: 10_000, count: 1 });
    expect(applicationSummary(30_000, [40_000])).toEqual({ applied: 40_000, unapplied: -10_000, count: 1 });
    expect(applicationSummary(null, [])).toEqual({ applied: 0, unapplied: 0, count: 0 });
  });
});

describe('receiptBody (UC-SAL-009)', () => {
  const header = {
    customerId: ID,
    receiptDate: '2026-11-25',
    form: 'TRANSFERENCIA' as const,
    bankAccountId: 'bank',
    reference: '  TRF-551203 ',
    amount: 1_400_000,
    notes: ' '
  };

  it('sends the sales with an amount in order, the reference trimmed, no empty notes, and maps each back to its row', () => {
    const { body, rows } = receiptBody(header, [
      { saleId: 's1', amount: 1_100_000 },
      { saleId: 's2', amount: null },
      { saleId: 's3', amount: 300_000 }
    ]);
    expect(body).toEqual({
      customerId: ID,
      receiptDate: '2026-11-25',
      form: 'TRANSFERENCIA',
      bankAccountId: 'bank',
      reference: 'TRF-551203',
      amount: 1_400_000,
      applications: [
        { saleId: 's1', amount: 1_100_000 },
        { saleId: 's3', amount: 300_000 }
      ]
    });
    expect(rows).toEqual([0, 2]);
  });

  it('never sends a bank account on cash, and leaves an empty cash reference out', () => {
    const { body } = receiptBody({ ...header, form: 'EFECTIVO', reference: '', notes: 'Pagó en ventanilla' }, [
      { saleId: 's1', amount: 10 }
    ]);
    expect(body).toEqual({
      customerId: ID,
      receiptDate: '2026-11-25',
      form: 'EFECTIVO',
      amount: 1_400_000,
      notes: 'Pagó en ventanilla',
      applications: [{ saleId: 's1', amount: 10 }]
    });
  });

  it('7d: sends the branch of a cash receipt, never on a bank form (UC-SAL-009 E12)', () => {
    const cash = receiptBody({ ...header, form: 'EFECTIVO', reference: '', branchId: 'b1' }, [{ saleId: 's1', amount: 10 }]).body;
    expect(cash.branchId).toBe('b1');
    expect(receiptBody({ ...header, branchId: 'b1' }, [{ saleId: 's1', amount: 10 }]).body.branchId).toBeUndefined();
  });
});

describe('receipt helpers', () => {
  it('knows the bank forms and the reference characters', () => {
    expect(['EFECTIVO', 'TRANSFERENCIA', 'DEPOSITO', 'CHEQUE'].map(isBankForm)).toEqual([false, true, true, true]);
    expect(referenceValid('TRF-551203 / 2')).toBe(true);
    expect(referenceValid('')).toBe(true);
    expect(referenceValid('TRF#1')).toBe(false);
  });

  it('names where the money went, also when the API withholds the bank account (2026-11-25)', () => {
    expect(receivedInOf({ form: 'EFECTIVO', bankAccount: null })).toEqual({ kind: 'CASH', name: null });
    expect(
      receivedInOf({ form: 'CHEQUE', bankAccount: { id: 'b', name: 'BI Monetaria', bankName: 'BI', accountNumber: '1', active: true } })
    ).toEqual({
      kind: 'BANK',
      name: 'BI Monetaria'
    });
    expect(receivedInOf({ form: 'TRANSFERENCIA' })).toEqual({ kind: 'BANK', name: null });
  });

  it('dates a receipt no earlier than its latest sale (E3) and counts the days overdue', () => {
    expect(minimumReceiptDate([])).toBe('2026-01-01');
    expect(minimumReceiptDate(['2026-10-20', '2026-11-10'])).toBe('2026-11-10');
    expect(daysOverdue('2026-11-19', '2026-11-25')).toBe(6);
    expect(daysOverdue('2026-12-10', '2026-11-25')).toBe(0);
    expect(daysOverdue('2026-11-25', '2026-11-25')).toBe(0);
    expect(daysOverdue('2026-02-25', '2026-03-01')).toBe(4);
  });

  it('reads the API field path of an application', () => {
    expect(applicationPath('applications[1].amount')).toEqual({ line: 1, field: 'amount' });
    expect(applicationPath('applications')).toEqual({ line: null, field: 'applications' });
    expect(applicationPath('bankAccountId')).toEqual({ line: null, field: 'bankAccountId' });
  });
});

describe('receiptListQuery (UC-SAL-007)', () => {
  it('keeps the valid filters and drops the malformed ones', () => {
    expect(receiptListQuery({}, 50)).toEqual({ sort: '-receiptDate', page: 1, size: 50 });
    expect(
      receiptListQuery(
        {
          cliente: ID,
          estado: 'ANULADO',
          forma: 'CHEQUE',
          cuenta: 'abc',
          desde: '2026-11-30',
          hasta: '2026-11-01',
          q: ' trf ',
          orden: 'amount',
          pagina: '2'
        },
        50
      )
    ).toEqual({ customerId: ID, status: ['ANULADO'], form: ['CHEQUE'], from: '2026-11-30', q: 'trf', sort: 'amount', page: 2, size: 50 });
    expect(receiptListQuery({ estado: 'APLICADO', forma: 'TARJETA', orden: 'customer' }, 50)).toEqual({
      sort: '-receiptDate',
      page: 1,
      size: 50
    });
  });
});

describe('receivablesQuery (UC-SAL-006)', () => {
  it('sends a past date only, and the customer', () => {
    expect(asOfFilterOf('2026-11-24', '2026-11-25')).toBe('2026-11-24');
    expect(asOfFilterOf('2026-11-26', '2026-11-25')).toBeNull();
    expect(asOfFilterOf('2025-12-31', '2026-11-25')).toBeNull();
    expect(receivablesQuery({ fecha: '2026-11-20', cliente: ID, orden: 'name', pagina: '3' }, '2026-11-25', 50)).toEqual({
      asOf: '2026-11-20',
      customerId: ID,
      sort: 'name',
      page: 3,
      size: 50
    });
    expect(receivablesQuery({ orden: 'nit' }, '2026-11-25', 50)).toEqual({ sort: '-total', page: 1, size: 50 });
  });
});

describe('the sale and its receipts (7b-2, UC-SAL-001, UC-SAL-002, UC-SAL-004 E6)', () => {
  const sale = { status: 'EMITIDA' as const, felStatus: 'CERTIFICADO' as const, condition: 'CREDITO' as const, total: 649_600 };

  it('reads "Pagada", collectable and collected from the balance', () => {
    expect(isPaid({ ...sale, balance: 0 })).toBe(true);
    expect(isPaid({ ...sale, balance: 1 })).toBe(false);
    expect(isPaid({ ...sale, condition: 'CONTADO', balance: 0 })).toBe(false);
    expect(isPaid({ ...sale, status: 'ANULADA', balance: 0 })).toBe(false);
    expect(collectable({ ...sale, balance: 349_600 })).toBe(true);
    expect(collectable({ ...sale, balance: 0 })).toBe(false);
    expect(collectable({ ...sale, felStatus: 'PENDIENTE', balance: 649_600 })).toBe(false);
    expect(collected({ ...sale, balance: 349_600 })).toBe(true);
    expect(collected({ ...sale, balance: 649_600 })).toBe(false);
  });

  it('sends "Con saldo" to the sales list', () => {
    expect(saleListQuery({ cliente: ID, saldo: 'si' }, 50)).toEqual({ customerId: ID, open: true, sort: '-saleDate', page: 1, size: 50 });
    expect(saleListQuery({ saldo: 'no' }, 50)).toEqual({ open: false, sort: '-saleDate', page: 1, size: 50 });
    expect(saleListQuery({ saldo: 'x' }, 50)).toEqual({ sort: '-saleDate', page: 1, size: 50 });
  });
});

describe("a cheque's return and its void (UC-SAL-011, UC-SAL-012)", () => {
  const applications = [
    { lineNo: 1, amount: 1_100_000, sale: { number: 'VTA-1', dueDate: '2026-11-19', balance: 0 } },
    { lineNo: 2, amount: 300_000, sale: { number: 'VTA-7', dueDate: '2026-12-10', balance: 250_000 } }
  ];

  it('raises each balance by its application once returned, and lowers it once the return is voided', () => {
    expect(balancesAfterReturn(applications, 'record').map((row) => row.after)).toEqual([1_100_000, 550_000]);
    expect(balancesAfterReturn(applications, 'void').map((row) => row.after)).toEqual([-1_100_000, -50_000]);
  });

  it('offers the return on a posted cheque receipt only, and bars its void to its author', () => {
    expect(returnOffered({ status: 'CONTABILIZADO', form: 'CHEQUE' }, true)).toBe(true);
    expect(returnOffered({ status: 'CONTABILIZADO', form: 'TRANSFERENCIA' }, true)).toBe(false);
    expect(returnOffered({ status: 'DEVUELTO', form: 'CHEQUE' }, true)).toBe(false);
    expect(returnOffered({ status: 'CONTABILIZADO', form: 'CHEQUE' }, false)).toBe(false);
    const receipt = { return: { recordedBy: { id: 'u1' } } } as never;
    expect(returnVoidBarred(receipt, 'u1')).toBe(true);
    expect(returnVoidBarred(receipt, 'u2')).toBe(false);
    expect(returnVoidBarred({ return: null } as never, 'u1')).toBe(false);
  });
});

describe('agingSeries (UC-SAL-006, the chart "Antigüedad")', () => {
  it('draws the six buckets of the totals in order, one ordinal step each (the two past 90 days share the last)', () => {
    const [series, ...others] = agingSeries(
      {
        total: 1060000,
        saleCount: 4,
        current: 500000,
        due1To30: 0,
        due31To60: 250000,
        due61To90: 10000,
        due91To120: 100000,
        dueOver120: 200000
      },
      'Saldo'
    );
    expect(others).toEqual([]);
    expect(series.label).toBe('Saldo');
    expect(series.kind).toBe('column');
    expect(series.values).toEqual([500000, 0, 250000, 10000, 100000, 200000]);
    expect(series.color).toEqual(['chart-seq-1', 'chart-seq-2', 'chart-seq-3', 'chart-seq-4', 'chart-seq-5', 'chart-seq-5']);
    expect(series.color).toBe(AGING_COLORS);
  });
});
