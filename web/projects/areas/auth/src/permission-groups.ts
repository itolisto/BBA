/** The resources of the permission codes, in the order a profile's card lists them (PERMISSIONS.md). */
export const RESOURCES = [
  'account',
  'journal',
  'period',
  'numbering',
  'report',
  'budget',
  'cash_flow_map',
  'audit',
  'user',
  'profile',
  'supplier',
  'supplier_invoice',
  'purchase_order',
  'stock_transfer',
  'payment',
  'bank',
  'sat',
  'dte_import',
  'customer',
  'sale',
  'fixed_asset',
  'advance',
  'advance_refund',
  'approval_plan',
  'association_credit',
  'association_disbursement',
  'association_entry',
  'association_exception',
  'association_loan',
  'association_lot',
  'association_member',
  'association_payment',
  'association_policy',
  'association_release',
  'association_report',
  'association_saving',
  'association_settings',
  'bank_account',
  'bank_movement',
  'billing',
  'budget_availability',
  'budget_reservation',
  'budget_segment',
  'cash',
  'cash_flow_plan',
  'company',
  'customer_note',
  'depreciation',
  'dimension',
  'employee',
  'exchange_rate',
  'expense_report',
  'import_file',
  'isr_withholding',
  'item_account',
  'item_class',
  'payment_reference',
  'payment_setting',
  'payroll',
  'payroll_change',
  'petty_cash',
  'price_override',
  'product',
  'receipt',
  'sale_note',
  'sale_price',
  'stock',
  'stock_adjustment',
  'stock_cost',
  'stock_opening',
  'store_credit',
  'store_credit_matrix',
  'supplier_regularisation',
  'year_close'
] as const;

/** The verbs, in the order a group lists them: reading first, then the steps a record goes through. */
export const ACTIONS = [
  'read',
  'create',
  'update',
  'import',
  'prepare',
  'review',
  'approve',
  'approve_unlimited',
  'post',
  'void',
  'reconcile',
  'block',
  'open',
  'close',
  'reopen',
  'move',
  'analyze',
  'attendance',
  'authorize',
  'bank_read',
  'cancel',
  'configure',
  'delete',
  'emit',
  'employee',
  'export',
  'lookup',
  'operate',
  'pay',
  'payment_control',
  'request',
  'return',
  'settings',
  'sign_presidency',
  'sign_treasury',
  'sign_vice_presidency',
  'validate',
  'verify'
] as const;

export interface PermissionGroup {
  /** The resource, as in the code (`account`); an unknown one keeps its raw text. */
  readonly resource: string;
  readonly actions: readonly string[];
}

const order = (list: readonly string[], value: string): number => {
  const index = list.indexOf(value);
  return index < 0 ? list.length : index;
};

/**
 * A profile's codes grouped by resource (UC-AUTH-014 step 5): `account.read` and `account.update` become one group `account`
 * with `read` and `update`. Groups follow [RESOURCES] and actions [ACTIONS]; anything unknown goes last, by its text.
 */
export function groupPermissions(codes: readonly string[]): PermissionGroup[] {
  const groups = new Map<string, string[]>();
  for (const code of codes) {
    const dot = code.indexOf('.');
    const resource = dot < 0 ? code : code.slice(0, dot);
    const action = dot < 0 ? '' : code.slice(dot + 1);
    groups.set(resource, [...(groups.get(resource) ?? []), action]);
  }
  return [...groups.entries()]
    .map(([resource, actions]) => ({
      resource,
      actions: [...actions].sort((a, b) => order(ACTIONS, a) - order(ACTIONS, b) || a.localeCompare(b))
    }))
    .sort((a, b) => order(RESOURCES, a.resource) - order(RESOURCES, b.resource) || a.resource.localeCompare(b.resource));
}
