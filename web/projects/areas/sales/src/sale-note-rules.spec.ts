import {
  type DraftNoteLine,
  type LineRoom,
  type NoteActors,
  type RoomSaleLine,
  addDays,
  annulmentFits,
  annulmentReturnsStock,
  cashNoteOffered,
  creditNoteOffered,
  creditTotal,
  debitBody,
  debitDueDate,
  debitNoteOffered,
  debitTotal,
  debitableLines,
  estimatedCredit,
  groupEntry,
  lineInputOf,
  linePath,
  lineProblem,
  lineRooms,
  noteBlockOf,
  goodsReferenceProblem,
  goodsReferenceRequired,
  noteBody,
  noteDateMax,
  noteDeadline,
  noteOffers,
  noteReasonsFor,
  noteSearchOf,
  noteSplit,
  noteTally,
  postingMoney,
  returnable,
  rowOfRefusal,
  saldoRefundOf,
  saleNoteListQuery,
  takesGoodsBack,
  voidBody,
  voidReferenceRequired,
  voidTermAdvice,
  pageNoteLines,
  pageNoteOf,
  standingNoteNumbers,
  windowClosed
} from './sale-note-rules';

const ID = '0193c1a0-2b00-7a10-8c01-000000000c02';

const GOODS: RoomSaleLine = { lineNo: 1, kind: 'PRODUCTO', quantity: 4000, net: 100_000 };
const SERVICE: RoomSaleLine = { lineNo: 2, kind: 'SERVICIO', quantity: 1000, net: 50_000 };

describe('saleNoteListQuery (UC-SAL-034)', () => {
  it('reads the URL, drops what the API would refuse and never sends from after to', () => {
    expect(saleNoteListQuery({}, 50)).toEqual({ sort: '-noteDate', page: 1, size: 50 });
    expect(
      saleNoteListQuery(
        {
          tipo: 'NCV',
          estado: 'PENDIENTE',
          venta: ID,
          cliente: ID,
          sucursal: ID,
          desde: '2026-12-01',
          hasta: '2026-12-31',
          q: ' NCV-2026 ',
          orden: 'total',
          pagina: '3'
        },
        50
      )
    ).toEqual({
      type: ['NCV'],
      status: ['PENDIENTE'],
      saleId: ID,
      customerId: ID,
      branchId: ID,
      from: '2026-12-01',
      to: '2026-12-31',
      q: 'NCV-2026',
      sort: 'total',
      page: 3,
      size: 50
    });
    expect(
      saleNoteListQuery({ tipo: 'X', estado: 'Y', venta: 'no', orden: 'color', desde: '2026-12-10', hasta: '2026-12-01' }, 50)
    ).toEqual({
      from: '2026-12-10',
      sort: '-noteDate',
      page: 1,
      size: 50
    });
  });

  it('cuts the search at 40 characters (E2)', () => {
    expect(noteSearchOf('x'.repeat(60))).toHaveLength(40);
    expect(noteSearchOf('   ')).toBeNull();
  });
});

describe('noteOffers (UC-SAL-038..041)', () => {
  const certified = {
    status: 'AUTORIZADA',
    createdBy: 'ana',
    authorisedBy: 'bea',
    voidableUntil: '2026-12-31',
    fel: { status: 'CERTIFICADO' }
  } as const;
  const pending = { status: 'PENDIENTE', createdBy: 'ana', authorisedBy: null, voidableUntil: null, fel: { status: null } } as const;
  const actors = (me: string | null, patch: Partial<NoteActors> = {}): NoteActors => ({
    me,
    canCreate: true,
    canAuthorize: true,
    canVoid: true,
    ...patch
  });

  it('offers the decision to an authoriser, barred for the requester (BR-APR-002)', () => {
    expect(noteOffers(pending, actors('bea'), '2026-12-12')).toMatchObject({ decide: true, decideBarred: false, withdraw: false });
    expect(noteOffers(pending, actors('ana'), '2026-12-12')).toMatchObject({ decide: true, decideBarred: true, withdraw: true });
    expect(noteOffers(pending, actors('bea', { canAuthorize: false }), '2026-12-12').decide).toBe(false);
  });

  it('offers the withdrawal only to the requester who holds sale_note.create', () => {
    expect(noteOffers(pending, actors('ana', { canCreate: false }), '2026-12-12').withdraw).toBe(false);
    expect(noteOffers(pending, actors('zoe'), '2026-12-12').withdraw).toBe(false);
  });

  it('offers the cancellation of a certified authorised note, barred for its requester and its authoriser (BR-APR-007)', () => {
    expect(noteOffers(certified, actors('zoe'), '2026-12-12')).toMatchObject({ void: true, voidBarred: false, voidWindowClosed: false });
    expect(noteOffers(certified, actors('ana'), '2026-12-12').voidBarred).toBe(true);
    expect(noteOffers(certified, actors('bea'), '2026-12-12').voidBarred).toBe(true);
    expect(noteOffers(certified, actors('zoe', { canVoid: false }), '2026-12-12').void).toBe(false);
    expect(noteOffers({ ...certified, fel: { status: 'PENDIENTE' } }, actors('zoe'), '2026-12-12').void).toBe(false);
  });

  it('says the month is over after voidableUntil (BR-SAL-043)', () => {
    expect(noteOffers(certified, actors('zoe'), '2026-12-31').voidWindowClosed).toBe(false);
    expect(noteOffers(certified, actors('zoe'), '2027-01-01').voidWindowClosed).toBe(true);
  });
});

