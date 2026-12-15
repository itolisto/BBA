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
  const listed = new Set(RAIL.flatMap((group) => group.entries));

  it('has the 15 groups of V231, once each, Cuentas por cobrar after Ventas y Facturación (ADR-0024 1g)', () => {
    expect(RAIL.map((group) => group.id)).toEqual([...RAIL_GROUP_IDS]);
    expect(RAIL_GROUP_IDS).toHaveLength(15);
    expect(RAIL_GROUP_IDS.indexOf('receivables')).toBe(RAIL_GROUP_IDS.indexOf('sales') + 1);
  });

  it('holds the customers, their balances, their approvals and the receipts in Cuentas por cobrar (ADR-0024 1g)', () => {
    const rail = buildRail(MENU, () => true, true);
    // Slice 15c's `customer-notes` ("Notas de cargo y abono") follows the receipts; V270's slice A1 `payroll-deductions` ("Descuentos por
    // planilla", `store_credit.read`) closes the group (T-UI places it among the rail's entries).
    expect(ids(rail, 'receivables')).toEqual([
      'customers',
      'receivables',
      'customer-approvals',
      'segment-discounts',
      'receipts',
      'customer-notes',
      'payroll-deductions'
    ]);
    expect(ids(rail, 'sales')).not.toContain('customers');
    expect(ids(rail, 'payables')[0]).toBe('suppliers');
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
