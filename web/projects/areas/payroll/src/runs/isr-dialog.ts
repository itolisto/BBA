import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { RunIsrEntryResponse } from '@bba/api';
import { PrlApi } from '@bba/api/prl';
import { errorKey, fieldErrorKey, toApiError } from '@bba/core';
import { ButtonComponent, FieldComponent, MoneyInputComponent, type SelectOption, SelectComponent, formatMoney } from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { DEDUCTION_LIMITS, type IsrMode, isrBody } from './deduction-rules';

export interface IsrDialogData {
  readonly runId: string;
  readonly runVersion: number;
  readonly code: string;
  readonly employeeId: string;
  /** The ISR line the last computation holds for the employee (the rule's figure, or the typed one once it was saved). */
  readonly isrNow: number;
  /** The entry the run stores for the employee (UC-PRL-127), if any. */
  readonly saved: RunIsrEntryResponse | null;
}

/**
 * "ISR del mes" of one employee of the draft settlement (UC-PRL-089, BR-PRL-061): the ISR the run withholds when the operator, not the
 * rule, sets it. `OPERADOR` takes the amount (0 allowed) and its reference; `AUTOMATICO` goes back to the rule. A labour file whose method
 * is `OPERADOR` needs this entry in every settlement before it is sent.
 */
@Component({
  selector: 'bba-isr-dialog',
  imports: [
    MatDialogTitle,
    MatDialogContent,
    MatDialogActions,
    MatIcon,
    ReactiveFormsModule,
    ButtonComponent,
    FieldComponent,
    MoneyInputComponent,
    SelectComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ 'payroll.runs.isr.dialog.title' | translate: { code: data.code } }}</h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        <p class="text-secondary intro" data-testid="isr-intro">
          {{ 'payroll.runs.isr.dialog.intro' | translate: { amount: money(data.isrNow) } }}
          @if (data.saved?.estimated !== null && data.saved?.estimated !== undefined) {
            <span data-testid="isr-estimated">
              {{ 'payroll.runs.isr.dialog.estimated' | translate: { amount: money(data.saved!.estimated!) } }}
            </span>
          }
        </p>
        <div class="form-stack">
          <bba-select
            data-testid="isr-mode"
            [label]="'payroll.runs.isr.mode' | translate"
            [control]="form.controls.mode"
            [options]="modeOptions"
          />
          @if (form.controls.mode.value === 'OPERADOR') {
            <bba-money-input
              data-testid="isr-amount"
              name="isrAmount"
              [label]="'payroll.runs.isr.amount' | translate"
              [hint]="'payroll.runs.isr.dialog.amountHint' | translate"
              [control]="form.controls.amount"
            />
            <bba-field
              data-testid="isr-reference"
              name="isrReference"
              [label]="'payroll.runs.isr.reference' | translate"
              [hint]="'payroll.runs.isr.dialog.referenceHint' | translate"
              [control]="form.controls.reference"
              [maxLength]="limits.isrTextMax"
            />
          }
        </div>
        @if (failure(); as failure) {
          <div class="form-error" role="alert" data-testid="isr-error">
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
          data-testid="save-isr"
          [label]="'payroll.runs.isr.dialog.save' | translate"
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
export class IsrDialog {
  protected readonly data = inject<IsrDialogData>(MAT_DIALOG_DATA);
  private readonly dialogRef = inject<MatDialogRef<IsrDialog, RunIsrEntryResponse | undefined>>(MatDialogRef);
  private readonly api = inject(PrlApi);
  private readonly translate = inject(TranslateService);

  protected readonly limits = DEDUCTION_LIMITS;
  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);
  private version = this.data.runVersion;

  protected readonly modeOptions: SelectOption[] = (['OPERADOR', 'AUTOMATICO'] as IsrMode[]).map((mode) => ({
    value: mode,
    label: this.translate.instant(`payroll.runs.isr.modes.${mode}`)
  }));

  private readonly start = this.data.saved;
  protected readonly form = new FormGroup({
    mode: new FormControl<string | null>(this.start?.mode ?? 'OPERADOR'),
    amount: new FormControl<number | null>(this.start ? (this.start.amount ?? null) : this.data.isrNow),
    reference: new FormControl(this.start?.reference ?? '', { nonNullable: true })
  });

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  protected cancel(): void {
    if (!this.saving()) this.dialogRef.close();
  }

  protected async save(): Promise<void> {
    if (this.saving()) return;
    const controls = this.form.controls;
    const result = isrBody({
      mode: (controls.mode.value as IsrMode | null) ?? 'OPERADOR',
      amount: controls.amount.value,
      reference: controls.reference.value
    });
    if ('problem' in result) {
      const key = `payroll.runs.isr.dialog.problem.${result.problem}`;
      controls[result.field].setErrors({ server: { key, params: {} } });
      controls[result.field].markAsTouched();
      this.failure.set({ key, params: {} });
      return;
    }
    this.saving.set(true);
    this.failure.set(null);
    this.dialogRef.disableClose = true;
    try {
      const saved = await firstValueFrom(
        this.api.saveRunIsrEntry(
          { path: { id: this.data.runId, employeeId: this.data.employeeId }, header: { 'If-Match': `"${this.version}"` } },
          result.body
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
