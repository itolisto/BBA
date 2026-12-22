import type { MenuGroup } from '@bba/core';

/** The purchasing area's menu entries (data only, alias `@bba/purchasing/menu`): the shell imports this file, never the area's code. */
export const PURCHASING_MENU: MenuGroup = {
  id: 'purchasing',
  namespace: 'areas/purchasing',
  entries: [
    {
      id: 'purchase-orders',
      label: 'purchasing.menu.purchaseOrders',
      icon: 'shopping_cart',
      route: '/compras/ordenes',
      permission: 'purchase_order.read',
      keywords: 'web.menu.keywords.purchaseOrders'
    },
    {
      // Slice 16c (UC-PUR-020): "Importaciones", in place of the rail's "Próximamente" of the same id (V231's slot, after the orders).
      id: 'imports',
      label: 'purchasing.menu.importFiles',
      icon: 'local_shipping',
      route: '/compras/importaciones',
      permission: 'import_file.read',
      keywords: 'web.menu.keywords.imports'
    },
    {
      id: 'supplier-invoices',
      label: 'purchasing.menu.supplierInvoices',
      icon: 'receipt',
      route: '/compras/facturas',
      permission: 'supplier_invoice.read',
      keywords: 'web.menu.keywords.supplierInvoices'
    },
    {
      id: 'payables',
      label: 'purchasing.menu.payables',
      icon: 'request_quote',
      route: '/compras/cuentas-por-pagar',
      permission: 'payment.read',
      keywords: 'web.menu.keywords.payables'
    },
    {
      id: 'supplier-payments',
      label: 'purchasing.menu.supplierPayments',
      icon: 'paid',
      route: '/compras/pagos',
      permission: 'payment.read'
    },
    {
      id: 'isr-withholdings',
      label: 'purchasing.menu.isrWithholdings',
      icon: 'receipt',
      route: '/compras/retenciones-isr',
      permission: 'payment.read',
      keywords: 'web.menu.keywords.isrWithholdings'
    },
    {
      id: 'sat-payments',
      label: 'purchasing.menu.satPayments',
      icon: 'account_balance',
      route: '/compras/pagos-sat',
      permission: 'payment.read',
      keywords: 'web.menu.keywords.satPayments'
    },
    {
      // Slice 14c-1 stage d (UC-PAY-027, UC-PAY-031): the advances and their refunds, in "Cuentas por pagar" after "Pagos a SAT".
      id: 'advances',
      label: 'purchasing.menu.advances',
      icon: 'savings',
      route: '/compras/anticipos',
      permission: 'advance.read',
      group: 'payables'
    },
    {
      // Slice 14d-2 (UC-PAY-057): the regularisation notes, in "Cuentas por pagar" after "Anticipos".
      id: 'supplier-regularisations',
      label: 'purchasing.menu.supplierRegularisations',
      icon: 'balance',
      route: '/compras/regularizaciones',
      permission: 'supplier_invoice.read',
      group: 'payables'
    },
    {
      // Slice 14c-2 (UC-PAY-047): an employee's advance, recorded here and paid from its page, in "Cuentas por pagar".
      id: 'employee-advances',
      label: 'purchasing.menu.employeeAdvances',
      icon: 'badge',
      route: '/compras/anticipos-empleados',
      permission: 'advance.read',
      group: 'payables'
    },
    {
      // Slice 14c-3 (UC-PAY-069): the payments to employees, which pay their advances and restore petty-cash funds.
      id: 'employee-payments',
      label: 'purchasing.menu.employeePayments',
      icon: 'paid',
      route: '/compras/pagos-empleados',
      permission: 'payment.read',
      group: 'payables'
    },
    {
      // Slice 14c-3 (UC-PAY-049): the petty-cash vouchers the custodians record.
      id: 'petty-cash-vouchers',
      label: 'purchasing.menu.pettyCashVouchers',
      icon: 'receipt',
      route: '/compras/comprobantes-caja-chica',
      permission: 'petty_cash.read',
      group: 'payables'
    },
    {
      // Slice 14c-2 (UC-PAY-041): the expense reports that settle them.
      id: 'expense-reports',
      label: 'purchasing.menu.expenseReports',
      icon: 'receipt_long',
      route: '/compras/liquidaciones',
      permission: 'advance.read',
      group: 'payables'
    },
    {
      // Slice 14d-1 (UC-PAY-051): the suppliers' credit notes, in "Cuentas por pagar".
      id: 'supplier-credit-notes',
      label: 'purchasing.menu.supplierCreditNotes',
      icon: 'undo',
      route: '/compras/notas-de-credito',
      permission: 'supplier_invoice.read',
      group: 'payables'
    }
  ]
};
