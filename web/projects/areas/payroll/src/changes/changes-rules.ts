import type { PayChangeRequest } from '@bba/api';
import type { StatusTone } from '@bba/ui';
import { formatMoney } from '@bba/ui';

/** The kinds of pay change UC-PRL-051 takes: a salary, the standing concepts, the incentive's opt-in, a loan and an association fee. */
export const CHANGE_KINDS = [
  'SUELDO',
  'COMISION',
  'BONO_EXTRA',
  'INCENTIVO_PRODUCTIVIDAD',
  'COTIZACION_INCENTIVO',
  'PRESTAMO',
  'CUOTA_ASOCIACION'
] as const;
export type ChangeKind = (typeof CHANGE_KINDS)[number];

/**
 * The states of a pay change, a file change and a staff document (UC-PRL-052, UC-PRL-057, UC-PRL-115; BR-PRL-078): a draft, waiting
 * for a second person, returned for correction, then decided. `RECHAZADO` is shown "No autorizada" (V338), as the file change's own
 * `NO_AUTORIZADA`; `AUTORIZADA` is a file change's `APROBADO`.
 */
export const DECISION_STATUSES = [
  'BORRADOR',
  'PENDIENTE',
  'DEVUELTA',
  'APROBADO',
  'AUTORIZADA',
  'RECHAZADO',
  'NO_AUTORIZADA',
  'DESCARTADA'
] as const;
export type DecisionStatus = (typeof DECISION_STATUSES)[number];

export const DECISION_TONE: Readonly<Record<DecisionStatus, StatusTone>> = {
  BORRADOR: 'neutral',
  PENDIENTE: 'warning',
  DEVUELTA: 'info',
  APROBADO: 'success',
  AUTORIZADA: 'success',
  RECHAZADO: 'danger',
  NO_AUTORIZADA: 'danger',
  DESCARTADA: 'neutral'
};

/** The statuses that hold the employee's one open slot (BR-PRL-078): a draft, a pending and a returned request. */
export const OPEN_STATUSES: readonly string[] = ['BORRADOR', 'PENDIENTE', 'DEVUELTA'];

/** The loans' states (UC-PRL-055). */
export const LOAN_STATUSES = ['ACTIVO', 'SALDADO'] as const;
export type LoanStatus = (typeof LOAN_STATUSES)[number];
export const LOAN_TONE: Readonly<Record<LoanStatus, StatusTone>> = { ACTIVO: 'info', SALDADO: 'success' };

/**
 * The staff documents' kinds a person records (UC-PRL-056): a contract and a paid leave are records, an unpaid absence reaches the run.
 * `SUSPENSION` is refused since V338 HR-3 (BR-PRL-047): the IGSS suspension is registered with the run (HR-1); old ones stay readable.
 */
export const DOCUMENT_KINDS = ['CONTRATO', 'PERMISO_CON_GOCE', 'AUSENCIA_SIN_GOCE'] as const;
export type DocumentKind = (typeof DOCUMENT_KINDS)[number];

/** The limits UC-PRL-051, UC-PRL-054, UC-PRL-056 and UC-PRL-059 check, so the form refuses what the API would. */
export const CHANGE_LIMITS = {
  maxAmount: 100_000_000,
  text: { min: 3, max: 160 },
  reason: 300,
  reference: { min: 3, max: 60 },
  maxSpanDays: 366
} as const;

/** Which fields of a proposal each kind takes (UC-PRL-051): the body never carries one the kind does not (`UNKNOWN_FIELD`). */
export interface KindFields {
  readonly amount: boolean;
  readonly principal: boolean;
  readonly optIn: boolean;
  readonly agreement: boolean;
}

export function fieldsOf(kind: string): KindFields {
  switch (kind) {
    case 'COTIZACION_INCENTIVO':
      return { amount: false, principal: false, optIn: true, agreement: false };
    case 'PRESTAMO':
      return { amount: true, principal: true, optIn: false, agreement: false };
    case 'INCENTIVO_PRODUCTIVIDAD':
      return { amount: true, principal: false, optIn: false, agreement: true };
    default:
      return { amount: true, principal: false, optIn: false, agreement: false };
  }
}

/** Whether [iso] is the 1st or the 16th of a month (BR-PRL-042), a real date. */
export function isEffectiveDay(iso: string | null | undefined): boolean {
  const match = /^(\d{4})-(\d{2})-(\d{2})$/.exec(iso ?? '');
  if (!match) return false;
  const [month, day] = [Number(match[2]), Number(match[3])];
  if (day !== 1 && day !== 16) return false;
  return month >= 1 && month <= 12;
}

/** The first 1st or 16th on or after [todayIso]: the date a proposal opens with. */
export function nextEffectiveDate(todayIso: string): string {
  const [year, month, day] = todayIso.split('-').map(Number);
  const pad = (value: number) => String(value).padStart(2, '0');
  if (day === 1 || day === 16) return todayIso;
  if (day < 16) return `${year}-${pad(month)}-16`;
  return month === 12 ? `${year + 1}-01-01` : `${year}-${pad(month + 1)}-01`;
}

/** The latest 1st or 16th on or before [todayIso]: the date a salary proposal falls back to when the next one has no minimum wage loaded. */
export function previousEffectiveDate(todayIso: string): string {
  const [year, month, day] = todayIso.split('-').map(Number);
  const pad = (value: number) => String(value).padStart(2, '0');
  return `${year}-${pad(month)}-${day >= 16 ? '16' : '01'}`;
}

