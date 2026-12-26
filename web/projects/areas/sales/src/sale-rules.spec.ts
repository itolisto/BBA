import type { SaleResponse } from '@bba/api';
import {
  counterCreditAllowed,
  counterCustomers,
  PROOF_REUSE_MS,
  segmentDiscount,
  segmentDiscountOf,
  availableCredit,
  dimensionField,
  discountProofKey,
  exemptionExpired,
  finalConsumerNotice,
  receiverOf,
  fieldPath,
  itemRequiredDimensions,
  lineAmount,
  lineProofKey,
  listPriceOf,
  previewEntry,
  advanceBaseOf,
  advanceSaleBody,
  applicableAdvances,
  proposedAdvance,
  priceChangeKindOf,
  priceChangeSortOf,
  proposedDimensions,
  requiredDimensions,
  mixedParts,
  paymentReferenceValid,
  saleBody,
  saleListQuery,
  saleTotals,
  shareDiscount,
  splitNet,
  tierPrice,
  usableProof,
  vatRateOn,
  voidable,
  type Voider,
  coveredByTill,
  voidOffer,
  balanceCuts,
  paidByCollections,
  collectable,
  listsRefunds,
  owesAgain
} from './sale-rules';

const ID = '00000000-0000-7000-8000-000000000001';
const BRANCH = '00000000-0000-7000-8000-00000000000b';

describe('vatRateOn (BR-TAX-001)', () => {
  it('is 12 % from 2026-01-01 and unknown before', () => {
    expect(vatRateOn('2026-11-24')).toBe(1200);
    expect(vatRateOn('2025-12-31')).toBeNull();
  });
});

describe('lineAmount', () => {
  it('is quantity × price / 1000 rounded half up', () => {
    expect(lineAmount(120_000, 5_000)).toBe(600_000);
    expect(lineAmount(1_500, 333)).toBe(500); // 499.5 → 500
    expect(lineAmount(1, 1)).toBe(0);
  });
});

describe('shareDiscount (BR-SAL-006, TC-SAL-003-04)', () => {
  it('shares 50 over 100, 1 and 99 999 as 0, 0, 50', () => {
    expect(shareDiscount([100, 1, 99_999], 50)).toEqual([0, 0, 50]);
  });

  it('shares the sample discount as 10 714 and 9 286', () => {
    expect(shareDiscount([600_000, 520_000], 20_000)).toEqual([10_714, 9_286]);
  });

  it('puts the remainder on the largest line, the first of equals', () => {
    expect(shareDiscount([100, 100, 100], 100)).toEqual([34, 33, 33]);
  });

  it('shares nothing without a discount', () => {
    expect(shareDiscount([100, 200], 0)).toEqual([0, 0]);
  });

  it('never goes above a line amount', () => {
    expect(shareDiscount([1, 1], 2)).toEqual([1, 1]);
  });
});

describe('splitNet (BR-SAL-005, BR-SAL-007)', () => {
  it('splits the sample lines', () => {
    expect(splitNet(589_286, false, 1200)).toEqual({ base: 526_148, vat: 63_138 });
    expect(splitNet(510_714, false, 1200)).toEqual({ base: 455_995, vat: 54_719 });
  });

  it('gives an exempt customer no IVA', () => {
    expect(splitNet(99_949, true, 1200)).toEqual({ base: 99_949, vat: 0 });
  });

  it('holds the largest amount exactly', () => {
    expect(splitNet(1_000_000_000_000, false, 1200).base).toBe(892_857_142_857);
  });
});

describe('saleTotals', () => {
  it('computes the sample sale (UC-SAL-003)', () => {
    const totals = saleTotals(
      [
        { kind: 'PRODUCTO', quantity: '120', unitPrice: 5_000 },
        { kind: 'SERVICIO', quantity: '1', unitPrice: 520_000 }
      ],
      20_000,
      false,
      1200
    );
    expect(totals).toMatchObject({
      subtotal: 1_120_000,
      discount: 20_000,
      total: 1_100_000,
      base: 982_143,
      vat: 117_857,
      goodsBase: 526_148,
      servicesBase: 455_995
    });
    expect(totals.lines[1]).toEqual({ amount: 520_000, discount: 9_286, base: 455_995, vat: 54_719 });
  });

  it('leaves out a line it cannot read and caps the discount at the subtotal', () => {
    const totals = saleTotals(
      [
        { kind: 'PRODUCTO', quantity: '', unitPrice: 100 },
        { kind: 'PRODUCTO', quantity: '2', unitPrice: 100 }
      ],
      500,
      true,
      1200
    );
    expect(totals.lines[0]).toBeNull();
    expect(totals).toMatchObject({ subtotal: 200, discount: 200, total: 0, vat: 0 });
  });
});

describe('tierPrice (BR-INV-006)', () => {
  const tiers = [
    { fromQuantity: 24_000, unitPrice: 400 },
    { fromQuantity: 0, unitPrice: 450 }
  ];
  it('takes the last tier the quantity reaches', () => {
    expect(tierPrice(tiers, 1_000)).toBe(450);
    expect(tierPrice(tiers, 24_000)).toBe(400);
    expect(tierPrice(tiers, 100_000)).toBe(400);
  });
  it('is null without tiers', () => {
    expect(tierPrice(null, 1_000)).toBeNull();
  });
});

