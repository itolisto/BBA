import type { StoreCreditBatchHold, StoreCreditBatchResponse } from '@bba/api';
import { type StatusTone, type XlsxSheet, formatDate, formatMoney } from '@bba/ui';
import { monthText } from './store-credit-rules';

/**
 * The pure logic of the store-credit batch tabs (UC-SAL-050..059, BR-SAL-047, BR-SAL-048; V270 build, slice A2): the batch's tone, the
 * holds' reasons and what reconciles them, the amounts of RR.HH.'s returned workbook read as integer cents without a float, the local
 * mirror of the server's checks of that return (the server decides again) and who may apply a batch. Nothing here decides anything
 * the API does not.
 */

export type BatchStatus = StoreCreditBatchResponse['status'];
export const BATCH_STATUSES: readonly BatchStatus[] = ['EMITIDA', 'APLICADA'];

/** What a batch shows as its state: its status, or closed without deductions (`APLICADA` with nothing received, UC-SAL-056 A6). */
export type ShownBatchStatus = BatchStatus | 'SIN_DESCUENTOS';

export const shownStatusOf = (batch: { status: BatchStatus; received?: number | null }): ShownBatchStatus =>
  batch.status === 'APLICADA' && batch.received === 0 ? 'SIN_DESCUENTOS' : batch.status;

/** A batch waiting for its return is a warning; an applied one is done; one closed without deductions collected nothing. */
export const BATCH_TONE: Readonly<Record<ShownBatchStatus, StatusTone>> = {
  EMITIDA: 'warning',
  APLICADA: 'success',
  SIN_DESCUENTOS: 'neutral'
};

/** The body that closes a batch without deductions: the server takes a 0 only with its confirmation (UC-SAL-056 A6). */
export const CLOSE_AT_ZERO = { received: 0, closeWithoutDeductions: true } as const;

/** The batch statuses the URL's comma list names, in the API's order; an unknown value is dropped. */
export function batchStatusesOf(estado: string | undefined): BatchStatus[] {
  const asked = new Set((estado ?? '').split(','));
  return BATCH_STATUSES.filter((status) => asked.has(status));
}

// ---- holds (UC-SAL-050, UC-SAL-057) ----------------------------------------------------------------------------------------------

export type HoldReason = StoreCreditBatchHold['reasons'][number];
export const HOLD_REASONS: readonly HoldReason[] = ['OTHER', 'OUTSIDE_PAYMENT', 'CHANGED', 'NO_MATRIX', 'OUT_OF_RANGE', 'THIRD_PURCHASE'];

/** The four kinds of a reconciliation (UC-SAL-057). */
export type ReconcileKind = 'OUTSIDE_PAYMENT' | 'CHANGED' | 'OUT_OF_RANGE' | 'THIRD_PURCHASE';
export const RECONCILE_KINDS: readonly ReconcileKind[] = ['OUTSIDE_PAYMENT', 'CHANGED', 'OUT_OF_RANGE', 'THIRD_PURCHASE'];

/** The kinds that state the money taken outside the batch, and the ones that set the Souvenirs' instalments. */
export const isOutsideKind = (kind: ReconcileKind): boolean => kind === 'OUTSIDE_PAYMENT' || kind === 'CHANGED';

/** UC-SAL-057 E2: the instalments a reconciliation may set, and the reason's length. */
export const MIN_INSTALMENTS = 1;
export const MAX_INSTALMENTS = 120;
export const RECONCILE_REASON_MIN = 5;
export const RECONCILE_REASON_MAX = 500;

/**
 * The kinds a hold offers "Conciliar": a hold of the whole invoice (`WHOLE`) is lifted by stating the outside money of the reasons it
 * has; a hold of the Souvenirs only (`SOUVENIRS`) by setting their instalments. A hold the server calls not liftable (`OTHER`: the
 * invoice is collected by ordinary receipts) offers none, and neither does one that waits only for a matrix in force (`NO_MATRIX`:
 * approving a version lifts it, UC-CLI-030).
 */
