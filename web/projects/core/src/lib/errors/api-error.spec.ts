import { HttpErrorResponse, HttpHeaders } from '@angular/common/http';
import { toApiError } from './api-error';

describe('toApiError', () => {
  it('reads the envelope', () => {
    const error = new HttpErrorResponse({
      status: 400,
      error: { code: 'VALIDATION_FAILED', params: {}, fieldErrors: [{ field: 'name', code: 'UNKNOWN_FIELD', params: {} }], traceId: 'abc' }
    });
    expect(toApiError(error)).toEqual({
      status: 400,
      code: 'VALIDATION_FAILED',
      params: {},
      fieldErrors: [{ field: 'name', code: 'UNKNOWN_FIELD', params: {} }],
      traceId: 'abc'
    });
  });

  it('reads an envelope that arrived as text', () => {
    const error = new HttpErrorResponse({
      status: 401,
      error: '{"code":"AUTH_SESSION_EXPIRED","params":{},"fieldErrors":[],"traceId":"t"}'
    });
    expect(toApiError(error).code).toBe('AUTH_SESSION_EXPIRED');
  });

  it('gives a network failure its own code', () => {
    expect(toApiError(new HttpErrorResponse({ status: 0 })).code).toBe('NETWORK_UNAVAILABLE');
  });

  it('falls back to UNKNOWN and the trace header when there is no envelope', () => {
    const error = new HttpErrorResponse({ status: 502, error: '<html>', headers: new HttpHeaders({ 'X-Trace-Id': 'tid' }) });
    expect(toApiError(error)).toMatchObject({ code: 'UNKNOWN', traceId: 'tid' });
  });
});
