import type { MenuGroup, RailGroup } from '@bba/core';
import { RAIL_GROUP_IDS } from '@bba/core';
import { MENU } from './menu';
import { ALWAYS, COMING_SOON, RAIL, buildRail, listedIds } from './rail';

const menu: MenuGroup[] = [
  {
    id: 'ledger',
    namespace: 'areas/ledger',
    entries: [
      { id: 'chart-of-accounts', label: 'a', icon: 'account_tree', route: '/a', permission: 'account.read' },
      { id: 'journal-register', label: 'b', icon: 'receipt_long', route: '/b', permission: 'journal.read' },
      { id: 'counter', label: 'c', icon: 'sell', route: '/c', permission: 'sale.create', alsoRequires: ['cash.operate'] },
      { id: 'cheque-book', label: 'd', icon: 'sell', route: '/d', permission: 'bank.read', group: 'treasury' },
      { id: 'quotes', label: 'e', icon: 'description', route: '/e', permission: 'quote.read' },
      {
        id: 'attendance',
        label: 'f',
        icon: 'event',
        route: '/f',
        permission: 'payroll.attendance',
        anyOf: ['payroll.validate'],
        group: 'payroll'
      }
    ]
  }
];

const ids = (groups: ReturnType<typeof buildRail>, group: string) => groups.find((g) => g.id === group)?.entries.map((e) => e.id) ?? [];
/** The entries of a group's submenu (V338's "Proceso de grabación de nóminas"), by id. */
const subIds = (groups: ReturnType<typeof buildRail>, group: string, submenu: string) => {
  const entry = groups.find((g) => g.id === group)?.entries.find((e) => e.id === submenu);
  return entry?.kind === 'submenu' ? entry.entries.map((e) => e.id) : [];
};
const label = (groups: ReturnType<typeof buildRail>, group: string, id: string) => {
  const entries = groups.find((g) => g.id === group)?.entries ?? [];
  const found = entries.flatMap<RailGroup['entries'][number]>((e) => (e.kind === 'submenu' ? e.entries : [e])).find((e) => e.id === id);
  return found && 'label' in found ? found.label : undefined;
};
const only =
  (...codes: string[]) =>
  (code: string) =>
    codes.includes(code);

