import type { MenuGroup } from '@bba/core';
import { activeEntry } from './sidenav';

const groups: MenuGroup[] = [
  {
    id: 'sales',
    namespace: 'areas/sales',
    label: 's',
    entries: [
      { id: 'invoices', label: 'a', icon: 'sell', route: '/ventas', permission: 'sale.read' },
      { id: 'receipts', label: 'b', icon: 'payments', route: '/ventas/cobros', permission: 'receipt.read' }
    ]
  },
  {
    id: 'reporting',
    namespace: 'areas/reporting',
    label: 'r',
    entries: [
      { id: 'region', label: 'c', icon: 'domain', route: '/reportes/resultado', query: { tipo: 'regions' }, permission: 'report.read' },
      { id: 'line', label: 'd', icon: 'folder', route: '/reportes/resultado', query: { tipo: 'business-lines' }, permission: 'report.read' }
    ]
  }
];

describe('activeEntry', () => {
  it('lights the longest route the path is under, whatever the query and the fragment', () => {
    expect(activeEntry('/ventas/cobros/123?x=1#top', groups)).toBe('receipts');
    expect(activeEntry('/ventas/abc', groups)).toBe('invoices');
    expect(activeEntry('/ventasx', groups)).toBeNull();
  });

  it('lights, among entries of one route, the one whose query the URL holds', () => {
    expect(activeEntry('/reportes/resultado?tipo=business-lines&anio=2026', groups)).toBe('line');
    expect(activeEntry('/reportes/resultado?anio=2026&tipo=regions', groups)).toBe('region');
  });

  it('lights the first entry of the route when no query matches (another kind, or none)', () => {
    expect(activeEntry('/reportes/resultado?tipo=projects', groups)).toBe('region');
    expect(activeEntry('/reportes/resultado', groups)).toBe('region');
  });
});
