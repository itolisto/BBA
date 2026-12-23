import { Injectable, inject, signal } from '@angular/core';
import type { TransferDetailResponse } from '@bba/api';
import { InvApi } from '@bba/api/inv';
import { errorKey, toApiError } from '@bba/core';
import { ConfirmDialogService, ToastService, formatQuantity } from '@bba/ui';
import { TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { linesSummary } from './transfer-rules';

const REASON_LENGTH = 500;

/**
 * The decisions on a pending transfer, the same from the list (UC-INV-008) and from its page (UC-INV-044): "Autorizar" reads the
 * transfer now (its lines, its version) and confirms with its lines named (UC-INV-010); "Rechazar" asks a reason of 1 to 500
 * characters in the confirmation and decides the whole transfer (UC-INV-011). Each sends the version it read as `If-Match`.
 * The caller gives its `refresh`, the read of what it shows: the buttons stay locked until it ends. Provided by each page, so
 * `acting` is that page's.
 */
@Injectable()
export class TransferDecisions {
  private readonly api = inject(InvApi);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);

  /** The transfer whose decision is under way, so its button shows loading and the others wait. */
  readonly acting = signal<string | null>(null);

  /** `refresh` runs when anything changed: authorised, refused, or found changed by someone else. */
  async approve(id: string, refresh: () => Promise<unknown>): Promise<void> {
    if (this.acting()) return;
    this.acting.set(id);
    try {
      let transfer: TransferDetailResponse;
      try {
        transfer = await firstValueFrom(this.api.getStockTransfer({ path: { id } }));
      } catch (error) {
        this.toast.error(errorKey(toApiError(error).code));
        return;
      }
      if (transfer.status !== 'PENDIENTE') {
        this.toast.error(errorKey('INV_TRANSFER_STATUS_INVALID'));
        await refresh();
        return;
      }
      const lines = linesSummary(
        transfer.lines.map((line) => ({
          text: `${line.product.code} ${line.product.name}: ${formatQuantity(line.quantity)} ${line.product.unit}`
        })),
        (count) => this.translate.instant('inventory.transfers.confirm.approve.more', { count }) as string
      );
      const confirmed = await firstValueFrom(
        this.confirm.confirm({
          title: 'inventory.transfers.confirm.approve.title',
          message: 'inventory.transfers.confirm.approve.message',
          params: {
            number: transfer.number,
            lines,
            origin: `${transfer.origin.code} ${transfer.origin.name}`,
            destination: `${transfer.destination.code} ${transfer.destination.name}`
          },
          confirmLabel: 'inventory.transfers.confirm.approve.confirm',
          icon: 'check'
        })
      );
      if (!confirmed) return;
      try {
        await firstValueFrom(this.api.approveStockTransfer({ path: { id }, header: { 'If-Match': `"${transfer.version}"` } }));
        this.toast.success('inventory.transfers.done.approved', { number: transfer.number });
      } catch (error) {
        const failure = toApiError(error);
        if (failure.code === 'INV_INSUFFICIENT_STOCK') {
          // The first short line is named; the refusal's figures are said with it (the confirmation has no params for it).
          this.toast.error('inventory.transfers.insufficient', {
            product: failure.params['product'] ?? '',
            branch: failure.params['branch'] ?? transfer.origin.code,
            available: formatQuantity(Number(failure.params['available'] ?? 0)),
            requested: formatQuantity(Number(failure.params['requested'] ?? 0))
          });
        } else {
          this.toast.error(errorKey(failure.code), failure.params);
        }
      }
      await refresh();
    } finally {
      this.acting.set(null);
    }
  }

  /** UC-INV-011: the reason, then the rejection inside the confirmation; a refusal is said there. Answers whether it was rejected. */
  async reject(transfer: { id: string; number: string; version: number }, refresh: () => Promise<unknown>): Promise<boolean> {
    if (this.acting()) return false;
    const done = await firstValueFrom(
      this.confirm.confirm({
        title: 'inventory.transfers.confirm.reject.title',
        message: 'inventory.transfers.confirm.reject.message',
        params: { number: transfer.number },
        tone: 'warn',
        confirmLabel: 'inventory.transfers.confirm.reject.confirm',
        icon: 'close',
        reason: { label: 'inventory.transfers.confirm.reject.reason', maxLength: REASON_LENGTH },
        refresh,
        action: (reason) =>
          firstValueFrom(
            this.api.rejectStockTransfer({ path: { id: transfer.id }, header: { 'If-Match': `"${transfer.version}"` } }, { reason })
          )
      })
    );
    if (done) this.toast.success('inventory.transfers.done.rejected', { number: transfer.number });
    return done;
  }
}