describe('the window (BR-TAX-003)', () => {
  it('adds days across a month and a year end', () => {
    expect(addDays('2026-12-12', 60)).toBe('2027-02-10');
    expect(addDays('2026-01-31', 1)).toBe('2026-02-01');
  });

  it('dates a note at most today and at most 60 days after its sale', () => {
    expect(noteDeadline('2026-10-01')).toBe('2026-11-30');
    expect(noteDateMax('2026-12-01', '2026-12-12')).toBe('2026-12-12');
    expect(noteDateMax('2026-09-01', '2026-12-12')).toBe('2026-10-31');
    expect(windowClosed('2026-10-01', '2026-11-30')).toBe(false);
    expect(windowClosed('2026-10-01', '2026-12-01')).toBe(true);
  });
});

describe('creditNoteOffered (UC-SAL-036 E3, E4)', () => {
  const sale = {
    status: 'EMITIDA',
    felStatus: 'CERTIFICADO',
    condition: 'CREDITO',
    kind: 'VENTA',
    assetSale: false,
    advanceApplied: 0,
    advanceBalance: null,
    creditNoteAvailable: 1000,
    receiver: { idKind: 'NIT' }
  } as const;

  it('offers a certified credit sale with something left to credit to a holder of sale_note.create', () => {
    expect(creditNoteOffered(sale, true)).toBe(true);
    expect(creditNoteOffered(sale, false)).toBe(false);
  });

  it('offers a paid sale too: what counts is what can still be credited, never the balance (BR-SAL-050)', () => {
    expect(creditNoteOffered({ ...sale, balance: 0 } as never, true)).toBe(true);
  });

  it('does not offer a cash sale, an advance, an asset sale, a voided or an uncertified one, or a fully credited one', () => {
    expect(creditNoteOffered({ ...sale, condition: 'CONTADO' }, true)).toBe(false);
    expect(creditNoteOffered({ ...sale, kind: 'ANTICIPO' }, true)).toBe(false);
    expect(creditNoteOffered({ ...sale, assetSale: true }, true)).toBe(false);
    expect(creditNoteOffered({ ...sale, status: 'ANULADA' }, true)).toBe(false);
    expect(creditNoteOffered({ ...sale, felStatus: 'PENDIENTE' }, true)).toBe(false);
    expect(creditNoteOffered({ ...sale, creditNoteAvailable: 0 }, true)).toBe(false);
    expect(creditNoteOffered({ ...sale, creditNoteAvailable: null }, true)).toBe(false);
  });

  it('offers none on a sale to the consumer final (V344:R-74)', () => {
    expect(creditNoteOffered({ ...sale, receiver: { idKind: 'CF' } }, true)).toBe(false);
  });
});

describe('noteBlockOf (UC-SAL-036 E3, V344 N-107)', () => {
  const sale = {
    status: 'EMITIDA',
    felStatus: 'CERTIFICADO',
    condition: 'CREDITO',
    kind: 'VENTA',
    assetSale: false,
    advanceApplied: 0,
    advanceBalance: null,
    creditNoteAvailable: 1000,
    receiver: { idKind: 'NIT' }
  } as const;

  it('says why a sale takes no note, or nothing', () => {
    expect(noteBlockOf(sale, 'NCV')).toBeNull();
    expect(noteBlockOf(sale, 'NDV')).toBeNull();
    expect(noteBlockOf({ ...sale, assetSale: true }, 'NCV')).toBe('ASSET_SALE');
    expect(noteBlockOf({ ...sale, advanceApplied: 1 }, 'NCV')).toBe('ADVANCE');
    expect(noteBlockOf({ ...sale, kind: 'ANTICIPO', condition: 'CONTADO', advanceBalance: 10 }, 'NCV')).toBeNull();
    expect(noteBlockOf({ ...sale, kind: 'ANTICIPO', condition: 'CONTADO', advanceBalance: 0 }, 'NCV')).toBe('NOTHING_LEFT');
    expect(noteBlockOf({ ...sale, kind: 'ANTICIPO' }, 'NDV')).toBe('ADVANCE');
    expect(noteBlockOf({ ...sale, felStatus: 'RECHAZADO', status: 'ANULADA' }, 'NCV')).toBe('REJECTED');
    expect(noteBlockOf({ ...sale, status: 'ANULADA', felStatus: 'ANULADO' }, 'NCV')).toBe('ANNULLED');
    expect(noteBlockOf({ ...sale, felStatus: 'PENDIENTE' }, 'NDV')).toBe('NOT_CERTIFIED');
    expect(noteBlockOf({ ...sale, receiver: { idKind: 'CF' } }, 'NCV')).toBe('FINAL_CONSUMER');
    expect(noteBlockOf({ ...sale, creditNoteAvailable: 0 }, 'NCV')).toBe('NOTHING_LEFT');
    expect(noteBlockOf({ ...sale, creditNoteAvailable: 0 }, 'NDV')).toBeNull();
  });
});

