import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import { FormArray, FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { PayrollPeriodResponse, PayrollRunResponse } from '@bba/api';
import { PrlApi } from '@bba/api/prl';
import { IdempotencyKey, errorKey, fieldErrorKey, toApiError } from '@bba/core';
import { ButtonComponent, FieldComponent, MoneyInputComponent, type SelectOption, SelectComponent } from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { PREPARABLE_KINDS } from './runs-rules';

/**
 * "Preparar planilla" (UC-PRL-017): a validated period and the run's kind. An `ORDINARIA` run computes the period's labour files; a
 * `COMPLEMENTARIA` one pays the adjustments typed here, a positive amount and a reason per labour file (BR-PRL-030). The frequency is the
 * period's (a fortnight is `QUINCENAL`, a month `MENSUAL`). Closes with the run created, or the existing one the API answers again.
 */
@Component({
  selector: 'bba-prepare-run-dialog',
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
    <h2 mat-dialog-title>{{ 'payroll.runs.prepare.title' | translate }}</h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        <p class="text-secondary intro">{{ 'payroll.runs.prepare.intro' | translate }}</p>
        <div class="form-stack">
          <bba-select
            data-testid="run-period"
            [label]="'payroll.runs.prepare.period' | translate"
            [control]="form.controls.periodId"
            [options]="periodOptions()"
          />
          <bba-select
            data-testid="run-kind"
            [label]="'payroll.runs.prepare.kind' | translate"
            [control]="form.controls.kind"
            [options]="kindOptions"
          />
          @if (form.controls.kind.value === 'COMPLEMENTARIA') {
            <p class="text-secondary">{{ 'payroll.runs.prepare.adjustmentsHint' | translate }}</p>
            @for (row of adjustments.controls; track row; let i = $index) {
              <div class="adjustment" [formGroup]="row" data-testid="adjustment-row">
                <bba-select
                  [label]="'payroll.runs.prepare.file' | translate"
                  [control]="row.controls.employeeId"
                  [options]="fileOptions()"
                />
                <bba-money-input name="amount" [label]="'payroll.runs.prepare.amount' | translate" [control]="row.controls.amount" />
                <bba-field
                  name="reason"
                  [label]="'payroll.runs.prepare.reason' | translate"
                  [control]="row.controls.reason"
                  [maxLength]="200"
                />
                <bba-button
                  variant="text"
                  icon="close"
                  [label]="'payroll.runs.prepare.removeAdjustment' | translate"
                  (clicked)="removeAdjustment(i)"
                />
              </div>
            }
            <bba-button
              variant="outlined"
              icon="add"
              data-testid="add-adjustment"
              [label]="'payroll.runs.prepare.addAdjustment' | translate"
              (clicked)="addAdjustment()"
            />
          }
        </div>
        @if (failure(); as failure) {
          <div class="form-error" role="alert" data-testid="prepare-run-error">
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
          data-testid="save-run"
          [label]="'payroll.runs.prepare.save' | translate"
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
    .adjustment {
      display: flex;
      flex-direction: column;
      gap: var(--space-2);
      padding: var(--space-3);
      border: 1px solid var(--border);
      border-radius: var(--radius-md);
    }
  `
})
export class PrepareRunDialog implements OnInit {
  private readonly dialogRef = inject<MatDialogRef<PrepareRunDialog, PayrollRunResponse>>(MatDialogRef);
  private readonly api = inject(PrlApi);
  private readonly translate = inject(TranslateService);
  private readonly key = new IdempotencyKey();

  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);
  protected readonly periodOptions = signal<SelectOption[]>([]);
  protected readonly fileOptions = signal<SelectOption[]>([]);
  private periods: PayrollPeriodResponse[] = [];

  protected readonly kindOptions: SelectOption[] = PREPARABLE_KINDS.map((kind) => ({
    value: kind,
    label: this.translate.instant(`payroll.runs.kind.${kind}`)
  }));

  protected readonly form = new FormGroup({
    periodId: new FormControl<string | null>(null, [Validators.required]),
    kind: new FormControl<string | null>('ORDINARIA', [Validators.required]),
    adjustments: new FormArray<FormGroup<AdjustmentControls>>([])
  });

  protected get adjustments(): FormArray<FormGroup<AdjustmentControls>> {
    return this.form.controls.adjustments;
  }

  async ngOnInit(): Promise<void> {
    try {
      const list = await firstValueFrom(this.api.listPayrollPeriods({ query: { size: 200, noveltyStatus: ['VALIDADO'] } }));
      this.periods = list.items;
      this.periodOptions.set(
        list.items.map((period) => ({
          value: period.id,
          label: this.translate.instant('payroll.runs.prepare.periodLabel', {
            kind: this.translate.instant(`payroll.attendance.kind.${period.kind}`),
            month: this.translate.instant(`payroll.attendance.month.${Number(period.month.split('-')[1])}`),
            year: period.month.split('-')[0]
          })
        }))
      );
      const files = await firstValueFrom(this.api.listLabourFiles({ query: { size: 200, status: ['ACTIVO'] } }));
      this.fileOptions.set(
        files.items.map((file) => ({ value: file.id, label: `${file.employeeCode} ${file.employee.name ?? ''}`.trim() }))
      );
    } catch (error) {
      const failure = toApiError(error);
      this.failure.set({ key: errorKey(failure.code), params: failure.params });
    }
  }

  protected addAdjustment(): void {
    this.adjustments.push(
      new FormGroup<AdjustmentControls>({
        employeeId: new FormControl<string | null>(null, [Validators.required]),
        amount: new FormControl<number | null>(null, [Validators.required, Validators.min(1)]),
        reason: new FormControl('', { nonNullable: true, validators: [Validators.required] })
      })
    );
  }

  protected removeAdjustment(index: number): void {
    this.adjustments.removeAt(index);
  }

  protected cancel(): void {
    if (!this.saving()) this.dialogRef.close();
  }

  protected async save(): Promise<void> {
    if (this.saving()) return;
    this.form.markAllAsTouched();
    const complementary = this.form.controls.kind.value === 'COMPLEMENTARIA';
    if (this.form.controls.periodId.invalid || this.form.controls.kind.invalid) return;
    if (complementary && (this.adjustments.length === 0 || this.adjustments.invalid)) return;
    const period = this.periods.find((candidate) => candidate.id === this.form.controls.periodId.value);
    if (!period) return;
    this.saving.set(true);
    this.failure.set(null);
    this.dialogRef.disableClose = true;
    try {
      const run = await firstValueFrom(
        this.api.preparePayrollRun(
          { header: { 'Idempotency-Key': this.key.current() } },
          {
            periodId: period.id,
            kind: this.form.controls.kind.value as 'ORDINARIA' | 'COMPLEMENTARIA',
            frequency: period.kind === 'MES' ? 'MENSUAL' : 'QUINCENAL',
            ...(complementary
              ? {
                  adjustments: this.adjustments.controls.map((row) => ({
                    employeeId: row.controls.employeeId.value as string,
                    amount: row.controls.amount.value as number,
                    reason: row.controls.reason.value.trim()
                  }))
                }
              : {})
          }
        )
      );
      this.dialogRef.close(run);
    } catch (error) {
      const failure = toApiError(error);
      if (failure.status >= 400 && failure.status < 500 && failure.code !== 'IDEMPOTENCY_IN_PROGRESS') this.key.renew();
      if (failure.fieldErrors.length > 0) {
        this.failure.set({ key: fieldErrorKey(failure.fieldErrors[0].code), params: failure.fieldErrors[0].params });
      } else {
        this.failure.set({ key: errorKey(failure.code), params: failure.params });
      }
      this.saving.set(false);
      this.dialogRef.disableClose = false;
    }
  }
}

interface AdjustmentControls {
  employeeId: FormControl<string | null>;
  amount: FormControl<number | null>;
  reason: FormControl<string>;
}
