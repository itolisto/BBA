import type { BillLineView, BillPatchRequest, BillResponse } from '@bba/api';
import { type StatusTone, formatQuantity } from '@bba/ui';

/** The pre-invoice's states (BR-BIL-004), in the order the list's filter offers them. */
export const BILL_STATUSES = ['BORRADOR', 'REVISADA', 'EMITIDA', 'DESCARTADA', 'ANULADA'] as const;
export type BillStatus = (typeof BILL_STATUSES)[number];

/** components.md, "Status tone table": a draft waits for another person's review; a reviewed one for its emission (21b). */
export const BILL_TONE: Readonly<Record<BillStatus, StatusTone>> = {
  BORRADOR: 'warning',
  REVISADA: 'info',
  EMITIDA: 'success',
  DESCARTADA: 'neutral',
  ANULADA: 'neutral'
};

/** An extra service's states (BR-BIL-007). */
export const EXTRA_STATUSES = ['PENDIENTE', 'FACTURADO', 'CANCELADO'] as const;
export type ExtraStatus = (typeof EXTRA_STATUSES)[number];

export const EXTRA_TONE: Readonly<Record<ExtraStatus, StatusTone>> = {
  PENDIENTE: 'info',
  FACTURADO: 'success',
  CANCELADO: 'neutral'
};

/** A correction's, a discard's and a cancellation's reason (UC-BIL-003, UC-BIL-007, UC-BIL-011): 5 to 200 characters. */
export const BILLING_REASON = { min: 5, max: 200 } as const;
/** The customer's reference of an extra service (UC-BIL-001 E2). */
export const EXTRA_REFERENCE_LENGTH = 60;
/** An extra service's hours, in thousandths: from 0.001 to 24 (UC-BIL-001 E2). */
export const EXTRA_HOURS_MAX = 24_000;
/** A pre-invoice's description (UC-BIL-007 E2). */
export const BILL_DESCRIPTION_LENGTH = 200;
/** The first month the API bills or records (UC-BIL-001 E2, UC-BIL-004 E2). */
export const FIRST_MONTH = '2026-01';

const MONTH = /^(\d{4})-(0[1-9]|1[0-2])$/;
const ISO = /^\d{4}-\d{2}-\d{2}$/;

/** The first and last day of a month `YYYY-MM`, or null when it is not one. */
export function monthBounds(month: string): { first: string; last: string } | null {
  const match = MONTH.exec(month);
  if (!match) return null;
  const year = Number(match[1]);
  const index = Number(match[2]);
  const days = new Date(Date.UTC(year, index, 0)).getUTCDate();
  return { first: `${month}-01`, last: `${month}-${String(days).padStart(2, '0')}` };
}

export type Half = 'Q1' | 'Q2' | null;

/**
 * The billing period a generation names (UC-BIL-004 step 1, BR-BIL-003): a month (`half` null) from its 1st to its last day, the
 * first quincena from the 1st to the 15th, the second from the 16th to the last day; the invoice date is the period's last day.
 */
export function billingPeriod(month: string, half: Half): { start: string; end: string; invoiceDate: string } | null {
  const bounds = monthBounds(month);
  if (!bounds) return null;
  const start = half === 'Q2' ? `${month}-16` : bounds.first;
  const end = half === 'Q1' ? `${month}-15` : bounds.last;
  return { start, end, invoiceDate: end };
}

/** Whether a period has ended in Guatemala by [today] (UC-BIL-004 E2: a period that has not ended is refused). */
export function periodEnded(end: string, today: string): boolean {
  return end < today;
}

/** The months a generation may name, newest first: from January 2026 to [today]'s month. */
export function billableMonths(today: string): string[] {
  const months: string[] = [];
  let [year, month] = today.slice(0, 7).split('-').map(Number);
  while (`${year}-${String(month).padStart(2, '0')}` >= FIRST_MONTH) {
    months.push(`${year}-${String(month).padStart(2, '0')}`);
    month -= 1;
    if (month === 0) {
      month = 12;
      year -= 1;
    }
  }
  return months;
}

