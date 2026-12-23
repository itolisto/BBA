import type { SavingResponse } from '@bba/api';
import type { AsoApi } from '@bba/api/aso';
import { type ConfirmDialogService, formatDate } from '@bba/ui';
import { firstValueFrom } from 'rxjs';

/** The longest reason the API keeps (UC-ASO-025). */
export const VOID_REASON_LENGTH = 300;

/**
 * "Anular" a savings record (UC-ASO-025) through the shared confirmation with a written reason (destructive-actions.md): the request
 * carries the record's version on screen as `If-Match`; the record stays as `ANULADO` and its number is never reused. The API
 * refuses whoever recorded it (`JRN_VOID_BY_AUTHOR`, BR-APR-007), a posted or void record (`ASO_SAVING_POSTED`) and a void that would
 * take a balance below zero (`ASO_SAVING_BELOW_ZERO`, its date shown as `DD/MM/YYYY`); a refusal shows in the dialog, which stays
 * open. Once void, the dialog waits for the screen's `refresh` (GEN-10). Answers true once the record is void.
 */
export function confirmVoidSaving(
  confirm: ConfirmDialogService,
  api: AsoApi,
  saving: SavingResponse,
  memberName: string,
  refresh: () => Promise<unknown>
): Promise<boolean> {
  return firstValueFrom(
    confirm.confirm({
      title: 'association.savings.void.title',
      message: 'association.savings.void.message',
      params: { number: saving.number, name: memberName, date: formatDate(saving.date) },
      tone: 'warn',
      confirmLabel: 'association.savings.void.confirm',
      icon: 'block',
      reason: { label: 'association.savings.void.reason', maxLength: VOID_REASON_LENGTH },
      refresh,
      action: (reason) =>
        firstValueFrom(api.voidAssociationSaving({ path: { id: saving.id }, header: { 'If-Match': `"${saving.version}"` } }, { reason })),
      errorParams: (error) => ({
        ...error.params,
        ...(typeof error.params['date'] === 'string' ? { date: formatDate(error.params['date']) } : {})
      })
    })
  );
}
