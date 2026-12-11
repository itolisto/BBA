import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { LabourFileResponse } from '@bba/api';
import { PrlApi } from '@bba/api/prl';
import { errorKey, fieldErrorKey, toApiError } from '@bba/core';
import {
  ButtonComponent,
  DateInputComponent,
  FieldComponent,
  MoneyInputComponent,
  formatDate,
  formatMoney,
  todayInGuatemala
} from '@bba/ui';
import { TranslatePipe } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { LIMITS } from '../payroll-rules';

export interface SalaryDialogData {
  readonly file: LabourFileResponse;
}

/**
 * "Nuevo salario" (UC-PRL-007): a monthly salary in force from a date, with its reason. The history is never edited; the API checks
 * the date (not before the hire nor the opening salary, not a date already set) and the minimum wage in force on it (E5, E6). The
 * version shown goes as `If-Match`; a `412` says so and the next try sends the stored one. Closes with the file as it stands after.
 */
@Component({
  selector: 'bba-salary-dialog',
  imports: [
    MatDialogTitle,
    MatDialogContent,
    MatDialogActions,
    MatIcon,
    ReactiveFormsModule,
    ButtonComponent,
    DateInputComponent,
    FieldComponent,
    MoneyInputComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ 'payroll.salary.title' | translate }}</h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        <p class="text-secondary intro">{{ 'payroll.salary.intro' | translate }}</p>
        <div class="form-stack">
          <bba-date-input
            data-testid="salary-from"
            name="validFrom"
            [label]="'payroll.salary.validFrom' | translate"
            [control]="form.controls.validFrom"
            [min]="file.hireDate"
          />
          <bba-money-input
            data-testid="salary-amount"
            name="monthlySalary"
            [label]="'payroll.salary.amount' | translate"
            [control]="form.controls.monthlySalary"
          />
          <bba-field
            name="reason"
            [label]="'payroll.salary.reason' | translate"
            [control]="form.controls.reason"
            [maxLength]="limits.reason"
          />
        </div>
        @if (failure(); as failure) {
          <div class="form-error" role="alert" data-testid="salary-error">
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
          data-testid="save-salary"
          [label]="'payroll.salary.save' | translate"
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
export class SalaryDialog {
  private readonly data = inject<SalaryDialogData>(MAT_DIALOG_DATA);
  private readonly dialogRef = inject<MatDialogRef<SalaryDialog, LabourFileResponse>>(MatDialogRef);
  private readonly api = inject(PrlApi);

  protected readonly file = this.data.file;
  protected readonly limits = LIMITS;
  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);
  /** The version the next save sends: the one shown, or the stored one after a `412`. */
  private version = this.file.version;

  protected readonly form = new FormGroup({
    validFrom: new FormControl(todayInGuatemala(), { nonNullable: true, validators: [Validators.required] }),
    monthlySalary: new FormControl<number | null>(this.file.salaryInForce ?? null, [
      Validators.required,
      Validators.min(1),
      Validators.max(LIMITS.maxSalary)
    ]),
    reason: new FormControl('', { nonNullable: true, validators: [Validators.required, Validators.maxLength(LIMITS.reason)] })
  });

  protected cancel(): void {
    if (!this.saving()) this.dialogRef.close();
  }

  protected async save(): Promise<void> {
    if (this.saving()) return;
    this.form.markAllAsTouched();
    if (this.form.invalid) return;
    const v = this.form.getRawValue();
    this.saving.set(true);
    this.failure.set(null);
    this.dialogRef.disableClose = true;
    try {
      const saved = await firstValueFrom(
        this.api.addLabourFileSalary(
          { path: { id: this.file.id }, header: { 'If-Match': `"${this.version}"` } },
          { validFrom: v.validFrom, monthlySalary: v.monthlySalary!, reason: v.reason.trim() }
        )
      );
      this.dialogRef.close(saved);
    } catch (error) {
      const failure = toApiError(error);
      if (failure.code === 'VERSION_CONFLICT') {
        const current = Number(failure.params['current']);
        if (Number.isInteger(current)) this.version = current;
        this.failure.set({ key: 'payroll.dialog.conflict', params: {} });
      } else if (failure.fieldErrors.length > 0) {
        for (const field of failure.fieldErrors) {
          const control = this.form.get(field.field);
          control?.setErrors({ server: { key: fieldErrorKey(field.code), params: field.params } });
          control?.markAsTouched();
        }
        const first = failure.fieldErrors[0];
        this.failure.set({ key: fieldErrorKey(first.code), params: first.params });
      } else if (failure.code === 'PRL_SALARY_BELOW_MINIMUM') {
        this.failure.set({ key: 'payroll.errors.belowMinimum', params: { minimum: formatMoney(Number(failure.params['minimum'])) } });
      } else if (failure.code === 'PRL_LEGAL_PARAMETER_MISSING') {
        this.failure.set({
          key: 'payroll.errors.missingParameter',
          params: { key: failure.params['key'], date: formatDate(String(failure.params['date'] ?? '')) }
        });
      } else {
        this.failure.set({ key: errorKey(failure.code), params: failure.params });
      }
      this.saving.set(false);
      this.dialogRef.disableClose = false;
    }
  }
}
