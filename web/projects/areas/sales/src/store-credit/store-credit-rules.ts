import type { MatrixItem, MatrixRangeRequest, MatrixResponse, StoreCreditPlanItem } from '@bba/api';
import type { StatusTone } from '@bba/ui';

/**
 * The pure logic of "Descuentos por planilla" (UC-SAL-049, UC-CLI-026..033; V270 build, slice A1): the months the plans page offers,
 * the matrix grid's derived "Desde" column and its local check (the server's, UC-CLI-028 E3, decides), who may do what to a
 * version (BR-CLI-020, BR-APR-002) and the status tones. Nothing here decides anything the API does not.
 */

/** A plan's state (UC-SAL-049 step 3). */
export type PlanState = StoreCreditPlanItem['state'];

export const PLAN_STATES: readonly PlanState[] = ['PROGRAMADA', 'SOUVENIRS_PENDIENTES'];

/** A scheduled plan is informative; Souvenirs waiting for a plan are a warning (no instalment is due until a version is in force). */
export const PLAN_TONE: Readonly<Record<PlanState, StatusTone>> = {
  PROGRAMADA: 'info',
  SOUVENIRS_PENDIENTES: 'warning'
};

/** A matrix version's status (UC-CLI-026). */
export type MatrixStatus = MatrixItem['status'];

export const MATRIX_STATUSES: readonly MatrixStatus[] = ['BORRADOR', 'EN_APROBACION', 'APROBADA', 'REEMPLAZADA', 'DESCARTADA'];

export const MATRIX_TONE: Readonly<Record<MatrixStatus, StatusTone>> = {
  BORRADOR: 'neutral',
  EN_APROBACION: 'warning',
  APROBADA: 'success',
  REEMPLAZADA: 'neutral',
  DESCARTADA: 'neutral'
};

/** The sorts of the plans list (UC-SAL-049); the API's default is the customer's name. */
export const PLAN_SORTS: readonly string[] = ['customer', '-customer', 'saleDate', '-saleDate'];
export const DEFAULT_PLAN_SORT = 'customer';

/** UC-CLI-028: the limits of a matrix. */
export const MAX_RANGES = 30;
export const MIN_COUNT = 1;
export const MAX_COUNT = 120;
export const MIN_CEILING = 1;
export const MAX_CEILING = 1_000_000_000_000;
/** UC-CLI-033: a rejection's reason. */
export const REJECT_REASON_MIN = 5;
export const REJECT_REASON_MAX = 500;

/** The first month the API accepts for the plans (`QUERY_PARAM_INVALID` below 2026-01). */
const FIRST_MONTH = '2026-01';
const MONTH = /^\d{4}-(0[1-9]|1[0-2])$/;

/** Whether the text is a month `YYYY-MM` the plans list accepts. */
export function isPlanMonth(value: string | null | undefined): value is string {
  return !!value && MONTH.test(value) && value >= FIRST_MONTH;
}

/** The month of an ISO date (`2026-12-14` is `2026-12`). */
export function monthOfDate(iso: string): string {
  return iso.slice(0, 7);
}

/**
 * The months the picker offers: the twelve after the current one, it, and the six before, latest first, never before the API's
 * floor; the month the URL names is kept when it falls outside, so a shared link shows what it was sent with.
 */
export function planMonths(today: string, chosen?: string | null): string[] {
  const [year, month] = today.split('-').map(Number);
  const out: string[] = [];
  for (let shift = 12; shift >= -6; shift--) {
    const index = year * 12 + (month - 1) + shift;
    const value = `${Math.floor(index / 12)}-${String((index % 12) + 1).padStart(2, '0')}`;
    if (isPlanMonth(value)) out.push(value);
  }
  if (isPlanMonth(chosen) && !out.includes(chosen)) out.push(chosen);
  return out.sort().reverse();
}

/** A month as shown, `MM/YYYY`. */
export function monthText(month: string): string {
  const match = /^(\d{4})-(\d{2})$/.exec(month);
  return match ? `${match[2]}/${match[1]}` : month;
}

/** The states the URL's comma list names, in the API's order; an unknown value is dropped (the API would refuse it). */
export function planStatesOf(estado: string | undefined): PlanState[] {
  const asked = new Set((estado ?? '').split(','));
  return PLAN_STATES.filter((state) => asked.has(state));
}

/** The URL's sort when the plans list sorts by it, else the default. */
export function planSortIn(orden: string | undefined): string {
  return orden && PLAN_SORTS.includes(orden) ? orden : DEFAULT_PLAN_SORT;
}

/** A plan's schedule by group: the Abarrotes lines first, then the Souvenirs ones, each in the order the API gave. */
export function scheduleByGroup<T extends { group: string }>(lines: readonly T[]): { group: string; lines: T[] }[] {
  const groups: { group: string; lines: T[] }[] = [];
  for (const line of lines) {
    const found = groups.find((entry) => entry.group === line.group);
    if (found) found.lines.push(line);
    else groups.push({ group: line.group, lines: [line] });
  }
  return groups.sort((a, b) => order(a.group) - order(b.group));
}

const order = (group: string): number => (group === 'AB' ? 0 : group === 'SO' ? 1 : 2);

/** One row of the matrix grid as typed: ceiling in cents, the two counts as the user typed them. */
export interface RangeDraft {
  readonly ceiling: number | null;
  readonly first: string;
  readonly second: string;
}

/** The count a text names (1 to 3 digits), or null. */
export function parseCount(text: string): number | null {
  return /^\d{1,3}$/.test(text.trim()) ? Number(text.trim()) : null;
}

