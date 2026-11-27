import type { ApiError } from '@bba/core';
import type { ConfirmErrorLink } from '@bba/ui';

/**
 * A void refused because its entry is matched in a closed bank reconciliation (`TRE_ENTRY_RECONCILED`, BR-TRE-013): every module's
 * void dialog (a payment, a sale, a receipt, a cash deposit, a bank movement, a manual entry) links the refusal to that month's
 * statement, where a holder of `bank.approve` reopens it (UC-TRE-024). Only a reader of the reconciliation (`bank.read`) gets the
 * link; the others read the refusal's text alone. Any other refusal has no link.
 */
export function reconciledVoidLink(canReadBank: boolean): (error: ApiError) => ConfirmErrorLink | null {
  return (error) => {
    if (error.code !== 'TRE_ENTRY_RECONCILED' || !canReadBank) return null;
    const statementId = error.params['statementId'];
    if (typeof statementId !== 'string' || statementId === '') return null;
    return {
      label: 'core.errorLinks.TRE_ENTRY_RECONCILED',
      params: { month: String(error.params['month'] ?? '').padStart(2, '0'), year: error.params['year'] ?? '' },
      route: ['/tesoreria/conciliacion', statementId]
    };
  };
}

/** The refusal's params as its text reads them: the month with two digits ("11/2026"). */
export function reconciledVoidParams(error: ApiError): Record<string, unknown> {
  return error.code === 'TRE_ENTRY_RECONCILED'
    ? { ...error.params, month: String(error.params['month'] ?? '').padStart(2, '0') }
    : { ...error.params };
}