describe('saleBody (UC-SAL-003)', () => {
  const header = {
    customerId: ID,
    saleDate: '2026-11-24',
    branchId: BRANCH,
    costCenterId: null,
    businessLineId: ID,
    projectId: null,
    condition: 'CONTADO' as const,
    bankAccountId: null,
    discount: 0,
    notes: '  '
  };
  const lines = [{ productId: ID, description: ' Puesto 3 ', quantity: '1.5', unitPrice: 2_500 }];

  it('sends "Caja" for a cash sale and leaves empty optionals out', () => {
    expect(saleBody(header, lines)).toEqual({
      customerId: ID,
      saleDate: '2026-11-24',
      branchId: BRANCH,
      businessLineId: ID,
      condition: 'CONTADO',
      receivedIn: { kind: 'CASH' },
      lines: [{ productId: ID, description: 'Puesto 3', quantity: 1_500, unitPrice: 2_500 }]
    });
  });

  it('sends the bank account of a cash sale, and no receivedIn on credit', () => {
    expect(saleBody({ ...header, bankAccountId: BRANCH }, lines).receivedIn).toEqual({ kind: 'BANK_ACCOUNT', bankAccountId: BRANCH });
    const credit = saleBody({ ...header, condition: 'CREDITO', bankAccountId: BRANCH, discount: 50, notes: 'Nota' }, lines);
    expect(credit.receivedIn).toBeUndefined();
    expect(credit).toMatchObject({ discount: 50, notes: 'Nota' });
  });

  it('15b: sends the trimmed payment reference with a card or a bank account, never with "Caja" (BR-POS-011)', () => {
    expect(saleBody({ ...header, card: true, paymentReference: ' VOU-1 ' }, lines).receivedIn).toEqual({
      kind: 'CARD',
      reference: 'VOU-1'
    });
    expect(saleBody({ ...header, bankAccountId: BRANCH, paymentReference: 'TRF 9' }, lines).receivedIn).toEqual({
      kind: 'BANK_ACCOUNT',
      bankAccountId: BRANCH,
      reference: 'TRF 9'
    });
    expect(saleBody({ ...header, paymentReference: 'VOU-1' }, lines).receivedIn).toEqual({ kind: 'CASH' });
    expect(saleBody({ ...header, card: true, paymentReference: '  ' }, lines).receivedIn).toEqual({ kind: 'CARD' });
    expect([paymentReferenceValid(' VOU 4471/88 '), paymentReferenceValid('VOU_1'), paymentReferenceValid('9'.repeat(31))]).toEqual([
      true,
      false,
      false
    ]);
  });

  it('15b stage 3: sends a mixed payment with its parts and its reference (BR-POS-012)', () => {
    const parts = mixedParts(10_000, 6_000);
    expect(parts).toEqual({ cashAmount: 6_000, cardAmount: 4_000 });
    expect(saleBody({ ...header, mixed: parts, paymentReference: ' VOU-9 ' }, lines).receivedIn).toEqual({
      kind: 'MIXED',
      cashAmount: 6_000,
      cardAmount: 4_000,
      reference: 'VOU-9'
    });
    expect([mixedParts(10_000, 0), mixedParts(10_000, 10_000), mixedParts(10_000, null), mixedParts(10_000, 1.5)]).toEqual([
      null,
      null,
      null,
      null
    ]);
    expect(saleBody({ ...header, mixed: null, card: true }, lines).receivedIn).toEqual({ kind: 'CARD' });
  });

  it('15a: sends the converted quote only when there is one (UC-SAL-003 A13)', () => {
    expect(saleBody({ ...header, quoteId: BRANCH }, lines).quoteId).toBe(BRANCH);
    expect(saleBody({ ...header, quoteId: null }, lines)).not.toHaveProperty('quoteId');
  });

  it('7d: sends the card form, and the cash tendered only with "Caja" (UC-SAL-003 A11, BR-POS-003)', () => {
    expect(saleBody({ ...header, card: true, cashTendered: 10_000 }, lines)).toMatchObject({ receivedIn: { kind: 'CARD' } });
    expect(saleBody({ ...header, card: true, cashTendered: 10_000 }, lines).cashTendered).toBeUndefined();
    expect(saleBody({ ...header, cashTendered: 10_000 }, lines)).toMatchObject({ receivedIn: { kind: 'CASH' }, cashTendered: 10_000 });
    expect(saleBody({ ...header, cashTendered: null }, lines).cashTendered).toBeUndefined();
    expect(saleBody({ ...header, bankAccountId: BRANCH, cashTendered: 10_000 }, lines).cashTendered).toBeUndefined();
    expect(saleBody({ ...header, condition: 'CREDITO', card: true, cashTendered: 10_000 }, lines)).not.toHaveProperty('cashTendered');
  });
});

