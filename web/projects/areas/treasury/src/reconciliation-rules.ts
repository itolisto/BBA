import type { BankStatementResponse, BookItemResponse, CardSettlementResponse, StatementLineResponse } from '@bba/api';
import { type ApiError, errorKey } from '@bba/core';
import { type StatusTone, formatMoney } from '@bba/ui';
import type { MovementKind } from './movement-rules';

/** BR-TRE-009, BR-TRE-012: a statement's states, the open and closed ones listed by default (UC-TRE-010 A1). */
export const STATEMENT_STATUSES = ['ABIERTO', 'CERRADO', 'DESCARTADO'] as const;
export type StatementStatus = (typeof STATEMENT_STATUSES)[number];
export type LineStatus = StatementLineResponse['status'];
export type SettlementStatus = CardSettlementResponse['status'];

/** The status tones of components.md, "Status tone table". */
export const STATEMENT_TONE: Readonly<Record<StatementStatus, StatusTone>> = {
  ABIERTO: 'warning',
  CERRADO: 'success',
  DESCARTADO: 'neutral'
};
export const LINE_TONE: Readonly<Record<LineStatus, StatusTone>> = { PENDIENTE: 'warning', CONCILIADA: 'success', DESCARTADA: 'neutral' };
export const MATCH_TONE: Readonly<Record<'ACTIVA' | 'DESHECHA', StatusTone>> = { ACTIVA: 'success', DESHECHA: 'neutral' };
export const SETTLEMENT_TONE: Readonly<Record<SettlementStatus, StatusTone>> = { REGISTRADA: 'success', ANULADA: 'neutral' };
export const SETTLEMENT_STATUSES = ['REGISTRADA', 'ANULADA'] as const;

/** UC-TRE-010: the sortable fields, the latest month first by default. */
export const STATEMENT_SORTS = ['-period', 'period', 'bankAccount', '-bankAccount'] as const;
export const DEFAULT_STATEMENT_SORT = '-period';
/** UC-TRE-016: the sortable fields, the latest date first by default. */
export const SETTLEMENT_SORTS = ['-date', 'date', 'gross', '-gross'] as const;
export const DEFAULT_SETTLEMENT_SORT = '-date';

/** The limits of UC-TRE-018, UC-TRE-023, UC-TRE-024 and UC-TRE-025 (a reason), UC-TRE-015 E2 (a settlement). */
export const REASON_LENGTH = 500;
export const PROCESSOR_LENGTH = 80;
export const PROCESSOR_REFERENCE_LENGTH = 30;
/** UC-TRE-013 E2: a closing balance within ±1 000 000 000 000.00. */
export const MAX_CLOSING_BALANCE = 100_000_000_000_000;
/** UC-TRE-011 E2: at most 200 lines and 200 items in one match. */
export const MAX_MATCH_SIDE = 200;
/** UC-TRE-023: a live match is at version 1 (2 once removed); its `If-Match` is the match's, not the statement's. */
export const LIVE_MATCH_VERSION = 1;

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
const ISO = /^\d{4}-\d{2}-\d{2}$/;

export function idFilterOf(value: string | undefined): string | null {
  return UUID.test(value ?? '') ? value! : null;
}

export function dateFilterOf(value: string | undefined): string | null {
  return ISO.test(value ?? '') ? value! : null;
}

export function pageOf(pagina: string | undefined): number {
  const page = Math.floor(Number(pagina));
  return Number.isFinite(page) && page >= 1 ? page : 1;
}

/** A year of the statements: 2026 (the first the system takes, UC-TRE-009 E2) to the current one. */
export function yearFilterOf(anio: string | undefined, today: string): number | null {
  const year = Number(anio);
  return Number.isInteger(year) && year >= 2026 && year <= Number(today.slice(0, 4)) ? year : null;
}

export function statementStatusFilterOf(estado: string | undefined): StatementStatus | null {
  return (STATEMENT_STATUSES as readonly string[]).includes(estado ?? '') ? (estado as StatementStatus) : null;
}

export function settlementStatusFilterOf(estado: string | undefined): SettlementStatus | null {
  return (SETTLEMENT_STATUSES as readonly string[]).includes(estado ?? '') ? (estado as SettlementStatus) : null;
}

