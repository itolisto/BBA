import type {
  OrderRevisionView,
  OrderRoundView,
  OrderStepView,
  PurchaseOrderRequest,
  PurchaseOrderResponse,
  PurchaseOrderRevisionRequest
} from '@bba/api';
import { type StatusTone, formatQuantity, parseQuantity } from '@bba/ui';
import { type LineKind, lineAmount } from '@bba/widgets';

// The line's kinds, limits, amount and the field path of an API error are the invoice form's too (`@bba/widgets`, invoice-draft.ts).
export { LINE_KINDS, type LineKind, MAX_LINE_QUANTITY, MAX_UNIT_PRICE, fieldPath, lineAmount } from '@bba/widgets';

export type OrderStatus = PurchaseOrderResponse['status'];

/** BR-PUR-002 and BR-PUR-004 (the invoiced statuses, set by the supplier invoices), in the order of the list's chips. */
export const ORDER_STATUSES: readonly OrderStatus[] = [
  'BORRADOR',
  'PENDIENTE_REVISION',
  'PENDIENTE_AUTORIZACION',
  'APROBADA',
  'FACTURADA_PARCIAL',
  'FACTURADA',
  'RECHAZADA',
  'CANCELADA'
];

/** UC-PAY-003 A1: the statuses an invoice may bill (BR-PUR-005). */
export const INVOICEABLE: readonly OrderStatus[] = ['APROBADA', 'FACTURADA_PARCIAL'];

/** The status tones of components.md, "Status tone table". */
export const ORDER_TONE: Readonly<Record<OrderStatus, StatusTone>> = {
  BORRADOR: 'neutral',
  PENDIENTE_REVISION: 'warning',
  PENDIENTE_AUTORIZACION: 'warning',
  APROBADA: 'success',
  RECHAZADA: 'danger',
  CANCELADA: 'neutral',
  FACTURADA_PARCIAL: 'info',
  FACTURADA: 'neutral'
};

/** UC-PUR-001: the sortable fields; order date descending by default. */
export const ORDER_SORTS = ['-orderDate', 'orderDate', 'number', '-number', 'total', '-total'] as const;
export const DEFAULT_ORDER_SORT = '-orderDate';

/** The limits of the draft's body (UC-PUR-003) and of a reason (UC-PUR-008, UC-PUR-009). */
export const MAX_LINES = 50;
export const QUOTE_LENGTH = 60;
export const NOTES_LENGTH = 500;
export const DESCRIPTION_LENGTH = 200;
export const REASON_LENGTH = 500;
export const SEARCH_LENGTH = 50;

/** BR-PUR-001: the limits of levels 1 and 2 in cents, IVA included; level 1 is also the quote threshold (BR-PUR-003). */
export const LEVEL_1_LIMIT = 500_000;
export const LEVEL_2_LIMIT = 2_500_000;

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
const ISO = /^\d{4}-\d{2}-\d{2}$/;

/** UC-PUR-001's `awaiting` (R3): the step an open order waits for, the reviewer's and the authoriser's trays. */
export type OrderAwaiting = 'REVIEW' | 'AUTHORIZATION';

/** The trays as the URL names them (`?bandeja=revisar`), in the order of their chips. */
export const TRAYS: Readonly<Record<string, OrderAwaiting>> = { revisar: 'REVIEW', autorizar: 'AUTHORIZATION' };

/** The list's state as the URL holds it (`?bandeja=revisar&estado=BORRADOR,APROBADA&proveedor=&sucursal=&desde=&hasta=&q=&orden=&pagina=`). */
export interface OrderListUrl {
  readonly bandeja?: string;
  readonly estado?: string;
  readonly proveedor?: string;
  readonly sucursal?: string;
  readonly desde?: string;
  readonly hasta?: string;
  readonly q?: string;
  readonly orden?: string;
  readonly pagina?: string;
}

