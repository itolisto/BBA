import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { ReceiptResponse } from '@bba/api';
import { SalApi } from '@bba/api/sal';
import { errorKey, fieldErrorKey, toApiError } from '@bba/core';
import { ButtonComponent, DateInputComponent, formatDate, formatMoney, todayInGuatemala } from '@bba/ui';
import { TranslatePipe } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { fundsDateError } from '../receipt-rules';

export interface ConfirmChequeDialogData {
  readonly receipt: ReceiptResponse;
}

/** The receipt after the write, or a refusal that changed what the page shows (another state or version). */
export type ConfirmChequeDialogResult = { readonly saved: ReceiptResponse } | { readonly reload: true };

/**
 * "Confirmar fondos del cheque" (UC-SAL-068 step 1, BR-SAL-053): names the receipt's customer, the cheque's number and the amount, and
 * asks for the day the bank released the funds (today by default, from the receipt's date to today). Sends the receipt's version on
 * screen as `If-Match`. A change elsewhere (E4, E5, E7) closes the dialog so the page reads the receipt again.
 */
@Component({
  selector: 'bba-confirm-cheque-dialog',
  imports: [
    MatDialogTitle,
    MatDialogContent,
    MatDialogActions,
    MatIcon,
    ReactiveFormsModule,
    ButtonComponent,
    DateInputComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ 'sales.chequeFunds.title' | translate: { number: receipt.number } }}</h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        <div class="form-stack">
          <dl class="facts" data-testid="cheque-receipt">
            <div>
              <dt class="text-caption">{{ 'sales.receipt.customer' | translate }}</dt>
              <dd>{{ receipt.customer.legalName }}</dd>
            </div>
            <div>
              <dt class="text-caption">{{ 'sales.return.cheque' | translate }}</dt>
              <dd class="mono">{{ receipt.reference ?? '—' }}</dd>
            </div>
            <div>
              <dt class="text-caption">{{ 'sales.receipt.amount' | translate }}</dt>
              <dd class="figure">Q {{ money(receipt.amount) }}</dd>
            </div>
          </dl>
          <p class="note">{{ 'sales.chequeFunds.note' | translate }}</p>
          <bba-date-input
            data-testid="funds-date"
            name="fundsReleasedOn"
            [label]="'sales.chequeFunds.date' | translate"
            [control]="date"
            [required]="true"
            [min]="receipt.receiptDate"
            [max]="today"
          />
        </div>
        @if (failure(); as failed) {
          <div class="form-error" role="alert" data-testid="cheque-failure">
            <mat-icon aria-hidden="true">error</mat-icon>
            <span>{{ failed.key | translate: failed.params }}</span>
          </div>
        }
      </mat-dialog-content>
      <mat-dialog-actions align="end">
        <bba-button variant="text" [label]="'sales.cash.cancel' | translate" [disabled]="saving()" (clicked)="cancel()" />
        <bba-button
          type="submit"
          variant="filled"
          icon="task_alt"
          data-testid="confirm-funds"
          [label]="'sales.chequeFunds.confirm' | translate"
          [loading]="saving()"
        />
      </mat-dialog-actions>
    </form>
  `,
  styles: `
    form {
      display: contents;
    }
    .facts {
      display: grid;
      grid-template-columns: repeat(auto-fill, minmax(min(10rem, 100%), 1fr));
      gap: var(--space-3) var(--space-4);
      margin: 0;
    }
    dd {
      margin: 0;
      overflow-wrap: anywhere;
    }
    .figure {
      font-variant-numeric: tabular-nums;
      font-weight: var(--font-weight-semibold);
    }
    .note {
      margin: 0;
    }
    .form-error {
      margin-top: var(--space-4);
    }
  `
})
export class ConfirmChequeDialog {
  private readonly data = inject<ConfirmChequeDialogData>(MAT_DIALOG_DATA);
  private readonly dialogRef = inject<MatDialogRef<ConfirmChequeDialog, ConfirmChequeDialogResult>>(MatDialogRef);
  private readonly api = inject(SalApi);

  protected readonly receipt = this.data.receipt;
  protected readonly today = todayInGuatemala();
  protected readonly date = new FormControl(this.today, { nonNullable: true });
  /** The form the date belongs to: without `[formGroup]` the browser would submit the page itself (components.md). */
  protected readonly form = new FormGroup({ fundsReleasedOn: this.date });
  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  protected cancel(): void {
    if (!this.saving()) this.dialogRef.close();
  }

  protected async save(): Promise<void> {
    if (this.saving()) return;
    this.form.markAllAsTouched();
    // A text that is no date keeps the field's own error.
    if (this.date.errors?.['date']) return;
    const wrong = fundsDateError(this.date.value, this.receipt.receiptDate, this.today);
    if (wrong === 'required') this.date.setErrors({ required: true });
    else if (wrong) {
      const params = { date: formatDate(this.receipt.receiptDate) };
      this.date.setErrors({ server: { key: `sales.chequeFunds.${wrong}`, params } });
    }
    if (wrong) return;
    this.saving.set(true);
    this.failure.set(null);
    this.dialogRef.disableClose = true;
    try {
      const saved = await firstValueFrom(
        this.api.confirmReceiptCheque(
          { path: { id: this.receipt.id }, header: { 'If-Match': `"${this.receipt.version}"` } },
          { fundsReleasedOn: this.date.value }
        )
      );
      this.dialogRef.close({ saved });
    } catch (error) {
      const failed = toApiError(error);
      if (['SAL_RECEIPT_STATUS_INVALID', 'SAL_CHEQUE_ALREADY_CONFIRMED', 'VERSION_CONFLICT'].includes(failed.code)) {
        this.dialogRef.close({ reload: true });
        return;
      }
      const onDate = failed.fieldErrors.find((field) => field.field === 'fundsReleasedOn');
      if (onDate) this.date.setErrors({ server: { key: fieldErrorKey(onDate.code), params: onDate.params } });
      else this.failure.set({ key: errorKey(failed.code), params: { ...failed.params } });
      this.saving.set(false);
      this.dialogRef.disableClose = false;
    }
  }
}
