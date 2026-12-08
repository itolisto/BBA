import type { MenuGroup, RailGroup, RailGroupId, RailLink, RailSoon } from '@bba/core';

/**
 * The rail the side navigation shows (ADR-0020): V136's 14 groups, in V136's order, each with the ids of its entries in V136's order.
 * An id is a built screen when an area declares it in its `<area>.menu.ts`, and a greyed-out "Próximamente" entry when it only
 * appears in `COMING_SOON`. A screen that ships declares an entry with the id the catalogue already lists, so it replaces the
 * "Próximamente" with no edit here; an id listed in two groups (the books, in Finanzas and in Reportería, as in V136) shows twice.
 * A built screen V136 has no slot for names its group in its own entry (`MenuEntry.group`) and goes to the end of that group.
 * `rail.spec.ts` checks the whole against the real menu, so an entry can never be dropped without a failing test.
 *
 * Not listed on purpose (not ported, `docs/prototype-map.md`): Configuración de proveedores, Configuración de clientes, Centro de
 * reportería, Organización y centros (the tab "Estructura" of Dimensiones). Panel de control and Gerencia are "Inicio ejecutivo" for
 * now (round 7). The landing, V231's splash, is no entry: the rail's brand card opens it (ADR-0024).
 */
interface RailGroupDefinition {
  readonly id: RailGroupId;
  /** Translation key of the group's heading (the `web` namespace). */
  readonly label: string;
  /** Material Symbols name of the group's tile. */
  readonly icon: string;
  readonly entries: readonly string[];
}

/** An entry every signed-in user has, with no permission; `withPermission`: only a user who holds at least one permission. */
interface AlwaysEntry {
  readonly link: RailLink;
  /** The group it goes to the end of when `RAIL` does not list its id (as a built screen's `MenuEntry.group`). */
  readonly group: RailGroupId;
  readonly withPermission?: boolean;
}

/**
 * Entries every signed-in user has, with no permission (ADR-0024): "Por atender" first (1a), "Inicio ejecutivo" (UC-REP-003, its
 * tiles each by its own code, so only a user who holds some permission gets the entry) and "Mi cuenta", the last of Configuración (1c).
 */
export const ALWAYS: Readonly<Record<string, AlwaysEntry>> = {
  pending: { link: { kind: 'link', id: 'pending', label: 'web.menu.pending', icon: 'inbox', route: '/por-atender' }, group: 'dashboards' },
  'executive-home': {
    link: { kind: 'link', id: 'executive-home', label: 'web.menu.executiveHome', icon: 'home', route: '/tableros/inicio-ejecutivo' },
    group: 'dashboards',
    withPermission: true
  },
  'my-account': {
    link: { kind: 'link', id: 'my-account', label: 'web.menu.myAccount', icon: 'key', route: '/mi-cuenta' },
    group: 'settings'
  }
};

export const RAIL: readonly RailGroupDefinition[] = [
  {
    id: 'dashboards',
    label: 'web.menu.group.dashboards',
    icon: 'dashboard',
    entries: ['pending', 'executive-home', 'board', 'customer-profitability']
  },
  {
    id: 'finance',
    label: 'web.menu.group.finance',
    icon: 'bar_chart',
    entries: [
      'received-dtes',
      'fx-rates',
      'new-entry',
      'journal-register',
      'journal-book',
      'general-ledger',
      'balance-sheet',
      'income-statement',
      'trial-balance',
      'equity-changes',
      'chart-of-accounts',
      'dimensions',
      'periods'
    ]
  },
  {
    id: 'payables',
    label: 'web.menu.group.payables',
    icon: 'request_quote',
    entries: ['payables', 'suppliers', 'supplier-approvals', 'isr-withholdings', 'supplier-payments']
  },
  {
    id: 'purchases',
    label: 'web.menu.group.purchases',
    icon: 'shopping_cart',
    entries: ['purchase-orders', 'imports', 'purchase-history', 'supplier-invoices']
  },
  {
    id: 'sales',
    label: 'web.menu.group.sales',
    icon: 'receipt_long',
    entries: [
      'sale-invoices',
      'counter',
      'quotes',
      'credit-debit-notes',
      'customers',
      'receivables',
      'customer-approvals',
      'receipts',
      'cash-desk',
      'cash-sessions'
    ]
  },
  {
    id: 'treasury',
    label: 'web.menu.group.treasury',
    icon: 'account_balance',
    entries: ['bank-accounts', 'bank-reconciliation', 'cash-flow', 'bank-movements', 'card-settlements']
  },
  {
    id: 'inventory',
    label: 'web.menu.group.inventory',
    icon: 'inventory_2',
    entries: ['products', 'stock', 'inventory-book', 'transfers', 'catalogue']
  },
  { id: 'pricing', label: 'web.menu.group.pricing', icon: 'sell', entries: ['price-lists', 'price-margins', 'price-history'] },
  {
    id: 'assets',
    label: 'web.menu.group.assets',
    icon: 'domain',
    entries: ['fixed-assets', 'assets-by-location', 'assets-book']
  },
  { id: 'payroll', label: 'web.menu.group.payroll', icon: 'badge', entries: ['payroll'] },
  { id: 'integrations', label: 'web.menu.group.integrations', icon: 'link', entries: ['integrations-centre', 'fel-queue'] },
  {
    id: 'reports',
    label: 'web.menu.group.reports',
    icon: 'description',
    entries: [
      'journal-book',
      'general-ledger',
      'purchase-book',
      'sales-book',
      'balance-sheet',
      'income-statement',
      'trial-balance',
      'result-by-region',
      'result-by-business-line'
    ]
  },
  { id: 'audit', label: 'web.menu.group.audit', icon: 'verified', entries: ['control-centre', 'audit-log'] },
  {
    id: 'settings',
    label: 'web.menu.group.settings',
    icon: 'settings',
    entries: ['users', 'approval-plans', 'settings-backups', 'number-series']
  }
];

