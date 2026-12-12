import {
  abonoSummary,
  customerNoteListQuery,
  customerNoteOffers,
  feeRequestBody,
  minimumNoteDate,
  noteApplicationPath,
  noteRequestBody,
  rowOfApplication,
  sortDocuments,
  spreadOverDocuments
} from './customer-note-rules';

const ID = '0193c1a0-2b00-7a10-8c01-000000000c02';

describe('customerNoteListQuery (UC-SAL-027)', () => {
  it('reads the URL, drops what the API would refuse and never sends from after to', () => {
    expect(customerNoteListQuery({}, 50)).toEqual({ sort: '-noteDate', page: 1, size: 50 });
    expect(
      customerNoteListQuery(
        {
          estado: 'PENDIENTE',
          tipo: 'ABONO',
          cliente: ID,
          desde: '2026-12-01',
          hasta: '2026-12-31',
          q: ' NRC-2026 ',
          orden: '-amount',
          pagina: '2'
        },
        50
      )
    ).toEqual({
      status: ['PENDIENTE'],
      kind: 'ABONO',
      customerId: ID,
      from: '2026-12-01',
      to: '2026-12-31',
      q: 'NRC-2026',
      sort: '-amount',
      page: 2,
      size: 50
    });
    expect(
      customerNoteListQuery({ estado: 'X', tipo: 'Y', cliente: 'no', orden: 'color', desde: '2026-12-10', hasta: '2026-12-01' }, 50)
    ).toEqual({
      from: '2026-12-10',
      sort: '-noteDate',
      page: 1,
      size: 50
    });
  });
});

describe('customerNoteOffers (UC-SAL-030..033)', () => {
  const round = { requestedBy: { id: 'ana' }, decidedBy: { id: 'bea' } };
  const actors = (me: string | null, canCreate = true, canApprove = true) => ({ me, canCreate, canApprove });

  it('offers the decision to an approver, barred for the requester (BR-APR-002)', () => {
    expect(customerNoteOffers({ status: 'PENDIENTE', round }, actors('bea'))).toMatchObject({
      decide: true,
      decideBarred: false,
      withdraw: false
    });
    expect(customerNoteOffers({ status: 'PENDIENTE', round }, actors('ana'))).toMatchObject({
      decide: true,
      decideBarred: true,
      withdraw: true
    });
    expect(customerNoteOffers({ status: 'PENDIENTE', round }, actors('bea', true, false)).decide).toBe(false);
  });

  it('offers the withdrawal to the requester alone', () => {
    expect(customerNoteOffers({ status: 'PENDIENTE', round }, actors('zoe')).withdraw).toBe(false);
    expect(customerNoteOffers({ status: 'PENDIENTE', round }, actors('ana', false)).withdraw).toBe(false);
    expect(customerNoteOffers({ status: 'CONTABILIZADA', round }, actors('ana')).withdraw).toBe(false);
  });

  it('offers the void of a posted note, barred for its requester and its approver (BR-APR-007)', () => {
    expect(customerNoteOffers({ status: 'CONTABILIZADA', round }, actors('zoe'))).toMatchObject({
      void: true,
      voidBarred: false,
      decide: false
    });
    expect(customerNoteOffers({ status: 'CONTABILIZADA', round }, actors('ana')).voidBarred).toBe(true);
    expect(customerNoteOffers({ status: 'CONTABILIZADA', round }, actors('bea')).voidBarred).toBe(true);
    expect(customerNoteOffers({ status: 'CONTABILIZADA', round }, actors('zoe', true, false)).void).toBe(false);
    expect(customerNoteOffers({ status: 'RECHAZADA', round }, actors('zoe')).void).toBe(false);
  });
});

