import {
  closeFigures,
  defaultImportPeriod,
  importablePeriods,
  lineDateWindow,
  lineWindowEmpty,
  lineKinds,
  matchGroups,
  matchPairing,
  monthEnd,
  parseSignedMoney,
  suggestionReason,
  proposedClosing,
  reconciliationError,
  selectionOf,
  documentWindow,
  lineCorrection,
  oneChain,
  refundCandidates,
  refundFloor,
  returnCandidates,
  settlementFee,
  settlementListQuery,
  SETTLEMENT_VAT_WITHHOLDING_RATE_BP,
  statementListQuery,
  suggestedSettlementVatWithheld,
  vatInsideGross,
  viewOf
} from './reconciliation-rules';

const A = '0193c1a0-2b00-7a10-8c01-0000000000a1';

describe('selectionOf (UC-TRE-011 step 1, E6, E7)', () => {
  it('takes one to one, one to many and many to one when the totals agree to the cent', () => {
    expect(selectionOf([500000], [500000]).problem).toBeNull();
    expect(selectionOf([300000], [100000, 200000])).toMatchObject({ problem: null, linesTotal: 300000, itemsTotal: 300000, difference: 0 });
    expect(selectionOf([-50000, -30000], [-80000]).problem).toBeNull();
  });

  it('says why "Conciliar" is off', () => {
    expect(selectionOf([], [1]).problem).toBe('NO_LINES');
    expect(selectionOf([1], []).problem).toBe('NO_ITEMS');
    expect(selectionOf([1, 2], [1, 2]).problem).toBe('MANY_TO_MANY');
    expect(selectionOf([500000], [499999])).toMatchObject({ problem: 'UNBALANCED', difference: 1 });
    expect(selectionOf(Array(201).fill(1), [201]).problem).toBe('TOO_MANY');
  });

  it('takes two or more book items with no line when they add up to zero (A5, 10a-2)', () => {
    expect(selectionOf([], [100_000, -100_000])).toMatchObject({ problem: null, itemsAlone: true, itemsTotal: 0 });
    expect(selectionOf([], [100_000, -90_000, -10_000])).toMatchObject({ problem: null, itemsAlone: true });
    expect(selectionOf([], [100_000, -99_999])).toMatchObject({ problem: 'ITEMS_NOT_ZERO', itemsAlone: true });
    expect(selectionOf([], [100_000])).toMatchObject({ problem: 'NO_LINES', itemsAlone: false });
    expect(selectionOf([100], [100]).itemsAlone).toBe(false);
  });

  it('asks bank.approve for book items alone outside one chain (A5, the user decision of 2026-11-27)', () => {
    const chain = { oneChain: true, approver: false };
    expect(selectionOf([], [100_000, -100_000], chain).problem).toBeNull();
    expect(selectionOf([], [100_000, -100_000], { oneChain: false, approver: false }).problem).toBe('NEEDS_APPROVER');
    expect(selectionOf([], [100_000, -100_000], { oneChain: false, approver: true }).problem).toBeNull();
    expect(selectionOf([], [100_000, -99_999], { oneChain: false, approver: false }).problem).toBe('ITEMS_NOT_ZERO');
    expect(selectionOf([100], [100], { oneChain: false, approver: false }).problem).toBeNull();
  });
});

