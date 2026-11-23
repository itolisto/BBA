import type { AccountResponse, OpenOrderView } from '@bba/api';
import {
  type InvoiceDraftHeader,
  asOfFilterOf,
  authorizationValid,
  draftInvoiceTotals,
  invoiceBody,
  invoiceListQuery,
  lineAccountOptions,
  orderLines,
  payablesQuery,
  previewEntry,
  splitAmount,
  vatCreditAllowed,
  vatRateOn
} from './invoice-rules';

const ID = '00000000-0000-7000-8000-000000000001';
const SUPPLIER = '00000000-0000-7000-8000-00000000000a';

describe('vatRateOn (BR-TAX-001)', () => {
  it('is 12 % from 2026-01-01 and unknown before', () => {
    expect(vatRateOn('2026-01-01')).toBe(1200);
    expect(vatRateOn('2026-11-23')).toBe(1200);
    expect(vatRateOn('2025-12-31')).toBeNull();
  });
});

describe('splitAmount (BR-PAY-008)', () => {
  it('rounds the base half up, as TC-PAY-003-04', () => {
    expect(splitAmount(100, true, 1200)).toEqual({ base: 89, vat: 11 });
    expect(splitAmount(1, true, 1200)).toEqual({ base: 1, vat: 0 });
    expect(splitAmount(99_999, true, 1200)).toEqual({ base: 89_285, vat: 10_714 });
  });

  it('keeps the whole amount as the base without credit', () => {
    expect(splitAmount(99_999, false, 1200)).toEqual({ base: 99_999, vat: 0 });
  });

  it('splits the sample invoice (UC-PAY-003)', () => {
    expect(splitAmount(537_600, true, 1200)).toEqual({ base: 480_000, vat: 57_600 });
    expect(splitAmount(112_000, true, 1200)).toEqual({ base: 100_000, vat: 12_000 });
  });

  it('holds the largest amount exactly', () => {
    expect(splitAmount(1_000_000_000_000, true, 1200).base).toBe(892_857_142_857);
  });
});

describe('draftInvoiceTotals', () => {
  it('sums the lines it can read', () => {
    const totals = draftInvoiceTotals(
      [
        { quantity: '12', unitPrice: 44_800 },
        { quantity: '1', unitPrice: 112_000 },
        { quantity: '', unitPrice: 100 }
      ],
      true,
      1200
    );
    expect(totals.lines[2]).toBeNull();
    expect(totals).toMatchObject({ base: 580_000, vat: 69_600, total: 649_600 });
  });
});

describe('invoiceListQuery (UC-PAY-001)', () => {
  it('reads the URL and drops what the API would refuse', () => {
    expect(
      invoiceListQuery(
        { estado: 'ANULADA,PAGADA', proveedor: SUPPLIER, oc: 'abc', saldo: 'si', desde: '2026-11-30', hasta: '2026-11-01', q: ' 000123 ' },
        50
      )
    ).toEqual({
      status: ['ANULADA'],
      supplierId: SUPPLIER,
      open: true,
      from: '2026-11-30',
      q: '000123',
      sort: '-invoiceDate',
      page: 1,
      size: 50
    });
    expect(invoiceListQuery({ saldo: 'no', orden: 'dueDate', pagina: '3' }, 50)).toEqual({
      open: false,
      sort: 'dueDate',
      page: 3,
      size: 50
    });
    expect(invoiceListQuery({ orden: 'supplier' }, 50).sort).toBe('-invoiceDate');
  });
});

const header: InvoiceDraftHeader = {
  supplierId: SUPPLIER,
  dteSeries: ' A1B2 ',
  dteNumber: '123',
  dteAuthorization: '',
  invoiceDate: '2026-11-23',
  branchId: ID,
  costCenterId: null,
  businessLineId: null,
  projectId: null,
  purchaseOrderId: null,
  vatCredit: true,
  notes: ' '
};

describe('invoiceBody (UC-PAY-003)', () => {
  it('sends a direct invoice without order lines, each kind with its own fields', () => {
    const body = invoiceBody(header, [
      { kind: 'INVENTARIO', orderLineNo: 1, productId: ID, description: 'x', accountId: ID, quantity: '12', unitPrice: 44_800 },
      { kind: 'GASTO', orderLineNo: null, productId: ID, description: ' Fumigación ', accountId: ID, quantity: '1', unitPrice: 112_000 }
    ]);
    expect(body).toEqual({
      supplierId: SUPPLIER,
      dteSeries: 'A1B2',
      dteNumber: '123',
      invoiceDate: '2026-11-23',
      branchId: ID,
      vatCredit: true,
      lines: [
        { kind: 'INVENTARIO', productId: ID, quantity: 12_000, unitPrice: 44_800 },
        { kind: 'GASTO', description: 'Fumigación', accountId: ID, quantity: 1_000, unitPrice: 112_000 }
      ]
    });
  });

  it("sends an order's lines with their order line", () => {
    const body = invoiceBody({ ...header, purchaseOrderId: ID, projectId: ID, dteAuthorization: ID }, [
      { kind: 'INVENTARIO', orderLineNo: 2, productId: ID, description: '', accountId: null, quantity: '6', unitPrice: 45_000 }
    ]);
    expect(body.purchaseOrderId).toBe(ID);
    expect(body.projectId).toBe(ID);
    expect(body.dteAuthorization).toBe(ID);
    expect(body.lines[0]).toEqual({ kind: 'INVENTARIO', orderLineNo: 2, productId: ID, quantity: 6_000, unitPrice: 45_000 });
  });
});

