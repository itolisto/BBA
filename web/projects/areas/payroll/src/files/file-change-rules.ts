import type { DimensionOptions, LineDimension } from '@bba/widgets';
import { formatDate } from '@bba/ui';
import { ACTIVITIES, EXTRA_LIMITS, FREQUENCIES, IGSS_PATTERN, PAYMENT_METHODS, SCHEMES, WEEKDAYS, WORK_CENTRES } from '../payroll-rules';

/** The five scopes of a file-change request (UC-PRL-112, BR-PRL-077), in the order of V338's tabs. */
export const FILE_SCOPES = ['IDENTIDAD', 'LIBRO', 'ORGANIZACION', 'CONTRATO', 'PAGO'] as const;
export type FileScope = (typeof FILE_SCOPES)[number];

export type FieldKind = 'text' | 'digits' | 'date' | 'enum' | 'flag' | 'dimension' | 'weekday';

/** One field a scope takes, as the API names it (UC-PRL-112's table). */
export interface FieldSpec {
  readonly name: string;
  readonly kind: FieldKind;
  readonly max?: number;
  /** The values of an `enum`, and the translation prefix of their labels (under `payroll.`). */
  readonly values?: readonly string[];
  readonly labels?: string;
  readonly dimension?: LineDimension;
  /** Never cleared: the API answers `REQUIRED` on a `null`. */
  readonly required?: boolean;
}

const enumOf = (name: string, values: readonly string[], labels: string, required = true): FieldSpec => ({
  name,
  kind: 'enum',
  values,
  labels,
  required
});

/** The scopes' fields (UC-PRL-112): every field the file, the employee's record and the company's settings hold that a person may ask to change. */
export const SCOPE_FIELDS: Readonly<Record<FileScope, readonly FieldSpec[]>> = {
  IDENTIDAD: [
    { name: 'givenNames', kind: 'text', max: 120 },
    { name: 'surnames', kind: 'text', max: 120 },
    { name: 'cui', kind: 'digits', max: 13 },
    { name: 'birthDate', kind: 'date' },
    { name: 'address', kind: 'text', max: EXTRA_LIMITS.address },
    { name: 'phone', kind: 'text', max: EXTRA_LIMITS.phone },
    { name: 'igssNumber', kind: 'digits', max: 20 },
    enumOf('licenceStatus', ['SI', 'NO'], 'fileChange.licence', false),
    { name: 'licenceNumber', kind: 'text', max: EXTRA_LIMITS.licenceNumber },
    { name: 'employerIgssNumber', kind: 'digits', max: 20 }
  ],
  LIBRO: [
    { name: 'nationality', kind: 'text', max: EXTRA_LIMITS.nationality },
    { name: 'gender', kind: 'text', max: EXTRA_LIMITS.gender }
  ],
  ORGANIZACION: [
    { name: 'department', kind: 'text', max: EXTRA_LIMITS.department },
    { name: 'section', kind: 'text', max: EXTRA_LIMITS.section },
    { name: 'branchId', kind: 'dimension', dimension: 'branches', required: true },
    { name: 'businessLineId', kind: 'dimension', dimension: 'business-lines' },
    { name: 'costCentreId', kind: 'dimension', dimension: 'cost-centers' },
    { name: 'projectId', kind: 'dimension', dimension: 'projects' }
  ],
  CONTRATO: [
    { name: 'position', kind: 'text', max: 80, required: true },
    { name: 'overtimeAllowed', kind: 'flag', required: true },
    { name: 'productivityAllowed', kind: 'flag', required: true },
    enumOf('isrMethod', ['AUTOMATICO', 'OPERADOR'], 'fileChange.isr'),
    enumOf('scheme', SCHEMES, 'scheme'),
    enumOf('frequency', FREQUENCIES, 'frequency'),
    { name: 'hireDate', kind: 'date', required: true },
    enumOf('workCentre', WORK_CENTRES, 'workCentre'),
    enumOf('activity', ACTIVITIES, 'activity'),
    { name: 'restWeekday', kind: 'weekday' }
  ],
  PAGO: [
    enumOf('paymentMethod', PAYMENT_METHODS, 'paymentMethods'),
    { name: 'bankName', kind: 'text', max: 120 },
    enumOf('bankAccountType', ['MONETARIA', 'AHORRO'], 'fileChange.accountType', false),
    { name: 'bankAccountNumber', kind: 'text', max: 40 }
  ]
};

