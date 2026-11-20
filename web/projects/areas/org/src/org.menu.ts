import type { MenuGroup } from '@bba/core';

/** The organization area's menu entries (data only, alias `@bba/org/menu`): the shell imports this file, never the area's code. */
export const ORG_MENU: MenuGroup = {
  id: 'org',
  namespace: 'areas/org',
  label: 'org.menu.group',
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
    }
  ]
};
