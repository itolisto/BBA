import type { MenuGroup } from '@bba/core';

/**
 * The fixed assets area's menu entries (data only, alias `@bba/assets/menu`): the shell imports this file, never the area's code.
 * The ids are the ones the rail already lists in its group "Activos fijos" (V231's MENU22), so they replace its "Próximamente";
 * "Depreciación" (slice 19a stage 4) and "Traslados y bajas" (slice 19b, V231's `trasladosAF63`, which has no menu entry there)
 * have no slot there and name their group.
 */
export const ASSETS_MENU: MenuGroup = {
  id: 'assets',
  namespace: 'areas/assets',
  entries: [
    {
      id: 'fixed-assets',
      label: 'assets.menu.register',
      icon: 'domain',
      route: '/activos-fijos/maestro',
      permission: 'fixed_asset.read',
      keywords: 'web.menu.keywords.fixedAssets'
    },
    {
      id: 'assets-by-location',
      label: 'assets.menu.location',
      icon: 'warehouse',
      route: '/activos-fijos/ubicacion',
      permission: 'fixed_asset.read'
    },
    {
      id: 'assets-book',
      label: 'assets.menu.book',
      icon: 'menu_book',
      route: '/activos-fijos/libro',
      permission: 'fixed_asset.read'
    },
    {
      id: 'depreciation',
      label: 'assets.menu.depreciation',
      icon: 'event',
      route: '/activos-fijos/depreciacion',
      permission: 'fixed_asset.read',
      group: 'assets',
      keywords: 'web.menu.keywords.depreciation'
    },
    {
      id: 'asset-movements',
      label: 'assets.menu.movements',
      icon: 'swap_horiz',
      route: '/activos-fijos/movimientos',
      permission: 'fixed_asset.read',
      group: 'assets',
      keywords: 'web.menu.keywords.assetMovements'
    }
  ]
};