describe('the documents of an abono (UC-SAL-029)', () => {
  it('lists the oldest due date first, then by number', () => {
    const documents = [
      { number: 'VTA-2', dueDate: '2026-11-10' },
      { number: 'VTA-1', dueDate: '2026-11-10' },
      { number: 'NRC-9', dueDate: '2026-10-01' }
    ];
    expect(sortDocuments(documents).map((item) => item.number)).toEqual(['NRC-9', 'VTA-1', 'VTA-2']);
  });

  it('spreads the amount over the documents up to each balance, and says when they cannot hold it', () => {
    const documents = [{ balance: 50_000 }, { balance: 30_000 }, { balance: 20_000 }];
    expect(spreadOverDocuments(60_000, documents)).toEqual([50_000, 10_000, null]);
    expect(spreadOverDocuments(100_000, documents)).toEqual([50_000, 30_000, 20_000]);
    expect(spreadOverDocuments(100_001, documents)).toBeNull();
    expect(spreadOverDocuments(null, documents)).toBeNull();
    expect(spreadOverDocuments(0, documents)).toBeNull();
  });

  it('adds up what the lines apply and what is left of the amount', () => {
    expect(abonoSummary(50_000, [30_000, null, 20_000])).toEqual({ applied: 50_000, unapplied: 0, count: 2 });
    expect(abonoSummary(50_000, [30_000, 0])).toEqual({ applied: 30_000, unapplied: 20_000, count: 1 });
    expect(abonoSummary(null, [10_000])).toEqual({ applied: 10_000, unapplied: -10_000, count: 1 });
  });

  it('dates the abono not before any document it lowers', () => {
    expect(minimumNoteDate([])).toBe('2026-01-01');
    expect(minimumNoteDate(['2026-11-05', '2026-12-01', '2026-10-01'])).toBe('2026-12-01');
  });
});

describe('the request body (UC-SAL-029)', () => {
  const header = {
    kind: 'ABONO' as const,
    customerId: ID,
    noteDate: '2026-12-10',
    branchId: ID,
    costCenterId: null,
    businessLineId: ID,
    projectId: null,
    amount: 50_000,
    counterAccountId: ID,
    reason: ' Descuento pactado '
  };

  it('sends a cargo with no applications and only the dimensions it names', () => {
    const { body, rows } = noteRequestBody({ ...header, kind: 'CARGO' }, [{ document: { type: 'SALE', id: ID }, amount: 50_000 }]);
    expect(body).toEqual({
      kind: 'CARGO',
      customerId: ID,
      noteDate: '2026-12-10',
      branchId: ID,
      amount: 50_000,
      counterAccountId: ID,
      reason: 'Descuento pactado',
      businessLineId: ID
    });
    expect(rows).toEqual([]);
  });

  it('sends an abono with a sale as saleId and a cargo as customerNoteId, leaving out the lines with no amount', () => {
    const other = '0193c1a0-2b00-7a10-8c01-000000000c03';
    const { body, rows } = noteRequestBody(header, [
      { document: { type: 'SALE', id: ID }, amount: 30_000 },
      { document: { type: 'SALE', id: other }, amount: null },
      { document: { type: 'CUSTOMER_NOTE', id: other }, amount: 20_000 }
    ]);
    expect(body.applications).toEqual([
      { saleId: ID, amount: 30_000 },
      { customerNoteId: other, amount: 20_000 }
    ]);
    expect(rows).toEqual([0, 2]);
  });

  it('sends the fee case with the return and the movement and no customer, amount or counter account (A1)', () => {
    expect(feeRequestBody({ receiptReturnId: ID, bankMovementId: ID, noteDate: '2026-12-10', branchId: ID, reason: ' Comisión ' })).toEqual(
      {
        receiptReturnId: ID,
        bankMovementId: ID,
        noteDate: '2026-12-10',
        branchId: ID,
        reason: 'Comisión'
      }
    );
  });

  it('maps a refusal of an application to its row', () => {
    expect(noteApplicationPath('applications[1].amount')).toEqual({ index: 1, field: 'amount' });
    expect(noteApplicationPath('reason')).toEqual({ index: null, field: 'reason' });
    expect(rowOfApplication([0, 2], 2)).toBe(2);
    expect(rowOfApplication([0, 2], 1)).toBe(0);
    expect(rowOfApplication([0, 2], 5)).toBeNull();
    expect(rowOfApplication([0, 2], 'x')).toBeNull();
  });
});
