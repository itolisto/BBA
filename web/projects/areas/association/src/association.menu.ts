import type { MenuGroup } from '@bba/core';

/**
 * The association's menu entries (data only, alias `@bba/association/menu`): the shell imports this file, never the area's code.
 * All sit in V338's "Atención al asociado" group (`associates`); the first six need `association_member.read`, "Solicitudes y cobros" `association_loan.read`, both held only in the association.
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
    },
    {
      id: 'asoc-savings',
      label: 'association.menu.savings',
      icon: 'savings',
      route: '/asociacion/ahorro',
      permission: 'association_member.read',
      group: 'associates'
    },
    {
      id: 'asoc-movements',
      label: 'association.menu.movements',
      icon: 'swap_horiz',
      route: '/asociacion/movimientos',
      permission: 'association_member.read',
      group: 'associates'
    },
    {
      id: 'asoc-simulator',
      label: 'association.menu.simulator',
      icon: 'request_quote',
      route: '/asociacion/simulador',
      permission: 'association_member.read',
      group: 'associates'
    },
    {
      id: 'asoc-loans',
      label: 'association.menu.loans',
      icon: 'description',
      route: '/asociacion/solicitudes',
      permission: 'association_loan.read',
      group: 'associates'
    }
  ]
};
