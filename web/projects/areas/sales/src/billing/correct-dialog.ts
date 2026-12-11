import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { BillLineView, BillResponse } from '@bba/api';
import { BilApi } from '@bba/api/bil';
import { errorKey, fieldErrorKey, toApiError } from '@bba/core';
import { ButtonComponent, DateInputComponent, FieldComponent, formatQuantity, parseQuantity, quantityText } from '@bba/ui';
import { TranslatePipe } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import {
  BILLING_REASON,
  BILL_DESCRIPTION_LENGTH,
  type LineEdit,
  correctionPatch,
  invoiceDateRange,
  lineBound,
  lineEditProblem
} from '../billing-rules';

export interface CorrectDialogData {
  readonly bill: BillResponse;
}

/** What the dialog closes with: the corrected pre-invoice, or `conflict` when it changed meanwhile (the page reads it again). */
export type CorrectDialogResult = BillResponse | 'conflict';

interface LineForm {
  readonly line: BillLineView;
  readonly bound: number;
  readonly hours: FormControl<string>;
  readonly reason: FormControl<string>;
}

/**
 * "Corregir" (UC-BIL-007; BR-BIL-009, BR-BIL-003): each post's and extras line's billable hours, from 0 up to its bound (a post's
 * lesser of its verified and contracted hours, an extras line's own), each changed one with its reason (5 to 200); the invoice date
 * within the period's month and the description. A rental bills its contract's quantity and is not offered. Only what changed is
 * sent (a merge patch), with the version on screen as `If-Match`; nothing changed sends nothing. A reviewed pre-invoice returns to
 * "Borrador" and waits for a review again (A1).
 */