describe('the whole return and the live figures (V344 N-109)', () => {
  const rooms = lineRooms([GOODS, SERVICE], [{ status: 'PENDIENTE', lines: [{ saleLineNo: 1, amount: 25_000, quantityReturned: 1000 }] }]);

  it('fills the goods with units and money still to take back, never a service', () => {
    expect(rooms.map(returnable)).toEqual([true, false]);
    expect(returnable({ ...rooms[0], availableQuantity: 0 })).toBe(false);
    expect(returnable({ ...rooms[0], availableAmount: 0 })).toBe(false);
  });

  it('counts the lines, the units of goods and the credit of what is typed', () => {
    const drafts: DraftNoteLine[] = [
      { saleLineNo: 1, kind: 'PRODUCTO', quantity: 2500, amount: null },
      { saleLineNo: 2, kind: 'SERVICIO', quantity: null, amount: 10_000 }
    ];
    expect(noteTally(rooms, 'DEVOLUCION', drafts)).toEqual({ lines: 2, units: 2500, total: 62_500 + 10_000 });
    expect(noteTally(rooms, 'DESCUENTO', drafts)).toEqual({ lines: 1, units: 0, total: 10_000 });
    expect(noteTally(rooms, 'ANULACION', [])).toEqual({ lines: 2, units: 3000, total: 125_000 });
    expect(noteTally(rooms, 'DEVOLUCION', [])).toEqual({ lines: 0, units: 0, total: 0 });
  });
});

describe('a note past its void term (UC-SAL-041)', () => {
  const sale = {
    saleDate: '2026-12-01',
    status: 'EMITIDA',
    felStatus: 'CERTIFICADO',
    condition: 'CREDITO',
    kind: 'VENTA',
    assetSale: false,
    advanceApplied: 0,
    advanceBalance: null,
    creditNoteAvailable: 1000,
    receiver: { idKind: 'NIT' }
  } as const;

  it('advises the opposite note while the 60 days of the sale run', () => {
    expect(voidTermAdvice({ type: 'NCV' }, sale, '2027-01-30')).toEqual({ other: 'NDV', deadline: '2027-01-30' });
    expect(voidTermAdvice({ type: 'NDV' }, sale, '2027-01-02')).toEqual({ other: 'NCV', deadline: '2027-01-30' });
    expect(voidTermAdvice({ type: 'NDV' }, { ...sale, condition: 'CONTADO' }, '2027-01-02')?.other).toBe('NCV');
  });

  it('gives no advice past the 60 days, to the consumer final or where the other note is not taken', () => {
    expect(voidTermAdvice({ type: 'NCV' }, sale, '2027-01-31')).toBeNull();
    expect(voidTermAdvice({ type: 'NCV' }, { ...sale, receiver: { idKind: 'CF' } }, '2027-01-02')).toBeNull();
    expect(voidTermAdvice({ type: 'NDV' }, { ...sale, receiver: { idKind: 'CF' } }, '2027-01-02')).toBeNull();
    expect(voidTermAdvice({ type: 'NCV' }, { ...sale, kind: 'ANTICIPO' }, '2027-01-02')).toBeNull();
    expect(voidTermAdvice({ type: 'NDV' }, { ...sale, creditNoteAvailable: 0 }, '2027-01-02')).toBeNull();
  });
});

describe('lineRooms (BR-SAL-044, BR-SAL-039)', () => {
  it('takes what the pending and authorised notes carry and nothing of the others', () => {
    const rooms = lineRooms(
      [GOODS, SERVICE],
      [
        { status: 'AUTORIZADA', lines: [{ saleLineNo: 1, amount: 25_000, quantityReturned: 1000 }] },
        {
          status: 'PENDIENTE',
          lines: [
            { saleLineNo: 1, amount: 25_000, quantityReturned: 1000 },
            { saleLineNo: 2, amount: 10_000, quantityReturned: 0 }
          ]
        },
        { status: 'RECHAZADA', lines: [{ saleLineNo: 1, amount: 99_000, quantityReturned: 4000 }] },
        { status: 'RETIRADA', lines: [{ saleLineNo: 2, amount: 40_000, quantityReturned: 0 }] },
        { status: 'ANULADA', lines: [{ saleLineNo: 2, amount: 40_000, quantityReturned: 0 }] }
      ]
    );
    expect(rooms[0]).toMatchObject({ takenAmount: 50_000, takenQuantity: 2000, availableAmount: 50_000, availableQuantity: 2000 });
    expect(rooms[1]).toMatchObject({ takenAmount: 10_000, takenQuantity: 0, availableAmount: 40_000, availableQuantity: 1000 });
  });

  it('gives a debit note no room: it raises what is owed and takes nothing from a line', () => {
    const [room] = lineRooms(
      [SERVICE],
      [{ type: 'NDV', status: 'AUTORIZADA', lines: [{ saleLineNo: 2, amount: 20_000, quantityReturned: 0 }] }]
    );
    expect(room).toMatchObject({ takenAmount: 0, availableAmount: 50_000 });
  });

  it('never goes below zero', () => {
    const [room] = lineRooms([SERVICE], [{ status: 'AUTORIZADA', lines: [{ saleLineNo: 2, amount: 60_000, quantityReturned: 0 }] }]);
    expect(room.availableAmount).toBe(0);
  });
});

describe('noteSplit (BR-SAL-050)', () => {
  it('lowers the balance first and owes the customer what was already paid', () => {
    expect(noteSplit(30_000, 90_000)).toEqual({ lowers: 30_000, owed: 0 });
    expect(noteSplit(30_000, 10_000)).toEqual({ lowers: 10_000, owed: 20_000 });
    expect(noteSplit(30_000, 0)).toEqual({ lowers: 0, owed: 30_000 });
  });
});

