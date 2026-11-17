import { HttpErrorResponse } from '@angular/common/http';

/** One entry of `fieldErrors` (backend/API_CONVENTIONS.md, section 11). */
export interface ApiFieldError {
  readonly field: string;
  readonly code: string;
  readonly params: Readonly<Record<string, unknown>>;
}

/** A failed request as the web handles it: the API's error envelope, or a code the web gives a failure with no envelope. */
export interface ApiError {
  readonly status: number;
  readonly code: string;
  readonly params: Readonly<Record<string, unknown>>;
  readonly fieldErrors: readonly ApiFieldError[];
  readonly traceId: string | null;
}

/** Codes the web uses for failures that carry no API envelope. Translated in core/i18n like the API's codes. */
export const CLIENT_ERROR_CODES = ['NETWORK_UNAVAILABLE', 'UNKNOWN'] as const;

interface Envelope {
  code?: unknown;
  params?: unknown;
  fieldErrors?: unknown;
  traceId?: unknown;
}

function envelopeOf(body: unknown): Envelope | null {
  // Operations without a JSON success body read the response as text, so their error body arrives as a string.
  if (typeof body === 'string') {
    try {
      return envelopeOf(JSON.parse(body));
    } catch {
      return null;
    }
  }
  return body !== null && typeof body === 'object' ? (body as Envelope) : null;
}

const record = (value: unknown): Record<string, unknown> =>
  value !== null && typeof value === 'object' && !Array.isArray(value) ? (value as Record<string, unknown>) : {};

export function toApiError(error: unknown): ApiError {
  if (!(error instanceof HttpErrorResponse)) {
    return { status: 0, code: 'UNKNOWN', params: {}, fieldErrors: [], traceId: null };
  }
  if (error.status === 0) {
    return { status: 0, code: 'NETWORK_UNAVAILABLE', params: {}, fieldErrors: [], traceId: null };
  }
  const envelope = envelopeOf(error.error);
  const fieldErrors = Array.isArray(envelope?.fieldErrors)
    ? envelope.fieldErrors.map((item) => ({
        field: String(record(item)['field']),
        code: String(record(item)['code']),
        params: record(record(item)['params'])
      }))
    : [];
  return {
    status: error.status,
    code: typeof envelope?.code === 'string' ? envelope.code : 'UNKNOWN',
    params: record(envelope?.params),
    fieldErrors,
    traceId: typeof envelope?.traceId === 'string' ? envelope.traceId : error.headers.get('X-Trace-Id')
  };
}

/** The translation key of an error code; a code with no translation falls back to the generic message (MissingCodeHandler). */
export const errorKey = (code: string): string => `core.errors.${code}`;

/** The translation key of a field error code. */
export const fieldErrorKey = (code: string): string => `core.fieldErrors.${code}`;
