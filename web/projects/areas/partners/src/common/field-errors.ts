import { fieldErrorKey } from '@bba/core';

/**
 * The translation key of an API field error on a partner's dialog: a NIT already used (`NOT_UNIQUE` on `nit`, BR-SUP-007,
 * BR-CLI-002) reads as the prototype's "Ya existe otro cliente/proveedor con ese NIT." ([nitTakenKey]); any other the generic one.
 */
export function partnerFieldErrorKey(nitTakenKey: string, field: string, code: string): string {
  return field === 'nit' && code === 'NOT_UNIQUE' ? nitTakenKey : fieldErrorKey(code);
}
