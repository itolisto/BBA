import type { MenuGroup } from '@bba/core';

/** The sales area's menu entries (data only, alias `@bba/sales/menu`): the shell imports this file, never the area's code. */
export const SALES_MENU: MenuGroup = {
  id: 'sales',
  namespace: 'areas/sales',
  entries: [
    { id: 'sale-invoices', label: 'sales.menu.saleInvoices', icon: 'sell', route: '/ventas', permission: 'sale.read' },
    { id: 'quotes', label: 'sales.menu.quotes', icon: 'description', route: '/ventas/cotizaciones', permission: 'sale.read' },
    {
      id: 'receivables',
      label: 'sales.menu.receivables',
      icon: 'request_quote',
      route: '/ventas/cuentas-por-cobrar',
      permission: 'sale.read'
    },
    { id: 'receipts', label: 'sales.menu.receipts', icon: 'paid', route: '/ventas/cobros', permission: 'receipt.read' },
    {
      id: 'customer-notes',
      label: 'sales.menu.customerNotes',
      icon: 'request_quote',
      route: '/ventas/notas-de-cargo-y-abono',
      permission: 'receipt.read',
      // Slice 15c (UC-SAL-027..033): V231 has no slot for it; after the receipts in "Cuentas por cobrar".
      group: 'receivables'
    },
    {
      // Slice 15d (UC-SAL-034..041): the rail's "Próximamente" entry of this id becomes this one; no shell edit.
      id: 'credit-debit-notes',
      label: 'sales.menu.creditDebitNotes',
      icon: 'swap_horiz',
      route: '/ventas/notas-de-credito-y-debito',
      permission: 'sale.read'
    },
    {
      id: 'counter',
      label: 'sales.menu.counter',
      icon: 'shopping_basket',
      route: '/ventas/punto-de-venta',
      permission: 'sale.create',
      alsoRequires: ['cash.operate']
    },
    { id: 'cash-desk', label: 'sales.menu.cashDesk', icon: 'point_of_sale', route: '/ventas/caja', permission: 'cash.operate' },
    {
      id: 'cash-sessions',
      label: 'sales.menu.cashSessions',
      icon: 'work_history',
      route: '/ventas/caja/sesiones',
      permission: 'cash.read'
    },
    {
      id: 'cash-terminals',
      label: 'sales.menu.cashTerminals',
      icon: 'point_of_sale',
      route: '/ventas/caja/terminales',
      permission: 'cash.configure',
      // Slice 15b (D8, UC-POS-012..014): V231 has no slot for it; after the sessions in Ventas.
      group: 'sales'
    },
    {
      id: 'cash-shortages',
      label: 'sales.menu.cashShortages',
      icon: 'savings',
      route: '/ventas/caja/faltantes',
      permission: 'cash.read',
      // Slice 15b stage 5 (D5, UC-POS-017..020): V231 has no slot for it; after the terminals in Ventas.
      group: 'sales'
    },
    {
      id: 'price-changes',
      label: 'sales.menu.priceChanges',
      icon: 'history',
      route: '/ventas/cambios-de-precio',
      permission: 'price_override.read',
      // Slice 12d (UC-SAL-013): V231 has no slot for it; after the shortages in Ventas.
      group: 'sales'
    },
    {
      id: 'batch-billing',
      label: 'sales.menu.batchBilling',
      icon: 'receipt',
      route: '/ventas/facturacion-masiva',
      permission: 'billing.read',
      // Slice 21a (UC-BIL-012, UC-BIL-013): V231's "Facturación masiva" (`menu49`) has no slot in the rail's catalogue; last in Ventas.
      group: 'sales'
    },
    {
      id: 'payroll-instalments',
      label: 'sales.menu.payrollInstalments',
      icon: 'event',
      route: '/ventas/cuotas-de-nomina',
      permission: 'sale.read',
      // Slice 20f (UC-SAL-047): V231's "Cuotas de nómina"; after the batch billing in Ventas.
      group: 'sales'
    },
    {
      // V270 build, slice A1 (UC-SAL-049, UC-CLI-026): V270's "Descuentos por planilla"; V231 has no slot for it, so it goes last in
      // "Cuentas por cobrar" through `MenuEntry.group`.
      id: 'payroll-deductions',
      label: 'sales.menu.payrollDeductions',
      icon: 'payments',
      route: '/ventas/descuentos-por-planilla',
      permission: 'store_credit.read',
      group: 'receivables'
    }
  ]
};
