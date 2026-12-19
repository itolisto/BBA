import type { MenuGroup } from '@bba/core';

/**
 * The association's menu entries (data only, alias `@bba/association/menu`): the shell imports this file, never the area's code.
 * All three sit in V338's "Atención al asociado" group (`associates`) and need `association_member.read`, held only in the association.
 */
export const ASSOCIATION_MENU: MenuGroup = {
  id: 'association',
  namespace: 'areas/association',
  entries: [
    {
      id: 'asoc-members',
      label: 'association.menu.members',
      icon: 'diversity_3',
      route: '/asociacion/socios',
      permission: 'association_member.read',
      group: 'associates'
    },
    {
      id: 'asoc-rates',
      label: 'association.menu.rates',
      icon: 'payments',
      route: '/asociacion/tasas',
      permission: 'association_member.read',
      group: 'associates'
    },
    {
      id: 'asoc-matrix',
      label: 'association.menu.matrix',
      icon: 'rule',
      route: '/asociacion/matriz',
      permission: 'association_member.read',
      group: 'associates'
    }
  ]
};
