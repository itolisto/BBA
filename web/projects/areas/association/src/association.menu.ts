import type { MenuGroup } from '@bba/core';

/**
 * The association's menu entries (data only, alias `@bba/association/menu`): the shell imports this file, never the area's code.
 * All but one sit in V338's "Atención al asociado" group (`associates`); the first six need `association_member.read`, "Solicitudes y cobros"
 * `association_loan.read`, "Autorizaciones de crédito" any of the five deciding codes, "Descuentos para RR. HH." `association_lot.read` and "Excepciones" `association_loan.read`, all held only in the association. "Desembolso de préstamos"
 * is Treasury's (`association_disbursement.read`): V338 lists it second in Tesorería (UC-ASO-052), but an entry the shell's catalogue does not list
 * goes last in its group (`MenuEntry.group`), and listing it is the shell's own edit.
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
    },
    {
      id: 'asoc-approvals',
      label: 'association.menu.approvals',
      icon: 'inbox',
      route: '/asociacion/autorizaciones',
      permission: 'association_credit.approve',
      anyOf: [
        'association_credit.approve_unlimited',
        'association_release.sign_presidency',
        'association_release.sign_vice_presidency',
        'association_release.sign_treasury'
      ],
      group: 'associates'
    },
    {
      id: 'asoc-lots',
      label: 'association.menu.lots',
      icon: 'receipt_long',
      route: '/asociacion/descuentos',
      permission: 'association_lot.read',
      group: 'associates'
    },
    {
      id: 'asoc-exceptions',
      label: 'association.menu.exceptions',
      icon: 'rule',
      route: '/asociacion/excepciones',
      permission: 'association_loan.read',
      group: 'associates'
    },
    {
      id: 'asoc-disbursements',
      label: 'association.menu.disbursements',
      icon: 'payments',
      route: '/asociacion/desembolsos',
      permission: 'association_disbursement.read',
      group: 'treasury'
    }
  ]
};