export function statementSortOf(orden: string | undefined): string {
  return (STATEMENT_SORTS as readonly string[]).includes(orden ?? '') ? orden! : DEFAULT_STATEMENT_SORT;
}

export function settlementSortOf(orden: string | undefined): string {
  return (SETTLEMENT_SORTS as readonly string[]).includes(orden ?? '') ? orden! : DEFAULT_SETTLEMENT_SORT;
}

/** The statements list's state as the URL holds it (`?cuenta=&anio=2026&estado=CERRADO&orden=bankAccount&pagina=2`). */
export interface StatementListUrl {
  readonly cuenta?: string;
  readonly anio?: string;
  readonly estado?: string;
  readonly orden?: string;
  readonly pagina?: string;
}

/** The query of `GET /bank-statements`; an unknown value of the URL is left out (the API would refuse it). */
export function statementListQuery(url: StatementListUrl, today: string, size: number) {
  const account = idFilterOf(url.cuenta);
  const year = yearFilterOf(url.anio, today);
  const status = statementStatusFilterOf(url.estado);
  return {
    ...(account ? { bankAccountId: account } : {}),
    ...(year ? { year } : {}),
    ...(status ? { status: [status] } : {}),
    sort: statementSortOf(url.orden),
    page: pageOf(url.pagina),
    size
  };
}

/** The card settlements list's state in the URL (`?cuenta=&procesador=&estado=&desde=&hasta=&orden=&pagina=`). */
export interface SettlementListUrl {
  readonly cuenta?: string;
  readonly procesador?: string;
  readonly estado?: string;
  readonly desde?: string;
  readonly hasta?: string;
  readonly orden?: string;
  readonly pagina?: string;
}

/** The query of `GET /card-settlements` (UC-TRE-016 A1). */
export function settlementListQuery(url: SettlementListUrl, size: number) {
  const account = idFilterOf(url.cuenta);
  const status = settlementStatusFilterOf(url.estado);
  const processor = (url.procesador ?? '').trim().slice(0, PROCESSOR_LENGTH);
  const from = dateFilterOf(url.desde);
  const to = dateFilterOf(url.hasta);
  return {
    ...(account ? { bankAccountId: account } : {}),
    ...(processor ? { processor } : {}),
    ...(status ? { status: [status] } : {}),
    ...(from ? { from } : {}),
    ...(to && !(from && from > to) ? { to } : {}),
    sort: settlementSortOf(url.orden),
    page: pageOf(url.pagina),
    size
  };
}

/** UC-TRE-019: the statement page's three views, in the query string (`?vista=conciliadas`); "Pendientes" by default. */
export const STATEMENT_VIEWS = ['pendientes', 'conciliadas', 'descartadas'] as const;
export type StatementView = (typeof STATEMENT_VIEWS)[number];

export function viewOf(vista: string | undefined): StatementView {
  return (STATEMENT_VIEWS as readonly string[]).includes(vista ?? '') ? (vista as StatementView) : 'pendientes';
}

/** A month of a year. */
export interface Period {
  readonly year: number;
  readonly month: number;
}

export function periodOf(iso: string): Period {
  return { year: Number(iso.slice(0, 4)), month: Number(iso.slice(5, 7)) };
}

export function nextPeriod(period: Period): Period {
  return period.month === 12 ? { year: period.year + 1, month: 1 } : { year: period.year, month: period.month + 1 };
}

export function comparePeriods(a: Period, b: Period): number {
  return a.year - b.year || a.month - b.month;
}

/** The first and last day of a month, ISO. */
export function monthStart(period: Period): string {
  return `${period.year}-${String(period.month).padStart(2, '0')}-01`;
}

export function monthEnd(period: Period): string {
  const last = new Date(Date.UTC(period.year, period.month, 0)).getUTCDate();
  return `${period.year}-${String(period.month).padStart(2, '0')}-${String(last).padStart(2, '0')}`;
}

/**
 * The month "Importar estado de cuenta" proposes (UC-TRE-009 step 1): the month after the account's latest statement, never after
 * the current month (a later month is refused, E2); the current month when the account has none.
 */
