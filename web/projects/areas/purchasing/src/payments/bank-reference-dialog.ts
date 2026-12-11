import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { SupplierPaymentResponse } from '@bba/api';
import { PayApi } from '@bba/api/pay';
import { errorKey, fieldErrorKey, toApiError } from '@bba/core';
import { ButtonComponent, FieldComponent, formatMoney } from '@bba/ui';
import { TranslatePipe } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { REFERENCE_LENGTH, REFERENCE_PATTERN } from '../payment-rules';

export interface BankReferenceDialogData {
  readonly payment: SupplierPaymentResponse;
}

/** The refusals after which the dialog closes so the page reads the payment again (someone changed it, or it is gone). */
const RELOAD = ['VERSION_CONFLICT', 'PAY_PAYMENT_STATUS_INVALID', 'RESOURCE_NOT_FOUND'];

/**
 * "Completar referencia bancaria" (UC-PAY-025): the bank's reference and lot of a posted ACH or electronic supplier payment, given
 * once the bank answers them, or changed until its entry is matched in a bank reconciliation. A payment that has one opens the dialog
 * with it filled ("Cambiar referencia"); an empty lot clears it. The payment's version on screen goes as `If-Match`; a refusal is
 * said under the form (a duplicate on the reference field), and a change of the payment elsewhere closes the dialog with `'reload'`.
 */
@Component({
  selector: 'bba-bank-reference-dialog',
  imports: [
    MatDialogTitle,
    MatDialogContent,
    MatDialogActions,
    MatIcon,
    ReactiveFormsModule,
    ButtonComponent,
    FieldComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>
      {{ (hasReference ? 'purchasing.bankReference.titleChange' : 'purchasing.bankReference.title') | translate }}
    </h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        <div class="form-stack">
          <p class="note" data-testid="bank-reference-subject">
            {{
              'purchasing.bankReference.subject'
                | translate
                  : {
                      number: payment.number,
                      supplier: payment.supplier.legalName,
                      total: money(payment.total),
                      bank: payment.bankAccount.name
                    }
            }}
          </p>
          <bba-field
            data-testid="bank-reference-reference"
            [label]="'purchasing.bankReference.reference' | translate"
            [control]="form.controls.reference"
            [maxLength]="length"
            name="reference"
          />
          <bba-field
            data-testid="bank-reference-lot"
            [label]="'purchasing.bankReference.lot' | translate"
            [hint]="'purchasing.bankReference.lotHint' | translate"
            [control]="form.controls.lot"
            [maxLength]="length"
            name="lot"
          />
          <p class="text-secondary text-caption note">{{ 'purchasing.bankReference.frozen' | translate }}</p>
        </div>
        @if (failure(); as failed) {
          <div class="form-error" role="alert" data-testid="bank-reference-failure">
            <mat-icon aria-hidden="true">error</mat-icon>
            <span>{{ failed.key | translate: failed.params }}</span>
          </div>
        }
      </mat-dialog-content>
      <mat-dialog-actions align="end">
        <bba-button variant="text" [label]="'purchasing.bankReference.cancel' | translate" [disabled]="saving()" (clicked)="cancel()" />
        <bba-button
          type="submit"
          variant="filled"
          icon="check"
          data-testid="confirm-bank-reference"
          [label]="'purchasing.bankReference.confirm' | translate"
          [loading]="saving()"
        />
      </mat-dialog-actions>
    </form>
  `,
  styles: `
    form {
      display: contents;
    }
    .note {
      margin: 0;
    }
    .form-error {
      margin-top: var(--space-4);
    }
  `
})
export class BankReferenceDialog {
  private readonly data = inject<BankReferenceDialogData>(MAT_DIALOG_DATA);
  private readonly dialogRef = inject<MatDialogRef<BankReferenceDialog, SupplierPaymentResponse | 'reload'>>(MatDialogRef);
  private readonly api = inject(PayApi);

  protected readonly payment = this.data.payment;
  protected readonly hasReference = !!this.payment.reference;
  protected readonly length = REFERENCE_LENGTH;
  protected readonly form = new FormGroup({
    reference: new FormControl(this.payment.reference ?? '', {
      nonNullable: true,
      validators: [Validators.required, Validators.maxLength(REFERENCE_LENGTH), this.format]
    }),
    lot: new FormControl(this.payment.bankLot ?? '', {
      nonNullable: true,
      validators: [Validators.maxLength(REFERENCE_LENGTH), this.format]
    })
  });
  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  /** The reference's alphabet: letters, digits, dashes, slashes and spaces (UC-PAY-025 E2). */
  private format(control: { value: string | null }) {
    const value = (control.value ?? '').trim();
    return value === '' || REFERENCE_PATTERN.test(value)
      ? null
      : { server: { key: 'purchasing.paymentForm.referenceInvalid', params: {} } };
  }

  protected cancel(): void {
    if (!this.saving()) this.dialogRef.close();
  }

  protected async save(): Promise<void> {
    this.form.markAllAsTouched();
    if (this.form.invalid || this.saving()) return;
    this.saving.set(true);
    this.failure.set(null);
    this.dialogRef.disableClose = true;
    const lot = this.form.controls.lot.value.trim();
    try {
      const saved = await firstValueFrom(
        this.api.updateSupplierPaymentBankReference(
          { path: { id: this.payment.id }, header: { 'If-Match': `"${this.payment.version}"` } },
          { reference: this.form.controls.reference.value.trim(), lot: lot === '' ? null : lot }
        )
      );
      this.dialogRef.close(saved);
    } catch (error) {
      const failure = toApiError(error);
      if (RELOAD.includes(failure.code)) {
        this.dialogRef.close('reload');
        return;
      }
      for (const item of failure.fieldErrors) {
        const control = item.field === 'reference' ? this.form.controls.reference : item.field === 'lot' ? this.form.controls.lot : null;
        control?.setErrors({ server: { key: fieldErrorKey(item.code), params: item.params } });
        control?.markAsTouched();
      }
      if (failure.code === 'TRE_REFERENCE_DUPLICATE') {
        this.form.controls.reference.setErrors({ server: { key: 'purchasing.bankReference.used', params: {} } });
        this.form.controls.reference.markAsTouched();
      }
      this.failure.set({ key: errorKey(failure.code), params: { ...failure.params } as Record<string, unknown> });
      this.saving.set(false);
      this.dialogRef.disableClose = false;
    }
  }
}