describe('buildRail', () => {
  it('keeps only the built entries the user may open', () => {
    expect(ids(buildRail(menu, only('account.read'), true), 'finance')).toContain('chart-of-accounts');
    expect(ids(buildRail(menu, only('account.read'), true), 'finance')).not.toContain('journal-register');
  });

  it('shows an entry that needs several permissions only with all of them', () => {
    expect(ids(buildRail(menu, only('sale.create'), true), 'sales')).not.toContain('counter');
    expect(ids(buildRail(menu, only('sale.create', 'cash.operate'), true), 'sales')).toContain('counter');
  });

  it('shows an entry with anyOf to a holder of its permission or of any of the others', () => {
    expect(ids(buildRail(menu, only('payroll.attendance'), true), 'payroll')).toContain('attendance');
    expect(ids(buildRail(menu, only('payroll.validate'), true), 'payroll')).toContain('attendance');
    expect(ids(buildRail(menu, only('payroll.read'), true), 'payroll')).not.toContain('attendance');
  });

  it('shows "Por atender" and "Mi cuenta" to everyone and nothing else to a user with no permission (TC-AUTH-004-08)', () => {
    const rail = buildRail(menu, () => false, false);
    expect(rail.map((g) => g.id)).toEqual(['dashboards', 'settings']);
    expect(ids(rail, 'dashboards')).toEqual(['pending']);
    expect(ids(rail, 'settings')).toEqual(['my-account']);
  });

  it('puts "Por atender" first and "Inicio ejecutivo" second for a user with a permission (ADR-0024)', () => {
    expect(ids(buildRail(menu, only('account.read'), true), 'dashboards').slice(0, 2)).toEqual(['pending', 'executive-home']);
  });

  it('puts "Mi cuenta" last in Configuración, after the built screens (ADR-0024)', () => {
    const settings = ids(
      buildRail(MENU, () => true, true),
      'settings'
    );
    expect(settings[settings.length - 1]).toBe('my-account');
  });

  it('shows the screens not built as "Próximamente", greyed, only to a user who holds a permission', () => {
    const soon = buildRail(menu, only('account.read'), true).flatMap((g) => g.entries.filter((e) => e.kind === 'soon'));
    expect(soon.map((e) => e.id)).toContain('imports');
    expect(soon.every((e) => e.kind === 'soon' && !('route' in e))).toBe(true);
  });

  it('replaces a "Próximamente" with the real entry once an area declares its id, even when the user may not open it', () => {
    expect(
      buildRail(menu, only('quote.read'), true)
        .flatMap((g) => g.entries)
        .find((e) => e.id === 'quotes')?.kind
    ).toBe('link');
    expect(
      buildRail(menu, only('account.read'), true)
        .flatMap((g) => g.entries)
        .some((e) => e.id === 'quotes')
    ).toBe(false);
  });

  it('puts a built screen V231 has no slot for at the end of the group its entry names', () => {
    const treasury = ids(buildRail(menu, only('bank.read'), true), 'treasury');
    expect(treasury[treasury.length - 1]).toBe('cheque-book');
  });

  it('lists a book in both groups it belongs to, as V231 does, and a statement only in Reportería (UX-10)', () => {
    const rail = buildRail(MENU, () => true, true);
    const groupsOf = (id: string) => rail.filter((g) => g.entries.some((e) => e.id === id)).map((g) => g.id);
    for (const id of ['journal-book', 'general-ledger']) expect(groupsOf(id)).toEqual(['finance', 'reports']);
    for (const id of ['balance-sheet', 'income-statement', 'trial-balance', 'equity-changes', 'cash-flow-statement']) {
      expect(groupsOf(id)).toEqual(['reports']);
    }
  });

  it("carries each entry's keywords to the rail, and keeps the area's own label searchable under the rail's label (UX-3)", () => {
    const rail = buildRail(MENU, () => true, true);
    const entry = (id: string) => {
      for (const group of rail) {
        for (const item of group.entries) {
          const found = item.kind === 'submenu' ? item.entries.find((child) => child.id === id) : item.id === id ? item : undefined;
          if (found) return found;
        }
      }
      return undefined;
    };
    const orders = entry('purchase-orders');
    // Renamed to its page's title (UX-3): the area's own label stays searchable beside the keywords.
    expect(orders?.kind === 'link' ? orders.keywords : null).toEqual([
      'purchasing.menu.purchaseOrders',
      'web.menu.keywords.purchaseOrders'
    ]);
    // `payroll` shows V338's "Grabación de nóminas" in the rail: the area's label ("Planillas") remains a search term.
    const run = entry('payroll');
    expect(run?.kind === 'link' ? run.keywords : null).toEqual(['payroll.menu.runs', 'web.menu.keywords.payroll']);
  });

  it('puts the count of "Por atender" on its entry as a badge, and none when there is nothing waiting (UX-4)', () => {
    const entry = (rail: ReturnType<typeof buildRail>) => rail.flatMap((g) => g.entries).find((e) => e.id === 'pending');
    const withWork = entry(buildRail(MENU, () => true, true, { pending: 7 }));
    expect(withWork?.kind === 'link' ? withWork.badge : null).toBe(7);
    const none = entry(buildRail(MENU, () => true, true, { pending: 0 }));
    expect(none?.kind === 'link' ? none.badge : null).toBeUndefined();
    const unread = entry(buildRail(MENU, () => true, true));
    expect(unread?.kind === 'link' ? unread.badge : null).toBeUndefined();
  });

  it("names an entry by its page's title where the area's label differed (UX-3), keeping the old label as a keyword", () => {
    const rail = buildRail(MENU, () => true, true);
    expect(label(rail, 'purchases', 'purchase-orders')).toBe('web.menu.label.purchaseOrders');
    expect(label(rail, 'payables', 'payables')).toBe('web.menu.label.payables');
    expect(label(rail, 'receivables', 'receivables')).toBe('web.menu.label.receivables');
    expect(label(rail, 'reports', 'trial-balance')).toBe('web.menu.label.trialBalance');
    expect(label(rail, 'reports', 'result-by-business-line')).toBe('web.menu.label.resultByBusinessLine');
  });

  it('moves the entries of UX-16, UX-23 and UX-27 to their groups', () => {
    const rail = buildRail(MENU, () => true, true);
    const groupsOf = (id: string) => rail.filter((g) => g.entries.some((e) => e.id === id)).map((g) => g.id);
    expect(groupsOf('received-dtes')).toEqual(['integrations']);
    expect(groupsOf('dte-item-map')).toEqual(['integrations']);
    expect(groupsOf('segment-discounts')).toEqual(['pricing']);
    expect(groupsOf('cash-terminals')).toEqual(['settings']);
    expect(groupsOf('system-accounts')).toEqual(['settings']);
    expect(groupsOf('credit-debit-notes')).toEqual(['receivables']);
    expect(groupsOf('customer-notes')).toEqual(['receivables']);
  });
});

