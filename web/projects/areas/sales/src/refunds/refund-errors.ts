import type { ApiError } from '@bba/core';
import { formatDate, formatMoney } from '@bba/ui';

/**
 * A refusal's params as its text shows them (UC-SAL-060..069; the API sends cents and lists of numbers, never text): `available` as
 * money, the numbers of `receipts`, `notes` and `refunds` as one list, and a `status` in words.
 */
export function refundRefusalParams(
  error: Pick<ApiError, 'code' | 'params'>,
  say: (key: string, raw: string) => string
): Record<string, unknown> {
  const params = { ...error.params } as Record<string, unknown>;
  if (typeof params['available'] === 'number') params['available'] = formatMoney(params['available'] as number);
  for (const name of ['receipts', 'notes', 'refunds']) {
    if (Array.isArray(params[name])) params[name] = (params[name] as unknown[]).join(', ');
  }
  if (typeof params['status'] === 'string') params['status'] = say(`customerRefundStatus.${params['status']}`, params['status'] as string);
  return params;
}

/**
 * UC-SAL-064: an approval refused because the refund's date or bank account no longer serves (`VALIDATION_FAILED` on the field) says so
 * on the page, the dialog only naming a failed validation; null for any other refusal.
 */
export function approvalAdvice(error: Pick<ApiError, 'code' | 'fieldErrors'>): { key: string; params: Record<string, unknown> } | null {
  if (error.code !== 'VALIDATION_FAILED') return null;
  const wrong = error.fieldErrors.find((item) => item.field === 'refundDate' || item.field === 'bankAccountId');
  if (!wrong) return null;
  if (wrong.field === 'bankAccountId') return { key: 'sales.customerRefund.adviceBank', params: {} };
  const min = wrong.params?.['min'];
  return { key: 'sales.customerRefund.adviceDate', params: { min: typeof min === 'string' ? formatDate(min) : '' } };
}
