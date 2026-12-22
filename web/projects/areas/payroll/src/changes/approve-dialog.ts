import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { PayChangeResponse } from '@bba/api';
import { PrlApi } from '@bba/api/prl';
import { errorKey, fieldErrorKey, toApiError } from '@bba/core';
import { ButtonComponent, FieldComponent, MoneyInputComponent, formatDate, formatMoney } from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { missingParameterParams } from '../payroll-rules';
import { CHANGE_LIMITS, typedBackMatches } from './changes-rules';

export interface ApproveDialogData {
  readonly change: PayChangeResponse;
}

/**
 * "Aprobar" a salary change (UC-PRL-053, BR-PRL-042): the approver types the proposed monthly salary again, and it must be the same to
 * the cent; the dialog does not print the amount it asks for. The change's version goes as `If-Match`, a `412` reloads nothing and says so
 * (the next try sends the stored one). Closes with the change as the API answered it, whose `effectiveFrom` may have moved later (A1).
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
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ 'payroll.changes.approve.title' | translate }}</h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        <p class="intro" data-testid="approve-intro">
          {{ 'payroll.changes.approve.intro' | translate: { date: date(change.effectiveFrom), previous: previous() } }}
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
        <bba-button variant="text" [label]="'payroll.dialog.cancel' | translate" [disabled]="saving()" (clicked)="cancel()" />
        <bba-button
          type="submit"
          variant="filled"
          icon="task_alt"
          data-testid="confirm-approve"
          [label]="'payroll.changes.approve.confirm' | translate"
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

  protected readonly change = this.data.change;
  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);
  /** The version the next try sends: the one shown, or the stored one after a `412`. */
  private version = this.change.version;

  protected readonly form = new FormGroup({
    salary: new FormControl<number | null>(null, [Validators.required, Validators.min(1), Validators.max(CHANGE_LIMITS.maxAmount)]),
    note: new FormControl('', { nonNullable: true, validators: [Validators.maxLength(300)] })
  });

  protected date(iso: string): string {
    return formatDate(iso);
  }

  protected previous(): string {
    return this.change.previousAmount === null || this.change.previousAmount === undefined ? '—' : formatMoney(this.change.previousAmount);
  }

  protected cancel(): void {
    if (!this.saving()) this.dialogRef.close();
  }

  protected async save(): Promise<void> {
    if (this.saving()) return;
    this.form.markAllAsTouched();
    if (this.form.invalid) return;
    const salary = this.form.controls.salary.value!;
    if (!typedBackMatches(salary, this.change.amount)) {
      this.failure.set({ key: errorKey('PRL_CHANGE_CONFIRMATION_MISMATCH'), params: {} });
      return;
    }
    this.saving.set(true);
    this.failure.set(null);
    this.dialogRef.disableClose = true;
    try {
      const approved = await firstValueFrom(
        this.api.approvePayChange(
          { path: { id: this.change.id }, header: { 'If-Match': `"${this.version}"` } },
          { salary, note: this.form.controls.note.value.trim() || null }
        )
      );
      this.dialogRef.close(approved);
    } catch (error) {
      const failure = toApiError(error);
      if (failure.code === 'VERSION_CONFLICT') {
        const current = Number(failure.params['current']);
        if (Number.isInteger(current)) this.version = current;
        this.failure.set({ key: 'payroll.changes.conflict', params: {} });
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
