import { TestBed } from '@angular/core/testing';
import { Router, provideRouter } from '@angular/router';
import { backTarget, originState, readOrigin } from './origin';

describe('the origin a link carries (UX-2)', () => {
  it('round-trips an in-app path and its label', () => {
    expect(readOrigin(originState('/ventas/libro?mes=2026-12', 'Libro de ventas · diciembre 2026'))).toEqual({
      url: '/ventas/libro?mes=2026-12',
      label: 'Libro de ventas · diciembre 2026'
    });
  });

  it('reads nothing from a state that is not an origin, or that leads outside the app', () => {
    expect(readOrigin(null)).toBeNull();
    expect(readOrigin({})).toBeNull();
    expect(readOrigin({ origin: { url: 'https://example.com', label: 'x' } })).toBeNull();
    expect(readOrigin({ origin: { url: '//example.com/a', label: 'x' } })).toBeNull();
    expect(readOrigin({ origin: { url: '/a', label: '  ' } })).toBeNull();
    expect(readOrigin({ origin: { url: 7, label: 'x' } })).toBeNull();
  });

  it('falls back to the parent list on a direct link', () => {
    TestBed.configureTestingModule({ providers: [provideRouter([])] });
    const fallback = { url: '/ventas', label: 'Ventas' };
    expect(backTarget(TestBed.inject(Router), fallback)).toEqual(fallback);
  });
});
