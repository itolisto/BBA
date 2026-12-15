import type { AccountResponse, OpenOrderView } from '@bba/api';
import {
  type InvoiceDraftHeader,
  advanceApplied,
  advanceBar,
  authorizationValid,
  defaultDteType,
  draftInvoiceTotals,
  fromPending,
  invoiceBody,
  lineAccountOptions,
  noVatCredit,
  orderLines,
  previewEntry,
  splitAmount,
  supportTypeAllowed,
  vatCreditAllowed,
  vatRateOn
} from './invoice-draft';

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

const header: InvoiceDraftHeader = {
  supplierId: SUPPLIER,
  dteType: 'FCAM',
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
      dteType: 'FCAM',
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

  it('sends inBaseUnit only on an inventory line in units (BR-PUR-008)', () => {
    const body = invoiceBody(header, [
      {
        kind: 'INVENTARIO',
        orderLineNo: null,
        productId: ID,
        description: '',
        accountId: null,
        quantity: '5',
        unitPrice: 1_000,
        inBaseUnit: true
      },
      {
        kind: 'GASTO',
        orderLineNo: null,
        productId: null,
        description: 'x',
        accountId: ID,
        quantity: '1',
        unitPrice: 1_000,
        inBaseUnit: true
      }
    ]);
    expect(body.lines[0]).toEqual({ kind: 'INVENTARIO', productId: ID, quantity: 5_000, unitPrice: 1_000, inBaseUnit: true });
    expect(body.lines[1]).not.toHaveProperty('inBaseUnit');
  });
});

describe('a non-FEL document (BR-PAY-041, slice 14b stage 2)', () => {
  const line = {
    kind: 'GASTO' as const,
    orderLineNo: null,
    productId: null,
    description: 'Cerrajería',
    accountId: ID,
    quantity: '1',
    unitPrice: 35_000
  };

  it('sends its support and never an authorisation', () => {
    const body = invoiceBody({ ...header, dteType: 'NOFEL', dteAuthorization: ID, vatCredit: false, supportFileId: ID }, [line]);
    expect(body.dteType).toBe('NOFEL');
    expect(body.supportFileId).toBe(ID);
    expect(body).not.toHaveProperty('dteAuthorization');
    expect(body.vatCredit).toBe(false);
  });

  it('never sends a support on a DTE', () => {
    const body = invoiceBody({ ...header, supportFileId: ID }, [line]);
    expect(body).not.toHaveProperty('supportFileId');
  });

  it('sends the advance it applies, or that it is independent, never both (slice 14c-1, UC-PAY-003 E2)', () => {
    expect(invoiceBody({ ...header, advanceId: ID, independentOfAdvance: true }, [line])).toMatchObject({ advanceId: ID });
    expect(invoiceBody({ ...header, advanceId: ID, independentOfAdvance: true }, [line])).not.toHaveProperty('independentOfAdvance');
    expect(invoiceBody({ ...header, independentOfAdvance: true }, [line]).independentOfAdvance).toBe(true);
    const plain = invoiceBody(header, [line]);
    expect(plain).not.toHaveProperty('advanceId');
    expect(plain).not.toHaveProperty('independentOfAdvance');
  });

  it("gives no IVA credit, as a small taxpayer's invoice", () => {
    expect(noVatCredit('NOFEL')).toBe(true);
    expect(noVatCredit('FPEQ')).toBe(true);
    expect(noVatCredit('FACT')).toBe(false);
    expect(noVatCredit(null)).toBe(false);
  });

  it('takes a PDF or an image as its support', () => {
    expect(['application/pdf', 'image/jpeg', 'image/png', 'image/webp'].every(supportTypeAllowed)).toBe(true);
    expect(supportTypeAllowed('image/gif')).toBe(false);
    expect(supportTypeAllowed('')).toBe(false);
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
        {
          lineNo: 1,
          kind: 'INVENTARIO',
          product: { id: ID },
          description: null,
          presentation: 'UNIDAD',
          factor: 1,
          pendingQuantity: 6_000,
          unitPrice: 45_000
        },
        {
          lineNo: 3,
          kind: 'GASTO',
          product: null,
          description: 'Fumigación',
          presentation: 'UNIDAD',
          factor: 1,
          pendingQuantity: 1_500,
          unitPrice: 150_000
        }
      ]
    } as unknown as OpenOrderView;
    expect(orderLines(order, SUPPLIER)).toEqual([
      {
        kind: 'INVENTARIO',
        orderLineNo: 1,
        productId: ID,
        description: '',
        accountId: null,
        quantity: '6',
        unitPrice: 45_000,
        inBaseUnit: false
      },
      {
        kind: 'GASTO',
        orderLineNo: 3,
        productId: null,
        description: 'Fumigación',
        accountId: SUPPLIER,
        quantity: '1.5',
        unitPrice: 150_000,
        inBaseUnit: false
      }
    ]);
  });

  it("proposes the account the order's line names, else the supplier's (UC-PUR-010, B3)", () => {
    const line = (account: { id: string } | null) =>
      ({
        lines: [
          {
            lineNo: 1,
            kind: 'GASTO',
            product: null,
            account,
            description: 'Fumigación',
            presentation: 'UNIDAD',
            factor: 1,
            pendingQuantity: 1_000,
            unitPrice: 100
          }
        ]
      }) as unknown as OpenOrderView;
    expect(orderLines(line({ id: ID }), SUPPLIER)[0].accountId).toBe(ID);
    expect(orderLines(line(null), SUPPLIER)[0].accountId).toBe(SUPPLIER);
  });

  it('fills a boxed line in boxes when the pending is whole ones, else in units (BR-PUR-008)', () => {
    const line = (pending: number) =>
      ({
        lines: [
          {
            lineNo: 1,
            kind: 'INVENTARIO',
            product: { id: ID },
            description: null,
            presentation: 'CAJA',
            factor: 24,
            pendingQuantity: pending,
            unitPrice: 24_000
          }
        ]
      }) as unknown as OpenOrderView;
    const packs = new Map([[ID, { presentation: 'CAJA', factor: 24 }]]);
    expect(orderLines(line(48_000), null, packs)[0]).toMatchObject({ quantity: '2', unitPrice: 24_000, inBaseUnit: false });
    expect(orderLines(line(18_000), null, packs)[0]).toMatchObject({ quantity: '18', unitPrice: 1_000, inBaseUnit: true });
    // The card changed to a dozen since the order: 2 boxes are 4 dozens at half the box's price.
    const dozens = new Map([[ID, { presentation: 'DOCENA', factor: 12 }]]);
    expect(orderLines(line(48_000), null, dozens)[0]).toMatchObject({ quantity: '4', unitPrice: 12_000, inBaseUnit: false });
  });
});

