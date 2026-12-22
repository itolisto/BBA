import { Component, inject } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { Router, provideRouter } from '@angular/router';
import { RouterTestingHarness } from '@angular/router/testing';
import { ORIGIN_STATE_KEY, type BackTarget, OriginNav, readOrigin } from './origin-nav';

const FALLBACK = { url: '/ventas/cotizaciones', label: 'Cotizaciones' };

let seen: BackTarget | null = null;

@Component({ template: '' })
class RecordPage {
  constructor() {
    seen = inject(OriginNav).back(FALLBACK);
  }
}

@Component({ template: '' })
class ListPage {}

describe('readOrigin', () => {
  it('reads a well-formed origin', () => {
    expect(readOrigin({ [ORIGIN_STATE_KEY]: { url: '/ventas?estado=X', label: ' Facturas ' } })).toEqual({
      url: '/ventas?estado=X',
      label: 'Facturas'
    });
  });

  it.each([
    null,
    undefined,
    'x',
    {},
    { [ORIGIN_STATE_KEY]: null },
    { [ORIGIN_STATE_KEY]: { url: 'https://evil.example', label: 'x' } },
    { [ORIGIN_STATE_KEY]: { url: '//evil.example', label: 'x' } },
    { [ORIGIN_STATE_KEY]: { url: '/\\evil', label: 'x' } },
    { [ORIGIN_STATE_KEY]: { url: '/ingresar', label: 'x' } },
    { [ORIGIN_STATE_KEY]: { url: '/ventas', label: '  ' } },
    { [ORIGIN_STATE_KEY]: { url: '/ventas' } },
    { [ORIGIN_STATE_KEY]: { url: 7, label: 'x' } }
  ])('refuses %j', (state) => {
    expect(readOrigin(state)).toBeNull();
  });
});

describe('OriginNav', () => {
  const setup = () => {
    seen = null;
    TestBed.configureTestingModule({
      providers: [
        provideRouter([
          { path: 'ventas', component: ListPage },
          { path: 'ventas/cotizaciones/:id', component: RecordPage }
        ])
      ]
    });
    return { router: TestBed.inject(Router), origin: TestBed.inject(OriginNav) };
  };
  /** Routed components are built only inside an outlet: the harness renders one. */
  const outlet = () => RouterTestingHarness.create();

  it('has no state to give while the page has no title', async () => {
    const { router, origin } = setup();
    await router.navigateByUrl('/ventas');
    expect(origin.from()).toBeUndefined();
  });

  it('gives the page now showing, with its query and title, as the origin of the page it opens', async () => {
    const { router, origin } = setup();
    await router.navigateByUrl('/ventas?estado=ENVIADA');
    origin.setPageTitle('Facturas de venta');
    expect(origin.from()).toEqual({ [ORIGIN_STATE_KEY]: { url: '/ventas?estado=ENVIADA', label: 'Facturas de venta' } });
  });

  it('offers "back" to the origin the record was opened from, with its filters', async () => {
    const { origin } = setup();
    const harness = await outlet();
    await harness.navigateByUrl('/ventas?estado=ENVIADA');
    origin.setPageTitle('Facturas de venta');
    await origin.open('/ventas/cotizaciones/7');
    expect(seen).toEqual({ url: '/ventas?estado=ENVIADA', label: 'Facturas de venta', fromOrigin: true });
  });

  it('falls back to the parent list on a direct link, whatever an earlier page left in the history', async () => {
    setup();
    const harness = await outlet();
    await harness.navigateByUrl('/ventas/cotizaciones/7');
    expect(seen).toEqual({ ...FALLBACK, fromOrigin: false });
  });

  it('says nothing is the origin of a page reached any other way, and the page when it was sent there', () => {
    const { origin } = setup();
    expect(origin.arrived()).toBeNull();
    history.replaceState({ [ORIGIN_STATE_KEY]: { url: '/ventas?estado=ENVIADA', label: 'Facturas de venta' } }, '');
    try {
      expect(origin.arrived()).toEqual({ url: '/ventas?estado=ENVIADA', label: 'Facturas de venta' });
    } finally {
      history.replaceState(null, '');
    }
  });

  it('reads history.state once the navigation ended (a reload, or the browser back button, restores it)', () => {
    const { origin } = setup();
    // The test router's location is a mock that leaves `history` alone, so the entry the browser would hold is set by hand.
    history.replaceState({ [ORIGIN_STATE_KEY]: { url: '/ventas', label: 'Facturas de venta' } }, '');
    try {
      expect(origin.back(FALLBACK)).toEqual({ url: '/ventas', label: 'Facturas de venta', fromOrigin: true });
    } finally {
      history.replaceState(null, '');
    }
  });
});
