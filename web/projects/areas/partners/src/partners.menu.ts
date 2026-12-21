import type { MenuGroup } from '@bba/core';

/** The business partners area's menu entries (data only, alias `@bba/partners/menu`): the shell imports this file, never the area's code. */
export const PARTNERS_MENU: MenuGroup = {
  id: 'partners',
  namespace: 'areas/partners',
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
    },
    {
      id: 'customers',
      label: 'partners.menu.customers',
      icon: 'badge',
      route: '/socios/clientes',
      permission: 'customer.read'
    },
    {
      id: 'customer-approvals',
      label: 'partners.menu.customerApprovals',
      icon: 'fact_check',
      route: '/socios/clientes/aprobaciones',
      // UC-CLI-001 A5 (2026-12-21): the tray is offered to who works in it; a holder of `customer.read` alone keeps "Clientes".
      permission: 'customer.review',
      anyOf: ['customer.approve', 'customer.create']
    },
    {
      // Slice 14b stage 4 (UC-SUP-010): V231 has no employee master, so no slot in the rail's catalogue; it sits in "Nómina".
      id: 'employees',
      label: 'partners.menu.employees',
      icon: 'groups',
      route: '/socios/empleados',
      permission: 'employee.read',
      group: 'payroll'
    }
  ]
};