describe('previewEntry (BR-SAL-014)', () => {
  const account = (code: string) => ({ id: code, code, name: code });
  it('debits the total, credits each base and the IVA', () => {
    const totals = saleTotals(
      [
        { kind: 'PRODUCTO', quantity: '120', unitPrice: 5_000 },
        { kind: 'SERVICIO', quantity: '1', unitPrice: 520_000 }
      ],
      20_000,
      false,
      1200
    );
    // Each line on its own sales account (slice 12b: the customer's, else the item's, else the role's).
    const preview = previewEntry(
      [
        { name: 'Agua', sales: account('411010101') },
        { name: 'Servicio', sales: account('411010201') }
      ],
      totals,
      { debit: account('112010102'), vat: account('211020201') }
    );
    expect(preview.map((line) => [line.account?.code, line.debit, line.credit])).toEqual([
      ['112010102', 1_100_000, 0],
      ['411010101', 0, 526_148],
      ['411010201', 0, 455_995],
      ['211020201', 0, 117_857]
    ]);
    // The descriptions the posted lines carry: a product's name on a sales line, none on the debit and the IVA (parity P4).
    expect(preview.map((line) => line.description)).toEqual([null, 'Agua', 'Servicio', null]);
  });

  it('is empty while no line can be read', () => {
    const totals = saleTotals([{ kind: null, quantity: '', unitPrice: null }], 0, false, 1200);
    expect(previewEntry([{ name: null, sales: null }], totals, { debit: null, vat: null })).toEqual([]);
  });
});

describe('proposedDimensions (UC-SAL-003 step 1, BR-DIM-002)', () => {
  const on = (id: string, active = true) => ({ id, active });
  const all = () => true;
  it('takes the customer first, then the sales account, value by value', () => {
    expect(
      proposedDimensions(
        { costCenter: on('cc-customer') },
        { defaultCostCenter: on('cc-account'), defaultBusinessLine: on('bl-account') },
        all
      )
    ).toEqual({ costCenterId: 'cc-customer', businessLineId: 'bl-account', projectId: null });
  });

  it('skips an inactive or not offered value and guesses nothing', () => {
    expect(
      proposedDimensions(
        { costCenter: on('cc-old', false), businessLine: on('bl-hidden') },
        { defaultCostCenter: on('cc-account'), defaultBusinessLine: on('bl-off', false) },
        (_, id) => id !== 'bl-hidden'
      )
    ).toEqual({ costCenterId: 'cc-account', businessLineId: null, projectId: null });
    expect(proposedDimensions({}, null, all)).toEqual({ costCenterId: null, businessLineId: null, projectId: null });
  });
});

describe('exemptionExpired (parity P5)', () => {
  it('is true only for an exempt customer whose exemption ended before the date', () => {
    expect(exemptionExpired({ vatExempt: true, exemptionValidUntil: '2026-11-24' }, '2026-11-25')).toBe(true);
    expect(exemptionExpired({ vatExempt: true, exemptionValidUntil: '2026-11-25' }, '2026-11-25')).toBe(false);
    expect(exemptionExpired({ vatExempt: false, exemptionValidUntil: '2026-01-01' }, '2026-11-25')).toBe(false);
    expect(exemptionExpired({ vatExempt: true, exemptionValidUntil: null }, '2026-11-25')).toBe(false);
    expect(exemptionExpired(null, '2026-11-25')).toBe(false);
  });
});

describe('requiredDimensions and dimensionField (BR-JRN-013)', () => {
  it('collects what any account requires', () => {
    const none = { requireCostCenter: false, requireBusinessLine: false, requireProject: false };
    expect([...requiredDimensions([none, { ...none, requireCostCenter: true, requireBusinessLine: true }, null])]).toEqual([
      'costCenterId',
      'businessLineId'
    ]);
  });
  it('maps the ledger dimension to its picker', () => {
    expect(dimensionField('BUSINESS_LINE')).toBe('businessLineId');
    expect(dimensionField('OTHER')).toBeNull();
  });
});

describe('availableCredit and voidable', () => {
  it('is the limit less the balance for a credit customer', () => {
    expect(availableCredit({ creditEnabled: true, creditLimit: 5_000_000, receivablesBalance: 1_100_000 })).toBe(3_900_000);
    expect(availableCredit({ creditEnabled: true, creditLimit: 100, receivablesBalance: 200 })).toBe(0);
    expect(availableCredit({ creditEnabled: false, creditLimit: 0, receivablesBalance: 0 })).toBeNull();
    expect(availableCredit({ creditEnabled: true, creditLimit: 100, receivablesBalance: null })).toBeNull();
  });
  it('offers the void only while certified and within the window', () => {
    const sale = { status: 'EMITIDA' as const, felStatus: 'CERTIFICADO' as const, voidableUntil: '2026-12-31' };
    expect(voidable(sale, '2026-12-31')).toBe(true);
    expect(voidable(sale, '2027-01-01')).toBe(false);
    expect(voidable({ ...sale, felStatus: 'PENDIENTE' }, '2026-11-24')).toBe(false);
  });
});

