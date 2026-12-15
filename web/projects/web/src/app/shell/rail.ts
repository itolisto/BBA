import type { MenuEntry, MenuGroup, RailGroup, RailGroupId, RailHeading, RailLink, RailSoon } from '@bba/core';

/**
 * The rail the side navigation shows (ADR-0028, amending ADR-0024 1g): V270's 16 groups, in V270's order, each with the ids of its
 * entries. The groups other than the new slots keep their entries and order of ADR-0024 1g; the new slots (Presupuestos, Nóminas, one
 * in Cuentas por cobrar and one in Tesorería) follow `MENU22` L14405, the base menu before the later patches (`docs/prototype-map.md`).
 * Some groups hold headings ("Preparación" and "Después de la aprobación" in Presupuestos). An id is a built screen when an area declares it in
 * its `<area>.menu.ts`, and a greyed-out "Próximamente" entry when it only appears in `COMING_SOON`. A screen that ships declares an
 * entry with the id the catalogue already lists, so it replaces the "Próximamente" with no edit here (the ids are the contract of
 * `docs/decisions/lists/v270/T-UI.md`); an id listed in two groups (the books, in Finanzas and in Reportería, as in V231) shows twice.
 * Our screens V270 has no entry for follow its slots (ADR-0024 1g c: each moves into its module's page as that module is reworked); a
 * built screen the catalogue does not list names its group in its own entry (`MenuEntry.group`) and goes after them, under the last
 * heading of its group. `rail.spec.ts` checks the whole against the real menu, so an entry can never be dropped without a failing
 * test.
 *
 * Not listed on purpose (not ported, `docs/prototype-map.md`): Centro de reportería, Organización y centros (the tab "Estructura" of
 * Dimensiones). The landing, V231's splash, is no entry: the rail's brand card opens it (ADR-0024).
 */
interface RailGroupDefinition {
  readonly id: RailGroupId;
  /** Translation key of the group's heading (the `web` namespace). */
  readonly label: string;
  /** Material Symbols name of the group's tile. */
  readonly icon: string;
  /** Entry ids in order, and headings (a translation key) between them. */
  readonly entries: readonly (string | { readonly heading: string })[];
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
 * tiles each by its own code, so only a user who holds some permission gets the entry), "Tipo de cambio · Banguat" (UC-INT-009, slice
 * 16a: any session reads the rates; recording one needs `exchange_rate.create`, checked on the page) and "Mi cuenta", the last of
 * Configuración (1c).
 */
