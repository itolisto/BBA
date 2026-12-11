import {
  addToTicket,
  correctionAvailable,
  correctionBody,
  correctionBar,
  correctionOffered,
  correctionVoidBar,
  creditedAfter,
  oneLine,
  availableToDeposit,
  depositsAfterClose,
  needsReview,
  reviewBar,
  stockCovers,
  terminalCodeValid,
  cashSessionListQuery,
  changeOf,
  closeBody,
  counterFieldLabel,
  counterQuantity,
  differenceKind,
  differenceOf,
  openBranchChoice,
  priceFor,
  slipReferenceValid,
  tenderedCovers,
  voidedDocuments
} from './cash-rules';

const ID = '0193f0a0-2b00-7a10-8c01-00000000ca01';
const OTHER = '0193f0a0-2b00-7a10-8c01-00000000ca02';

describe('the difference of a close (BR-POS-006)', () => {
  it('is the count less the expected cash, and names its kind', () => {
    expect(differenceOf(null, 40_000)).toBeNull();
    expect(differenceOf(39_900, 40_000)).toBe(-100);
    expect(differenceOf(40_000, 40_000)).toBe(0);
    expect(differenceOf(41_000, 40_000)).toBe(1_000);
    expect(differenceKind(0)).toBe('balanced');
    expect(differenceKind(-100)).toBe('shortage');
    expect(differenceKind(1)).toBe('overage');
  });

  it('A3: an expected cash below zero closes the same way (BR-POS-005)', () => {
    expect(differenceOf(0, -10_000)).toBe(10_000);
    expect(differenceKind(differenceOf(0, -10_000)!)).toBe('overage');
  });
});

describe('the cash tendered and the change (BR-POS-003, UC-SAL-003 E2)', () => {
  it('gives the change, never below 0', () => {
    expect(changeOf(10_000, 8_500)).toBe(1_500);
    expect(changeOf(8_500, 8_500)).toBe(0);
    expect(changeOf(8_499, 8_500)).toBe(0);
    expect(changeOf(null, 8_500)).toBeNull();
  });

  it('covers the total only from the total up (TC-POS-003-11)', () => {
    expect(tenderedCovers(8_500, 8_500)).toBe(true);
    expect(tenderedCovers(8_499, 8_500)).toBe(false);
    expect(tenderedCovers(null, 8_500)).toBe(false);
  });
});

describe('the slip reference (UC-POS-004 E2)', () => {
  it('accepts letters, digits, dashes, slashes and spaces, 1 to 30 once trimmed', () => {
    expect(slipReferenceValid(' BOL-778812 ')).toBe(true);
    expect(slipReferenceValid('12/34 A')).toBe(true);
    expect(slipReferenceValid('   ')).toBe(false);
    expect(slipReferenceValid('BOL#1')).toBe(false);
    expect(slipReferenceValid('A'.repeat(31))).toBe(false);
  });
});

describe('cashSessionListQuery (UC-POS-001 A1)', () => {
  it('sends only valid filters, the default sort and the page', () => {
    expect(cashSessionListQuery({}, 50)).toEqual({ sort: '-openedAt', page: 1, size: 50 });
    expect(
      cashSessionListQuery(
        { sucursal: ID, cajero: OTHER, estado: 'ABIERTA', desde: '2026-11-01', hasta: '2026-11-30', orden: 'number', pagina: '2' },
        50
      )
    ).toEqual({
      branchId: ID,
      cashierId: OTHER,
      status: ['ABIERTA'],
      from: '2026-11-01',
      to: '2026-11-30',
      sort: 'number',
      page: 2,
      size: 50
    });
  });

  it('drops what the API would refuse, and orders swapped dates', () => {
    expect(cashSessionListQuery({ sucursal: 'abc', estado: 'X', desde: '2026-13-01', orden: 'difference' }, 50)).toEqual({
      sort: '-openedAt',
      page: 1,
      size: 50
    });
    expect(cashSessionListQuery({ desde: '2026-11-30', hasta: '2026-11-01' }, 50)).toMatchObject({ from: '2026-11-01', to: '2026-11-30' });
  });

  it('sends the shortage bearer (BR-POS-013, slice 15b stage 4), only of its two values', () => {
    expect(cashSessionListQuery({ cargo: 'CASHIER' }, 50)).toMatchObject({ shortageBearer: 'CASHIER' });
    expect(cashSessionListQuery({ cargo: 'COMPANY' }, 50)).toMatchObject({ shortageBearer: 'COMPANY' });
    expect(cashSessionListQuery({ cargo: 'SUPERVISOR' }, 50)).not.toHaveProperty('shortageBearer');
  });
});