describe('saleListQuery (UC-SAL-001)', () => {
  it('reads the URL and drops what the API would refuse', () => {
    expect(
      saleListQuery(
        {
          fel: 'PENDIENTE,DEMO,ANULADO',
          estado: 'PAGADA',
          condicion: 'CREDITO',
          cliente: ID,
          sucursal: 'abc',
          desde: '2026-11-30',
          hasta: '2026-11-01',
          q: ' VTA ',
          orden: '-total',
          pagina: '2'
        },
        50
      )
    ).toEqual({
      felStatus: ['PENDIENTE', 'ANULADO'],
      condition: 'CREDITO',
      customerId: ID,
      from: '2026-11-30',
      q: 'VTA',
      sort: '-total',
      page: 2,
      size: 50
    });
  });

  it('defaults to the sale date descending, page 1', () => {
    expect(saleListQuery({ orden: 'customer', desde: '2026-02-30' }, 50)).toEqual({ sort: '-saleDate', page: 1, size: 50 });
  });
});

describe('fieldPath', () => {
  it('reads a line field and a nested header field', () => {
    expect(fieldPath('lines[2].quantity')).toEqual({ line: 2, field: 'quantity' });
    expect(fieldPath('lines[0]')).toEqual({ line: 0, field: '' });
    expect(fieldPath('receivedIn.bankAccountId')).toEqual({ line: null, field: 'receivedIn' });
  });
});

describe('itemRequiredDimensions (BR-JRN-013, slice 12b)', () => {
  const none = { requireCostCenter: false, requireBusinessLine: false, requireProject: false };
  it("asks for what a line's accounts require, but a business line its item names", () => {
    const sales = { ...none, requireBusinessLine: true };
    const cost = { ...none, requireCostCenter: true };
    expect([...itemRequiredDimensions([{ accounts: [sales, cost, null], businessLine: true }])]).toEqual(['costCenterId']);
    expect([...itemRequiredDimensions([{ accounts: [sales], businessLine: false }])]).toEqual(['businessLineId']);
    expect([...itemRequiredDimensions([])]).toEqual([]);
  });
});

describe('listPriceOf (BR-INV-024, slice 12d)', () => {
  const tiers = [
    { fromQuantity: 0, unitPrice: 5_000 },
    { fromQuantity: 10_000, unitPrice: 4_500 }
  ];
  it("takes the branch's own price whatever the quantity", () => {
    expect(listPriceOf({ source: 'BRANCH', listPrice: 4_800 }, tiers, 12_000, 6_000)).toBe(4_800);
  });
  it('takes the tier of the quantity where the branch has none, else the base price', () => {
    expect(listPriceOf({ source: 'TIER', listPrice: 5_000 }, tiers, 12_000, 6_000)).toBe(4_500);
    expect(listPriceOf(null, tiers, 1_000, 6_000)).toBe(5_000);
    expect(listPriceOf(undefined, null, 1_000, 6_000)).toBe(6_000);
    expect(listPriceOf(null, null, 1_000, null)).toBeNull();
  });
});

describe('segmentDiscount (BR-SAL-024, TC-SAL-003-38)', () => {
  it('is the subtotal at the rate, rounded half up', () => {
    expect(segmentDiscount(10_010, 500)).toBe(501); // 500.5 → 501
    expect(segmentDiscount(10_010, 1_000)).toBe(1_001);
    expect(segmentDiscount(0, 500)).toBe(0);
  });
});

describe('segmentDiscountOf (BR-SAL-024, TC-SAL-003-58, TC-SAL-003-60)', () => {
  const rates = { socioBp: 500, empleadoBp: 1_500, institucionalBp: 2_000 };
  it('gives a SOCIO and an EMPLEADO their rate only on a sale counted in the session', () => {
    expect(segmentDiscountOf('SOCIO', true, rates)).toEqual({ segment: 'SOCIO', rateBp: 500 });
    expect(segmentDiscountOf('EMPLEADO', true, rates)).toEqual({ segment: 'EMPLEADO', rateBp: 1_500 });
    expect(segmentDiscountOf('SOCIO', false, rates)).toBeNull();
    expect(segmentDiscountOf('EMPLEADO', false, rates)).toBeNull();
  });
  it('gives an INSTITUCIONAL its rate on any sale', () => {
    expect(segmentDiscountOf('INSTITUCIONAL', false, rates)).toEqual({ segment: 'INSTITUCIONAL', rateBp: 2_000 });
    expect(segmentDiscountOf('INSTITUCIONAL', true, rates)).toEqual({ segment: 'INSTITUCIONAL', rateBp: 2_000 });
  });
  it('gives PUBLICO and ANTERIOR none, nor a segment with a rate of 0, nor unknown rates', () => {
    expect(segmentDiscountOf('PUBLICO', true, rates)).toBeNull();
    expect(segmentDiscountOf('ANTERIOR', true, rates)).toBeNull();
    expect(segmentDiscountOf('SOCIO', true, { ...rates, socioBp: 0 })).toBeNull();
    expect(segmentDiscountOf('SOCIO', true, null)).toBeNull();
  });
});

