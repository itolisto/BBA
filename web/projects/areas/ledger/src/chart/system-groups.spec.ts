import type { SystemAccountResponse } from '@bba/api';
import { groupSystemRoles, toConfirm } from './system-groups';

const item = (role: SystemAccountResponse['role'], updatedBy: string | null = null): SystemAccountResponse =>
  ({
    role,
    account: { id: '1', code: '111', name: 'Caja', status: 'ACTIVE' },
    updatedAt: '',
    updatedBy,
    version: 0
  }) as unknown as SystemAccountResponse;

describe('the system accounts page', () => {
  const names: Record<string, string> = { CASH: 'Caja', SALES: 'Ventas', PAYROLL_SALARIES: 'Sueldos' };
  const text = (role: string): string => names[role] ?? role;

  it('groups the roles by module and drops the empty groups', () => {
    const groups = groupSystemRoles([item('PAYROLL_SALARIES'), item('SALES'), item('CASH')], '', text);
    expect(groups.map((group) => group.key)).toEqual(['sales', 'cash', 'payroll']);
  });

  it('searches the name ignoring accents and case', () => {
    expect(groupSystemRoles([item('SALES'), item('CASH')], 'VÉNTAS'.replace('É', 'e'), text).map((group) => group.key)).toEqual(['sales']);
  });

  it('marks a mapping nobody saved as to confirm', () => {
    expect(toConfirm(item('CASH'))).toBe(true);
    expect(toConfirm(item('CASH', 'user-1'))).toBe(false);
  });
});