/**
 * The bounds of a loan's monthly instalment (BR-PRL-046): the principal over 24 months and over 5, each rounded up to the cent, in
 * integer cents like the API's `minimum` and `maximum`.
 */
export function loanBounds(principal: number): { minimum: number; maximum: number } {
  return { minimum: Math.floor((principal + 23) / 24), maximum: Math.floor((principal + 4) / 5) };
}

/** Whether [instalment] lies within [loanBounds] of [principal]. */
export function instalmentValid(principal: number | null, instalment: number | null): boolean {
  if (principal === null || instalment === null || principal < 1) return false;
  const { minimum, maximum } = loanBounds(principal);
  return instalment >= minimum && instalment <= maximum;
}

/** The salary an approver types back must equal the proposed one, in cents (BR-PRL-042). */
export function typedBackMatches(typed: number | null | undefined, proposed: number): boolean {
  return typed !== null && typed !== undefined && Number.isInteger(typed) && typed === proposed;
}

/** Whether [userId] proposed or recorded the paper, so it cannot decide it (BR-APR-002, BR-PRL-047); the API decides. */
export function ownPaper(userId: string | null | undefined, authorId: string | null | undefined): boolean {
  return !!userId && !!authorId && userId === authorId;
}

/** The three kinds of request "Cambios de sueldo y prestaciones" lists together (UC-PRL-115, UC-PRL-052, UC-PRL-057). */
export type RequestType = 'PAY' | 'FILE' | 'DOC';

/** What a person may do with a request, from its status and who proposed it (the API decides: this only shows the buttons). */
export type RequestAction = 'complete' | 'correct' | 'discard' | 'approve' | 'return' | 'close';

export interface RequestFacts {
  readonly type: RequestType;
  readonly status: string;
  /** Who proposed a pay or file change, or recorded a document. */
  readonly author: string | null | undefined;
}

export interface Who {
  readonly userId: string | null | undefined;
  readonly can: (code: string) => boolean;
}

/**
 * The actions a request offers (BR-PRL-077, BR-PRL-078, BR-PRL-079): its proposer completes a draft, corrects a returned one and
 * discards a draft (a document has no draft); a holder of `payroll_change.approve` authorises, returns or closes a pending one (a
 * document is only approved or returned). `own` says the proposer holds the approval too: the buttons stay, disabled with the reason
 * (BR-APR-002), as on the file's tabs.
 */
export function requestActions(request: RequestFacts, who: Who): { actions: RequestAction[]; own: boolean } {
  const mine = who.can('payroll.employee') && ownPaper(who.userId, request.author);
  const out: RequestAction[] = [];
  let own = false;
  if (request.status === 'BORRADOR' && mine) out.push('complete', 'discard');
  if (request.status === 'DEVUELTA' && mine) out.push('correct');
  if (request.status === 'PENDIENTE' && who.can('payroll_change.approve')) {
    own = ownPaper(who.userId, request.author);
    out.push('approve', 'return');
    if (request.type !== 'DOC') out.push('close');
  }
  return { actions: out, own };
}

/** The values a proposal's form holds. */
export interface ProposalValues {
  readonly kind: string;
  readonly effectiveFrom: string;
  readonly support: string;
  readonly amount: number | null;
  readonly principal: number | null;
  readonly optIn: boolean;
  readonly agreement: string;
  readonly indicator: string;
}

/** The body of UC-PRL-051 for [values]: only the fields the kind takes. */
export function proposalBody(values: ProposalValues): PayChangeRequest {
  const fields = fieldsOf(values.kind);
  return {
    kind: values.kind as PayChangeRequest['kind'],
    effectiveFrom: values.effectiveFrom,
    support: values.support.trim(),
    ...(fields.amount ? { amount: values.amount } : {}),
    ...(fields.principal ? { principal: values.principal } : {}),
    ...(fields.optIn ? { optIn: values.optIn } : {}),
    ...(fields.agreement ? { agreement: values.agreement.trim(), indicator: values.indicator.trim() } : {})
  };
}

/** A document's calendar days, both ends included (UC-PRL-056), or null when a date is missing or the span runs backwards. */
export function spanDays(from: string | null | undefined, to: string | null | undefined): number | null {
  const start = Date.parse(`${from ?? ''}T00:00:00Z`);
  const end = Date.parse(`${to ?? ''}T00:00:00Z`);
  if (Number.isNaN(start) || Number.isNaN(end) || end < start) return null;
  return Math.round((end - start) / 86_400_000) + 1;
}

/** Whether the document needs an end date: every kind but a contract (UC-PRL-056). */
export function needsEnd(kind: string): boolean {
  return kind !== 'CONTRATO';
}

/** The employees a `PRL_CHANGES_PENDING` refusal names (`params.employees`, a list of codes) as one text. */
export function employeesText(value: unknown): string {
  if (Array.isArray(value)) return value.map(String).join(', ');
  return value === null || value === undefined ? '' : String(value);
}

/**
 * A change's (or a concept's) value as a screen shows it: the opt-in's answer, "Termina" for an amount of 0 (it ends the concept,
 * UC-PRL-051 A3), else the amount in quetzales. [t] translates a key of `payroll.changes`.
 */
export function changeValueText(change: { kind: string; amount: number; optIn?: boolean | null }, t: (key: string) => string): string {
  if (change.kind === 'COTIZACION_INCENTIVO') return t(change.optIn ? 'optIn.yes' : 'optIn.no');
  if (change.amount === 0) return t('ends');
  return formatMoney(change.amount);
}
