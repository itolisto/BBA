import type { HireRequest, MovementItem, SuspensionMovementRequest, TerminationMovementRequest } from '@bba/api';
import { errorKey } from '@bba/core';
import type { StatusTone } from '@bba/ui';
import { formatDate } from '@bba/ui';

/**
 * The personnel movements of HR-1 (BR-PRL-071..074): an Alta, a Baja and an IGSS suspension, each recorded in the open fortnight and
 * authorised when Gerencia approves the fortnight's run. Pure rules the three screens, their dialogs and their specs share.
 */
export const MOVEMENT_KINDS = ['ALTA', 'BAJA', 'SUSPENSION'] as const;
export type MovementKind = (typeof MOVEMENT_KINDS)[number];

/** The route's `:kind` and the kind it shows (`/nomina/personal/altas`, UC-PRL-100..103). */
export const KIND_SLUGS: Readonly<Record<string, MovementKind>> = { altas: 'ALTA', bajas: 'BAJA', suspensiones: 'SUSPENSION' };

export function kindOfSlug(slug: string | null | undefined): MovementKind | null {
  return slug && Object.prototype.hasOwnProperty.call(KIND_SLUGS, slug) ? KIND_SLUGS[slug] : null;
}

export const MOVEMENT_STATUSES = ['BORRADOR', 'REGISTRADA', 'AUTORIZADA', 'RETIRADA', 'DESCARTADA'] as const;
export type MovementStatus = (typeof MOVEMENT_STATUSES)[number];

/** The status tones of a movement (components.md, "Status tone table"): a registered one waits for the run's approval. */
export const MOVEMENT_TONE: Readonly<Record<MovementStatus, StatusTone>> = {
  BORRADOR: 'neutral',
  REGISTRADA: 'warning',
  AUTORIZADA: 'success',
  RETIRADA: 'danger',
  DESCARTADA: 'neutral'
};

export function movementTone(status: string): StatusTone {
  return MOVEMENT_TONE[status as MovementStatus] ?? 'neutral';
}

/** The limits UC-PRL-100..105 check, so a form refuses what the API would. */
export const MOVEMENT_LIMITS = {
  names: 120,
  position: 80,
  reference: { min: 3, max: 100 },
  reason: 200,
  proofName: 100,
  maxSalary: 100_000_000,
  bank: { name: 80, number: 40 }
} as const;

/** A suspension's proof (BR-PRL-073, ADR-0019): a PDF, JPEG or PNG of at most 1 MB. */
export const PROOF_MAX = 1_048_576;
export const PROOF_TYPES = ['application/pdf', 'image/jpeg', 'image/png'] as const;
export const PROOF_EXTENSIONS = ['.pdf', '.jpg', '.jpeg', '.png'] as const;
export type ProofType = (typeof PROOF_TYPES)[number];

export function proofTypeAllowed(type: string): type is ProofType {
  return (PROOF_TYPES as readonly string[]).includes(type);
}

/** `12 345 678` as the size a person reads: bytes, kilobytes or megabytes with one decimal. */
export function proofSize(bytes: number): string {
  const decimal = (value: number, unit: number, name: string): string => {
    const tenths = Math.round((value * 10) / unit);
    return `${Math.trunc(tenths / 10)}.${tenths % 10} ${name}`;
  };
  if (bytes < 1024) return `${bytes} B`;
  if (bytes < 1_048_576) return decimal(bytes, 1024, 'KB');
  return decimal(bytes, 1_048_576, 'MB');
}

/** A CUI as the API takes it: 13 digits once spaces and hyphens are removed (UC-PRL-100). */
export function cuiDigits(text: string): string {
  return text.replace(/[\s-]/g, '');
}
export function cuiValid(text: string): boolean {
  return /^[0-9]{13}$/.test(cuiDigits(text));
}

/** The API shows a bank account number as `****` and its last four characters unless the reader may see it whole (BR-SUP-023). */
export function isMasked(number: string | null | undefined): boolean {
  return !!number && number.startsWith('****');
}

/** The buttons a movement offers its person (UC-PRL-104, UC-PRL-105): only its recorder, a draft completed or discarded, a registered one corrected or withdrawn. */
export type MovementAction = 'complete' | 'discard' | 'correct' | 'withdraw';

