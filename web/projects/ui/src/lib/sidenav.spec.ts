import { Component } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { Router, provideRouter } from '@angular/router';
import type { RailGroup, RailGroupId } from '@bba/core';
import { TranslateService, provideTranslateService } from '@ngx-translate/core';
import { SidenavComponent, activeEntry, flatEntries } from './sidenav';

const link = (id: string, route: string, query?: Record<string, string>) => ({
  kind: 'link' as const,
  id,
  label: id,
  icon: 'sell',
  route,
  query
});
const group = (id: RailGroupId, entries: RailGroup['entries']): RailGroup => ({ id, label: id, icon: 'sell', entries });

const groups: RailGroup[] = [
  group('sales', [
    link('invoices', '/ventas'),
    link('receipts', '/ventas/cobros'),
    { kind: 'soon', id: 'quotes', label: 'quotes', icon: 'description' }
  ]),
  group('finance', [link('journal-book', '/reportes/libro-diario')]),
  group('reports', [
    link('journal-book', '/reportes/libro-diario'),
    link('region', '/reportes/resultado', { tipo: 'regions' }),
    link('line', '/reportes/resultado', { tipo: 'business-lines' })
  ])
];

describe('activeEntry', () => {
  it('lights the longest route the path is under, whatever the query and the fragment', () => {
    expect(activeEntry('/ventas/cobros/123?x=1#top', groups)?.id).toBe('receipts');
    expect(activeEntry('/ventas/abc', groups)?.id).toBe('invoices');
    expect(activeEntry('/ventasx', groups)).toBeNull();
  });

  it('lights, among entries of one route, the one whose query the URL holds', () => {
    expect(activeEntry('/reportes/resultado?tipo=business-lines&anio=2026', groups)?.id).toBe('line');
    expect(activeEntry('/reportes/resultado?anio=2026&tipo=regions', groups)?.id).toBe('region');
  });

  it('lights the first entry of the route when no query matches (another kind, or none)', () => {
    expect(activeEntry('/reportes/resultado?tipo=projects', groups)?.id).toBe('region');
    expect(activeEntry('/reportes/resultado', groups)?.id).toBe('region');
  });

  it('never lights a "Próximamente" entry: it has no route', () => {
    expect(activeEntry('/cotizaciones', groups)).toBeNull();
  });

  it('lights an entry listed in two groups in one only: the preferred group, else the first', () => {
    expect(activeEntry('/reportes/libro-diario', groups)).toEqual({ group: 'finance', id: 'journal-book' });
    expect(activeEntry('/reportes/libro-diario', groups, 'reports')).toEqual({ group: 'reports', id: 'journal-book' });
    expect(activeEntry('/reportes/libro-diario', groups, 'sales')).toEqual({ group: 'finance', id: 'journal-book' });
  });

  it('marks the group of a page no entry holds, by the first path segment, with no entry lit (SHELL-09)', () => {
    const assets: RailGroup[] = [group('assets', [link('register', '/activos-fijos/maestro'), link('book', '/activos-fijos/libro')])];
    expect(activeEntry('/activos-fijos/carga-inicial', [...groups, ...assets])).toEqual({ group: 'assets', id: null });
    expect(activeEntry('/otra-cosa/x', [...groups, ...assets])).toBeNull();
  });

  it('keeps the group a record page was opened from when it belongs to another group (SHELL-09)', () => {
    const assets: RailGroup[] = [group('assets', [link('depreciation', '/activos-fijos/depreciacion')])];
    const both = [...groups, ...assets, group('audit', [link('entries', '/contabilidad/partidas')])];
    const from = { group: 'assets' as RailGroupId, id: 'depreciation' };
    expect(activeEntry('/contabilidad/partidas/7', both, null, from)).toEqual(from);
    // The list itself is an entry's own page: the mark moves.
    expect(activeEntry('/contabilidad/partidas', both, null, from)).toEqual({ group: 'audit', id: 'entries' });
    // A direct link has no page before it.
    expect(activeEntry('/contabilidad/partidas/7', both)).toEqual({ group: 'audit', id: 'entries' });
  });

  it('lights the group of the entry chosen even when its page is below the route, a tab, and the previous page was another group', () => {
    const both = [
      group('sales', [link('invoices', '/ventas')]),
      group('receivables', [link('approvals', '/socios/clientes/aprobaciones')])
    ];
    const before = { group: 'sales' as RailGroupId, id: 'invoices' };
    // Reached from a link of another group: the place does not move.
    expect(activeEntry('/socios/clientes/aprobaciones/por-revisar', both, null, before)).toEqual(before);
    // Chosen from the entry's own group panel: the mark moves.
    expect(activeEntry('/socios/clientes/aprobaciones/por-revisar', both, 'receivables', before)).toEqual({
      group: 'receivables',
      id: 'approvals'
    });
  });

  it('lights the entry that lists a path in alsoRoutes, over a shorter route of another group', () => {
    const both = [
      group('sales', [link('invoices', '/ventas')]),
      group('receivables', [{ ...link('receivables', '/ventas/cuentas-por-cobrar'), alsoRoutes: ['/ventas/estado-de-cuenta'] }])
    ];
    expect(activeEntry('/ventas/estado-de-cuenta?cliente=1', both)).toEqual({ group: 'receivables', id: 'receivables' });
    expect(activeEntry('/ventas/abc', both)).toEqual({ group: 'sales', id: 'invoices' });
  });

  it('never lights a heading: it has no route (ADR-0028)', () => {
    const budgets: RailGroup[] = [
      group('reports', [{ kind: 'heading', id: 'preparation', label: 'Preparación' }, link('budgets', '/reportes/presupuestos')])
    ];
    expect(activeEntry('/reportes/presupuestos', budgets)).toEqual({ group: 'reports', id: 'budgets' });
    expect(activeEntry('/preparacion', budgets)).toBeNull();
  });
});

