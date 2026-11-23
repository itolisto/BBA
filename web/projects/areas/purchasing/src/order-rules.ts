import type { OrderRoundView, OrderStepView, PurchaseOrderLineRequest, PurchaseOrderRequest, PurchaseOrderResponse } from '@bba/api';
import { type StatusTone, parseQuantity } from '@bba/ui';

export type OrderStatus = PurchaseOrderResponse['status'];
export type LineKind = PurchaseOrderLineRequest['kind'];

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

/** BR-PUR-006: the three kinds of line, the inventory one first (the form's default). */
export const LINE_KINDS: readonly LineKind[] = ['INVENTARIO', 'ACTIVO_FIJO', 'GASTO'];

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
export const MAX_LINE_QUANTITY = 1_000_000_000;
export const MAX_UNIT_PRICE = 1_000_000_000_000;

/** BR-PUR-001: the limits of levels 1 and 2 in cents, IVA included; level 1 is also the quote threshold (BR-PUR-003). */
export const LEVEL_1_LIMIT = 500_000;
export const LEVEL_2_LIMIT = 2_500_000;

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
const ISO = /^\d{4}-\d{2}-\d{2}$/;

/** The list's state as the URL holds it (`?estado=BORRADOR,APROBADA&proveedor=&sucursal=&desde=&hasta=&q=&orden=&pagina=`). */
export interface OrderListUrl {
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
  const status = statusFilterOf(url.estado);
  const supplier = idFilterOf(url.proveedor);
  const branch = idFilterOf(url.sucursal);
  const from = dateFilterOf(url.desde);
  const to = dateFilterOf(url.hasta);
  const q = searchOf(url.q);
  return {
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

/**
 * A line's amount in cents (BR-PUR-006): quantity in thousandths times the unit price in cents, over 1000, rounded half up once.
 * BigInt, because the limits reach 10^21, past the integers a double holds exactly.
 */
export function lineAmount(quantity: number, unitPrice: number): number {
  return Number((BigInt(quantity) * BigInt(unitPrice) + 500n) / 1000n);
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
  readonly quantity: string;
  readonly unitPrice: number | null;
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
        unitPrice: line.unitPrice ?? 0
      };
    })
  };
}

/** A field error's path split into the line it names (0-based) and the field, or the header field alone. */
export function fieldPath(path: string): { line: number | null; field: string } {
  const match = /^lines\[(\d+)\](?:\.(\w+))?$/.exec(path);
  if (match) return { line: Number(match[1]), field: match[2] ?? '' };
  return { line: null, field: path };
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
 * The actions the order's status, the user's permissions, the level and the round allow (UC-PUR-002 step 5): the creator changes,
 * submits or cancels a draft (BR-PUR-002); the reviewer reviews or rejects a pending order and the authoriser of the level
 * authorises or rejects a reviewed one (BR-PUR-001); an approved order is cancelled with `purchase_order.cancel`. Someone who holds
 * the permission but submitted or reviewed the round sees the action disabled with the reason (BR-APR-002).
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
  const reviewing = order.status === 'PENDIENTE_REVISION' && can('purchase_order.review');
  const authorising = order.status === 'PENDIENTE_AUTORIZACION' && can('purchase_order.approve');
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
 * The timeline of UC-PUR-002: Carga, Revisión, and Autorización for level 2 and 3 (ADR-0017, amendment 2: one step after the
 * submission for level 1, two above), from the newest round's steps. A rejection is the review's when nothing was validated yet,
 * else the authorisation's.
 */
export function timelineOf(
  order: Pick<PurchaseOrderResponse, 'status' | 'approvalLevel'> & { rounds?: OrderRoundView[] | null }
): StageView[] {
  const steps = order.rounds?.[0]?.steps ?? [];
  const find = (kind: OrderStepView['kind']) => steps.find((step) => step.kind === kind) ?? null;
  const submit = find('SUBMIT');
  const validate = find('VALIDATE');
  const approve = find('APPROVE');
  const reject = find('REJECT');
  const one = order.approvalLevel === 1;

  const capture: StageView = submit
    ? { stage: 'capture', state: 'done', step: submit }
    : { stage: 'capture', state: order.status === 'BORRADOR' ? 'current' : 'pending', step: null };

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