describe('estimatedCredit (UC-SAL-036)', () => {
  const room = { net: 100_000, quantity: 4000, availableAmount: 100_000 };

  it('is the line net over the quantity sold, to the cent, in integers', () => {
    expect(estimatedCredit(room, 1000)).toBe(25_000);
    expect(estimatedCredit(room, 1500)).toBe(37_500);
    expect(estimatedCredit({ net: 10_000, quantity: 3000, availableAmount: 10_000 }, 1000)).toBe(3333);
    expect(estimatedCredit({ net: 10_000, quantity: 3000, availableAmount: 10_000 }, 2000)).toBe(6667);
  });

  it('is capped by the room and is zero for nothing returned', () => {
    expect(estimatedCredit({ ...room, availableAmount: 30_000 }, 4000)).toBe(30_000);
    expect(estimatedCredit(room, 0)).toBe(0);
    // The whole of what is left credits what is left, as the server does (the cash refund's co-signature binds the total).
    expect(estimatedCredit({ net: 10_000, quantity: 3000, availableAmount: 6_666, availableQuantity: 2000 }, 2000)).toBe(6_666);
    expect(estimatedCredit({ net: 100_000, quantity: 0, availableAmount: 100_000 }, 1000)).toBe(0);
  });

  it('holds past the float range of the product', () => {
    expect(
      estimatedCredit({ net: 1_000_000_000_000, quantity: 999_999_999_999, availableAmount: 1_000_000_000_000 }, 999_999_999_999)
    ).toBe(1_000_000_000_000);
  });
});

describe('what happened to the goods (UC-SAL-036 E11, BR-SAL-039)', () => {
  const rooms = lineRooms([GOODS, SERVICE], []);
  const typed = (quantity: number | null, amount: number | null): DraftNoteLine[] => [
    { saleLineNo: 1, kind: 'PRODUCTO', quantity, amount: null },
    { saleLineNo: 2, kind: 'SERVICIO', quantity: null, amount }
  ];

  it('asks when a return types a quantity, never for a service, a discount or an error', () => {
    expect(takesGoodsBack(rooms, 'DEVOLUCION', typed(1000, null))).toBe(true);
    expect(takesGoodsBack(rooms, 'DEVOLUCION', typed(null, 5000))).toBe(false);
    expect(takesGoodsBack(rooms, 'DEVOLUCION', typed(0, null))).toBe(false);
    expect(takesGoodsBack(rooms, 'DESCUENTO', typed(1000, 5000))).toBe(false);
    expect(takesGoodsBack(rooms, 'ERROR', typed(1000, 5000))).toBe(false);
  });

  it('asks on an annulment only while goods are still to return', () => {
    expect(takesGoodsBack(rooms, 'ANULACION', [])).toBe(true);
    const returned = lineRooms(
      [GOODS, SERVICE],
      [{ status: 'AUTORIZADA', lines: [{ saleLineNo: 1, amount: 100_000, quantityReturned: 4000 }] }]
    );
    expect(takesGoodsBack(returned, 'ANULACION', [])).toBe(false);
    expect(takesGoodsBack(lineRooms([SERVICE], []), 'ANULACION', [])).toBe(false);
  });

  it('requires the receipt only for units the warehouse received, never on a cash refund at the till', () => {
    expect(goodsReferenceRequired('SALDO', 'RECIBIDA')).toBe(true);
    expect(goodsReferenceRequired('BANCO', 'RECIBIDA')).toBe(true);
    expect(goodsReferenceRequired('EFECTIVO', 'RECIBIDA')).toBe(false);
    for (const form of ['SALDO', 'BANCO', 'EFECTIVO'] as const) {
      expect(goodsReferenceRequired(form, 'NO_SALIO')).toBe(false);
      expect(goodsReferenceRequired(form, null)).toBe(false);
    }
  });

  it('takes a receipt of 3 to 80 characters, trimmed', () => {
    expect(goodsReferenceProblem('  ')).toBeNull();
    expect(goodsReferenceProblem(' AB ')).toBe('minlength');
    expect(goodsReferenceProblem(' ABC ')).toBeNull();
    expect(goodsReferenceProblem('x'.repeat(80))).toBeNull();
    expect(goodsReferenceProblem('x'.repeat(81))).toBe('maxlength');
  });
});

describe('what a void says of the goods (UC-SAL-004 E23, V344:N-103a)', () => {
  const atTill = { condition: 'CONTADO', cashSession: { id: 's1', number: 'CAJA-1', status: 'CERRADA' }, receivedIn: { kind: 'CASH' } };
  const required = (sale: object, outcome: string | null = 'RECIBIDA') =>
    voidReferenceRequired(sale as Parameters<typeof voidReferenceRequired>[0], outcome);

  it('asks no receipt of a cash sale counted in a session, open or closed', () => {
    expect(required(atTill)).toBe(false);
    expect(required({ ...atTill, cashSession: { ...atTill.cashSession, status: 'ABIERTA' } })).toBe(false);
  });

  it('asks it of a sale paid any other way, on credit or outside a session', () => {
    for (const kind of ['CARD', 'BANK_ACCOUNT', 'MIXED']) expect(required({ ...atTill, receivedIn: { kind } })).toBe(true);
    expect(required({ ...atTill, cashSession: null })).toBe(true);
    expect(required({ condition: 'CREDITO', cashSession: null, receivedIn: null })).toBe(true);
  });

  it('asks none when the goods never left or before an answer', () => {
    for (const outcome of ['NO_SALIO', 'CON_CLIENTE', null]) expect(required({ ...atTill, cashSession: null }, outcome)).toBe(false);
  });

  it('sends the goods only when they are asked about, and the receipt only when named', () => {
    expect(voidBody('Motivo')).toEqual({ reason: 'Motivo' });
    expect(voidBody('Motivo', { outcome: 'NO_SALIO', reference: '  ' })).toEqual({ reason: 'Motivo', goodsOutcome: 'NO_SALIO' });
    expect(voidBody('Motivo', { outcome: 'RECIBIDA', reference: ' REC-1 ' })).toEqual({
      reason: 'Motivo',
      goodsOutcome: 'RECIBIDA',
      goodsReference: 'REC-1'
    });
  });
});