describe('the held proofs (BR-AUTH-011, slice 12d)', () => {
  const key = lineProofKey(BRANCH, ID, ID, 1_000, 5_000, 4_500);
  it('binds every value of the operation', () => {
    expect(key).not.toBe(lineProofKey(BRANCH, ID, ID, 2_000, 5_000, 4_500));
    expect(key).not.toBe(lineProofKey(BRANCH, ID, ID, 1_000, 5_000, 4_400));
    expect(discountProofKey(BRANCH, ID, 10_000, 500)).not.toBe(discountProofKey(BRANCH, ID, 10_000, 600));
  });
  it('reuses a proof for the same values until 30 seconds before it expires', () => {
    const proof = { id: ID, key, at: 1_000, cosigner: 'Ana' };
    expect(usableProof(proof, key, 1_000 + PROOF_REUSE_MS - 1)).toBe(true);
    expect(usableProof(proof, key, 1_000 + PROOF_REUSE_MS)).toBe(false);
    expect(usableProof(proof, lineProofKey(BRANCH, ID, ID, 1_000, 5_000, 4_400), 1_000)).toBe(false);
    expect(usableProof(null, key, 1_000)).toBe(false);
  });
});

describe('saleBody with the proofs (BR-SAL-023, slice 12d)', () => {
  const header = {
    customerId: ID,
    saleDate: '2026-12-07',
    branchId: BRANCH,
    costCenterId: null,
    businessLineId: null,
    projectId: null,
    condition: 'CONTADO' as const,
    bankAccountId: null,
    discount: 500,
    discountCosignatureId: ID,
    notes: ''
  };
  it("sends each proof beside its line and the discount's in the header", () => {
    const body = saleBody(header, [{ productId: ID, description: '', quantity: '1', unitPrice: 4_500, priceCosignatureId: BRANCH }]);
    expect(body.discountCosignatureId).toBe(ID);
    expect(body.lines[0].priceCosignatureId).toBe(BRANCH);
  });
  it('leaves them out when there is none, or no discount', () => {
    const body = saleBody({ ...header, discount: 0 }, [{ productId: ID, description: '', quantity: '1', unitPrice: 5_000 }]);
    expect('discountCosignatureId' in body).toBe(false);
    expect('priceCosignatureId' in body.lines[0]).toBe(false);
  });
});

describe('the price changes URL (UC-SAL-013)', () => {
  it('reads a known kind and order, else none and the newest first', () => {
    expect(priceChangeKindOf('DISCOUNT')).toBe('DISCOUNT');
    expect(priceChangeKindOf('OTRO')).toBeNull();
    expect(priceChangeSortOf('number')).toBe('number');
    expect(priceChangeSortOf('-total')).toBe('-saleDate');
  });
});

describe('T-AR: the counter by segment (BR-CLI-013, BR-SAL-004)', () => {
  it('offers every active customer but an institutional one', () => {
    const customers = ['SOCIO', 'EMPLEADO', 'PUBLICO', 'INSTITUCIONAL', 'ANTERIOR'].map((segment) => ({ segment }));
    expect(counterCustomers(customers).map((c) => c.segment)).toEqual(['SOCIO', 'EMPLEADO', 'PUBLICO', 'ANTERIOR']);
  });

  it('offers "Crédito" to an active associate with credit only', () => {
    const associate = { segment: 'SOCIO', creditEnabled: true, status: 'ACTIVO' };
    expect(counterCreditAllowed(associate)).toBe(true);
    expect(counterCreditAllowed({ ...associate, creditEnabled: false })).toBe(false);
    expect(counterCreditAllowed({ ...associate, status: 'BLOQUEADO' })).toBe(false);
    expect(counterCreditAllowed({ ...associate, segment: 'ANTERIOR' })).toBe(false);
    expect(counterCreditAllowed({ ...associate, segment: 'INSTITUCIONAL' })).toBe(false);
    expect(counterCreditAllowed(null)).toBe(false);
  });
});

