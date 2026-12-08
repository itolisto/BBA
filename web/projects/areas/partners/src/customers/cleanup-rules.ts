import type { ApiError } from '@bba/core';

/** UC-CLI-014 (BR-CLI-015): the reason's length, one line. */
export const CLEANUP_REASON_MIN = 5;
export const CLEANUP_REASON_MAX = 200;

/** UC-CLI-014 E3: the customers `CLI_CLEANUP_REFUSED` names, by code, with why (`HAS_BALANCE` or `STATUS`); empty for any other error. */
export function cleanupRefusals(error: ApiError): ReadonlyMap<string, string> {
  if (error.code !== 'CLI_CLEANUP_REFUSED' || !Array.isArray(error.params['customers'])) return new Map();
  return new Map(
    (error.params['customers'] as { code?: unknown; reason?: unknown }[])
      .filter((item) => typeof item.code === 'string' && typeof item.reason === 'string')
      .map((item) => [item.code as string, item.reason as string])
  );
}