export function defaultImportPeriod(latest: Period | null, today: string): Period {
  const current = periodOf(today);
  if (!latest) return current;
  const next = nextPeriod(latest);
  return comparePeriods(next, current) > 0 ? (comparePeriods(latest, current) > 0 ? current : latest) : next;
}

/** The months a statement can be imported for: January 2026 to the current month, newest first. */
export function importablePeriods(today: string): Period[] {
  const current = periodOf(today);
  const out: Period[] = [];
  for (let period: Period = { year: 2026, month: 1 }; comparePeriods(period, current) <= 0; period = nextPeriod(period))
    out.unshift(period);
  return out;
}

/** What blocks "Conciliar" for a selection (UC-TRE-011 E6 and E7), or null when the server may take it. */
export type SelectionProblem = 'NO_LINES' | 'NO_ITEMS' | 'MANY_TO_MANY' | 'TOO_MANY' | 'UNBALANCED' | 'ITEMS_NOT_ZERO' | 'NEEDS_APPROVER';

export interface SelectionSummary {
  readonly lineCount: number;
  readonly itemCount: number;
  readonly linesTotal: number;
  readonly itemsTotal: number;
  /** The lines' total less the items' total, in cents; 0 when they agree to the cent. */
  readonly difference: number;
  readonly problem: SelectionProblem | null;
  /** 10a-2 (A5): two or more book items and no line, taken when they add up to zero ("Conciliar sin línea del banco"). */
  readonly itemsAlone: boolean;
}

/**
 * UC-TRE-011 step 1: the totals of the lines and the book items selected and their difference. One to one, one to many and many to
 * one are taken; many to many, an empty side or totals that differ by one cent are not (the server decides again, E6, E7). Since
 * 10a-2 (A5) two or more book items with no line are taken when they add up to zero: a deposit the bank never credited and its
 * correction, a cheque and its return, an entry and the entry that undoes it.
 */
export function selectionOf(
  lineAmounts: readonly number[],
  itemAmounts: readonly number[],
  approval?: { readonly oneChain: boolean; readonly approver: boolean }
): SelectionSummary {
  const linesTotal = lineAmounts.reduce((sum, amount) => sum + amount, 0);
  const itemsTotal = itemAmounts.reduce((sum, amount) => sum + amount, 0);
  const lineCount = lineAmounts.length;
  const itemCount = itemAmounts.length;
  let problem: SelectionProblem | null = null;
  const itemsAlone = lineCount === 0 && itemCount >= 2;
  if (itemsAlone) {
    problem = itemCount > MAX_MATCH_SIDE ? 'TOO_MANY' : itemsTotal !== 0 ? 'ITEMS_NOT_ZERO' : null;
    // A5 (the user's decision of 2026-11-27): book items alone outside one document chain need bank.approve.
    if (problem === null && approval && !approval.oneChain && !approval.approver) problem = 'NEEDS_APPROVER';
  } else if (lineCount === 0) problem = 'NO_LINES';
  else if (itemCount === 0) problem = 'NO_ITEMS';
  else if (lineCount > 1 && itemCount > 1) problem = 'MANY_TO_MANY';
  else if (lineCount > MAX_MATCH_SIDE || itemCount > MAX_MATCH_SIDE) problem = 'TOO_MANY';
  else if (linesTotal !== itemsTotal) problem = 'UNBALANCED';
  return { lineCount, itemCount, linesTotal, itemsTotal, difference: linesTotal - itemsTotal, problem, itemsAlone };
}

/**
 * UC-TRE-011 A5 (BR-TRE-011 as revised, the user's decision of 2026-11-27): whether book items belong to one document chain, as the
 * server decides it: all lines of one entry, or all of documents whose `chain` (UC-TRE-021: a deposit for itself and its corrections,
 * a receipt for itself and its returns) is the same. An item without a chain (a bank movement, a manual entry) chains only its entry.
 * An entry and its own reversal, and nothing else, are one chain too (BR-TRE-011 as revised, user decision 2026-12-07, conflict #13).
 */
