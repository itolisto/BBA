import type { MenuGroup } from '@bba/core';

/** The business partners area's menu entries (data only, alias `@bba/partners/menu`): the shell imports this file, never the area's code. */
export const PARTNERS_MENU: MenuGroup = {
  id: 'partners',
  namespace: 'areas/partners',
  label: 'partners.menu.group',
  entries: [
    {
      id: 'suppliers',
      label: 'partners.menu.suppliers',
      icon: 'local_shipping',
      route: '/socios/proveedores',
      permission: 'supplier.read'
    },
    {
      id: 'supplier-approvals',
      label: 'partners.menu.approvals',
      icon: 'fact_check',
      route: '/socios/proveedores/aprobaciones',
      permission: 'supplier.read'
    }
  ]
};
