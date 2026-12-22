import { Injectable, inject, signal } from '@angular/core';
import { MatDialog } from '@angular/material/dialog';
import type { StockAdjustmentResponse, StockAdjustmentSummary } from '@bba/api';
import { InvApi } from '@bba/api/inv';
import { errorKey, toApiError } from '@bba/core';
import { ConfirmDialogService, ToastService, dialogSize } from '@bba/ui';
import { firstValueFrom } from 'rxjs';
import { AdjustmentApproveDialog, type ApproveDialogData, type ApproveResult } from './adjustment-approve-dialog';
import { REASON_LENGTH } from './adjustment-rules';

/**
 * The decisions on a pending adjustment, the same from the list (UC-INV-030) and from its page (UC-INV-031): "Aprobar" reads the
 * adjustment now (its lines, the stock and averages now, its version) and opens the approval's dialog (UC-INV-033); "Rechazar" asks
 * a reason of 1 to 500 characters in the confirmation (UC-INV-034). Each sends the version it read as `If-Match`; a 412 says so.
 * The caller gives its `refresh`, the read of what it shows: the buttons stay locked until it ends. Provided by each page, so
 * `acting` is that page's.
 */
@Injectable()
export class AdjustmentDecisions {
  private readonly api = inject(InvApi);
  private readonly dialog = inject(MatDialog);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly toast = inject(ToastService);

  /** The adjustment whose approval is being opened or read again, so its button shows loading and the others wait. */
  readonly acting = signal<string | null>(null);

  /** `refresh` runs when anything changed: approved, or found changed by someone else. */
  async approve(id: string, refresh: () => Promise<unknown>): Promise<void> {
    if (this.acting()) return;
    this.acting.set(id);
    let adjustment: StockAdjustmentResponse;
    try {
      adjustment = await firstValueFrom(this.api.getStockAdjustment({ path: { id } }));
    } catch (error) {
      this.toast.error(errorKey(toApiError(error).code));
      this.acting.set(null);
      return;
    }
    if (adjustment.status !== 'PENDIENTE') {
      this.toast.error(errorKey('INV_ADJUSTMENT_STATUS_INVALID'));
      await this.reread(id, refresh);
      return;
    }
    // Free while the dialog is open: its backdrop covers the page, and the button takes the focus back on "Cancelar".
    this.acting.set(null);
    // Not an ActionLock, which would hold the trigger while the dialog is open and lose the focus given back on "Cancelar".
    // write-lock-ignore: `acting` is set as the dialog starts to close with a result and held until `refresh` ends; "Cancelar" reads nothing.
    const ref = this.dialog.open<AdjustmentApproveDialog, ApproveDialogData, ApproveResult>(AdjustmentApproveDialog, {
      ...dialogSize('lg'),
      data: { adjustment },
      autoFocus: 'first-tabbable'
    });
    // Locked as soon as the close starts, so the button behind is not live while an approved dialog fades out.
    ref.beforeClosed().subscribe((result) => {
      if (result) this.acting.set(id);
    });
    const result = await firstValueFrom(ref.afterClosed());
    if (!result) return;
    if (result === 'conflict') {
      this.toast.error(errorKey('VERSION_CONFLICT'));
      await this.reread(id, refresh);
      return;
    }
    // UC-INV-033 step 9: the entry's number, when the approver reads the journal and the approval posted one (A2: maybe none).
    if (result.entry) this.toast.success('inventory.adjustments.done.approvedEntry', { number: result.number, entry: result.entry.number });
    else this.toast.success('inventory.adjustments.done.approved', { number: result.number });
    await this.reread(id, refresh);
  }

  /** UC-INV-034: the reason, then the rejection inside the confirmation; a refusal is said there. Answers whether it was rejected. */
  async reject(adjustment: Pick<StockAdjustmentSummary, 'id' | 'number' | 'version'>, refresh: () => Promise<unknown>): Promise<boolean> {
    if (this.acting()) return false;
    const done = await firstValueFrom(
      this.confirm.confirm({
        title: 'inventory.adjustments.confirmReject.title',
        message: 'inventory.adjustments.confirmReject.message',
        params: { number: adjustment.number },
        tone: 'warn',
        confirmLabel: 'inventory.adjustments.confirmReject.confirm',
        icon: 'close',
        reason: { label: 'inventory.adjustments.confirmReject.reason', maxLength: REASON_LENGTH },
        refresh,
        action: (reason) =>
          firstValueFrom(
            this.api.rejectStockAdjustment({ path: { id: adjustment.id }, header: { 'If-Match': `"${adjustment.version}"` } }, { reason })
          )
      })
    );
    if (done) this.toast.success('inventory.adjustments.done.rejected', { number: adjustment.number });
    return done;
  }

  private async reread(id: string, refresh: () => Promise<unknown>): Promise<void> {
    this.acting.set(id);
    try {
      await refresh();
    } finally {
      this.acting.set(null);
    }
  }
}
