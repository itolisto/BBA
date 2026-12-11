import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { PayrollPeriodResponse } from '@bba/api';
import { PrlApi } from '@bba/api/prl';
import { IdempotencyKey, errorKey, fieldErrorKey, toApiError } from '@bba/core';
import { ButtonComponent, FieldComponent, type SelectOption, SelectComponent, todayInGuatemala } from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { PERIOD_KINDS } from './attendance-rules';

/**
 * "Abrir período" (UC-PRL-047): a pay period by its kind (first or second fortnight, or the month) and its month, the dates set by the
 * API (BR-PRL-021). Opening one that exists answers it: the dialog closes with it either way. The month is typed `AAAA-MM`, the
 * current one by default.
 */
@Component({
  selector: 'bba-open-period-dialog',
  imports: [
    MatDialogTitle,
    MatDialogContent,
    MatDialogActions,
    MatIcon,
    ReactiveFormsModule,
    ButtonComponent,
    FieldComponent,
    SelectComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ 'payroll.attendance.open.title' | translate }}</h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        <p class="text-secondary intro">{{ 'payroll.attendance.open.intro' | translate }}</p>
        <div class="form-stack">
          <bba-select
            data-testid="period-kind"
            [label]="'payroll.attendance.open.kind' | translate"
            [control]="form.controls.kind"
            [options]="kinds"
          />
          <bba-field
            data-testid="period-month"
            name="month"
            [label]="'payroll.attendance.open.month' | translate"
            [hint]="'payroll.attendance.open.monthHint' | translate"
            [control]="form.controls.month"
            [maxLength]="7"
          />
        </div>
        @if (failure(); as failure) {
          <div class="form-error" role="alert" data-testid="open-period-error">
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
          data-testid="save-period"
          [label]="'payroll.attendance.open.save' | translate"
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
export class OpenPeriodDialog {
  private readonly dialogRef = inject<MatDialogRef<OpenPeriodDialog, PayrollPeriodResponse>>(MatDialogRef);
  private readonly api = inject(PrlApi);
  private readonly translate = inject(TranslateService);
  private readonly key = new IdempotencyKey();

  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);
  protected readonly kinds: SelectOption[] = PERIOD_KINDS.map((kind) => ({
    value: kind,
    label: this.translate.instant(`payroll.attendance.kind.${kind}`)
  }));

  protected readonly form = new FormGroup({
    kind: new FormControl<string | null>('Q1', [Validators.required]),
    month: new FormControl(todayInGuatemala().slice(0, 7), {
      nonNullable: true,
      validators: [Validators.required, Validators.pattern(/^\d{4}-(0[1-9]|1[0-2])$/)]
    })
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
      const period = await firstValueFrom(
        this.api.openPayrollPeriod(
          { header: { 'Idempotency-Key': this.key.current() } },
          { kind: v.kind as PayrollPeriodResponse['kind'], month: v.month }
        )
      );
      this.dialogRef.close(period);
    } catch (error) {
      const failure = toApiError(error);
      if (failure.status >= 400 && failure.status < 500 && failure.code !== 'IDEMPOTENCY_IN_PROGRESS') this.key.renew();
      if (failure.fieldErrors.length > 0) {
        for (const field of failure.fieldErrors) {
          const control = this.form.get(field.field);
          control?.setErrors({ server: { key: fieldErrorKey(field.code), params: field.params } });
          control?.markAsTouched();
        }
        this.failure.set({ key: fieldErrorKey(failure.fieldErrors[0].code), params: failure.fieldErrors[0].params });
      } else {
        this.failure.set({ key: errorKey(failure.code), params: failure.params });
      }
      this.saving.set(false);
      this.dialogRef.disableClose = false;
    }
  }
}
