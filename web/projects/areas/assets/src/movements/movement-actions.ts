import { Injectable, inject } from '@angular/core';
import type { FixedAssetMovementResponse } from '@bba/api';
import { AstApi } from '@bba/api/ast';
import { ConfirmDialogService, ToastService, formatMoney } from '@bba/ui';
import { TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { LIMITS, paddedMonthParams } from '../asset-rules';

/**
 * The decisions on an asset's movement, shared by "Traslados y bajas" and the asset's page: "Aprobar" (UC-AST-013), "Rechazar" with
 * its reason (UC-AST-014) and "Anular baja" with its reason (UC-AST-015). Each goes through a confirmation that runs the request with
 * the version on screen as `If-Match` and shows a refusal inline; none is optimistic. Each answers the movement as it now is, or null
 * when the user cancelled or the request was refused (the caller reads its list or page again).
 */
@Injectable({ providedIn: 'root' })
export class MovementActions {
  private readonly api = inject(AstApi);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);

  /** UC-AST-013: a transfer moves the asset; a write-off posts its loss today and takes the asset out of the register. */
  async approve(m: FixedAssetMovementResponse): Promise<FixedAssetMovementResponse | null> {
    const writeOff = m.kind === 'BAJA';
    const result: { saved: FixedAssetMovementResponse | null } = { saved: null };
    const done = await firstValueFrom(
      this.confirm.confirm({
        title: writeOff ? 'assets.movement.approve.titleBAJA' : 'assets.movement.approve.titleTRASLADO',
        message: writeOff ? 'assets.movement.approve.messageBAJA' : 'assets.movement.approve.messageTRASLADO',
        ...(writeOff ? { warning: 'assets.movement.approve.warningBAJA' } : {}),
        params: {
          code: m.code,
          asset: `${m.asset.code} ${m.asset.description}`,
          branch: m.to?.branch ? `${m.to.branch.code} ${m.to.branch.name}` : '—',
          costCenter: m.to?.costCenter ? `${m.to.costCenter.code} ${m.to.costCenter.name}` : '—',
          cause: m.writeOff ? this.causeLabel(m.writeOff.cause) : ''
        },
        tone: writeOff ? 'warn' : 'default',
        confirmLabel: 'assets.movement.approve.confirm',
        icon: 'task_alt',
        errorParams: (error) => paddedMonthParams(error.params),
        action: async () => {
          result.saved = await firstValueFrom(
            this.api.approveFixedAssetMovement({ path: { id: m.id }, header: { 'If-Match': `"${m.version}"` } })
          );
        }
      })
    );
    const saved = result.saved;
    if (!done || !saved) return null;
    if (saved.kind === 'BAJA')
      this.toast.success('assets.movement.approve.doneBAJA', {
        entry: saved.writeOff?.entry?.number ?? '—',
        bookValue: formatMoney(saved.writeOff?.bookValue ?? 0)
      });
    else this.toast.success('assets.movement.approve.doneTRASLADO');
    return saved;
  }

  /** UC-AST-014: the movement ends `RECHAZADO` with its reason; nothing else changes. */
  async reject(m: FixedAssetMovementResponse): Promise<FixedAssetMovementResponse | null> {
    const result: { saved: FixedAssetMovementResponse | null } = { saved: null };
    const done = await firstValueFrom(
      this.confirm.confirm({
        title: 'assets.movement.reject.title',
        message: 'assets.movement.reject.message',
        params: { code: m.code, asset: `${m.asset.code} ${m.asset.description}` },
        tone: 'warn',
        confirmLabel: 'assets.movement.reject.confirm',
        icon: 'block',
        reason: { label: 'assets.movement.reject.reason', maxLength: LIMITS.reason },
        action: async (reason) => {
          result.saved = await firstValueFrom(
            this.api.rejectFixedAssetMovement({ path: { id: m.id }, header: { 'If-Match': `"${m.version}"` } }, { reason: reason.trim() })
          );
        }
      })
    );
    if (!done || !result.saved) return null;
    this.toast.success('assets.movement.reject.done');
    return result.saved;
  }

  /** UC-AST-015: the write-off's entry reversed on its own date and the asset `ACTIVO` again. */
  async voidWriteOff(m: FixedAssetMovementResponse): Promise<FixedAssetMovementResponse | null> {
    const result: { saved: FixedAssetMovementResponse | null } = { saved: null };
    const done = await firstValueFrom(
      this.confirm.confirm({
        title: 'assets.movement.void.title',
        message: 'assets.movement.void.message',
        params: {
          code: m.code,
          asset: `${m.asset.code} ${m.asset.description}`,
          cause: m.writeOff ? this.causeLabel(m.writeOff.cause) : '',
          bookValue: formatMoney(m.writeOff?.bookValue ?? 0),
          entry: m.writeOff?.entry?.number ?? '—'
        },
        tone: 'warn',
        confirmLabel: 'assets.movement.void.confirm',
        icon: 'undo',
        reason: { label: 'assets.movement.void.reason', maxLength: LIMITS.reason },
        action: async (reason) => {
          result.saved = await firstValueFrom(
            this.api.voidFixedAssetMovement({ path: { id: m.id }, header: { 'If-Match': `"${m.version}"` } }, { reason: reason.trim() })
          );
        }
      })
    );
    if (!done || !result.saved) return null;
    this.toast.success('assets.movement.void.done');
    return result.saved;
  }

  private causeLabel(cause: string): string {
    const key = `assets.movement.cause.${cause}`;
    const text = this.translate.instant(key) as string;
    return text === key ? cause : text;
  }
}