describe('the rail catalogue against the real menu', () => {
  const declared = MENU.flatMap((area) => area.entries);
  const listed = new Set(RAIL.flatMap(listedIds));

  it("has the 17 groups, V270's 16 in V270's order and V338's \"Atención al asociado\" after Nóminas, once each (ADR-0028)", () => {
    expect(RAIL.map((group) => group.id)).toEqual([...RAIL_GROUP_IDS]);
    expect([...RAIL_GROUP_IDS]).toEqual([
      'dashboards',
      'finance',
      'budgets',
      'payables',
      'purchases',
      'sales',
      'receivables',
      'treasury',
      'inventory',
      'pricing',
      'assets',
      'payroll',
      'associates',
      'integrations',
      'reports',
      'audit',
      'settings'
    ]);
    expect(RAIL_GROUP_IDS.indexOf('receivables')).toBe(RAIL_GROUP_IDS.indexOf('sales') + 1);
  });

  it('holds the customers, their balances, their approvals and the receipts in Cuentas por cobrar (ADR-0024 1g)', () => {
    const rail = buildRail(MENU, () => true, true);
    // V270's "Descuentos por planilla" is third (T-AR); slice 15c's `customer-notes` ("Notas de cargo y abono") closes the group.
    expect(ids(rail, 'receivables')).toEqual([
      'customers',
      'receivables',
      'payroll-deductions',
      'customer-approvals',
      'receipts',
      'customer-notes',
      'credit-debit-notes'
    ]);
    expect(ids(rail, 'sales')).not.toContain('customers');
    expect(ids(rail, 'payables')[0]).toBe('suppliers');
  });

  it('puts Presupuestos between Finanzas and Cuentas por pagar, under two headings, with the built entries at the first and last of V270 slots (ADR-0028)', () => {
    const rail = buildRail(MENU, () => true, true);
    expect(rail.map((group) => group.id).slice(1, 4)).toEqual(['finance', 'budgets', 'payables']);
    expect(ids(rail, 'budgets')).toEqual([
      'web.menu.heading.preparation',
      'budgets',
      'budget-simulation',
      'budget-approvals',
      'web.menu.heading.afterApproval',
      'budget-maintenance',
      'budget-revisions',
      'budget-control',
      'budget-reservations',
      'budget-execution'
    ]);
    expect(rail.find((group) => group.id === 'budgets')?.entries.filter((entry) => entry.kind === 'heading')).toHaveLength(2);
    // The two built screens declare their group (`budgets`), so they never fall into Reportería.
    expect(ids(rail, 'reports')).not.toContain('budgets');
    expect(ids(rail, 'reports')).not.toContain('budget-execution');
  });

  it('drops a heading with no visible entry before the next heading or the end of its group', () => {
    // A reader of budgets with no other code: "Preparación" keeps "Presupuestos" and "Aprobación" (T-BUD B2, `budget.read`),
    // "Después de la aprobación" keeps the maintenance, the control and the reservations (budget.read); the execution needs
    // report.read too, so it is the one left out; the simulation (T-BUD B4) needs `budget.prepare` or `budget_segment.prepare` and the revisions `budget_segment.prepare`.
    const reader = buildRail(MENU, only('budget.read'), true);
    expect(ids(reader, 'budgets')).toEqual([
      'web.menu.heading.preparation',
      'budgets',
      'budget-approvals',
      'web.menu.heading.afterApproval',
      'budget-maintenance',
      'budget-control',
      'budget-reservations'
    ]);
    // A manager who prepares segments reads the budget: the revisions join the reader's entries.
    const manager = buildRail(MENU, only('budget.read', 'budget_segment.prepare'), true);
    expect(ids(manager, 'budgets')).toContain('budget-revisions');
    // The same manager opens the simulation with `budget_segment.prepare` alone (T-BUD B4: `anyOf`), a preparer of versions with `budget.prepare`.
    expect(ids(manager, 'budgets')).toContain('budget-simulation');
    expect(ids(buildRail(MENU, only('budget.read', 'budget.prepare'), true), 'budgets')).toContain('budget-simulation');
    expect(ids(reader, 'budgets')).not.toContain('budget-simulation');
    // `budget.approve` alone opens nothing of Presupuestos: V270's entries (T-BUD B2) are for who reads the budget; an approver reads it.
    expect(buildRail(MENU, only('budget.approve'), true).some((group) => group.id === 'budgets')).toBe(false);
    // Nobody with none of the codes sees the group.
    expect(buildRail(MENU, only('product.read'), true).some((group) => group.id === 'budgets')).toBe(false);
    // A heading never stands first alone with nothing after it, in any group.
    for (const group of buildRail(MENU, () => true, true)) {
      expect(group.entries[group.entries.length - 1].kind).not.toBe('heading');
    }
  });

  it('shows each V270 slot with no screen as "Próximamente" only to who holds its codes, all of them (ADR-0028)', () => {
    const soon = (codes: string[], group: string, id: string) => {
      const entry = buildRail(MENU, only(...codes), true)
        .find((g) => g.id === group)
        ?.entries.find((e) => e.id === id);
      return entry?.kind === 'soon';
    };
    const slots: [string, string, string][] = [
      // Both tracks built their slots (budgets B2-B4, payroll P3/P4): none is left without a screen for this check.
    ];
    for (const [group, id, code] of slots) {
      expect(soon([code], group, id), `${id} with ${code}`).toBe(true);
      // Another code does not show it, and a user with no permission at all has no "Próximamente".
      expect(soon(['account.read'], group, id), `${id} with account.read`).toBe(false);
      expect(buildRail(MENU, () => false, false).some((g) => g.entries.some((e) => e.id === id))).toBe(false);
    }
    // Every slot names a code that exists in the rail's own catalogue: none is left without codes.
    for (const [, id] of slots) expect(COMING_SOON[id]?.permissions?.length, id).toBeGreaterThan(0);
  });

  it("orders Nóminas by V338's ten entries, then ours with no slot (ADR-0028 amendment 1)", () => {
    const rail = buildRail(MENU, () => true, true);
    expect(ids(rail, 'payroll')).toEqual([
      'payroll-process',
      'labour-files',
      'payroll-changes',
      'payroll-approvals',
      'payroll-reports',
      'payroll-entries',
      'salary-book',
      'payroll-settlements',
      'payroll-batches',
      'legal-rules',
      'payroll-held-cases',
      'employees',
      'attendance',
      'payroll-contributions'
    ]);
  });

  it('holds five entries in the "Proceso" submenu: the four of HR, then the run, under V338\'s labels', () => {
    const rail = buildRail(MENU, () => true, true);
    expect(subIds(rail, 'payroll', 'payroll-process')).toEqual([
      'payroll-hires',
      'payroll-terminations',
      'payroll-suspensions',
      'payroll-staff-control',
      'payroll'
    ]);
    expect(label(rail, 'payroll', 'payroll')).toBe('web.menu.label.payrollRun');
    // V338 HR-1 declared the first three and HR-2 "Control de personal" (the area's menu): none is "Próximamente" any more.
    const entries = rail.find((g) => g.id === 'payroll')?.entries.find((e) => e.kind === 'submenu');
    expect(entries?.kind === 'submenu' && entries.entries.filter((e) => e.kind === 'soon').map((e) => e.id)).toEqual([]);
  });

  it("shows V338's labels in Nóminas through the rail's overrides, and the area's own in Tesorería", () => {
    const rail = buildRail(MENU, () => true, true);
    expect(label(rail, 'payroll', 'payroll-reports')).toBe('web.menu.label.payrollReports');
    expect(label(rail, 'payroll', 'payroll-batches')).toBe('web.menu.label.payrollBatches');
    expect(label(rail, 'payroll', 'legal-rules')).toBe('web.menu.label.legalRules');
    // One id in two groups (the entry is the same, its label is not): Tesorería keeps "Lotes de nómina", the area's.
    expect(label(rail, 'treasury', 'payroll-batches')).not.toBe('web.menu.label.payrollBatches');
  });

  it("shows a soon entry of Nóminas by its code, the module's read code", () => {
    // A reader of the payroll sees the "Próximamente" slots greyed; a user with only another code sees none of them.
    const reader = buildRail(MENU, only('payroll.read'), true);
    expect(subIds(reader, 'payroll', 'payroll-process')).toContain('payroll-hires');
    expect(ids(reader, 'payroll')).toEqual(expect.arrayContaining(['payroll-changes', 'payroll-settlements']));
    const other = buildRail(MENU, only('account.read'), true);
    expect(ids(other, 'payroll')).not.toContain('payroll-changes');
    expect(ids(other, 'payroll')).not.toContain('payroll-process');
  });

  it('opens the payroll reports for the payment-control code alone, which `payroll.read` does not imply (UC-PRL-094)', () => {
    // The entry is the reports' (any reader opens it); a person with only Gerencia's code reaches the one report it opens.
    expect(ids(buildRail(MENU, only('payroll.payment_control'), true), 'payroll')).toContain('payroll-reports');
    expect(ids(buildRail(MENU, only('payroll.read'), true), 'payroll')).toContain('payroll-reports');
    expect(ids(buildRail(MENU, only('account.read'), true), 'payroll')).not.toContain('payroll-reports');
  });

  it("drops the submenu when none of its entries shows, and keeps the group's other entries", () => {
    // Treasury pays the batches (`payroll.pay`) and reads no payroll: no trigger, but "Lotes de pago" is still an entry of Nóminas.
    const treasurer = buildRail(MENU, only('payroll.pay'), true);
    expect(ids(treasurer, 'payroll')).not.toContain('payroll-process');
    expect(ids(treasurer, 'payroll')).toContain('payroll-batches');
    // Nobody with no permission at all has the group.
    expect(buildRail(MENU, () => false, false).some((g) => g.id === 'payroll')).toBe(false);
  });

  it('keeps a submenu one level deep: no entry of a submenu is a submenu', () => {
    const rail = buildRail(MENU, () => true, true);
    const nested = rail.flatMap((g) => g.entries).flatMap((e) => (e.kind === 'submenu' ? e.entries : []));
    expect(nested.some((e) => (e.kind as string) === 'submenu')).toBe(false);
  });

  it('shows the 17th group "Atención al asociado" only with entries that name it, after Nóminas', () => {
    // Without the association's own entries (a user who holds none of its codes) the group is not shown.
    expect(buildRail(MENU, only('journal.read'), true).some((g) => g.id === 'associates')).toBe(false);
    expect(
      ids(
        buildRail(MENU, () => true, true),
        'associates'
      )
    ).toEqual([
      'asoc-members',
      'asoc-rates',
      'asoc-matrix',
      'asoc-savings',
      'asoc-movements',
      'asoc-simulator',
      'asoc-loans',
      'asoc-approvals',
      'asoc-lots',
      'asoc-exceptions',
      'asoc-statement',
      'asoc-board',
      'asoc-ledger',
      'asoc-mobile'
    ]);
    // T-ASOC S4: Treasury's "Desembolso de préstamos" names its group in its own entry, so it closes Tesorería (V338 lists it second).
    expect(
      ids(
        buildRail(MENU, () => true, true),
        'treasury'
      )
    ).toContain('asoc-disbursements');
    const withAssociate: MenuGroup[] = [
      {
        id: 'a',
        namespace: 'a',
        entries: [{ id: 'members', label: 'm', icon: 'diversity_3', route: '/m', permission: 'member.read', group: 'associates' }]
      }
    ];
    const rail = buildRail(withAssociate, only('member.read'), true);
    expect(rail.map((g) => g.id)).toContain('associates');
    expect(ids(rail, 'associates')).toEqual(['members']);
    const order = buildRail(MENU, () => true, true).map((g) => g.id);
    expect(order.indexOf('associates')).toBe(order.indexOf('payroll') + 1);
  });

  it('puts "Lotes de nómina" second in Tesorería and leaves the batch billing last in Ventas', () => {
    const rail = buildRail(MENU, () => true, true);
    expect(ids(rail, 'treasury').slice(0, 2)).toEqual(['bank-accounts', 'payroll-batches']);
    expect(ids(rail, 'sales')[ids(rail, 'sales').length - 1]).toBe('batch-billing');
  });

  it('shows the pricing group only to a user who sees costs, each entry with its own codes (ADR-0024 1h)', () => {
    // A reader of products without their cost sees none of the cost screens, greyed entries included; since UX-27 the group still
    // holds "Descuentos por segmento", which `product.read` opens (moved here from Cuentas por cobrar).
    expect(ids(buildRail(MENU, only('product.read'), true), 'pricing')).toEqual(['segment-discounts']);
    expect(ids(buildRail(MENU, only('product.read', 'stock_cost.read'), true), 'pricing')).toEqual([
      'price-integration',
      'price-history',
      'price-lists',
      'segment-discounts'
    ]);
    // T-PRICE: "Modificar precios" needs `sale_price.update` too, and "Rentabilidad ABC" (`price-margins`) `report.read`.
    expect(ids(buildRail(MENU, only('product.read', 'stock_cost.read', 'sale_price.update'), true), 'pricing')).toEqual([
      'price-batch',
      'price-integration',
      'price-history',
      'price-lists',
      'segment-discounts'
    ]);
    expect(ids(buildRail(MENU, only('product.read', 'stock_cost.read', 'report.read'), true), 'pricing')).toEqual([
      'price-integration',
      'price-history',
      'price-lists',
      'price-margins',
      'segment-discounts'
    ]);
  });

  it('places every screen an area declares: listed by id, or naming its group', () => {
    const lost = declared.filter((entry) => !listed.has(entry.id) && !entry.group).map((entry) => entry.id);
    expect(lost).toEqual([]);
  });

  it('shows every screen an area declares to a user who may open them all', () => {
    const shown = new Set(
      buildRail(MENU, () => true, true).flatMap((group) =>
        group.entries
          .flatMap<RailGroup['entries'][number]>((entry) => (entry.kind === 'submenu' ? entry.entries : [entry]))
          .map((entry) => entry.id)
      )
    );
    expect(declared.filter((entry) => !shown.has(entry.id)).map((entry) => entry.id)).toEqual([]);
  });

  it('gives every listed id a screen: declared, "Próximamente" or one every user has', () => {
    const known = new Set([...declared.map((entry) => entry.id), ...Object.keys(COMING_SOON), ...Object.keys(ALWAYS)]);
    expect([...listed].filter((id) => !known.has(id))).toEqual([]);
  });

  it('lists every "Próximamente" in the catalogue, or it could never show', () => {
    expect(Object.keys(COMING_SOON).filter((id) => !listed.has(id))).toEqual([]);
  });

  it('declares each screen once: an id is never two entries of the areas', () => {
    const seen = declared.map((entry) => entry.id);
    expect(seen.filter((id, index) => seen.indexOf(id) !== index)).toEqual([]);
  });
});
