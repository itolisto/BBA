import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { type AbstractControl, FormControl, FormGroup, ReactiveFormsModule, type ValidationErrors, Validators } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { DucaResponse, ImportFileResponse } from '@bba/api';
import { PurApi } from '@bba/api/pur';
import { IdempotencyKey, errorKey, fieldErrorKey, toApiError } from '@bba/core';
import { ButtonComponent, DateInputComponent, FieldComponent, MoneyInputComponent, formatDate, todayInGuatemala } from '@bba/ui';
import { TranslatePipe } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { DUCA_NUMBER_LENGTH, FIRST_IMPORT_DATE, MAX_IMPORT_AMOUNT, ducaAmountsOk, ducaBody } from '../import-rules';

export interface DucaDialogData {
  readonly file: ImportFileResponse;
}

/**
 * "Registrar DUCA" (UC-PUR-024): the declaration's number, its date, and the DAI and the IVA in quetzales as the declaration states
 * them (together above 0). The rate is the stored one of that date, or of the 7 days before it; the API answers when there is none
 * (`PUR_IMPORT_RATE_MISSING`, with the date) and when the file or the number already has a live DUCA (`PUR_DUCA_EXISTS`, with its
 * reason). One `Idempotency-Key` per intention, renewed after a refusal. Closes with the DUCA recorded.
 */
