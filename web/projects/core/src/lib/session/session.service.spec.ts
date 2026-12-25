import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import type { MeResponse } from '@bba/api';
import { AuthApi } from '@bba/api/auth';
import { of } from 'rxjs';
import { PageLeave } from '../navigation/page-leave';
import { SessionService, safeReturnUrl } from './session.service';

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

describe('SessionService, a switch made in another tab (UC-AUTH-020)', () => {
  const assign = vi.fn();

  beforeEach(() => {
    assign.mockReset();
    vi.stubGlobal('location', { assign });
    TestBed.configureTestingModule({
      providers: [provideRouter([]), { provide: AuthApi, useValue: { getMe: () => of({ permissions: [] } as unknown as MeResponse) } }]
    });
  });

  afterEach(() => vi.unstubAllGlobals());

  it('TC-AUTH-020-18 releases the page before the reload, so nothing asks', async () => {
    const session = TestBed.inject(SessionService);
    let switched: () => void = () => undefined;
    vi.spyOn(session, 'watchCompanySwitch').mockImplementation((reload) => (switched = reload));
    const release = vi.spyOn(TestBed.inject(PageLeave), 'release');
    await session.start();

    switched();

    expect(assign).toHaveBeenCalledWith('/');
    expect(release.mock.invocationCallOrder[0]).toBeLessThan(assign.mock.invocationCallOrder[0]);
  });
});
