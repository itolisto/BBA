import type { EstablishmentResponse } from '@bba/api';

/** UC-ORG-002's lengths (BR-ORG-002): the names, the fiscal address and the DTE email. */
export const NAME_LENGTH = 200;
export const ADDRESS_LENGTH = 300;
export const EMAIL_LENGTH = 254;
/** UC-ORG-003's name length (BR-ORG-003). */
export const ESTABLISHMENT_NAME_LENGTH = 120;

/** An establishment's code as SAT gives it: a whole number from 1 to 999 (BR-ORG-003), typed without leading zeros or signs. */
export function establishmentCodeIsValid(text: string): boolean {
  if (!/^[1-9]\d{0,2}$/.test(text)) return false;
  const code = Number(text);
  return code >= 1 && code <= 999;
}

/** The lowest code no establishment of the company holds, proposed for a new one; null when all 999 are taken. */
export function nextEstablishmentCode(establishments: readonly Pick<EstablishmentResponse, 'code'>[]): number | null {
  const used = new Set(establishments.map((item) => item.code));
  for (let code = 1; code <= 999; code++) if (!used.has(code)) return code;
  return null;
}