describe('oneChain (UC-TRE-011 A5)', () => {
  const deposit = { type: 'CASH_DEPOSIT', id: A };
  const receipt = { type: 'RECEIPT', id: '0193c1a0-2b00-7a10-8c01-0000000000b2' };
  it('takes the lines of one entry, and documents of one head', () => {
    expect(
      oneChain([
        { entryId: 'e1', chain: null },
        { entryId: 'e1', chain: null }
      ])
    ).toBe(true);
    expect(
      oneChain([
        { entryId: 'e1', chain: deposit },
        { entryId: 'e2', chain: deposit }
      ])
    ).toBe(true);
    expect(
      oneChain([
        { entryId: 'e1', chain: receipt },
        { entryId: 'e2', chain: receipt },
        { entryId: 'e3', chain: receipt }
      ])
    ).toBe(true);
  });
  it('takes an entry and its own reversal, and nothing more (user decision 2026-12-07, conflict #13)', () => {
    expect(
      oneChain([
        { entryId: 'e1', chain: null, counterpartEntryId: 'r1' },
        { entryId: 'r1', chain: null, counterpartEntryId: 'e1' },
        { entryId: 'e1', chain: null, counterpartEntryId: 'r1' }
      ])
    ).toBe(true);
    expect(
      oneChain([
        { entryId: 'r1', chain: null, counterpartEntryId: 'e1' },
        { entryId: 'r2', chain: null, counterpartEntryId: 'e2' }
      ])
    ).toBe(false);
    expect(
      oneChain([
        { entryId: 'e1', chain: null, counterpartEntryId: 'r1' },
        { entryId: 'r1', chain: null, counterpartEntryId: 'e1' },
        { entryId: 'e3', chain: null, counterpartEntryId: null }
      ])
    ).toBe(false);
  });
  it('refuses two heads, or an item without a chain among other entries', () => {
    expect(
      oneChain([
        { entryId: 'e1', chain: deposit },
        { entryId: 'e2', chain: receipt }
      ])
    ).toBe(false);
    expect(
      oneChain([
        { entryId: 'e1', chain: deposit },
        { entryId: 'e2', chain: null }
      ])
    ).toBe(false);
    expect(
      oneChain([
        { entryId: 'e1', chain: null },
        { entryId: 'e2', chain: null }
      ])
    ).toBe(false);
  });
});

describe('lineCorrection (UC-POS-010 A1, E8, E11)', () => {
  const own = {
    amount: 100_000,
    credited: 100_000,
    depositDate: '2026-11-28',
    bankAccountId: A,
    corrected: false,
    reconciled: false,
    barred: null
  } as const;

  it("refuses the session's cashier and the deposit's author first (E5)", () => {
    expect(lineCorrection(90_000, A, { ...own, barred: 'CASHIER' })).toEqual({ problem: 'CASHIER' });
    expect(lineCorrection(90_000, A, { ...own, barred: 'DEPOSIT_AUTHOR' })).toEqual({ problem: 'DEPOSIT_AUTHOR' });
  });

  it("proposes a shortage or an overage of the difference on the deposit's own account", () => {
    expect(lineCorrection(90_000, A, own)).toEqual({ kind: 'FALTANTE', amount: 10_000 });
    expect(lineCorrection(100_500, A, own)).toEqual({ kind: 'SOBRANTE', amount: 500 });
    expect(lineCorrection(100_000, A, own)).toEqual({ problem: 'EQUAL' });
    expect(lineCorrection(90_000, A, { ...own, corrected: true })).toEqual({ problem: 'CORRECTED' });
    expect(lineCorrection(90_000, A, { ...own, reconciled: true })).toEqual({ problem: 'RECONCILED' });
  });

  it("proposes another account for the line's amount on another account's statement", () => {
    const other = '0193c1a0-2b00-7a10-8c01-0000000000b2';
    expect(lineCorrection(100_000, other, own)).toEqual({ kind: 'OTRA_CUENTA', amount: 100_000 });
    expect(lineCorrection(100_001, other, own)).toEqual({ problem: 'ABOVE_CREDITED' });
    expect(lineCorrection(1, other, { ...own, credited: 0 })).toEqual({ problem: 'NOT_CREDITED' });
  });
});

describe('documentWindow (BR-TRE-015 for a document from a line)', () => {
  it('starts at the later of the window and the document, and ends at the window or today', () => {
    expect(documentWindow({ min: '2026-11-01', max: '2026-11-30' }, '2026-10-20')).toEqual({ min: '2026-11-01', max: '2026-11-30' });
    expect(documentWindow({ min: '2026-11-29', max: '2026-11-30' }, '2026-11-28')).toEqual({ min: '2026-11-29', max: '2026-11-30' });
    expect(documentWindow({ min: '2026-11-01', max: '2026-11-27' }, '2026-11-10')).toEqual({ min: '2026-11-10', max: '2026-11-27' });
    expect(documentWindow({ min: '2026-11-01', max: '2026-11-30' }, '2026-12-01')).toBeNull();
    expect(documentWindow({ min: '2026-11-28', max: '2026-11-27' }, '2026-11-10')).toBeNull();
  });
});

