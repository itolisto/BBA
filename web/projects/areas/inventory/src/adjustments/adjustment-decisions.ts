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
 * a reason of 1 to 500 characters in the confirmation (UC-INV-034). Each sends the version it read as `If-Match`; a 412 says so and
 * the caller reloads. Provided by each page, so `acting` is that page's.
 */
@Injectable()
export class AdjustmentDecisions {
  private readonly api = inject(InvApi);
  private readonly dialog = inject(MatDialog);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly toast = inject(ToastService);

  /** The adjustment whose approval is being opened, so its button shows loading and the others wait. */
  readonly acting = signal<string | null>(null);

  /** Answers whether anything changed (approved, or found changed by someone else), so the caller reloads. */
  async approve(id: string): Promise<boolean> {
    if (this.acting()) return false;
    this.acting.set(id);
    let adjustment: StockAdjustmentResponse;
    try {
      adjustment = await firstValueFrom(this.api.getStockAdjustment({ path: { id } }));
    } catch (error) {
      this.toast.error(errorKey(toApiError(error).code));
      return false;
    } finally {
      this.acting.set(null);
    }
    if (adjustment.status !== 'PENDIENTE') {
      this.toast.error(errorKey('INV_ADJUSTMENT_STATUS_INVALID'));
      return true;
    }
    const result = await firstValueFrom(
      this.dialog
        .open<AdjustmentApproveDialog, ApproveDialogData, ApproveResult>(AdjustmentApproveDialog, {
          // Opened from a navy-workspace screen (ADR-0024, 1i): the navy look.
          ...dialogSize('lg', { look: 'navy' }),
          data: { adjustment },
          autoFocus: 'first-tabbable'
        })
        .afterClosed()
    );
    if (!result) return false;
    if (result === 'conflict') {
      this.toast.error(errorKey('VERSION_CONFLICT'));
      return true;
    }
    // UC-INV-033 step 9: the entry's number, when the approver reads the journal and the approval posted one (A2: maybe none).
    if (result.entry) this.toast.success('inventory.adjustments.done.approvedEntry', { number: result.number, entry: result.entry.number });
    else this.toast.success('inventory.adjustments.done.approved', { number: result.number });
    return true;
  }

  /** UC-INV-034: the reason, then the rejection inside the confirmation; a refusal is said there. */
  async reject(adjustment: Pick<StockAdjustmentSummary, 'id' | 'number' | 'version'>): Promise<boolean> {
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
        action: (reason) =>
          firstValueFrom(
            this.api.rejectStockAdjustment({ path: { id: adjustment.id }, header: { 'If-Match': `"${adjustment.version}"` } }, { reason })
          )
      })
    );
    if (done) this.toast.success('inventory.adjustments.done.rejected', { number: adjustment.number });
    return done;
  }
}
