import type { MenuGroup } from '@bba/core';

/** The integrations area's menu entries (data only, alias `@bba/integrations/menu`): the shell imports this file, never the area's code. */
export const INTEGRATIONS_MENU: MenuGroup = {
  id: 'integrations',
  namespace: 'areas/integrations',
  label: 'integrations.menu.group',
  entries: [
    {
      id: 'received-dtes',
      label: 'integrations.menu.receivedDtes',
      icon: 'inbox',
      route: '/integraciones/dte-recibidos',
      permission: 'dte_import.read'
    }
  ]
};