/** The month before [today]'s: the period the dialog proposes, the last one surely ended. */
export function previousMonth(today: string): string {
  const [year, month] = today.slice(0, 7).split('-').map(Number);
  return month === 1 ? `${year - 1}-12` : `${year}-${String(month - 1).padStart(2, '0')}`;
}

/** The range "Cobertura" reads by default (UC-BIL-012 A1): the current month up to today. */
export function defaultCoverageRange(today: string): { from: string; to: string } {
  return { from: `${today.slice(0, 7)}-01`, to: today };
}

/** The whole month of a day, the range "Servicios adicionales" moves to after a record (UC-BIL-002 A1's shape). */
export function monthOf(day: string): { from: string; to: string } | null {
  if (!ISO.test(day)) return null;
  const bounds = monthBounds(day.slice(0, 7));
  return bounds ? { from: bounds.first, to: bounds.last } : null;
}

/** A coverage in basis points as a percentage with two decimals ("105.56 %"); "—" when nothing is contracted. Integer arithmetic. */
export function coverageText(basisPoints: number | null | undefined): string {
  if (basisPoints === null || basisPoints === undefined) return '—';
  const sign = basisPoints < 0 ? '-' : '';
  const absolute = Math.abs(basisPoints);
  return `${sign}${Math.floor(absolute / 100)}.${String(absolute % 100).padStart(2, '0')} %`;
}

/**
 * Hours in thousandths for reading, not for typing (UX audit SALES-19): at most one decimal and the unit, `360 h`, `12.5 h`,
 * `1,248.3 h`. Rounded half up to the tenth with integer arithmetic; a figure to edit keeps its thousandths (`formatQuantity`).
 */
export function hoursText(thousandths: number): string {
  const sign = thousandths < 0 ? '-' : '';
  const tenths = Math.floor((Math.abs(thousandths) + 50) / 100);
  return `${sign}${formatQuantity(tenths * 100)} h`;
}

/** A coverage below the contract (UC-BIL-012 A2: shown in the warning tone); null when nothing is contracted. */
export function coverageShort(basisPoints: number | null | undefined): boolean | null {
  return basisPoints === null || basisPoints === undefined ? null : basisPoints < 10_000;
}

/**
 * The most billable hours a correction may set on a line (UC-BIL-007 E4, BR-BIL-009, BR-BIL-007): a post's lesser of its verified
 * and contracted hours, an extras line's min(extras, verified − contracted, never below 0); null for a rental, whose quantity is
 * its contract's and is not corrected.
 */
export function lineBound(line: Pick<BillLineView, 'kind' | 'contractedHours' | 'verifiedHours' | 'extraHours'>): number | null {
  if (line.kind === 'RENTA') return null;
  const verified = line.verifiedHours ?? 0;
  const contracted = line.contractedHours ?? 0;
  if (line.kind === 'ADICIONAL') return Math.max(0, Math.min(line.extraHours ?? 0, verified - contracted));
  return Math.min(verified, contracted);
}

/** Whether the rate in force now differs from the line's (UC-BIL-006 A1, "Tarifa cambió"): a new rate, or none any more. */
export function rateMoved(line: Pick<BillLineView, 'rate' | 'rateNow'>): boolean {
  return line.rateNow === null || line.rateNow === undefined ? true : line.rateNow !== line.rate;
}

/** A pre-invoice still open to its preparer: correct, rebuild, discard (BR-BIL-004). */
export function billOpen(bill: Pick<BillResponse, 'status'>): boolean {
  return bill.status === 'BORRADOR' || bill.status === 'REVISADA';
}

/** Whether [me] generated or changed the pre-invoice, so may not review it (BR-BIL-009; the server decides, UC-BIL-009 E4). */
export function authoredBy(bill: Pick<BillResponse, 'generatedBy' | 'changedBy'>, me: string | null | undefined): boolean {
  if (!me) return false;
  return bill.generatedBy.id === me || bill.changedBy.some((person) => person.id === me);
}

