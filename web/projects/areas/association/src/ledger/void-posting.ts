import type { AssociationPostingResponse } from '@bba/api';
import type { AsoApi } from '@bba/api/aso';
import { type ConfirmDialogService, formatDate } from '@bba/ui';
import { firstValueFrom } from 'rxjs';
import { POSTING_REASON_LENGTH } from './posting-rules';

/**
 * "Anular contabilización" (UC-ASO-082) through the shared confirmation with a written reason (destructive-actions.md): the request
 * carries the movement's version on screen as `If-Match`; the entry is reversed and the movement goes back to the queue. The API
 * refuses whoever posted it (`JRN_VOID_BY_AUTHOR`, BR-APR-007), a movement that is not posted (`ASO_NOT_POSTED`) and an entry whose
 * month has closed (`JRN_PERIOD_CLOSED`); a refusal shows in the dialog, which stays open. Once void, the dialog waits for the screen's `refresh`
 * (GEN-10). Answers true once the posting is void.
 */
export function confirmVoidPosting(
  confirm: ConfirmDialogService,
  api: AsoApi,
  movement: AssociationPostingResponse,
  refresh: () => Promise<unknown>
): Promise<boolean> {
  return firstValueFrom(
    confirm.confirm({
      title: 'association.ledger.void.title',
      message: 'association.ledger.void.message',
      params: { number: movement.number, entry: movement.entry?.number ?? '', date: formatDate(movement.date) },
      tone: 'warn',
      confirmLabel: 'association.ledger.void.confirm',
      icon: 'undo',
      reason: { label: 'association.ledger.void.reason', maxLength: POSTING_REASON_LENGTH, singleLine: true },
      refresh,
      action: (reason) =>
        firstValueFrom(
          api.voidAssociationPosting(
            { path: { kind: movement.kind, id: movement.id }, header: { 'If-Match': `"${movement.version}"` } },
            { reason }
          )
        )
    })
  );
}