@Component({
  selector: 'bba-billing-correct-dialog',
  imports: [
    MatDialogTitle,
    MatDialogContent,
    MatDialogActions,
    MatIcon,
    ReactiveFormsModule,
    ButtonComponent,
    DateInputComponent,
    FieldComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ 'sales.billing.correct.title' | translate: { contract: bill.contract.reference } }}</h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        @if (bill.status === 'REVISADA') {
          <p class="text-secondary note" data-testid="correct-reviewed">{{ 'sales.billing.correct.reviewedNote' | translate }}</p>
        }
        <div class="form-stack">
          @for (item of lines; track item.line.lineNo) {
            <fieldset class="line" data-testid="correct-line" [attr.data-line]="item.line.lineNo">
              <legend>{{ lineTitle(item.line) }}</legend>
              <div class="pair">
                <bba-field
                  data-testid="correct-hours"
                  inputMode="decimal"
                  [name]="'hours-' + item.line.lineNo"
                  [label]="'sales.billing.hours.billable' | translate"
                  [hint]="'sales.billing.correct.bound' | translate: { max: hours(item.bound) }"
                  [control]="item.hours"
                />
                <bba-field
                  data-testid="correct-reason"
                  [name]="'reason-' + item.line.lineNo"
                  [label]="'sales.billing.correct.reason' | translate"
                  [hint]="'sales.billing.correct.reasonHint' | translate"
                  [control]="item.reason"
                  [maxLength]="reasonMax"
                />
              </div>
            </fieldset>
          }
          <bba-date-input
            data-testid="correct-invoice-date"
            name="invoiceDate"
            [label]="'sales.billing.invoiceDate' | translate"
            [control]="invoiceDate"
            [min]="range.min"
            [max]="range.max"
          />
          <bba-field
            data-testid="correct-description"
            name="description"
            [label]="'sales.billing.description' | translate"
            [control]="description"
            [maxLength]="descriptionMax"
          />
        </div>
        @if (failure(); as failed) {
          <div class="form-error" role="alert" data-testid="correct-failure">
            <mat-icon aria-hidden="true">error</mat-icon>
            <span>{{ failed.key | translate: failed.params }}</span>
          </div>
        }
      </mat-dialog-content>
      <mat-dialog-actions align="end">
        <bba-button variant="text" [label]="'sales.billing.cancel' | translate" [disabled]="saving()" (clicked)="cancel()" />
        <bba-button
          type="submit"
          variant="filled"
          icon="edit"
          data-testid="save-correction"
          [label]="'sales.billing.correct.save' | translate"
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
    .note {
      margin: 0 0 var(--space-3);
    }
    .line {
      margin: 0;
      padding: 0;
      border: 0;
    }
    .line legend {
      padding: 0;
      margin-bottom: var(--space-2);
      font-weight: var(--font-weight-semibold);
    }
    .pair {
      display: grid;
      grid-template-columns: minmax(0, 1fr) minmax(0, 2fr);
      gap: var(--space-3);
      @include bp.down(xs) {
        grid-template-columns: minmax(0, 1fr);
      }
    }
    .form-error {
      margin-top: var(--space-4);
    }
  `
})
export class CorrectDialog {
  private readonly data = inject<CorrectDialogData>(MAT_DIALOG_DATA);
  private readonly dialogRef = inject<MatDialogRef<CorrectDialog, CorrectDialogResult>>(MatDialogRef);
  private readonly api = inject(BilApi);

  protected readonly bill = this.data.bill;
  protected readonly reasonMax = BILLING_REASON.max;
  protected readonly descriptionMax = BILL_DESCRIPTION_LENGTH;
  protected readonly range = invoiceDateRange(this.bill.periodEnd);
  protected readonly lines: LineForm[] = (this.bill.lines ?? [])
    .filter((line) => line.kind !== 'RENTA')
    .map((line) => ({
      line,
      bound: lineBound(line) ?? 0,
      hours: new FormControl(quantityText(line.billableHours), { nonNullable: true, validators: [Validators.required] }),
      reason: new FormControl('', { nonNullable: true, validators: [Validators.maxLength(BILLING_REASON.max)] })
    }));
  protected readonly invoiceDate = new FormControl(this.bill.invoiceDate, { nonNullable: true, validators: [Validators.required] });
  protected readonly description = new FormControl(this.bill.description, {
    nonNullable: true,
    validators: [Validators.required, Validators.maxLength(BILL_DESCRIPTION_LENGTH)]
  });
  /** The form the submit belongs to; each line's controls are its own, bound to their fields. */
  protected readonly form = new FormGroup({ invoiceDate: this.invoiceDate, description: this.description });
  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);

  protected hours(thousandths: number): string {
    return formatQuantity(thousandths);
  }

  protected lineTitle(line: BillLineView): string {
    const kind = line.kind === 'ADICIONAL' ? ' · +' : '';
    return `${line.contractLine.number} ${line.contractLine.description ?? ''}${kind}`.trim();
  }

  protected cancel(): void {
    if (!this.saving()) this.dialogRef.close();
  }

  protected async save(): Promise<void> {
    if (this.saving()) return;
    this.failure.set(null);
    let invalid = false;
    const edits: LineEdit[] = this.lines.map((item) => {
      item.hours.markAsTouched();
      item.reason.markAsTouched();
      const edit = { lineNo: item.line.lineNo, billableHours: parseQuantity(item.hours.value), reason: item.reason.value };
      const problem = lineEditProblem(item.line, edit);
      if (problem) {
        invalid = true;
        const params = problem.key === 'aboveBound' ? { max: formatQuantity(Number(problem.params['max'])) } : problem.params;
        const control = problem.key.startsWith('reason') ? item.reason : item.hours;
        control.setErrors({ server: { key: `sales.billing.correct.${problem.key}`, params } });
      }
      return edit;
    });
    const day = this.invoiceDate.value;
    if (!day || day < this.range.min || day > this.range.max) {
      invalid = true;
      this.invoiceDate.setErrors({ server: { key: 'sales.billing.correct.dateOutside', params: {} } });
    }
    if (!this.description.value.trim()) {
      invalid = true;
      this.description.markAsTouched();
    }
    if (invalid || this.description.invalid) return;
    const patch = correctionPatch(this.bill, edits, day, this.description.value);
    if (!patch) {
      this.failure.set({ key: 'sales.billing.correct.nothing', params: {} });
      return;
    }
    this.saving.set(true);
    this.dialogRef.disableClose = true;
    try {
      const saved = await firstValueFrom(
        this.api.correctBillingBill({ path: { id: this.bill.id }, header: { 'If-Match': `"${this.bill.version}"` } }, patch)
      );
      this.dialogRef.close(saved);
    } catch (error) {
      const failure = toApiError(error);
      if (failure.code === 'VERSION_CONFLICT') {
        this.dialogRef.close('conflict');
        return;
      }
      if (failure.code === 'BIL_HOURS_ABOVE_VERIFIED') {
        const max = formatQuantity(Number(failure.params['max'] ?? 0));
        const item = this.lines.find((candidate) => candidate.line.lineNo === Number(failure.params['line']));
        item?.hours.setErrors({ server: { key: 'sales.billing.correct.aboveBound', params: { max } } });
        this.failure.set({ key: 'sales.billing.correct.aboveBound', params: { max } });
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
