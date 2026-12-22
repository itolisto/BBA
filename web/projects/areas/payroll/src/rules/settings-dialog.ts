import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { type AbstractControl, FormControl, FormGroup, ReactiveFormsModule, type ValidationErrors, Validators } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { PayrollSettingsResponse } from '@bba/api';
import { PrlApi } from '@bba/api/prl';
import { errorKey, fieldErrorKey, toApiError } from '@bba/core';
import { ButtonComponent, FieldComponent, type SelectOption, SelectComponent, formatInstant } from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { ConflictNotice } from '../conflict/conflict-notice';
import { RecordConflict, conflictRows } from '../conflict/record-conflict';
import { settingsFields, typedSettings } from '../conflict/record-fields';
import { DEFAULT_FREQUENCIES, EMPLOYER_IGSS_MAX, IGSS_PATTERN, LIMITS } from '../payroll-rules';

export interface SettingsDialogData {
  readonly settings: PayrollSettingsResponse;
}

function divisorValidator(control: AbstractControl<string>): ValidationErrors | null {
  const text = control.value.trim();
  if (text === '') return null;
  const n = Number(text);
  return /^\d+$/.test(text) && n >= 1 && n <= LIMITS.maxDivisor
    ? null
    : { server: { key: 'payroll.rules.dialog.divisorInvalid', params: {} } };
}

function employerIgssValidator(control: AbstractControl<string>): ValidationErrors | null {
  const text = control.value.trim();
  return text === '' || IGSS_PATTERN.test(text) ? null : { server: { key: 'core.fieldErrors.INVALID_FORMAT', params: {} } };
}

/**
 * "Editar política" (UC-PRL-041): the hour divisor and the default pay frequency (`QUINCENAL` or `MENSUAL`: `MENSUAL_ANTICIPO` is a
 * file's own, UC-PRL-003). The provision rates left the policy with T-PRL P2 (BR-PRL-029: the provisions are exact fractions). Replaced
 * whole at the version shown (`"0"` while the company never changed them). A `412` reads them again and shows what moved; only
 * "Sobrescribir" writes over it (GEN-11). Closes with the saved settings.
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
    ConflictNotice,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ 'payroll.rules.dialog.title' | translate }}</h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        @if (notice(); as notice) {
          <bba-conflict-notice
            [seq]="notice.seq"
            [tone]="overwriting() ? 'warning' : 'info'"
            [text]="overwriting() ? 'payroll.conflict.changed' : 'payroll.conflict.unchanged'"
            [when]="when()"
            [rows]="rows()"
            [canUseStored]="overwriting()"
            [disabled]="saving()"
            (useStored)="useStored()"
          />
        }
        <p class="text-secondary intro">{{ 'payroll.rules.policyNote' | translate }}</p>
        <div class="form-stack">
          <bba-field
            name="hourDivisor"
            inputMode="numeric"
            [label]="'payroll.rules.settings.hourDivisor' | translate"
            [hint]="'payroll.rules.settings.hourDivisorHint' | translate"
            [control]="form.controls.hourDivisor"
          />
          <bba-field
            data-testid="settings-employer-igss"
            name="employerIgssNumber"
            inputMode="numeric"
            [label]="'payroll.rules.settings.employerIgssNumber' | translate"
            [hint]="'payroll.rules.settings.employerIgssNumberHint' | translate"
            [control]="form.controls.employerIgssNumber"
            [maxLength]="employerIgssMax"
          />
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
          [tone]="overwriting() ? 'warn' : 'default'"
          [label]="(overwriting() ? 'payroll.conflict.overwrite' : 'payroll.dialog.save') | translate"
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
  private readonly text = (key: string, params?: Record<string, unknown>) => this.translate.instant(key, params) as string;

  protected readonly frequencies: SelectOption[] = DEFAULT_FREQUENCIES.map((value) => ({
    value,
    label: this.translate.instant(`payroll.frequency.${value}`) as string
  }));
  protected readonly employerIgssMax = EMPLOYER_IGSS_MAX;
  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);

  protected readonly form = new FormGroup({
    hourDivisor: new FormControl(String(this.data.settings.hourDivisor), {
      nonNullable: true,
      validators: [Validators.required, divisorValidator]
    }),
    defaultFrequency: new FormControl<string | null>(this.data.settings.defaultFrequency, [Validators.required]),
    employerIgssNumber: new FormControl(this.data.settings.employerIgssNumber ?? '', {
      nonNullable: true,
      validators: [employerIgssValidator]
    })
  });

  private readonly fields = (settings: PayrollSettingsResponse) => settingsFields(settings, this.text);
  private readonly conflict = new RecordConflict(this.data.settings, (settings) => settings.version, this.fields);
  private readonly typed = toSignal(this.form.valueChanges);
  protected readonly notice = this.conflict.notice;
  protected readonly overwriting = computed(() => this.notice()?.kind === 'changed');
  protected readonly rows = computed(() => {
    this.typed();
    const notice = this.notice();
    if (!notice) return [];
    const yours = settingsFields(typedSettings(this.form.getRawValue()), this.text);
    return conflictRows(notice.fields, this.fields(this.conflict.stored()), yours);
  });

  protected when(): string | null {
    const at = this.overwriting() ? this.conflict.stored().updatedAt : null;
    return at ? formatInstant(at) : null;
  }

  protected useStored(): void {
    const settings = this.conflict.accept();
    this.failure.set(null);
    this.form.setValue({
      hourDivisor: String(settings.hourDivisor),
      defaultFrequency: settings.defaultFrequency,
      employerIgssNumber: settings.employerIgssNumber ?? ''
    });
  }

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
          { header: { 'If-Match': this.conflict.ifMatch() } },
          {
            hourDivisor: Number(v.hourDivisor.trim()),
            defaultFrequency: v.defaultFrequency as 'QUINCENAL' | 'MENSUAL',
            // UC-PRL-041: the whole body replaces the settings, so the number is always sent (null clears it).
            employerIgssNumber: v.employerIgssNumber.trim() === '' ? null : v.employerIgssNumber.trim()
          }
        )
      );
      this.dialogRef.close(saved);
    } catch (error) {
      const failure = toApiError(error);
      if (failure.code === 'VERSION_CONFLICT') {
        this.failure.set(await this.conflict.refresh(() => firstValueFrom(this.api.getPayrollSettings())));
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
