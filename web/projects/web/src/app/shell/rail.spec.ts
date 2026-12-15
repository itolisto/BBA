import type { MenuGroup } from '@bba/core';
import { RAIL_GROUP_IDS } from '@bba/core';
import { MENU } from './menu';
import { ALWAYS, COMING_SOON, RAIL, buildRail } from './rail';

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

  it('lists a book in both groups it belongs to, as V231 does', () => {
    const rail = buildRail(MENU, () => true, true);
    for (const id of ['journal-book', 'general-ledger', 'balance-sheet', 'income-statement', 'trial-balance']) {
      expect(rail.filter((g) => g.entries.some((e) => e.id === id)).map((g) => g.id)).toEqual(['finance', 'reports']);
    }
  });
});

describe('the rail catalogue against the real menu', () => {
  const declared = MENU.flatMap((area) => area.entries);
  const listed = new Set(RAIL.flatMap((group) => group.entries).filter((item): item is string => typeof item === 'string'));

  it('has the 16 groups of V270, once each, in its order (ADR-0028)', () => {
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
      'segment-discounts',
      'receipts',
      'customer-notes'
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
      ['payroll', 'payroll-entries', 'payroll.read'],
      ['payroll', 'salary-book', 'payroll.read']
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

  it('orders Nóminas by the six slots of V270, then ours with no slot (ADR-0028)', () => {
    expect(
      ids(
        buildRail(MENU, () => true, true),
        'payroll'
      )
    ).toEqual([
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
    ]);
  });

  it('puts "Lotes de nómina" second in Tesorería and leaves the payroll instalments last in Ventas, out of the catalogue', () => {
    const rail = buildRail(MENU, () => true, true);
    expect(ids(rail, 'treasury').slice(0, 2)).toEqual(['bank-accounts', 'payroll-batches']);
    expect(ids(rail, 'sales')[ids(rail, 'sales').length - 1]).toBe('payroll-instalments');
    expect(RAIL.flatMap((group) => group.entries)).not.toContain('payroll-instalments');
  });

  it('shows the pricing group only to a user who sees costs, each entry with its own codes (ADR-0024 1h)', () => {
    // A reader of products without their cost sees no pricing group at all, greyed entries included.
    expect(ids(buildRail(MENU, only('product.read'), true), 'pricing')).toEqual([]);
    expect(ids(buildRail(MENU, only('product.read', 'stock_cost.read'), true), 'pricing')).toEqual([
      'price-integration',
      'price-history',
      'price-lists'
    ]);
    // T-PRICE: "Modificar precios" needs `sale_price.update` too, and "Rentabilidad ABC" (`price-margins`) `report.read`.
    expect(ids(buildRail(MENU, only('product.read', 'stock_cost.read', 'sale_price.update'), true), 'pricing')).toEqual([
      'price-batch',
      'price-integration',
      'price-history',
      'price-lists'
    ]);
    expect(ids(buildRail(MENU, only('product.read', 'stock_cost.read', 'report.read'), true), 'pricing')).toEqual([
      'price-integration',
      'price-history',
      'price-lists',
      'price-margins'
    ]);
  });

  it('places every screen an area declares: listed by id, or naming its group', () => {
    const lost = declared.filter((entry) => !listed.has(entry.id) && !entry.group).map((entry) => entry.id);
    expect(lost).toEqual([]);
  });

  it('shows every screen an area declares to a user who may open them all', () => {
    const shown = new Set(buildRail(MENU, () => true, true).flatMap((group) => group.entries.map((entry) => entry.id)));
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
