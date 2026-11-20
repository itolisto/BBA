import type { MenuGroup } from '@bba/core';

/** The auth area's menu entries (data only, alias `@bba/auth/menu`): the shell imports this file, never the area's code. */
export const AUTH_MENU: MenuGroup = {
  id: 'auth',
  namespace: 'areas/auth',
  label: 'auth.menu.group',
  entries: [
    {
      id: 'users',
      label: 'auth.menu.users',
      icon: 'group',
      route: '/usuarios',
      permission: 'user.read'
    }
  ]
};