describe('noteBody (UC-SAL-036)', () => {
  const header = { saleId: ID, reasonKind: 'DESCUENTO' as const, reason: '  Descuento pactado ', noteDate: '2026-12-10' };
  const drafts: DraftNoteLine[] = [
    { saleLineNo: 1, kind: 'PRODUCTO', quantity: 2500, amount: null },
    { saleLineNo: 2, kind: 'SERVICIO', quantity: null, amount: 20_000 },
    { saleLineNo: 3, kind: 'SERVICIO', quantity: null, amount: null }
  ];

  it('sends the amount of every line typed under DESCUENTO and ERROR, with the refund to the balance', () => {
    const { body, rows } = noteBody(header, [{ ...drafts[0], amount: 5000 }, drafts[1], drafts[2]]);
    expect(body).toEqual({
      saleId: ID,
      reasonKind: 'DESCUENTO',
      reason: 'Descuento pactado',
      noteDate: '2026-12-10',
      refundForm: 'SALDO',
      lines: [
        { saleLineNo: 1, amount: 5000 },
        { saleLineNo: 2, amount: 20_000 }
      ]
    });
    expect(rows).toEqual([0, 1]);
    expect(noteBody({ ...header, reasonKind: 'ERROR' }, [drafts[1]]).body.lines).toEqual([{ saleLineNo: 2, amount: 20_000 }]);
  });

  it('sends the quantity returned of a goods line and no amount under DEVOLUCION, the amount of a service line', () => {
    const { body, rows } = noteBody({ ...header, reasonKind: 'DEVOLUCION' }, [{ ...drafts[0], amount: 99 }, drafts[1], drafts[2]]);
    expect(body.lines).toEqual([
      { saleLineNo: 1, quantityReturned: 2500 },
      { saleLineNo: 2, amount: 20_000 }
    ]);
    expect(rows).toEqual([0, 1]);
  });

  it('sends no lines at all under ANULACION', () => {
    const { body, rows } = noteBody({ ...header, reasonKind: 'ANULACION' }, drafts);
    expect('lines' in body).toBe(false);
    expect(rows).toEqual([]);
    expect(body.refundForm).toBe('SALDO');
  });

  it('sends the co-signature of a cash refund and the account and reference of a bank refund (UC-SAL-036 A1, A2)', () => {
    const cash = noteBody({ ...header, refund: { form: 'EFECTIVO', coSignatureId: ID } }, [drafts[1]]).body;
    expect(cash.refundForm).toBe('EFECTIVO');
    expect(cash.coSignatureId).toBe(ID);
    expect(cash.bankAccountId).toBeUndefined();
    const bank = noteBody({ ...header, refund: { form: 'BANCO', bankAccountId: ID, reference: 'TRF-9002' } }, [drafts[1]]).body;
    expect(bank.refundForm).toBe('BANCO');
    expect(bank.bankAccountId).toBe(ID);
    expect(bank.reference).toBe('TRF-9002');
    expect(bank.coSignatureId).toBeUndefined();
  });

  it('sends what happened to the goods with the trimmed receipt, and neither when the note takes none back (UC-SAL-036 E11)', () => {
    const returned = { ...header, reasonKind: 'DEVOLUCION' as const };
    const { body } = noteBody({ ...returned, goods: { outcome: 'RECIBIDA', reference: '  RB-001 ' } }, [drafts[0]]);
    expect(body.goodsOutcome).toBe('RECIBIDA');
    expect(body.goodsReference).toBe('RB-001');
    const annulled = noteBody({ ...header, reasonKind: 'ANULACION', goods: { outcome: 'NO_SALIO', reference: 'ACTA-7' } }, drafts).body;
    expect([annulled.goodsOutcome, annulled.goodsReference]).toEqual(['NO_SALIO', 'ACTA-7']);
    const stayed = noteBody({ ...header, reasonKind: 'ANULACION', goods: { outcome: 'NO_SALIO', reference: '' } }, drafts).body;
    expect([stayed.goodsOutcome, 'goodsReference' in stayed]).toEqual(['NO_SALIO', false]);
    const till = noteBody({ ...returned, refund: { form: 'EFECTIVO' }, goods: { outcome: 'RECIBIDA', reference: '  ' } }, [drafts[0]]).body;
    expect(till.goodsOutcome).toBe('RECIBIDA');
    expect('goodsReference' in till).toBe(false);
    const none = noteBody(header, [drafts[1]]).body;
    expect('goodsOutcome' in none || 'goodsReference' in none).toBe(false);
  });

  it('offers a note on a live certified cash sale of goods or services (UC-SAL-036 A1, A2)', () => {
    const cashSale = {
      status: 'EMITIDA',
      felStatus: 'CERTIFICADO',
      condition: 'CONTADO',
      kind: 'VENTA',
      assetSale: false,
      advanceApplied: 0,
      advanceBalance: null,
      creditNoteAvailable: null,
      receiver: { idKind: 'NIT' }
    } as const;
    expect(cashNoteOffered(cashSale, true)).toBe(true);
    expect(cashNoteOffered(cashSale, false)).toBe(false);
    expect(cashNoteOffered({ ...cashSale, condition: 'CREDITO' }, true)).toBe(false);
    expect(cashNoteOffered({ ...cashSale, assetSale: true }, true)).toBe(false);
    expect(cashNoteOffered({ ...cashSale, felStatus: 'PENDIENTE' }, true)).toBe(false);
    // V344:R-74: the consumer final takes no note.
    expect(cashNoteOffered({ ...cashSale, receiver: { idKind: 'CF' } }, true)).toBe(false);
  });

  it("offers a note on a customer's advance, for an error or a discount only (UC-SAL-036 A3)", () => {
    const advance = {
      status: 'EMITIDA',
      felStatus: 'CERTIFICADO',
      condition: 'CONTADO',
      kind: 'ANTICIPO',
      assetSale: false,
      advanceApplied: 0,
      advanceBalance: 5_000,
      creditNoteAvailable: null,
      receiver: { idKind: 'NIT' }
    } as const;
    expect(cashNoteOffered(advance, true)).toBe(true);
    expect(noteReasonsFor('ANTICIPO')).toEqual(['DESCUENTO', 'ERROR']);
    expect(noteReasonsFor('VENTA')).toEqual(['DEVOLUCION', 'DESCUENTO', 'ERROR', 'ANULACION']);
    expect(noteReasonsFor(undefined)).toHaveLength(4);
  });

  it('leaves out a line with nothing or zero typed', () => {
    expect(noteBody(header, [{ saleLineNo: 1, kind: 'SERVICIO', quantity: null, amount: 0 }]).body.lines).toEqual([]);
  });
});