describe('openBranchChoice (UC-POS-003 step 1)', () => {
  const branches = [
    { value: 'b1', label: '0101' },
    { value: 'b2', label: '0102' },
    { value: 'b3', label: '0103' }
  ];

  it("leaves out the branches with the user's open sessions and proposes the last session's branch", () => {
    expect(openBranchChoice(branches, ['b1'], 'b2')).toEqual({ options: [branches[1], branches[2]], proposed: 'b2' });
  });

  it('proposes nothing when the last branch is not offered, and the only branch left when there is one', () => {
    expect(openBranchChoice(branches, ['b1'], 'b1').proposed).toBeNull();
    expect(openBranchChoice(branches, ['b1', 'b3'], null)).toEqual({ options: [branches[1]], proposed: 'b2' });
    expect(openBranchChoice(branches, ['b1', 'b2', 'b3'], 'b1')).toEqual({ options: [], proposed: null });
  });
});

describe('closeBody (UC-POS-005 step 2)', () => {
  const draft = { countedCash: 40_000, expectedCash: 40_000, notes: '  ', costCenterId: ID, businessLineId: null, projectId: OTHER };

  it('sends the count and the expected cash; no dimensions without a difference (A1)', () => {
    expect(closeBody(draft)).toEqual({ countedCash: 40_000, expectedCash: 40_000 });
  });

  it('sends the trimmed notes and the dimensions with a difference', () => {
    expect(closeBody({ ...draft, countedCash: 39_900, notes: ' Billete faltante ' })).toEqual({
      countedCash: 39_900,
      expectedCash: 40_000,
      notes: 'Billete faltante',
      costCenterId: ID,
      projectId: OTHER
    });
  });
});

describe('voidedDocuments (UC-POS-002 A1, A3)', () => {
  it('counts the documents voided while open and after the close', () => {
    const sale = (status: 'EMITIDA' | 'ANULADA', after: boolean) => ({ status, voidedAfterClose: after }) as never;
    const receipt = (status: 'CONTABILIZADO' | 'ANULADO', after: boolean) => ({ status, voidedAfterClose: after }) as never;
    expect(
      voidedDocuments({
        sales: [sale('EMITIDA', false), sale('ANULADA', false), sale('ANULADA', true)],
        receipts: [receipt('ANULADO', false)]
      })
    ).toEqual({ whileOpen: 2, afterClose: 1 });
    expect(voidedDocuments({ sales: [], receipts: null })).toEqual({ whileOpen: 0, afterClose: 0 });
  });
});

describe('the counter ticket (prototype addIndex38, BR-INV-006)', () => {
  const tiers = [
    { fromQuantity: 1_000, unitPrice: 500 },
    { fromQuantity: 12_000, unitPrice: 450 }
  ];
  const price = priceFor(tiers, 500);

  it('adds a new product last at its tier price', () => {
    const one = addToTicket([], 'p1', 1_000, price);
    expect(one).toEqual([{ productId: 'p1', quantity: 1_000, unitPrice: 500 }]);
    expect(addToTicket(one, 'p2', 2_000, priceFor(null, 2_500))).toEqual([...one, { productId: 'p2', quantity: 2_000, unitPrice: 2_500 }]);
  });

  it('adds a product again to its line, re-priced at the summed quantity', () => {
    const ticket = addToTicket([{ productId: 'p1', quantity: 11_000, unitPrice: 500 }], 'p1', 1_000, price);
    expect(ticket).toEqual([{ productId: 'p1', quantity: 12_000, unitPrice: 450 }]);
  });

  it('adds nothing for a product without a price', () => {
    expect(addToTicket([], 'p1', 1_000, priceFor(null, null))).toEqual([]);
  });

  it("prices at the branch's own price whatever the quantity (BR-INV-024, slice 12d)", () => {
    const branch = priceFor(tiers, 500, 480);
    expect(addToTicket([], 'p1', 12_000, branch)).toEqual([{ productId: 'p1', quantity: 12_000, unitPrice: 480 }]);
    expect(priceFor(tiers, 500, null)(12_000)).toBe(450);
  });

  it('reads "Cantidad" as thousandths above 0', () => {
    expect(counterQuantity('2')).toBe(2_000);
    expect(counterQuantity('1.5')).toBe(1_500);
    expect(counterQuantity('0')).toBeNull();
    expect(counterQuantity('abc')).toBeNull();
  });
});