/** The query of `GET /purchase-orders`. */
export interface OrderQuery {
  awaiting?: OrderAwaiting;
  /** UC-PUR-001: the orders with a pending revision (BR-PUR-010). */
  revision?: 'PENDIENTE';
  status?: OrderStatus[];
  supplierId?: string;
  branchId?: string;
  from?: string;
  to?: string;
  q?: string;
  sort: string;
  page: number;
  size: number;
}

/** The known statuses of a comma-separated list, in the chips' order, each once. */
export function statusFilterOf(estado: string | undefined): OrderStatus[] {
  const asked = new Set((estado ?? '').split(','));
  return ORDER_STATUSES.filter((status) => asked.has(status));
}

/** The tray of the URL, or null when it names none. */
export function trayOf(bandeja: string | undefined): OrderAwaiting | null {
  return Object.hasOwn(TRAYS, bandeja ?? '') ? TRAYS[bandeja!] : null;
}

export function idFilterOf(id: string | undefined): string | null {
  return UUID.test(id ?? '') ? id! : null;
}

export function dateFilterOf(iso: string | undefined): string | null {
  return ISO.test(iso ?? '') ? iso! : null;
}

/** The number search: trimmed, at most 50 characters (UC-PUR-001 E2), or null when empty. */
export function searchOf(q: string | undefined): string | null {
  const text = (q ?? '').trim().slice(0, SEARCH_LENGTH);
  return text === '' ? null : text;
}

export function orderSortOf(orden: string | undefined): string {
  return (ORDER_SORTS as readonly string[]).includes(orden ?? '') ? orden! : DEFAULT_ORDER_SORT;
}

export function orderPageOf(pagina: string | undefined): number {
  const page = Math.floor(Number(pagina));
  return Number.isFinite(page) && page >= 1 ? page : 1;
}

/** The query for the URL's state; an unknown or malformed value of the URL is left out (the API would refuse it). */
export function orderListQuery(url: OrderListUrl, size: number): OrderQuery {
  const awaiting = trayOf(url.bandeja);
  const status = statusFilterOf(url.estado);
  const supplier = idFilterOf(url.proveedor);
  const branch = idFilterOf(url.sucursal);
  const from = dateFilterOf(url.desde);
  const to = dateFilterOf(url.hasta);
  const q = searchOf(url.q);
  return {
    ...(awaiting ? { awaiting } : {}),
    ...(url.bandeja === REVISION_TRAY ? { revision: 'PENDIENTE' as const } : {}),
    ...(status.length > 0 ? { status } : {}),
    ...(supplier ? { supplierId: supplier } : {}),
    ...(branch ? { branchId: branch } : {}),
    ...(from ? { from } : {}),
    // `from` after `to` is refused by the API (UC-PUR-001 E2): the end is dropped until it makes sense.
    ...(to && !(from && from > to) ? { to } : {}),
    ...(q ? { q } : {}),
    sort: orderSortOf(url.orden),
    page: orderPageOf(url.pagina),
    size
  };
}

/** BR-PUR-001: 1 up to Q5,000.00, 2 up to Q25,000.00, 3 above; the total includes IVA. */
export function approvalLevel(total: number): 1 | 2 | 3 {
  return total <= LEVEL_1_LIMIT ? 1 : total <= LEVEL_2_LIMIT ? 2 : 3;
}

/** BR-PUR-003: above Q5,000.00 the submission needs the quote's reference. */
export function quoteNeeded(total: number, quoteReference: string): boolean {
  return total > LEVEL_1_LIMIT && quoteReference.trim() === '';
}

