import type { CustomerStatementMovement } from '@bba/api';
import { dateFilterOf, idFilterOf } from './sale-rules';

/** No statement starts before it (UC-SAL-025 E3, BR-SAL-032). */
export const FIRST_STATEMENT_DATE = '2026-01-01';
/** `from` and `to` at most this many days apart, 366 counted inclusively (UC-SAL-025 E3: a leap year's whole). */
export const MAX_STATEMENT_DAYS = 366;

export type CustomerMovementKind = CustomerStatementMovement['kind'];
export type StatementDocumentType = CustomerStatementMovement['documentType'];

/** The movements' kinds (BR-SAL-032), in the order the use case names them; each has its label at `sales.statement.kind.<KIND>`. */
export const CUSTOMER_MOVEMENT_KINDS: readonly CustomerMovementKind[] = [
  'SALE',
  'SALE_VOID',
  'RECEIPT',
  'RECEIPT_VOID',
  'CHEQUE_RETURN',
  'CHEQUE_RETURN_VOID',
  // Slices 15c and 15d: the customers' notes and the sale's fiscal notes.
  'NOTE_CARGO',
  'NOTE_CARGO_VOID',
  'NOTE_ABONO',
  'NOTE_ABONO_VOID',
  'SALE_NOTE',
  'SALE_NOTE_VOID',
  // Slice 15d stage 5: the debit note, a receivable of its own.
  'DEBIT_NOTE',
  'DEBIT_NOTE_VOID',
  // BR-SAL-050: what moved between an invoice's balance and what is owed back to the customer.
  'REFUND_TRANSFER'
];

/** The statement's state as the URL holds it (`/ventas/estado-de-cuenta?cliente=&desde=&hasta=`). */
export interface StatementUrl {
  readonly cliente?: string;
  readonly desde?: string;
  readonly hasta?: string;
}

/** What the API would refuse in the range (UC-SAL-025 E3), so the page says it instead of asking. */
export type StatementProblem = 'afterToday' | 'beforeStart' | 'order' | 'tooLong';

/** Days from one ISO date to another (negative when the second is earlier). */
export function daysBetween(from: string, to: string): number {
  return Math.round((Date.parse(`${to}T00:00:00Z`) - Date.parse(`${from}T00:00:00Z`)) / 86_400_000);
}

/**
 * The range the API reads (UC-SAL-025 A1): the URL's dates when they are real, else `to` today and `from` the 1st of January of
 * `to`'s year.
 */
export function statementRange(url: StatementUrl, today: string): { from: string; to: string } {
  const to = dateFilterOf(url.hasta) ?? today;
  const from = dateFilterOf(url.desde) ?? `${to.slice(0, 4)}-01-01`;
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

/** The customer of the URL, or null when it names none (the page asks for one). */
export function statementCustomerOf(url: StatementUrl): string | null {
  return idFilterOf(url.cliente);
}

/** The query of `GET /customers/{id}/account-statement`: only the URL's real dates, so the API's defaults apply to the rest. */
export function statementQuery(url: StatementUrl): { from?: string; to?: string } {
  const from = dateFilterOf(url.desde);
  const to = dateFilterOf(url.hasta);
  return { ...(from ? { from } : {}), ...(to ? { to } : {}) };
}

/** The label key of a movement's kind; the page shows the raw code when a kind has no label. */
export function movementKindKey(kind: string): string {
  return `sales.statement.kind.${kind}`;
}

/**
 * The page of a movement's document by its type: a sale's (`/ventas/<id>`), a receipt's (`/ventas/cobros/<id>`), a customer note's
 * (slice 15c) or a sale's fiscal note's (slice 15d).
 */
export function documentRoute(movement: Pick<CustomerStatementMovement, 'documentType' | 'documentId'>): string[] {
  switch (movement.documentType) {
    case 'RECEIPT':
      return ['/ventas/cobros', movement.documentId];
    case 'NOTE':
      return ['/ventas/notas-de-cargo-y-abono', movement.documentId];
    case 'SALE_NOTE':
    case 'DEBIT_NOTE':
      return ['/ventas/notas-de-credito-y-debito', movement.documentId];
    default:
      return ['/ventas', movement.documentId];
  }
}

/** The days past due of an open document in the aging's tones (UC-SAL-006 step 5): 61 to 90 days warning, more than 90 danger. */
export function pastDueTone(days: number): 'warning' | 'danger' | null {
  if (days > 90) return 'danger';
  if (days > 60) return 'warning';
  return null;
}

/** The file name of the CSV (UC-SAL-025 A2), by the range the API answered. */
export function statementFileName(from: string, to: string): string {
  return `estado-de-cuenta-cliente-${from}-${to}.csv`;
}
