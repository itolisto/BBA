import { ChangeDetectionStrategy, Component, OnInit, computed, inject, signal } from '@angular/core';
import { takeUntilDestroyed, toSignal } from '@angular/core/rxjs-interop';
import { FormArray, FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { PayrollPeriodResponse, PayrollRunResponse } from '@bba/api';
import { PrlApi } from '@bba/api/prl';
import { IdempotencyKey, errorKey, fieldErrorKey, toApiError } from '@bba/core';
import { ButtonComponent, CheckboxComponent, FieldComponent, MoneyInputComponent, type SelectOption, SelectComponent } from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import {
  AGUINALDO_PARTS,
  type AguinaldoPart,
  MONTH_FREQUENCIES,
  PREPARABLE_KINDS,
  type RunKind,
  isHalf,
  periodSuits,
  periodTakes,
  runFrequency
} from './runs-rules';

/**
 * "Preparar planilla" (UC-PRL-017): a validated period and the run's kind. An `ORDINARIA` run computes the period's labour files; a
 * `COMPLEMENTARIA` one pays the adjustments typed here, a positive amount and a reason per labour file (BR-PRL-030). An `AGUINALDO` or
 * `BONO14` run (BR-PRL-036) takes only the period that closes its year (30 November, 30 June); the aguinaldo is paid whole by default,
 * or one half of it to the labour files chosen here. The frequency is the period's (a fortnight is `QUINCENAL`, a month `MENSUAL`);
 * T-PRL P2 adds the kind `ANTICIPO` (the month's first fortnight, in any state: it reads no novelty) and, for an `ORDINARIA` run of a
 * month, the choice of the settlement of the files advanced in the fortnight (`MENSUAL_ANTICIPO`, BR-PRL-021).
 * Closes with the run created, or the existing one the API answers again.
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
    CheckboxComponent,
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
            [options]="visiblePeriods()"
          />
          <bba-select
            data-testid="run-kind"
            [label]="'payroll.runs.prepare.kind' | translate"
            [control]="form.controls.kind"
            [options]="kindOptions"
          />
          @if (form.controls.kind.value === 'ANTICIPO') {
            <p class="text-secondary" data-testid="advance-hint">{{ 'payroll.runs.prepare.advanceHint' | translate }}</p>
            @if (visiblePeriods().length === 0) {
              <p class="text-secondary" data-testid="no-advance-period">{{ 'payroll.runs.prepare.noAdvancePeriods' | translate }}</p>
            }
          }
          @if (monthChoice()) {
            <bba-select
              data-testid="run-frequency"
              [label]="'payroll.runs.prepare.frequency' | translate"
              [control]="form.controls.frequency"
              [options]="frequencyOptions"
            />
            <p class="text-secondary">{{ 'payroll.runs.prepare.frequencyHint' | translate }}</p>
          }
          @if (benefit()) {
            <p class="text-secondary" data-testid="benefit-hint">{{ benefitHint() | translate }}</p>
            @if (visiblePeriods().length === 0) {
              <p class="text-secondary" data-testid="no-benefit-period">{{ 'payroll.runs.prepare.noPeriods' | translate }}</p>
            }
          }
          @if (form.controls.kind.value === 'AGUINALDO') {
            <bba-select
              data-testid="run-part"
              [label]="'payroll.runs.prepare.part' | translate"
              [control]="form.controls.part"
              [options]="partOptions"
            />
            <p class="text-secondary">{{ 'payroll.runs.prepare.partHint' | translate }}</p>
            @if (half()) {
              <fieldset class="chosen" data-testid="chosen-employees">
                <legend>{{ 'payroll.runs.prepare.employees' | translate }}</legend>
                @for (option of halfOptions(); track option.value) {
                  <bba-checkbox
                    [label]="option.label"
                    [checked]="chosen().has(option.value)"
                    (checkedChange)="choose(option.value, $event)"
                  />
                }
                @if (chosenMissing()) {
                  <p class="form-error-text" role="alert">{{ 'payroll.runs.prepare.employeesRequired' | translate }}</p>
                }
              </fieldset>
            }
          }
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
    .chosen {
      display: flex;
      flex-direction: column;
      gap: var(--space-1);
      max-height: 16rem;
      overflow-y: auto;
      padding: var(--space-3);
      border: 1px solid var(--border);
      border-radius: var(--radius-md);
    }
    .form-error-text {
      margin: 0;
      color: var(--danger);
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

  protected readonly partOptions: SelectOption[] = AGUINALDO_PARTS.map((part) => ({
    value: part,
    label: this.translate.instant(`payroll.runs.aguinaldoPart.${part}`)
  }));

  protected readonly frequencyOptions: SelectOption[] = MONTH_FREQUENCIES.map((frequency) => ({
    value: frequency,
    label: this.translate.instant(`payroll.frequency.${frequency}`)
  }));

  protected readonly form = new FormGroup({
    periodId: new FormControl<string | null>(null, [Validators.required]),
    kind: new FormControl<string | null>('ORDINARIA', [Validators.required]),
    frequency: new FormControl<string | null>('MENSUAL'),
    part: new FormControl<string | null>('FULL'),
    adjustments: new FormArray<FormGroup<AdjustmentControls>>([])
  });

  private readonly kind = toSignal(this.form.controls.kind.valueChanges, { initialValue: this.form.controls.kind.value });
  private readonly part = toSignal(this.form.controls.part.valueChanges, { initialValue: this.form.controls.part.value });
  protected readonly benefit = computed(() => this.kind() === 'AGUINALDO' || this.kind() === 'BONO14');
  protected readonly benefitHint = computed(() =>
    this.kind() === 'AGUINALDO' ? 'payroll.runs.prepare.aguinaldoHint' : 'payroll.runs.prepare.bono14Hint'
  );
  protected readonly half = computed(() => this.kind() === 'AGUINALDO' && isHalf(this.part()));
  private readonly periodId = toSignal(this.form.controls.periodId.valueChanges, { initialValue: this.form.controls.periodId.value });
  /** The settlement is chosen for an ordinary run of a month: the plain month or the files advanced in its first fortnight. */
  protected readonly monthChoice = computed(
    () => this.kind() === 'ORDINARIA' && this.allPeriods().find((candidate) => candidate.id === this.periodId())?.kind === 'MES'
  );
  private readonly fileFrequencies = signal<ReadonlyMap<string, string>>(new Map());
  protected readonly chosen = signal<ReadonlySet<string>>(new Set());
  protected readonly chosenMissing = signal(false);
  private readonly allPeriods = signal<PayrollPeriodResponse[]>([]);

  /** The labour files a half can name: those of the selected period's frequency (the API refuses another's). */
  protected readonly halfOptions = computed<SelectOption[]>(() => {
    const period = this.allPeriods().find((candidate) => candidate.id === this.periodId());
    if (!period) return this.fileOptions();
    const frequency = period.kind === 'MES' ? 'MENSUAL' : 'QUINCENAL';
    return this.fileOptions().filter((option) => this.fileFrequencies().get(String(option.value)) === frequency);
  });

  /** A period the new kind does not take is let go, so the dialog never submits a benefit run on another month. */
  private readonly dropUnsuitablePeriod = this.form.controls.kind.valueChanges.pipe(takeUntilDestroyed()).subscribe(() => {
    const id = this.form.controls.periodId.value;
    if (id && !this.visiblePeriods().some((option) => option.value === id)) this.form.controls.periodId.setValue(null);
  });

  /** The validated periods the kind takes: a benefit run only the one that closes its year (BR-PRL-036). */
  protected readonly visiblePeriods = computed<SelectOption[]>(() => {
    const kind = this.kind();
    return this.periodOptions().filter((option) => {
      const period = this.allPeriods().find((candidate) => candidate.id === option.value);
      return period ? periodTakes(kind, period) && periodSuits(kind, period.kind, period.month) : false;
    });
  });

  protected get adjustments(): FormArray<FormGroup<AdjustmentControls>> {
    return this.form.controls.adjustments;
  }

  async ngOnInit(): Promise<void> {
    try {
      // Every period: an advance takes a first fortnight in any state, the other kinds only the validated ones (`periodTakes`).
      const list = await firstValueFrom(this.api.listPayrollPeriods({ query: { size: 200 } }));
      this.periods = list.items;
      this.allPeriods.set(list.items);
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
      this.fileFrequencies.set(new Map(files.items.map((file) => [file.id, file.frequency])));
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

  protected choose(id: string, checked: boolean): void {
    const next = new Set(this.chosen());
    if (checked) next.add(id);
    else next.delete(id);
    this.chosen.set(next);
    this.chosenMissing.set(false);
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
    const kind = this.form.controls.kind.value as RunKind;
    const part = this.form.controls.part.value ?? 'FULL';
    const chosenHalf = kind === 'AGUINALDO' && isHalf(part);
    if (chosenHalf && this.chosen().size === 0) {
      this.chosenMissing.set(true);
      return;
    }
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
            kind,
            frequency: runFrequency(kind, period.kind, kind === 'ORDINARIA' ? this.form.controls.frequency.value : null) as
              'QUINCENAL' | 'MENSUAL' | 'MENSUAL_ANTICIPO',
            ...(kind === 'AGUINALDO'
              ? {
                  aguinaldoPart: part as AguinaldoPart,
                  ...(chosenHalf ? { employees: [...this.chosen()].map((employeeId) => ({ employeeId })) } : {})
                }
              : {}),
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