/** One line of the order's page as the user fills it: the quantity as typed, the price in cents. */
export interface DraftLine {
  readonly kind: LineKind;
  readonly productId: string | null;
  readonly description: string;
  /** BR-PUR-026: the account a `GASTO` or `ACTIVO_FIJO` line names; none on an inventory line. */
  readonly accountId?: string | null;
  /** In the presentation of its product's card (BR-PUR-008), else in single units when `inBaseUnit`. */
  readonly quantity: string;
  /** Per presentation, IVA included. */
  readonly unitPrice: number | null;
  /** An inventory line in single units instead of its card's presentation (BR-PUR-008, the 12c list's decision 2). */
  readonly inBaseUnit?: boolean;
}

/** A line's amount once its quantity and price can be read, else null. */
export function draftLineAmount(line: Pick<DraftLine, 'quantity' | 'unitPrice'>): number | null {
  const quantity = parseQuantity(line.quantity);
  if (quantity === null || quantity < 1 || line.unitPrice === null || line.unitPrice < 1) return null;
  return lineAmount(quantity, line.unitPrice);
}

/** The total and level the summary shows: the sum of the amounts that can be read. */
export function draftTotal(lines: readonly Pick<DraftLine, 'quantity' | 'unitPrice'>[]): { total: number; level: 1 | 2 | 3 } {
  const total = lines.reduce((sum, line) => sum + (draftLineAmount(line) ?? 0), 0);
  return { total, level: approvalLevel(total) };
}

/** The header of the order's page, named like the API's fields. */
export interface DraftHeader {
  readonly supplierId: string;
  readonly orderDate: string;
  readonly requiredDate: string;
  readonly branchId: string;
  readonly costCenterId: string | null;
  /** BR-PUR-026: the order's optional business line. */
  readonly businessLineId?: string | null;
  readonly quoteReference: string;
  readonly notes: string;
}

/**
 * The draft's body (UC-PUR-003, UC-PUR-004): texts trimmed, an empty text left out, a product only on an inventory line and a
 * description on the others (an inventory line may carry one too, BR-PUR-006), the lines in screen order.
 */
export function draftBody(header: DraftHeader, lines: readonly DraftLine[]): PurchaseOrderRequest {
  const quote = header.quoteReference.trim();
  const notes = header.notes.trim();
  return {
    orderDate: header.orderDate,
    requiredDate: header.requiredDate,
    supplierId: header.supplierId,
    branchId: header.branchId,
    ...(header.costCenterId ? { costCenterId: header.costCenterId } : {}),
    ...(header.businessLineId ? { businessLineId: header.businessLineId } : {}),
    ...(quote ? { quoteReference: quote } : {}),
    ...(notes ? { notes } : {}),
    lines: lines.map((line) => {
      const description = line.description.trim();
      return {
        kind: line.kind,
        ...(line.kind === 'INVENTARIO' && line.productId ? { productId: line.productId } : {}),
        ...(description ? { description } : {}),
        ...(line.kind !== 'INVENTARIO' && line.accountId ? { accountId: line.accountId } : {}),
        quantity: parseQuantity(line.quantity) ?? 0,
        unitPrice: line.unitPrice ?? 0,
        ...(line.kind === 'INVENTARIO' && line.inBaseUnit ? { inBaseUnit: true } : {})
      };
    })
  };
}

/**
 * A stored line's quantity as the pages show it (BR-PUR-008): in its presentation with the base units it gives ("2 Caja de 24 · 48
 * unidades"), or in the product's unit when the line is in units.
 */
export function packQuantity(
  line: { readonly quantity: number; readonly baseQuantity: number; readonly presentation: string; readonly factor: number },
  unit: string,
  text: (key: string, params?: Record<string, unknown>) => string
): string {
  if (line.factor === 1) return `${formatQuantity(line.quantity)} ${unit}`.trim();
  return text('purchasing.line.packQuantity', {
    quantity: formatQuantity(line.quantity),
    presentation: text(`purchasing.presentation.${line.presentation}`),
    factor: line.factor,
    units: formatQuantity(line.baseQuantity),
    unit
  }).trim();
}