describe('fromPending (BR-PUR-008)', () => {
  it('rounds a price per unit half up when a presentation does not divide it', () => {
    expect(fromPending(5_000, 1_000, 12, { presentation: 'DOCENA', factor: 12 })).toEqual({
      quantity: 5_000,
      unitPrice: 83,
      inBaseUnit: true
    });
    expect(fromPending(5_000, 1_002, 12, { presentation: 'DOCENA', factor: 12 })).toMatchObject({ unitPrice: 84 });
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

  it("puts an inventory line on its product's account when it is known (slice 12b)", () => {
    const figures = draftInvoiceTotals([{ quantity: '1', unitPrice: 1_120 }], true, 1200).lines;
    const own = { id: 'S', code: '113010101', name: 'Souvenirs' };
    const preview = previewEntry([{ kind: 'INVENTARIO', description: 'Gorra', account: own }], figures, { inventory, vat, payables });
    expect(preview[0].account?.code).toBe('113010101');
  });

  it('has no IVA line without credit and nothing without a readable line', () => {
    const figures = draftInvoiceTotals([{ quantity: '1', unitPrice: 1_000 }], false, 1200).lines;
    const preview = previewEntry([{ kind: 'GASTO', description: 'x', account: expense }], figures, { inventory, vat, payables });
    expect(preview).toHaveLength(2);
    expect(previewEntry([{ kind: 'GASTO', description: 'x', account: expense }], [null], { inventory, vat, payables })).toEqual([]);
  });

  it('takes an applied advance off the payables and credits its account (BR-PAY-032, slice 14c-1)', () => {
    const figures = draftInvoiceTotals([{ quantity: '1', unitPrice: 112_000 }], false, 1200).lines;
    const advances = { id: 'A', code: '112040105', name: 'Cuentas por liquidar' };
    const lines = [{ kind: 'GASTO' as const, description: 'x', account: expense }];
    const part = previewEntry(lines, figures, { inventory, vat, payables }, 0, { number: 'ANT-1', balance: 50_000, account: advances });
    expect(part.map((line) => [line.account?.code ?? null, line.debit, line.credit])).toEqual([
      ['611', 112_000, 0],
      ['211010101', 0, 62_000],
      ['112040105', 0, 50_000]
    ]);
    // An advance that pays the whole leaves no payables line.
    const whole = previewEntry(lines, figures, { inventory, vat, payables }, 0, { number: 'ANT-1', balance: 500_000, account: advances });
    expect(whole.map((line) => [line.account?.code ?? null, line.debit, line.credit])).toEqual([
      ['611', 112_000, 0],
      ['112040105', 0, 112_000]
    ]);
  });
});

describe('advances on an invoice (UC-PAY-003 E25, slice 14c-1)', () => {
  const advance = { branchId: 'B1', orderId: null, advanceDate: '2026-12-05' };
  const invoice = { branchId: 'B1', orderId: null, invoiceDate: '2026-12-10' };

  it('applies the lesser of the total and the balance', () => {
    expect(advanceApplied(112_000, 50_000)).toBe(50_000);
    expect(advanceApplied(112_000, 500_000)).toBe(112_000);
  });

  it("bars another branch, another order's advance and an earlier invoice", () => {
    expect(advanceBar(advance, invoice)).toBeNull();
    expect(advanceBar(advance, { ...invoice, branchId: 'B2' })).toBe('BRANCH');
    expect(advanceBar({ ...advance, orderId: 'O1' }, invoice)).toBe('ORDER');
    expect(advanceBar({ ...advance, orderId: 'O1' }, { ...invoice, orderId: 'O1' })).toBeNull();
    // An advance with no order applies to an order's invoice too.
    expect(advanceBar(advance, { ...invoice, orderId: 'O1' })).toBeNull();
    expect(advanceBar(advance, { ...invoice, invoiceDate: '2026-12-01' })).toBe('DATE');
  });
});

describe('vatCreditAllowed (BR-PAY-008)', () => {
  it('only for GENERAL_12', () => {
    expect(vatCreditAllowed({ vatRegime: 'GENERAL_12' })).toBe(true);
    expect(vatCreditAllowed({ vatRegime: 'PEQUENO' })).toBe(false);
    expect(vatCreditAllowed(null)).toBe(false);
  });
});

describe('defaultDteType (slice 11a-1)', () => {
  it("a small taxpayer's invoice for a PEQUENO supplier, a regular invoice otherwise", () => {
    expect(defaultDteType({ vatRegime: 'PEQUENO' })).toBe('FPEQ');
    expect(defaultDteType({ vatRegime: 'GENERAL_12' })).toBe('FACT');
    expect(defaultDteType({ vatRegime: 'EXENTO' })).toBe('FACT');
    expect(defaultDteType(null)).toBe('FACT');
  });
});