export function reconcileKindsOf(hold: Pick<StoreCreditBatchHold, 'liftable' | 'part' | 'reasons'>): ReconcileKind[] {
  if (!hold.liftable) return [];
  const asked = new Set<string>(hold.reasons);
  const kinds: readonly ReconcileKind[] = hold.part === 'SOUVENIRS' ? ['OUT_OF_RANGE', 'THIRD_PURCHASE'] : ['OUTSIDE_PAYMENT', 'CHANGED'];
  return kinds.filter((kind) => asked.has(kind));
}

// ---- amounts (BR-SAL-048: cents, never a float) ---------------------------------------------------------------------------------

/** What a cell may hold at most, in cents (the server's bound, UC-SAL-055 E3). */
export const MAX_RETURN_CENTS = 1_000_000_000_000;

/**
 * The cents of an amount in quetzales written as plain decimal text (`1500`, `1500.5`, `1500.05`), with no float step; null when the
 * text is not a non-negative number with at most two decimals, or is above [MAX_RETURN_CENTS]. A thousands separator is not read.
 */
export function quetzalesToCents(text: string): number | null {
  const match = /^(\d{1,13})(?:\.(\d{1,2}))?$/.exec(text.trim());
  if (!match) return null;
  const cents = Number(match[1]) * 100 + Number((match[2] ?? '').padEnd(2, '0') || '0');
  return cents <= MAX_RETURN_CENTS ? cents : null;
}

// ---- RR.HH.'s returned workbook (UC-SAL-055) ------------------------------------------------------------------------------------

/** The sheet the file is read from, and where its cells are (UC-SAL-054's template, zero-based rows and columns). */
export const RETURN_SHEET = 'PLANILLA';
const FIRST_ROW = 9;
const CELL = {
  period: [4, 3],
  batch: [6, 11],
  headerRow: 8,
  sap: 1,
  groceries: 7,
  souvenirs: 8
} as const;
const HEADERS: readonly [number, string][] = [
  [CELL.sap, 'Código SAP'],
  [CELL.groceries, 'Abarrotes'],
  [CELL.souvenirs, 'Souvenirs']
];

export type ReturnGroup = 'AB' | 'SO';

/** One row of the returned workbook: the sheet's row (1-based), the SAP code as written and the two amounts in cents. */
export interface ReturnRow {
  readonly row: number;
  readonly sap: string;
  readonly groceries: number;
  readonly souvenirs: number;
}

/** Why the file, or one of its rows, cannot be sent; `BATCH`, `PERIOD`, `UNKNOWN`, `REPEATED`, `ABOVE_SENT` and `NOT_CENTS` are the server's own reasons. */
export type ReturnProblemReason = 'HEADERS' | 'EMPTY' | 'BATCH' | 'PERIOD' | 'UNKNOWN' | 'REPEATED' | 'ABOVE_SENT' | 'NOT_CENTS';

export interface ReturnProblem {
  readonly reason: ReturnProblemReason;
  readonly row?: number;
  readonly sap?: string;
  readonly group?: ReturnGroup;
  /** For `ABOVE_SENT`: what the batch sent, in cents. */
  readonly sent?: number;
}

/** The workbook as read: the cells that identify it, its rows and the problems of reading them (rows with a bad amount are left out). */
export interface ReturnRead {
  readonly batch: string | null;
  readonly period: string | null;
  readonly rows: readonly ReturnRow[];
  readonly problems: readonly ReturnProblem[];
}

const cellOf = (sheet: XlsxSheet, row: number, column: number): string => (sheet.rows[row]?.[column] ?? '').trim();

/**
 * Reads the sheet `PLANILLA` of RR.HH.'s return: the period (`D5`), the batch's id (`L7`) and, from row 10 until the first empty
 * `B`, each row's Código SAP, Abarrotes (`H`) and Souvenirs (`I`) as cents. An empty amount is 0; an amount that is not a number
 * with at most two decimals is a `NOT_CENTS` problem naming its row, SAP code and group (the row is not sent). Missing column
 * headers are `HEADERS` (a file that is not the template). Pure: [sheet] is what `readXlsx(bytes, undefined, 'PLANILLA')` gave.
 */