describe('a submenu (ADR-0028 amendment 1)', () => {
  const submenu = {
    kind: 'submenu' as const,
    id: 'process',
    label: 'Proceso',
    icon: 'badge',
    title: 'Procesos',
    back: 'Menú',
    entries: [{ kind: 'soon' as const, id: 'hires', label: 'hires', icon: 'sell' }, link('run', '/nomina/planillas')]
  };
  const payroll: RailGroup[] = [group('payroll', [submenu, link('files', '/nomina/expedientes')])];

  it('lights an entry inside it, in its group, and never the trigger', () => {
    expect(activeEntry('/nomina/planillas/7', payroll)).toEqual({ group: 'payroll', id: 'run' });
    expect(activeEntry('/proceso', payroll)).toBeNull();
  });

  it('lists its entries flat in place of the trigger', () => {
    expect(flatEntries(payroll[0]).map((entry) => entry.id)).toEqual(['hires', 'run', 'files']);
  });
});

@Component({ template: '' })
class BlankPage {}

describe('bba-sidenav: when a navigation closes the open panel', () => {
  const setup = async () => {
    TestBed.configureTestingModule({
      providers: [provideRouter([{ path: '**', component: BlankPage }]), provideTranslateService()]
    });
    const router = TestBed.inject(Router);
    await router.navigateByUrl('/ventas');
    const fixture = TestBed.createComponent(SidenavComponent);
    fixture.componentRef.setInput('company', 'Empresa');
    fixture.componentRef.setInput('groups', groups);
    fixture.detectChanges();
    const head = (): HTMLElement => fixture.nativeElement.querySelector('[data-group="finance"] [data-group-head]');
    const open = async (): Promise<void> => {
      head().click();
      fixture.detectChanges();
      await fixture.whenStable();
    };
    return { router, fixture, head, open };
  };

  it('keeps the panel open when the page only changes its query string (a screen syncing its filters, replaceUrl)', async () => {
    const { router, fixture, head, open } = await setup();
    await open();
    expect(head().getAttribute('aria-expanded')).toBe('true');

    await router.navigateByUrl('/ventas?familia=ASSET&cuenta=1', { replaceUrl: true });
    fixture.detectChanges();
    expect(head().getAttribute('aria-expanded')).toBe('true');
    await router.navigateByUrl('/ventas?familia=ASSET#top', { replaceUrl: true });
    fixture.detectChanges();
    expect(head().getAttribute('aria-expanded')).toBe('true');
  });

  it('closes the panel when the navigation reaches another page', async () => {
    const { router, fixture, head, open } = await setup();
    await open();
    expect(head().getAttribute('aria-expanded')).toBe('true');

    await router.navigateByUrl('/ventas/cobros');
    fixture.detectChanges();
    expect(head().getAttribute('aria-expanded')).toBe('false');
  });
});

