import type { RoundView, SupplierResponse } from '@bba/api';
import type { StatusTone } from '@bba/ui';

export type SupplierStatus = SupplierResponse['status'];
export type RoundStatus = RoundView['status'];

/** The tone of each status (components.md, "Status tone table"). */
export const STATUS_TONE: Record<SupplierStatus, StatusTone> = {
  PENDIENTE_VALIDACION: 'warning',
  PENDIENTE_APROBACION: 'warning',
  ACTIVO: 'success',
  RECHAZADO: 'danger',
  INACTIVO: 'neutral',
  BLOQUEADO: 'danger'
};

export const ROUND_TONE: Record<RoundStatus, StatusTone> = {
  OPEN: 'warning',
  APPROVED: 'success',
  REJECTED: 'danger',
  SUPERSEDED: 'neutral'
};

export const STATUSES: readonly SupplierStatus[] = [
  'PENDIENTE_VALIDACION',
  'PENDIENTE_APROBACION',
  'ACTIVO',
  'RECHAZADO',
  'INACTIVO',
  'BLOQUEADO'
];

/** BR-SUP-001: a change of any of these starts a new approval round (the tax fields and the two accounts since 2026-11-23). */
export const SENSITIVE_FIELDS = [
  'nit',
  'bankName',
  'bankAccountType',
  'bankAccountNumber',
  'beneficiary',
  'paymentMethod',
  'creditLimit',
  'creditDays',
  'isrRegime',
  'isrWithholdingMode',
  'isrPaidDirectly',
  'vatRegime',
  'payablesAccountId',
  'vatCreditAccountId'
] as const;

/** Whether saving [changed] fields sends the supplier back to review (BR-SUP-001, BR-SUP-003). */
export function restartsApproval(status: SupplierStatus | null, changed: readonly string[]): boolean {
  if (status === null || changed.length === 0 || stoppedSensitive(status, changed)) return false;
  return status === 'RECHAZADO' || changed.some((field) => (SENSITIVE_FIELDS as readonly string[]).includes(field));
}

/** A sensitive change of a stopped supplier, which the API refuses until it is reactivated (UC-SUP-004 E6). */
export function stoppedSensitive(status: SupplierStatus | null, changed: readonly string[]): boolean {
  return (
    (status === 'INACTIVO' || status === 'BLOQUEADO') && changed.some((field) => (SENSITIVE_FIELDS as readonly string[]).includes(field))
  );
}

/** BR-SUP-006, in the API's order: what validation still needs (`SUP_NOT_QUALIFIED`'s `missing`). */
export function missingQualifications(supplier: SupplierResponse): string[] {
  const missing: string[] = [];
  if (!supplier.fiscalVerified) missing.push('FISCAL_VERIFIED');
  if (!supplier.legalDocsReviewed) missing.push('LEGAL_DOCS');
  if (!supplier.dueDiligenceDone) missing.push('DUE_DILIGENCE');
  if (!supplier.conflictOfInterestReviewed) missing.push('CONFLICT_OF_INTEREST');
  if (supplier.paymentMethod !== 'CHEQUE' && !supplier.bankVerified) missing.push('BANK_VERIFIED');
  if (supplier.usualPurchaseType !== 'INVENTARIO' && !supplier.debitAccount) missing.push('DEBIT_ACCOUNT');
  return missing;
}

/** Who did what in a round. */
export interface RoundPeople {
  readonly submitter: string | null;
  readonly editors: ReadonlySet<string>;
  readonly validator: string | null;
}

export function peopleOf(round: RoundView | undefined): RoundPeople {
  const steps = round?.steps ?? [];
  return {
    submitter: steps.find((step) => step.kind === 'SUBMIT')?.actor.id ?? null,
    editors: new Set(steps.filter((step) => step.kind === 'EDIT').map((step) => step.actor.id)),
    validator: steps.find((step) => step.kind === 'VALIDATE')?.actor.id ?? null
  };
}

/** Why [me] may not take [step] in a round (BR-APR-002), or null. Mirrors the API, which decides. */
export function barredReason(
  step: 'VALIDATE' | 'APPROVE' | 'REJECT',
  me: string | null,
  people: RoundPeople
): 'SUBMITTER' | 'EDITOR' | 'VALIDATOR' | null {
  if (me === null) return null;
  if (people.submitter === me) return 'SUBMITTER';
  if (people.editors.has(me)) return 'EDITOR';
  if (step === 'APPROVE' && people.validator === me) return 'VALIDATOR';
  return null;
}

/** The actions a status allows (BR-SUP-003), before permissions and segregation. */
export function actionsOf(status: SupplierStatus): {
  validate: boolean;
  approve: boolean;
  reject: boolean;
  deactivate: boolean;
  reactivate: boolean;
} {
  return {
    validate: status === 'PENDIENTE_VALIDACION',
    approve: status === 'PENDIENTE_APROBACION',
    reject: status === 'PENDIENTE_VALIDACION' || status === 'PENDIENTE_APROBACION',
    deactivate: status === 'ACTIVO',
    reactivate: status === 'INACTIVO' || status === 'BLOQUEADO'
  };
}

/** A NIT as the API stores it: digits and K, upper case (BR-SUP-007). */
export function normaliseNit(text: string): string {
  return text.toUpperCase().replace(/[^0-9K]/g, '');
}
