import { ChangeDetectionStrategy, Component, DestroyRef, computed, inject, signal } from '@angular/core';
import { takeUntilDestroyed, toSignal } from '@angular/core/rxjs-interop';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { LabourFileResponse } from '@bba/api';
import { IdempotencyKey, errorKey, fieldErrorKey, toApiError } from '@bba/core';
import {
  ButtonComponent,
  FieldComponent,
  MoneyInputComponent,
  type SelectOption,
  SelectComponent,
  formatDate,
  parseQuantity,
  todayInGuatemala
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { BenefitApi } from './benefits-api';
import { BENEFITS, type Benefit, type BenefitOpening } from './benefits-models';
import { BENEFIT_LIMITS, hasDays, openingCycleStarts } from './benefits-rules';

export interface OpeningDialogData {
  readonly file: LabourFileResponse;
}

/**
 * "Registrar saldo de apertura" (UC-PRL-061, BR-PRL-048): what the company already owes the employee of a benefit in a cycle, which
 * the account starts from. It posts nothing (the ledger holds the provision already) and waits for another person to approve it
 * (UC-PRL-062). The cycle is one of the benefit's cycle starts since the hire; vacation also takes the days. A second live opening
 * of the benefit and cycle is refused (`PRL_OPENING_EXISTS`). Closes with the opening as the API answered it.
 */
@Component({
  selector: 'bba-opening-dialog',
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
    <h2 mat-dialog-title>{{ 'payroll.benefits.opening.title' | translate: { code: file.employeeCode } }}</h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        <p class="text-secondary intro">{{ 'payroll.benefits.opening.intro' | translate }}</p>
        <div class="form-stack">
          <bba-select
            data-testid="opening-benefit"
            [label]="'payroll.benefits.columns.benefit' | translate"
            [control]="form.controls.benefit"
            [options]="benefitOptions"
          />
          <bba-select
            data-testid="opening-cycle"
            [label]="'payroll.benefits.columns.cycle' | translate"
            [control]="form.controls.cycleStart"
            [options]="cycleOptions()"
            [hint]="'payroll.benefits.opening.cycleHint' | translate"
          />
          <bba-money-input
            data-testid="opening-amount"
            name="amount"
            [label]="'payroll.benefits.columns.amount' | translate"
            [control]="form.controls.amount"
          />
          @if (withDays()) {
            <bba-field
              data-testid="opening-days"
              name="days"
              inputMode="decimal"
              [label]="'payroll.benefits.opening.days' | translate"
              [hint]="'payroll.benefits.opening.daysHint' | translate"
              [control]="form.controls.days"
            />
          }
          <bba-field
            data-testid="opening-reference"
            name="reference"
            [label]="'payroll.benefits.columns.reference' | translate"
            [hint]="'payroll.benefits.opening.referenceHint' | translate"
            [control]="form.controls.reference"
            [maxLength]="limits.reference.max"
          />
        </div>
        @if (failure(); as failure) {
          <div class="form-error" role="alert" data-testid="opening-error">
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
          data-testid="save-opening"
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
export class OpeningDialog {
  private readonly data = inject<OpeningDialogData>(MAT_DIALOG_DATA);
  private readonly dialogRef = inject<MatDialogRef<OpeningDialog, BenefitOpening>>(MatDialogRef);
  private readonly api = inject(BenefitApi);
  private readonly translate = inject(TranslateService);
  private readonly destroy = inject(DestroyRef);
  private readonly key = new IdempotencyKey();

  protected readonly file = this.data.file;
  protected readonly limits = BENEFIT_LIMITS;
  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);
  protected readonly benefitOptions: SelectOption[] = BENEFITS.map((value) => ({
    value,
    label: this.translate.instant(`payroll.benefits.kind.${value}`) as string
  }));

  protected readonly form = new FormGroup({
    benefit: new FormControl<string | null>('AGUINALDO', [Validators.required]),
    cycleStart: new FormControl<string | null>(null, [Validators.required]),
    amount: new FormControl<number | null>(null, [Validators.required, Validators.min(0), Validators.max(BENEFIT_LIMITS.maxAmount)]),
    days: new FormControl('', { nonNullable: true }),
    reference: new FormControl('', {
      nonNullable: true,
      validators: [
        Validators.required,
        Validators.minLength(BENEFIT_LIMITS.reference.min),
        Validators.maxLength(BENEFIT_LIMITS.reference.max)
      ]
    })
  });

  private readonly benefit = toSignal(this.form.controls.benefit.valueChanges, { initialValue: this.form.controls.benefit.value });
  protected readonly withDays = computed(() => hasDays(this.benefit() as Benefit));
  protected readonly cycleOptions = computed<SelectOption[]>(() =>
    openingCycleStarts((this.benefit() ?? 'AGUINALDO') as Benefit, this.file.hireDate, todayInGuatemala()).map((start) => ({
      value: start,
      label: formatDate(start)
    }))
  );

  constructor() {
    this.pickFirstCycle();
    this.form.controls.benefit.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe(() => {
      this.pickFirstCycle();
      this.form.controls.days.setValue('');
    });
  }

  /** The newest cycle of the benefit, which an opening most often names. */
  private pickFirstCycle(): void {
    this.form.controls.cycleStart.setValue(this.cycleOptions()[0]?.value?.toString() ?? null);
  }

  protected cancel(): void {
    if (!this.saving()) this.dialogRef.close();
  }

  protected async save(): Promise<void> {
    if (this.saving()) return;
    this.form.markAllAsTouched();
    const v = this.form.getRawValue();
    const vacation = hasDays(v.benefit as Benefit);
    let days: number | null = null;
    if (vacation) {
      days = parseQuantity(v.days.trim());
      if (days === null || days > BENEFIT_LIMITS.maxDays) {
        this.form.controls.days.setErrors({ server: { key: 'payroll.benefits.opening.daysInvalid', params: {} } });
        return;
      }
    }
    if (this.form.invalid) return;
    this.saving.set(true);
    this.failure.set(null);
    this.dialogRef.disableClose = true;
    try {
      const opening = await firstValueFrom(
        this.api.recordOpening(this.file.id, this.key.current(), {
          benefit: v.benefit as Benefit,
          cycleStart: v.cycleStart as string,
          amount: v.amount as number,
          days,
          reference: v.reference.trim()
        })
      );
      this.dialogRef.close(opening);
    } catch (error) {
      const failure = toApiError(error);
      if (failure.status >= 400 && failure.status < 500 && failure.code !== 'IDEMPOTENCY_IN_PROGRESS') this.key.renew();
      if (failure.fieldErrors.length > 0) {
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
