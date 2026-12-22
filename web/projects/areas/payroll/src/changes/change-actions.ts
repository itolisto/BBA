import { Injectable, inject } from '@angular/core';
import { MatDialog } from '@angular/material/dialog';
import type { PayChangeResponse, StaffDocumentResponse } from '@bba/api';
import { PrlApi } from '@bba/api/prl';
import { ConfirmDialogService, ToastService, dialogSize, formatDate } from '@bba/ui';
import { TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { ApproveDialog, type ApproveDialogData } from './approve-dialog';
import { CHANGE_LIMITS } from './changes-rules';
import { CommentDialog, type CommentDialogData } from './comment-dialog';

/**
 * The decisions on a pay change and on a staff document, shared by the file's tabs, "Autorizaciones" and "Cambios de sueldo y
 * prestaciones" (UC-PRL-053, UC-PRL-054, UC-PRL-058, UC-PRL-059, UC-PRL-120..122): each answers whether it was done. The screen
 * gives its `refresh`, the awaited read that brings it up to date, run once the decision is made (a confirmation stays open until
 * it settles, GEN-10); the screen does not read again. A salary is approved in its own dialog (the salary typed back, with an optional comment); any other approval asks for the
 * optional comment; "Devolver" and "Cerrar sin autorizar" ask their note (BR-PRL-079, the API checks it); a draft is discarded after a
 * confirmation. The API decides who may (BR-APR-002, BR-PRL-047); a refusal shows inside the confirmation (`PRL_REQUEST_STALE` too).
 * Each call sends the version the screen holds as `If-Match`.
 */
@Injectable({ providedIn: 'root' })
export class PayChangeActions {
  private readonly api = inject(PrlApi);
  private readonly dialog = inject(MatDialog);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);

  /** UC-PRL-053: a salary types the salary back; any other kind is confirmed. */
  async approveChange(change: PayChangeResponse, refresh: () => Promise<unknown>): Promise<boolean> {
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
      if (approved) {
        this.toast.success('payroll.changes.done.approved');
        await refresh();
      }
      return !!approved;
    }
    const done = await this.withComment('payroll.changes.approve.title', 'payroll.changes.approve.message', this.params(change), {
      action: (note) => this.api.approvePayChange({ path: { id: change.id }, header: { 'If-Match': `"${change.version}"` } }, { note }),
      refresh
    });
    if (done) this.toast.success('payroll.changes.done.approved');
    return done;
  }

  /** The authorisation's optional comment (UC-PRL-053, UC-PRL-117); the request runs in the dialog. */
  async withComment(
    title: string,
    message: string,
    params: Record<string, unknown>,
    request: Pick<CommentDialogData, 'action' | 'refresh'>
  ): Promise<boolean> {
    const done = await firstValueFrom(
      this.dialog
        .open<CommentDialog, CommentDialogData, boolean>(CommentDialog, {
          ...dialogSize('sm'),
          data: { title, message, params, confirmLabel: 'payroll.changes.approve.confirm', ...request },
          autoFocus: 'first-tabbable'
        })
        .afterClosed()
    );
    return done === true;
  }

  /** UC-PRL-054, "Cerrar sin autorizar" (final): the note is required, 3 to 300 characters, and not a stock phrase (BR-PRL-079). */
  async rejectChange(change: PayChangeResponse, refresh: () => Promise<unknown>): Promise<boolean> {
    const done = await firstValueFrom(
      this.confirm.confirm({
        title: 'payroll.changes.reject.title',
        message: 'payroll.changes.reject.message',
        params: this.params(change),
        tone: 'warn',
        confirmLabel: 'payroll.changes.reject.confirm',
        icon: 'close',
        reason: { label: 'payroll.changes.reject.reason', maxLength: CHANGE_LIMITS.reason },
        refresh,
        action: (reason) =>
          this.api.rejectPayChange({ path: { id: change.id }, header: { 'If-Match': `"${change.version}"` } }, { reason: reason.trim() })
      })
    );
    if (done) this.toast.success('payroll.changes.done.rejected');
    return done;
  }

  /** UC-PRL-120: the pay change goes back to its proposer, who corrects it and sends it again; the note is required (BR-PRL-079). */
  async returnChange(change: PayChangeResponse, refresh: () => Promise<unknown>): Promise<boolean> {
    const done = await firstValueFrom(
      this.confirm.confirm({
        title: 'payroll.changes.return.title',
        message: 'payroll.changes.return.message',
        params: this.params(change),
        confirmLabel: 'payroll.changes.return.confirm',
        icon: 'undo',
        reason: { label: 'payroll.changes.return.reason', maxLength: CHANGE_LIMITS.reason },
        refresh,
        action: (note) =>
          this.api.returnPayChange({ path: { id: change.id }, header: { 'If-Match': `"${change.version}"` } }, { note: note.trim() })
      })
    );
    if (done) this.toast.success('payroll.changes.done.returned');
    return done;
  }

  /** UC-PRL-122: a draft is discarded by its proposer. */
  async discardChange(change: PayChangeResponse, refresh: () => Promise<unknown>): Promise<boolean> {
    const done = await firstValueFrom(
      this.confirm.confirm({
        title: 'payroll.changes.discard.title',
        message: 'payroll.changes.discard.message',
        params: this.params(change),
        tone: 'warn',
        confirmLabel: 'payroll.changes.discard.confirm',
        icon: 'cancel',
        refresh,
        action: () => this.api.discardPayChange({ path: { id: change.id }, header: { 'If-Match': `"${change.version}"` } })
      })
    );
    if (done) this.toast.success('payroll.changes.done.discarded');
    return done;
  }

  /** UC-PRL-058. */
  async approveDocument(document: StaffDocumentResponse, refresh: () => Promise<unknown>): Promise<boolean> {
    const done = await firstValueFrom(
      this.confirm.confirm({
        title: 'payroll.documents.approve.title',
        message: 'payroll.documents.approve.message',
        params: this.documentParams(document),
        confirmLabel: 'payroll.documents.approve.confirm',
        icon: 'task_alt',
        refresh,
        action: () => this.api.approveStaffDocument({ path: { id: document.id }, header: { 'If-Match': `"${document.version}"` } })
      })
    );
    if (done) this.toast.success('payroll.documents.done.approved');
    return done;
  }

  /** UC-PRL-059, "Devolver": the recorder corrects the document (UC-PRL-123); allowed whatever the period's state, so it is the way out of a pending one. */
  async rejectDocument(document: StaffDocumentResponse, refresh: () => Promise<unknown>): Promise<boolean> {
    const done = await firstValueFrom(
      this.confirm.confirm({
        title: 'payroll.documents.reject.title',
        message: 'payroll.documents.reject.message',
        params: this.documentParams(document),
        tone: 'warn',
        confirmLabel: 'payroll.documents.reject.confirm',
        icon: 'close',
        reason: { label: 'payroll.documents.reject.reason', maxLength: CHANGE_LIMITS.reason },
        refresh,
        action: (reason) =>
          this.api.rejectStaffDocument(
            { path: { id: document.id }, header: { 'If-Match': `"${document.version}"` } },
            { reason: reason.trim() }
          )
      })
    );
    if (done) this.toast.success('payroll.documents.done.returned');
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
