import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { type AbstractControl, FormControl, FormGroup, ReactiveFormsModule, type ValidationErrors, Validators } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { PayrollSettingsResponse } from '@bba/api';
import { PrlApi } from '@bba/api/prl';
import { errorKey, fieldErrorKey, toApiError } from '@bba/core';
import { ButtonComponent, FieldComponent, type SelectOption, SelectComponent } from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { FREQUENCIES, LIMITS, bpText, parseBp } from '../payroll-rules';

export interface SettingsDialogData {
  readonly settings: PayrollSettingsResponse;
}

const RATES = ['aguinaldoBp', 'bono14Bp', 'severanceBp', 'vacationBp'] as const;

function rateValidator(control: AbstractControl<string>): ValidationErrors | null {
  return control.value.trim() === '' || parseBp(control.value) !== null
    ? null
    : { server: { key: 'payroll.rules.dialog.rateInvalid', params: {} } };
}

function divisorValidator(control: AbstractControl<string>): ValidationErrors | null {
  const text = control.value.trim();
  if (text === '') return null;
  const n = Number(text);
  return /^\d+$/.test(text) && n >= 1 && n <= LIMITS.maxDivisor
    ? null
    : { server: { key: 'payroll.rules.dialog.divisorInvalid', params: {} } };
}

/**
 * "Editar política" (UC-PRL-041): the hour divisor, the four provision rates as percentages with two decimals (sent as basis points)
 * and the default pay frequency, replaced whole at the version shown (`"0"` while the company never changed them). A `412` says so
 * and the next try sends the stored version. Closes with the saved settings.
 */
@Component({
  selector: 'bba-settings-dialog',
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
    <h2 mat-dialog-title>{{ 'payroll.rules.dialog.title' | translate }}</h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        <p class="text-secondary intro">{{ 'payroll.rules.policyNote' | translate }}</p>
        <div class="form-stack">
          <bba-field
            name="hourDivisor"
            inputMode="numeric"
            [label]="'payroll.rules.settings.hourDivisor' | translate"
            [hint]="'payroll.rules.settings.hourDivisorHint' | translate"
            [control]="form.controls.hourDivisor"
          />
          @for (rate of rates; track rate) {
            <bba-field
              [name]="rate"
              inputMode="decimal"
              [label]="'payroll.rules.settings.' + rate | translate"
              [hint]="'payroll.rules.settings.rateHint' | translate"
              [control]="form.controls[rate]"
            />
          }
          <bba-select
            data-testid="settings-frequency"
            [label]="'payroll.rules.settings.defaultFrequency' | translate"
            [control]="form.controls.defaultFrequency"
            [options]="frequencies"
          />
        </div>
        @if (failure(); as failure) {
          <div class="form-error" role="alert">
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
          data-testid="save-settings"
          [label]="'payroll.dialog.save' | translate"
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
export class SettingsDialog {
  private readonly data = inject<SettingsDialogData>(MAT_DIALOG_DATA);
  private readonly dialogRef = inject<MatDialogRef<SettingsDialog, PayrollSettingsResponse>>(MatDialogRef);
  private readonly api = inject(PrlApi);
  private readonly translate = inject(TranslateService);

  protected readonly rates = RATES;
  protected readonly frequencies: SelectOption[] = FREQUENCIES.map((value) => ({
    value,
    label: this.translate.instant(`payroll.frequency.${value}`) as string
  }));
  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);
  private version = this.data.settings.version;

  private readonly rate = (bp: number) =>
    new FormControl(bpText(bp), { nonNullable: true, validators: [Validators.required, rateValidator] });
  protected readonly form = new FormGroup({
    hourDivisor: new FormControl(String(this.data.settings.hourDivisor), {
      nonNullable: true,
      validators: [Validators.required, divisorValidator]
    }),
    aguinaldoBp: this.rate(this.data.settings.aguinaldoBp),
    bono14Bp: this.rate(this.data.settings.bono14Bp),
    severanceBp: this.rate(this.data.settings.severanceBp),
    vacationBp: this.rate(this.data.settings.vacationBp),
    defaultFrequency: new FormControl<string | null>(this.data.settings.defaultFrequency, [Validators.required])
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
        this.api.setPayrollSettings(
          { header: { 'If-Match': `"${this.version}"` } },
          {
            hourDivisor: Number(v.hourDivisor.trim()),
            aguinaldoBp: parseBp(v.aguinaldoBp)!,
            bono14Bp: parseBp(v.bono14Bp)!,
            severanceBp: parseBp(v.severanceBp)!,
            vacationBp: parseBp(v.vacationBp)!,
            defaultFrequency: v.defaultFrequency as 'QUINCENAL' | 'MENSUAL'
          }
        )
      );
      this.dialogRef.close(saved);
    } catch (error) {
      const failure = toApiError(error);
      if (failure.code === 'VERSION_CONFLICT') {
        const current = Number(failure.params['current']);
        if (Number.isInteger(current)) this.version = current;
        this.failure.set({ key: 'payroll.rules.dialog.conflict', params: {} });
      } else if (failure.fieldErrors.length > 0) {
        for (const field of failure.fieldErrors) {
          const control = this.form.get(field.field);
          control?.setErrors({ server: { key: fieldErrorKey(field.code), params: field.params } });
          control?.markAsTouched();
        }
        const first = failure.fieldErrors[0];
        this.failure.set({ key: fieldErrorKey(first.code), params: first.params });
      } else {
        this.failure.set({ key: errorKey(failure.code), params: failure.params });
      }
      this.saving.set(false);
      this.dialogRef.disableClose = false;
    }
  }
}