export function oneChain(
  items: readonly (Pick<BookItemResponse, 'entryId' | 'chain'> & { readonly counterpartEntryId?: string | null })[]
): boolean {
  const entries = new Set(items.map((item) => item.entryId));
  if (entries.size <= 1) return true;
  if (entries.size === 2) {
    const [first, second] = [...entries];
    const counterpart = (entry: string) => items.find((item) => item.entryId === entry)?.counterpartEntryId;
    if (counterpart(first) === second && counterpart(second) === first) return true;
  }
  const keys = items.map((item) => (item.chain ? `${item.chain.type}:${item.chain.id}` : null));
  return keys.every((key) => key !== null) && new Set(keys).size === 1;
}

/** UC-TRE-013 step 1: what the close dialog shows for a typed closing balance (null while nothing valid is typed). */
export interface CloseFigures {
  /** The opening balance, or null when it is not known (the previous month not closed). */
  readonly opening: number | null;
  readonly linesTotal: number;
  /** The opening plus the lines: the final balance the lines give. */
  readonly computed: number | null;
  readonly bookBalance: number;
  /** Book debits less book credits not on the statement (deposits in transit less cheques outstanding). */
  readonly outstandingBook: number;
  /** Bank credits less bank debits not in the books. */
  readonly outstandingBank: number;
  /** The book balance less the outstanding book items plus the outstanding bank lines: what the bank's balance must be. */
  readonly adjustedBook: number;
  /** The typed balance less the computed one (E5): not 0 when a line is missing or the typed balance is wrong. */
  readonly linesDifference: number | null;
  /** The typed balance less the adjusted book balance (E6). */
  readonly bookDifference: number | null;
}

export function closeFigures(
  statement: Pick<BankStatementResponse, 'openingBalance' | 'linesTotal' | 'bookBalance' | 'outstanding'>,
  closing: number | null
): CloseFigures {
  const opening = statement.openingBalance ?? null;
  const computed = opening === null ? null : opening + statement.linesTotal;
  const outstandingBook = statement.outstanding.bookDebits - statement.outstanding.bookCredits;
  const outstandingBank = statement.outstanding.bankCredits - statement.outstanding.bankDebits;
  const adjustedBook = statement.bookBalance - outstandingBook + outstandingBank;
  return {
    opening,
    linesTotal: statement.linesTotal,
    computed,
    bookBalance: statement.bookBalance,
    outstandingBook,
    outstandingBank,
    adjustedBook,
    linesDifference: closing === null || computed === null ? null : closing - computed,
    bookDifference: closing === null ? null : closing - adjustedBook
  };
}

/** The closing balance the dialog proposes: the last line's running balance, else the opening plus the lines (UC-TRE-013 step 1). */
export function proposedClosing(statement: Pick<BankStatementResponse, 'lastBalance' | 'openingBalance' | 'linesTotal'>): number | null {
  if (statement.lastBalance !== null && statement.lastBalance !== undefined) return statement.lastBalance;
  return statement.openingBalance === null || statement.openingBalance === undefined
    ? null
    : statement.openingBalance + statement.linesTotal;
}

/**
 * A signed amount typed by a person as integer cents: digits with an optional "-" before them, a "." for the cents (at most two) and
 * "," between thousands; null when it is not one. No floating point.
 */
export function parseSignedMoney(text: string): number | null {
  const value = text.trim().replace(/^Q\s*/i, '');
  const negative = value.startsWith('-');
  const body = (negative ? value.slice(1) : value).trim().replace(/^Q\s*/i, '');
  const match = /^(\d{1,3}(?:,\d{3})+|\d+)?(?:\.(\d{1,2}))?$/.exec(body);
  if (body === '' || !match || (match[1] === undefined && match[2] === undefined)) return null;
  const cents = Number((match[1] ?? '0').replace(/,/g, '')) * 100 + Number((match[2] ?? '0').padEnd(2, '0'));
  if (!Number.isSafeInteger(cents)) return null;
  return negative && cents !== 0 ? -cents : cents;
}

/**
 * UC-TRE-022: the translation key and values of a suggestion's reason. `days` is the book item's date less the line's: below zero the
 * books recorded it before the bank (parity-10a P6, P7).
 */
