import catalogue from '../i18n/es.json';
import { ACTIONS, PERMISSION_AREAS, RESOURCES, areaOf, groupPermissions } from './permission-groups';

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

  it('lists the received DTEs after the SAT documents (10b)', () => {
    expect(groupPermissions(['dte_import.create', 'sat.view', 'dte_import.read']).map((group) => group.resource)).toEqual([
      'sat',
      'dte_import'
    ]);
    expect(groupPermissions(['dte_import.create', 'dte_import.read'])[0].actions).toEqual(['read', 'create']);
  });

  it('answers nothing for no codes', () => {
    expect(groupPermissions([])).toEqual([]);
  });

  it('labels every resource and action it lists, payroll included (a code equal to a namespace drew [object Object])', () => {
    const labels = catalogue.auth as unknown as { resources: Record<string, string>; actions: Record<string, string> };
    for (const resource of RESOURCES) expect(labels.resources[resource], resource).toEqual(expect.any(String));
    for (const action of ACTIONS) expect(labels.actions[action], action).toEqual(expect.any(String));
    expect(RESOURCES).toContain('payroll');
  });

  it('puts every resource under an area with a heading of its own (AUTH-06)', () => {
    const areas = (catalogue.auth as unknown as { profiles: { area: Record<string, string> } }).profiles.area;
    for (const resource of RESOURCES) expect(PERMISSION_AREAS as readonly string[], resource).toContain(areaOf(resource));
    for (const area of [...PERMISSION_AREAS, 'other']) expect(areas[area], area).toEqual(expect.any(String));
    expect(areaOf('mystery')).toBe('other');
  });
});
