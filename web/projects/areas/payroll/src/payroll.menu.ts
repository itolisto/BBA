import type { MenuGroup } from '@bba/core';

/**
 * The payroll area's menu entries (data only, alias `@bba/payroll/menu`): the shell imports this file, never the area's code. V231
 * has one entry in its group "Nómina" (`payroll`, the rail's "Próximamente" "Nómina y Operación de Guardias"), whose screen is the
 * runs of slice 20d; until then these screens are tabs of that view in V231 and sit at the end of the group under their own ids, so
 * the "Próximamente" stays for the runs.
 */
export const PAYROLL_MENU: MenuGroup = {
  id: 'payroll',
  namespace: 'areas/payroll',
  entries: [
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
