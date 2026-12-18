import type { AvailabilityItem } from '@bba/api';
import type { StatusTone } from '@bba/ui';

/**
 * The budget hint of a document's line (BR-REP-034, ADR-0029; UC-PUR-033 and UC-REP-040): the pure parts, apart from the loader and
 * the component. Nothing here decides anything: the figures and the warning are the server's, the web composes them.
 */

export type BudgetState = NonNullable<AvailabilityItem['state']>;
export type BudgetWarning = NonNullable<AvailabilityItem['warning']>;

/** The kinds of a draft line UC-PUR-033 answers (an `IMPORTACION` line is refused there). */
export const CELL_KINDS: readonly string[] = ['INVENTARIO', 'GASTO', 'ACTIVO_FIJO'];

/** UC-PUR-033 and UC-REP-040 take 1 to 50 lines or cells. */
export const MAX_HINT_LINES = 50;

/** What UC-REP-040 takes as an amount: 0 to 3 000 000 000 000 cents. */
const MAX_AMOUNT = 3_000_000_000_000;

/** A document's line as the hint asks about it: its base in cents and where its cell comes from. */
export interface HintLine {
  /** The line's base (IVA credited out), cents; null while it cannot be read. */
  readonly amount: number | null;
  /** A draft line: UC-PUR-033 answers its cell (`INVENTARIO:<productId>`, `GASTO:<accountId>`, `ACTIVO_FIJO:<accountId>`). */
  readonly draft?: { readonly kind: string; readonly id: string | null };
  /** A line whose cell the document already carries (an expense report's, a voucher's, a saved order's). */
  readonly cell?: {
    readonly accountId: string | null;
    readonly costCenterId?: string | null;
    readonly businessLineId?: string | null;
  };
}

/** Everything the hint asks about: the document's date, its dimensions (for the draft lines) and its lines. */
export interface HintInput {
  /** The document's date, ISO: its month is the cell's month. */
  readonly date: string;
  /** The document's cost centre and business line, which a draft line's cell takes (UC-PUR-033). */
  readonly costCenterId?: string | null;
  readonly businessLineId?: string | null;
  /** The document itself when it exists: its own reservations leave Comprometido and, once posted, no amount is added. */
  readonly document?: { readonly type: string; readonly id: string } | null;
  readonly lines: readonly HintLine[];
}

/** What the line's row shows (UC-REP-040): the cell's Disponible, its state and, with an amount, what the line would leave. */
export interface LineHint {
  readonly available: number;
  /** Disponible once the line's amount is added; null with no amount. */
  readonly availableAfter: number | null;
  readonly state: BudgetState;
  readonly stateAfter: BudgetState | null;
  readonly warning: BudgetWarning | null;
}

/** The tone of a state in the status tone table (components.md): the words always say it, the colour only supports them. */
export const HINT_TONES: Readonly<Record<BudgetState, StatusTone>> = {
  SIN_PRESUPUESTO: 'danger',
  SOBREGIRADO: 'danger',
  SIN_ASIGNACION: 'neutral',
  AGOTADO: 'warning',
  ALERTA: 'warning',
  DISPONIBLE: 'success'
};

const ISO = /^(\d{4})-(\d{2})-(\d{2})$/;
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

/** The year and month of an ISO date, or null when it is not a date. */
export function periodOf(date: string): { year: number; month: number } | null {
  const match = ISO.exec(date);
  if (!match) return null;
  const month = Number(match[2]);
  return month >= 1 && month <= 12 ? { year: Number(match[1]), month } : null;
}

/** UC-REP-040 E2: the year runs from the current fiscal year -3 to +5; outside it the read refuses, so the hint does not ask. */
export function yearAsked(year: number, today: string): boolean {
  const current = Number(today.slice(0, 4));
  return year >= current - 3 && year <= current + 5;
}

