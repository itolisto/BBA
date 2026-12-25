import { formatAmount } from '@bba/ui';

/** A translation key and its values. */
export interface Text {
  readonly key: string;
  readonly params: Record<string, unknown>;
}

/**
 * The subject types the engine runs today (UC-APR-001); one not listed shows its raw code. Since slice 13a's merge also the reopening
 * of a period, since slice 19b an asset's movement, since slice 18c a budget version, since slice 17-adj a stock adjustment, since slice 15c a customer's regularisation note, since slice 20d a payroll run, since V270's slice A1 a version of the store-credit matrix, since T-PRL P3 a pay change, since V338 HR-3 a change of a labour file, and since V338 T-ASOC S4 the association's credit.
 */
export const SUBJECT_TYPES = [
  'SUPPLIER',
  'CUSTOMER',
  'STOCK_TRANSFER',
  'PURCHASE_ORDER',
  'PURCHASE_ORDER_REVISION',
  'PAYMENT',
  'SAT_PAYMENT',
  'SUPPLIER_INVOICE',
  'SUPPLIER_REGULARISATION',
  'EXPENSE_REPORT',
  'PERIOD_REOPEN',
  'YEAR_CLOSE',
  'PAYROLL',
  'PAYROLL_CHANGE',
  'PAYROLL_FILE_CHANGE',
  'PAYROLL_HELD_CASE',
  'FIXED_ASSET_MOVEMENT',
  'BUDGET',
  'BUDGET_SEGMENT',
  'STOCK_ADJUSTMENT',
  'CUSTOMER_NOTE',
  'CUSTOMER_REFUND',
  'SALE_NOTE',
  'IMPORT_CLOSE',
  'STORE_CREDIT_MATRIX',
  'ASOC_CREDIT',
  'ASOC_RELEASE',
  'ASOC_LOT_CANCEL'
] as const;

/** The subject types whose title has a sentence under it (the rest are told by their title alone). */
export const SUBJECT_NOTES = [
  'SUPPLIER',
  'CUSTOMER',
  'PURCHASE_ORDER',
  'PURCHASE_ORDER_REVISION',
  'SAT_PAYMENT',
  'SUPPLIER_INVOICE',
  'SUPPLIER_REGULARISATION',
  'EXPENSE_REPORT',
  'PAYROLL_CHANGE',
  'PAYROLL_FILE_CHANGE',
  'PAYROLL_HELD_CASE',
  'ASOC_CREDIT',
  'ASOC_RELEASE',
  'ASOC_LOT_CANCEL',
  'FIXED_ASSET_MOVEMENT',
  'CUSTOMER_NOTE',
  'CUSTOMER_REFUND',
  'SALE_NOTE',
  'IMPORT_CLOSE'
] as const;

/** The plans whose steps are signed by a seat of the association's board, so their steps list no permission. */
export const SEAT_PLANS = ['ASOC_RELEASE'] as const;

/** The bars of segregation the API names (`approval.api.SegregationBar`); one not listed shows its raw code. */
export const BARS = [
  'SUBMITTER_NOT_VALIDATE',
  'EDITOR_NOT_VALIDATE',
  'SUBMITTER_NOT_APPROVE',
  'EDITOR_NOT_APPROVE',
  'VALIDATOR_NOT_APPROVE',
  'SUBMITTER_NOT_REJECT',
  'EDITOR_NOT_REJECT',
  'VALIDATOR_NOT_REJECT_AT_APPROVAL'
] as const;

/** A plan's short title (what it approves); a type not listed shows its raw code. */
export const subjectText = (type: string): Text =>
  (SUBJECT_TYPES as readonly string[]).includes(type) ? { key: `auth.plans.subject.${type}.title`, params: {} } : { key: type, params: {} };

/** The sentence under a plan's title (when it applies, who decides it), or null when the title says it all. */
export const subjectNote = (type: string): Text | null =>
  (SUBJECT_NOTES as readonly string[]).includes(type) ? { key: `auth.plans.subject.${type}.note`, params: {} } : null;

/** The module headings the plans group under, in the order the answer lists them (`approval.api.ApprovalPlan.module`); one not listed shows its raw code. */
export const MODULES = ['assets', 'inventory', 'ledger', 'partners', 'purchasing', 'sales', 'reporting', 'payroll', 'association'] as const;

export const moduleText = (module: string): Text =>
  (MODULES as readonly string[]).includes(module) ? { key: `auth.plans.module.${module}`, params: {} } : { key: module, params: {} };

/** Who decides a step that names no permission: the plans whose signers are chosen by seat, not by permission say so; any other says it generally. */
export const unnamedStepText = (type: string): Text =>
  (SEAT_PLANS as readonly string[]).includes(type)
    ? { key: `auth.plans.unnamedStep.${type}`, params: {} }
    : { key: 'auth.plans.unnamedStep.default', params: {} };

export const barText = (bar: string): Text =>
  (BARS as readonly string[]).includes(bar) ? { key: `auth.plans.bar.${bar}`, params: {} } : { key: bar, params: {} };

/**
 * A tier's amount range (UC-APR-001 step 4): "Cualquier monto" for a plan's one unbounded tier, else "Hasta Q 5,000.00",
 * "De Q 5,000.01 a Q 25,000.00" and "Más de Q 25,000.00", from the bounds in cents (each inclusive).
 */
export function tierText(bounds: readonly (number | null | undefined)[], index: number): Text {
  const upTo = bounds[index] ?? null;
  const previous = index > 0 ? (bounds[index - 1] ?? null) : null;
  if (upTo === null && previous === null) return { key: 'auth.plans.tier.any', params: {} };
  if (upTo === null) return { key: 'auth.plans.tier.above', params: { from: formatAmount(previous!) } };
  if (previous === null) return { key: 'auth.plans.tier.upTo', params: { to: formatAmount(upTo) } };
  return { key: 'auth.plans.tier.between', params: { from: formatAmount(previous + 1), to: formatAmount(upTo) } };
}
