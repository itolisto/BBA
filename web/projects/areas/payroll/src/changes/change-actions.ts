import { Injectable, inject } from '@angular/core';
import { MatDialog } from '@angular/material/dialog';
import type { PayChangeResponse, StaffDocumentResponse } from '@bba/api';
import { PrlApi } from '@bba/api/prl';
import { ConfirmDialogService, ToastService, dialogSize, formatDate } from '@bba/ui';
import { TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { ApproveDialog, type ApproveDialogData } from './approve-dialog';
import { CHANGE_LIMITS } from './changes-rules';

/**
 * The decisions on a pay change and on a staff document, shared by the file's tabs and by "Autorizaciones" (UC-PRL-053, UC-PRL-054,
 * UC-PRL-058, UC-PRL-059): each answers whether it was done, so the screen reloads. A salary is approved in its own dialog (the salary
 * typed back); everything else asks a confirmation, and a rejection asks its reason. The API decides who may (BR-APR-002, BR-PRL-047);
 * a refusal shows inside the confirmation. Each call sends the version the screen holds as `If-Match`.
 */
@Injectable({ providedIn: 'root' })
export class PayChangeActions {
  private readonly api = inject(PrlApi);
  private readonly dialog = inject(MatDialog);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);

  /** UC-PRL-053: a salary types the salary back; any other kind is confirmed. */
  async approveChange(change: PayChangeResponse): Promise<boolean> {
    if (change.kind === 'SUELDO') {
      const approved = await firstValueFrom(
        this.dialog
          .open<ApproveDialog, ApproveDialogData, PayChangeResponse>(ApproveDialog, {
            ...dialogSize('sm'),
            data: { change },
            autoFocus: 'first-tabbable'
          })
          .afterClosed()
      );
      if (approved) this.toast.success('payroll.changes.done.approved');
      return !!approved;
    }
    const done = await firstValueFrom(
      this.confirm.confirm({
        title: 'payroll.changes.approve.title',
        message: 'payroll.changes.approve.message',
        params: this.params(change),
        confirmLabel: 'payroll.changes.approve.confirm',
        icon: 'task_alt',
        action: () => this.api.approvePayChange({ path: { id: change.id }, header: { 'If-Match': `"${change.version}"` } })
      })
    );
    if (done) this.toast.success('payroll.changes.done.approved');
    return done;
  }

  /** UC-PRL-054: the reason is required (1 to 200 characters, one line). */
  async rejectChange(change: PayChangeResponse): Promise<boolean> {
    const done = await firstValueFrom(
      this.confirm.confirm({
        title: 'payroll.changes.reject.title',
        message: 'payroll.changes.reject.message',
        params: this.params(change),
        tone: 'warn',
        confirmLabel: 'payroll.changes.reject.confirm',
        icon: 'close',
        reason: { label: 'payroll.changes.reject.reason', maxLength: CHANGE_LIMITS.reason, singleLine: true },
        action: (reason) =>
          this.api.rejectPayChange({ path: { id: change.id }, header: { 'If-Match': `"${change.version}"` } }, { reason: reason.trim() })
      })
    );
    if (done) this.toast.success('payroll.changes.done.rejected');
    return done;
  }

  /** UC-PRL-058. */
  async approveDocument(document: StaffDocumentResponse): Promise<boolean> {
    const done = await firstValueFrom(
      this.confirm.confirm({
        title: 'payroll.documents.approve.title',
        message: 'payroll.documents.approve.message',
        params: this.documentParams(document),
        confirmLabel: 'payroll.documents.approve.confirm',
        icon: 'task_alt',
        action: () => this.api.approveStaffDocument({ path: { id: document.id }, header: { 'If-Match': `"${document.version}"` } })
      })
    );
    if (done) this.toast.success('payroll.documents.done.approved');
    return done;
  }

  /** UC-PRL-059: allowed whatever the period's state, so it is the way out of a pending document. */
  async rejectDocument(document: StaffDocumentResponse): Promise<boolean> {
    const done = await firstValueFrom(
      this.confirm.confirm({
        title: 'payroll.documents.reject.title',
        message: 'payroll.documents.reject.message',
        params: this.documentParams(document),
        tone: 'warn',
        confirmLabel: 'payroll.documents.reject.confirm',
        icon: 'close',
        reason: { label: 'payroll.documents.reject.reason', maxLength: CHANGE_LIMITS.reason, singleLine: true },
        action: (reason) =>
          this.api.rejectStaffDocument(
            { path: { id: document.id }, header: { 'If-Match': `"${document.version}"` } },
            { reason: reason.trim() }
          )
      })
    );
    if (done) this.toast.success('payroll.documents.done.rejected');
    return done;
  }

  private params(change: PayChangeResponse): Record<string, unknown> {
    return {
      employee: change.employee.code,
      kind: this.translate.instant(`payroll.changes.kind.${change.kind}`),
      date: formatDate(change.effectiveFrom)
    };
  }

  private documentParams(document: StaffDocumentResponse): Record<string, unknown> {
    return {
      employee: document.employee.code,
      kind: this.translate.instant(`payroll.documents.kind.${document.kind}`),
      from: formatDate(document.dateFrom),
      to: formatDate(document.dateTo)
    };
  }
}