export function suggestionReason(pair: { reason: string; days: number }): { key: string; params: Record<string, number> } {
  const base = 'treasury.suggestionReason.';
  if (pair.reason !== 'DATE') return { key: base + pair.reason, params: {} };
  const days = Math.abs(pair.days);
  if (days === 0) return { key: base + 'DATE_SAME', params: {} };
  const side = pair.days < 0 ? 'BEFORE' : 'AFTER';
  return { key: base + 'DATE_' + side + (days === 1 ? '_ONE' : ''), params: { days } };
}

/** UC-TRE-012: the kinds a line's sign allows, the default first (a debit note below zero, a deposit above). */
export function lineKinds(amount: number): MovementKind[] {
  return amount > 0 ? ['DEPOSITO', 'NOTA_CREDITO_BANCARIA'] : ['NOTA_DEBITO_BANCARIA', 'TRANSFERENCIA'];
}

/**
 * BR-TRE-015 (UC-TRE-012 step 1, UC-TRE-015, UC-POS-010 A1, UC-SAL-011 A1): a document recorded from a line is dated within the
 * statement's month, from the later of the line's date and the month's first day (a carried line) to the earlier of the month end and
 * [today] (the user's decision of 2026-11-27: never after today); the server shares one window too. `min` is after `max` for a line
 * dated after today (an empty window, which the server refuses too).
 */
export function lineDateWindow(line: Pick<StatementLineResponse, 'date'>, statement: Period, today: string): { min: string; max: string } {
  const start = monthStart(statement);
  const end = monthEnd(statement);
  return { min: line.date > start ? line.date : start, max: today < end ? today : end };
}

/**
 * Whether a line's window is empty: the line is dated after today (BR-TRE-015 as revised 2026-11-27), so nothing can be recorded
 * from it until that day. The dialogs say so in words and keep their submit off, instead of a range that reads backwards.
 */
export function lineWindowEmpty(window: { readonly min: string; readonly max: string }): boolean {
  return window.min > window.max;
}

/**
 * UC-TRE-015 step 1: the commission is the gross less the line's amount, which is the net, less (since slice 14f, BR-TRE-014 as
 * revised) the IVA the processor withheld; null until the gross is typed.
 */
export function settlementFee(gross: number | null, net: number, vatWithheld = 0): number | null {
  return gross === null ? null : gross - net - vatWithheld;
}

/**
 * Slice 14f stage 4 (UC-TRE-015, BR-TRE-014 as revised): the IVA rate a card's gross carries and the share of that IVA a card
 * processor withholds, both in basis points. They mirror the backend's dated parameters (the IVA rate of BR-TAX-001 and the IVA
 * agents' rate of BR-TAX-011, 15 % from 2026-01-01), provisional on the accountant's answers (c-50 a, a-39); the server decides and
 * only refuses a withholding that leaves the bank nothing (E10).
 */
export const SETTLEMENT_VAT_RATE_BP = 1200;
export const SETTLEMENT_VAT_WITHHOLDING_RATE_BP = 1500;

/** a × b / c rounded half up, for non-negative integers (BigInt: amounts reach 10^12 cents). */
function mulDivHalfUp(a: number, b: number, c: number): number {
  const product = BigInt(a) * BigInt(b);
  const divisor = BigInt(c);
  return Number((product * 2n + divisor) / (2n * divisor));
}

/** The IVA inside a gross that includes it: gross − round half up(gross / 1.12). */
export function vatInsideGross(gross: number): number {
  if (!Number.isInteger(gross) || gross <= 0) return 0;
  return gross - mulDivHalfUp(gross, 10_000, 10_000 + SETTLEMENT_VAT_RATE_BP);
}

/**
 * The IVA withheld the dialog suggests (UC-TRE-015, slice 14f stage 4): 15 % of the IVA inside the gross, rounded half up; null
 * until a gross above 0 is typed. A suggestion only: the person types what the processor's statement says.
 */
export function suggestedSettlementVatWithheld(gross: number | null): number | null {
  if (gross === null || !Number.isInteger(gross) || gross <= 0) return null;
  return mulDivHalfUp(vatInsideGross(gross), SETTLEMENT_VAT_WITHHOLDING_RATE_BP, 10_000);
}

