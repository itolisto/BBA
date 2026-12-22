import type { MenuGroup } from '@bba/core';

/**
 * The payroll area's menu entries (data only, alias `@bba/payroll/menu`): the shell imports this file, never the area's code. V231
 * has one entry in its group "Nómina" (`payroll`, "Nómina y Operación de Guardias"), whose screen is the runs of slice 20d
 * ("Planillas"); the other screens are tabs of that view in V231 and sit at the end of the group under their own ids.
 */
export const PAYROLL_MENU: MenuGroup = {
  id: 'payroll',
  namespace: 'areas/payroll',
  entries: [
    {
      id: 'payroll',
      label: 'payroll.menu.runs',
      icon: 'badge',
      route: '/nomina/planillas',
      permission: 'payroll.read',
      group: 'payroll',
      keywords: 'web.menu.keywords.payroll'
    },
    {
      id: 'labour-files',
      label: 'payroll.menu.files',
      icon: 'badge',
      route: '/nomina/expedientes',
      permission: 'payroll.read',
      group: 'payroll',
      keywords: 'web.menu.keywords.labourFiles'
    },
    // V338 HR-3: the pay changes, file changes and staff documents together (V338's nomCambiosGT), in place of its "Próximamente".
    {
      id: 'payroll-changes',
      label: 'payroll.menu.changes',
      icon: 'swap_horiz',
      route: '/nomina/cambios',
      permission: 'payroll.read',
      group: 'payroll'
    },
    // V338 HR-5: the finiquito draft (V338's nomLiquidacionesGT), in place of its "Próximamente".
    {
      id: 'payroll-settlements',
      label: 'payroll.menu.settlements',
      icon: 'request_quote',
      route: '/nomina/liquidaciones',
      permission: 'payroll.read',
      group: 'payroll',
      keywords: 'web.menu.keywords.payrollSettlements'
    },
    // V338 HR-1: "Altas", "Bajas" and "Suspensiones del IGSS", in place of their "Próximamente"; T-UI's
    // "Proceso" panel lists them (ADR-0028 amendment 1).
    {
      id: 'payroll-hires',
      label: 'payroll.menu.hires',
      icon: 'person_add',
      route: '/nomina/personal/altas',
      permission: 'payroll.read',
      group: 'payroll',
      keywords: 'web.menu.keywords.payrollHires'
    },
    {
      id: 'payroll-terminations',
      label: 'payroll.menu.terminations',
      icon: 'person_off',
      route: '/nomina/personal/bajas',
      permission: 'payroll.read',
      group: 'payroll',
      keywords: 'web.menu.keywords.payrollTerminations'
    },
    {
      id: 'payroll-suspensions',
      label: 'payroll.menu.suspensions',
      icon: 'block',
      route: '/nomina/personal/suspensiones',
      permission: 'payroll.read',
      group: 'payroll',
      keywords: 'web.menu.keywords.payrollSuspensions'
    },
    // V338 HR-2: "Control de personal", the fifth entry of the "Proceso" panel, in place of its "Próximamente"; `payroll.employee` declares and confirms.
    {
      id: 'payroll-staff-control',
      label: 'payroll.menu.staffControl',
      icon: 'fact_check',
      route: '/nomina/personal/control',
      permission: 'payroll.read',
      anyOf: ['payroll.employee'],
      group: 'payroll'
    },
    // UX-38: "Casos retenidos" keeps its own entry (the page's title), the route's gate; its count is a line of "Por atender".
    {
      id: 'payroll-held-cases',
      label: 'payroll.cases.title',
      icon: 'lock',
      route: '/nomina/casos',
      permission: 'payroll.read',
      anyOf: ['payroll.review', 'payroll.approve'],
      group: 'payroll',
      keywords: 'web.menu.keywords.payrollHeldCases'
    },
    // T-PRL P1: the runs waiting for the person (T-UI's id; the run's review needs it), and treasury's batches (group "Tesorería").
    {
      id: 'payroll-approvals',
      label: 'payroll.menu.approvals',
      icon: 'inbox',
      route: '/nomina/autorizaciones',
      permission: 'payroll.read',
      anyOf: ['payroll.review', 'payroll.approve', 'payroll_change.approve'],
      group: 'payroll'
    },
    {
      id: 'payroll-batches',
      label: 'payroll.menu.batches',
      icon: 'payments',
      route: '/nomina/lotes',
      permission: 'payroll.pay',
      anyOf: ['payroll.read'],
      group: 'treasury'
    },
    {
      id: 'legal-rules',
      label: 'payroll.menu.rules',
      icon: 'balance',
      route: '/nomina/reglas',
      permission: 'payroll.read',
      group: 'payroll',
      keywords: 'web.menu.keywords.legalRules'
    },
    {
      id: 'payroll-contributions',
      label: 'payroll.menu.contributions',
      icon: 'payments',
      route: '/nomina/cuotas',
      permission: 'payroll.read',
      anyOf: ['payroll.pay'],
      group: 'payroll',
      keywords: 'web.menu.keywords.payrollContributions'
    },
    {
      id: 'payroll-reports',
      label: 'payroll.menu.reports',
      icon: 'description',
      route: '/nomina/reportes',
      permission: 'payroll.read',
      anyOf: ['payroll.payment_control'],
      group: 'payroll',
      keywords: 'web.menu.keywords.payrollReports'
    },
    // T-PRL P4: the yearly page of the book (UC-PRL-033) and the payroll entries (UC-PRL-024: the journal, filtered to payroll's `PL-`).
    {
      id: 'salary-book',
      label: 'payroll.menu.salaryBook',
      icon: 'menu_book',
      route: '/nomina/libro-de-salarios',
      permission: 'payroll.read',
      group: 'payroll'
    },
    {
      id: 'payroll-entries',
      label: 'payroll.menu.entries',
      icon: 'receipt_long',
      route: '/contabilidad/partidas',
      query: { q: 'PL-' },
      permission: 'journal.read',
      group: 'payroll',
      keywords: 'web.menu.keywords.payrollEntries'
    },
    {
      id: 'attendance',
      label: 'payroll.menu.attendance',
      icon: 'event',
      route: '/nomina/asistencia',
      permission: 'payroll.attendance',
      anyOf: ['payroll.validate'],
      group: 'payroll',
      keywords: 'web.menu.keywords.attendance'
    }
  ]
};