describe('lines of the form', () => {
  const rooms: LineRoom[] = lineRooms(
    [GOODS, SERVICE],
    [{ status: 'PENDIENTE', lines: [{ saleLineNo: 1, amount: 25_000, quantityReturned: 1000 }] }]
  );

  it('takes a quantity for goods under DEVOLUCION and an amount otherwise', () => {
    expect(lineInputOf('PRODUCTO', 'DEVOLUCION')).toBe('QUANTITY');
    expect(lineInputOf('PRODUCTO', 'DESCUENTO')).toBe('AMOUNT');
    expect(lineInputOf('SERVICIO', 'DEVOLUCION')).toBe('AMOUNT');
  });

  it('refuses a quantity above what is left to return and an amount above what is left to credit', () => {
    expect(lineProblem(rooms[0], 'DEVOLUCION', 3000, null)).toBeNull();
    expect(lineProblem(rooms[0], 'DEVOLUCION', 3001, null)).toEqual({ key: 'quantityAbove', available: 3000 });
    expect(lineProblem(rooms[0], 'DESCUENTO', null, 75_000)).toBeNull();
    expect(lineProblem(rooms[0], 'DESCUENTO', null, 75_001)).toEqual({ key: 'amountAbove', available: 75_000 });
    expect(lineProblem(rooms[1], 'DEVOLUCION', null, 50_001)).toEqual({ key: 'amountAbove', available: 50_000 });
    expect(lineProblem(rooms[1], 'DEVOLUCION', null, null)).toBeNull();
  });

  it('adds up the credit: goods at their estimate, amounts as typed, and an annulment at every line rest', () => {
    const drafts: DraftNoteLine[] = [
      { saleLineNo: 1, kind: 'PRODUCTO', quantity: 2000, amount: null },
      { saleLineNo: 2, kind: 'SERVICIO', quantity: null, amount: 12_345 }
    ];
    expect(creditTotal(rooms, 'DEVOLUCION', drafts)).toBe(50_000 + 12_345);
    expect(creditTotal(rooms, 'DESCUENTO', [{ ...drafts[0], amount: 1000 }, drafts[1]])).toBe(1000 + 12_345);
    expect(creditTotal(rooms, 'ANULACION', [])).toBe(75_000 + 50_000);
  });

  it('fits an annulment only when the open balance covers every rest (E7)', () => {
    expect(annulmentFits(rooms, 125_000)).toBe(true);
    expect(annulmentFits(rooms, 124_999)).toBe(false);
    expect(annulmentFits([], 100)).toBe(false);
  });

  it('says whether an annulment gives goods back to stock', () => {
    expect(annulmentReturnsStock(rooms)).toBe(true);
    expect(annulmentReturnsStock([rooms[1]])).toBe(false);
  });
});

describe('a refusal names its line', () => {
  it('finds the draft row by the sent index, else by the sale line number', () => {
    const drafts = [{ saleLineNo: 4 }, { saleLineNo: 7 }, { saleLineNo: 9 }];
    expect(rowOfRefusal([0, 2], drafts, { index: 1, line: 9 })).toBe(2);
    expect(rowOfRefusal([0, 2], drafts, { line: 7 })).toBe(1);
    expect(rowOfRefusal([], drafts, { available: 5 })).toBeNull();
    expect(rowOfRefusal([], drafts, { line: 99 })).toBeNull();
  });

  it('reads an API field path of a line', () => {
    expect(linePath('lines[2].amount')).toEqual({ index: 2, field: 'amount' });
    expect(linePath('reason')).toEqual({ index: null, field: 'reason' });
  });
});

