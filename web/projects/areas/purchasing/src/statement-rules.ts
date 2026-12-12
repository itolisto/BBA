import type { SupplierStatementMovement } from '@bba/api';
import { idFilterOf } from './order-rules';

/** No statement starts before it (UC-PAY-030 E3, BR-PAY-040). */
export const FIRST_STATEMENT_DATE = '2026-01-01';
/** `from` and `to` at most this many days apart, 366 counted inclusively (UC-PAY-030 E3, as UC-SAL-025 E3). */
export const MAX_STATEMENT_DAYS = 366;

export type SupplierMovementKind = SupplierStatementMovement['kind'];

/** The movements' kinds (BR-PAY-040), in the order the use case names them; each has its label at `purchasing.statement.kind.<KIND>`. */
export const SUPPLIER_MOVEMENT_KINDS: readonly SupplierMovementKind[] = [
  'INVOICE',
  'INVOICE_VOID',
  'PAYMENT',
  'PAYMENT_VOID',
  'ADVANCE_APPLICATION',
  'ADVANCE_APPLICATION_VOID',
  'CREDIT_NOTE',
  'CREDIT_NOTE_VOID',
  'REGULARISATION',
  'REGULARISATION_VOID'
];

/** The statement's state as the URL holds it (`/compras/estado-de-cuenta?proveedor=&desde=&hasta=`). */
export interface StatementUrl {
  readonly proveedor?: string;
  readonly desde?: string;
  readonly hasta?: string;
}

/** What the API would refuse in the range (UC-PAY-030 E3), so the page says it instead of asking. */
export type StatementProblem = 'afterToday' | 'beforeStart' | 'order' | 'tooLong';

const ISO = /^(\d{4})-(\d{2})-(\d{2})$/;

/** A complete, real ISO date, or null. */
export function realDateOf(text: string | undefined): string | null {
  const match = text?.match(ISO);
  if (!match) return null;
  const [year, month, day] = [Number(match[1]), Number(match[2]), Number(match[3])];
  const date = new Date(Date.UTC(year, month - 1, day));
  return date.getUTCFullYear() === year && date.getUTCMonth() === month - 1 && date.getUTCDate() === day ? text! : null;
}

/** Days from one ISO date to another (negative when the second is earlier). */
export function daysBetween(from: string, to: string): number {
  return Math.round((Date.parse(`${to}T00:00:00Z`) - Date.parse(`${from}T00:00:00Z`)) / 86_400_000);
}

/**
 * The range the API reads (UC-PAY-030 A1): the URL's dates when they are real, else `to` today and `from` the 1st of January of
 * `to`'s year.
 */
export function statementRange(url: StatementUrl, today: string): { from: string; to: string } {
  const to = realDateOf(url.hasta) ?? today;
  const from = realDateOf(url.desde) ?? `${to.slice(0, 4)}-01-01`;
  return { from, to };
}

/** The first refusal of E3 the range would meet, in the API's order: `to` after today, `from` before 2026, the order, the length. */
export function statementProblem(range: { from: string; to: string }, today: string): StatementProblem | null {
  if (range.to > today) return 'afterToday';
  if (range.from < FIRST_STATEMENT_DATE) return 'beforeStart';
  if (range.from > range.to) return 'order';
  if (daysBetween(range.from, range.to) >= MAX_STATEMENT_DAYS) return 'tooLong';
  return null;
}

/** The supplier of the URL, or null when it names none (the page asks for one). */
export function statementSupplierOf(url: StatementUrl): string | null {
  return idFilterOf(url.proveedor);
}

/** The query of `GET /suppliers/{id}/account-statement`: only the URL's real dates, so the API's defaults apply to the rest. */
export function statementQuery(url: StatementUrl): { from?: string; to?: string } {
  const from = realDateOf(url.desde);
  const to = realDateOf(url.hasta);
  return { ...(from ? { from } : {}), ...(to ? { to } : {}) };
}

/** The label key of a movement's kind; the page shows the raw code when a kind has no label. */
export function movementKindKey(kind: string): string {
  return `purchasing.statement.kind.${kind}`;
}

/** The page of a movement's document: a supplier invoice's (`/compras/facturas/<id>`) or a payment's (`/compras/pagos/<id>`). */
export function documentRoute(movement: Pick<SupplierStatementMovement, 'documentType' | 'documentId'>): string[] {
  return movement.documentType === 'SUPPLIER_PAYMENT'
    ? ['/compras/pagos', movement.documentId]
    : ['/compras/facturas', movement.documentId];
}

/** The days past due of an open invoice in the agings' tones (UC-SAL-006 step 5): 61 to 90 days warning, more than 90 danger. */
export function pastDueTone(days: number): 'warning' | 'danger' | null {
  if (days > 90) return 'danger';
  if (days > 60) return 'warning';
  return null;
}

/** The file name of the CSV (UC-PAY-030 A2), by the range the API answered. */
export function statementFileName(from: string, to: string): string {
  return `estado-de-cuenta-proveedor-${from}-${to}.csv`;
}
