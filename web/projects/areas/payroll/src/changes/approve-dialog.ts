import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { PayChangeResponse } from '@bba/api';
import { PrlApi } from '@bba/api/prl';
import { errorKey, fieldErrorKey, toApiError } from '@bba/core';
import { ButtonComponent, FieldComponent, MoneyInputComponent, ReasonComponent, formatDate, formatInstant, formatMoney } from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { ConflictNotice } from '../conflict/conflict-notice';
import { RecordConflict, changedFields, conflictRows } from '../conflict/record-conflict';
import { changeFields } from '../conflict/record-fields';
import { missingParameterParams } from '../payroll-rules';
import { CHANGE_LIMITS, typedBackMatches } from './changes-rules';

export interface ApproveDialogData {
  readonly change: PayChangeResponse;
}

/**
 * "Aprobar" a salary change (UC-PRL-053, BR-PRL-042): the approver types the proposed monthly salary again, and it must be the same to
 * the cent; the dialog does not print the amount it asks for. The change's version goes as `If-Match`. A `412`, or a change that left
 * `PENDIENTE`, reads it again, lists what moved (the amounts included) and clears the typed salary: the approver decides again, never an
 * overwrite (GEN-11). Closes with the change as the API answered it, whose `effectiveFrom` may have moved later (A1).
 */
