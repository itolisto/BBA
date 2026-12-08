import type { MenuGroup } from '@bba/core';

/**
 * The fixed assets area's menu entries (data only, alias `@bba/assets/menu`): the shell imports this file, never the area's code.
 * The ids are the ones the rail already lists in its group "Activos fijos" (V136's MENU22), so they replace its "Próximamente";
 * "Depreciación" (slice 19a stage 4) has no slot there and names its group.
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
      permission: 'fixed_asset.read'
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
      group: 'assets'
    }
  ]
};