export function movementActions(
  movement: Pick<MovementItem, 'status' | 'recordedBy'>,
  who: { readonly userId: string | null | undefined; readonly can: (code: string) => boolean }
): readonly MovementAction[] {
  if (!who.can('payroll.employee') || !who.userId || movement.recordedBy !== who.userId) return [];
  if (movement.status === 'BORRADOR') return ['complete', 'discard'];
  if (movement.status === 'REGISTRADA') return ['correct', 'withdraw'];
  return [];
}

/** What an error shows: a translation key with its params and, for a refusal on one field, the field. */
export interface Failure {
  readonly key: string;
  readonly params: Record<string, unknown>;
  readonly field?: string;
}

/**
 * The refusal "no period open" names the kind of period the employee's pay frequency needs (GAP-PAY-02): the API answers the reason
 * only, so the dialog passes the frequency it knows (the employee picked, or the hire's own).
 */
function periodClosedKey(reason: string, frequency: string | null): string {
  const known = frequency === 'QUINCENAL' || frequency === 'MENSUAL' || frequency === 'MENSUAL_ANTICIPO';
  return `payroll.movements.errors.periodClosed.${reason === 'NO_PERIOD' && known ? `NO_PERIOD_${frequency}` : reason}`;
}

/**
 * The text of an API refusal of a movement (UC-PRL-100..105): the six `PRL_MOVEMENT_*`/`PRL_HIRE_*` codes carry the values the person
 * needs (the open fortnight's dates, the field taken, the employer number to carry), formatted here (`DD/MM/YYYY`, money from cents);
 * any other code is its own `core.errors` text.
 */
export function movementFailure(code: string, params: Record<string, unknown> = {}, frequency: string | null = null): Failure {
  const text = (value: unknown): string => (typeof value === 'string' ? value : '');
  switch (code) {
    case 'PRL_MOVEMENT_DATE_INVALID':
      return params['min'] && params['max']
        ? {
            key: 'payroll.movements.errors.dateRange',
            params: { min: formatDate(text(params['min'])), max: formatDate(text(params['max'])) }
          }
        : { key: errorKey(code), params };
    case 'PRL_MOVEMENT_PERIOD_CLOSED':
      // The server names the pay frequency whose periods it looked at (GAP-PAY-02); the form's own is the fallback.
      return { key: periodClosedKey(text(params['reason']) || 'NO_PERIOD', text(params['frequency']) || frequency), params };
    case 'PRL_HIRE_IDENTITY_TAKEN': {
      const field = text(params['field']) === 'igssNumber' ? 'igssNumber' : 'cui';
      return { key: `payroll.movements.errors.identityTaken.${field}`, params, field };
    }
    case 'PRL_EMPLOYER_IGSS_MISMATCH':
      return {
        key: 'payroll.movements.errors.employerMismatch',
        params: { expected: text(params['expected']) },
        field: 'employerIgssNumber'
      };
    case 'AUTH_FORBIDDEN':
      return params['reason'] === 'NOT_RECORDER'
        ? { key: 'payroll.movements.errors.notRecorder', params }
        : { key: errorKey(code), params };
    default:
      return { key: errorKey(code), params };
  }
}

// ---- The Alta's form (UC-PRL-100) -------------------------------------------------------------------------------------

/** What the Alta's form holds: texts as typed, enumerations and dimension ids as the select gives them, money as cents. */
export interface HireValues {
  givenNames: string;
  surnames: string;
  cui: string;
  birthDate: string;
  address: string;
  phone: string;
  igssNumber: string;
  licenceStatus: string | null;
  licenceNumber: string;
  gender: string;
  nationality: string;
  position: string;
  scheme: string | null;
  frequency: string | null;
  hireDate: string;
  workCentre: string | null;
  activity: string | null;
  restWeekday: string | null;
  branchId: string | null;
  businessLineId: string | null;
  costCentreId: string | null;
  projectId: string | null;
  department: string;
  section: string;
  monthlySalary: number | null;
  extraBonus: number | null;
  overtimeAllowed: boolean;
  productivityAllowed: boolean;
  isrMethod: string | null;
  paymentMethod: string | null;
  bankName: string;
  bankAccountType: string | null;
  bankAccountNumber: string;
  employerIgssNumber: string;
}

