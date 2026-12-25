import type { SystemAccountResponse } from '@bba/api';

type Role = SystemAccountResponse['role'];

/** The module each system role belongs to, in the order the page lists them (LED-10: grouped by module, with a search). */
export const SYSTEM_GROUPS: readonly { readonly key: string; readonly roles: readonly Role[] }[] = [
  {
    key: 'sales',
    roles: [
      'SALES',
      'SALES_RETURNS',
      'RECEIVABLES',
      'CUSTOMER_ADVANCES',
      'CUSTOMER_REFUNDS_PAYABLE',
      'CARD_RECEIVABLES',
      'CARD_FEES',
      'VAT_DEBIT',
      'VAT_WITHHELD_RECEIVED',
      'COST_OF_SALES'
    ]
  },
  { key: 'cash', roles: ['CASH', 'BANK', 'CASH_IN_TRANSIT', 'CASH_DIFFERENCE', 'CASH_SHORTAGE_RECEIVABLE', 'CASH_OVERAGE'] },
  {
    key: 'purchasing',
    roles: [
      'SUPPLIERS',
      'SUPPLIERS_FOREIGN',
      'VAT_CREDIT',
      'ISR_WITHHELD',
      'VAT_SPECIAL_WITHHELD',
      'ADVANCES',
      'SUPPLIER_DEBIT_BALANCES',
      'DUCA_PAYABLE',
      'FUEL_IDP'
    ]
  },
  { key: 'inventory', roles: ['INVENTORY', 'INVENTORY_ADJUSTMENT'] },
  { key: 'assets', roles: ['ASSET_WRITE_OFF', 'ASSET_SALE_REVENUE', 'ASSET_SALE_COST'] },
  { key: 'taxes', roles: ['ISR_PAYABLE', 'ISR_ANNUAL_PAYABLE', 'ISR_PREPAYMENT', 'ISO_PAYABLE'] },
  {
    key: 'payroll',
    roles: [
      'PAYROLL_SALARIES',
      'PAYROLL_COMMISSIONS',
      'PAYROLL_INCENTIVE_BONUS',
      'PAYROLL_EMPLOYER_CONTRIBUTIONS',
      'PAYROLL_SEVERANCE',
      'PAYROLL_VACATION',
      'PAYROLL_AGUINALDO',
      'PAYROLL_BONO14',
      'PAYROLL_ADVANCES',
      'SALARIES_PAYABLE',
      'IGSS_EMPLOYEE_PAYABLE',
      'IGSS_EMPLOYER_PAYABLE',
      'IRTRA_PAYABLE',
      'ISR_SALARIES_WITHHELD',
      'PROVISION_AGUINALDO',
      'PROVISION_BONO14',
      'PROVISION_SEVERANCE',
      'PROVISION_VACATION',
      'EMPLOYEE_LOANS',
      'ASSOCIATION_FEES_PAYABLE',
      'JUDICIAL_WITHHOLDINGS_PAYABLE'
    ]
  },
  { key: 'close', roles: ['YEAR_RESULT'] }
];

/** A role no group lists (a module merged after this page) goes to "Otros". */
export const OTHER_GROUP = 'other';

export interface SystemGroup {
  readonly key: string;
  readonly items: SystemAccountResponse[];
}

const strip = (text: string): string =>
  text
    .normalize('NFD')
    .replace(/[\u0300-\u036f]/g, '')
    .toLowerCase()
    .trim();

/**
 * The roles in their module's group, keeping only those whose name, use or account matches [query] (accents and case ignored).
 * [text] answers a role's name and use in words.
 */
export function groupSystemRoles(roles: readonly SystemAccountResponse[], query: string, text: (role: Role) => string): SystemGroup[] {
  const needle = strip(query);
  const matches = (item: SystemAccountResponse): boolean =>
    !needle || strip(`${text(item.role)} ${item.account?.code ?? ''} ${item.account?.name ?? ''}`).includes(needle);
  const listed = new Set(SYSTEM_GROUPS.flatMap((group) => group.roles));
  const byRole = new Map(roles.map((item) => [item.role, item]));
  const groups: SystemGroup[] = SYSTEM_GROUPS.map((group) => ({
    key: group.key,
    items: group.roles.map((role) => byRole.get(role)).filter((item): item is SystemAccountResponse => !!item && matches(item))
  }));
  groups.push({ key: OTHER_GROUP, items: roles.filter((item) => !listed.has(item.role) && matches(item)) });
  return groups.filter((group) => group.items.length > 0);
}

/** "Por confirmar" while no person has ever saved the role's account (UX-62): the seeded mapping still waits for the accountant. */
export const toConfirm = (item: Pick<SystemAccountResponse, 'updatedBy'>): boolean => !item.updatedBy;