describe('returnCandidates (UC-SAL-011 A1)', () => {
  it("keeps the live cheque receipts of the line's amount", () => {
    const receipts = [
      { id: '1', amount: 1_400_000, form: 'CHEQUE', status: 'CONTABILIZADO' },
      { id: '2', amount: 1_400_000, form: 'TRANSFERENCIA', status: 'CONTABILIZADO' },
      { id: '3', amount: 1_400_000, form: 'CHEQUE', status: 'DEVUELTO' },
      { id: '4', amount: 1_399_999, form: 'CHEQUE', status: 'CONTABILIZADO' }
    ];
    expect(returnCandidates(receipts, -1_400_000).map((receipt) => receipt.id)).toEqual(['1']);
  });
});

describe('closeFigures (UC-TRE-013 step 1, E5, E6)', () => {
  const statement = {
    openingBalance: 1_000_000,
    linesTotal: -154_500,
    bookBalance: 1_050_000,
    outstanding: { bookDebits: 200_000, bookCredits: 150_000, bankCredits: 0, bankDebits: 4_500 }
  };

  it('shows the equation of TC-TRE-013-02: book less outstanding book items plus outstanding bank lines is the bank', () => {
    expect(closeFigures(statement, 845_500)).toEqual({
      opening: 1_000_000,
      linesTotal: -154_500,
      computed: 845_500,
      bookBalance: 1_050_000,
      outstandingBook: 50_000,
      outstandingBank: -4_500,
      adjustedBook: 995_500,
      linesDifference: 0,
      bookDifference: -150_000
    });
  });

  it('has no difference while nothing is typed, and no computed balance without an opening', () => {
    expect(closeFigures({ ...statement, openingBalance: null }, null)).toMatchObject({
      computed: null,
      linesDifference: null,
      bookDifference: null
    });
  });

  it('proposes the last running balance, else the opening plus the lines', () => {
    expect(proposedClosing({ lastBalance: 16_504_00, openingBalance: 0, linesTotal: 1 })).toBe(16_504_00);
    expect(proposedClosing({ lastBalance: null, openingBalance: 100, linesTotal: -40 })).toBe(60);
    expect(proposedClosing({ lastBalance: null, openingBalance: null, linesTotal: -40 })).toBeNull();
  });
});

describe('parseSignedMoney', () => {
  it('reads a signed amount into cents', () => {
    expect(parseSignedMoney('16,504.00')).toBe(1_650_400);
    expect(parseSignedMoney('-45.5')).toBe(-4550);
    expect(parseSignedMoney('Q 0.07')).toBe(7);
    expect(parseSignedMoney('0')).toBe(0);
    expect(parseSignedMoney('1.234')).toBeNull();
    expect(parseSignedMoney('')).toBeNull();
    expect(parseSignedMoney('-')).toBeNull();
  });

  it('takes a thousands separator only between groups of three digits (security review LOW-3)', () => {
    expect(parseSignedMoney('1,500.00')).toBe(150_000);
    expect(parseSignedMoney('-12,345,678.90')).toBe(-1_234_567_890);
    expect(parseSignedMoney('1,50')).toBeNull();
    expect(parseSignedMoney('1,5000')).toBeNull();
    expect(parseSignedMoney('1234,567')).toBeNull();
    expect(parseSignedMoney(',500')).toBeNull();
  });
});

