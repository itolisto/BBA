import type { StatusTone } from '@bba/ui';

/** A member's states (UC-ASO-003, BR-ASO-003). */
export const MEMBER_STATUSES = ['POR_CONFIRMAR', 'ACTIVO', 'INACTIVO'] as const;
export type MemberStatus = (typeof MEMBER_STATUSES)[number];

export const MEMBER_STATUS_TONE: Record<MemberStatus, StatusTone> = { POR_CONFIRMAR: 'warning', ACTIVO: 'success', INACTIVO: 'neutral' };

/** The kinds of bank account a member is paid to (UC-ASO-007). */
export const ACCOUNT_TYPES = ['MONETARIA', 'AHORRO'] as const;
export type AccountType = (typeof ACCOUNT_TYPES)[number];

/** A payroll instruction's states and the extraordinary deduction's modes (UC-ASO-009). */
export const INSTRUCTION_STATES = ['PENDIENTE', 'HABILITADA', 'SUSPENDIDA'] as const;
export type InstructionState = (typeof INSTRUCTION_STATES)[number];
export const INSTRUCTION_STATE_TONE: Record<InstructionState, StatusTone> = {
  PENDIENTE: 'warning',
  HABILITADA: 'success',
  SUSPENDIDA: 'neutral'
};
export const EXTRA_MODES = ['NO_APLICA', 'PORCENTAJE', 'MONTO_FIJO'] as const;
export type ExtraMode = (typeof EXTRA_MODES)[number];

/** The sort orders the list accepts (`?orden=`). */
export const MEMBER_SORTS = ['name', '-name', 'number', '-number'] as const;

/** A bank detail's state on a member (BR-ASO-004): none, waiting for a second person, or verified. */
export type BankState = 'NONE' | 'POR_VERIFICAR' | 'VERIFICADA';

export const BANK_STATE_TONE: Record<BankState, StatusTone> = { NONE: 'neutral', POR_VERIFICAR: 'warning', VERIFICADA: 'success' };

export function bankState(bank: { readonly verified: boolean } | null | undefined): BankState {
  if (!bank) return 'NONE';
  return bank.verified ? 'VERIFICADA' : 'POR_VERIFICAR';
}

/**
 * Basis points as the percent text a person reads and types: 1450 is `14.50`. Integer arithmetic only (ADR-0005 spirit): the whole
 * part and the two decimals come from a division and a remainder, never a float.
 */
export function bpsToPercent(bps: number): string {
  const whole = Math.trunc(bps / 100);
  return `${whole}.${String(Math.abs(bps % 100)).padStart(2, '0')}`;
}

/**
 * Percent text as basis points: `14`, `14.5` and `14,50` are 1400, 1450 and 1450; more than two decimals, letters or a minus sign are
 * not a rate: `null`. Empty text is `undefined`, "nothing typed". No float step, so `0.29` is 29 and never 28.999….
 */
export function parsePercent(text: string): number | null | undefined {
  const value = text.trim().replace(/%$/, '').trim().replace(',', '.');
  if (value === '') return undefined;
  const match = /^(\d{1,3})?(?:\.(\d{1,2}))?$/.exec(value);
  if (!match || (match[1] === undefined && match[2] === undefined)) return null;
  return Number(match[1] ?? '0') * 100 + Number((match[2] ?? '0').padEnd(2, '0'));
}

/** `YYYY-MM` as `MM/YYYY`, the way months are shown (es-GT). */
export function formatMonth(month: string): string {
  const [year, number] = month.split('-');
  return `${number}/${year}`;
}

export interface MemberValues {
  readonly name: string;
  readonly employerCode: string;
  readonly legacyCode: string | null;
  readonly position: string | null;
  readonly area: string | null;
  readonly workEmail: string | null;
  readonly phone: string | null;
  readonly address: string | null;
  readonly hiredOn: string | null;
  readonly affiliatedOn: string | null;
  readonly leftOn: string | null;
  readonly status: MemberStatus;
}

export const blankToNull = (text: string): string | null => (text.trim() === '' ? null : text.trim());

/** The fields of [now] that differ from [before]: a `PATCH` sends only these (UC-ASO-006). */
export function memberDiff(before: MemberValues, now: MemberValues): Partial<MemberValues> {
  const changed: Record<string, unknown> = {};
  for (const key of Object.keys(now) as (keyof MemberValues)[]) {
    if (now[key] !== before[key]) changed[key] = now[key];
  }
  return changed as Partial<MemberValues>;
}

/** The five bands of the rates table (UC-ASO-011), in the order the table shows them. */
export const RATE_BANDS = ['HASTA_100K', 'TRAMO_100K_101K', 'MAYOR_101K', 'VEHICULO', 'RENDIMIENTO_AHORRO'] as const;
export type RateBand = (typeof RATE_BANDS)[number];
