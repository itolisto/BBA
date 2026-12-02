import type { MenuGroup } from '@bba/core';

/** The inventory area's menu entries (data only, alias `@bba/inventory/menu`): the shell imports this file, never the area's code. */
export const INVENTORY_MENU: MenuGroup = {
  id: 'inventory',
  namespace: 'areas/inventory',
  label: 'inventory.menu.group',
  entries: [
    {
      id: 'products',
      label: 'inventory.menu.products',
      icon: 'inventory_2',
      route: '/inventario/articulos',
      permission: 'product.read'
    },
    {
      id: 'catalogue',
      label: 'inventory.menu.catalogue',
      icon: 'account_tree',
      route: '/inventario/clases',
      permission: 'product.read'
    },
    {
      id: 'stock',
      label: 'inventory.menu.stock',
      icon: 'warehouse',
      route: '/inventario/existencias',
      permission: 'stock.read'
    },
    {
      id: 'inventory-book',
      label: 'inventory.menu.book',
      icon: 'inventory',
      route: '/inventario/libro',
      permission: 'report.read'
    },
    {
      id: 'transfers',
      label: 'inventory.menu.transfers',
      icon: 'swap_horiz',
      route: '/inventario/traslados',
      permission: 'stock_transfer.read'
    }
  ]
};