export const EMPTY_HIRE: HireValues = {
  givenNames: '',
  surnames: '',
  cui: '',
  birthDate: '',
  address: '',
  phone: '',
  igssNumber: '',
  licenceStatus: null,
  licenceNumber: '',
  gender: '',
  nationality: '',
  position: '',
  scheme: 'TURNOS',
  frequency: null,
  hireDate: '',
  workCentre: 'CE1',
  activity: 'NO_AGRICOLA',
  restWeekday: null,
  branchId: null,
  businessLineId: null,
  costCentreId: null,
  projectId: null,
  department: '',
  section: '',
  monthlySalary: null,
  extraBonus: null,
  overtimeAllowed: false,
  productivityAllowed: false,
  isrMethod: 'AUTOMATICO',
  paymentMethod: 'TRANSFERENCIA',
  bankName: '',
  bankAccountType: 'MONETARIA',
  bankAccountNumber: '',
  employerIgssNumber: ''
};

const blank = (text: string): string | null => (text.trim() === '' ? null : text.trim());

/**
 * The Alta's request. A registered Alta is the whole body (a blank optional text is `null`; the rest day only for a fixed salary; the
 * bank trio only for a transfer, a licence number only with a licence). A draft sends the typed values as they are, only those the
 * person typed, and never a masked account number (the server keeps what a draft says; a masked one would overwrite the whole).
 */
export function hireBody(v: HireValues, draft: boolean): HireRequest {
  const transfer = v.paymentMethod !== 'CHEQUE';
  const fixed = v.scheme === 'SALARIO_FIJO';
  if (draft) {
    const typed: Record<string, string | number | boolean> = {};
    const put = (name: string, value: string | number | boolean | null | undefined): void => {
      if (value === null || value === undefined || value === '') return;
      typed[name] = typeof value === 'string' ? value.trim() : value;
    };
    for (const name of [
      'givenNames',
      'surnames',
      'cui',
      'birthDate',
      'address',
      'phone',
      'igssNumber',
      'licenceNumber',
      'gender',
      'nationality',
      'position',
      'hireDate',
      'department',
      'section',
      'bankName',
      'employerIgssNumber'
    ] as const)
      put(name, v[name]);
    for (const name of [
      'licenceStatus',
      'scheme',
      'frequency',
      'workCentre',
      'activity',
      'branchId',
      'businessLineId',
      'costCentreId',
      'projectId',
      'isrMethod',
      'paymentMethod',
      'bankAccountType'
    ] as const)
      put(name, v[name]);
    put('monthlySalary', v.monthlySalary);
    put('extraBonus', v.extraBonus);
    if (fixed && v.restWeekday) put('restWeekday', Number(v.restWeekday));
    put('overtimeAllowed', v.overtimeAllowed);
    put('productivityAllowed', v.productivityAllowed);
    if (!isMasked(v.bankAccountNumber)) put('bankAccountNumber', v.bankAccountNumber);
    return { draft: true, ...typed } as HireRequest;
  }
  return {
    draft: false,
    givenNames: v.givenNames.trim(),
    surnames: v.surnames.trim(),
    cui: cuiDigits(v.cui),
    birthDate: blank(v.birthDate),
    address: blank(v.address),
    phone: blank(v.phone),
    igssNumber: blank(v.igssNumber),
    licenceStatus: (v.licenceStatus as HireRequest['licenceStatus']) ?? null,
    licenceNumber: v.licenceStatus === 'NO' ? null : blank(v.licenceNumber),
    gender: blank(v.gender),
    nationality: blank(v.nationality),
    position: v.position.trim(),
    scheme: v.scheme as HireRequest['scheme'],
    frequency: (v.frequency as HireRequest['frequency']) ?? null,
    hireDate: v.hireDate,
    workCentre: v.workCentre as HireRequest['workCentre'],
    activity: v.activity as HireRequest['activity'],
    restWeekday: fixed && v.restWeekday ? Number(v.restWeekday) : null,
    branchId: v.branchId,
    businessLineId: v.businessLineId,
    costCentreId: v.costCentreId,
    projectId: v.projectId,
    department: blank(v.department),
    section: blank(v.section),
    monthlySalary: v.monthlySalary,
    extraBonus: v.extraBonus && v.extraBonus > 0 ? v.extraBonus : null,
    overtimeAllowed: v.overtimeAllowed,
    productivityAllowed: v.productivityAllowed,
    isrMethod: v.isrMethod as HireRequest['isrMethod'],
    paymentMethod: (v.paymentMethod as HireRequest['paymentMethod']) ?? 'TRANSFERENCIA',
    bankName: transfer ? blank(v.bankName) : null,
    bankAccountType: transfer ? v.bankAccountType : null,
    bankAccountNumber: transfer ? blank(v.bankAccountNumber) : null,
    employerIgssNumber: blank(v.employerIgssNumber)
  };
}