/** Why the signed-in user may not take an action the page shows (BR-APR-002, BR-PUR-001); the API decides. */
export type Barred = 'SUBMITTER' | 'VALIDATOR' | 'LEVEL';

/** An action of the order's page: not shown, shown, or shown disabled with the reason. */
export type ActionState = { readonly show: false } | { readonly show: true; readonly barred: Barred | null };

export interface OrderActions {
  readonly edit: ActionState;
  readonly submit: ActionState;
  readonly cancel: ActionState;
  readonly review: ActionState;
  readonly approve: ActionState;
  readonly reject: ActionState;
}

const HIDDEN: ActionState = { show: false };
const shown = (barred: Barred | null = null): ActionState => ({ show: true, barred });

/**
 * The step an open order waits for (UC-PUR-001 "Who takes the next step", R3): the round's own step count decides, so a round
 * opened before R3 keeps its steps. A one-step round is the review's at level 1 (either permission takes it) and the
 * authorisation's at level 2; a two-step round is reviewed, then authorised.
 */
export function awaitingOf(order: Pick<PurchaseOrderResponse, 'status' | 'approvalLevel' | 'round'>): OrderAwaiting | null {
  if (order.status === 'PENDIENTE_AUTORIZACION') return 'AUTHORIZATION';
  if (order.status !== 'PENDIENTE_REVISION') return null;
  return order.round?.stepCount === 2 || order.approvalLevel === 1 ? 'REVIEW' : 'AUTHORIZATION';
}

/**
 * The actions the order's status, the user's permissions, the level and the round allow (UC-PUR-002 step 5): the creator changes,
 * submits or cancels a draft (BR-PUR-002); the reviewer reviews or rejects an order whose round waits for its review, and the
 * authoriser of the level authorises or rejects one waiting for its authorisation (BR-PUR-001, R3: a level-2 order straight after
 * its submission; a level-1 order also by who holds `purchase_order.approve` but not `purchase_order.review`); an approved order is
 * cancelled with `purchase_order.cancel`. Someone who holds the permission but submitted or reviewed the round sees the action
 * disabled with the reason (BR-APR-002).
 */
export function actionsOf(
  order: Pick<PurchaseOrderResponse, 'status' | 'approvalLevel' | 'creator' | 'round'>,
  me: string | null,
  can: (permission: string) => boolean
): OrderActions {
  const owner = order.status === 'BORRADOR' && can('purchase_order.create') && me !== null && me === order.creator.id;
  const submitter = order.round?.submittedBy ?? null;
  const validator = order.round?.validatedBy ?? null;
  const reviewBar = (): Barred | null => (me !== null && me === submitter ? 'SUBMITTER' : null);
  const authoriseBar = (): Barred | null => {
    if (me !== null && me === submitter) return 'SUBMITTER';
    if (me !== null && me === validator) return 'VALIDATOR';
    if (order.approvalLevel === 3 && !can('purchase_order.approve_unlimited')) return 'LEVEL';
    return null;
  };
  const awaiting = awaitingOf(order);
  const oneStepLevel1 = awaiting === 'REVIEW' && order.round?.stepCount === 1;
  const reviewing = awaiting === 'REVIEW' && can('purchase_order.review');
  const authorising = (awaiting === 'AUTHORIZATION' || (oneStepLevel1 && !reviewing)) && can('purchase_order.approve');
  return {
    edit: owner ? shown() : HIDDEN,
    submit: owner ? shown() : HIDDEN,
    cancel: owner || (order.status === 'APROBADA' && can('purchase_order.cancel')) ? shown() : HIDDEN,
    review: reviewing ? shown(reviewBar()) : HIDDEN,
    approve: authorising ? shown(authoriseBar()) : HIDDEN,
    reject: reviewing ? shown(reviewBar()) : authorising ? shown(authoriseBar()) : HIDDEN
  };
}

export type Stage = 'capture' | 'review' | 'authorisation';
export type StageState = 'done' | 'rejected' | 'current' | 'pending';

