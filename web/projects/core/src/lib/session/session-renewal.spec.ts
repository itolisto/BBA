import { HttpClient, provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { firstValueFrom } from 'rxjs';
import { sessionRenewalInterceptor } from './session-renewal';
import { SessionStore } from './session.store';

const unauthenticated = { code: 'AUTH_UNAUTHENTICATED', params: {}, fieldErrors: [], traceId: 't' };

describe('session renewal (UC-AUTH-002)', () => {
  let http: HttpClient;
  let backend: HttpTestingController;

  beforeEach(() => {
    localStorage.clear();
    TestBed.configureTestingModule({
      providers: [provideRouter([]), provideHttpClient(withInterceptors([sessionRenewalInterceptor])), provideHttpClientTesting()]
    });
    http = TestBed.inject(HttpClient);
    backend = TestBed.inject(HttpTestingController);
  });

  afterEach(() => backend.verify());

  it('TC-AUTH-002-09 three requests that get a 401 share one renewal and are repeated', async () => {
    const answers = ['/api/v1/a', '/api/v1/b', '/api/v1/c'].map((url) => firstValueFrom(http.get<string>(url)));
    for (const url of ['/api/v1/a', '/api/v1/b', '/api/v1/c'])
      backend.expectOne(url).flush(unauthenticated, { status: 401, statusText: 'Unauthorized' });
    await Promise.resolve();
    await new Promise((resolve) => setTimeout(resolve));
    backend.expectOne('/api/v1/auth/refresh').flush('', { status: 204, statusText: 'No Content' });
    await new Promise((resolve) => setTimeout(resolve));
    for (const url of ['/api/v1/a', '/api/v1/b', '/api/v1/c']) backend.expectOne(url).flush(`ok ${url}`);
    expect(await Promise.all(answers)).toEqual(['ok /api/v1/a', 'ok /api/v1/b', 'ok /api/v1/c']);
  });

  it('renews for a download too, whose 401 carries the envelope as a Blob', async () => {
    const file = firstValueFrom(http.get('/api/v1/reports/journal-book', { responseType: 'blob' }));
    const envelope = new Blob([JSON.stringify(unauthenticated)], { type: 'application/json' });
    backend.expectOne('/api/v1/reports/journal-book').flush(envelope, { status: 401, statusText: 'Unauthorized' });
    // The Blob is read, then the renewal starts.
    for (let turn = 0; turn < 5; turn++) await new Promise((resolve) => setTimeout(resolve));
    backend.expectOne('/api/v1/auth/refresh').flush('', { status: 204, statusText: 'No Content' });
    await new Promise((resolve) => setTimeout(resolve));
    backend.expectOne('/api/v1/reports/journal-book').flush(new Blob(['a,b'], { type: 'text/csv' }));
    expect((await file).size).toBe(3);
  });

  it('does not renew for a download refused for another reason', async () => {
    const file = firstValueFrom(http.get('/api/v1/reports/journal-book', { responseType: 'blob' }));
    const envelope = new Blob([JSON.stringify({ ...unauthenticated, code: 'AUTH_SESSION_EXPIRED' })], { type: 'application/json' });
    backend.expectOne('/api/v1/reports/journal-book').flush(envelope, { status: 401, statusText: 'Unauthorized' });
    await expect(file).rejects.toMatchObject({ status: 401 });
  });

  it('does not renew for a sign-in call or another 401 code', async () => {
    const signIn = firstValueFrom(http.post('/api/v1/auth/sign-in', {}));
    backend
      .expectOne('/api/v1/auth/sign-in')
      .flush({ ...unauthenticated, code: 'AUTH_INVALID_CREDENTIALS' }, { status: 401, statusText: 'Unauthorized' });
    await expect(signIn).rejects.toMatchObject({ status: 401 });
    const expired = firstValueFrom(http.get('/api/v1/x'));
    backend.expectOne('/api/v1/x').flush({ ...unauthenticated, code: 'AUTH_SESSION_EXPIRED' }, { status: 401, statusText: 'Unauthorized' });
    await expect(expired).rejects.toMatchObject({ status: 401 });
  });

  it('gives the original 401 back and drops the user when the renewal is refused', async () => {
    const store = TestBed.inject(SessionStore);
    store.signedIn({ permissions: ['account.read'] } as never);
    const answer = firstValueFrom(http.get('/api/v1/x'));
    backend.expectOne('/api/v1/x').flush(unauthenticated, { status: 401, statusText: 'Unauthorized' });
    await new Promise((resolve) => setTimeout(resolve));
    backend
      .expectOne('/api/v1/auth/refresh')
      .flush({ ...unauthenticated, code: 'AUTH_SESSION_EXPIRED' }, { status: 401, statusText: 'Unauthorized' });
    await expect(answer).rejects.toMatchObject({ status: 401 });
    expect(store.status()).toBe('signedOut');
  });

  it('repeats a second 401 only once', async () => {
    const answer = firstValueFrom(http.get('/api/v1/x'));
    backend.expectOne('/api/v1/x').flush(unauthenticated, { status: 401, statusText: 'Unauthorized' });
    await new Promise((resolve) => setTimeout(resolve));
    backend.expectOne('/api/v1/auth/refresh').flush('', { status: 204, statusText: 'No Content' });
    await new Promise((resolve) => setTimeout(resolve));
    backend.expectOne('/api/v1/x').flush(unauthenticated, { status: 401, statusText: 'Unauthorized' });
    await expect(answer).rejects.toMatchObject({ status: 401 });
  });
});
