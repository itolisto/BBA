import type { OrderStepView, PurchaseOrderResponse } from '@bba/api';
import {
  REVISION_TRAY,
  actionsOf,
  approvalLevel,
  awaitingOf,
  canProposeRevision,
  changedRows,
  isTray,
  rejectedInvoices,
  revisedTotal,
  revisionActionsOf,
  revisionBody,
  draftBody,
  draftTotal,
  fieldPath,
  lineAmount,
  orderListQuery,
  packQuantity,
  quoteNeeded,
  statusFilterOf,
  timelineOf,
  trayOf
} from './order-rules';

const ME = '00000000-0000-7000-8000-00000000000a';
const OTHER = '00000000-0000-7000-8000-00000000000b';
const THIRD = '00000000-0000-7000-8000-00000000000c';

type Order = Pick<PurchaseOrderResponse, 'status' | 'approvalLevel' | 'creator' | 'round'>;

function order(fields: Partial<Order> = {}): Order {
  return { status: 'BORRADOR', approvalLevel: 1, creator: { id: ME, name: 'Yo' }, round: null, ...fields };
}

const holding =
  (...permissions: string[]) =>
  (permission: string) =>
    permissions.includes(permission);

describe('lineAmount (BR-PUR-006)', () => {
  it('rounds half up once per line', () => {
    expect(lineAmount(1500, 333)).toBe(500);
    expect(lineAmount(12000, 45000)).toBe(540000);
    expect(lineAmount(1, 1)).toBe(0);
    expect(lineAmount(1000, 1)).toBe(1);
  });

  it('stays exact at the largest quantity and price', () => {
    // The product is past 2^53; the result is not.
    expect(lineAmount(999_999_999, 999_999_999)).toBe(999_999_998_000_000);
    expect(lineAmount(999_999_999, 1_000_500)).toBe(1_000_499_999_000);
  });
});

describe('approvalLevel (BR-PUR-001)', () => {
  it('has its edges at Q5,000.00 and Q25,000.00', () => {
    expect(approvalLevel(500_000)).toBe(1);
    expect(approvalLevel(500_001)).toBe(2);
    expect(approvalLevel(2_500_000)).toBe(2);
    expect(approvalLevel(2_500_001)).toBe(3);
  });

  it('asks for the quote above level 1 only', () => {
    expect(quoteNeeded(500_000, '')).toBe(false);
    expect(quoteNeeded(500_001, ' ')).toBe(true);
    expect(quoteNeeded(500_001, 'COT-1')).toBe(false);
  });
});

describe('draftTotal and draftBody', () => {
  it('sums the lines it can read', () => {
    const lines = [
      { quantity: '12', unitPrice: 45000 },
      { quantity: '1', unitPrice: 150000 },
      { quantity: 'abc', unitPrice: 100 },
      { quantity: '2', unitPrice: null }
    ];
    expect(draftTotal(lines)).toEqual({ total: 690000, level: 2 });
  });

  it('sends a product only on an inventory line and leaves empty texts out', () => {
    const body = draftBody(
      {
        supplierId: 's',
        orderDate: '2026-11-23',
        requiredDate: '2026-11-30',
        branchId: 'b',
        costCenterId: null,
        quoteReference: '  ',
        notes: ' Entrega en bodega. '
      },
      [
        { kind: 'INVENTARIO', productId: 'p', description: '', quantity: '12', unitPrice: 45000 },
        { kind: 'GASTO', productId: 'p', description: ' Fumigación ', quantity: '1', unitPrice: 150000 }
      ]
    );
    expect(body).toEqual({
      orderDate: '2026-11-23',
      requiredDate: '2026-11-30',
      supplierId: 's',
      branchId: 'b',
      notes: 'Entrega en bodega.',
      lines: [
        { kind: 'INVENTARIO', productId: 'p', quantity: 12000, unitPrice: 45000 },
        { kind: 'GASTO', description: 'Fumigación', quantity: 1000, unitPrice: 150000 }
      ]
    });
  });
});

