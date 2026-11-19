import { HttpErrorResponse } from '@angular/common/http';
import { toApiError } from '../errors/api-error';
import { fileNameOf, withTextBody } from './file-download';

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
