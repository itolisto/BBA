import type { MenuEntry, MenuGroup, RailGroup, RailGroupId, RailHeading, RailLink, RailSoon, RailSubmenu } from '@bba/core';

/**
 * The rail the side navigation shows (ADR-0028, amending ADR-0024 1g): V270's 16 groups, in V270's order, and V338's 17th, "Atención
 * al asociado" (`associates`, empty here: the entries of the association's areas name it in their own `MenuEntry.group`), each with the ids of its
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
  /**
   * Entry ids in order, headings (a translation key) between them, a built entry shown under the rail's own label (`{ id, label }`,
   * where V338 names it differently from its area) and a submenu whose entries open in a second panel (ADR-0028 amendment 1).
   */
  readonly entries: readonly (string | { readonly heading: string } | LabelledEntry | SubmenuDefinition)[];
}

/**
 * An entry shown under a label of the rail's own (the `web` namespace), not its area's: V338's names (V338:Q6) and, since UX-3
 * (2026-12-21), the page's own title where the area's label differed from it. The area's label stays a search keyword (`link`).
 */
interface LabelledEntry {
  readonly id: string;
  readonly label: string;
}

/** One level only: its entries are ids or `LabelledEntry`, never another submenu. */
interface SubmenuDefinition {
  readonly submenu: string;
  readonly label: string;
  readonly icon: string;
  readonly title: string;
  readonly back: string;
  readonly entries: readonly (string | LabelledEntry)[];
}

const isHeading = (item: RailGroupDefinition['entries'][number]): item is { readonly heading: string } =>
  typeof item === 'object' && 'heading' in item;
const isSubmenu = (item: RailGroupDefinition['entries'][number]): item is SubmenuDefinition =>
  typeof item === 'object' && 'submenu' in item;
const entryId = (item: string | LabelledEntry) => (typeof item === 'string' ? item : item.id);