/** A line carried from an earlier statement (UC-TRE-020 `carried`): it belongs to another statement of the account. */
export function isCarried(line: Pick<StatementLineResponse, 'statementId'>, statementId: string): boolean {
  return line.statementId !== statementId;
}

/** The params of a refusal whose money the text shows: cents formatted es-GT, months with two digits, a line from 1. */
const MONEY_PARAMS = [
  'gross',
  'available',
  'lineAmount',
  'amount',
  'linesTotal',
  'itemsTotal',
  'openingBalance',
  'closingBalance',
  'bookBalance',
  'outstandingBook',
  'outstandingBank',
  'difference',
  'expected',
  'balance'
];

export function reconciliationParams(error: Pick<ApiError, 'params'>): Record<string, unknown> {
  const params: Record<string, unknown> = { ...error.params };
  for (const name of MONEY_PARAMS) if (typeof params[name] === 'number') params[name] = formatMoney(params[name] as number);
  if (params['month'] !== undefined) params['month'] = String(params['month']).padStart(2, '0');
  if (typeof params['index'] === 'number') params['index'] = (params['index'] as number) + 1;
  if (Array.isArray(params['entries'])) params['entries'] = (params['entries'] as unknown[]).join(', ');
  return params;
}

/** The codes whose text depends on `params.reason` or `params.status` (UC-TRE-011 E4, E5; every E3). */
const BY_REASON = new Set(['TRE_LINE_STATUS_INVALID', 'TRE_MATCH_ITEM_INVALID']);
const BY_STATUS = new Set(['TRE_STATEMENT_STATUS_INVALID']);

/**
 * The translation of a reconciliation refusal, with what to do: a text of the area for the codes whose reason or state changes the
 * advice (`treasury.errors.<code>.<reason>`), else the code's text of `core`; the params formatted for the text either way.
 */
export function reconciliationError(error: Pick<ApiError, 'code' | 'params'>): { key: string; params: Record<string, unknown> } {
  const params = reconciliationParams(error);
  // A5 (slice 14c-1 stage d): book items alone outside one chain (an advance's refund and its payment among them) need bank.approve;
  // the server's 403 is said as the selection's own check says it.
  if (error.code === 'AUTH_FORBIDDEN' && error.params['permission'] === 'bank.approve') {
    return { key: 'treasury.selectionProblem.NEEDS_APPROVER', params: {} };
  }
  const reason = error.params['reason'];
  const status = error.params['status'];
  if (BY_REASON.has(error.code) && typeof reason === 'string') return { key: `treasury.errors.${error.code}.${reason}`, params };
  if (BY_STATUS.has(error.code) && typeof status === 'string') return { key: `treasury.errors.${error.code}.${status}`, params };
  // The receivables' balance comes only to a holder of report.read (fix round of 10a): without it, the text names the gross alone.
  if (error.code === 'TRE_CARD_SETTLEMENT_ABOVE_RECEIVABLE' && params['available'] === undefined) {
    return { key: 'treasury.errors.TRE_CARD_SETTLEMENT_ABOVE_RECEIVABLE_GROSS', params };
  }
  if (OWN_TEXTS.has(error.code)) return { key: `treasury.errors.${error.code}`, params };
  return { key: errorKey(error.code), params };
}

/** Codes the area says in its own words, with the way out the use case gives (the core text is the generic one). */
const OWN_TEXTS = new Set([
  'TRE_STATEMENT_PREVIOUS_OPEN',
  'TRE_RECONCILIATION_LINES_INCOMPLETE',
  'TRE_RECONCILIATION_UNBALANCED',
  'TRE_RECONCILIATION_MATCH_VOIDED',
  'TRE_RECONCILIATION_DOCUMENT_PENDING',
  'TRE_RECONCILIATION_NOT_LAST',
  'TRE_MATCH_UNBALANCED',
  'TRE_MATCH_SHAPE_INVALID',
  'TRE_LINE_AMOUNT_MISMATCH',
  'TRE_STATEMENT_LINE_DUPLICATE',
  'TRE_STATEMENT_BALANCE_CHAIN',
  'TRE_STATEMENT_PREVIOUS_MISSING',
  'TRE_STATEMENT_BEFORE_FIRST',
  'TRE_CARD_SETTLEMENT_ABOVE_RECEIVABLE',
  'TRE_ENTRY_RECONCILED',
  'TRE_MATCH_STATUS_INVALID',
  'JRN_PERIOD_CLOSED'
]);