describe('bba-sidenav: the search finds an entry by its label or by a keyword (UX-3)', () => {
  const searchable: RailGroup[] = [
    group('finance', [
      { ...link('ledger', '/reportes/libro-mayor'), label: 'Mayor general', keywords: ['kw.ledger'] },
      { ...link('orders', '/compras/ordenes'), label: 'Operaciones de compra', keywords: ['kw.orders', 'Operaciones de compra'] },
      { kind: 'soon', id: 'quotes', label: 'Cotizaciones', icon: 'description' }
    ])
  ];
  const setup = async () => {
    TestBed.configureTestingModule({ providers: [provideRouter([{ path: '**', component: BlankPage }]), provideTranslateService()] });
    const translate = TestBed.inject(TranslateService);
    translate.setTranslation('es', {
      kw: { ledger: 'Libro mayor, cuentas', orders: 'Órdenes de compra, OC, pedidos' },
      'Operaciones de compra': 'Operaciones de compra',
      'Mayor general': 'Mayor general',
      Cotizaciones: 'Cotizaciones'
    });
    translate.use('es');
    const fixture = TestBed.createComponent(SidenavComponent);
    fixture.componentRef.setInput('company', 'Empresa');
    fixture.componentRef.setInput('groups', searchable);
    fixture.detectChanges();
    const search = async (text: string): Promise<string[]> => {
      const input: HTMLInputElement = fixture.nativeElement.querySelector('[data-testid="menu-search"]');
      input.value = text;
      input.dispatchEvent(new Event('input'));
      fixture.detectChanges();
      await fixture.whenStable();
      return Array.from((fixture.nativeElement as HTMLElement).querySelectorAll<HTMLElement>('[data-menu]')).map(
        (item) => item.getAttribute('data-menu') ?? ''
      );
    };
    return { search };
  };

  it('matches the label, ignoring case and accents', async () => {
    const { search } = await setup();
    expect(await search('MAYOR g')).toEqual(['ledger']);
  });

  it("matches a keyword the label does not hold: the page's own title, an acronym, a synonym", async () => {
    const { search } = await setup();
    expect(await search('libro mayor')).toEqual(['ledger']);
    expect(await search('ordenes de compra')).toEqual(['orders']);
    expect(await search('oc')).toEqual(['orders']);
    expect(await search('pedidos')).toEqual(['orders']);
  });

  it('finds nothing for a word that is no label and no keyword', async () => {
    const { search } = await setup();
    expect(await search('kardex')).toEqual([]);
  });
});

describe('bba-sidenav: the count of work waiting (UX-4)', () => {
  it('shows it on the group header, summed, and on the entry; nothing for an entry with none', async () => {
    TestBed.configureTestingModule({ providers: [provideRouter([{ path: '**', component: BlankPage }]), provideTranslateService()] });
    const fixture = TestBed.createComponent(SidenavComponent);
    fixture.componentRef.setInput('company', 'Empresa');
    fixture.componentRef.setInput('groups', [
      group('dashboards', [{ ...link('pending', '/por-atender'), badge: 120 }, link('home', '/tableros/inicio-ejecutivo')]),
      group('sales', [link('invoices', '/ventas')])
    ]);
    fixture.detectChanges();
    const root: HTMLElement = fixture.nativeElement;
    const badges = Array.from(root.querySelectorAll('[data-testid="group-badge"]'));
    expect(badges.map((badge) => badge.textContent?.trim())).toEqual(['99+']);
    root.querySelector<HTMLElement>('[data-group="dashboards"] [data-group-head]')!.click();
    fixture.detectChanges();
    await fixture.whenStable();
    expect(root.querySelector('[data-menu="pending"] [data-testid="menu-badge"]')?.textContent?.trim()).toBe('99+');
    expect(root.querySelector('[data-menu="home"] [data-testid="menu-badge"]')).toBeNull();
  });
});