/** The `line` parameter of UC-PUR-033 for a draft line, or null while it names nothing (no product or account chosen yet). */
export function draftLineParam(line: HintLine): string | null {
  const draft = line.draft;
  if (!draft || !draft.id || !UUID.test(draft.id) || !CELL_KINDS.includes(draft.kind)) return null;
  return `${draft.kind}:${draft.id}`;
}

/** The `cell` parameter of UC-REP-040: `accountId:costCenterId:businessLineId:amount`, an empty part being "Sin asignar" or no amount. */
export function cellParam(
  cell: { accountId: string; costCenterId?: string | null; businessLineId?: string | null },
  amount: number | null
): string {
  const asked = amount !== null && Number.isInteger(amount) && amount >= 0 && amount <= MAX_AMOUNT ? String(amount) : '';
  return `${cell.accountId}:${cell.costCenterId ?? ''}:${cell.businessLineId ?? ''}:${asked}`;
}

/**
 * The hint of one answered cell (BR-REP-034). Nothing shows for a cell with no account's row or none in force (`accountBudgeted`
 * false), nor for a credit-direction cell (no state, BR-REP-028).
 */
export function hintOf(item: AvailabilityItem): LineHint | null {
  if (!item.accountBudgeted || item.available === null || item.available === undefined || !item.state) return null;
  return {
    available: item.available,
    availableAfter: item.availableAfter ?? null,
    state: item.state,
    stateAfter: item.stateAfter ?? null,
    warning: item.warning ?? null
  };
}

/** The state the row's tag shows: the one the line would leave when it has an amount, else the cell's now. */
export function shownState(hint: LineHint): BudgetState {
  return hint.stateAfter ?? hint.state;
}

/** A line's base from its amount (IVA included) when the document gives IVA credit, BR-PAY-008: amount x 10 000 / (10 000 + rate). */
export function baseOf(amount: number, vatCredit: boolean, rate: number | null): number {
  if (!vatCredit || rate === null) return amount;
  const divisor = BigInt(10_000 + rate);
  return Number((BigInt(amount) * 20_000n + divisor) / (2n * divisor));
}

/**
 * The hint line of an order's line a revision changes (BR-REP-034, UC-PUR-011 A2): a line whose amount rises asks its whole revised
 * base in its own cell, and the server takes off what the order's posted invoices already billed there (UC-REP-040 A6), so the hint
 * leaves what the revised line would still hold; a line that does not rise has no hint. The order's answer names no IVA regime, so
 * the base takes the IVA out (BR-PAY-008).
 */
export function revisedLineHint(
  before: number,
  after: number | null,
  cell: HintLine['cell'],
  rate: number | null
): { amount: number | null; cell?: HintLine['cell'] } {
  if (after === null || after <= before) return { amount: null };
  return { amount: baseOf(after, true, rate), cell };
}

/** A line's cell as one text (BR-PUR-027): its account and dimensions, "Sin asignar" for an empty one. */
export function cellLabel(
  cell: {
    readonly account?: { readonly code: string; readonly name: string } | null;
    readonly costCenter?: { readonly code: string } | null;
    readonly businessLine?: { readonly code: string } | null;
  },
  unassigned: string
): string {
  const account = cell.account ? `${cell.account.code} ${cell.account.name}` : unassigned;
  return `${account} · ${cell.costCenter?.code ?? unassigned} · ${cell.businessLine?.code ?? unassigned}`;
}

/** What a line's `cell` names as a hint line (UC-REP-040 takes the ids). */
export function cellOf(cell: {
  readonly account?: { readonly id: string } | null;
  readonly costCenter?: { readonly id: string } | null;
  readonly businessLine?: { readonly id: string } | null;
}): { accountId: string | null; costCenterId: string | null; businessLineId: string | null } {
  return { accountId: cell.account?.id ?? null, costCenterId: cell.costCenter?.id ?? null, businessLineId: cell.businessLine?.id ?? null };
}