describe('draftBody (UC-PUR-003, B3: the business line and the line account)', () => {
  const header = {
    supplierId: 's',
    orderDate: '2026-11-23',
    requiredDate: '2026-11-30',
    branchId: 'b',
    costCenterId: null,
    quoteReference: '',
    notes: ''
  };

  it('sends the business line and the account of a non-inventory line only', () => {
    const body = draftBody({ ...header, businessLineId: 'bl' }, [
      { kind: 'INVENTARIO', productId: 'p', accountId: 'a', description: '', quantity: '1', unitPrice: 100 },
      { kind: 'GASTO', productId: null, accountId: 'a', description: 'Fumigación', quantity: '1', unitPrice: 100 },
      { kind: 'ACTIVO_FIJO', productId: null, accountId: null, description: 'Equipo', quantity: '1', unitPrice: 100 }
    ]);
    expect(body.businessLineId).toBe('bl');
    expect(body.lines.map((line) => line.accountId)).toEqual([undefined, 'a', undefined]);
  });

  it('leaves an empty business line out', () => {
    expect(draftBody({ ...header, businessLineId: null }, []).businessLineId).toBeUndefined();
  });
});

describe('orderListQuery (UC-PUR-001)', () => {
  it('reads the URL and drops what the API would refuse', () => {
    expect(
      orderListQuery(
        {
          estado: 'APROBADA,BORRADOR,FACTURADA,ANULADA',
          proveedor: 'abc',
          desde: '2026-11-30',
          hasta: '2026-11-01',
          q: '  000012 ',
          orden: 'supplier',
          pagina: '0'
        },
        50
      )
    ).toEqual({ status: ['BORRADOR', 'APROBADA', 'FACTURADA'], from: '2026-11-30', q: '000012', sort: '-orderDate', page: 1, size: 50 });
  });

  it('sends the tray as the step awaited (R3)', () => {
    expect(orderListQuery({ bandeja: 'autorizar', estado: 'PENDIENTE_REVISION' }, 50)).toEqual({
      awaiting: 'AUTHORIZATION',
      status: ['PENDIENTE_REVISION'],
      sort: '-orderDate',
      page: 1,
      size: 50
    });
    expect(trayOf('revisar')).toBe('REVIEW');
    expect(trayOf('toString')).toBeNull();
    expect(orderListQuery({ bandeja: 'otra' }, 50).awaiting).toBeUndefined();
  });

  it('keeps at most 50 characters of the search', () => {
    expect(orderListQuery({ q: 'x'.repeat(60) }, 50).q).toHaveLength(50);
    expect(statusFilterOf(undefined)).toEqual([]);
  });
});

describe('fieldPath', () => {
  it('splits a line path', () => {
    expect(fieldPath('lines[2].productId')).toEqual({ line: 2, field: 'productId' });
    expect(fieldPath('lines[0]')).toEqual({ line: 0, field: '' });
    expect(fieldPath('supplierId')).toEqual({ line: null, field: 'supplierId' });
  });
});

