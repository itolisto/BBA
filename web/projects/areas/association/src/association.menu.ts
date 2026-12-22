import type { MenuGroup } from '@bba/core';

/**
 * The association's menu entries (data only, alias `@bba/association/menu`): the shell imports this file, never the area's code.
 * All but one sit in V338's "Atención al asociado" group (`associates`); the first six need `association_member.read`, "Solicitudes y cobros"
 * `association_loan.read`, "Autorizaciones de crédito" any of the five deciding codes, "Descuentos para RR. HH." `association_lot.read` and "Excepciones" `association_loan.read`, all held only in the association. T-ASOC S6 adds "Estado de cuenta" and "Consulta móvil del socio" (`association_member.read`), "Junta Directiva" (`association_report.read`, with the association's log as its second tab: the list's 13 entries have no page of its own for it) and "Integración contable" (`association_entry.read`). "Desembolso de préstamos"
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
      group: 'associates',
      keywords: 'web.menu.keywords.asocMembers'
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
      group: 'associates',
      keywords: 'web.menu.keywords.asocLots'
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
      id: 'asoc-statement',
      label: 'association.menu.statement',
      icon: 'description',
      route: '/asociacion/estado-de-cuenta',
      permission: 'association_member.read',
      group: 'associates'
    },
    {
      id: 'asoc-board',
      label: 'association.menu.board',
      icon: 'groups',
      route: '/asociacion/junta-directiva',
      permission: 'association_report.read',
      group: 'associates',
      keywords: 'web.menu.keywords.asocBoard'
    },
    {
      id: 'asoc-ledger',
      label: 'association.menu.ledger',
      icon: 'library_books',
      route: '/asociacion/integracion-contable',
      permission: 'association_entry.read',
      group: 'associates'
    },
    {
      id: 'asoc-mobile',
      label: 'association.menu.mobile',
      icon: 'badge',
      route: '/asociacion/consulta-movil',
      permission: 'association_member.read',
      group: 'associates',
      keywords: 'web.menu.keywords.asocMobile'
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
