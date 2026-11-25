import type { MenuGroup } from '@bba/core';

/** The sales area's menu entries (data only, alias `@bba/sales/menu`): the shell imports this file, never the area's code. */
export const SALES_MENU: MenuGroup = {
  id: 'sales',
  namespace: 'areas/sales',
  label: 'sales.menu.group',
  entries: [
    { id: 'sale-invoices', label: 'sales.menu.saleInvoices', icon: 'sell', route: '/ventas', permission: 'sale.read' },
    {
      id: 'receivables',
      label: 'sales.menu.receivables',
      icon: 'request_quote',
      route: '/ventas/cuentas-por-cobrar',
      permission: 'sale.read'
    },
    { id: 'receipts', label: 'sales.menu.receipts', icon: 'paid', route: '/ventas/cobros', permission: 'receipt.read' }
  ]
};