export function readReturnSheet(sheet: XlsxSheet): ReturnRead {
  const problems: ReturnProblem[] = [];
  if (HEADERS.some(([column, title]) => cellOf(sheet, CELL.headerRow, column) !== title)) problems.push({ reason: 'HEADERS' });
  const rows: ReturnRow[] = [];
  for (let at = FIRST_ROW; at < sheet.rows.length; at++) {
    const sap = cellOf(sheet, at, CELL.sap);
    if (sap === '') break;
    const amounts = (['AB', 'SO'] as const).map((group) => {
      const text = cellOf(sheet, at, group === 'AB' ? CELL.groceries : CELL.souvenirs);
      const cents = text === '' ? 0 : quetzalesToCents(text);
      if (cents === null) problems.push({ reason: 'NOT_CENTS', row: at + 1, sap, group });
      return cents;
    });
    if (amounts[0] !== null && amounts[1] !== null) rows.push({ row: at + 1, sap, groceries: amounts[0], souvenirs: amounts[1] });
  }
  if (rows.length === 0 && problems.length === 0) problems.push({ reason: 'EMPTY' });
  return {
    batch: cellOf(sheet, CELL.batch[0], CELL.batch[1]) || null,
    period: cellOf(sheet, CELL.period[0], CELL.period[1]) || null,
    rows,
    problems
  };
}

/** The key the server compares a SAP code by: without case or spaces. */
export const sapKey = (sap: string): string => sap.replace(/\s+/g, '').toLowerCase();

/** The SAP code the file names an associate by: its employee code, else its customer code (UC-SAL-054). */
export const sapOf = (associate: { employeeCode?: string | null; customerCode: string }): string =>
  associate.employeeCode ?? associate.customerCode;

type Sent = Pick<StoreCreditBatchResponse['associates'][number], 'customerCode' | 'employeeCode' | 'sentGroceries' | 'sentSouvenirs'>;

/**
 * The local mirror of the server's checks of a return (UC-SAL-055 E3), in the order the server answers them: the workbook's batch and
 * period against the open batch, then each row: an associate the batch did not send (`UNKNOWN`), one twice (`REPEATED`), a group
 * above what was sent (`ABOVE_SENT`). Every problem is listed, not only the first, so the user fixes the file once.
 */
export function checkReturn(
  read: ReturnRead,
  batch: Pick<StoreCreditBatchResponse, 'id' | 'month'> & { associates: readonly Sent[] }
): ReturnProblem[] {
  const problems: ReturnProblem[] = [...read.problems];
  if (read.batch !== null && read.batch.toLowerCase() !== batch.id.toLowerCase()) problems.push({ reason: 'BATCH' });
  if (read.period !== null && read.period !== batch.month) problems.push({ reason: 'PERIOD' });
  const sent = new Map(batch.associates.map((associate) => [sapKey(sapOf(associate)), associate]));
  const seen = new Set<string>();
  for (const row of read.rows) {
    const key = sapKey(row.sap);
    const associate = sent.get(key);
    if (!associate) {
      problems.push({ reason: 'UNKNOWN', row: row.row, sap: row.sap });
      continue;
    }
    if (seen.has(key)) {
      problems.push({ reason: 'REPEATED', row: row.row, sap: row.sap });
      continue;
    }
    seen.add(key);
    if (row.groceries > associate.sentGroceries) {
      problems.push({ reason: 'ABOVE_SENT', row: row.row, sap: row.sap, group: 'AB', sent: associate.sentGroceries });
    }
    if (row.souvenirs > associate.sentSouvenirs) {
      problems.push({ reason: 'ABOVE_SENT', row: row.row, sap: row.sap, group: 'SO', sent: associate.sentSouvenirs });
    }
  }
  return problems;
}

/** One associate of the batch with what it was sent, what the file returns and what stays in arrears. */
export interface ReturnLine {
  readonly sap: string;
  readonly customerCode: string;
  readonly legalName: string;
  readonly sentGroceries: number;
  readonly sentSouvenirs: number;
  readonly returnedGroceries: number;
  readonly returnedSouvenirs: number;
  readonly shortfall: number;
}