describe('periods (UC-TRE-009 step 1, E2)', () => {
  it('proposes the month after the latest statement, never after the current month', () => {
    expect(defaultImportPeriod(null, '2026-11-27')).toEqual({ year: 2026, month: 11 });
    expect(defaultImportPeriod({ year: 2026, month: 10 }, '2026-11-27')).toEqual({ year: 2026, month: 11 });
    expect(defaultImportPeriod({ year: 2026, month: 11 }, '2026-11-27')).toEqual({ year: 2026, month: 11 });
    expect(defaultImportPeriod({ year: 2026, month: 12 }, '2027-01-03')).toEqual({ year: 2027, month: 1 });
  });

  it('lists the months from January 2026, newest first, and knows month ends', () => {
    const periods = importablePeriods('2026-03-15');
    expect(periods).toEqual([
      { year: 2026, month: 3 },
      { year: 2026, month: 2 },
      { year: 2026, month: 1 }
    ]);
    expect(monthEnd({ year: 2026, month: 2 })).toBe('2026-02-28');
    expect(monthEnd({ year: 2028, month: 2 })).toBe('2028-02-29');
  });

  it('dates a document from a line between the line and the month end or today; a carried line from the month start', () => {
    const november = { year: 2026, month: 11 };
    expect(lineDateWindow({ date: '2026-11-05' }, november, '2026-12-03')).toEqual({ min: '2026-11-05', max: '2026-11-30' });
    expect(lineDateWindow({ date: '2026-10-20' }, november, '2026-12-03')).toEqual({ min: '2026-11-01', max: '2026-11-30' });
    // BR-TRE-015 (the user's decision of 2026-11-27): never after today; a line dated after today leaves the window empty.
    expect(lineDateWindow({ date: '2026-11-05' }, november, '2026-11-27')).toEqual({ min: '2026-11-05', max: '2026-11-27' });
    expect(lineDateWindow({ date: '2026-11-28' }, november, '2026-11-27')).toEqual({ min: '2026-11-28', max: '2026-11-27' });
    expect(lineWindowEmpty(lineDateWindow({ date: '2026-11-28' }, november, '2026-11-27'))).toBe(true);
    expect(lineWindowEmpty(lineDateWindow({ date: '2026-11-27' }, november, '2026-11-27'))).toBe(false);
  });

  it('offers the kinds the sign allows (UC-TRE-012 E3)', () => {
    expect(lineKinds(4500)).toEqual(['DEPOSITO', 'NOTA_CREDITO_BANCARIA']);
    expect(lineKinds(-4500)).toEqual(['NOTA_DEBITO_BANCARIA', 'TRANSFERENCIA']);
  });
});

describe('the lists in the URL', () => {
  it('reads the statements list, leaving out what the API would refuse', () => {
    expect(statementListQuery({ cuenta: A, anio: '2026', estado: 'CERRADO', orden: 'bankAccount', pagina: '2' }, '2026-11-27', 50)).toEqual(
      {
        bankAccountId: A,
        year: 2026,
        status: ['CERRADO'],
        sort: 'bankAccount',
        page: 2,
        size: 50
      }
    );
    expect(statementListQuery({ cuenta: 'x', anio: '2025', estado: 'OTRO', orden: 'closingBalance' }, '2026-11-27', 50)).toEqual({
      sort: '-period',
      page: 1,
      size: 50
    });
  });

  it('reads the settlements list', () => {
    expect(settlementListQuery({ procesador: ' Visa ', estado: 'ANULADA', desde: '2026-11-10', hasta: '2026-11-01' }, 50)).toEqual({
      processor: 'Visa',
      status: ['ANULADA'],
      from: '2026-11-10',
      sort: '-date',
      page: 1,
      size: 50
    });
  });

  it('reads the view of the statement page', () => {
    expect(viewOf('conciliadas')).toBe('conciliadas');
    expect(viewOf('otra')).toBe('pendientes');
    expect(viewOf(undefined)).toBe('pendientes');
  });
});

