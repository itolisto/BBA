import type {
  AccountResponse,
  RoundView,
  SupplierInvoiceResponse,
  SupplierPaymentResponse,
  SupplierResponse,
  SystemAccountResponse
} from '@bba/api';
import type { ComboOption, StatusTone } from '@bba/ui';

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

/** BR-SUP-001 (2026-11-24): a verification mark switched on is a sensitive change; switched off it is saved in place. */
export const VERIFICATION_MARKS = ['fiscalVerified', 'bankVerified'] as const;

/**
 * Whether [changes] (the fields that differ from the stored supplier, with their new values) hold a sensitive change: a field of
 * BR-SUP-001, or a verification mark switched on. Mirrors the API's `SupplierField.sensitiveChange`, which decides.
 */
export function sensitiveChange(changes: Readonly<Record<string, unknown>>): boolean {
  return Object.entries(changes).some(
    ([field, value]) =>
      (SENSITIVE_FIELDS as readonly string[]).includes(field) ||
      ((VERIFICATION_MARKS as readonly string[]).includes(field) && value === true)
  );
}

/** Whether saving [changes] sends the supplier back to review (BR-SUP-001, BR-SUP-003). */
export function restartsApproval(status: SupplierStatus | null, changes: Readonly<Record<string, unknown>>): boolean {
  if (status === null || Object.keys(changes).length === 0 || stoppedSensitive(status, changes)) return false;
  return status === 'RECHAZADO' || sensitiveChange(changes);
}

/** A sensitive change of a stopped supplier, which the API refuses until it is reactivated (UC-SUP-004 E6). */
export function stoppedSensitive(status: SupplierStatus | null, changes: Readonly<Record<string, unknown>>): boolean {
  return (status === 'INACTIVO' || status === 'BLOQUEADO') && sensitiveChange(changes);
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

export type InvoiceStatus = SupplierInvoiceResponse['status'];

/** The tone of a supplier invoice's status on the supplier's page (components.md, "Status tone table"; as UC-PAY-001's list). */
export const INVOICE_TONE: Readonly<Record<InvoiceStatus, StatusTone>> = {
  CONTABILIZADA: 'success',
  ANULADA: 'neutral'
};

export type PaymentStatus = SupplierPaymentResponse['status'];

/** The tone of a supplier payment's status on the supplier's page (components.md, "Status tone table"; as UC-PAY-006's list). */
export const PAYMENT_TONE: Readonly<Record<PaymentStatus, StatusTone>> = {
  PENDIENTE_APROBACION: 'warning',
  CONTABILIZADO: 'success',
  RECHAZADO: 'danger',
  ANULADO: 'neutral'
};

/**
 * "Utilizado" (UC-SUP-002): the payables balance against the credit limit. A limit of 0 is no limit (BR-PAY-003); invoices are in
 * quetzales, so a limit in another currency is not compared. The percentage is rounded down, so 100 % means the limit is reached.
 */
export type CreditUse =
  | { readonly kind: 'unlimited' }
  | { readonly kind: 'foreign' }
  | { readonly kind: 'used'; readonly percent: number; readonly over: boolean };

export function creditUse(balance: number, limit: number, currency: string): CreditUse {
  if (limit <= 0) return { kind: 'unlimited' };
  if (currency !== 'GTQ') return { kind: 'foreign' };
  return { kind: 'used', percent: Math.floor((balance * 100) / limit), over: balance > limit };
}

/** The two supplier accounts BR-SUP-010 constrains, by the system role each stands beside. */
export type GuardedRole = 'SUPPLIERS' | 'VAT_CREDIT';

/**
 * The accounts a supplier's payables or IVA credit picker offers (BR-SUP-010, UC-SUP-003 E4 "Web"): the role's own account and the
 * active posting accounts beside it (the same parent), leaving out any another system role names and the bank accounts' ledger
 * accounts the user can see; none while the role names no account. [current] (the supplier's own account, perhaps saved before the
 * rule) stays offered so an edit does not blank it. Null when the system accounts are unknown: the caller offers every active
 * posting account and the API refuses what the rule does not allow.
 */
export function supplierAccountOptions(
  accounts: readonly AccountResponse[],
  role: GuardedRole,
  systemAccounts: readonly SystemAccountResponse[] | null,
  bankLedgerIds: ReadonlySet<string>,
  current: string | null
): ComboOption[] | null {
  if (systemAccounts === null) return null;
  const roleId = systemAccounts.find((item) => item.role === role)?.account?.id ?? null;
  const roleAccount = roleId === null ? null : (accounts.find((account) => account.id === roleId) ?? null);
  const otherRoles = new Set(systemAccounts.filter((item) => item.role !== role && item.account).map((item) => item.account!.id));
  const parent = roleAccount?.parentId ?? null;
  const allowed = roleAccount
    ? accounts.filter(
        (account) =>
          account.role === 'POSTING' &&
          account.status === 'ACTIVE' &&
          (account.id === roleAccount.id || (parent !== null && account.parentId === parent)) &&
          !otherRoles.has(account.id) &&
          !bankLedgerIds.has(account.id)
      )
    : [];
  const kept = current !== null && !allowed.some((account) => account.id === current) ? accounts.find((a) => a.id === current) : undefined;
  return [...allowed, ...(kept ? [kept] : [])].map((account) => ({ value: account.id, code: account.code, label: account.name }));
}
