import type { SettlementComputationError, SettlementDraftRequest, SettlementDraftResponse } from '@bba/api';
import { parseQuantity, quantityText, type StatusTone } from '@bba/ui';

/**
 * The pure parts of "Liquidaciones y finiquitos" (UC-PRL-036..038, BR-PRL-082): the ranges of the typed figures (the twins of the
 * API's), the form's values and their mapping to the body and back, and what the paper shows of a computation. Money is integer
 * cents (the money field's model), days are thousandths (typed in days), no float anywhere.
 */

export const CAUSES = ['DESPIDO_INJUSTIFICADO', 'DESPIDO_JUSTIFICADO', 'DESPIDO_INDIRECTO', 'RENUNCIA', 'OTRA'] as const;
export type Cause = (typeof CAUSES)[number];

export const DECISIONS = ['SI', 'NO', 'PENDIENTE'] as const;
export type Decision = (typeof DECISIONS)[number];

/** The decision's tone in the list (listed in the design system's status tone table). */
export const DECISION_TONE: Readonly<Record<Decision, StatusTone>> = { SI: 'success', NO: 'neutral', PENDIENTE: 'warning' };

/** The concepts of the table, in the API's order. */
export const CONCEPTS = ['AGUINALDO', 'BONO14', 'VACACION', 'INDEMNIZACION'] as const;

/** The reasons a draft cannot be computed (`computationError.reason`, `PRL_SETTLEMENT_INVALID`'s `params.reason`). */
export const REASONS = ['APPLIED_EXCEEDS_EARNED', 'VACATION_NEGATIVE', 'MONTHS_INVALID', 'BASE_MISSING', 'LAST_DAY_BEFORE_HIRE'] as const;

/** The API's bounds (UC-PRL-036): cents, and days in thousandths. */
export const SETTLEMENT_LIMITS = {
  basis: { min: 3, max: 200 },
  /** Bases, paid amounts and the averages: Q 1 000 000.00. */
  maxAmount: 100_000_000,
  /** Severance paid outside the system: Q 10 000 000.00. */
  maxOutside: 1_000_000_000,
  /** Days carried and days used, thousandths: 1 000 days. */
  maxDays: 1_000_000,
  annualDays: { min: 15_000, max: 365_000 },
  months: { min: 1, max: 6 }
} as const;

export const MONTH_CHOICES = ['1', '2', '3', '4', '5', '6'] as const;

/** The money fields of the body, in the order of the form. */
export const MONEY_FIELDS = [
  'aguinaldoBase',
  'aguinaldoPaid',
  'bono14Base',
  'bono14Paid',
  'vacationBase',
  'severanceBase',
  'aguinaldoInAverage',
  'bono14InAverage',
  'severancePaidOutside'
] as const;
export type MoneyField = (typeof MONEY_FIELDS)[number];

/** The day fields of the body (thousandths on the wire, days on the screen). */
export const DAY_FIELDS = ['vacationCarryDays', 'vacationAnnualDays', 'vacationUsedDays'] as const;
export type DayField = (typeof DAY_FIELDS)[number];

/** What the form holds: cents for money, the text typed for days, the months as a choice. */
export interface SettlementValues {
  readonly lastDay: string;
  readonly cause: string | null;
  readonly severanceDecision: string | null;
  readonly basis: string;
  readonly averageMonths: string | null;
  readonly money: Readonly<Record<MoneyField, number | null>>;
  readonly days: Readonly<Record<DayField, string>>;
}

/** The form of a file with no draft: V338's defaults, 15 working days a year and a six-month average. */
export function emptyValues(): SettlementValues {
  return {
    lastDay: '',
    cause: null,
    severanceDecision: null,
    basis: '',
    averageMonths: '6',
    money: Object.fromEntries(MONEY_FIELDS.map((field) => [field, null])) as Record<MoneyField, number | null>,
    days: { vacationCarryDays: '', vacationAnnualDays: '15', vacationUsedDays: '' }
  };
}