describe('actionsOf (UC-PUR-002 step 5)', () => {
  const round = (submittedBy: string, validatedBy: string | null = null, stepCount = 2) => ({
    number: 1,
    status: 'OPEN' as const,
    stepCount,
    submittedBy,
    validatedBy,
    closedBy: null,
    rejectionReason: null
  });

  it('gives the creator of a draft edit, submit and cancel', () => {
    const mine = actionsOf(order(), ME, holding('purchase_order.create'));
    expect([mine.edit.show, mine.submit.show, mine.cancel.show, mine.review.show]).toEqual([true, true, true, false]);
    const theirs = actionsOf(order({ creator: { id: OTHER } }), ME, holding('purchase_order.create', 'purchase_order.cancel'));
    expect([theirs.edit.show, theirs.submit.show, theirs.cancel.show]).toEqual([false, false, false]);
  });

  it('bars the submitter from the review and the reviewer from the authorisation', () => {
    const pending = order({ status: 'PENDIENTE_REVISION', approvalLevel: 3, round: round(ME) });
    expect(actionsOf(pending, ME, holding('purchase_order.review')).review).toEqual({ show: true, barred: 'SUBMITTER' });
    expect(actionsOf(pending, OTHER, holding('purchase_order.review')).reject).toEqual({ show: true, barred: null });
    expect(actionsOf(pending, OTHER, holding('purchase_order.approve')).approve.show).toBe(false);

    const reviewed = order({ status: 'PENDIENTE_AUTORIZACION', approvalLevel: 2, round: round(ME, OTHER) });
    expect(actionsOf(reviewed, OTHER, holding('purchase_order.approve')).approve).toEqual({ show: true, barred: 'VALIDATOR' });
    expect(actionsOf(reviewed, THIRD, holding('purchase_order.approve')).approve).toEqual({ show: true, barred: null });
    expect(actionsOf(reviewed, THIRD, holding('purchase_order.review')).review.show).toBe(false);
  });

  it('gives a one-step round to the step its level awaits (R3)', () => {
    const small = order({ status: 'PENDIENTE_REVISION', approvalLevel: 1, round: round(ME, null, 1) });
    expect(awaitingOf(small)).toBe('REVIEW');
    expect(actionsOf(small, OTHER, holding('purchase_order.review')).review).toEqual({ show: true, barred: null });
    expect(actionsOf(small, OTHER, holding('purchase_order.review')).approve.show).toBe(false);
    expect(actionsOf(small, OTHER, holding('purchase_order.approve')).approve).toEqual({ show: true, barred: null });
    expect(actionsOf(small, OTHER, holding('purchase_order.approve')).reject).toEqual({ show: true, barred: null });
    expect(actionsOf(small, ME, holding('purchase_order.approve')).approve).toEqual({ show: true, barred: 'SUBMITTER' });

    const middle = order({ status: 'PENDIENTE_REVISION', approvalLevel: 2, round: round(ME, null, 1) });
    expect(awaitingOf(middle)).toBe('AUTHORIZATION');
    expect(actionsOf(middle, OTHER, holding('purchase_order.review')).review.show).toBe(false);
    expect(actionsOf(middle, OTHER, holding('purchase_order.review')).reject.show).toBe(false);
    expect(actionsOf(middle, OTHER, holding('purchase_order.approve')).approve).toEqual({ show: true, barred: null });
    expect(actionsOf(middle, OTHER, holding('purchase_order.approve')).reject).toEqual({ show: true, barred: null });

    // A level-2 round opened before R3 keeps its two steps.
    const legacy = order({ status: 'PENDIENTE_REVISION', approvalLevel: 2, round: round(ME) });
    expect(awaitingOf(legacy)).toBe('REVIEW');
    expect(actionsOf(legacy, OTHER, holding('purchase_order.approve')).approve.show).toBe(false);
    expect(awaitingOf(order({ status: 'APROBADA' }))).toBeNull();
  });

  it('asks for management at level 3', () => {
    const big = order({ status: 'PENDIENTE_AUTORIZACION', approvalLevel: 3, round: round(ME, OTHER) });
    expect(actionsOf(big, THIRD, holding('purchase_order.approve')).approve).toEqual({ show: true, barred: 'LEVEL' });
    expect(actionsOf(big, THIRD, holding('purchase_order.approve')).reject).toEqual({ show: true, barred: 'LEVEL' });
    expect(actionsOf(big, THIRD, holding('purchase_order.approve', 'purchase_order.approve_unlimited')).approve).toEqual({
      show: true,
      barred: null
    });
  });

  it('cancels an approved order with the permission only', () => {
    const approved = order({ status: 'APROBADA', creator: { id: OTHER } });
    expect(actionsOf(approved, ME, holding('purchase_order.cancel')).cancel.show).toBe(true);
    expect(actionsOf(approved, ME, holding('purchase_order.create')).cancel.show).toBe(false);
    for (const status of ['RECHAZADA', 'CANCELADA'] as const) {
      const actions = actionsOf(order({ status }), ME, () => true);
      expect(Object.values(actions).some((action) => action.show)).toBe(false);
    }
  });
});