const asText = (value: unknown): string => (typeof value === 'string' ? value : typeof value === 'number' ? String(value) : '');
const asChoice = (value: unknown): string | null => (typeof value === 'string' && value !== '' ? value : null);
const asMoney = (value: unknown): number | null => {
  const n = typeof value === 'number' ? value : typeof value === 'string' && /^[0-9]+$/.test(value) ? Number(value) : null;
  return n !== null && Number.isSafeInteger(n) ? n : null;
};
const asFlag = (value: unknown): boolean => value === true || value === 'true';

/**
 * The form's values from a movement's `values` (UC-PRL-107; a draft's as typed, so each is coerced, never trusted). A masked account
 * number is not put in the field: the person types it whole, and `maskedAccount` says what the file holds (never guessed back).
 */
export function hireValuesFrom(values: Readonly<Record<string, unknown>>): { values: HireValues; maskedAccount: string | null } {
  const account = asText(values['bankAccountNumber']);
  const masked = isMasked(account);
  const read = {
    ...EMPTY_HIRE,
    givenNames: asText(values['givenNames']),
    surnames: asText(values['surnames']),
    cui: asText(values['cui']),
    birthDate: asText(values['birthDate']),
    address: asText(values['address']),
    phone: asText(values['phone']),
    igssNumber: asText(values['igssNumber']),
    licenceStatus: asChoice(values['licenceStatus']),
    licenceNumber: asText(values['licenceNumber']),
    gender: asText(values['gender']),
    nationality: asText(values['nationality']),
    position: asText(values['position']),
    scheme: asChoice(values['scheme']) ?? EMPTY_HIRE.scheme,
    frequency: asChoice(values['frequency']),
    hireDate: asText(values['hireDate']),
    workCentre: asChoice(values['workCentre']) ?? EMPTY_HIRE.workCentre,
    activity: asChoice(values['activity']) ?? EMPTY_HIRE.activity,
    restWeekday: values['restWeekday'] === null || values['restWeekday'] === undefined ? null : asText(values['restWeekday']) || null,
    branchId: asChoice(values['branchId']),
    businessLineId: asChoice(values['businessLineId']),
    costCentreId: asChoice(values['costCentreId']),
    projectId: asChoice(values['projectId']),
    department: asText(values['department']),
    section: asText(values['section']),
    monthlySalary: asMoney(values['monthlySalary']),
    extraBonus: asMoney(values['extraBonus']),
    overtimeAllowed: asFlag(values['overtimeAllowed']),
    productivityAllowed: asFlag(values['productivityAllowed']),
    isrMethod: asChoice(values['isrMethod']) ?? EMPTY_HIRE.isrMethod,
    paymentMethod: asChoice(values['paymentMethod']) ?? EMPTY_HIRE.paymentMethod,
    bankName: asText(values['bankName']),
    bankAccountType: asChoice(values['bankAccountType']) ?? EMPTY_HIRE.bankAccountType,
    bankAccountNumber: masked ? '' : account
  } satisfies HireValues;
  return { values: read, maskedAccount: masked ? account : null };
}

// ---- The Baja's and the suspension's forms (UC-PRL-101, UC-PRL-103) ---------------------------------------------------

export interface TerminationValues {
  employeeId: string | null;
  terminationDate: string;
  reference: string;
  reason: string;
}

/** A Baja's request: the file only when recording (a correction refuses `employeeId`, UC-PRL-104). */
export function terminationBody(v: TerminationValues, draft: boolean, withEmployee: boolean): TerminationMovementRequest {
  const body: TerminationMovementRequest = {
    draft,
    terminationDate: blank(v.terminationDate),
    reference: blank(v.reference),
    reason: blank(v.reason)
  };
  return withEmployee ? { ...body, employeeId: v.employeeId } : body;
}