describe('the debit note (UC-SAL-037, BR-SAL-041)', () => {
  const sale = {
    status: 'EMITIDA',
    felStatus: 'CERTIFICADO',
    condition: 'CREDITO',
    kind: 'VENTA',
    assetSale: false,
    advanceApplied: 0,
    advanceBalance: null,
    creditNoteAvailable: 1000,
    receiver: { idKind: 'NIT' }
  } as const;

  it('offers a certified sale, cash or credit, that is no advance, asset sale or consumer final', () => {
    expect(debitNoteOffered(sale, true)).toBe(true);
    expect(debitNoteOffered(sale, false)).toBe(false);
    expect(debitNoteOffered({ ...sale, kind: 'ANTICIPO' }, true)).toBe(false);
    expect(debitNoteOffered({ ...sale, assetSale: true }, true)).toBe(false);
    expect(debitNoteOffered({ ...sale, advanceApplied: 100 }, true)).toBe(false);
    expect(debitNoteOffered({ ...sale, receiver: { idKind: 'CF' } }, true)).toBe(false);
    expect(debitNoteOffered({ ...sale, felStatus: 'PENDIENTE' }, true)).toBe(false);
  });

  it('charges only the lines that carry a credit', () => {
    const lines = [
      { lineNo: 1, base: 8_929, vat: 1_071 },
      { lineNo: 2, base: 0, vat: 0 }
    ] as unknown as Parameters<typeof debitableLines>[0]['lines'];
    expect(debitableLines({ lines })).toEqual([{ lineNo: 1, net: 10_000 }]);
  });

  it('sends the lines with an amount, with their rows, and sums them', () => {
    const drafts = [
      { saleLineNo: 1, amount: 500 },
      { saleLineNo: 2, amount: null },
      { saleLineNo: 3, amount: 250 }
    ];
    const { body, rows } = debitBody({ saleId: ID, reasonKind: 'ERROR', reason: '  Precio mal digitado ', noteDate: '2026-12-01' }, drafts);
    expect(body).toEqual({
      saleId: ID,
      reasonKind: 'ERROR',
      reason: 'Precio mal digitado',
      noteDate: '2026-12-01',
      lines: [
        { saleLineNo: 1, amount: 500 },
        { saleLineNo: 3, amount: 250 }
      ]
    });
    expect(rows).toEqual([0, 2]);
    expect(debitTotal(drafts)).toBe(750);
  });

  it('is due on its date plus the customer credit days', () => {
    expect(debitDueDate('2026-12-01', 30)).toBe('2026-12-31');
    expect(debitDueDate('2026-12-01', 0)).toBe('2026-12-01');
  });
});

describe('what a note would post (V344 N-108)', () => {
  const line = (accountId: string, debit: number, credit: number) => ({
    accountId,
    accountCode: `4${accountId}`,
    accountName: `Cuenta ${accountId}`,
    debit,
    credit
  });

  it('sums the lines of one account and side, in the order each first appears', () => {
    const rows = groupEntry([line('a', 100, 0), line('b', 0, 30), line('a', 50, 0), line('a', 0, 20), line('b', 0, 100)]);
    expect(rows.map((row) => [row.accountId, row.debit, row.credit])).toEqual([
      ['a', 150, 0],
      ['b', 0, 130],
      ['a', 0, 20]
    ]);
    expect(groupEntry([])).toEqual([]);
  });

  it('shows the split of a refund to the balance, zero included', () => {
    expect(postingMoney({ balanceLowered: 0, refundOwed: 500, total: 500 }, 'SALDO')).toEqual({ kind: 'SPLIT', lowers: 0, owed: 500 });
  });

  it('shows what is paid back for a cash or bank refund, not two zeros', () => {
    expect(postingMoney({ balanceLowered: 0, refundOwed: 0, total: 500 }, 'EFECTIVO')).toEqual({
      kind: 'REFUND',
      form: 'EFECTIVO',
      amount: 500
    });
    expect(postingMoney({ balanceLowered: 0, refundOwed: 0, total: 500 }, 'BANCO')).toEqual({ kind: 'REFUND', form: 'BANCO', amount: 500 });
  });

  it('shows no split for a debit note nor when the refusal came before it', () => {
    expect(postingMoney({ total: 500 }, 'NINGUNO')).toEqual({ kind: 'NONE' });
    expect(postingMoney({ balanceLowered: null, refundOwed: null, total: 500 }, 'SALDO')).toEqual({ kind: 'NONE' });
  });

  it('names the refund of a credit sale by the split (BR-SAL-050)', () => {
    expect(saldoRefundOf(0, 1_000)).toBe('saldo');
    expect(saldoRefundOf(0, 0)).toBe('owed');
    expect(saldoRefundOf(500, 1_000)).toBe('saldo');
    expect(saldoRefundOf(1_000, 1_000)).toBe('saldo');
    expect(saldoRefundOf(1_500, 1_000)).toBe('both');
    expect(saldoRefundOf(500, 0)).toBe('owed');
  });

  it('sends the till refund without a co-signature to the preview', () => {
    const { body } = noteBody(
      {
        saleId: ID,
        reasonKind: 'ANULACION',
        reason: 'Devolvió todo',
        noteDate: '2026-12-01',
        refund: { form: 'EFECTIVO' }
      },
      []
    );
    expect(body.refundForm).toBe('EFECTIVO');
    expect('coSignatureId' in body).toBe(false);
  });
});

