import type { MenuGroup } from '@bba/core';
import { visibleMenu } from './menu';

const menu: MenuGroup[] = [
  {
    id: 'ledger',
    namespace: 'areas/ledger',
    label: 'ledger.menu.group',
    entries: [
      { id: 'chart', label: 'a', icon: 'account_tree', route: '/a', permission: 'account.read' },
      { id: 'journal', label: 'b', icon: 'receipt_long', route: '/b', permission: 'journal.read' },
      { id: 'counter', label: 'c', icon: 'sell', route: '/c', permission: 'sale.create', alsoRequires: ['cash.operate'] }
    ]
  }
];

describe('visibleMenu', () => {
  it('keeps only the entries the user may open', () => {
    expect(visibleMenu(menu, (code) => code === 'account.read')[0].entries.map((entry) => entry.id)).toEqual(['chart']);
  });

  it('shows an entry that needs several permissions only with all of them', () => {
    const ids = (codes: string[]) => visibleMenu(menu, (code) => codes.includes(code))[0]?.entries.map((entry) => entry.id) ?? [];
    expect(ids(['sale.create'])).toEqual([]);
    expect(ids(['sale.create', 'cash.operate'])).toEqual(['counter']);
  });

  it('drops a group with no entry left (TC-AUTH-004-08)', () => {
    expect(visibleMenu(menu, () => false)).toEqual([]);
  });
});