describe("a customer's advance and its application (UC-SAL-003 A18, A19; BR-SAL-033, BR-SAL-034; slice 14f stage 4)", () => {
  const header = {
    customerId: ID,
    saleDate: '2026-12-11',
    branchId: BRANCH,
    costCenterId: null,
    businessLineId: null,
    projectId: null,
    condition: 'CONTADO' as const,
    bankAccountId: null,
    discount: 0,
    notes: ''
  };
  const account = (code: string) => ({ id: code, code, name: code });

  it('applies Q112.00 of a Q224.00 sale: total Q112.00, base Q100.00, the line credited Q200.00 (TC-SAL-003-78)', () => {
    const base = advanceBaseOf(11_200, false, 1200);
    expect(base).toBe(10_000);
    const totals = saleTotals([{ kind: 'SERVICIO', quantity: '1', unitPrice: 22_400 }], 0, false, 1200, { amount: 11_200, base });
    expect(totals).toMatchObject({
      subtotal: 22_400,
      total: 11_200,
      base: 10_000,
      vat: 1_200,
      advanceApplied: 11_200,
      advanceBase: 10_000
    });
    expect(totals.lines[0]).toEqual({ amount: 22_400, discount: 0, base: 10_000, vat: 1_200, advanceShare: 11_200, advanceBase: 10_000 });
    const preview = previewEntry([{ name: 'Servicio', sales: account('411') }], totals, {
      debit: account('112'),
      vat: account('211'),
      advances: account('2110')
    });
    expect(preview.map((line) => [line.account?.code, line.debit, line.credit])).toEqual([
      ['112', 11_200, 0],
      ['2110', 10_000, 0],
      ['411', 0, 20_000],
      ['211', 0, 1_200]
    ]);
  });

  it('shares a whole advance over two lines as the discount: Q74.67 and Q37.33 (TC-SAL-003-79)', () => {
    const totals = saleTotals(
      [
        { kind: 'PRODUCTO', quantity: '2', unitPrice: 11_200 },
        { kind: 'PRODUCTO', quantity: '1', unitPrice: 11_200 }
      ],
      0,
      false,
      1200,
      { amount: 11_200, base: 10_000 }
    );
    expect(totals.lines.map((line) => line?.advanceShare)).toEqual([7_467, 3_733]);
    expect(totals.total).toBe(22_400);
  });

  it('keeps the figures of a sale with no advance', () => {
    const lines = [{ kind: 'PRODUCTO' as const, quantity: '1', unitPrice: 5_000 }];
    expect(saleTotals(lines, 0, false, 1200, null)).toEqual(saleTotals(lines, 0, false, 1200));
    expect(saleTotals(lines, 0, false, 1200).advanceApplied).toBe(0);
  });

  it('proposes the lesser of the balance and what the sale still owes, leaving 1 cent (A19 step 4)', () => {
    expect(proposedAdvance(11_200, 22_400, 0)).toBe(11_200);
    expect(proposedAdvance(11_200, 11_200, 0)).toBe(11_199);
    expect(proposedAdvance(11_200, 22_400, 20_000)).toBe(2_399);
    expect(proposedAdvance(11_200, 1, 0)).toBeNull();
  });

  it('offers only the certified, live advances with a balance dated on or before the sale (E30)', () => {
    const advance = { id: 'a', saleDate: '2026-12-10', status: 'EMITIDA', felStatus: 'CERTIFICADO', balance: 100 };
    const advances = [
      advance,
      { ...advance, id: 'pending', felStatus: 'PENDIENTE' },
      { ...advance, id: 'later', saleDate: '2026-12-12' },
      { ...advance, id: 'used', balance: 0 },
      { ...advance, id: 'void', status: 'ANULADA' }
    ];
    expect(applicableAdvances(advances, '2026-12-11').map((item) => item.id)).toEqual(['a']);
  });

  it('sends the applications only when there are some', () => {
    const lines = [{ productId: ID, description: '', quantity: '1', unitPrice: 22_400 }];
    expect(saleBody({ ...header, advanceApplications: [{ advanceSaleId: BRANCH, amount: 11_200 }] }, lines).advanceApplications).toEqual([
      { advanceSaleId: BRANCH, amount: 11_200 }
    ]);
    expect(saleBody({ ...header, advanceApplications: [] }, lines)).not.toHaveProperty('advanceApplications');
    expect(saleBody(header, lines)).not.toHaveProperty('kind');
  });

  it('sends an advance as kind ANTICIPO, cash, with its one line and nothing it refuses (TC-SAL-003-77)', () => {
    const body = advanceSaleBody(
      { ...header, condition: 'CREDITO', discount: 500, discountCosignatureId: ID, quoteId: ID, card: true, paymentReference: 'VOU-1' },
      { description: ' Anticipo contrato ', amount: 11_200 }
    );
    expect(body).toEqual({
      customerId: ID,
      saleDate: '2026-12-11',
      branchId: BRANCH,
      condition: 'CONTADO',
      receivedIn: { kind: 'CARD', reference: 'VOU-1' },
      kind: 'ANTICIPO',
      lines: [{ description: 'Anticipo contrato', amount: 11_200 }]
    });
  });
});

describe('the counter at payment (UC-SAL-003 A11, E9)', () => {
  const customer = { finalConsumer: false, idKind: 'NIT' as const, nit: '4455667K', legalName: 'Lucía Morales Ejemplo' };

  it('shows the receiver the server freezes on the sale: CF, a NIT or a CUI', () => {
    expect(receiverOf({ ...customer, finalConsumer: true, nit: 'CF', legalName: 'Otro nombre' })).toEqual({ kind: 'CF' });
    expect(receiverOf(customer)).toEqual({ kind: 'NIT', name: 'Lucía Morales Ejemplo', number: '4455667K' });
    expect(receiverOf({ ...customer, idKind: 'CUI', nit: '0123456789999' })).toEqual({
      kind: 'CUI',
      name: 'Lucía Morales Ejemplo',
      number: '0123456789999'
    });
    expect(receiverOf(null)).toBeNull();
  });

  it('warns the consumer final from Q2,500.00, the limit itself included, and hints below it only at payment (BR-TAX-004)', () => {
    expect(finalConsumerNotice(true, 249_999, false)).toBeNull();
    expect(finalConsumerNotice(true, 249_999, true)).toBe('hint');
    expect(finalConsumerNotice(true, 250_000, false)).toBe('limit');
    expect(finalConsumerNotice(true, 250_000, true)).toBe('limit');
    expect(finalConsumerNotice(false, 250_000, true)).toBeNull();
  });
});