describe('reconciliationError', () => {
  it('says a line or item refusal by its reason, and a state refusal by its state', () => {
    expect(reconciliationError({ code: 'TRE_LINE_STATUS_INVALID', params: { reason: 'MATCHED', lineId: A } }).key).toBe(
      'treasury.errors.TRE_LINE_STATUS_INVALID.MATCHED'
    );
    expect(reconciliationError({ code: 'TRE_MATCH_ITEM_INVALID', params: { reason: 'AFTER_MONTH' } }).key).toBe(
      'treasury.errors.TRE_MATCH_ITEM_INVALID.AFTER_MONTH'
    );
    expect(reconciliationError({ code: 'TRE_STATEMENT_STATUS_INVALID', params: { status: 'CERRADO' } }).key).toBe(
      'treasury.errors.TRE_STATEMENT_STATUS_INVALID.CERRADO'
    );
  });

  it('formats money, months, lines and entry lists for the text', () => {
    expect(reconciliationError({ code: 'TRE_MATCH_UNBALANCED', params: { linesTotal: -849600, itemsTotal: -849599 } })).toEqual({
      key: 'treasury.errors.TRE_MATCH_UNBALANCED',
      params: { linesTotal: '-8,496.00', itemsTotal: '-8,495.99' }
    });
    expect(reconciliationError({ code: 'TRE_STATEMENT_PREVIOUS_OPEN', params: { month: 10, year: 2026 } }).params).toEqual({
      month: '10',
      year: 2026
    });
    expect(reconciliationError({ code: 'TRE_STATEMENT_BALANCE_CHAIN', params: { index: 1, expected: 100, balance: 200 } }).params).toEqual({
      index: 2,
      expected: '1.00',
      balance: '2.00'
    });
    expect(reconciliationError({ code: 'TRE_RECONCILIATION_MATCH_VOIDED', params: { entries: ['EG-1', 'EG-2'] } }).params).toEqual({
      entries: 'EG-1, EG-2'
    });
  });

  it('falls back to the code of core', () => {
    expect(reconciliationError({ code: 'VERSION_CONFLICT', params: {} }).key).toBe('core.errors.VERSION_CONFLICT');
  });
});

describe('matchGroups (UC-TRE-019 "Conciliadas")', () => {
  const ref = (id: string) => ({ id, statementId: 'S11', year: 2026, month: 11 });
  const line = (id: string, date: string, amount: number, match: string | null) =>
    ({ id, statementId: 'S11', date, amount, match: match ? ref(match) : null }) as never;
  const item = (entryId: string, date: string, amount: number, match: string, entryStatus = 'POSTED') =>
    ({ entryId, lineNo: 1, date, amount, entryStatus, match: ref(match) }) as never;

  it("puts each match's lines beside its items, by date, and marks a voided item", () => {
    const groups = matchGroups(
      [line('l2', '2026-11-10', 300000, 'M2'), line('l1', '2026-11-05', -849600, 'M1'), line('l3', '2026-11-12', 1, null)],
      [item('e1', '2026-11-02', -849600, 'M1', 'VOIDED'), item('e2', '2026-11-09', 100000, 'M2'), item('e3', '2026-11-09', 200000, 'M2')]
    );
    expect(groups.map((g) => [g.matchId, g.lines.length, g.items.length, g.total, g.voided])).toEqual([
      ['M1', 1, 1, -849600, true],
      ['M2', 1, 2, 300000, false]
    ]);
  });

  it('totals a match by its items while none of its lines is on screen', () => {
    expect(matchGroups([], [item('e1', '2026-11-02', -20000, 'M3')])[0].total).toBe(-20000);
  });

  it('tells a match of book items alone (A5) from a line of an earlier month by its total of zero', () => {
    const [alone] = matchGroups([], [item('e1', '2026-11-02', 100000, 'M4'), item('e2', '2026-11-20', -100000, 'M4')]);
    expect(alone).toMatchObject({ itemsAlone: true, total: 0 });
    const [carried] = matchGroups([], [item('e3', '2026-11-02', 50000, 'M5'), item('e4', '2026-11-03', 20000, 'M5')]);
    expect(carried.itemsAlone).toBe(false);
  });
});

describe('suggestionReason (UC-TRE-022, parity-10a P6 and P7)', () => {
  it('names the reference, exact or partial', () => {
    expect(suggestionReason({ reason: 'REFERENCE', days: -3 })).toEqual({ key: 'treasury.suggestionReason.REFERENCE', params: {} });
    expect(suggestionReason({ reason: 'REFERENCE_PARTIAL', days: 0 }).key).toBe('treasury.suggestionReason.REFERENCE_PARTIAL');
  });

  it('says the day, one day or the days, and the direction', () => {
    expect(suggestionReason({ reason: 'DATE', days: 0 }).key).toBe('treasury.suggestionReason.DATE_SAME');
    expect(suggestionReason({ reason: 'DATE', days: -1 })).toEqual({
      key: 'treasury.suggestionReason.DATE_BEFORE_ONE',
      params: { days: 1 }
    });
    expect(suggestionReason({ reason: 'DATE', days: 1 }).key).toBe('treasury.suggestionReason.DATE_AFTER_ONE');
    expect(suggestionReason({ reason: 'DATE', days: -19 })).toEqual({ key: 'treasury.suggestionReason.DATE_BEFORE', params: { days: 19 } });
    expect(suggestionReason({ reason: 'DATE', days: 4 })).toEqual({ key: 'treasury.suggestionReason.DATE_AFTER', params: { days: 4 } });
  });
});

