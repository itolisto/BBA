import { Injectable, inject } from '@angular/core';
import type { MovementItem } from '@bba/api';
import { PrlApi } from '@bba/api/prl';
import { ConfirmDialogService, ToastService } from '@bba/ui';
import { firstValueFrom } from 'rxjs';

/** The reason a withdrawal takes: 3 to 300 characters (UC-PRL-105; the API refuses a stock phrase, `PRL_DECISION_NOTE_INVALID`). */
export const WITHDRAW_REASON_MAX = 300;

/**
 * "Retirar" and "Descartar" (UC-PRL-105, BR-PRL-071): a registered movement is withdrawn with a written reason (its Alta's file turns
 * "Alta retirada"); a draft is discarded after a confirmation. The request runs inside the confirmation, so a refusal (the run left its
 * draft, another person's movement, a version that moved) shows there and the dialog stays open. The confirmation waits for the
 * screen's `refresh` (GEN-10). Each answers whether it was done.
 */
@Injectable({ providedIn: 'root' })
export class MovementActions {
  private readonly api = inject(PrlApi);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly toast = inject(ToastService);

  async withdraw(movement: Pick<MovementItem, 'id' | 'number' | 'version'>, refresh: () => Promise<unknown>): Promise<boolean> {
    const done = await firstValueFrom(
      this.confirm.confirm({
        title: 'payroll.movements.withdraw.title',
        message: 'payroll.movements.withdraw.message',
        params: { number: movement.number },
        tone: 'warn',
        confirmLabel: 'payroll.movements.withdraw.confirm',
        icon: 'undo',
        reason: { label: 'payroll.movements.withdraw.reason', maxLength: WITHDRAW_REASON_MAX },
        refresh,
        action: (reason) =>
          this.api.withdrawMovement(
            { path: { id: movement.id }, header: { 'If-Match': `"${movement.version}"` } },
            { reason: reason.trim() }
          )
      })
    );
    if (done) this.toast.success('payroll.movements.done.withdrawn', { number: movement.number });
    return done;
  }

  async discard(movement: Pick<MovementItem, 'id' | 'number' | 'version'>, refresh: () => Promise<unknown>): Promise<boolean> {
    const done = await firstValueFrom(
      this.confirm.confirm({
        title: 'payroll.movements.discard.title',
        message: 'payroll.movements.discard.message',
        params: { number: movement.number },
        tone: 'warn',
        confirmLabel: 'payroll.movements.discard.confirm',
        icon: 'cancel',
        refresh,
        action: () => this.api.withdrawMovement({ path: { id: movement.id }, header: { 'If-Match': `"${movement.version}"` } }, {})
      })
    );
    if (done) this.toast.success('payroll.movements.done.discarded', { number: movement.number });
    return done;
  }
}