describe('voidOffer (UC-SAL-004 E15, A6, V344:R-74a)', () => {
  /** The till's sale: cash, to the consumer final, counted in a session still open, issued by the cashier. */
  const sale = {
    status: 'EMITIDA',
    felStatus: 'CERTIFICADO',
    voidableUntil: '2026-12-31',
    condition: 'CONTADO',
    receiver: { nit: 'CF', name: 'Consumidor Final', idKind: 'CF' },
    receivedIn: { kind: 'CASH' },
    cashSession: { id: ID, number: 'CAJ-2026-000001', status: 'ABIERTA' },
    createdBy: 'cashier',
    voidBlockedBy: null
  } as const;
  const supervisor: Voider = { all: false, till: true, userId: 'supervisor' };
  const finance: Voider = { all: true, till: false, userId: 'finance' };
  const TODAY = '2026-12-24';

  /** No note stands on the sale unless a case says so. */
  const offer = (of: Parameters<typeof voidOffer>[0], voider: Voider, today = TODAY, standing = false) =>
    voidOffer(of, voider, today, standing);
  const named = { ...sale, receiver: { ...sale.receiver, idKind: 'NIT' } } as const;
  const pending = { ...sale, felStatus: 'PENDIENTE', voidableUntil: null } as const;

  it('offers the store supervisor a cash sale to the consumer final of an open session', () => {
    expect(coveredByTill(sale)).toBe(true);
    expect(offer(sale, supervisor)).toBe('ready');
  });

  it('offers nothing by sale.void_till on any other sale, while sale.void still does', () => {
    const others = [
      { ...sale, receivedIn: { kind: 'CARD' } },
      { ...sale, receivedIn: { kind: 'MIXED' } },
      { ...sale, receivedIn: { kind: 'BANK_ACCOUNT' }, cashSession: null },
      { ...sale, condition: 'CREDITO', receivedIn: null, cashSession: null },
      { ...sale, receiver: { ...sale.receiver, idKind: 'NIT' } },
      { ...sale, cashSession: { ...sale.cashSession, status: 'EN_REVISION' } },
      { ...sale, cashSession: { ...sale.cashSession, status: 'CERRADA' } },
      { ...sale, cashSession: null }
    ] as const;
    for (const other of others) {
      expect(coveredByTill(other)).toBe(false);
      expect(offer(other, supervisor)).toBe('none');
      expect(offer(other, finance)).not.toBe('none');
    }
  });

  it('shows the issuer the button disabled, by either permission (BR-APR-007)', () => {
    expect(offer(sale, { ...supervisor, userId: 'cashier' })).toBe('issuer');
    expect(offer(sale, { ...finance, userId: 'cashier' })).toBe('issuer');
  });

  it('shows no button on an annulled sale or without either permission', () => {
    expect(offer({ ...sale, status: 'ANULADA', felStatus: 'ANULADO' }, finance)).toBe('none');
    expect(offer({ ...pending, status: 'ANULADA', felStatus: 'RECHAZADO' }, finance)).toBe('none');
    expect(offer(sale, { all: false, till: false, userId: 'x' })).toBe('none');
    expect(offer(pending, { all: false, till: false, userId: 'x' })).toBe('none');
  });

  it('says a cancellation is pending, or that the sale is not certified yet (V344 N-110)', () => {
    expect(offer({ ...sale, felStatus: 'ANULACION_PENDIENTE', voidableUntil: null }, finance)).toBe('voiding');
    expect(offer(pending, finance)).toBe('uncertified');
    expect(offer(pending, supervisor)).toBe('uncertified');
  });

  it('says the term has ended, before anything else; the consumer final has its own text (V344:R-74)', () => {
    expect(offer(named, finance, '2026-12-31')).toBe('ready');
    expect(offer(named, finance, '2027-01-01')).toBe('window');
    expect(offer({ ...named, voidBlockedBy: 'ABONO' }, { ...finance, userId: 'cashier' }, '2027-01-01', true)).toBe('window');
    expect(offer(sale, finance, '2027-01-01')).toBe('none');
    expect(offer(sale, supervisor, '2027-01-01')).toBe('none');
  });

  it('says a note stands on the sale (E20), after the issuer and before the receipt or the abono', () => {
    expect(offer(named, finance, TODAY, true)).toBe('notes');
    expect(offer({ ...named, voidBlockedBy: 'ABONO' }, finance, TODAY, true)).toBe('notes');
    expect(offer(named, { ...finance, userId: 'cashier' }, TODAY, true)).toBe('issuer');
  });

  it('says what has to be voided first: a receipt that withheld IVA, or an abono (E6); a money receipt stops nothing', () => {
    const credit = { ...sale, condition: 'CREDITO' } as const;
    expect(offer({ ...credit, voidBlockedBy: 'VAT_WITHHELD' }, finance)).toBe('withheld');
    expect(offer({ ...credit, voidBlockedBy: 'ABONO' }, finance)).toBe('abono');
    expect(offer(credit, finance)).toBe('ready');
    // The issuer is told first: the sale is not theirs to void whatever is applied to it.
    expect(offer({ ...credit, voidBlockedBy: 'ABONO' }, { ...finance, userId: 'cashier' })).toBe('issuer');
  });
});

