import type { MenuGroup } from '@bba/core';

/** The integrations area's menu entries (data only, alias `@bba/integrations/menu`): the shell imports this file, never the area's code. */
export const INTEGRATIONS_MENU: MenuGroup = {
  id: 'integrations',
  namespace: 'areas/integrations',
  entries: [
    {
      id: 'fel-queue',
      label: 'integrations.menu.felQueue',
      icon: 'receipt_long',
      route: '/integraciones/cola-fel',
      permission: 'sale.read',
      keywords: 'web.menu.keywords.felQueue'
    },
    {
      id: 'received-dtes',
      label: 'integrations.menu.receivedDtes',
      icon: 'inbox',
      route: '/integraciones/dte-recibidos',
      permission: 'dte_import.read',
      keywords: 'web.menu.keywords.receivedDtes'
    },
    {
      id: 'dte-item-map',
      label: 'integrations.menu.itemMap',
      icon: 'link',
      route: '/integraciones/equivalencias',
      permission: 'dte_import.read',
      alsoRequires: ['product.read'],
      // UX-27 (provisional): the rail lists it in Integraciones, after the received DTEs it prefills.
      group: 'integrations',
      keywords: 'web.menu.keywords.dteItemMap'
    }
  ]
};