/** A live match as the "Conciliadas" view shows it: its bank lines beside its book items (UC-TRE-019). */
export interface MatchGroup {
  readonly matchId: string;
  /** The statement the match was made in (the one its removal names, UC-TRE-023). */
  readonly statementId: string;
  readonly year: number;
  readonly month: number;
  readonly lines: readonly StatementLineResponse[];
  readonly items: readonly BookItemResponse[];
  /** The match's total: its lines' amounts, or its items' while none of its lines is on screen (a line carried from a month before). */
  readonly total: number;
  /** An item's entry was voided since (UC-TRE-011 A2): the close is refused until the match is removed (UC-TRE-013 E7). */
  readonly voided: boolean;
  /**
   * 10a-2 (A5): no line on screen and two or more items adding up to zero, a match of book items alone. Read from what is on screen
   * (the API names no match's line count here): a line of an earlier month matched here shows no line either, but its items add up
   * to the line's amount, never zero.
   */
  readonly itemsAlone: boolean;
}

/**
 * The matches of the lines and the items on screen, grouped by match, in the order of their first line (else item) date. A line of
 * this statement matched in a later one carries that statement's id and month.
 */
export function matchGroups(lines: readonly StatementLineResponse[], items: readonly BookItemResponse[]): MatchGroup[] {
  const groups = new Map<
    string,
    { ref: { statementId: string; year: number; month: number }; lines: StatementLineResponse[]; items: BookItemResponse[] }
  >();
  const group = (match: NonNullable<StatementLineResponse['match']>) => {
    let found = groups.get(match.id);
    if (!found) {
      found = { ref: { statementId: match.statementId, year: match.year, month: match.month }, lines: [], items: [] };
      groups.set(match.id, found);
    }
    return found;
  };
  for (const line of lines) if (line.match) group(line.match).lines.push(line);
  for (const item of items) if (item.match) group(item.match).items.push(item);
  const sum = (amounts: number[]) => amounts.reduce((total, amount) => total + amount, 0);
  const first = (g: { lines: StatementLineResponse[]; items: BookItemResponse[] }) => g.lines[0]?.date ?? g.items[0]?.date ?? '';
  return [...groups.entries()]
    .map(([matchId, g]) => ({
      matchId,
      ...g.ref,
      lines: g.lines,
      items: g.items,
      total: g.lines.length > 0 ? sum(g.lines.map((line) => line.amount)) : sum(g.items.map((item) => item.amount)),
      voided: g.items.some((item) => item.entryStatus === 'VOIDED'),
      itemsAlone: g.lines.length === 0 && g.items.length >= 2 && sum(g.items.map((item) => item.amount)) === 0
    }))
    .sort((a, b) => first(a).localeCompare(first(b)) || a.matchId.localeCompare(b.matchId));
}

/** The key of a book item, a journal line: its entry and line number. */
export function itemKey(item: Pick<BookItemResponse, 'entryId' | 'lineNo'>): string {
  return `${item.entryId}:${item.lineNo}`;
}

// --- 10a-2: documents of `sales` recorded from a statement line (UC-POS-010 A1, UC-SAL-011 A1) ------------------------------------

/** A closed session's live deposit as "Corregir depósito de caja" picks it. */
export interface PickedDeposit {
  readonly amount: number;
  readonly credited: number;
  readonly depositDate: string;
  readonly bankAccountId: string | null;
  /** The deposit has a live correction already (UC-POS-010 E11: an amount from a line is only its first). */
  readonly corrected: boolean;
  /** The deposit's own book item is in a live match (E11, `MATCHED`). */
  readonly reconciled: boolean;
  /**
   * E5 (BR-POS-009 as revised, the user's decision of 2026-11-27): the caller is the session's cashier (`CASHIER`) or recorded the
   * deposit (`DEPOSIT_AUTHOR`); null for anyone else.
   */
  readonly barred: 'CASHIER' | 'DEPOSIT_AUTHOR' | null;
}

