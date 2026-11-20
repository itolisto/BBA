import { groupPermissions } from './permission-groups';

describe('groupPermissions', () => {
  it('groups the codes by resource, in the card order, actions read first', () => {
    expect(groupPermissions(['journal.post', 'account.update', 'journal.read', 'account.read', 'audit.read'])).toEqual([
      { resource: 'account', actions: ['read', 'update'] },
      { resource: 'journal', actions: ['read', 'post'] },
      { resource: 'audit', actions: ['read'] }
    ]);
  });

  it('puts what it does not know last', () => {
    expect(groupPermissions(['zeta.mirar', 'account.read', 'alfa.read'])).toEqual([
      { resource: 'account', actions: ['read'] },
      { resource: 'alfa', actions: ['read'] },
      { resource: 'zeta', actions: ['mirar'] }
    ]);
  });

  it('answers nothing for no codes', () => {
    expect(groupPermissions([])).toEqual([]);
  });
});
