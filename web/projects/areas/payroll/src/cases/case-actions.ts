import { Injectable, inject } from '@angular/core';
import { MatDialog } from '@angular/material/dialog';
import type { HeldCaseResponse, PayrollRunResponse } from '@bba/api';
import { PrlApi } from '@bba/api/prl';
import { IdempotencyKey } from '@bba/core';
import { ConfirmDialogService, ToastService, dialogSize } from '@bba/ui';
import { firstValueFrom } from 'rxjs';
import { AnswerCaseDialog, type AnswerDialogData } from './answer-dialog';
import { NOTE_LIMITS } from './cases-rules';

/** What the actions need of a case: its id, version and the employee it names. */
export interface CaseRef {
  readonly id: string;
  readonly version?: number;
  readonly employeeCode: string;
}

/**
 * The actions on a held case, shared by the run's page, "Casos retenidos" and "Autorizaciones" (UC-PRL-075, UC-PRL-076, UC-PRL-077,
 * UC-PRL-078, UC-PRL-079): each answers whether it was done and runs the screen's `refresh` once it is, so the screen does not read
 * again (GEN-10). Gerencia's hold and its question ask a note in the confirmation; the accountant's answer has its own dialog; the
 * release is confirmed and carries one `Idempotency-Key` per held case, kept until that case is released.
 * The API decides who may (BR-PRL-053); a refusal shows inside the confirmation. Each call sends the version the screen holds as `If-Match`.
 */
@Injectable({ providedIn: 'root' })
export class HeldCaseActions {
  private readonly api = inject(PrlApi);
  private readonly dialog = inject(MatDialog);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly toast = inject(ToastService);
  private readonly releaseKeys = new Map<string, IdempotencyKey>();

  /** UC-PRL-075: "Retener a esta persona" with Gerencia's note, on a reviewed run. */
  async mark(
    run: PayrollRunResponse,
    employee: { fileId: string; employeeCode: string },
    refresh: () => Promise<unknown>
  ): Promise<boolean> {
    const done = await firstValueFrom(
      this.confirm.confirm({
        title: 'payroll.cases.mark.title',
        message: 'payroll.cases.mark.message',
        params: { code: employee.employeeCode, number: run.number },
        tone: 'warn',
        confirmLabel: 'payroll.cases.mark.confirm',
        icon: 'front_hand',
        reason: { label: 'payroll.cases.mark.note', maxLength: NOTE_LIMITS.max, singleLine: false },
        refresh,
        action: (note) =>
          this.api.markPayrollHeldCase(
            { path: { id: run.id }, header: { 'If-Match': `"${run.version}"` } },
            { employeeId: employee.fileId, note: note.trim() }
          )
      })
    );
    if (done) this.toast.success('payroll.cases.done.marked');
    return done;
  }

  /** UC-PRL-076: "Quitar la retención", while the run is still reviewed. */
  async remove(item: CaseRef & { version: number }, refresh: () => Promise<unknown>): Promise<boolean> {
    const done = await firstValueFrom(
      this.confirm.confirm({
        title: 'payroll.cases.remove.title',
        message: 'payroll.cases.remove.message',
        params: { code: item.employeeCode },
        confirmLabel: 'payroll.cases.remove.confirm',
        icon: 'undo',
        refresh,
        action: () => this.api.removePayrollHeldCase({ path: { id: item.id }, header: { 'If-Match': `"${item.version}"` } })
      })
    );
    if (done) this.toast.success('payroll.cases.done.removed');
    return done;
  }

  /** UC-PRL-077: "Responder" opens the outcome and note dialog. */
  async answer(held: HeldCaseResponse, refresh: () => Promise<unknown>): Promise<boolean> {
    const answered = await firstValueFrom(
      this.dialog
        .open<AnswerCaseDialog, AnswerDialogData, HeldCaseResponse>(AnswerCaseDialog, {
          ...dialogSize('md'),
          data: { held },
          autoFocus: 'first-tabbable'
        })
        .afterClosed()
    );
    if (answered) {
      this.toast.success('payroll.cases.done.answered');
      await refresh();
    }
    return !!answered;
  }

  /** UC-PRL-078: "Liberar": the outcome is applied and the employee joins a lot. */
  async release(held: HeldCaseResponse, refresh: () => Promise<unknown>): Promise<boolean> {
    const key = this.releaseKey(held.id);
    const done = await firstValueFrom(
      this.confirm.confirm({
        title: 'payroll.cases.release.title',
        message: 'payroll.cases.release.message',
        params: { code: held.employeeCode, run: held.runNumber },
        confirmLabel: 'payroll.cases.release.confirm',
        icon: 'task_alt',
        refresh,
        action: () =>
          this.api.releasePayrollHeldCase({
            path: { id: held.id },
            header: { 'If-Match': `"${held.version}"`, 'Idempotency-Key': key.current() }
          })
      })
    );
    if (done) {
      key.renew();
      this.toast.success('payroll.cases.done.released');
    }
    return done;
  }

  /** UC-PRL-079: "Devolver al contador" with a note. */
  async ask(held: HeldCaseResponse, refresh: () => Promise<unknown>): Promise<boolean> {
    const done = await firstValueFrom(
      this.confirm.confirm({
        title: 'payroll.cases.ask.title',
        message: 'payroll.cases.ask.message',
        params: { code: held.employeeCode, run: held.runNumber },
        tone: 'warn',
        confirmLabel: 'payroll.cases.ask.confirm',
        icon: 'undo',
        reason: { label: 'payroll.cases.ask.note', maxLength: NOTE_LIMITS.max, singleLine: false },
        refresh,
        action: (note) =>
          this.api.askPayrollHeldCase({ path: { id: held.id }, header: { 'If-Match': `"${held.version}"` } }, { note: note.trim() })
      })
    );
    if (done) this.toast.success('payroll.cases.done.asked');
    return done;
  }

  private releaseKey(caseId: string): IdempotencyKey {
    let key = this.releaseKeys.get(caseId);
    if (!key) {
      key = new IdempotencyKey();
      this.releaseKeys.set(caseId, key);
    }
    return key;
  }
}