/** V136 screens we have not built: shown greyed out with "Próximamente" until an area declares an entry with the same id. */
export const COMING_SOON: Readonly<Record<string, { readonly label: string; readonly icon: string }>> = {
  'customer-profitability': { label: 'web.menu.soon.customerProfitability', icon: 'trending_up' },
  'fx-rates': { label: 'web.menu.soon.fxRates', icon: 'payments' },
  'isr-withholdings': { label: 'web.menu.soon.isrWithholdings', icon: 'receipt' },
  imports: { label: 'web.menu.soon.imports', icon: 'local_shipping' },
  'purchase-history': { label: 'web.menu.soon.purchaseHistory', icon: 'history' },
  quotes: { label: 'web.menu.soon.quotes', icon: 'description' },
  'credit-debit-notes': { label: 'web.menu.soon.creditDebitNotes', icon: 'swap_horiz' },
  'cash-flow': { label: 'web.menu.soon.cashFlow', icon: 'trending_up' },
  'price-lists': { label: 'web.menu.soon.priceLists', icon: 'sell' },
  'price-margins': { label: 'web.menu.soon.priceMargins', icon: 'savings' },
  'price-history': { label: 'web.menu.soon.priceHistory', icon: 'history' },
  'fixed-assets': { label: 'web.menu.soon.fixedAssets', icon: 'domain' },
  'assets-by-location': { label: 'web.menu.soon.assetsByLocation', icon: 'warehouse' },
  'assets-book': { label: 'web.menu.soon.assetsBook', icon: 'menu_book' },
  payroll: { label: 'web.menu.soon.payroll', icon: 'badge' },
  'integrations-centre': { label: 'web.menu.soon.integrationsCentre', icon: 'link' },
  'fel-queue': { label: 'web.menu.soon.felQueue', icon: 'receipt_long' },
  'approval-plans': { label: 'web.menu.soon.approvalPlans', icon: 'rule' },
  'settings-backups': { label: 'web.menu.soon.settingsBackups', icon: 'folder' }
};

/**
 * The rail for one user (UC-AUTH-004 step 5): a built entry needs its permission and every one of `alsoRequires`; a "Próximamente"
 * entry has no permission and shows only when `showSoon` (the user holds at least one permission, so a user with none still sees an
 * empty menu); a "Próximamente" is never shown for an id an area declares, even one the user may not open; a group with nothing
 * left is not shown.
 */
export function buildRail(menu: readonly MenuGroup[], can: (permission: string) => boolean, showSoon: boolean): RailGroup[] {
  const declared = menu.flatMap((area) => area.entries);
  const openable = new Map(declared.filter((entry) => [entry.permission, ...(entry.alsoRequires ?? [])].every(can)).map((e) => [e.id, e]));
  const declaredIds = new Set(declared.map((entry) => entry.id));
  const listed = new Set(RAIL.flatMap((group) => group.entries));

  const always = (id: string): RailLink | null => {
    const entry = ALWAYS[id];
    return entry && (!entry.withPermission || showSoon) ? entry.link : null;
  };
  const link = (id: string): RailLink | null => {
    if (ALWAYS[id]) return always(id);
    const entry = openable.get(id);
    return entry ? { kind: 'link', id, label: entry.label, icon: entry.icon, route: entry.route, query: entry.query } : null;
  };
  const soon = (id: string): RailSoon | null => {
    const entry = COMING_SOON[id];
    return showSoon && entry && !declaredIds.has(id) ? { kind: 'soon', id, label: entry.label, icon: entry.icon } : null;
  };

  return RAIL.map((group) => {
    const entries = group.entries.map((id) => link(id) ?? soon(id));
    // A built screen the catalogue does not list goes to the end of the group it names.
    const extra = [...openable.values()].filter((entry) => !listed.has(entry.id) && entry.group === group.id).map((e) => link(e.id));
    // An entry every user has that the catalogue does not list ("Mi cuenta") goes after them.
    const own = Object.keys(ALWAYS)
      .filter((id) => !listed.has(id) && ALWAYS[id].group === group.id)
      .map(always);
    return { id: group.id, label: group.label, icon: group.icon, entries: [...entries, ...extra, ...own].filter((e) => e !== null) };
  }).filter((group) => group.entries.length > 0);
}
