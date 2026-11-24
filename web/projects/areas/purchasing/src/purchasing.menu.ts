import type { MenuGroup } from '@bba/core';

/** The purchasing area's menu entries (data only, alias `@bba/purchasing/menu`): the shell imports this file, never the area's code. */
export const PURCHASING_MENU: MenuGroup = {
  id: 'purchasing',
  namespace: 'areas/purchasing',
  label: 'purchasing.menu.group',
  entries: [
    {
      id: 'purchase-orders',
      label: 'purchasing.menu.purchaseOrders',
      icon: 'shopping_cart',
      route: '/compras/ordenes',
      permission: 'purchase_order.read'
    },
    {
      id: 'supplier-invoices',
      label: 'purchasing.menu.supplierInvoices',
      icon: 'receipt',
      route: '/compras/facturas',
      permission: 'supplier_invoice.read'
    },
    {
      id: 'payables',
      label: 'purchasing.menu.payables',
      icon: 'request_quote',
      route: '/compras/cuentas-por-pagar',
      permission: 'payment.read'
    },
    {
      id: 'supplier-payments',
      label: 'purchasing.menu.supplierPayments',
      icon: 'paid',
      route: '/compras/pagos',
      permission: 'payment.read'
    }
  ]
};
