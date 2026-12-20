import type { AbstractControl } from '@angular/forms';
import { errorKey, fieldErrorKey, toApiError } from '@bba/core';

/** A refusal as the dialog shows it: a translation key and the params its text takes. */
export interface Failure {
  readonly key: string;
  readonly params: Record<string, unknown>;
  readonly code: string;
}

/**
 * The refusal of a request as a text for the dialog's error line. A field error of the API (`VALIDATION_FAILED`) also marks its
 * control, so the field shows it; [controls] maps the API's field names to the form's when they differ. The server decides the
 * rule: nothing here re-checks it.
 */
export function failureOf(error: unknown, controlOf: (field: string) => AbstractControl | null = () => null): Failure {
  const failure = toApiError(error);
  for (const field of failure.fieldErrors) {
    const control = controlOf(field.field);
    control?.setErrors({ server: { key: fieldErrorKey(field.code), params: field.params } });
    control?.markAsTouched();
  }
  const first = failure.fieldErrors[0];
  return first
    ? { key: fieldErrorKey(first.code), params: first.params, code: failure.code }
    : { key: errorKey(failure.code), params: failure.params, code: failure.code };
}