/**
 * The "Desde" of row `index` (UC-CLI-031 step 4): one cent for the first row, the previous ceiling plus one cent for the others;
 * null while the previous ceiling is not typed.
 */
export function sinceOf(ceilings: readonly (number | null)[], index: number): number | null {
  if (index === 0) return 1;
  const previous = ceilings[index - 1];
  return previous === null || previous === undefined ? null : previous + 1;
}

/** Why a set of ranges is refused (UC-CLI-028 E3): the first such row, 1-based, and the reason, as the API words them. */
export interface RangeProblem {
  readonly row: number;
  readonly reason: 'EMPTY' | 'CEILING' | 'INSTALMENTS';
}

/**
 * UC-CLI-028 step 5, the same order: not empty; for each row the ceiling (1 to 10^12 and above the previous row's), then each
 * count (1 to 120). `null` when the set would be accepted. The API stays the judge: this only spares a round trip.
 */
export function rangesProblem(rows: readonly RangeDraft[]): RangeProblem | null {
  if (rows.length === 0) return { row: 0, reason: 'EMPTY' };
  let previous = 0;
  for (const [index, row] of rows.entries()) {
    const ceiling = row.ceiling;
    if (ceiling === null || ceiling < MIN_CEILING || ceiling > MAX_CEILING || ceiling <= previous) {
      return { row: index + 1, reason: 'CEILING' };
    }
    previous = ceiling;
    for (const text of [row.first, row.second]) {
      const count = parseCount(text);
      if (count === null || count < MIN_COUNT || count > MAX_COUNT) return { row: index + 1, reason: 'INSTALMENTS' };
    }
  }
  return null;
}

/** The body of `PUT …/ranges` (UC-CLI-028): the rows as typed, in order, ceilings in cents. Call only when `rangesProblem` is null. */
export function requestRanges(rows: readonly RangeDraft[]): MatrixRangeRequest[] {
  return rows.map((row) => ({
    ceiling: row.ceiling ?? 0,
    firstPurchase: parseCount(row.first) ?? 0,
    secondPurchase: parseCount(row.second) ?? 0
  }));
}

/** The grid of a stored version as drafts. */
export function draftsOf(version: Pick<MatrixResponse, 'ranges'>): RangeDraft[] {
  return [...version.ranges]
    .sort((a, b) => a.rowNo - b.rowNo)
    .map((range) => ({ ceiling: range.ceiling, first: String(range.firstPurchase), second: String(range.secondPurchase) }));
}

/** Whether two grids are the same, so "Guardar" and "Enviar a aprobación" follow what is stored. */
export function sameDrafts(a: readonly RangeDraft[], b: readonly RangeDraft[]): boolean {
  return (
    a.length === b.length &&
    a.every((row, index) => row.ceiling === b[index].ceiling && row.first === b[index].first && row.second === b[index].second)
  );
}

/** Who is acting: their id and what they may do (`store_credit_matrix.prepare`, `store_credit_matrix.approve`). */
export interface MatrixActor {
  readonly me: string | null;
  readonly canPrepare: boolean;
  readonly canApprove: boolean;
}

/** What a decision button shows: not at all, enabled, or disabled because the person submitted the version (BR-APR-002). */
export type DecisionState = 'hidden' | 'enabled' | 'barred';

export interface MatrixActions {
  /** The draft's creator edits its ranges and submits it (UC-CLI-028, UC-CLI-029). */
  readonly edit: boolean;
  /** Its creator, or a holder of `store_credit_matrix.approve`, discards a draft (UC-CLI-032). */
  readonly discard: boolean;
  /** "Aprobar" and "Rechazar" (UC-CLI-030, UC-CLI-033). */
  readonly decide: DecisionState;
}

/** What a person may do to a version on screen (BR-CLI-020, BR-APR-002); the server decides, this only hides and disables. */
export function matrixActions(version: Pick<MatrixResponse, 'status' | 'createdBy' | 'rounds'>, actor: MatrixActor): MatrixActions {
  const creator = actor.me !== null && version.createdBy.id === actor.me;
  const draft = version.status === 'BORRADOR';
  const edit = draft && actor.canPrepare && creator;
  const discard = draft && (edit || actor.canApprove);
  let decide: DecisionState = 'hidden';
  if (version.status === 'EN_APROBACION' && actor.canApprove) {
    const open = version.rounds.find((round) => round.status === 'OPEN');
    decide = open && open.submittedBy === actor.me ? 'barred' : 'enabled';
  }
  return { edit, discard, decide };
}

/** "Nueva versión" (UC-CLI-027): for a preparer while the company has no version in the works. */
export function canStartVersion(items: readonly Pick<MatrixItem, 'status'>[], canPrepare: boolean): boolean {
  return canPrepare && !items.some((item) => item.status === 'BORRADOR' || item.status === 'EN_APROBACION');
}

/**
 * The version the tab opens on: the one named in the URL when it is listed; else the one in the works (what a person is there to
 * do), else the one in force, else the newest.
 */
export function defaultVersion<T extends Pick<MatrixItem, 'id' | 'status' | 'inForce'>>(
  items: readonly T[],
  asked: string | null
): T | null {
  return (
    items.find((item) => item.id === asked) ??
    items.find((item) => item.status === 'BORRADOR' || item.status === 'EN_APROBACION') ??
    items.find((item) => item.inForce) ??
    items[0] ??
    null
  );
}