/** One stage of the order's approval as the timeline shows it, with the step that did it. */
export interface StageView {
  readonly stage: Stage;
  readonly state: StageState;
  readonly step: OrderStepView | null;
}

/**
 * The timeline of UC-PUR-002 from the newest round's steps (ADR-0017, amendments 2 and 5): Carga, then one stage for a one-step
 * round (Revisión at level 1, Autorización at level 2), Revisión and Autorización for a two-step one. With no round yet, the steps
 * the level will take (R3: one up to level 2). A rejection is the review's when nothing was validated yet, else the authorisation's.
 */
export function timelineOf(
  order: Pick<PurchaseOrderResponse, 'status' | 'approvalLevel'> & { rounds?: OrderRoundView[] | null }
): StageView[] {
  const round = order.rounds?.[0];
  const steps = round?.steps ?? [];
  const find = (kind: OrderStepView['kind']) => steps.find((step) => step.kind === kind) ?? null;
  const submit = find('SUBMIT');
  const validate = find('VALIDATE');
  const approve = find('APPROVE');
  const reject = find('REJECT');
  const one = round ? round.stepCount === 1 : order.approvalLevel !== 3;

  const capture: StageView = submit
    ? { stage: 'capture', state: 'done', step: submit }
    : { stage: 'capture', state: order.status === 'BORRADOR' ? 'current' : 'pending', step: null };

  if (one && order.approvalLevel !== 1) {
    let single: StageView;
    if (approve) single = { stage: 'authorisation', state: 'done', step: approve };
    else if (reject) single = { stage: 'authorisation', state: 'rejected', step: reject };
    else single = { stage: 'authorisation', state: order.status === 'PENDIENTE_REVISION' ? 'current' : 'pending', step: null };
    return [capture, single];
  }

  let review: StageView;
  if (one && approve) review = { stage: 'review', state: 'done', step: approve };
  else if (!one && validate) review = { stage: 'review', state: 'done', step: validate };
  else if (reject && !validate) review = { stage: 'review', state: 'rejected', step: reject };
  else review = { stage: 'review', state: order.status === 'PENDIENTE_REVISION' ? 'current' : 'pending', step: null };
  if (one) return [capture, review];

  let authorisation: StageView;
  if (approve) authorisation = { stage: 'authorisation', state: 'done', step: approve };
  else if (reject && validate) authorisation = { stage: 'authorisation', state: 'rejected', step: reject };
  else authorisation = { stage: 'authorisation', state: order.status === 'PENDIENTE_AUTORIZACION' ? 'current' : 'pending', step: null };
  return [capture, review, authorisation];
}

// ---- Revisions of an approved order (UC-PUR-011..015, BR-PUR-010; slice 12c stage 5) -----------------------------------------

export type RevisionStatus = OrderRevisionView['status'];

/** The status tones of a revision (components.md, "Status tone table"). */
export const REVISION_TONE: Readonly<Record<RevisionStatus, StatusTone>> = {
  PENDIENTE_REVISION: 'warning',
  PENDIENTE_AUTORIZACION: 'warning',
  APROBADA: 'success',
  RECHAZADA: 'danger',
  RETIRADA: 'neutral'
};

/** BR-PUR-010: the statuses of an order that may be revised. */
export const REVISABLE: readonly OrderStatus[] = ['APROBADA', 'FACTURADA_PARCIAL', 'FACTURADA'];

/** The list's tray of the orders with a pending revision (`?bandeja=revisiones`, UC-PUR-001 `revision=PENDIENTE`). */
export const REVISION_TRAY = 'revisiones';

/** Whether the URL names a tray of the list: one of the approval's, or the revisions'. */
export function isTray(bandeja: string | undefined): boolean {
  return trayOf(bandeja) !== null || bandeja === REVISION_TRAY;
}

