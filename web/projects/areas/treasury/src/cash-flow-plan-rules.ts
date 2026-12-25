import type { StatusTone } from '@bba/ui';

/** UC-REP-025: the tray's kinds, in the order the filter lists them. */
export const TRAY_KINDS = [
  'SUPPLIER_PAYMENT',
  'SAT_PAYMENT',
  'ADVANCE_REFUND',
  'RECEIPT',
  'RECEIPT_RETURN',
  'CASH_DEPOSIT',
  'CASH_DEPOSIT_CONFIRMATION',
  'CASH_DEPOSIT_CORRECTION',
  'CASH_SHORTAGE_REPAYMENT',
  'CARD_SETTLEMENT',
  'BANK_MOVEMENT',
  'SALE_NOTE_REFUND',
  'CUSTOMER_REFUND'
] as const;
export type TrayKind = (typeof TRAY_KINDS)[number];

/** The code that lets a person read each kind (BR-TRE-025); the filter offers only these. */
export const TRAY_KIND_CODE: Readonly<Record<TrayKind, string>> = {
  SUPPLIER_PAYMENT: 'payment.read',
  SAT_PAYMENT: 'payment.read',
  ADVANCE_REFUND: 'advance.read',
  RECEIPT: 'receipt.read',
  RECEIPT_RETURN: 'receipt.read',
  CASH_DEPOSIT: 'cash.read',
  CASH_DEPOSIT_CONFIRMATION: 'cash.read',
  CASH_DEPOSIT_CORRECTION: 'cash.read',
  CASH_SHORTAGE_REPAYMENT: 'cash.read',
  CARD_SETTLEMENT: 'bank.read',
  BANK_MOVEMENT: 'bank.read',
  SALE_NOTE_REFUND: 'sale.read',
  CUSTOMER_REFUND: 'customer_refund.read'
};

/** Every code that opens the tray (any one of them); `sale.read` alone does not, it only adds its kind (BR-TRE-025). */
export const TRAY_CODES = [...new Set(Object.values(TRAY_KIND_CODE))].filter((code) => code !== 'sale.read');

export const TRAY_STATUSES = ['PENDIENTE', 'CONTABILIZADO', 'RECHAZADO', 'ANULADO'] as const;
export type TrayStatus = (typeof TRAY_STATUSES)[number];

export const TRAY_TONE: Readonly<Record<TrayStatus, StatusTone>> = {
  PENDIENTE: 'warning',
  CONTABILIZADO: 'success',
  RECHAZADO: 'danger',
  ANULADO: 'neutral'
};

/** The page that shows a row: by its kind, on the row's `linkId` (UC-REP-025). */
export function trayLink(kind: string, linkId: string): string[] | null {
  switch (kind) {
    case 'SUPPLIER_PAYMENT':
      return ['/compras/pagos', linkId];
    case 'SAT_PAYMENT':
      return ['/compras/pagos-sat', linkId];
    case 'ADVANCE_REFUND':
      return ['/compras/anticipos/reintegros', linkId];
    case 'RECEIPT':
    case 'RECEIPT_RETURN':
      return ['/ventas/cobros', linkId];
    case 'CASH_DEPOSIT':
    case 'CASH_DEPOSIT_CONFIRMATION':
    case 'CASH_DEPOSIT_CORRECTION':
    case 'CASH_SHORTAGE_REPAYMENT':
      return ['/ventas/caja', linkId];
    case 'CARD_SETTLEMENT':
      return ['/tesoreria/liquidaciones', linkId];
    case 'BANK_MOVEMENT':
      return ['/tesoreria/movimientos', linkId];
    case 'SALE_NOTE_REFUND':
      return ['/ventas/notas-de-credito-y-debito', linkId];
    case 'CUSTOMER_REFUND':
      return ['/ventas/reembolsos', linkId];
    default:
      return null;
  }
}

/** A list filter from the URL: the known values of a comma-separated parameter, in their order. */
export function listFilterOf<T extends string>(value: string | undefined, known: readonly T[]): T[] {
  const asked = new Set((value ?? '').split(',').map((v) => v.trim()));
  return known.filter((v) => asked.has(v));
}

export interface TrayUrl {
  desde?: string;
  hasta?: string;
  tipo?: string;
  cuenta?: string;
  estado?: string;
  orden?: string;
  pagina?: string;
}

const ISO = /^\d{4}-\d{2}-\d{2}$/;
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

/** UC-REP-025's query from the page's URL: what is not valid is left out, so the API's defaults apply. */
export function trayQuery(url: TrayUrl, size: number) {
  const page = Number(url.pagina);
  return {
    from: url.desde && ISO.test(url.desde) ? url.desde : undefined,
    to: url.hasta && ISO.test(url.hasta) ? url.hasta : undefined,
    kind: listFilterOf(url.tipo, TRAY_KINDS),
    bankAccountId: url.cuenta && UUID.test(url.cuenta) ? url.cuenta : undefined,
    status: listFilterOf(url.estado, TRAY_STATUSES),
    sort: url.orden === 'date' ? 'date' : '-date',
    page: Number.isInteger(page) && page > 1 ? page : 1,
    size
  };
}

/** UC-REP-027's grain on the page (`?vista=semanas|meses`). */
export type Grain = 'WEEK' | 'MONTH';
export function grainOf(vista: string | undefined): Grain {
  return vista === 'meses' ? 'MONTH' : 'WEEK';
}

/** A scenario percentage from the URL: a whole number 0 to 200, else 100 (BR-TRE-024). */
export function pctOf(value: string | undefined): number {
  const n = Number(value);
  return value !== undefined && /^\d{1,3}$/.test(value) && n >= 0 && n <= 200 ? n : 100;
}

export type ReserveLight = 'VERDE' | 'AMARILLO' | 'ROJO';
export const LIGHT_TONE: Readonly<Record<ReserveLight, StatusTone>> = { VERDE: 'success', AMARILLO: 'warning', ROJO: 'danger' };

/** The largest amount a commitment takes, in cents (the table's check). */
export const MAX_COMMITMENT = 1_000_000_000_000;
export const DESCRIPTION_LENGTH = 200;
export const COUNTERPARTY_LENGTH = 120;
export const REASON_LENGTH = 500;

export interface CommitmentTyped {
  readonly rubroId: string;
  readonly description: string;
  readonly counterparty: string | null;
  readonly amount: number;
  readonly expectedDate: string;
}

interface CommitmentShape {
  readonly rubro: { readonly id: string };
  readonly description: string;
  readonly counterparty?: string | null;
  readonly amount: number;
  readonly expectedDate: string;
}

/** UC-TRE-038's body: only what changed, and the reason when the amount or the date did (BR-TRE-021). */
export function commitmentChanges(current: CommitmentShape, typed: CommitmentTyped, reason: string): Record<string, unknown> {
  const body: Record<string, unknown> = {};
  if (typed.rubroId !== current.rubro.id) body['rubroId'] = typed.rubroId;
  if (typed.description !== current.description) body['description'] = typed.description;
  if (typed.counterparty !== (current.counterparty ?? null)) body['counterparty'] = typed.counterparty;
  if (typed.amount !== current.amount) body['amount'] = typed.amount;
  if (typed.expectedDate !== current.expectedDate) body['expectedDate'] = typed.expectedDate;
  if ('amount' in body || 'expectedDate' in body) body['reason'] = reason;
  return body;
}
