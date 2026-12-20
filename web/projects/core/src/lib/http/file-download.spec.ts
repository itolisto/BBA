import { HttpErrorResponse, provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { toApiError } from '../errors/api-error';
import { FileDownload, fileNameOf, withTextBody } from './file-download';

describe('fileNameOf', () => {
  it('reads the quoted and the bare form', () => {
    expect(fileNameOf('attachment; filename="balanza-2026-01-2026-11.csv"')).toBe('balanza-2026-01-2026-11.csv');
    expect(fileNameOf('attachment; filename=libro.csv')).toBe('libro.csv');
  });

  it('gives null for no header, no name, or a path', () => {
    expect(fileNameOf(null)).toBeNull();
    expect(fileNameOf('attachment')).toBeNull();
    expect(fileNameOf('attachment; filename="../../etc/passwd"')).toBeNull();
    expect(fileNameOf('attachment; filename="c:\\\\x.csv"')).toBeNull();
  });
});

describe('withTextBody', () => {
  it('turns the Blob of a refused download into the API error', async () => {
    const body = new Blob([JSON.stringify({ code: 'FIN_EXPORT_TOO_LARGE', params: { max: 50000 }, traceId: 't-1' })], {
      type: 'application/json'
    });
    const error = await withTextBody(new HttpErrorResponse({ error: body, status: 422, statusText: 'Unprocessable' }));
    const api = toApiError(error);
    expect(api.status).toBe(422);
    expect(api.code).toBe('FIN_EXPORT_TOO_LARGE');
    expect(api.params).toEqual({ max: 50000 });
    expect(api.traceId).toBe('t-1');
  });

  it('leaves other errors as they are', async () => {
    const plain = new Error('x');
    expect(await withTextBody(plain)).toBe(plain);
    const json = new HttpErrorResponse({ error: { code: 'AUTH_FORBIDDEN' }, status: 403 });
    expect(await withTextBody(json)).toBe(json);
  });
});

describe('FileDownload.post', () => {
  it('sends the body with the query and the asked representation, and a refusal arrives as the API error', async () => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    const files = TestBed.inject(FileDownload);
    const backend = TestBed.inject(HttpTestingController);
    const refused = files.post('/api/v1/x/export', { format: 'xlsx' }, { amount: 1 }, 'application/octet-stream', 'x.xlsx');
    const request = backend.expectOne('/api/v1/x/export?format=xlsx');
    expect(request.request.method).toBe('POST');
    expect(request.request.body).toEqual({ amount: 1 });
    expect(request.request.headers.get('Accept')).toBe('application/octet-stream');
    request.flush(new Blob([JSON.stringify({ code: 'ASO_RATE_UNDEFINED', params: {}, traceId: 't-2' })], { type: 'application/json' }), {
      status: 422,
      statusText: 'Unprocessable'
    });
    const error = toApiError(
      await refused.then(
        () => null,
        (failure: unknown) => failure
      )
    );
    expect(error.status).toBe(422);
    expect(error.code).toBe('ASO_RATE_UNDEFINED');
    backend.verify();
  });
});