/** Every associate of the batch against the file's rows: one the file does not name returned nothing, all it was sent is short. */
export function returnLines(
  associates: readonly (Sent & Pick<StoreCreditBatchResponse['associates'][number], 'legalName'>)[],
  rows: readonly ReturnRow[]
): ReturnLine[] {
  const byKey = new Map(rows.map((row) => [sapKey(row.sap), row]));
  return associates.map((associate) => {
    const row = byKey.get(sapKey(sapOf(associate)));
    const returnedGroceries = row?.groceries ?? 0;
    const returnedSouvenirs = row?.souvenirs ?? 0;
    return {
      sap: sapOf(associate),
      customerCode: associate.customerCode,
      legalName: associate.legalName,
      sentGroceries: associate.sentGroceries,
      sentSouvenirs: associate.sentSouvenirs,
      returnedGroceries,
      returnedSouvenirs,
      shortfall: associate.sentGroceries + associate.sentSouvenirs - returnedGroceries - returnedSouvenirs
    };
  });
}

/** The body of `PUT .../return` (cents), with the workbook's own batch and period so the server checks them again. */
export function returnBody(read: ReturnRead): {
  batch?: string;
  period?: string;
  rows: { sap: string; groceries: number; souvenirs: number }[];
} {
  return {
    ...(read.batch ? { batch: read.batch } : {}),
    ...(read.period ? { period: read.period } : {}),
    rows: read.rows.map((row) => ({ sap: row.sap, groceries: row.groceries, souvenirs: row.souvenirs }))
  };
}

/** The total of the file, in cents. */
export const returnTotal = (rows: readonly Pick<ReturnRow, 'groceries' | 'souvenirs'>[]): number =>
  rows.reduce((sum, row) => sum + row.groceries + row.souvenirs, 0);

// ---- who may apply (UC-SAL-056, BR-SAL-048, R-36) -------------------------------------------------------------------------------

export type ApplyState = 'hidden' | 'enabled' | 'no-return' | 'emitter';

/**
 * "Aplicar pago": hidden to whoever lacks `store_credit.post` or when the batch is not `EMITIDA`; barred to whoever emitted it (an
 * administrator included: the server answers `SAL_STORE_CREDIT_EMITTER_NOT_APPLY` whatever the page shows); open otherwise. With no
 * return that deducts anything (none loaded, or one of zeros, which the server keeps as no row) there is nothing to apply: the page
 * offers to close the batch without deductions instead (`no-return`, A6).
 */
export function applyState(
  batch: Pick<StoreCreditBatchResponse, 'status' | 'emittedBy' | 'returnTotal'>,
  actor: { readonly userId: string | null; readonly canPost: boolean }
): ApplyState {
  if (!actor.canPost || batch.status !== 'EMITIDA') return 'hidden';
  if (actor.userId !== null && batch.emittedBy === actor.userId) return 'emitter';
  return batch.returnTotal === null || batch.returnTotal === undefined ? 'no-return' : 'enabled';
}

// ---- a refusal's params (the API sends cents and ISO dates; the web formats them) --------------------------------------------------

const MONEY_PARAMS = ['file', 'received', 'sent'] as const;
const DATE_PARAMS = ['min', 'max'] as const;
const MONTH_PARAMS = ['month', 'last'] as const;

/**
 * The params of a refusal as its text shows them: the amounts `file`, `received` and `sent` (cents) as `Q 1,500.00`, the dates `min`
 * and `max` as `DD/MM/YYYY` and the months `month` and `last` as `MM/YYYY`; any other param as it came.
 */
export function refusalParams(params: Readonly<Record<string, unknown>>): Record<string, unknown> {
  const shown: Record<string, unknown> = { ...params };
  for (const key of MONEY_PARAMS) if (typeof params[key] === 'number') shown[key] = `Q ${formatMoney(params[key])}`;
  for (const key of DATE_PARAMS) if (typeof params[key] === 'string') shown[key] = formatDate(params[key]);
  for (const key of MONTH_PARAMS) if (typeof params[key] === 'string') shown[key] = monthText(params[key]);
  return shown;
}