export type LineCorrection =
  | { readonly kind: 'OTRA_CUENTA' | 'FALTANTE' | 'SOBRANTE'; readonly amount: number }
  | { readonly problem: 'EQUAL' | 'CORRECTED' | 'RECONCILED' | 'NOT_CREDITED' | 'ABOVE_CREDITED' | 'CASHIER' | 'DEPOSIT_AUTHOR' };

/**
 * UC-POS-010 A1 step 1: the correction a pending line above zero gives a deposit. On another account's statement the bank credited
 * the deposit there (`OTRA_CUENTA` of the line's amount, within what the deposit still credits); on its own account's, the difference
 * between the deposit and the line is a shortage or an overage, only as the deposit's first live correction and while its own item
 * is unmatched; a line equal to the deposit corrects nothing (match them instead). The server decides again (E8, E11).
 */
export function lineCorrection(lineAmount: number, statementBankAccountId: string, deposit: PickedDeposit): LineCorrection {
  if (deposit.barred !== null) return { problem: deposit.barred };
  if (deposit.bankAccountId !== null && deposit.bankAccountId !== statementBankAccountId) {
    if (deposit.credited <= 0) return { problem: 'NOT_CREDITED' };
    return lineAmount > deposit.credited ? { problem: 'ABOVE_CREDITED' } : { kind: 'OTRA_CUENTA', amount: lineAmount };
  }
  if (lineAmount === deposit.amount) return { problem: 'EQUAL' };
  if (deposit.corrected) return { problem: 'CORRECTED' };
  if (deposit.reconciled) return { problem: 'RECONCILED' };
  return lineAmount < deposit.amount
    ? { kind: 'FALTANTE', amount: deposit.amount - lineAmount }
    : { kind: 'SOBRANTE', amount: lineAmount - deposit.amount };
}

/**
 * BR-TRE-015 for a document recorded from a line: from the later of the line's window start and the document's own date, to the
 * window's end (today at the latest, [lineDateWindow]); null when the window is empty (the document or the line is later).
 */
export function documentWindow(window: { min: string; max: string }, documentDate: string): { min: string; max: string } | null {
  const min = documentDate > window.min ? documentDate : window.min;
  return min > window.max ? null : { min, max: window.max };
}

/** UC-SAL-011 A1 step 1: the live cheque receipts of the account whose amount is the line's below zero, the newest first. */
export function returnCandidates<T extends { readonly amount: number; readonly form: string; readonly status: string }>(
  receipts: readonly T[],
  lineAmount: number
): T[] {
  return receipts.filter((receipt) => receipt.form === 'CHEQUE' && receipt.status === 'CONTABILIZADO' && receipt.amount === -lineAmount);
}

/**
 * UC-PAY-033 A1 step 1 (slice 14c-1 stage d): the paid advances whose balance holds the line's amount above zero, as listed (the
 * newest first).
 */
export function refundCandidates<T extends { readonly balance: number; readonly status: string }>(
  advances: readonly T[],
  lineAmount: number
): T[] {
  return advances.filter((advance) => advance.status === 'PAGADO' && lineAmount > 0 && advance.balance >= lineAmount);
}

/** UC-PAY-033 E9: the date a refund may not precede, the later of the advance's date and its posted payment's. */
export function refundFloor(advance: {
  readonly advanceDate: string;
  readonly payments?: readonly { readonly status: string; readonly paymentDate: string }[] | null;
}): string {
  return (advance.payments ?? [])
    .filter((payment) => payment.status === 'CONTABILIZADO')
    .reduce((latest, payment) => (payment.paymentDate > latest ? payment.paymentDate : latest), advance.advanceDate);
}

/** What a match pairs, whatever the order it was picked in: a retry of the same pairing keeps its `Idempotency-Key` (GEN-10). */
export function matchPairing(lineIds: readonly string[], items: readonly { entryId: string; lineNo: number }[]): string {
  return JSON.stringify([[...lineIds].sort(), items.map((item) => `${item.entryId}:${item.lineNo}`).sort()]);
}
