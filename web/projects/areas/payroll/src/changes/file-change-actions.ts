import { Injectable, inject } from '@angular/core';
import { MatDialog } from '@angular/material/dialog';
import type { FileChangeResponse, LabourFileResponse } from '@bba/api';
import { PrlApi } from '@bba/api/prl';
import { ConfirmDialogService, ToastService, dialogSize } from '@bba/ui';
import { TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { FileChangeDialog, type FileChangeDialogData } from '../files/file-change-dialog';
import { CHANGE_LIMITS } from './changes-rules';
import { PayChangeActions } from './change-actions';

/**
 * The decisions on a file-change request, shared by the file's page and "Cambios de sueldo y prestaciones" (UC-PRL-114, UC-PRL-117..119;
 * BR-PRL-077..079): authorise with an optional comment, return or close with a note (required, 3 to 300 characters, not a stock phrase:
 * the API checks it), discard a draft, and complete or correct a request in the dialog. Each answers whether it was done and runs the
 * screen's `refresh` once it is (GEN-10), so the screen does not read again; a refusal (`PRL_REQUEST_STALE`, `PRL_FILE_CHANGE_RUN_LOCKED`, the proposer deciding) shows inside the dialog.
 */
@Injectable({ providedIn: 'root' })
export class FileChangeActions {
  private readonly api = inject(PrlApi);
  private readonly dialog = inject(MatDialog);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  private readonly pay = inject(PayChangeActions);

  async approve(change: FileChangeResponse, refresh: () => Promise<unknown>): Promise<boolean> {
    const done = await this.pay.withComment('payroll.fileChange.approve.title', 'payroll.fileChange.approve.message', this.params(change), {
      action: (note) => this.api.approveFileChange({ path: { id: change.id }, header: { 'If-Match': `"${change.version}"` } }, { note }),
      refresh
    });
    if (done) this.toast.success('payroll.fileChange.done.approved');
    return done;
  }

  async giveBack(change: FileChangeResponse, refresh: () => Promise<unknown>): Promise<boolean> {
    const done = await firstValueFrom(
      this.confirm.confirm({
        title: 'payroll.fileChange.return.title',
        message: 'payroll.fileChange.return.message',
        params: this.params(change),
        confirmLabel: 'payroll.changes.return.confirm',
        icon: 'undo',
        reason: { label: 'payroll.changes.return.reason', maxLength: CHANGE_LIMITS.reason },
        refresh,
        action: (note) =>
          this.api.returnFileChange({ path: { id: change.id }, header: { 'If-Match': `"${change.version}"` } }, { note: note.trim() })
      })
    );
    if (done) this.toast.success('payroll.fileChange.done.returned');
    return done;
  }

  async close(change: FileChangeResponse, refresh: () => Promise<unknown>): Promise<boolean> {
    const done = await firstValueFrom(
      this.confirm.confirm({
        title: 'payroll.fileChange.close.title',
        message: 'payroll.fileChange.close.message',
        params: this.params(change),
        tone: 'warn',
        confirmLabel: 'payroll.changes.reject.confirm',
        icon: 'close',
        reason: { label: 'payroll.changes.reject.reason', maxLength: CHANGE_LIMITS.reason },
        refresh,
        action: (note) =>
          this.api.closeFileChange({ path: { id: change.id }, header: { 'If-Match': `"${change.version}"` } }, { note: note.trim() })
      })
    );
    if (done) this.toast.success('payroll.fileChange.done.closed');
    return done;
  }

  async discard(change: FileChangeResponse, refresh: () => Promise<unknown>): Promise<boolean> {
    const done = await firstValueFrom(
      this.confirm.confirm({
        title: 'payroll.fileChange.discard.title',
        message: 'payroll.fileChange.discard.message',
        params: this.params(change),
        tone: 'warn',
        confirmLabel: 'payroll.changes.discard.confirm',
        icon: 'cancel',
        refresh,
        action: () => this.api.discardFileChange({ path: { id: change.id }, header: { 'If-Match': `"${change.version}"` } })
      })
    );
    if (done) this.toast.success('payroll.fileChange.done.discarded');
    return done;
  }

  /** "Editar": a new request on [file], or the draft or returned request [change] to complete or correct (UC-PRL-113). */
  async edit(file: LabourFileResponse, refresh: () => Promise<unknown>, change?: FileChangeResponse): Promise<FileChangeResponse | null> {
    const saved = await firstValueFrom(
      this.dialog
        .open<FileChangeDialog, FileChangeDialogData, FileChangeResponse>(FileChangeDialog, {
          ...dialogSize('lg'),
          data: { file, change },
          autoFocus: 'first-tabbable'
        })
        .afterClosed()
    );
    if (saved) {
      this.toast.success(saved.status === 'BORRADOR' ? 'payroll.fileChange.done.drafted' : 'payroll.fileChange.done.sent');
      await refresh();
    }
    return saved ?? null;
  }

  private params(change: FileChangeResponse): Record<string, unknown> {
    return {
      employee: change.employeeCode,
      number: change.number,
      scope: this.translate.instant(`payroll.fileChange.scope.${change.scope}`)
    };
  }
}
