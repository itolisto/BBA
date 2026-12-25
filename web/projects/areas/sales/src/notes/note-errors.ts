import type { ApiError } from '@bba/core';
import { formatDate, formatMoney, formatQuantity } from '@bba/ui';

/** What turns a code into words: the area's own labels, the raw code when there is none. */
export type Say = (key: string, raw: string) => string;

/**
 * A refusal's params as its text shows them (the API sends cents, thousandths and ISO dates, never text): `available` and `open`
 * as money (as thousandths of units for `SAL_SALE_NOTE_RETURN_ABOVE_SOLD`), `deadline` and `until` as dates, and the codes of a
 * `reason` (`SAL_SALE_NOTE_NOT_ALLOWED`, `SAL_SALE_NOTE_REFUND_NOT_ALLOWED`, `SAL_FEE_MOVEMENT_INVALID`) and of a `status` in words; the numbers of `refunds` (`SAL_HAS_REFUNDS`) in one line.
 */
export function noteRefusalParams(error: Pick<ApiError, 'code' | 'params'>, say: Say): Record<string, unknown> {
  const params = { ...error.params } as Record<string, unknown>;
  for (const name of ['available', 'open', 'balance', 'amount', 'collected']) {
    if (typeof params[name] === 'number') {
      params[name] =
        name === 'available' && error.code === 'SAL_SALE_NOTE_RETURN_ABOVE_SOLD'
          ? formatQuantity(params[name] as number)
          : formatMoney(params[name] as number);
    }
  }
  for (const name of ['deadline', 'until']) {
    if (typeof params[name] === 'string' && /^\d{4}-\d{2}-\d{2}$/.test(params[name] as string))
      params[name] = formatDate(params[name] as string);
  }
  if (typeof params['reason'] === 'string') params['reason'] = say(`noteRefusal.${params['reason']}`, params['reason'] as string);
  if (typeof params['status'] === 'string') {
    const prefix = error.code.startsWith('SAL_CUSTOMER_NOTE') ? 'customerNoteStatus' : 'saleNoteStatus';
    params['status'] = say(`${prefix}.${params['status']}`, params['status'] as string);
  }
  if (Array.isArray(params['refunds'])) params['refunds'] = (params['refunds'] as unknown[]).join(', ');
  return params;
}
