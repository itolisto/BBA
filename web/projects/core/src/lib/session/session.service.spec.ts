import { safeReturnUrl } from './session.service';

describe('safeReturnUrl', () => {
  it('keeps a path inside the app', () => {
    expect(safeReturnUrl('/contabilidad/plan-de-cuentas?familia=ASSET')).toBe('/contabilidad/plan-de-cuentas?familia=ASSET');
  });

  it.each([undefined, '', 'https://evil.example', '//evil.example', '/\\evil.example', 'javascript:alert(1)', '/ingresar?volver=/x'])(
    'sends %s home',
    (value) => {
      expect(safeReturnUrl(value)).toBe('/');
    }
  );
});
