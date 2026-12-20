import { HttpClient, provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { versionedBy } from '@bba/api';
import { ResourceVersions, resourceVersionInterceptor } from './resource-versions';

describe('If-Match from the versions the app has seen (backend/API_CONVENTIONS.md)', () => {
  let http: HttpClient;
  let backend: HttpTestingController;
  let versions: ResourceVersions;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(withInterceptors([resourceVersionInterceptor])), provideHttpClientTesting()]
    });
    http = TestBed.inject(HttpClient);
    backend = TestBed.inject(HttpTestingController);
    versions = TestBed.inject(ResourceVersions);
  });

  afterEach(() => backend.verify());

  const patch = (id: string, options: { headers?: Record<string, string> } = {}) =>
    http.patch(`/api/v1/things/${id}`, {}, { ...options, context: versionedBy(id) });

  it('reads versions from a list and sends the one of the resource being changed', () => {
    http.get('/api/v1/things').subscribe();
    backend.expectOne('/api/v1/things').flush({
      items: [
        { id: 'a', version: 3 },
        { id: 'b', version: 7 }
      ],
      page: { size: 50, hasNext: false }
    });

    patch('b').subscribe();

    expect(backend.expectOne('/api/v1/things/b').request.headers.get('If-Match')).toBe('"7"');
  });

  it('learns the new version from the answer of a change', () => {
    http.get('/api/v1/things/a').subscribe();
    backend.expectOne('/api/v1/things/a').flush({ id: 'a', version: 3 });
    patch('a').subscribe();
    backend.expectOne('/api/v1/things/a').flush({ id: 'a', version: 4 });

    patch('a').subscribe();

    expect(backend.expectOne('/api/v1/things/a').request.headers.get('If-Match')).toBe('"4"');
  });

  it('keeps the highest version seen, since a late answer can be older', () => {
    versions.learn({ id: 'a', version: 5 });
    versions.learn({ items: [{ id: 'a', version: 2 }] });

    expect(versions.get('a')).toBe(5);
  });

  it('sends nothing for a resource it never saw, so the API answers 428', () => {
    patch('unseen').subscribe();

    expect(backend.expectOne('/api/v1/things/unseen').request.headers.has('If-Match')).toBe(false);
  });

  it('leaves a header the caller set alone', () => {
    versions.learn({ id: 'a', version: 9 });

    patch('a', { headers: { 'If-Match': '"2"' } }).subscribe();

    expect(backend.expectOne('/api/v1/things/a').request.headers.get('If-Match')).toBe('"2"');
  });

  it('sends no header when the caller sets it empty, whatever version the app saw (a first save with no resource yet)', () => {
    versions.learn({ id: 'a', version: 9 });

    patch('a', { headers: { 'If-Match': '' } }).subscribe();

    expect(backend.expectOne('/api/v1/things/a').request.headers.has('If-Match')).toBe(false);
  });

  it('sends no header on a request that is not tagged', () => {
    versions.learn({ id: 'a', version: 9 });

    http.patch('/api/v1/other/a', {}).subscribe();

    expect(backend.expectOne('/api/v1/other/a').request.headers.has('If-Match')).toBe(false);
  });

  it('forgets everything when cleared', () => {
    versions.learn({ id: 'a', version: 9 });
    versions.clear();

    expect(versions.get('a')).toBeUndefined();
  });
});
