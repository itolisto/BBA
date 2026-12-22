import type { StatusTone } from '@bba/ui';
import { formatDate, formatMoney, formatQuantity } from '@bba/ui';

/** A labour file's states (UC-PRL-004; V338 HR-1: an Alta not yet authorised and a withdrawn one, BR-PRL-019). */
export const FILE_STATUSES = ['ACTIVO', 'BAJA', 'ALTA_REGISTRADA', 'ALTA_RETIRADA'] as const;
export type FileStatus = (typeof FILE_STATUSES)[number];

export const FILE_STATUS_TONE: Readonly<Record<FileStatus, StatusTone>> = {
  ACTIVO: 'success',
  BAJA: 'neutral',
  ALTA_REGISTRADA: 'warning',
  ALTA_RETIRADA: 'neutral'
};

export const SCHEMES = ['TURNOS', 'SALARIO_FIJO'] as const;
export type Scheme = (typeof SCHEMES)[number];

/** A file's pay frequency; `MENSUAL_ANTICIPO` (a month paid in two halves: an advance in the first fortnight) is a fixed salary's only (UC-PRL-003). */
export const FREQUENCIES = ['QUINCENAL', 'MENSUAL', 'MENSUAL_ANTICIPO'] as const;
export type Frequency = (typeof FREQUENCIES)[number];

/** The company's default frequency takes the first two only: `MENSUAL_ANTICIPO` is a file's own choice (UC-PRL-041). */
export const DEFAULT_FREQUENCIES = ['QUINCENAL', 'MENSUAL'] as const;

/** The frequencies a scheme can take: a `TURNOS` file is never `MENSUAL_ANTICIPO` (UC-PRL-003 E2, UC-PRL-006). */
export function frequenciesFor(scheme: string | null | undefined): readonly Frequency[] {
  return scheme === 'SALARIO_FIJO' ? FREQUENCIES : FREQUENCIES.filter((frequency) => frequency !== 'MENSUAL_ANTICIPO');
}

export const WORK_CENTRES = ['CE1', 'CE2'] as const;
export const ACTIVITIES = ['NO_AGRICOLA', 'AGRICOLA', 'EXPORTADORA'] as const;
/** How an employee is paid (UC-PRL-003, UC-PRL-026): by bank transfer, or by a cheque whose number is typed at the payment. */
export const PAYMENT_METHODS = ['TRANSFERENCIA', 'CHEQUE'] as const;
export const WEEKDAYS = [1, 2, 3, 4, 5, 6, 7] as const;

/** The limits UC-PRL-003 E2 and UC-PRL-041 E2 check, so the form refuses what the API would. */
export const LIMITS = {
  employeeCode: 20,
  position: 80,
  igssNumber: 20,
  reason: 500,
  maxSalary: 100_000_000,
  maxDivisor: 744
} as const;

/** The longest each of the file's extra texts may be (UC-PRL-003, T-PRL P4); each is optional and one line. */
export const EXTRA_LIMITS = {
  address: 200,
  phone: 30,
  department: 80,
  section: 80,
  licenceNumber: 30,
  gender: 20,
  nationality: 60
} as const;
/** The earliest birth date the API takes (UC-PRL-003). */
export const EARLIEST_BIRTH = '1900-01-01';

/** `^[0-9]{1,20}$` also shapes the employer's number at IGSS (UC-PRL-041, T-PRL P4). */
export const EMPLOYER_IGSS_MAX = 20;

/** `^[0-9]{1,20}$`, the IGSS number's shape (UC-PRL-003 E2). */
export const IGSS_PATTERN = /^[0-9]{1,20}$/;

/** An employee code as the API keeps it: one line, no surrounding spaces, no control character (UC-PRL-003 E2). */
export function employeeCodeValid(code: string): boolean {
  return code.length >= 1 && code.length <= LIMITS.employeeCode && code === code.trim() && !/[\u0000-\u001f\u007f-\u009f]/.test(code);
}

