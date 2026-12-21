import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { RunDeductionResponse, RunSalaryAdvanceResponse } from '@bba/api';
import { PrlApi } from '@bba/api/prl';
import { errorKey, fieldErrorKey, toApiError } from '@bba/core';
import { ButtonComponent, FieldComponent, MoneyInputComponent, type SelectOption, SelectComponent, formatDate, formatMoney } from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { DEDUCTION_LIMITS, type AdvanceChoice, type FeeMode, deductionBody } from './deduction-rules';

export interface DeductionDialogData {
  readonly runId: string;
  readonly runVersion: number;
  readonly code: string;
  readonly employeeId: string;
  /** What the run's lines hold now: the judicial amount stands in for the stored row, which the API does not read back. */
  readonly judicialNow: number;
  /** The row saved earlier in this visit, if any. */
  readonly saved: RunDeductionResponse | null;
  readonly advances: readonly RunSalaryAdvanceResponse[];
}

interface AdvanceControls {
  readonly decision: FormControl<string | null>;
  readonly reason: FormControl<string>;
}

/**
 * "Descuentos" of one employee of the draft settlement (UC-PRL-088, BR-PRL-058..060): the judicial amount with its court order, the
 * month's override of the loan's instalment and of the association fee, each with its document, and the decision on every salary advance
 * open for the employee (discounted whole or deferred with a reason). A save replaces the employee's whole row, so what is left empty
 * goes back to the standing value. The run's version goes as `If-Match`.
 */