describe('the 7d fix round rules', () => {
  it("deposits only the documents' cash, never the float (BR-POS-002, M1 (a))", () => {
    expect(availableToDeposit({ cashSales: 20_000, cashReceipts: 10_000, deposits: 5_000 })).toBe(25_000);
    expect(availableToDeposit({ cashSales: 0, cashReceipts: 0, deposits: 0 })).toBe(0);
    // UC-POS-004 A3: a closed session deposits what the API says remains, never below 0.
    expect(availableToDeposit({ cashSales: 50_000, cashReceipts: 0, deposits: 0, status: 'CERRADA', toDeposit: 12_000 })).toBe(12_000);
    expect(availableToDeposit({ cashSales: 50_000, cashReceipts: 0, deposits: 0, status: 'CERRADA', toDeposit: null })).toBe(0);
    expect(availableToDeposit({ cashSales: 10_000, cashReceipts: 0, deposits: 30_000 })).toBe(-20_000);
  });

  it('sends a difference strictly above the limit to review (BR-POS-007)', () => {
    expect(needsReview(-10_000, 10_000)).toBe(false);
    expect(needsReview(-10_001, 10_000)).toBe(true);
    expect(needsReview(10_001, 10_000)).toBe(true);
    expect(needsReview(0, 0)).toBe(false);
    expect(needsReview(1, 0)).toBe(true);
    expect(needsReview(null, 0)).toBe(false);
  });

  it('bars the cashier and who counted from reviewing (UC-POS-007 E4)', () => {
    const session = { cashier: { id: 'c1', name: 'C' }, closedBy: { id: 's1', name: 'S' } };
    expect(reviewBar(session, 'c1')).toBe('CASHIER');
    expect(reviewBar(session, 's1')).toBe('COUNTER');
    expect(reviewBar(session, 't1')).toBeNull();
    expect(reviewBar({ cashier: { id: 'c1', name: 'C' }, closedBy: null }, null)).toBeNull();
  });

  it('checks the stock at add only when it is known (P2)', () => {
    expect(stockCovers(5_000, 5_000)).toBe(true);
    expect(stockCovers(5_000, 5_001)).toBe(false);
    expect(stockCovers(null, 1_000_000)).toBe(true);
  });
});

describe('the counter refusal labels (P6)', () => {
  it('names the fields the counter sends, never their wire paths', () => {
    expect(counterFieldLabel('customerId')).toBe('customerId');
    expect(counterFieldLabel('lines[3].quantity')).toBe('quantity');
    expect(counterFieldLabel('lines[0].productId')).toBe('productId');
    expect(counterFieldLabel('receivedIn.bankAccountId')).toBe('bankAccountId');
    expect(counterFieldLabel('discount')).toBeNull();
  });
});

describe('depositsAfterClose (UC-POS-004 A3)', () => {
  const closed = { status: 'CERRADA' as const, toDeposit: 5_000, cashier: { id: 'c1', name: 'Cajera' } };
  it('offers the deposit to the cashier and to a supervisor while something remains', () => {
    expect(depositsAfterClose(closed, 'c1', false, true)).toBe(true);
    expect(depositsAfterClose(closed, 'x', true, true)).toBe(true);
  });
  it('offers nothing to another person without cash.read, when nothing remains, or on a session not closed', () => {
    expect(depositsAfterClose(closed, 'x', false, true)).toBe(false);
    expect(depositsAfterClose({ ...closed, toDeposit: 0 }, 'c1', false, true)).toBe(false);
    expect(depositsAfterClose({ ...closed, status: 'EN_REVISION' as const, toDeposit: null }, 'c1', true, true)).toBe(false);
    expect(depositsAfterClose(closed, 'c1', false, false)).toBe(false);
  });
});