export const ALWAYS: Readonly<Record<string, AlwaysEntry>> = {
  pending: { link: { kind: 'link', id: 'pending', label: 'web.menu.pending', icon: 'inbox', route: '/por-atender' }, group: 'dashboards' },
  'executive-home': {
    link: { kind: 'link', id: 'executive-home', label: 'web.menu.executiveHome', icon: 'home', route: '/tableros/inicio-ejecutivo' },
    group: 'dashboards',
    withPermission: true
  },
  'fx-rates': {
    link: { kind: 'link', id: 'fx-rates', label: 'web.menu.fxRates', icon: 'payments', route: '/contabilidad/tipos-de-cambio' },
    group: 'finance',
    withPermission: true
  },
  'integrations-centre': {
    link: { kind: 'link', id: 'integrations-centre', label: 'web.menu.integrationsCentre', icon: 'link', route: '/integraciones/centro' },
    group: 'integrations',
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
    // "Por atender" is ours (ADR-0024 1a), first for every user.
    entries: ['pending', 'executive-home', 'control-panel', 'board', 'management', 'business-line-profitability']
  },
  {
    id: 'finance',
    label: 'web.menu.group.finance',
    icon: 'bar_chart',
    entries: [
      'received-dtes',
      // Slice 17-rest (UC-INT-013): the supplier's item equivalences, beside the DTEs they prefill.
      'dte-item-map',
      // Slice 14f stage 4 (UC-REP-026): the IVA withheld from the company, the 14f list's "Contabilidad > Impuestos".
      'vat-withheld',
      'fx-rates',
      'new-entry',
      'journal-book',
      'general-ledger',
      'balance-sheet',
      'income-statement',
      'trial-balance',
      'equity-changes',
      'chart-of-accounts',
      'dimensions',
      'periods',
      // Ours, with no V231 entry.
      'journal-register',
      'year-close'
    ]
  },
  {
    id: 'budgets',
    label: 'web.menu.group.budgets',
    icon: 'savings',
    // V270's Presupuestos (ADR-0028): the built budgets and their execution take V270's first and last slots; the other six are
    // "Próximamente" (T-BUD declares them with these ids).
    entries: [
      { heading: 'web.menu.heading.preparation' },
      'budgets',
      'budget-simulation',
      'budget-approvals',
      { heading: 'web.menu.heading.afterApproval' },
      'budget-maintenance',
      'budget-revisions',
      'budget-control',
      'budget-reservations',
      'budget-execution'
    ]
  },
  {
    id: 'payables',
    label: 'web.menu.group.payables',
    icon: 'request_quote',
    // 14a: "Retenciones ISR" (V231's slot, built) and "Pagos a SAT" (ours, beside "Pagos a proveedores").
    // Slices 14c-14d, all ours with no V231 slot, in four runs: the supplier's own documents (advances, the regularisation notes and
    // the credit notes), then the employees' (their advances, the reports that settle them, the payments to them, and the petty-cash
    // vouchers the custodians record).
    entries: [
      'suppliers',
      'payables',
      'supplier-approvals',
      'isr-withholdings',
      'supplier-payments',
      'sat-payments',
      'advances',
      'supplier-regularisations',
      'supplier-credit-notes',
      'employee-advances',
      'expense-reports',
      'employee-payments',
      'petty-cash-vouchers'
    ]
  },
  {
    id: 'purchases',
    label: 'web.menu.group.purchases',
    icon: 'shopping_cart',
    // Slice 17-rest's two purchase reports close the group, after the documents.
    entries: ['purchase-orders', 'imports', 'purchase-history', 'supplier-invoices', 'replenishment', 'purchases-by-supplier']
  },
  {
    id: 'sales',
    label: 'web.menu.group.sales',
    icon: 'receipt_long',
    // Ours, after the till: 15b's terminals and shortages, 12d's price changes and 21a's batch billing. 20f's payroll instalments
    // name this group in their own entry and follow them (T-AR's A3 removes them).
    entries: [
      'sale-invoices',
      'counter',
      'quotes',
      'credit-debit-notes',
      'cash-desk',
      'cash-sessions',
      'cash-terminals',
      'cash-shortages',
      'price-changes',
      'batch-billing'
    ]
  },
  {
    id: 'receivables',
    label: 'web.menu.group.receivables',
    icon: 'paid',
    // V270's "Descuentos por planilla" is third (T-AR); slice 15c's `customer-notes` ("Notas de cargo y abono", UC-SAL-027..033)
    // has no V270 slot: it follows the receipts it corrects.
    entries: ['customers', 'receivables', 'payroll-deductions', 'customer-approvals', 'segment-discounts', 'receipts', 'customer-notes']
  },
  {
    id: 'treasury',
    label: 'web.menu.group.treasury',
    icon: 'account_balance',
    // V270's "Lotes de nómina" is second (T-PRL); ours, closing the group: 18e's rubros, 14g's tray and 14c-3's petty-cash funds.
    entries: [
      'bank-accounts',
      'payroll-batches',
      'bank-reconciliation',
      'deposits-in-transit',
      'cash-flow',
      'bank-movements',
      'card-settlements',
      'cash-flow-rubros',
      'treasury-tray',
      'petty-cash-funds'
    ]
  },
  {
    id: 'inventory',
    label: 'web.menu.group.inventory',
    icon: 'inventory_2',
    entries: ['products', 'stock', 'stock-adjustments', 'inventory-book', 'transfers', 'catalogue', 'opening-loads']
  },
  {
    id: 'pricing',
    label: 'web.menu.group.pricing',
    icon: 'sell',
    // Every entry is built: "Rentabilidad ABC" (N-3) under `price-margins` and "Integración de precios" (the break-even sheet) under
    // `price-integration` since T-PRICE stage 3, 12d's margins a tab of its screen; "Lista de venta" is V231's name (gap G-54).
    entries: ['price-batch', 'price-integration', 'price-history', 'price-lists', 'price-margins']
  },
  {
    id: 'assets',
    label: 'web.menu.group.assets',
    icon: 'domain',
    entries: ['fixed-assets', 'assets-by-location', 'assets-book', 'depreciation', 'asset-movements']
  },
  {
    id: 'payroll',
    label: 'web.menu.group.payroll',
    icon: 'badge',
    // V270's six slots (ADR-0028), then ours with no slot: the people and the rules they follow (20a-20c) and the contributions (20g).
    entries: [
      'labour-files',
      'payroll',
      'payroll-approvals',
      'payroll-reports',
      'payroll-entries',
      'salary-book',
      'employees',
      'legal-rules',
      'attendance',
      'payroll-contributions'
    ]
  },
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

/** A V231 screen not built: its label, its icon, and the codes a user must hold to see it greyed (all of them), when it has any. */
interface SoonEntry {
  readonly label: string;
  readonly icon: string;
  readonly permissions?: readonly string[];
}

/**
 * Screens not built: shown greyed out with "Próximamente" until an area declares an entry with the same id. An entry names the codes
 * its audience must hold, all of them (ADR-0024 1h, ADR-0028), or its group would show to anyone with any permission. V270's slots
 * carry the codes that exist today, a floor: the real screen brings its own code when its track builds it (T-BUD, T-PRL, T-AR).
 * "Tipo de cambio · Banguat" (`fx-rates`, in `ALWAYS`) is built since slice 16a.
 */
export const COMING_SOON: Readonly<Record<string, SoonEntry>> = {
  imports: { label: 'web.menu.soon.imports', icon: 'local_shipping' },
  'purchase-history': { label: 'web.menu.soon.purchaseHistory', icon: 'history' },
  'credit-debit-notes': { label: 'web.menu.soon.creditDebitNotes', icon: 'swap_horiz' },
  'budget-simulation': { label: 'web.menu.soon.budgetSimulation', icon: 'trending_up', permissions: ['budget.prepare'] },
  'budget-approvals': { label: 'web.menu.soon.budgetApprovals', icon: 'task_alt', permissions: ['budget.approve'] },
  'budget-maintenance': { label: 'web.menu.soon.budgetMaintenance', icon: 'edit', permissions: ['budget.prepare'] },
  'budget-revisions': { label: 'web.menu.soon.budgetRevisions', icon: 'swap_horiz', permissions: ['budget.prepare'] },
  'budget-control': { label: 'web.menu.soon.budgetControl', icon: 'fact_check', permissions: ['budget.read'] },
  'budget-reservations': { label: 'web.menu.soon.budgetReservations', icon: 'lock', permissions: ['budget.read'] },
  'payroll-deductions': { label: 'web.menu.soon.payrollDeductions', icon: 'payments', permissions: ['customer.read'] },
  'payroll-batches': { label: 'web.menu.soon.payrollBatches', icon: 'list_alt', permissions: ['payroll.pay'] },
  'payroll-approvals': { label: 'web.menu.soon.payrollApprovals', icon: 'how_to_reg', permissions: ['payroll.read'] },
  'payroll-entries': { label: 'web.menu.soon.payrollEntries', icon: 'library_books', permissions: ['payroll.read'] },
  'salary-book': { label: 'web.menu.soon.salaryBook', icon: 'menu_book', permissions: ['payroll.read'] }
};

/**
 * The rail for one user (UC-AUTH-004 step 5): a built entry needs its permission or one of `anyOf`, and every one of `alsoRequires`; a "Próximamente"
 * entry shows only when `showSoon` (the user holds at least one permission, so a user with none still sees an empty menu) and the
 * user holds every code it names; a "Próximamente" is never shown for an id an area declares, even one the user may not open; a heading
 * with no visible entry before the next heading, or the group's end, is dropped; a group with nothing left is not shown.
 */
export function buildRail(menu: readonly MenuGroup[], can: (permission: string) => boolean, showSoon: boolean): RailGroup[] {
  const declared = menu.flatMap((area) => area.entries);
  const opens = (entry: MenuEntry) => [entry.permission, ...(entry.anyOf ?? [])].some(can) && (entry.alsoRequires ?? []).every(can);
  const openable = new Map(declared.filter(opens).map((e) => [e.id, e]));
  const declaredIds = new Set(declared.map((entry) => entry.id));
  const listed = new Set(RAIL.flatMap((group) => group.entries.filter((item): item is string => typeof item === 'string')));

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
    if (!showSoon || !entry || declaredIds.has(id) || !(entry.permissions ?? []).every(can)) return null;
    return { kind: 'soon', id, label: entry.label, icon: entry.icon };
  };

  return RAIL.map((group) => {
    const entries = group.entries.map((item): RailLink | RailSoon | RailHeading | null =>
      typeof item === 'string' ? (link(item) ?? soon(item)) : { kind: 'heading', id: item.heading, label: item.heading }
    );
    // A built screen the catalogue does not list goes to the end of the group it names.
    const extra = [...openable.values()].filter((entry) => !listed.has(entry.id) && entry.group === group.id).map((e) => link(e.id));
    // An entry every user has that the catalogue does not list ("Mi cuenta") goes after them.
    const own = Object.keys(ALWAYS)
      .filter((id) => !listed.has(id) && ALWAYS[id].group === group.id)
      .map(always);
    const all = [...entries, ...extra, ...own].filter((e) => e !== null);
    // A heading followed by another heading, or by nothing, has no entry to head: it is dropped.
    const shown = all.filter((entry, at) => entry.kind !== 'heading' || (all[at + 1] !== undefined && all[at + 1].kind !== 'heading'));
    return { id: group.id, label: group.label, icon: group.icon, entries: shown };
  }).filter((group) => group.entries.length > 0);
}