/** Basis points as a percentage with two decimals, es-GT style: 483 → "4.83". */
export function bpText(bp: number): string {
  const sign = bp < 0 ? '-' : '';
  const abs = Math.abs(bp);
  return `${sign}${Math.trunc(abs / 100)}.${String(abs % 100).padStart(2, '0')}`;
}

/** A legal parameter's value in its unit (UC-PRL-002): `BP` a percentage, `CENTS` quetzales, `THOUSANDTHS` a quantity. */
export function parameterValue(value: number, unit: string): { key: string; value: string } {
  switch (unit) {
    case 'BP':
      return { key: 'payroll.rules.unit.BP', value: bpText(value) };
    case 'CENTS':
      return { key: 'payroll.rules.unit.CENTS', value: formatMoney(value) };
    case 'THOUSANDTHS':
      return { key: 'payroll.rules.unit.THOUSANDTHS', value: formatQuantity(value) };
    default:
      return { key: String(value), value: String(value) };
  }
}

/**
 * A legal parameter's name in Spanish (UX-6: the constant `SALARIO_MINIMO_CE1_NO_AGRICOLA` is never on screen). A key with no name
 * answers the generic one, never the constant.
 */
export function parameterName(translator: { instant(key: string): unknown }, key: string): string {
  const path = `payroll.rules.param.${key}`;
  const name = translator.instant(path);
  return typeof name === 'string' && name !== path ? name : (translator.instant('payroll.rules.unnamed') as string);
}

/** The figures of `payroll.errors.missingParameter`: the parameter's name, the day and its year (UX-6: no constant, and a next step). */
export function missingParameterParams(
  translator: { instant(key: string): unknown },
  params: Record<string, unknown>
): Record<string, unknown> {
  const iso = String(params['date'] ?? '');
  return { name: parameterName(translator, String(params['key'] ?? '')), date: formatDate(iso), year: iso.slice(0, 4) };
}

/** The names of the keys, joined for a sentence. */
export function parameterNames(translator: { instant(key: string): unknown }, keys: readonly string[]): string {
  return keys.map((key) => parameterName(translator, key)).join('; ');
}

/** A month written out for a title or a lead: "2026-12" is "diciembre 2026" (never ISO on screen; tables use `MM/AAAA`). */
export function monthTitle(translator: { instant(key: string): unknown }, month: string): string {
  const [year, number] = month.split('-');
  const name = translator.instant(`payroll.attendance.month.${Number(number)}`);
  return typeof name === 'string' && !name.startsWith('payroll.') ? `${name} ${year}` : month;
}

/** Vacation days are thousandths (BR-PRL-011): 15000 → "15". */
export function daysText(thousandths: number): string {
  return formatQuantity(thousandths);
}

/** The fields of a labour file UC-PRL-006 may change, as the API names them. */
export const FILE_FIELDS = [
  'employeeCode',
  'scheme',
  'frequency',
  'position',
  'hireDate',
  'workCentre',
  'activity',
  'paymentMethod',
  'igssNumber',
  'restWeekday',
  'branchId',
  'costCentreId',
  'businessLineId',
  'projectId',
  'address',
  'phone',
  'department',
  'section',
  'licenceNumber',
  'birthDate',
  'gender',
  'nationality'
] as const;
export type FileField = (typeof FILE_FIELDS)[number];
export type FileValues = Readonly<Record<FileField, string | number | null>>;

/** UC-PRL-006's merge patch: only the fields whose value differs from the file's (empty: nothing to send, A1). */
export function fileDiff(before: FileValues, after: FileValues): Partial<Record<FileField, string | number | null>> {
  const patch: Partial<Record<FileField, string | number | null>> = {};
  for (const field of FILE_FIELDS) {
    if ((before[field] ?? null) !== (after[field] ?? null)) patch[field] = after[field] ?? null;
  }
  return patch;
}
