import type { AccountResponse, CustomerResponse, RoundView, SystemAccountResponse } from '@bba/api';
import type { ComboOption, StatusTone, StepState } from '@bba/ui';
import { roleSiblingOptions } from '../common/role-siblings';
import type { MarkRule } from '../common/verification-marks';

export type CustomerStatus = CustomerResponse['status'];
export type CustomerType = CustomerResponse['customerType'];
export type StepKind = RoundView['steps'][number]['kind'];

/** The tone of each status (components.md, "Status tone table"), as the supplier's: the same statuses and approval (BR-CLI-001). */
export const STATUS_TONE: Readonly<Record<CustomerStatus, StatusTone>> = {
  PENDIENTE_VALIDACION: 'warning',
  PENDIENTE_APROBACION: 'warning',
  ACTIVO: 'success',
  RECHAZADO: 'danger',
  INACTIVO: 'neutral',
  BLOQUEADO: 'danger'
};

export const STATUSES: readonly CustomerStatus[] = [
  'PENDIENTE_VALIDACION',
  'PENDIENTE_APROBACION',
  'ACTIVO',
  'RECHAZADO',
  'INACTIVO',
  'BLOQUEADO'
];

/**
 * The types a request may choose; `CONSUMIDOR_FINAL` belongs to the consumer final alone (BR-CLI-007). `PERSONA` ("Persona
 * individual") since T-AR: the one type that may carry a CUI (BR-CLI-002 as revised).
 */
export const CUSTOMER_TYPES: readonly Exclude<CustomerType, 'CONSUMIDOR_FINAL'>[] = ['EMPRESA', 'PERSONA', 'FUNDACION', 'GOBIERNO', 'OTRO'];

export type CustomerSegment = CustomerResponse['segment'];
export type IdKind = CustomerResponse['idKind'];

/** BR-CLI-013: the segments a person may choose; `ANTERIOR` is only kept from before the segments, never chosen. */
export const SEGMENTS: readonly Exclude<CustomerSegment, 'ANTERIOR'>[] = ['SOCIO', 'EMPLEADO', 'PUBLICO', 'INSTITUCIONAL'];

/** Every segment, for the list's filter and tiles (`ANTERIOR` last: "Pendiente de clasificar"). */
export const ALL_SEGMENTS: readonly CustomerSegment[] = [...SEGMENTS, 'ANTERIOR'];

/**
 * BR-CLI-013: the segments that may have credit; `EMPLEADO` and `PUBLICO` are cash only, and an `ANTERIOR` customer keeps the
 * credit it [hadCredit] until it is classified but gains none (the user's decision 6, 2026-12-08).
 */
export function creditAllowed(segment: CustomerSegment | null, hadCredit = false): boolean {
  if (segment === 'ANTERIOR') return hadCredit;
  return segment === null || segment === 'SOCIO' || segment === 'INSTITUCIONAL';
}

/** BR-CLI-013: a `SOCIO` carries the company's employee code. */
export function codeRequired(segment: CustomerSegment | null): boolean {
  return segment === 'SOCIO';
}

/** BR-CLI-002 as revised (N-22 b, provisional): a CUI is offered only for a person. */
export function cuiAllowed(customerType: string | null): boolean {
  return customerType === 'PERSONA';
}

/** A CUI as the API keeps it: its 13 digits, leading zeros kept (spaces and hyphens removed). */
export function normaliseCui(text: string): string {
  return text.replace(/[\s-]/g, '');
}

/**
 * BR-CLI-004: a change of any of these starts a new approval round (`associate` since slice 12d, BR-SAL-024; since T-AR the segment,
 * the employee code and the id kind in its place, BR-CLI-013; since slice 14f the IVA withholding agent mark, BR-CLI-017).
 */
export const SENSITIVE_FIELDS = [
  'nit',
  'creditEnabled',
  'creditLimit',
  'creditDays',
  'vatExempt',
  'exemptionDocument',
  'exemptionValidUntil',
  'vatWithholdingAgent',
  'segment',
  'employeeCode',
  'idKind',
  'receivablesAccountId',
  'salesAccountId',
  'vatDebitAccountId',
  'defaultBranchId',
  'costCenterId',
  'businessLineId',
  'projectId'
] as const;

/**
 * BR-CLI-011: a change of the NIT or, since 2026-11-24, of the legal name clears "perfil fiscal verificado" unless the same change
 * marks it again (which is the mark switched on, a sensitive change).
 */
export const CUSTOMER_MARK_RULES: readonly MarkRule[] = [{ mark: 'fiscalVerified', clearedBy: ['nit', 'legalName'] }];

/** BR-CLI-007: the only fields of the consumer final that change (UC-CLI-004 E7). */
export const FINAL_CONSUMER_FIELDS = ['tradeName', 'contactName', 'phone', 'email', 'address'] as const;

/**
 * Whether [changes] (the fields that differ from the stored customer, with their new values) hold a sensitive change: a field of
 * BR-CLI-004, or "perfil fiscal verificado" switched on. Mirrors the API, which decides.
 */
export function sensitiveChange(changes: Readonly<Record<string, unknown>>): boolean {
  return Object.entries(changes).some(
    ([field, value]) => (SENSITIVE_FIELDS as readonly string[]).includes(field) || (field === 'fiscalVerified' && value === true)
  );
}

