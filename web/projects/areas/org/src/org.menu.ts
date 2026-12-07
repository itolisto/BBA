import type { MenuGroup } from '@bba/core';

/** The organization area's menu entries (data only, alias `@bba/org/menu`): the shell imports this file, never the area's code. */
export const ORG_MENU: MenuGroup = {
  id: 'org',
  namespace: 'areas/org',
  entries: [
    {
      id: 'dimensions',
      label: 'org.menu.dimensions',
      icon: 'account_tree',
      route: '/organizacion/dimensiones',
      permission: 'dimension.read'
    },
    {
      id: 'number-series',
      label: 'org.menu.series',
      icon: 'tag',
      route: '/organizacion/series',
      permission: 'numbering.read'
    },
    {
      // UC-ORG-001..004: V136 has no slot for it (its "Configuración y respaldos" waits for slice 23d), so it names its group.
      id: 'company',
      label: 'org.menu.company',
      icon: 'domain',
      route: '/organizacion/empresa',
      permission: 'company.update',
      group: 'settings'
    }
  ]
};
