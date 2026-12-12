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
      group: 'payroll'
    },
    {
      id: 'labour-files',
      label: 'payroll.menu.files',
      icon: 'badge',
      route: '/nomina/expedientes',
      permission: 'payroll.read',
      group: 'payroll'
    },
    {
      id: 'legal-rules',
      label: 'payroll.menu.rules',
      icon: 'balance',
      route: '/nomina/reglas',
      permission: 'payroll.read',
      group: 'payroll'
    },
    {
      id: 'payroll-contributions',
      label: 'payroll.menu.contributions',
      icon: 'payments',
      route: '/nomina/cuotas',
      permission: 'payroll.read',
      anyOf: ['payroll.pay'],
      group: 'payroll'
    },
    {
      id: 'payroll-reports',
      label: 'payroll.menu.reports',
      icon: 'description',
      route: '/nomina/reportes',
      permission: 'payroll.read',
      group: 'payroll'
    },
    {
      id: 'attendance',
      label: 'payroll.menu.attendance',
      icon: 'event',
      route: '/nomina/asistencia',
      permission: 'payroll.attendance',
      anyOf: ['payroll.validate'],
      group: 'payroll'
    }
  ]
};
