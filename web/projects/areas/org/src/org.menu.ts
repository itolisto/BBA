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
      permission: 'dimension.read',
      keywords: 'web.menu.keywords.dimensions'
    },
    {
      id: 'number-series',
      label: 'org.menu.series',
      icon: 'tag',
      route: '/organizacion/series',
      permission: 'numbering.read',
      keywords: 'web.menu.keywords.numberSeries'
    },
    {
      // UC-ORG-001..004: V231 has no slot for it, so it names its group.
      id: 'company',
      label: 'org.menu.company',
      icon: 'domain',
      route: '/organizacion/empresa',
      permission: 'company.update',
      group: 'settings',
      keywords: 'web.menu.keywords.company'
    },
    {
      // UC-ORG-005..007 (slice 23d): V231's "Configuración y respaldos", in place of its "Próximamente".
      id: 'settings-backups',
      label: 'org.menu.backups',
      icon: 'folder',
      route: '/organizacion/respaldos',
      permission: 'company.export',
      keywords: 'web.menu.keywords.settingsBackups'
    }
  ]
};