/** What a reviewer may tick on the list (UC-BIL-013 A1): a draft neither generated nor changed by them. */
export function reviewable(bill: Pick<BillResponse, 'status' | 'generatedBy' | 'changedBy'>, me: string | null | undefined): boolean {
  return bill.status === 'BORRADOR' && !authoredBy(bill, me);
}

/** What an emitter may tick on the list and emit on a page (UC-BIL-010): a reviewed pre-invoice. */
export function emittable(bill: Pick<BillResponse, 'status'>): boolean {
  return bill.status === 'REVISADA';
}

/** The most pre-invoices one emission request carries (UC-BIL-010 E2): a larger selection is sent in several requests. */
export const EMIT_CHUNK = 100;

/** [items] cut into pieces of at most [size], in order. */
export function chunks<T>(items: readonly T[], size: number): T[][] {
  const out: T[][] = [];
  for (let i = 0; i < items.length; i += size) out.push(items.slice(i, i + size));
  return out;
}

/** One line's edit in the correction dialog: the hours typed (thousandths, null when not a number) and the reason. */
export interface LineEdit {
  readonly lineNo: number;
  readonly billableHours: number | null;
  readonly reason: string;
}

/** A problem of one line's edit, as a translation key of the dialog with its params; null when the edit can be sent. */
export function lineEditProblem(
  line: Pick<BillLineView, 'kind' | 'contractedHours' | 'verifiedHours' | 'extraHours' | 'billableHours'>,
  edit: LineEdit
): { key: string; params: Record<string, unknown> } | null {
  if (edit.billableHours === null) return { key: 'hoursInvalid', params: {} };
  if (edit.billableHours === line.billableHours) return null;
  const bound = lineBound(line);
  if (bound !== null && edit.billableHours > bound) return { key: 'aboveBound', params: { max: bound } };
  const reason = edit.reason.trim().length;
  if (reason < BILLING_REASON.min) return { key: 'reasonShort', params: { min: BILLING_REASON.min } };
  if (reason > BILLING_REASON.max) return { key: 'reasonLong', params: { max: BILLING_REASON.max } };
  return null;
}

/**
 * The merge patch of a correction (UC-BIL-007 step 2): only the lines whose hours changed, each with its reason; the invoice date
 * and the description only when changed; null when nothing changed (an empty patch answers `lines REQUIRED`).
 */
export function correctionPatch(
  bill: Pick<BillResponse, 'invoiceDate' | 'description'> & { lines?: readonly Pick<BillLineView, 'lineNo' | 'billableHours'>[] | null },
  edits: readonly LineEdit[],
  invoiceDate: string,
  description: string
): BillPatchRequest | null {
  const byNo = new Map((bill.lines ?? []).map((line) => [line.lineNo, line]));
  const lines = edits
    .filter((edit) => edit.billableHours !== null && byNo.has(edit.lineNo) && edit.billableHours !== byNo.get(edit.lineNo)!.billableHours)
    .map((edit) => ({ lineNo: edit.lineNo, billableHours: edit.billableHours!, reason: edit.reason.trim() }));
  const patch: BillPatchRequest = {};
  if (lines.length > 0) patch.lines = lines;
  if (invoiceDate && invoiceDate !== bill.invoiceDate) patch.invoiceDate = invoiceDate;
  const text = description.trim();
  if (text && text !== bill.description) patch.description = text;
  return Object.keys(patch).length > 0 ? patch : null;
}

/** The range a correction's invoice date may take (UC-BIL-007 E2, BR-BIL-003): the period's month. */
export function invoiceDateRange(periodEnd: string): { min: string; max: string } {
  const bounds = monthBounds(periodEnd.slice(0, 7))!;
  return { min: bounds.first, max: bounds.last };
}