describe('an advance refund from a statement line (UC-PAY-033 A1, slice 14c-1 stage d)', () => {
  it('offers the paid advances whose balance holds the line, from the later of the advance and its payment', () => {
    const paid = { status: 'PAGADO', balance: 50_000 };
    expect(refundCandidates([paid, { status: 'PAGADO', balance: 49_999 }, { status: 'CANCELADO', balance: 90_000 }], 50_000)).toEqual([
      paid
    ]);
    expect(refundCandidates([paid], -50_000)).toEqual([]);
    expect(
      refundFloor({
        advanceDate: '2026-12-01',
        payments: [
          { status: 'RECHAZADO', paymentDate: '2026-12-09' },
          { status: 'CONTABILIZADO', paymentDate: '2026-12-04' }
        ]
      })
    ).toBe('2026-12-04');
    expect(refundFloor({ advanceDate: '2026-12-01', payments: null })).toBe('2026-12-01');
  });

  it("treats a refund and its payment, which head no chain, as items that need bank.approve, and says the server's 403 so", () => {
    expect(
      oneChain([
        { entryId: 'refund', chain: null },
        { entryId: 'payment', chain: null }
      ])
    ).toBe(false);
    expect(selectionOf([], [50_000, -50_000], { oneChain: false, approver: false }).problem).toBe('NEEDS_APPROVER');
    expect(reconciliationError({ code: 'AUTH_FORBIDDEN', params: { permission: 'bank.approve' } }).key).toBe(
      'treasury.selectionProblem.NEEDS_APPROVER'
    );
    expect(reconciliationError({ code: 'AUTH_FORBIDDEN', params: { permission: 'bank.reconcile' } }).key).not.toBe(
      'treasury.selectionProblem.NEEDS_APPROVER'
    );
  });
});

describe('the IVA a card processor withholds (UC-TRE-015, BR-TRE-014 as revised; slice 14f stage 4)', () => {
  it('suggests 15 % of the IVA inside the gross, half up (TC-TRE-015-11)', () => {
    expect(SETTLEMENT_VAT_WITHHOLDING_RATE_BP).toBe(1500);
    expect(vatInsideGross(1_250_000)).toBe(133_929);
    expect(suggestedSettlementVatWithheld(1_250_000)).toBe(20_089);
    expect(vatInsideGross(11_200)).toBe(1_200);
    expect(suggestedSettlementVatWithheld(11_200)).toBe(180);
    expect(suggestedSettlementVatWithheld(null)).toBeNull();
    expect(suggestedSettlementVatWithheld(0)).toBeNull();
  });

  it('takes the withholding out of the commission: net = gross − fee − IVA withheld', () => {
    expect(settlementFee(1_250_000, 1_186_161, 20_089)).toBe(43_750);
    expect(settlementFee(50_000, 49_000, 1_000)).toBe(0);
    expect(settlementFee(10_000, 9_500)).toBe(500);
    expect(settlementFee(10_000, 9_500, 600)).toBe(-100);
    expect(settlementFee(null, 9_500, 100)).toBeNull();
  });
});

describe('matchPairing (the key of one match, GEN-10)', () => {
  const items = [
    { entryId: 'e1', lineNo: 1 },
    { entryId: 'e2', lineNo: 2 }
  ];

  it('is the same for the same lines and items picked in another order', () => {
    expect(matchPairing(['b', 'a'], [items[1], items[0]])).toBe(matchPairing(['a', 'b'], items));
  });

  it('differs when a line or an item differs', () => {
    expect(matchPairing(['a'], items)).not.toBe(matchPairing(['b'], items));
    expect(matchPairing(['a'], [items[0]])).not.toBe(matchPairing(['a'], [{ entryId: 'e1', lineNo: 2 }]));
  });
});