/** A sensitive change of a stopped customer, which the API refuses until it is reactivated (UC-CLI-004 E6). */
export function stoppedSensitive(status: CustomerStatus | null, changes: Readonly<Record<string, unknown>>): boolean {
  return (status === 'INACTIVO' || status === 'BLOQUEADO') && sensitiveChange(changes);
}

/** Whether saving [changes] sends the customer back to review (BR-CLI-004): any change of a rejected one, or a sensitive one. */
export function restartsApproval(status: CustomerStatus | null, changes: Readonly<Record<string, unknown>>): boolean {
  if (status === null || Object.keys(changes).length === 0 || stoppedSensitive(status, changes)) return false;
  return status === 'RECHAZADO' || sensitiveChange(changes);
}

/** BR-CLI-010, in the API's order: what validation still needs (`CLI_NOT_QUALIFIED`'s `missing`), [today] in Guatemala. */
export function missingQualifications(customer: CustomerResponse, today: string): string[] {
  const missing: string[] = [];
  if (!customer.fiscalVerified) missing.push('FISCAL_VERIFIED');
  if (customer.vatExempt && customer.exemptionValidUntil && customer.exemptionValidUntil < today) missing.push('EXEMPTION_EXPIRED');
  return missing;
}

/** The actions a customer's status allows (BR-CLI-001, BR-CLI-008), before permissions and segregation; the consumer final has none but its edit. */
export function actionsOf(customer: Pick<CustomerResponse, 'status' | 'finalConsumer'>): {
  validate: boolean;
  approve: boolean;
  reject: boolean;
  stop: boolean;
  reactivate: boolean;
} {
  const { status } = customer;
  const own = !customer.finalConsumer;
  return {
    validate: own && status === 'PENDIENTE_VALIDACION',
    approve: own && status === 'PENDIENTE_APROBACION',
    reject: own && (status === 'PENDIENTE_VALIDACION' || status === 'PENDIENTE_APROBACION'),
    stop: own && status === 'ACTIVO',
    reactivate: own && (status === 'INACTIVO' || status === 'BLOQUEADO')
  };
}

/** The customer's current round with its steps (UC-CLI-002), or undefined for the consumer final. */
export function currentRound(customer: CustomerResponse): RoundView | undefined {
  const number = customer.round?.number;
  return number === undefined ? undefined : customer.rounds?.find((round) => round.number === number);
}

/** The reason of the current round's rejection, or null. */
export function rejectionOf(customer: CustomerResponse): string | null {
  return currentRound(customer)?.steps.find((step) => step.kind === 'REJECT')?.reason ?? null;
}

/** One line of a round's `bba-stepper`: a step that happened, or the stage an open round waits for. */
export interface TimelineItem {
  /** A step's kind, or the stage still ahead (`VALIDATE`, `APPROVE`) of an open round. */
  readonly kind: StepKind;
  readonly state: StepState;
  readonly actor: string | null;
  readonly occurredAt: string | null;
  readonly reason: string | null;
}

/**
 * A round as its stepper shows it: its steps in the order they happened (a rejection `rejected`, the others `done`), and for an
 * open round the stages it still waits for: review (`current`) and approval (`pending`), or approval (`current`) once validated.
 * A closed round shows only what happened, so an approved one shows its three steps.
 */
export function timelineOf(round: RoundView): TimelineItem[] {
  const happened: TimelineItem[] = round.steps.map((step) => ({
    kind: step.kind,
    state: step.kind === 'REJECT' ? 'rejected' : 'done',
    actor: step.actor.name ?? null,
    occurredAt: step.occurredAt,
    reason: step.reason ?? null
  }));
  if (round.status !== 'OPEN') return happened;
  const waiting = (kind: StepKind, state: StepState): TimelineItem => ({ kind, state, actor: null, occurredAt: null, reason: null });
  return round.steps.some((step) => step.kind === 'VALIDATE')
    ? [...happened, waiting('APPROVE', 'current')]
    : [...happened, waiting('VALIDATE', 'current'), waiting('APPROVE', 'pending')];
}

/** The three customer accounts BR-CLI-012 constrains, by the system role each stands beside. */
export const ACCOUNT_ROLES = [
  { field: 'receivablesAccountId', ref: 'receivablesAccount', role: 'RECEIVABLES' },
  { field: 'salesAccountId', ref: 'salesAccount', role: 'SALES' },
  { field: 'vatDebitAccountId', ref: 'vatDebitAccount', role: 'VAT_DEBIT' }
] as const;

export type AccountField = (typeof ACCOUNT_ROLES)[number]['field'];
export type GuardedRole = (typeof ACCOUNT_ROLES)[number]['role'];

/**
 * The accounts a customer's receivables, sales or IVA debit picker offers (BR-CLI-012, UC-CLI-003 E4 "Web"), as the supplier's
 * (BR-SUP-010): null when the system accounts are unknown, so the caller offers every active posting account. The IVA debit account
 * may only be the role's (2026-11-24), so it offers none but the customer's current one (`roleSiblingOptions`).
 */
export function customerAccountOptions(
  accounts: readonly AccountResponse[],
  role: GuardedRole,
  systemAccounts: readonly SystemAccountResponse[] | null,
  bankLedgerIds: ReadonlySet<string>,
  current: string | null
): ComboOption[] | null {
  return roleSiblingOptions(accounts, role, systemAccounts, bankLedgerIds, current);
}