describe('timelineOf (UC-PUR-002)', () => {
  const step = (kind: OrderStepView['kind']): OrderStepView => ({
    kind,
    actor: { id: ME, name: 'Yo' },
    occurredAt: '2026-11-23T15:00:00Z'
  });
  const roundsOf = (stepCount: number, ...kinds: OrderStepView['kind'][]) => [
    { number: 1, status: 'OPEN' as const, stepCount, openedAt: '2026-11-23T15:00:00Z', steps: kinds.map(step) }
  ];
  const rounds = (...kinds: OrderStepView['kind'][]) => roundsOf(2, ...kinds);
  const states = (views: ReturnType<typeof timelineOf>) => views.map((view) => `${view.stage}:${view.state}`);

  it('has two stages at level 1 and three above', () => {
    expect(states(timelineOf({ status: 'BORRADOR', approvalLevel: 1, rounds: [] }))).toEqual(['capture:current', 'review:pending']);
    expect(states(timelineOf({ status: 'APROBADA', approvalLevel: 1, rounds: roundsOf(1, 'SUBMIT', 'APPROVE') }))).toEqual([
      'capture:done',
      'review:done'
    ]);
    expect(states(timelineOf({ status: 'PENDIENTE_AUTORIZACION', approvalLevel: 2, rounds: rounds('SUBMIT', 'VALIDATE') }))).toEqual([
      'capture:done',
      'review:done',
      'authorisation:current'
    ]);
  });

  it('gives a level-2 order one stage, its authorisation (R3), unless its round opened with two', () => {
    expect(states(timelineOf({ status: 'BORRADOR', approvalLevel: 2, rounds: [] }))).toEqual(['capture:current', 'authorisation:pending']);
    expect(states(timelineOf({ status: 'PENDIENTE_REVISION', approvalLevel: 2, rounds: roundsOf(1, 'SUBMIT') }))).toEqual([
      'capture:done',
      'authorisation:current'
    ]);
    expect(states(timelineOf({ status: 'RECHAZADA', approvalLevel: 2, rounds: roundsOf(1, 'SUBMIT', 'REJECT') }))).toEqual([
      'capture:done',
      'authorisation:rejected'
    ]);
    expect(states(timelineOf({ status: 'BORRADOR', approvalLevel: 3, rounds: [] }))).toEqual([
      'capture:current',
      'review:pending',
      'authorisation:pending'
    ]);
  });

  it('puts a rejection where it happened', () => {
    expect(states(timelineOf({ status: 'RECHAZADA', approvalLevel: 2, rounds: rounds('SUBMIT', 'REJECT') }))).toEqual([
      'capture:done',
      'review:rejected',
      'authorisation:pending'
    ]);
    expect(states(timelineOf({ status: 'RECHAZADA', approvalLevel: 3, rounds: rounds('SUBMIT', 'VALIDATE', 'REJECT') }))).toEqual([
      'capture:done',
      'review:done',
      'authorisation:rejected'
    ]);
    expect(states(timelineOf({ status: 'CANCELADA', approvalLevel: 1, rounds: [] }))).toEqual(['capture:pending', 'review:pending']);
  });
});

describe('packQuantity (BR-PUR-008)', () => {
  const text = (key: string, params?: Record<string, unknown>): string =>
    key === 'purchasing.line.packQuantity'
      ? `${String(params?.['quantity'])} ${String(params?.['presentation'])} de ${String(params?.['factor'])} · ${String(params?.['units'])} ${String(params?.['unit'])}`
      : (({ 'purchasing.presentation.CAJA': 'Caja' } as Record<string, string>)[key] ?? key);
  it('shows a boxed line with the units it gives, a line in units in the product unit', () => {
    expect(packQuantity({ quantity: 2_000, baseQuantity: 48_000, presentation: 'CAJA', factor: 24 }, 'unidad', text)).toBe(
      '2 Caja de 24 · 48 unidad'
    );
    expect(packQuantity({ quantity: 5_000, baseQuantity: 5_000, presentation: 'UNIDAD', factor: 1 }, 'galón', text)).toBe('5 galón');
  });

  it('sends inBaseUnit on an inventory line in units only', () => {
    const body = draftBody(
      {
        supplierId: 'S',
        orderDate: '2026-12-07',
        requiredDate: '2026-12-07',
        branchId: 'B',
        costCenterId: null,
        quoteReference: '',
        notes: ''
      },
      [
        { kind: 'INVENTARIO', productId: 'P', description: '', quantity: '5', unitPrice: 1_000, inBaseUnit: true },
        { kind: 'GASTO', productId: null, description: 'x', quantity: '1', unitPrice: 1_000, inBaseUnit: true }
      ]
    );
    expect(body.lines[0]).toMatchObject({ inBaseUnit: true, quantity: 5_000 });
    expect(body.lines[1]).not.toHaveProperty('inBaseUnit');
  });
});

