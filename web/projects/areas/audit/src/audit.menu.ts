import type { MenuGroup } from '@bba/core';

/** The audit area's menu entries (data only, alias `@bba/audit/menu`): the shell imports this file, never the area's code. */
export const AUDIT_MENU: MenuGroup = {
  id: 'audit',
  namespace: 'areas/audit',
  entries: [
    {
      id: 'audit-log',
      label: 'audit.menu.log',
      icon: 'history',
      route: '/bitacora',
      permission: 'audit.read',
      keywords: 'web.menu.keywords.auditLog'
    }
  ]
};