@Component({
  selector: 'bba-deduction-dialog',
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
    <h2 mat-dialog-title>{{ 'payroll.runs.deductions.dialog.title' | translate: { code: data.code } }}</h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        <p class="text-secondary intro" data-testid="deduction-intro">{{ 'payroll.runs.deductions.dialog.intro' | translate }}</p>
        <div class="form-stack">
          <h3 class="group">{{ 'payroll.runs.deductions.dialog.judicial' | translate }}</h3>
          <bba-money-input
            data-testid="judicial-amount"
            name="judicialAmount"
            [label]="'payroll.runs.deductions.judicialAmount' | translate"
            [hint]="'payroll.runs.deductions.dialog.judicialHint' | translate"
            [control]="form.controls.judicial"
          />
          <bba-field
            data-testid="court-order"
            name="courtOrder"
            [label]="'payroll.runs.deductions.courtOrder' | translate"
            [control]="form.controls.courtOrder"
            [maxLength]="limits.textMax"
          />

          <h3 class="group">{{ 'payroll.runs.deductions.dialog.loan' | translate }}</h3>
          <bba-money-input
            data-testid="loan-amount"
            name="loanAmount"
            [label]="'payroll.runs.deductions.loanAmount' | translate"
            [hint]="'payroll.runs.deductions.dialog.loanHint' | translate"
            [control]="form.controls.loan"
          />
          <bba-field
            data-testid="loan-reference"
            name="loanReference"
            [label]="'payroll.runs.deductions.reference' | translate"
            [control]="form.controls.loanReference"
            [maxLength]="limits.textMax"
          />

          <h3 class="group">{{ 'payroll.runs.deductions.dialog.fee' | translate }}</h3>
          <bba-select
            data-testid="fee-mode"
            [label]="'payroll.runs.deductions.feeMode' | translate"
            [emptyLabel]="'payroll.runs.deductions.feeModes.STANDING' | translate"
            [control]="form.controls.feeMode"
            [options]="feeOptions"
          />
          @if (form.controls.feeMode.value === 'MONTO') {
            <bba-money-input
              data-testid="fee-amount"
              name="feeAmount"
              [label]="'payroll.runs.deductions.feeAmount' | translate"
              [control]="form.controls.feeAmount"
            />
          }
          @if (form.controls.feeMode.value) {
            <bba-field
              data-testid="fee-reference"
              name="feeReference"
              [label]="'payroll.runs.deductions.reference' | translate"
              [hint]="'payroll.runs.deductions.dialog.feeHint' | translate"
              [control]="form.controls.feeReference"
              [maxLength]="limits.textMax"
            />
          }

          @if (data.advances.length > 0) {
            <h3 class="group">{{ 'payroll.runs.deductions.dialog.advances' | translate }}</h3>
            <p class="text-secondary" data-testid="advances-intro">{{ 'payroll.runs.deductions.dialog.advancesIntro' | translate }}</p>
            @for (advance of data.advances; track advance.advanceId) {
              <div class="advance" data-testid="advance-row" [attr.data-number]="advance.number">
                <p class="advance-title">
                  <span class="mono">{{ advance.number }}</span>
                  <span class="text-secondary">
                    ·
                    {{
                      'payroll.runs.deductions.dialog.advanceFacts'
                        | translate: { amount: money(advance.amount), date: date(advance.discountDate), payment: advance.paymentNumber }
                    }}
                  </span>
                </p>
                @if (advance.claimedByRunNumber) {
                  <p class="text-secondary" data-testid="advance-claimed">
                    {{ 'payroll.runs.deductions.dialog.claimed' | translate: { number: advance.claimedByRunNumber } }}
                  </p>
                } @else {
                  <bba-select
                    data-testid="advance-decision"
                    [label]="'payroll.runs.deductions.decision' | translate"
                    [emptyLabel]="'payroll.runs.deductions.decisions.NONE' | translate"
                    [control]="choice(advance.advanceId).decision"
                    [options]="decisionOptions"
                  />
                  @if (choice(advance.advanceId).decision.value === 'DIFERIR') {
                    <bba-field
                      data-testid="advance-reason"
                      [name]="'reason-' + advance.number"
                      [label]="'payroll.runs.deductions.reason' | translate"
                      [control]="choice(advance.advanceId).reason"
                      [maxLength]="limits.reasonMax"
                    />
                  }
                }
              </div>
            }
          }
        </div>
        @if (failure(); as failure) {
          <div class="form-error" role="alert" data-testid="deduction-error">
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
          data-testid="save-deductions"
          [label]="'payroll.runs.deductions.dialog.save' | translate"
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
    .group {
      margin: var(--space-3) 0 0;
      font-size: var(--font-size-subheading);
    }
    .advance {
      display: grid;
      gap: var(--space-2);
      padding: var(--space-3);
      border: 1px solid var(--border);
      border-radius: var(--radius-md);
    }
    .advance-title {
      margin: 0;
    }
  `
})
export class DeductionDialog {
  protected readonly data = inject<DeductionDialogData>(MAT_DIALOG_DATA);
  private readonly dialogRef = inject<MatDialogRef<DeductionDialog, RunDeductionResponse | undefined>>(MatDialogRef);
  private readonly api = inject(PrlApi);
  private readonly translate = inject(TranslateService);

  protected readonly limits = DEDUCTION_LIMITS;
  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);
  private version = this.data.runVersion;

  protected readonly feeOptions: SelectOption[] = (['TASA', 'MONTO', 'NINGUNA'] as FeeMode[]).map((mode) => ({
    value: mode,
    label: this.translate.instant(`payroll.runs.deductions.feeModes.${mode}`)
  }));
  protected readonly decisionOptions: SelectOption[] = (['DESCONTAR', 'DIFERIR'] as AdvanceChoice[]).map((decision) => ({
    value: decision,
    label: this.translate.instant(`payroll.runs.deductions.decisions.${decision}`)
  }));

  private readonly start = this.data.saved;
  protected readonly form = new FormGroup({
    judicial: new FormControl<number | null>(this.start ? this.start.judicialAmount || null : this.data.judicialNow || null),
    courtOrder: new FormControl(this.start?.courtOrder ?? '', { nonNullable: true }),
    loan: new FormControl<number | null>(this.start?.loanAmount ?? null),
    loanReference: new FormControl(this.start?.loanReference ?? '', { nonNullable: true }),
    feeMode: new FormControl<string | null>(this.start?.feeMode ?? null),
    feeAmount: new FormControl<number | null>(this.start?.feeAmount ?? null),
    feeReference: new FormControl(this.start?.feeReference ?? '', { nonNullable: true })
  });
  private readonly choices = new Map<string, AdvanceControls>(
    this.data.advances.map((advance) => [
      advance.advanceId,
      {
        decision: new FormControl<string | null>(advance.decision ?? null),
        reason: new FormControl(advance.reason ?? '', { nonNullable: true })
      }
    ])
  );

  protected choice(advanceId: string): AdvanceControls {
    return this.choices.get(advanceId)!;
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  protected date(day: string): string {
    return formatDate(day);
  }

  protected cancel(): void {
    if (!this.saving()) this.dialogRef.close();
  }

  protected async save(): Promise<void> {
    if (this.saving()) return;
    const controls = this.form.controls;
    const open = this.data.advances.filter((advance) => !advance.claimedByRunNumber);
    const result = deductionBody({
      judicial: controls.judicial.value,
      courtOrder: controls.courtOrder.value,
      loan: controls.loan.value,
      loanReference: controls.loanReference.value,
      feeMode: (controls.feeMode.value as FeeMode | null) ?? null,
      feeAmount: controls.feeAmount.value,
      feeReference: controls.feeReference.value,
      advances:
        this.data.advances.length === 0
          ? null
          : open.map((advance) => ({
              advanceId: advance.advanceId,
              decision: this.choice(advance.advanceId).decision.value as AdvanceChoice | null,
              reason: this.choice(advance.advanceId).reason.value
            }))
    });
    if ('problem' in result) {
      const key = `payroll.runs.deductions.dialog.problem.${result.problem}`;
      this.failure.set({ key, params: {} });
      if (result.field.startsWith('reason:')) {
        const reason = this.choices.get(result.field.slice('reason:'.length))?.reason;
        reason?.setErrors({ server: { key, params: {} } });
        reason?.markAsTouched();
      } else {
        const control = controls[result.field as keyof typeof controls];
        control.setErrors({ server: { key, params: {} } });
        control.markAsTouched();
      }
      return;
    }
    this.saving.set(true);
    this.failure.set(null);
    this.dialogRef.disableClose = true;
    try {
      const saved = await firstValueFrom(
        this.api.saveRunDeductions(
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