/** The fields read from the employee's record, not from the file (a reader without `employee.read` cannot see them). */
export const EMPLOYEE_FIELDS: ReadonlySet<string> = new Set(['cui', 'bankName', 'bankAccountType', 'bankAccountNumber']);
/** The one field read from the company's payroll settings. */
export const SETTINGS_FIELDS: ReadonlySet<string> = new Set(['employerIgssNumber']);

/** The account number as the API masks it for a reader who may not see it whole: `****` and its last four characters. */
export function isMaskedNumber(value: unknown): boolean {
  return typeof value === 'string' && /^\*{4}.{0,4}$/.test(value);
}

/** A value as the form shows it (a form control holds a string; `null` is the empty string, a flag `true` or `false`). */
export function toText(value: unknown): string {
  if (value === null || value === undefined) return '';
  return String(value);
}

/** What a form string means for [spec]: empty is `null`, a flag a boolean, a weekday a number. */
export function fromText(spec: FieldSpec, text: string | null): string | number | boolean | null {
  const trimmed = (text ?? '').trim();
  if (trimmed === '') return null;
  if (spec.kind === 'flag') return trimmed === 'true';
  if (spec.kind === 'weekday') return Number(trimmed);
  if (spec.kind === 'digits') return trimmed.replace(/[\s-]/g, '');
  return trimmed;
}

/** The weekdays a `weekday` field offers, as form strings. */
export const WEEKDAY_VALUES: readonly string[] = WEEKDAYS.map(String);

export interface Changed {
  readonly before: Record<string, unknown>;
  readonly after: Record<string, unknown>;
}

/**
 * `before` and `after` of a scope (UC-PRL-112): the fields whose entered value is not the one in force, each with the value seen. An
 * account number left empty is not changed (the form never holds the number in force); the number in force goes as the API showed it,
 * masked or whole (TC-PRL-112-11), and a typed number is always a change.
 */
export function changedFields(
  scope: FileScope,
  current: Readonly<Record<string, unknown>>,
  entered: Readonly<Record<string, string | null>>,
  skip: ReadonlySet<string> = new Set()
): Changed {
  const before: Record<string, unknown> = {};
  const after: Record<string, unknown> = {};
  for (const spec of SCOPE_FIELDS[scope]) {
    if (skip.has(spec.name)) continue;
    const value = fromText(spec, entered[spec.name] ?? null);
    const seen = current[spec.name] ?? null;
    if (spec.name === 'bankAccountNumber') {
      if (value === null) continue;
    } else if (value === seen) continue;
    before[spec.name] = seen;
    after[spec.name] = value;
  }
  return { before, after };
}

/** Whether [value] is a valid IGSS number: 1 to 20 digits (UC-PRL-112). */
export function igssNumberValid(value: string): boolean {
  return value === '' || IGSS_PATTERN.test(value);
}

/** Whether a scope needs its support: every scope but `LIBRO`, and a draft needs none (UC-PRL-112). */
export function supportRequired(scope: FileScope, draft: boolean): boolean {
  return scope !== 'LIBRO' && !draft;
}

/**
 * A file change's value as a person reads it (the detail dialog's and the decision board's): yes or no, a date, the label of an
 * enumeration or a dimension, else the text as the API sent it (an account number as it came, masked or whole). [t] translates a key.
 */
export function fieldValueText(name: string, raw: unknown, t: (key: string) => string, dimensions: DimensionOptions): string {
  if (raw === null || raw === undefined || raw === '') return '—';
  if (typeof raw === 'boolean') return t(raw ? 'payroll.fileChange.yes' : 'payroll.fileChange.no');
  const spec = Object.values(SCOPE_FIELDS)
    .flat()
    .find((field) => field.name === name);
  const text = String(raw);
  if (spec?.kind === 'date') return formatDate(text);
  if (spec?.kind === 'weekday') return t(`payroll.weekday.${text}`);
  if (spec?.kind === 'enum') return t(`payroll.${spec.labels}.${text}`);
  if (spec?.kind === 'dimension' && spec.dimension) {
    const option = dimensions[spec.dimension].find((item) => item.value === text);
    return option ? `${option.code ?? ''} ${option.label}`.trim() : text;
  }
  return text;
}

/** The fields of a scope a request names, in the scope's order. */
export function changedNames(scope: string, after: Readonly<Record<string, unknown>>): string[] {
  const specs = SCOPE_FIELDS[scope as FileScope] ?? [];
  return specs.map((spec) => spec.name).filter((name) => name in after);
}