/** The invoices of the order whose difference was rejected: a revision is proposed only for one of them (UC-PUR-011 E3). */
export function rejectedInvoices(order: Pick<PurchaseOrderResponse, 'invoices'>): { id: string; number: string }[] {
  return (order.invoices ?? [])
    .filter((invoice) => invoice.status === 'DIFERENCIA_RECHAZADA')
    .map((invoice) => ({ id: invoice.id, number: invoice.number }));
}

/** UC-PUR-011: "Proponer revisión" for who holds `purchase_order.create`, on a revisable order with no pending revision. */
export function canProposeRevision(
  order: Pick<PurchaseOrderResponse, 'status' | 'pendingRevision' | 'invoices'>,
  can: (permission: string) => boolean
): boolean {
  return (
    can('purchase_order.create') && REVISABLE.includes(order.status) && order.pendingRevision == null && rejectedInvoices(order).length > 0
  );
}

export interface RevisionActions {
  readonly review: ActionState;
  readonly approve: ActionState;
  readonly reject: ActionState;
  readonly withdraw: ActionState;
}

/**
 * A pending revision's actions (UC-PUR-012..015): its round's steps and bars as an order's (`actionsOf`: R3 by the revised total's
 * level and the round's step count), and "Retirar" for its proposer only.
 */
export function revisionActionsOf(
  revision: Pick<OrderRevisionView, 'status' | 'approvalLevel' | 'creator' | 'round'>,
  me: string | null,
  can: (permission: string) => boolean
): RevisionActions {
  const status = revision.status;
  if (status !== 'PENDIENTE_REVISION' && status !== 'PENDIENTE_AUTORIZACION') {
    return { review: HIDDEN, approve: HIDDEN, reject: HIDDEN, withdraw: HIDDEN };
  }
  const order = actionsOf({ status, approvalLevel: revision.approvalLevel, creator: revision.creator, round: revision.round }, me, can);
  const proposer = me !== null && me === revision.creator.id && can('purchase_order.create');
  return { review: order.review, approve: order.approve, reject: order.reject, withdraw: proposer ? shown() : HIDDEN };
}

/** One order line as the revision's form holds it: the quantity typed in its presentation, the price per presentation in cents. */
export interface RevisionRow {
  readonly lineNo: number;
  readonly quantity: string;
  readonly unitPrice: number | null;
  /** The order line's quantity (thousandths of its presentation) and price per presentation before the revision. */
  readonly quantityBefore: number;
  readonly unitPriceBefore: number;
}

/** The rows the revision changes: those whose quantity or price differs from the order line's. */
export function changedRows(rows: readonly RevisionRow[]): RevisionRow[] {
  return rows.filter((row) => parseQuantity(row.quantity) !== row.quantityBefore || row.unitPrice !== row.unitPriceBefore);
}

/** The revised total: each row's amount once it can be read, else the line's amount before. */
export function revisedTotal(rows: readonly RevisionRow[]): number {
  return rows.reduce((sum, row) => {
    const amount = draftLineAmount({ quantity: row.quantity, unitPrice: row.unitPrice });
    return sum + (amount ?? lineAmount(row.quantityBefore, row.unitPriceBefore));
  }, 0);
}

/**
 * UC-PUR-011's body: the invoice, the reason and the quote trimmed (an empty quote left out: the order's own stays), and only the
 * changed lines; the lines not listed are kept as they are.
 */
export function revisionBody(
  invoiceId: string,
  reason: string,
  quoteReference: string,
  rows: readonly RevisionRow[]
): PurchaseOrderRevisionRequest {
  const quote = quoteReference.trim();
  return {
    invoiceId,
    reason: reason.trim(),
    ...(quote ? { quoteReference: quote } : {}),
    lines: changedRows(rows).map((row) => ({
      lineNo: row.lineNo,
      quantity: parseQuantity(row.quantity) ?? 0,
      unitPrice: row.unitPrice ?? 0
    }))
  };
}