/** Every entry id a catalogue group lists, the submenus' entries and the labelled ones included. */
export function listedIds(group: RailGroupDefinition): string[] {
  return group.entries.flatMap((item) => {
    if (isHeading(item)) return [];
    if (isSubmenu(item)) return item.entries.map(entryId);
    return [entryId(item)];
  });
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
  pending: {
    link: {
      kind: 'link',
      id: 'pending',
      label: 'web.menu.pending',
      icon: 'inbox',
      route: '/por-atender',
      keywords: ['web.menu.keywords.pending']
    },
    group: 'dashboards'
  },
  'executive-home': {
    link: { kind: 'link', id: 'executive-home', label: 'web.menu.executiveHome', icon: 'home', route: '/tableros/inicio-ejecutivo' },
    group: 'dashboards',
    withPermission: true
  },
  'fx-rates': {
    link: {
      kind: 'link',
      id: 'fx-rates',
      label: 'web.menu.fxRates',
      icon: 'payments',
      route: '/contabilidad/tipos-de-cambio',
      keywords: ['web.menu.keywords.fxRates']
    },
    group: 'finance',
    withPermission: true
  },
  'integrations-centre': {
    link: {
      kind: 'link',
      id: 'integrations-centre',
      label: 'web.menu.integrationsCentre',
      icon: 'link',
      route: '/integraciones/centro',
      keywords: ['web.menu.keywords.integrationsCentre']
    },
    group: 'integrations',
    withPermission: true
  },
  'my-account': {
    link: {
      kind: 'link',
      id: 'my-account',
      label: 'web.menu.myAccount',
      icon: 'key',
      route: '/mi-cuenta',
      keywords: ['web.menu.keywords.myAccount']
    },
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
    // UX-10: the financial statements live in Reportería; Finanzas keeps the operational screens (the two books stay in both, as in
    // V231). UX-27: the received-DTE inbox and the equivalences moved to Compras.
    entries: [
      // Slice 14f stage 4 (UC-REP-026): the IVA withheld from the company, the 14f list's "Contabilidad > Impuestos".
      'vat-withheld',
      'fx-rates',
      { id: 'new-entry', label: 'web.menu.label.newEntry' },
      'journal-book',
      { id: 'general-ledger', label: 'web.menu.label.generalLedger' },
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
      { id: 'suppliers', label: 'web.menu.label.suppliers' },
      { id: 'payables', label: 'web.menu.label.payables' },
      { id: 'supplier-approvals', label: 'web.menu.label.supplierApprovals' },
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
    entries: [
      { id: 'purchase-orders', label: 'web.menu.label.purchaseOrders' },
      'imports',
      'purchase-history',
      'supplier-invoices',
      'replenishment',
      'purchases-by-supplier'
    ]
  },
  {
    id: 'sales',
    label: 'web.menu.group.sales',
    icon: 'receipt_long',
    // Ours, after the till: 15b's shortages, 12d's price changes and 21a's batch billing. UX-23: the register catalogue "Cajas" moved to
    // Configuración and UX-25: the fiscal notes to Cuentas por cobrar, beside the internal ones.
    entries: [
      { id: 'sale-invoices', label: 'web.menu.label.saleInvoices' },
      { id: 'counter', label: 'web.menu.label.counter' },
      'quotes',
      'cash-desk',
      'cash-sessions',
      'cash-shortages',
      'price-changes',
      // T-REF 5b: V344's "Reembolsos a clientes".
      'customer-refunds',
      'batch-billing'
    ]
  },
  {
    id: 'receivables',
    label: 'web.menu.group.receivables',
    icon: 'paid',
    // V270's "Descuentos por planilla" is third (T-AR); slice 15c's `customer-notes` ("Notas de cargo y abono", UC-SAL-027..033)
    // has no V270 slot: it follows the receipts it corrects. UX-25: the fiscal "Notas de crédito y débito" (slice 15d) sit beside it,
    // each lead pointing to the other; UX-27: "Descuentos por segmento" moved to Fijación de precios.
    entries: [
      { id: 'customers', label: 'web.menu.label.customers' },
      { id: 'receivables', label: 'web.menu.label.receivables' },
      'payroll-deductions',
      { id: 'customer-approvals', label: 'web.menu.label.customerApprovals' },
      'receipts',
      'customer-notes',
      'credit-debit-notes'
    ]
  },
  {
    id: 'treasury',
    label: 'web.menu.group.treasury',
    icon: 'account_balance',
    // V270's "Lotes de nómina" is second (T-PRL); ours, closing the group: 18e's rubros, 14g's tray and 14c-3's petty-cash funds.
    entries: [
      { id: 'bank-accounts', label: 'web.menu.label.bankAccounts' },
      'payroll-batches',
      { id: 'bank-reconciliation', label: 'web.menu.label.bankReconciliation' },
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
    entries: [
      'products',
      'stock',
      'stock-adjustments',
      'inventory-book',
      { id: 'transfers', label: 'web.menu.label.transfers' },
      'catalogue',
      { id: 'opening-loads', label: 'web.menu.label.openingLoads' }
    ]
  },
  {
    id: 'pricing',
    label: 'web.menu.group.pricing',
    icon: 'sell',
    // Every entry is built and is named like the tab it opens (INVENTORY-10, UX-3): "Modificar precios", "Cédula de fijación" (the
    // break-even sheet, `price-integration`, once "Integración de precios"), "Historial de precios" (`price-history`, once "Bitácora de
    // precios"), "Lista de venta" (V231's name, gap G-54) and "Rentabilidad ABC" (N-3, `price-margins`); 12d's margins are a tab of
    // that screen. The area's old labels stay search keywords (`link` below).
    // UX-27: "Descuentos por segmento" (T-PRICE stage 5) closes the group, from Cuentas por cobrar.
    entries: [
      'price-batch',
      { id: 'price-integration', label: 'web.menu.label.priceIntegration' },
      { id: 'price-history', label: 'web.menu.label.priceHistory' },
      'price-lists',
      'price-margins',
      'segment-discounts'
    ]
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
    // V338's ten entries in V338's order (ADR-0028 amendment 1, MENU22 ASTRA338 L14549-14553), under V338's labels; the first is a
    // submenu. Then ours with no V338 slot: the people and the contributions (20a-20c, 20g). `payroll-batches` is also second in Tesorería.
    entries: [
      {
        submenu: 'payroll-process',
        label: 'web.menu.payrollProcess',
        icon: 'work_history',
        title: 'web.menu.payrollProcessTitle',
        back: 'web.menu.payrollProcessBack',
        // "Control de personal" is ours (HR-2's gate, reconciled 2026-12-19): reachable before "Grabación de nóminas", which it unlocks.
        entries: [
          'payroll-hires',
          'payroll-terminations',
          'payroll-suspensions',
          'payroll-staff-control',
          { id: 'payroll', label: 'web.menu.label.payrollRun' }
        ]
      },
      { id: 'labour-files', label: 'web.menu.label.labourFiles' },
      'payroll-changes',
      'payroll-approvals',
      { id: 'payroll-reports', label: 'web.menu.label.payrollReports' },
      { id: 'payroll-entries', label: 'web.menu.label.payrollEntries' },
      'salary-book',
      'payroll-settlements',
      { id: 'payroll-batches', label: 'web.menu.label.payrollBatches' },
      { id: 'legal-rules', label: 'web.menu.label.legalRules' },
      // Ours, with no V338 slot. UX-38: the held cases keep their own entry; their count is a line of "Por atender" (UC-REP-004).
      'payroll-held-cases',
      'employees',
      'attendance',
      'payroll-contributions'
    ]
  },
  // V338's 17th group, for the association (V338:Q1, ADR-0030): no entry named here, the association's areas declare theirs with
  // `group: 'associates'`; with none the group is not shown, so a company without those codes never sees it.
  { id: 'associates', label: 'web.menu.group.associates', icon: 'diversity_3', entries: [] },
  {
    id: 'integrations',
    label: 'web.menu.group.integrations',
    icon: 'link',
    // UX-27 (provisional): the received-DTE inbox and, slice 17-rest (UC-INT-013), the supplier's item equivalences beside the DTEs
    // they prefill, moved here from Finanzas.
    entries: [
      'integrations-centre',
      { id: 'received-dtes', label: 'web.menu.label.receivedDtes' },
      'dte-item-map',
      { id: 'fel-queue', label: 'web.menu.label.felQueue' }
    ]
  },
  {
    id: 'reports',
    label: 'web.menu.group.reports',
    icon: 'description',
    entries: [
      'journal-book',
      { id: 'general-ledger', label: 'web.menu.label.generalLedger' },
      'purchase-book',
      'sales-book',
      // UX-10: every financial statement, with the changes in equity (from Finanzas) and the cash flow statement.
      'balance-sheet',
      'income-statement',
      { id: 'trial-balance', label: 'web.menu.label.trialBalance' },
      { id: 'equity-changes', label: 'web.menu.label.equityChanges' },
      { id: 'cash-flow-statement', label: 'web.menu.label.cashFlowStatement' },
      'result-by-region',
      { id: 'result-by-business-line', label: 'web.menu.label.resultByBusinessLine' }
    ]
  },
  { id: 'audit', label: 'web.menu.group.audit', icon: 'verified', entries: ['control-centre', 'audit-log'] },
  {
    id: 'settings',
    label: 'web.menu.group.settings',
    icon: 'settings',
    // UX-23: the register catalogue "Cajas" and UX-16: "Cuentas del sistema" join the configuration screens ("Empresa" and "Mi cuenta"
    // follow, as built screens that name this group).
    entries: ['users', 'approval-plans', 'settings-backups', 'number-series', 'cash-terminals', 'system-accounts']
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
  'salary-book': { label: 'web.menu.soon.salaryBook', icon: 'menu_book', permissions: ['payroll.read'] },
  // V338's Nóminas slots T-PRL-HR builds (HR-1, HR-2, HR-3, HR-5): the floor is the module's read code, the real screen brings its own.
  'payroll-hires': { label: 'web.menu.soon.payrollHires', icon: 'person_add', permissions: ['payroll.read'] },
  'payroll-terminations': { label: 'web.menu.soon.payrollTerminations', icon: 'person_off', permissions: ['payroll.read'] },
  'payroll-suspensions': { label: 'web.menu.soon.payrollSuspensions', icon: 'block', permissions: ['payroll.read'] },
  'payroll-changes': { label: 'web.menu.soon.payrollChanges', icon: 'swap_horiz', permissions: ['payroll.read'] },
  'payroll-settlements': { label: 'web.menu.soon.payrollSettlements', icon: 'request_quote', permissions: ['payroll.read'] }
};

/**
 * The rail for one user (UC-AUTH-004 step 5): a built entry needs its permission or one of `anyOf`, and every one of `alsoRequires`; a "Próximamente"
 * entry shows only when `showSoon` (the user holds at least one permission, so a user with none still sees an empty menu) and the
 * user holds every code it names; a "Próximamente" is never shown for an id an area declares, even one the user may not open; a heading
 * with no visible entry before the next heading, or the group's end, is dropped; a group with nothing left is not shown.
 */
export function buildRail(
  menu: readonly MenuGroup[],
  can: (permission: string) => boolean,
  showSoon: boolean,
  /** A count to show beside an entry, by id (UX-4: "Por atender"); an entry with none, or 0, shows no badge. */
  badges: Readonly<Record<string, number>> = {}
): RailGroup[] {
  const declared = menu.flatMap((area) => area.entries);
  const opens = (entry: MenuEntry) => [entry.permission, ...(entry.anyOf ?? [])].some(can) && (entry.alsoRequires ?? []).every(can);
  const openable = new Map(declared.filter(opens).map((e) => [e.id, e]));
  const declaredIds = new Set(declared.map((entry) => entry.id));
  const listed = new Set(RAIL.flatMap(listedIds));

  const always = (id: string): RailLink | null => {
    const entry = ALWAYS[id];
    if (!entry || (entry.withPermission && !showSoon)) return null;
    return badges[id] ? { ...entry.link, badge: badges[id] } : entry.link;
  };
  const link = (item: string | LabelledEntry): RailLink | null => {
    const id = entryId(item);
    const entry = openable.get(id);
    const built = ALWAYS[id]
      ? always(id)
      : entry
        ? {
            kind: 'link' as const,
            id,
            label: entry.label,
            icon: entry.icon,
            route: entry.route,
            query: entry.query,
            alsoRoutes: entry.alsoRoutes,
            keywords: entry.keywords ? [entry.keywords] : undefined
          }
        : null;
    // The rail's own label replaces the area's (V338's names), never the area's `es.json`: T-UI edits no file the payroll tracks edit.
    // The area's label stays searchable (UX-3): a person who knows the entry by it still finds it.
    return built && typeof item !== 'string' ? { ...built, label: item.label, keywords: [built.label, ...(built.keywords ?? [])] } : built;
  };
  const soon = (item: string | LabelledEntry): RailSoon | null => {
    const id = entryId(item);
    const entry = COMING_SOON[id];
    if (!showSoon || !entry || declaredIds.has(id) || !(entry.permissions ?? []).every(can)) return null;
    return { kind: 'soon', id, label: typeof item === 'string' ? entry.label : item.label, icon: entry.icon };
  };
  const submenu = (item: SubmenuDefinition): RailSubmenu | null => {
    const entries = item.entries.map((child) => link(child) ?? soon(child)).filter((entry) => entry !== null);
    // V338 shows the trigger only to who may open one of its entries: none visible, no trigger.
    return entries.length > 0
      ? { kind: 'submenu', id: item.submenu, label: item.label, icon: item.icon, title: item.title, back: item.back, entries }
      : null;
  };

  return RAIL.map((group) => {
    const entries = group.entries.map((item): RailLink | RailSoon | RailHeading | RailSubmenu | null => {
      if (isHeading(item)) return { kind: 'heading', id: item.heading, label: item.heading };
      if (isSubmenu(item)) return submenu(item);
      return link(item) ?? soon(item);
    });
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