/** The form's values from a saved draft: the days in thousandths come back as the text a person edits ("12.5"). */
export function valuesOf(draft: SettlementDraftResponse): SettlementValues {
  return {
    lastDay: draft.lastDay,
    cause: draft.cause,
    severanceDecision: draft.severanceDecision,
    basis: draft.basis,
    averageMonths: String(draft.averageMonths),
    money: Object.fromEntries(MONEY_FIELDS.map((field) => [field, draft[field]])) as Record<MoneyField, number | null>,
    days: {
      vacationCarryDays: quantityText(draft.vacationCarryDays),
      vacationAnnualDays: quantityText(draft.vacationAnnualDays),
      vacationUsedDays: quantityText(draft.vacationUsedDays)
    }
  };
}

/** A day count typed in days ("12", "12.5", "0.25") as thousandths, or null when it is not a non-negative number with at most 3 decimals. */
export function daysToThousandths(text: string): number | null {
  return parseQuantity(text);
}

/** Whether a day field's text is inside the API's range (the annual days have their own minimum). */
export function daysValid(field: DayField, text: string): boolean {
  const thousandths = daysToThousandths(text);
  if (thousandths === null) return false;
  if (field === 'vacationAnnualDays') {
    return thousandths >= SETTLEMENT_LIMITS.annualDays.min && thousandths <= SETTLEMENT_LIMITS.annualDays.max;
  }
  return thousandths <= SETTLEMENT_LIMITS.maxDays;
}

/** The range of one money field. */
export function moneyMax(field: MoneyField): number {
  return field === 'severancePaidOutside' ? SETTLEMENT_LIMITS.maxOutside : SETTLEMENT_LIMITS.maxAmount;
}

/**
 * The body of `PUT .../settlement-draft` from the form's values, or null when any of them is missing or outside its range (the form
 * shows each field's own error before it gets here). Every field is sent; the text of `basis` is trimmed.
 */
export function settlementBody(values: SettlementValues): SettlementDraftRequest | null {
  const basis = values.basis.trim();
  const months = values.averageMonths === null ? NaN : Number(values.averageMonths);
  if (
    !values.lastDay ||
    !(CAUSES as readonly string[]).includes(values.cause ?? '') ||
    !(DECISIONS as readonly string[]).includes(values.severanceDecision ?? '') ||
    basis.length < SETTLEMENT_LIMITS.basis.min ||
    basis.length > SETTLEMENT_LIMITS.basis.max ||
    !Number.isInteger(months) ||
    months < SETTLEMENT_LIMITS.months.min ||
    months > SETTLEMENT_LIMITS.months.max
  ) {
    return null;
  }
  const money = {} as Record<MoneyField, number>;
  for (const field of MONEY_FIELDS) {
    const cents = values.money[field];
    if (cents === null || !Number.isSafeInteger(cents) || cents < 0 || cents > moneyMax(field)) return null;
    money[field] = cents;
  }
  const days = {} as Record<DayField, number>;
  for (const field of DAY_FIELDS) {
    if (!daysValid(field, values.days[field])) return null;
    days[field] = daysToThousandths(values.days[field]) as number;
  }
  return {
    lastDay: values.lastDay,
    cause: values.cause as Cause,
    severanceDecision: values.severanceDecision as Decision,
    basis,
    averageMonths: months,
    ...money,
    ...days
  };
}

/** The text of a computation error: the translation key and its values. */
export function computationErrorText(error: SettlementComputationError): { key: string; params: Record<string, string> } {
  return {
    key: `payroll.settlements.reasons.${error.reason}`,
    params: error.concept ? { concept: error.concept } : {}
  };
}

/** The label key of the total: a subtotal while the severance decision is pending. */
export function totalLabelKey(subtotal: boolean): string {
  return subtotal ? 'payroll.settlements.paper.subtotal' : 'payroll.settlements.paper.total';
}