describe('authorizationValid', () => {
  it('takes an empty text or a UUID', () => {
    expect(authorizationValid(' ')).toBe(true);
    expect(authorizationValid(ID)).toBe(true);
    expect(authorizationValid('abc')).toBe(false);
  });
});

describe('orderLines (UC-PAY-003 A1)', () => {
  it("fills one line per pending order line with its pending quantity and the order's price", () => {
    const order = {
      lines: [
        { lineNo: 1, kind: 'INVENTARIO', product: { id: ID }, description: null, pendingQuantity: 6_000, unitPrice: 45_000 },
        { lineNo: 3, kind: 'GASTO', product: null, description: 'Fumigación', pendingQuantity: 1_500, unitPrice: 150_000 }
      ]
    } as unknown as OpenOrderView;
    expect(orderLines(order, SUPPLIER)).toEqual([
      { kind: 'INVENTARIO', orderLineNo: 1, productId: ID, description: '', accountId: null, quantity: '6', unitPrice: 45_000 },
      {
        kind: 'GASTO',
        orderLineNo: 3,
        productId: null,
        description: 'Fumigación',
        accountId: SUPPLIER,
        quantity: '1.5',
        unitPrice: 150_000
      }
    ]);
  });
});

const account = (id: string, fields: Partial<AccountResponse> = {}): AccountResponse =>
  ({ id, code: id, name: id, role: 'POSTING', status: 'ACTIVE', parentId: 'G-EXP', ...fields }) as AccountResponse;

describe('lineAccountOptions (BR-PAY-009)', () => {
  it('leaves out groups, inactive, role, subledger-group and bank accounts', () => {
    const options = lineAccountOptions(
      [
        account('GROUP', { role: 'GROUP' }),
        account('OLD', { status: 'INACTIVE' }),
        account('CASH'),
        account('SUPPLIERS', { parentId: 'G-SUP' }),
        account('BESIDE-SUPPLIERS', { parentId: 'G-SUP' }),
        account('BANK-LEDGER'),
        account('EXPENSE')
      ],
      new Set(['CASH', 'SUPPLIERS']),
      new Set(['SUPPLIERS']),
      new Set(['BANK-LEDGER'])
    );
    expect(options.map((option) => option.value)).toEqual(['EXPENSE']);
  });
});

describe('previewEntry (BR-PAY-012)', () => {
  const inventory = { id: 'I', code: '113010201', name: 'Inventario' };
  const vat = { id: 'V', code: '112020101', name: 'IVA' };
  const payables = { id: 'P', code: '211010101', name: 'Proveedores' };
  const expense = { id: 'E', code: '611', name: 'Gasto' };

  it('debits each base, the IVA, and credits the total', () => {
    const figures = draftInvoiceTotals(
      [
        { quantity: '12', unitPrice: 44_800 },
        { quantity: '1', unitPrice: 112_000 }
      ],
      true,
      1200
    ).lines;
    const preview = previewEntry(
      [
        { kind: 'INVENTARIO', description: 'Agua', account: null },
        { kind: 'GASTO', description: 'Fumigación', account: expense }
      ],
      figures,
      { inventory, vat, payables }
    );
    expect(preview.map((line) => [line.account?.code ?? null, line.debit, line.credit])).toEqual([
      ['113010201', 480_000, 0],
      ['611', 100_000, 0],
      ['112020101', 69_600, 0],
      ['211010101', 0, 649_600]
    ]);
  });

  it('has no IVA line without credit and nothing without a readable line', () => {
    const figures = draftInvoiceTotals([{ quantity: '1', unitPrice: 1_000 }], false, 1200).lines;
    const preview = previewEntry([{ kind: 'GASTO', description: 'x', account: expense }], figures, { inventory, vat, payables });
    expect(preview).toHaveLength(2);
    expect(previewEntry([{ kind: 'GASTO', description: 'x', account: expense }], [null], { inventory, vat, payables })).toEqual([]);
  });
});

describe('vatCreditAllowed (BR-PAY-008)', () => {
  it('only for GENERAL_12', () => {
    expect(vatCreditAllowed({ vatRegime: 'GENERAL_12' })).toBe(true);
    expect(vatCreditAllowed({ vatRegime: 'PEQUENO' })).toBe(false);
    expect(vatCreditAllowed(null)).toBe(false);
  });
});

describe('payablesQuery (UC-PAY-005)', () => {
  it('takes a past or today date, a supplier and a known sort', () => {
    expect(asOfFilterOf('2026-11-24', '2026-11-23')).toBeNull();
    expect(payablesQuery({ fecha: '2026-10-31', proveedor: SUPPLIER, orden: 'name', pagina: '2' }, '2026-11-23', 50)).toEqual({
      asOf: '2026-10-31',
      supplierId: SUPPLIER,
      sort: 'name',
      page: 2,
      size: 50
    });
    expect(payablesQuery({ orden: 'nit' }, '2026-11-23', 50)).toEqual({ sort: '-total', page: 1, size: 50 });
  });
});