describe('what the sale page says of its balance (BR-SAL-017, BR-SAL-050)', () => {
  const sale = {
    status: 'EMITIDA' as const,
    condition: 'CREDITO' as const,
    total: 10_000,
    balance: 0,
    voidWouldOwe: 10_000,
    voidBlockedBy: null,
    receipts: null
  };
  const creditNote = { type: 'NCV' as const, status: 'AUTORIZADA' as const };

  it('reads "Pagada" only when its collections cover the total', () => {
    expect(paidByCollections(sale)).toBe(true);
    expect(paidByCollections({ ...sale, voidWouldOwe: 0 })).toBe(false);
    expect(paidByCollections({ ...sale, voidWouldOwe: 6_000 })).toBe(false);
    expect(paidByCollections({ ...sale, balance: 1 })).toBe(false);
    expect(paidByCollections({ ...sale, voidWouldOwe: null })).toBe(true);
  });

  it('names what lowered it, only as the answers show it', () => {
    expect(balanceCuts(sale, [])).toEqual(['RECEIPTS']);
    expect(balanceCuts({ ...sale, voidWouldOwe: 0 }, [creditNote])).toEqual(['CREDIT_NOTES']);
    expect(balanceCuts({ ...sale, voidWouldOwe: 0, voidBlockedBy: 'ABONO' }, [])).toEqual(['ABONOS']);
    expect(balanceCuts({ ...sale, voidWouldOwe: 6_000 }, [creditNote])).toEqual(['RECEIPTS', 'CREDIT_NOTES']);
    // Paid in full, then credited: the note lowered nothing, all of it is owed to the customer.
    expect(balanceCuts(sale, [creditNote])).toEqual(['RECEIPTS']);
    // A pending cancellation sends no `voidWouldOwe`: the receipts listed, for who holds receipt.read.
    const listed = [{ status: 'CONTABILIZADO' }] as unknown as NonNullable<SaleResponse['receipts']>;
    expect(balanceCuts({ ...sale, voidWouldOwe: null, receipts: listed }, [])).toEqual(['RECEIPTS']);
  });

  it('counts neither a debit note nor a note that does not stand, and says nothing of a whole or annulled balance', () => {
    const others = [
      { type: 'NDV' as const, status: 'AUTORIZADA' as const },
      { type: 'NCV' as const, status: 'PENDIENTE' as const },
      { type: 'NCV' as const, status: 'ANULADA' as const }
    ];
    expect(balanceCuts({ ...sale, voidWouldOwe: 0 }, others)).toEqual([]);
    expect(balanceCuts({ ...sale, balance: 10_000 }, [creditNote])).toEqual([]);
    expect(balanceCuts({ ...sale, status: 'ANULADA' }, [creditNote])).toEqual([]);
    expect(balanceCuts({ ...sale, condition: 'CONTADO' }, [creditNote])).toEqual([]);
  });
});

describe('a voided sale that owes again (UC-SAL-009 A9, BR-SAL-050)', () => {
  const sale = { status: 'ANULADA', felStatus: 'ANULADO', condition: 'CREDITO', balance: 100 } as const;

  it('is one voided, on credit, with a balance, and is collected', () => {
    expect(owesAgain(sale)).toBe(true);
    expect(collectable(sale)).toBe(true);
  });

  it('is not one with nothing to pay, rejected, or still live', () => {
    expect(owesAgain({ ...sale, balance: 0 })).toBe(false);
    expect(collectable({ ...sale, balance: 0 })).toBe(false);
    expect(owesAgain({ ...sale, felStatus: 'RECHAZADO' })).toBe(false);
    expect(collectable({ ...sale, felStatus: 'RECHAZADO' })).toBe(false);
    expect(owesAgain({ ...sale, status: 'EMITIDA', felStatus: 'CERTIFICADO' })).toBe(false);
  });
});

describe('the refunds on a sale page (UC-SAL-002, BR-SAL-051)', () => {
  it('lists them on a credit sale only, for who may read refunds', () => {
    expect(listsRefunds({ condition: 'CREDITO' }, true)).toBe(true);
    expect(listsRefunds({ condition: 'CREDITO' }, false)).toBe(false);
    expect(listsRefunds({ condition: 'CONTADO' }, true)).toBe(false);
  });
});
