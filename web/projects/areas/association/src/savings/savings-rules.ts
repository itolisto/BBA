import type { InstructionResponse } from '@bba/api';
import type { StatusTone } from '@bba/ui';

/** The kinds of savings record (UC-ASO-020, UC-ASO-021, UC-ASO-026). */
export const SAVING_KINDS = ['PLANILLA', 'DEPOSITO', 'RETIRO'] as const;
export type SavingKind = (typeof SAVING_KINDS)[number];

/** The kinds "Otros aportes y retiros" records (UC-ASO-021): a payroll record has its own screen. */
export const MOVEMENT_KINDS = ['DEPOSITO', 'RETIRO'] as const;
export const CHANNELS = ['CAJA', 'BANCO', 'TRANSFERENCIA'] as const;

export const SAVING_STATUS_TONE: Record<string, StatusTone> = { REGISTRADO: 'success', ANULADO: 'neutral' };

/** The sorts the month's list accepts (`?orden=`); none is the server's default, flagged first (UC-ASO-026). */
export const SAVING_SORTS = ['flagged', '-flagged', 'date', '-date', 'number', '-number', 'name', '-name'] as const;

/** The employer's contribution and the extraordinary cap, in basis points of the salary (BR-ASO-006, BR-ASO-007). */
export const EMPLOYER_BPS = 300;
export const EXTRAORDINARY_CAP_BPS = 2700;

/** What a payroll record can differ in from what the instruction in force expects (UC-ASO-020, E7), as the server names them. */
export const DIFFERENCES = ['ORDINARY', 'EMPLOYER', 'EXTRAORDINARY_OVER_CAP', 'SALARY', 'EXTRAORDINARY'] as const;
export type Difference = (typeof DIFFERENCES)[number];

const MONTH = /^\d{4}-(0[1-9]|1[0-2])$/;

export const isMonth = (text: string | undefined | null): text is string => !!text && MONTH.test(text);

/** [cents] x [bps] / 10 000, rounded half-up, in integer arithmetic (no float step). */
export function halfUpBps(cents: number, bps: number): number {
  return Math.floor((cents * bps + 5000) / 10000);
}

/** The month before or after [month] (`YYYY-MM`). */
export function shiftMonth(month: string, by: number): string {
  const [year, number] = month.split('-').map(Number);
  const index = year * 12 + (number - 1) + by;
  return `${Math.floor(index / 12)}-${String((index % 12) + 1).padStart(2, '0')}`;
}

function daysIn(month: string): number {
  const [year, number] = month.split('-').map(Number);
  return new Date(Date.UTC(year, number, 0)).getUTCDate();
}

/**
 * The days a month's record may carry (UC-ASO-020: not in the future): from the first of the month to its last day or [today],
 * whichever is earlier; the proposed day is the latest one. A month after [today] has no day: `null`.
 */
export function monthDates(month: string, today: string): { readonly min: string; readonly max: string } | null {
  const min = `${month}-01`;
  if (min > today) return null;
  const last = `${month}-${String(daysIn(month)).padStart(2, '0')}`;
  return { min, max: last < today ? last : today };
}

/**
 * The instruction in force for [month]: the first of [history] (newest effective month first, the highest sequence first among
 * equals, the order of UC-ASO-009's list) whose month is not after it, whatever its state (a suspension is in force too).
 */
export function instructionInForce(history: readonly InstructionResponse[], month: string): InstructionResponse | undefined {
  return history.find((instruction) => instruction.effectiveMonth <= month);
}

export interface SavingAmounts {
  readonly salary: number | null;
  readonly ordinary: number | null;
  readonly extraordinary: number | null;
  readonly employer: number | null;
}

/**
 * What a month's record is proposed as (UC-ASO-020): an enabled instruction's salary, ordinary and extraordinary amounts and the
 * employer's 300 bps of the salary; with none enabled, 300 bps of the typed [salary] for the ordinary and the employer amounts and
 * no extraordinary one. Half-up once per figure.
 */
export function proposeSaving(instruction: InstructionResponse | undefined, salary: number | null): SavingAmounts {
  if (instruction?.state === 'HABILITADA') {
    return {
      salary: instruction.baseSalary,
      ordinary: instruction.ordinary,
      extraordinary: instruction.extraordinary,
      employer: halfUpBps(instruction.baseSalary, EMPLOYER_BPS)
    };
  }
  const base = salary !== null && salary > 0 ? halfUpBps(salary, EMPLOYER_BPS) : null;
  return { salary, ordinary: base, extraordinary: base === null ? null : 0, employer: base };
}

/**
 * The differences the server will find in [values] (UC-ASO-020, step 5), so the form asks for the reason before saving. The server
 * decides: this only mirrors its reading, and a difference it names that this missed still shows from its answer.
 */
export function expectedDifferences(instruction: InstructionResponse | undefined, values: SavingAmounts): Difference[] {
  const salary = values.salary ?? 0;
  if (salary <= 0) return [];
  const enabled = instruction?.state === 'HABILITADA' ? instruction : null;
  const found: Difference[] = [];
  if ((values.ordinary ?? 0) !== (enabled ? enabled.ordinary : halfUpBps(salary, EMPLOYER_BPS))) found.push('ORDINARY');
  if ((values.employer ?? 0) !== halfUpBps(salary, EMPLOYER_BPS)) found.push('EMPLOYER');
  if ((values.extraordinary ?? 0) > halfUpBps(salary, EXTRAORDINARY_CAP_BPS)) found.push('EXTRAORDINARY_OVER_CAP');
  if (enabled && salary !== enabled.baseSalary) found.push('SALARY');
  if (enabled && (values.extraordinary ?? 0) !== enabled.extraordinary) found.push('EXTRAORDINARY');
  return found;
}

/** The differences of an `ASO_SAVING_DIFFERENCE_REASON` answer (`params.differences`): only the ones this screen has a label for. */
export function differencesOf(params: Record<string, unknown>): Difference[] {
  const raw = params['differences'];
  return Array.isArray(raw) ? raw.filter((item): item is Difference => (DIFFERENCES as readonly unknown[]).includes(item)) : [];
}

/** Why "Anular" is off for a record, or that it is on (UC-ASO-025); a void record has none. */
export type VoidState = 'NONE' | 'OK' | 'AUTHOR' | 'POSTED';

export function voidState(saving: { status: string; entryId?: string | null; createdBy?: string | null }, me: string | null): VoidState {
  if (saving.status !== 'REGISTRADO') return 'NONE';
  if (saving.entryId) return 'POSTED';
  if (saving.createdBy && saving.createdBy === me) return 'AUTHOR';
  return 'OK';
}
