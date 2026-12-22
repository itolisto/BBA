import type { MenuGroup } from '@bba/core';

/** The inventory area's menu entries (data only, alias `@bba/inventory/menu`): the shell imports this file, never the area's code. */
export const INVENTORY_MENU: MenuGroup = {
  id: 'inventory',
  namespace: 'areas/inventory',
  entries: [
    {
      id: 'products',
      label: 'inventory.menu.products',
      icon: 'inventory_2',
      route: '/inventario/articulos',
      permission: 'product.read',
      keywords: 'web.menu.keywords.products'
    },
    {
      id: 'catalogue',
      label: 'inventory.menu.catalogue',
      icon: 'account_tree',
      route: '/inventario/clases',
      permission: 'product.read',
      keywords: 'web.menu.keywords.catalogue'
    },
    // "Fijación de precios" (slice 12d, T-PRICE) fills the five slots of V231's group `pricing` (ADR-0024 1g): one screen, its tab
    // in `?vista=`. "Lista de venta" names its view too, so the others are active on theirs (the first entry wins only when none
    // matches). "Integración de precios" opens the break-even sheet, V231's "Cédula de fijación de precios" (`priceTechnical184`,
    // V231 L25958), built by T-PRICE stage 3 (gap G-54, 2026-12-11). ADR-0024 (1h, the user's answer
    // of 2026-12-08): every pricing entry needs `stock_cost.read` besides its own code, in the menu only (the screen and the server
    // decide as before). T-PRICE stage 2 builds "Modificar precios" (UC-INV-041/042) under the rail's placeholder id `price-batch`,
    // and stage 3 "Rentabilidad ABC" (UC-REP-021, which also needs `report.read`) under `price-margins`: 12d's margins stay a tab.
    {
      id: 'price-batch',
      label: 'inventory.menu.priceBatch',
      icon: 'edit',
      route: '/inventario/precios',
      query: { vista: 'modificar' },
      permission: 'product.read',
      alsoRequires: ['stock_cost.read', 'sale_price.update'],
      keywords: 'web.menu.keywords.priceBatch'
    },
    {
      id: 'price-integration',
      label: 'inventory.menu.priceIntegration',
      icon: 'data_table',
      route: '/inventario/precios',
      query: { vista: 'cedula' },
      permission: 'product.read',
      alsoRequires: ['stock_cost.read'],
      keywords: 'web.menu.keywords.priceIntegration'
    },
    {
      id: 'price-lists',
      label: 'inventory.menu.priceLists',
      icon: 'sell',
      route: '/inventario/precios',
      query: { vista: 'listas' },
      permission: 'product.read',
      alsoRequires: ['stock_cost.read'],
      keywords: 'web.menu.keywords.priceLists'
    },
    {
      id: 'price-margins',
      label: 'inventory.menu.abcProfitability',
      icon: 'savings',
      route: '/inventario/precios',
      query: { vista: 'abc' },
      permission: 'product.read',
      alsoRequires: ['stock_cost.read', 'report.read'],
      keywords: 'web.menu.keywords.priceMargins'
    },
    {
      id: 'price-history',
      label: 'inventory.menu.priceHistory',
      icon: 'history',
      route: '/inventario/precios',
      query: { vista: 'historial' },
      permission: 'product.read',
      alsoRequires: ['stock_cost.read'],
      keywords: 'web.menu.keywords.priceHistory'
    },
    // T-PRICE stage 5 (UC-INV-027, UC-INV-028): replaces the rail's "Próximamente" of the same id in "Cuentas por cobrar" (ADR-0024 1g).
    {
      id: 'segment-discounts',
      label: 'inventory.menu.segmentDiscounts',
      icon: 'savings',
      route: '/inventario/descuentos',
      permission: 'product.read',
      keywords: 'web.menu.keywords.segmentDiscounts'
    },
    {
      id: 'stock',
      label: 'inventory.menu.stock',
      icon: 'warehouse',
      route: '/inventario/existencias',
      permission: 'stock.read',
      keywords: 'web.menu.keywords.stock'
    },
    // Slice 17-adj (UC-INV-030): replaces the rail's "Próximamente" of the same id (ADR-0024 1g), in V231's place after "Existencias".
    {
      id: 'stock-adjustments',
      label: 'inventory.menu.adjustments',
      icon: 'inventory',
      route: '/inventario/ajustes',
      permission: 'stock_adjustment.read',
      keywords: 'web.menu.keywords.stockAdjustments'
    },
    {
      id: 'inventory-book',
      label: 'inventory.menu.book',
      icon: 'inventory',
      route: '/inventario/libro',
      permission: 'report.read',
      keywords: 'web.menu.keywords.inventoryBook'
    },
    {
      id: 'transfers',
      label: 'inventory.menu.transfers',
      icon: 'swap_horiz',
      route: '/inventario/traslados',
      permission: 'stock_transfer.read',
      keywords: 'web.menu.keywords.transfers'
    },
    {
      id: 'opening-loads',
      label: 'inventory.menu.openings',
      icon: 'upload',
      route: '/inventario/carga-inicial',
      permission: 'stock_cost.read',
      // Not in V231's rail (a load is one item there, seen on the kardex): it closes the group "Inventarios".
      group: 'inventory',
      keywords: 'web.menu.keywords.openingLoads'
    }
  ]
};
