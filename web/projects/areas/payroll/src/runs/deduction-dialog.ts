import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { FormControl, FormGroup, FormRecord, ReactiveFormsModule } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { RunDeductionResponse, RunSalaryAdvanceResponse } from '@bba/api';
import { PrlApi } from '@bba/api/prl';
import { errorKey, fieldErrorKey, toApiError } from '@bba/core';
import {
  ButtonComponent,
  FieldComponent,
  MoneyInputComponent,
  type SelectOption,
  SelectComponent,
  formatDate,
  formatInstant,
  formatMoney
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { ConflictNotice } from '../conflict/conflict-notice';
import { RecordConflict, conflictRows } from '../conflict/record-conflict';
import { deductionFields, storedDeductions, typedDeductions } from '../conflict/record-fields';
import { DEDUCTION_LIMITS, type AdvanceChoice, type FeeMode, deductionBody } from './deduction-rules';

export interface DeductionDialogData {
  readonly runId: string;
  readonly runVersion: number;
  readonly code: string;
  readonly employeeId: string;
  /** The row the run stores for the employee (UC-PRL-127), if any. */
  readonly saved: RunDeductionResponse | null;
  readonly advances: readonly RunSalaryAdvanceResponse[];
}

type AdvanceControls = {
  decision: FormControl<string | null>;
  reason: FormControl<string>;
};

/** What the run stores of the employee, with the run's version it was read at. */
interface Read {
  readonly version: number;
  readonly saved: RunDeductionResponse | null;
  readonly advances: readonly RunSalaryAdvanceResponse[];
}

function formValues(saved: RunDeductionResponse | null) {
  return {
    judicial: saved?.judicialAmount || null,
    courtOrder: saved?.courtOrder ?? '',
    loan: saved?.loanAmount ?? null,
    loanReference: saved?.loanReference ?? '',
    feeMode: saved?.feeMode ?? null,
    feeAmount: saved?.feeAmount ?? null,
    feeReference: saved?.feeReference ?? ''
  };
}

function advanceControls(advance: RunSalaryAdvanceResponse): FormGroup<AdvanceControls> {
  return new FormGroup<AdvanceControls>({
    decision: new FormControl<string | null>(advance.decision ?? null),
    reason: new FormControl(advance.reason ?? '', { nonNullable: true })
  });
}

/**
 * "Descuentos" of one employee of the draft settlement (UC-PRL-088, BR-PRL-058..060): the judicial amount with its court order, the
 * month's override of the loan's instalment and of the association fee, each with its document, and the decision on every salary advance
 * open for the employee (discounted whole or deferred with a reason). A save replaces the employee's whole row, so what is left empty
 * goes back to the standing value. The run's version goes as `If-Match` and the employee's row's as `expectedRowVersion` (another person's
 * save moves only the row); a `412` reads the run's rows and advances again, takes both versions from that read and asks only when this
 * employee's data moved (GEN-11).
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
    ConflictNotice,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ 'payroll.runs.deductions.dialog.title' | translate: { code: data.code } }}</h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        @if (notice(); as notice) {
          <bba-conflict-notice
            [seq]="notice.seq"
            [tone]="overwriting() ? 'warning' : 'info'"
            [text]="overwriting() ? 'payroll.conflict.changed' : 'payroll.conflict.unchangedRun'"
            [when]="when()"
            [rows]="rows()"
            [canUseStored]="overwriting()"
            [disabled]="saving()"
            (useStored)="useStored()"
          />
        }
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

          @if (advances().length > 0) {
            <h3 class="group">{{ 'payroll.runs.deductions.dialog.advances' | translate }}</h3>
            <p class="text-secondary" data-testid="advances-intro">{{ 'payroll.runs.deductions.dialog.advancesIntro' | translate }}</p>
            @for (advance of advances(); track advance.advanceId) {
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
          [tone]="overwriting() ? 'warn' : 'default'"
          [label]="(overwriting() ? 'payroll.conflict.overwrite' : 'payroll.runs.deductions.dialog.save') | translate"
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

  protected readonly feeOptions: SelectOption[] = (['TASA', 'MONTO', 'NINGUNA'] as FeeMode[]).map((mode) => ({
    value: mode,
    label: this.translate.instant(`payroll.runs.deductions.feeModes.${mode}`)
  }));
  protected readonly decisionOptions: SelectOption[] = (['DESCONTAR', 'DIFERIR'] as AdvanceChoice[]).map((decision) => ({
    value: decision,
    label: this.translate.instant(`payroll.runs.deductions.decisions.${decision}`)
  }));

  private readonly start = formValues(this.data.saved);
  protected readonly form = new FormGroup({
    judicial: new FormControl<number | null>(this.start.judicial),
    courtOrder: new FormControl(this.start.courtOrder, { nonNullable: true }),
    loan: new FormControl<number | null>(this.start.loan),
    loanReference: new FormControl(this.start.loanReference, { nonNullable: true }),
    feeMode: new FormControl<string | null>(this.start.feeMode),
    feeAmount: new FormControl<number | null>(this.start.feeAmount),
    feeReference: new FormControl(this.start.feeReference, { nonNullable: true }),
    advances: new FormRecord<FormGroup<AdvanceControls>>(
      Object.fromEntries(this.data.advances.map((advance) => [advance.advanceId, advanceControls(advance)]))
    )
  });

  private readonly text = (key: string, params?: Record<string, unknown>) => this.translate.instant(key, params) as string;
  private readonly fields = (record: Read) => deductionFields(storedDeductions(record.saved, record.advances), this.text);
  private readonly conflict = new RecordConflict<Read>(
    { version: this.data.runVersion, saved: this.data.saved, advances: this.data.advances },
    (record) => record.version,
    this.fields
  );
  private readonly typed = toSignal(this.form.valueChanges);
  protected readonly advances = computed(() => this.conflict.stored().advances);
  protected readonly notice = this.conflict.notice;
  protected readonly overwriting = computed(() => this.notice()?.kind === 'changed');
  protected readonly rows = computed(() => {
    this.typed();
    const notice = this.notice();
    if (!notice) return [];
    const yours = deductionFields(typedDeductions(this.form.getRawValue(), this.advances()), this.text);
    return conflictRows(notice.fields, this.fields(this.conflict.stored()), yours);
  });

  protected choice(advanceId: string): AdvanceControls {
    return this.form.controls.advances.controls[advanceId].controls;
  }

  protected when(): string | null {
    const at = this.overwriting() ? this.conflict.stored().saved?.savedAt : null;
    return at ? formatInstant(at) : null;
  }

  protected useStored(): void {
    const { saved, advances } = this.conflict.accept();
    this.failure.set(null);
    this.form.patchValue(formValues(saved));
    for (const advance of advances) {
      this.form.controls.advances.controls[advance.advanceId].setValue({
        decision: advance.decision ?? null,
        reason: advance.reason ?? ''
      });
    }
  }

  private async read(): Promise<Read> {
    // The version first: an advance read after it can only be newer, and the next press is then refused again.
    const stored = await firstValueFrom(this.api.listRunDeductions({ path: { id: this.data.runId } }));
    const advances = await firstValueFrom(this.api.listRunSalaryAdvances({ path: { id: this.data.runId } }));
    return {
      version: stored.runVersion,
      saved: stored.deductions.find((row) => row.employeeId === this.data.employeeId) ?? null,
      advances: advances.items.find((item) => item.employeeId === this.data.employeeId)?.advances ?? []
    };
  }

  /** A control for each advance the run lists now; what was typed for one that stays is kept. */
  private follow(advances: readonly RunSalaryAdvanceResponse[]): void {
    const group = this.form.controls.advances;
    for (const advance of advances) {
      if (!group.contains(advance.advanceId)) group.addControl(advance.advanceId, advanceControls(advance));
    }
    for (const id of Object.keys(group.controls)) {
      if (!advances.some((advance) => advance.advanceId === id)) group.removeControl(id);
    }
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
    const open = this.advances().filter((advance) => !advance.claimedByRunNumber);
    const result = deductionBody({
      judicial: controls.judicial.value,
      courtOrder: controls.courtOrder.value,
      loan: controls.loan.value,
      loanReference: controls.loanReference.value,
      feeMode: (controls.feeMode.value as FeeMode | null) ?? null,
      feeAmount: controls.feeAmount.value,
      feeReference: controls.feeReference.value,
      advances:
        this.advances().length === 0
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
        const reason = this.choice(result.field.slice('reason:'.length)).reason;
        reason.setErrors({ server: { key, params: {} } });
        reason.markAsTouched();
      } else {
        const control = controls[result.field as Exclude<keyof typeof controls, 'advances'>];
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
          { path: { id: this.data.runId, employeeId: this.data.employeeId }, header: { 'If-Match': this.conflict.ifMatch() } },
          { ...result.body, expectedRowVersion: this.conflict.stored().saved?.rowVersion ?? 0 }
        )
      );
      this.dialogRef.close(saved);
    } catch (error) {
      const failure = toApiError(error);
      if (failure.code === 'VERSION_CONFLICT') {
        this.failure.set(await this.conflict.refresh(() => this.read()));
        this.follow(this.advances());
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