@Component({
  selector: 'bba-approve-dialog',
  imports: [
    MatDialogTitle,
    MatDialogContent,
    MatDialogActions,
    MatIcon,
    ReactiveFormsModule,
    ButtonComponent,
    FieldComponent,
    MoneyInputComponent,
    ReasonComponent,
    ConflictNotice,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ 'payroll.changes.approve.title' | translate }}</h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        @if (notice(); as notice) {
          <bba-conflict-notice
            [seq]="notice.seq"
            [text]="blocked()?.text ?? (rows().length > 0 ? 'payroll.conflict.decide' : 'payroll.conflict.decideSame')"
            [params]="blocked()?.params ?? {}"
            [when]="when()"
            [rows]="rows()"
            firstHeader="payroll.conflict.before"
            secondHeader="payroll.conflict.now"
          />
        }
        <p class="intro" data-testid="approve-intro">
          {{ 'payroll.changes.approve.intro' | translate: { date: date(change().effectiveFrom), previous: previous() } }}
        </p>
        <bba-money-input
          data-testid="approve-salary"
          name="salary"
          [label]="'payroll.changes.approve.salary' | translate"
          [hint]="'payroll.changes.approve.hint' | translate"
          [control]="form.controls.salary"
        />
        <bba-field
          name="note"
          data-testid="approve-comment"
          [multiline]="true"
          [label]="'payroll.requests.comment' | translate"
          [hint]="'payroll.requests.commentHint' | translate"
          [control]="form.controls.note"
          [maxLength]="300"
        />
        @if (failure(); as failure) {
          <div class="form-error" role="alert" data-testid="approve-error">
            <mat-icon aria-hidden="true">error</mat-icon>
            <span>{{ failure.key | translate: failure.params }}</span>
          </div>
        }
      </mat-dialog-content>
      <mat-dialog-actions align="end">
        <bba-reason data-testid="approve-blocked" [text]="blocked()?.reason ?? null" />
        <bba-button variant="text" [label]="'payroll.dialog.cancel' | translate" [disabled]="saving()" (clicked)="cancel()" />
        <bba-button
          type="submit"
          variant="filled"
          icon="task_alt"
          data-testid="confirm-approve"
          [label]="'payroll.changes.approve.confirm' | translate"
          [disabled]="blocked() !== null"
          [loading]="saving()"
        />
      </mat-dialog-actions>
    </form>
  `,
  styles: `
    form {
      display: contents;
    }
    .intro {
      margin: 0 0 var(--space-3);
    }
  `
})
export class ApproveDialog {
  private readonly translate = inject(TranslateService);
  private readonly data = inject<ApproveDialogData>(MAT_DIALOG_DATA);
  private readonly dialogRef = inject<MatDialogRef<ApproveDialog, PayChangeResponse>>(MatDialogRef);
  private readonly api = inject(PrlApi);

  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);
  private readonly text = (key: string, params?: Record<string, unknown>) => this.translate.instant(key, params) as string;
  private readonly fields = (change: PayChangeResponse) => changeFields(change, this.text);
  private readonly conflict = new RecordConflict(this.data.change, (change) => change.version, this.fields);
  /** The change as last read. */
  protected readonly change = computed(() => this.conflict.stored());
  protected readonly notice = this.conflict.notice;
  /** What moved since the record shown before the last refusal. */
  protected readonly rows = computed(() => {
    if (!this.notice()) return [];
    const before = this.fields(this.conflict.before());
    const now = this.fields(this.conflict.stored());
    return conflictRows(changedFields(before, now), before, now);
  });
  /** The file's status when the server refused it as not active. */
  private readonly inactive = signal<string | null>(null);
  /** Why the change can no longer be approved, or null. */
  protected readonly blocked = computed(() => {
    const status = this.change().status;
    if (status !== 'PENDIENTE') {
      return {
        text: 'payroll.conflict.changeClosed',
        params: { status: this.text(`payroll.decision.${status}`) },
        reason: 'payroll.conflict.changeClosedReason'
      };
    }
    const file = this.inactive();
    return file === null
      ? null
      : { text: 'payroll.conflict.inactive', params: { status: file }, reason: 'payroll.conflict.inactiveReason' };
  });

  protected readonly form = new FormGroup({
    salary: new FormControl<number | null>(null, [Validators.required, Validators.min(1), Validators.max(CHANGE_LIMITS.maxAmount)]),
    note: new FormControl('', { nonNullable: true, validators: [Validators.maxLength(300)] })
  });

  protected date(iso: string): string {
    return formatDate(iso);
  }

  protected previous(): string {
    const amount = this.change().previousAmount;
    return amount === null || amount === undefined ? '—' : formatMoney(amount);
  }

  protected when(): string | null {
    const at = this.change().resolvedAt;
    return at ? formatInstant(at) : null;
  }

  /** The record as it stands now, found among the employee's changes. */
  private async read(): Promise<PayChangeResponse | null> {
    for (let page = 1; ; page++) {
      const answer = await firstValueFrom(this.api.listPayChanges({ query: { employeeId: this.data.change.employeeId, page, size: 100 } }));
      const found = answer.items.find((change) => change.id === this.data.change.id);
      if (found) return found;
      if (!answer.page.hasNext) return null;
    }
  }

  protected cancel(): void {
    if (!this.saving()) this.dialogRef.close();
  }

  protected async save(): Promise<void> {
    if (this.saving() || this.blocked()) return;
    this.form.markAllAsTouched();
    if (this.form.invalid) return;
    const salary = this.form.controls.salary.value!;
    if (!typedBackMatches(salary, this.change().amount)) {
      this.failure.set({ key: errorKey('PRL_CHANGE_CONFIRMATION_MISMATCH'), params: {} });
      return;
    }
    this.saving.set(true);
    this.failure.set(null);
    this.dialogRef.disableClose = true;
    try {
      const approved = await firstValueFrom(
        this.api.approvePayChange(
          { path: { id: this.data.change.id }, header: { 'If-Match': this.conflict.ifMatch() } },
          { salary, note: this.form.controls.note.value.trim() || null }
        )
      );
      this.dialogRef.close(approved);
    } catch (error) {
      const failure = toApiError(error);
      if (['VERSION_CONFLICT', 'PRL_CHANGE_STATUS_INVALID', 'PRL_EMPLOYEE_NOT_ACTIVE'].includes(failure.code)) {
        const unread = await this.conflict.refresh(() => this.read());
        this.failure.set(unread);
        if (!unread) {
          this.form.controls.salary.reset(null);
          if (failure.code === 'PRL_EMPLOYEE_NOT_ACTIVE')
            this.inactive.set(this.text(`payroll.status.${String(failure.params['status'])}`));
        }
      } else if (failure.fieldErrors.length > 0) {
        const first = failure.fieldErrors[0];
        this.failure.set({ key: fieldErrorKey(first.code), params: first.params });
      } else if (failure.code === 'PRL_SALARY_BELOW_MINIMUM') {
        this.failure.set({ key: 'payroll.errors.belowMinimum', params: { minimum: formatMoney(Number(failure.params['minimum'])) } });
      } else if (failure.code === 'PRL_LEGAL_PARAMETER_MISSING') {
        this.failure.set({
          key: 'payroll.errors.missingParameter',
          params: missingParameterParams(this.translate, failure.params)
        });
      } else if (failure.code === 'PRL_CHANGE_DATE_INVALID') {
        this.failure.set({ key: `payroll.changes.dateReason.${String(failure.params['reason'] ?? '')}`, params: {} });
      } else {
        this.failure.set({ key: errorKey(failure.code), params: failure.params });
      }
      this.saving.set(false);
      this.dialogRef.disableClose = false;
    }
  }
}
