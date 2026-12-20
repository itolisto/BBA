import { formatAmount } from '@bba/ui';
import { ACTIONS, RESOURCES } from '../permission-groups';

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
  'SALE_NOTE',
  'IMPORT_CLOSE',
  'STORE_CREDIT_MATRIX',
  'ASOC_CREDIT',
  'ASOC_RELEASE',
  'ASOC_LOT_CANCEL'
] as const;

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

export const subjectText = (type: string): Text =>
  (SUBJECT_TYPES as readonly string[]).includes(type) ? { key: `auth.plans.subject.${type}`, params: {} } : { key: type, params: {} };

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

/**
 * A permission as the profiles' cards name it, action and resource ("Revisar · Proveedores"), when both are known; otherwise
 * `null`, and the screen shows the code itself.
 */
export function permissionParts(code: string): { action: string; resource: string } | null {
  const dot = code.indexOf('.');
  if (dot < 0) return null;
  const resource = code.slice(0, dot);
  const action = code.slice(dot + 1);
  return (RESOURCES as readonly string[]).includes(resource) && (ACTIONS as readonly string[]).includes(action)
    ? { action: `auth.actions.${action}`, resource: `auth.resources.${resource}` }
    : null;
}