describe('revisions (UC-PUR-011..015, BR-PUR-010; slice 12c stage 5)', () => {
  const invoices = [
    { id: 'a', number: 'CMP-2026-000001', status: 'CONTABILIZADA' },
    { id: 'b', number: 'CMP-2026-000002', status: 'DIFERENCIA_RECHAZADA' }
  ] as PurchaseOrderResponse['invoices'];

  it('maps the revisions tray to revision=PENDIENTE and counts it as a tray', () => {
    expect(orderListQuery({ bandeja: REVISION_TRAY }, 50)).toMatchObject({ revision: 'PENDIENTE' });
    expect(orderListQuery({ bandeja: 'revisar' }, 50)).not.toHaveProperty('revision');
    expect(isTray(REVISION_TRAY)).toBe(true);
    expect(isTray('autorizar')).toBe(true);
    expect(isTray('otra')).toBe(false);
  });

  it('offers "Proponer revisión" on a revisable order with a rejected invoice and no pending revision', () => {
    const order = { status: 'APROBADA', pendingRevision: null, invoices } as Pick<
      PurchaseOrderResponse,
      'status' | 'pendingRevision' | 'invoices'
    >;
    expect(rejectedInvoices(order)).toEqual([{ id: 'b', number: 'CMP-2026-000002' }]);
    expect(canProposeRevision(order, holding('purchase_order.create'))).toBe(true);
    expect(canProposeRevision(order, holding('purchase_order.review'))).toBe(false);
    expect(canProposeRevision({ ...order, pendingRevision: 1 }, holding('purchase_order.create'))).toBe(false);
    expect(canProposeRevision({ ...order, status: 'CANCELADA' }, holding('purchase_order.create'))).toBe(false);
    expect(canProposeRevision({ ...order, invoices: invoices!.slice(0, 1) }, holding('purchase_order.create'))).toBe(false);
  });

  it("gives a pending revision its round's actions, and Retirar to its proposer only", () => {
    const revision = {
      status: 'PENDIENTE_REVISION',
      approvalLevel: 1,
      creator: { id: ME, name: 'Yo' },
      round: { number: 1, status: 'OPEN', stepCount: 1, submittedBy: ME, validatedBy: null, closedBy: null, rejectionReason: null }
    } as Parameters<typeof revisionActionsOf>[0];
    const mine = revisionActionsOf(revision, ME, holding('purchase_order.create', 'purchase_order.review'));
    expect(mine.withdraw.show).toBe(true);
    expect(mine.review).toEqual({ show: true, barred: 'SUBMITTER' });
    const other = revisionActionsOf(revision, OTHER, holding('purchase_order.review'));
    expect(other.withdraw.show).toBe(false);
    expect(other.review).toEqual({ show: true, barred: null });
    const decided = revisionActionsOf({ ...revision, status: 'APROBADA' }, OTHER, holding('purchase_order.review'));
    expect(Object.values(decided).every((action) => !action.show)).toBe(true);
  });

  it('sends only the changed lines and totals the rest as they were', () => {
    const rows = [
      { lineNo: 1, quantity: '10', unitPrice: 1100, quantityBefore: 10_000, unitPriceBefore: 1000 },
      { lineNo: 2, quantity: '5', unitPrice: 200, quantityBefore: 5_000, unitPriceBefore: 200 }
    ];
    expect(changedRows(rows).map((row) => row.lineNo)).toEqual([1]);
    expect(revisedTotal(rows)).toBe(11_000 + 1_000);
    expect(revisionBody('b', ' Precio nuevo ', ' ', rows)).toEqual({
      invoiceId: 'b',
      reason: 'Precio nuevo',
      lines: [{ lineNo: 1, quantity: 10_000, unitPrice: 1100 }]
    });
  });
});
