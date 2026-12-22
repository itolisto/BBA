import type { MenuGroup } from '@bba/core';

/** The auth area's menu entries (data only, alias `@bba/auth/menu`): the shell imports this file, never the area's code. */
export const AUTH_MENU: MenuGroup = {
  id: 'auth',
  namespace: 'areas/auth',
  entries: [
    {
      id: 'users',
      label: 'auth.menu.users',
      icon: 'group',
      route: '/usuarios',
      permission: 'user.read',
      keywords: 'web.menu.keywords.users'
    },
    {
      // UC-APR-001: replaces the rail's "Próximamente" of the same id.
      id: 'approval-plans',
      label: 'auth.menu.approvalPlans',
      icon: 'rule',
      route: '/usuarios/planes',
      permission: 'approval_plan.read',
      keywords: 'web.menu.keywords.approvalPlans'
    }
  ]
};