export function terminationValuesFrom(employeeId: string | null, values: Readonly<Record<string, unknown>>): TerminationValues {
  return {
    employeeId,
    terminationDate: asText(values['terminationDate']),
    reference: asText(values['reference']),
    reason: asText(values['reason'])
  };
}

export interface SuspensionValues {
  employeeId: string | null;
  dateFrom: string;
  dateTo: string;
  reference: string;
  salaryAdjustment: number | null;
}

/** A suspension's request: the backed adjustment in cents (absent is 0), the proof by its `uploadId` (a draft holds none, UC-PRL-103). */
export function suspensionBody(
  v: SuspensionValues,
  options: { readonly draft: boolean; readonly withEmployee: boolean; readonly uploadId: string | null; readonly proofName: string | null }
): SuspensionMovementRequest {
  const body: SuspensionMovementRequest = {
    draft: options.draft,
    dateFrom: blank(v.dateFrom),
    dateTo: blank(v.dateTo),
    reference: blank(v.reference),
    salaryAdjustment: v.salaryAdjustment ?? 0,
    ...(options.uploadId && !options.draft ? { uploadId: options.uploadId } : {}),
    ...(options.proofName && !options.draft ? { proofName: options.proofName } : {})
  };
  return options.withEmployee ? { ...body, employeeId: v.employeeId } : body;
}

export function suspensionValuesFrom(employeeId: string | null, values: Readonly<Record<string, unknown>>): SuspensionValues {
  return {
    employeeId,
    dateFrom: asText(values['dateFrom']),
    dateTo: asText(values['dateTo']),
    reference: asText(values['reference']),
    salaryAdjustment: asMoney(values['salaryAdjustment'])
  };
}

/** The extension of the proof as the store keeps it, for the default file name the API gives (`respaldo-<number>.<ext>`). */
export function proofNameFor(fileName: string): string {
  const name = fileName.replace(/[\r\n]+/g, ' ').trim();
  return name.length > MOVEMENT_LIMITS.proofName ? name.slice(name.length - MOVEMENT_LIMITS.proofName) : name;
}

// ---- The detail (UC-PRL-107) ------------------------------------------------------------------------------------------

export type ValueKind = 'money' | 'date' | 'flag' | 'enum' | 'text';
export interface ValueEntry {
  readonly key: string;
  readonly kind: ValueKind;
  readonly value: string | number | boolean;
}

const MONEY_KEYS: ReadonlySet<string> = new Set(['monthlySalary', 'extraBonus', 'salaryAdjustment']);
const ENUM_KEYS: ReadonlySet<string> = new Set([
  'scheme',
  'frequency',
  'workCentre',
  'activity',
  'paymentMethod',
  'isrMethod',
  'bankAccountType',
  'licenceStatus',
  'restWeekday'
]);

/**
 * What a movement's `values` or a revision's `snapshot` show, in the order the API sent them: scalars only (a revision's nested `values` read as its own), an empty one left out, a
 * dimension's id left out (a bare id says nothing), each with how it is written (money from cents, an ISO date as DD/MM/YYYY, a flag in
 * words, an enumeration by its label). The account number is whatever the API sent, never masked or unmasked here.
 */
export function valueEntries(values: Readonly<Record<string, unknown>>): ValueEntry[] {
  const entries: ValueEntry[] = [];
  for (const [key, value] of Object.entries(values)) {
    if (value === null || value === undefined || value === '' || key.endsWith('Id') || key === 'proofFileId') continue;
    // A revision's snapshot keeps the movement's own values under `values`: they read with the rest.
    if (key === 'values' && typeof value === 'object' && !Array.isArray(value)) {
      entries.push(...valueEntries(value as Record<string, unknown>));
      continue;
    }
    if (typeof value === 'boolean') entries.push({ key, kind: 'flag', value });
    else if (typeof value === 'number')
      entries.push({ key, kind: MONEY_KEYS.has(key) ? 'money' : ENUM_KEYS.has(key) ? 'enum' : 'text', value });
    else if (typeof value === 'string')
      entries.push({ key, kind: /^\d{4}-\d{2}-\d{2}$/.test(value) ? 'date' : ENUM_KEYS.has(key) ? 'enum' : 'text', value });
  }
  return entries;
}
