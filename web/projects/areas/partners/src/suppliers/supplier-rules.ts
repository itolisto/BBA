import type {
  AccountResponse,
  RoundView,
  SupplierInvoiceResponse,
  SupplierPaymentResponse,
  SupplierResponse,
  SystemAccountResponse
} from '@bba/api';
import type { ComboOption, StatusTone } from '@bba/ui';
import { roleSiblingOptions } from '../common/role-siblings';
import type { MarkRule } from '../common/verification-marks';

export type SupplierStatus = SupplierResponse['status'];
export type SupplierOrigin = SupplierResponse['origin'];

/** BR-SUP-022 (slice T-SUP): a supplier is LOCAL or EXTERIOR, chosen when requested and never changed. */
export const ORIGINS: readonly SupplierOrigin[] = ['LOCAL', 'EXTERIOR'];

/** The country of every LOCAL supplier (BR-SUP-022). */
export const LOCAL_COUNTRY = 'GT';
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

/**
 * BR-SUP-001: a change of any of these starts a new approval round (the tax fields and the two accounts since 2026-11-23; an
 * EXTERIOR supplier's country and foreign tax id since slice T-SUP).
 */
export const SENSITIVE_FIELDS = [
  'nit',
  'country',
  'foreignTaxId',
  'bankName',
  'bankCode',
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

/** A NIT as the API stores it: digits and K, upper case, without leading zeros (BR-SUP-007, BR-CLI-002; zeros since 2026-11-24). */
export function normaliseNit(text: string): string {
  return text
    .toUpperCase()
    .replace(/[^0-9K]/g, '')
    .replace(/^0+/, '');
}

/**
 * A foreign tax id as the API stores it (BR-SUP-007, slice T-SUP): upper case, without spaces, dots, slashes or hyphens. The API
 * refuses one left empty, over 30 characters or with another character.
 */
export function normaliseForeignTaxId(text: string): string {
  return text.toUpperCase().replace(/[\s./-]/g, '');
}

/** An ISO 3166 alpha-2 country as the API stores it: trimmed and upper case (BR-SUP-022). */
export function normaliseCountry(text: string): string {
  return text.trim().toUpperCase();
}

/**
 * What a supplier's origin pre-fills in a new supplier's form (V231 L27125; BR-SUP-022): an EXTERIOR one dollars, ISR NO_RESIDENTE
 * and IVA NO_APLICA; a LOCAL one the country Guatemala and quetzales, its regimes left to choose ("Por verificar", BR-SUP-008).
 */
export function originPrefill(origin: SupplierOrigin): {
  readonly country: string | null;
  readonly currency: 'GTQ' | 'USD';
  readonly isrRegime: SupplierResponse['isrRegime'] | null;
  readonly vatRegime: SupplierResponse['vatRegime'] | null;
} {
  return origin === 'EXTERIOR'
    ? { country: null, currency: 'USD', isrRegime: 'NO_RESIDENTE', vatRegime: 'NO_APLICA' }
    : { country: LOCAL_COUNTRY, currency: 'GTQ', isrRegime: null, vatRegime: null };
}

/** The IVA regimes an origin allows (BR-SUP-008): `NO_APLICA` only for EXTERIOR. */
export function vatRegimesOf(origin: SupplierOrigin): SupplierResponse['vatRegime'][] {
  return origin === 'EXTERIOR' ? ['GENERAL_12', 'PEQUENO', 'EXENTO', 'NO_APLICA'] : ['GENERAL_12', 'PEQUENO', 'EXENTO'];
}

/** The system role a supplier's empty payables account means (BR-SUP-010 as widened by slice T-SUP). */
export function payablesRole(origin: SupplierOrigin): 'SUPPLIERS' | 'SUPPLIERS_FOREIGN' {
  return origin === 'EXTERIOR' ? 'SUPPLIERS_FOREIGN' : 'SUPPLIERS';
}

/** BR-SUP-020 (slice T-SUP): a supplier's documents, PDF or images up to 10 000 000 bytes, at most 30 live. */
export const DOCUMENT_TYPES = ['application/pdf', 'image/jpeg', 'image/png', 'image/webp'] as const;
export const DOCUMENT_EXTENSIONS = ['.pdf', '.jpg', '.jpeg', '.png', '.webp'] as const;
export const DOCUMENT_MAX = 10_000_000;
export const DOCUMENT_NAME_MAX = 100;
export const DOCUMENTS_LIVE_MAX = 30;

export function documentTypeAllowed(type: string): boolean {
  return (DOCUMENT_TYPES as readonly string[]).includes(type);
}

/** A document's size for people: "820 B", "34 KB", "2.4 MB" (decimal units, as BR-SUP-020's limit). */
export function documentSize(bytes: number): string {
  if (bytes < 1_000) return `${bytes} B`;
  if (bytes < 1_000_000) return `${Math.round(bytes / 1_000)} KB`;
  const tenths = Math.round(bytes / 100_000);
  return tenths % 10 === 0 ? `${tenths / 10} MB` : `${Math.trunc(tenths / 10)}.${tenths % 10} MB`;
}

/**
 * BR-SUP-009: what each verification mark verified, so a change of it clears the mark unless the same change marks it again (the
 * legal name since 2026-11-24).
 */
export const SUPPLIER_MARK_RULES: readonly MarkRule[] = [
  {
    mark: 'fiscalVerified',
    clearedBy: ['nit', 'country', 'foreignTaxId', 'legalName', 'isrRegime', 'isrWithholdingMode', 'isrPaidDirectly', 'vatRegime']
  },
  { mark: 'bankVerified', clearedBy: ['bankName', 'bankCode', 'bankAccountType', 'bankAccountNumber', 'beneficiary', 'paymentMethod'] }
];

export type InvoiceStatus = SupplierInvoiceResponse['status'];

/** The tone of a supplier invoice's status on the supplier's page (components.md, "Status tone table"; as UC-PAY-001's list). */
export const INVOICE_TONE: Readonly<Record<InvoiceStatus, StatusTone>> = {
  CONTABILIZADA: 'success',
  ANULADA: 'neutral',
  PENDIENTE_AUTORIZACION: 'warning',
  DIFERENCIA_RECHAZADA: 'danger',
  DESCARTADA: 'neutral'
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

/** The supplier accounts BR-SUP-010 constrains, by the system role each stands beside (`SUPPLIERS_FOREIGN` since slice T-SUP). */
export type GuardedRole = 'SUPPLIERS' | 'SUPPLIERS_FOREIGN' | 'VAT_CREDIT';

/**
 * The accounts a supplier's payables or IVA credit picker offers (BR-SUP-010, UC-SUP-003 E4 "Web"): for the payables the role's
 * own account and the active posting accounts beside it (the same parent), leaving out any another system role names and the bank
 * accounts' ledger accounts the user can see; none while the role names no account. The IVA credit account may only be the role's
 * (2026-11-24), so none is offered but the supplier's current one. [current] (the supplier's own account, perhaps saved before the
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
  return roleSiblingOptions(accounts, role, systemAccounts, bankLedgerIds, current);
}

/** A catalogue lookup with its interpolation values (`TranslateService.instant`). */
export type Translate = (key: string, params?: Record<string, unknown>) => string;

/**
 * UC-SUP-008 E6 (`SUP_HAS_OPEN_ORDERS`, BR-SUP-002): the refusal built from the parts present, each only when its count is above 0,
 * singular or plural by its count (ngx-translate has no plural forms, so the key is chosen here). Both counts 0 never comes from the
 * API; it falls back to the code's own text.
 */
export function openWorkMessage(orders: number, waitingInvoices: number, t: Translate): string {
  const parts: string[] = [];
  if (orders > 0) {
    parts.push(t(orders === 1 ? 'partners.deactivate.openWork.ordersOne' : 'partners.deactivate.openWork.ordersOther', { count: orders }));
  }
  if (waitingInvoices > 0) {
    parts.push(
      t(waitingInvoices === 1 ? 'partners.deactivate.openWork.invoicesOne' : 'partners.deactivate.openWork.invoicesOther', {
        count: waitingInvoices
      })
    );
  }
  if (parts.length === 0) return t('core.errors.SUP_HAS_OPEN_ORDERS', { orders, waitingInvoices });
  const joined = parts.length === 2 ? t('partners.deactivate.openWork.joined', { first: parts[0], second: parts[1] }) : parts[0];
  return t(orders + waitingInvoices === 1 ? 'partners.deactivate.openWork.sentenceOne' : 'partners.deactivate.openWork.sentenceOther', {
    parts: joined
  });
}
