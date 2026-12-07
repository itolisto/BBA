import type { OrderRoundView, OrderStepView, PurchaseOrderRequest, PurchaseOrderResponse } from '@bba/api';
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
    ...(quote ? { quoteReference: quote } : {}),
    ...(notes ? { notes } : {}),
    lines: lines.map((line) => {
      const description = line.description.trim();
      return {
        kind: line.kind,
        ...(line.kind === 'INVENTARIO' && line.productId ? { productId: line.productId } : {}),
        ...(description ? { description } : {}),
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
