import type { MenuGroup } from '@bba/core';
import { visibleMenu } from './menu';

const menu: MenuGroup[] = [
  {
    id: 'ledger',
    namespace: 'areas/ledger',
    label: 'ledger.menu.group',
    entries: [
      { id: 'chart', label: 'a', icon: 'account_tree', route: '/a', permission: 'account.read' },
      { id: 'journal', label: 'b', icon: 'receipt_long', route: '/b', permission: 'journal.read' }
    ]
  }
];

describe('visibleMenu', () => {
  it('keeps only the entries the user may open', () => {
    expect(visibleMenu(menu, (code) => code === 'account.read')[0].entries.map((entry) => entry.id)).toEqual(['chart']);
  });

  it('drops a group with no entry left (TC-AUTH-004-08)', () => {
    expect(visibleMenu(menu, () => false)).toEqual([]);
  });
});