describe('the note buttons of a sale page (V344 N-110)', () => {
  const sale = {
    status: 'EMITIDA' as const,
    felStatus: 'CERTIFICADO' as const,
    condition: 'CREDITO' as const,
    kind: 'VENTA' as const,
    assetSale: false,
    advanceApplied: 0,
    advanceBalance: null,
    creditNoteAvailable: 10_000,
    receiver: { idKind: 'NIT' as const },
    saleDate: '2026-12-01'
  };
  const TODAY = '2026-12-10';
  const note = (other: Partial<Parameters<typeof pageNoteOf>[0]>, type: 'NCV' | 'NDV', today = TODAY) =>
    pageNoteOf({ ...sale, ...other }, type, true, today);
  const lines = (other: Partial<Parameters<typeof pageNoteOf>[0]>, today = TODAY) =>
    pageNoteLines(note(other, 'NCV', today), note(other, 'NDV', today));
  const blocked = (block: string) => ({ state: 'blocked', block });

  it('offers both on a certified sale, and says nothing', () => {
    expect(note({}, 'NCV')).toEqual({ state: 'ready', late: false });
    expect(note({}, 'NDV')).toEqual({ state: 'ready', late: false });
    expect(lines({})).toEqual([]);
  });

  it('hides them without the permission, for the consumer final and on an annulled or rejected sale', () => {
    expect(pageNoteOf(sale, 'NCV', false, TODAY)).toEqual({ state: 'hidden' });
    for (const other of [
      { receiver: { idKind: 'CF' as const } },
      { status: 'ANULADA' as const, felStatus: 'ANULADO' as const },
      { status: 'ANULADA' as const, felStatus: 'RECHAZADO' as const }
    ]) {
      expect(note(other, 'NCV')).toEqual({ state: 'hidden' });
      expect(note(other, 'NDV')).toEqual({ state: 'hidden' });
    }
  });

  it('disables both with one reason: not certified, being voided, an asset sale, a sale that applied advances', () => {
    expect(note({ felStatus: 'PENDIENTE' }, 'NCV')).toEqual(blocked('NOT_CERTIFIED'));
    expect(lines({ felStatus: 'PENDIENTE' })).toEqual([{ what: 'both', reason: 'NOT_CERTIFIED' }]);
    expect(note({ felStatus: 'ANULACION_PENDIENTE' }, 'NCV')).toEqual(blocked('VOIDING'));
    // Said once by the page, for the void too.
    expect(lines({ felStatus: 'ANULACION_PENDIENTE', assetSale: true })).toEqual([]);
    expect(lines({ assetSale: true })).toEqual([{ what: 'both', reason: 'ASSET_SALE' }]);
    expect(lines({ advanceApplied: 500 })).toEqual([{ what: 'both', reason: 'ADVANCE' }]);
    // The most final first: an asset sale that waits for the certifier says it is an asset sale.
    expect(lines({ assetSale: true, felStatus: 'PENDIENTE' })).toEqual([{ what: 'both', reason: 'ASSET_SALE' }]);
  });

  it('keeps the other note when one is out: an advance takes no debit note, a fully credited sale no credit note', () => {
    const advance = { kind: 'ANTICIPO' as const, condition: 'CONTADO' as const, advanceBalance: 500, creditNoteAvailable: null };
    expect(note(advance, 'NCV')).toEqual({ state: 'ready', late: false });
    expect(lines(advance)).toEqual([{ what: 'debit', reason: 'ADVANCE' }]);
    expect(lines({ ...advance, advanceBalance: 0 })).toEqual([
      { what: 'credit', reason: 'NOTHING_LEFT' },
      { what: 'debit', reason: 'ADVANCE' }
    ]);
    expect(lines({ creditNoteAvailable: 0 })).toEqual([{ what: 'credit', reason: 'NOTHING_LEFT' }]);
  });

  it('keeps them after the 60 days, which limit the note date and not the request (BR-TAX-003)', () => {
    const late = '2027-01-31';
    expect(note({}, 'NCV', '2027-01-30')).toEqual({ state: 'ready', late: false });
    expect(note({}, 'NCV', late)).toEqual({ state: 'ready', late: true });
    expect(lines({}, late)).toEqual([{ what: 'both', reason: 'LATE' }]);
    expect(lines({ creditNoteAvailable: 0 }, late)).toEqual([
      { what: 'credit', reason: 'NOTHING_LEFT' },
      { what: 'debit', reason: 'LATE' }
    ]);
  });

  it('counts the notes that keep a sale from being voided (E20)', () => {
    const list = [
      { number: 'A', status: 'AUTORIZADA' as const, stockKept: false },
      { number: 'B', status: 'ANULADA' as const, stockKept: true },
      { number: 'C', status: 'ANULADA' as const, stockKept: false },
      { number: 'D', status: 'PENDIENTE' as const, stockKept: false },
      { number: 'E', status: 'RECHAZADA' as const, stockKept: false }
    ];
    expect(standingNoteNumbers(list)).toEqual(['A', 'B']);
  });
});