@Component({
  selector: 'bba-duca-dialog',
  imports: [
    MatDialogTitle,
    MatDialogContent,
    MatDialogActions,
    MatIcon,
    ReactiveFormsModule,
    ButtonComponent,
    FieldComponent,
    DateInputComponent,
    MoneyInputComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ 'purchasing.imports.ducaDialog.title' | translate }}</h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        <p class="text-secondary intro">{{ 'purchasing.imports.ducaDialog.intro' | translate: { number: data.file.number } }}</p>
        <div class="form-stack">
          <div class="pair">
            <bba-field
              data-testid="duca-number"
              [label]="'purchasing.imports.duca.number' | translate"
              [control]="form.controls.ducaNumber"
              [maxLength]="numberLength"
              name="ducaNumber"
            />
            <bba-date-input
              data-testid="duca-date"
              [label]="'purchasing.imports.duca.date' | translate"
              [control]="form.controls.ducaDate"
              [min]="first"
              [max]="today"
              name="ducaDate"
            />
          </div>
          <div class="pair">
            <bba-money-input
              data-testid="duca-dai"
              [label]="'purchasing.imports.duca.dai' | translate"
              [control]="form.controls.dai"
              name="dai"
            />
            <bba-money-input
              data-testid="duca-iva"
              [label]="'purchasing.imports.duca.iva' | translate"
              [control]="form.controls.iva"
              name="iva"
            />
          </div>
          <p class="text-secondary hint">{{ 'purchasing.imports.ducaDialog.hint' | translate }}</p>
        </div>
        @if (failure(); as failure) {
          <div class="form-error" role="alert" data-testid="duca-error">
            <mat-icon aria-hidden="true">error</mat-icon>
            <span>{{ failure.key | translate: failure.params }}</span>
          </div>
        }
      </mat-dialog-content>
      <mat-dialog-actions align="end">
        <bba-button
          variant="text"
          [label]="'purchasing.imports.ducaDialog.cancel' | translate"
          [disabled]="saving()"
          (clicked)="cancel()"
        />
        <bba-button
          type="submit"
          variant="filled"
          icon="receipt_long"
          data-testid="duca-save"
          [label]="'purchasing.imports.ducaDialog.save' | translate"
          [loading]="saving()"
        />
      </mat-dialog-actions>
    </form>
  `,
  styles: `
    @use 'breakpoints' as bp;
    form {
      display: contents;
    }
    .intro,
    .hint {
      margin: 0 0 var(--space-3);
    }
    .pair {
      display: grid;
      grid-template-columns: 1fr 1fr;
      gap: var(--space-3);
      @include bp.down(xs) {
        grid-template-columns: 1fr;
      }
    }
  `
})
export class DucaDialog {
  protected readonly data = inject<DucaDialogData>(MAT_DIALOG_DATA);
  private readonly dialogRef = inject<MatDialogRef<DucaDialog, DucaResponse>>(MatDialogRef);
  private readonly api = inject(PurApi);

  protected readonly today = todayInGuatemala();
  protected readonly first = FIRST_IMPORT_DATE;
  protected readonly numberLength = DUCA_NUMBER_LENGTH;
  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);
  private readonly key = new IdempotencyKey();

  protected readonly form = new FormGroup({
    ducaNumber: new FormControl('', {
      nonNullable: true,
      validators: [Validators.required, notBlank, Validators.maxLength(DUCA_NUMBER_LENGTH)]
    }),
    ducaDate: new FormControl(this.today, { nonNullable: true, validators: [Validators.required, between(FIRST_IMPORT_DATE, this.today)] }),
    dai: new FormControl<number | null>(null, { validators: [amountInRange] }),
    iva: new FormControl<number | null>(null, { validators: [amountInRange] })
  });

  protected cancel(): void {
    if (!this.saving()) this.dialogRef.close();
  }

  protected async save(): Promise<void> {
    if (this.saving()) return;
    this.form.markAllAsTouched();
    if (this.form.invalid) return;
    const value = this.form.getRawValue();
    if (!ducaAmountsOk(value)) {
      // UC-PUR-024 E1: DAI and IVA both 0 is `OUT_OF_RANGE` on the IVA.
      this.form.controls.iva.setErrors({ server: { key: 'purchasing.imports.ducaDialog.amountsZero', params: {} } });
      this.form.controls.iva.markAsTouched();
      return;
    }
    this.saving.set(true);
    this.failure.set(null);
    this.dialogRef.disableClose = true;
    try {
      const saved = await firstValueFrom(
        this.api.recordImportDuca({ path: { id: this.data.file.id }, header: { 'Idempotency-Key': this.key.current() } }, ducaBody(value))
      );
      this.dialogRef.close(saved);
    } catch (error) {
      const failure = toApiError(error);
      if (failure.status >= 400 && failure.status < 500 && failure.code !== 'IDEMPOTENCY_IN_PROGRESS') this.key.renew();
      for (const field of failure.fieldErrors) {
        const control = this.form.get(field.field);
        control?.setErrors({ server: { key: fieldErrorKey(field.code), params: field.params } });
        control?.markAsTouched();
      }
      this.failure.set(this.messageOf(failure.code, failure.params, failure.fieldErrors[0]));
      this.saving.set(false);
      this.dialogRef.disableClose = false;
    }
  }

  /** The refusal's text: the DUCA's own wording where its params say more than the code's (UC-PUR-024 E3, E4). */
  private messageOf(
    code: string,
    params: Record<string, unknown>,
    first: { code: string; params: Record<string, unknown> } | undefined
  ): { key: string; params: Record<string, unknown> } {
    if (first) return { key: fieldErrorKey(first.code), params: first.params };
    if (code === 'PUR_IMPORT_RATE_MISSING' && typeof params['date'] === 'string') {
      return { key: 'purchasing.imports.ducaDialog.rateMissing', params: { date: formatDate(params['date']) } };
    }
    if (code === 'PUR_DUCA_EXISTS' && (params['reason'] === 'FILE' || params['reason'] === 'NUMBER')) {
      return { key: `purchasing.imports.ducaDialog.exists.${String(params['reason'])}`, params: {} };
    }
    return { key: errorKey(code), params };
  }
}

function notBlank(control: AbstractControl<string>): ValidationErrors | null {
  return control.value.trim() === '' ? { required: true } : null;
}

function amountInRange(control: AbstractControl<number | null>): ValidationErrors | null {
  const value = control.value;
  return value === null || (value >= 0 && value <= MAX_IMPORT_AMOUNT)
    ? null
    : { server: { key: 'purchasing.imports.ducaDialog.amountInvalid', params: {} } };
}

function between(min: string, max: string) {
  return (control: AbstractControl<string>): ValidationErrors | null =>
    /^\d{4}-\d{2}-\d{2}$/.test(control.value) && (control.value < min || control.value > max)
      ? { server: { key: 'purchasing.imports.ducaDialog.dateInvalid', params: {} } }
      : null;
}
