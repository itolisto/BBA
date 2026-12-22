import { Injectable, inject } from '@angular/core';
import { MatDialog } from '@angular/material/dialog';
import type { AssociationExceptionResponse } from '@bba/api';
import { AsoApi } from '@bba/api/aso';
import { ConfirmDialogService, ToastService, dialogSize } from '@bba/ui';
import { firstValueFrom } from 'rxjs';
import { EXCEPTION_REVOKE_MAX } from './collections-rules';
import { ExceptionDecideDialog, type ExceptionDecideData } from './exception-dialogs';

type Subject = Pick<AssociationExceptionResponse, 'id' | 'number' | 'loanNumber' | 'version' | 'amount' | 'planned'>;

/** What an action answers: it was made, the exception changed under the screen (`conflict`), or nothing happened. */
export type ExceptionOutcome = 'done' | 'conflict' | 'none';

/**
 * The two decisions on an exception, shared by the loan's page and the queue so both ask the same questions and show the
 * server's refusals the same way: authorise or reject it (UC-ASO-072) and revoke an authorised one (UC-ASO-077). Every write
 * sends the version the screen read as `If-Match`; the route, the bar on the requester and the revocation's codes are the server's.
 * Once something happened the screen's `refresh` is awaited, so the screen does not read again (GEN-10).
 */
@Injectable({ providedIn: 'root' })
export class ExceptionActions {
  private readonly dialog = inject(MatDialog);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly api = inject(AsoApi);
  private readonly toast = inject(ToastService);

  async decide(exception: Subject, refresh: () => Promise<unknown>): Promise<ExceptionOutcome> {
    const result = await firstValueFrom(
      this.dialog
        .open<ExceptionDecideDialog, ExceptionDecideData, AssociationExceptionResponse | 'conflict'>(ExceptionDecideDialog, {
          ...dialogSize('sm'),
          data: { exception },
          autoFocus: 'first-tabbable'
        })
        .afterClosed()
    );
    if (!result) return 'none';
    if (result !== 'conflict') this.toast.success(`association.collections.decide.done.${result.status}`, { number: exception.number });
    await refresh();
    return result === 'conflict' ? 'conflict' : 'done';
  }

  async revoke(exception: Subject, refresh: () => Promise<unknown>): Promise<ExceptionOutcome> {
    const done = await firstValueFrom(
      this.confirm.confirm({
        title: 'association.collections.revoke.title',
        message: 'association.collections.revoke.message',
        warning: 'association.collections.revoke.warning',
        params: { number: exception.number },
        tone: 'warn',
        confirmLabel: 'association.collections.revoke.confirm',
        icon: 'block',
        reason: { label: 'association.collections.revoke.reason', maxLength: EXCEPTION_REVOKE_MAX, singleLine: true },
        refresh,
        action: (reason) =>
          firstValueFrom(
            this.api.revokeAssociationException(
              { path: { id: exception.id }, header: { 'If-Match': `"${exception.version}"` } },
              { reason }
            )
          )
      })
    );
    if (done) this.toast.success('association.collections.revoke.done', { number: exception.number });
    return done ? 'done' : 'none';
  }
}