describe('the corrections of a deposit (UC-POS-010, UC-POS-011, BR-POS-009)', () => {
  const live = (kind: 'OTRA_CUENTA' | 'FALTANTE' | 'SOBRANTE', amount: number, status: 'REGISTRADA' | 'ANULADA' = 'REGISTRADA') =>
    ({ kind, amount, status }) as never;

  it('bounds a new correction by what the deposit still credits, an overage by its amount less its live overages (E8)', () => {
    const deposit = { amount: 50_000, credited: 80_000, corrections: [live('SOBRANTE', 30_000), live('SOBRANTE', 5_000, 'ANULADA')] };
    expect(correctionAvailable(deposit, 'FALTANTE')).toBe(80_000);
    expect(correctionAvailable(deposit, 'OTRA_CUENTA')).toBe(80_000);
    expect(correctionAvailable(deposit, 'SOBRANTE')).toBe(20_000);
    expect(correctionAvailable({ amount: 100_000, credited: -5, corrections: [] }, 'FALTANTE')).toBe(0);
  });

  it('says what the deposit credits after it', () => {
    expect(creditedAfter(100_000, 'FALTANTE', 10_000)).toBe(90_000);
    expect(creditedAfter(100_000, 'OTRA_CUENTA', 100_000)).toBe(0);
    expect(creditedAfter(50_000, 'SOBRANTE', 30_000)).toBe(80_000);
  });

  it('offers "Corregir depósito" on a closed session\'s live deposit to a supervisor, and to its cashier to see disabled (E5)', () => {
    const closed = { status: 'CERRADA' as const, cashier: { id: ID } };
    expect(correctionOffered(closed, { status: 'PENDIENTE_CONCILIACION' }, OTHER, true)).toBe(true);
    expect(correctionOffered(closed, { status: 'PENDIENTE_CONCILIACION' }, ID, false)).toBe(true);
    expect(correctionOffered(closed, { status: 'PENDIENTE_CONCILIACION' }, OTHER, false)).toBe(false);
    expect(correctionOffered(closed, { status: 'ANULADO' }, OTHER, true)).toBe(false);
    expect(correctionOffered({ ...closed, status: 'ABIERTA' }, { status: 'PENDIENTE_CONCILIACION' }, OTHER, true)).toBe(false);
    expect(correctionOffered({ ...closed, status: 'EN_REVISION' }, { status: 'PENDIENTE_CONCILIACION' }, OTHER, true)).toBe(false);
  });

  it("bars a correction to the session's cashier and to the deposit's author (UC-POS-010 E5)", () => {
    const session = { cashier: { id: ID } };
    const third = '0193f0a0-2b00-7a10-8c01-00000000ca03';
    expect(correctionBar(session, { createdBy: OTHER }, ID)).toBe('CASHIER');
    expect(correctionBar(session, { createdBy: ID }, ID)).toBe('CASHIER');
    expect(correctionBar(session, { createdBy: OTHER }, OTHER)).toBe('DEPOSIT_AUTHOR');
    expect(correctionBar(session, { createdBy: OTHER }, third)).toBeNull();
    expect(correctionBar(session, { createdBy: OTHER }, null)).toBeNull();
  });

  it("bars a correction's void to its author and to the session's cashier (UC-POS-011 E4, E5)", () => {
    const session = { cashier: { id: ID } };
    expect(correctionVoidBar(session, { createdBy: { id: OTHER } }, OTHER)).toBe('AUTHOR');
    expect(correctionVoidBar(session, { createdBy: { id: OTHER } }, ID)).toBe('CASHIER');
    expect(correctionVoidBar(session, { createdBy: { id: OTHER } }, '0193f0a0-2b00-7a10-8c01-00000000ca03')).toBeNull();
  });

  it('sends the other account only for OTRA_CUENTA and the dimensions only for a difference, the reason on one line', () => {
    const draft = {
      amount: 100,
      reason: '  Faltante\n de Q1.00 ',
      targetBankAccountId: OTHER,
      costCenterId: ID,
      businessLineId: null,
      projectId: null
    };
    expect(correctionBody({ ...draft, kind: 'FALTANTE' })).toEqual({
      kind: 'FALTANTE',
      amount: 100,
      reason: 'Faltante  de Q1.00',
      costCenterId: ID
    });
    expect(correctionBody({ ...draft, kind: 'OTRA_CUENTA' })).toEqual({
      kind: 'OTRA_CUENTA',
      amount: 100,
      reason: 'Faltante  de Q1.00',
      targetBankAccountId: OTHER
    });
    expect(oneLine('a\tb\r\nc')).toBe('a b c');
  });
});

describe('terminalCodeValid (BR-POS-010)', () => {
  it('takes 1 to 20 of A-Z, 0-9 and dashes, in capitals as sent', () => {
    expect(terminalCodeValid('CAJA-01')).toBe(true);
    expect(terminalCodeValid(' caja-02 ')).toBe(true);
    expect(terminalCodeValid('A'.repeat(20))).toBe(true);
    expect(terminalCodeValid('A'.repeat(21))).toBe(false);
    expect(terminalCodeValid('CAJA 01')).toBe(false);
    expect(terminalCodeValid('CAJA_01')).toBe(false);
    expect(terminalCodeValid('')).toBe(false);
  });
});
