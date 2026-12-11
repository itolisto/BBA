import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { IsrWithholdingResponse } from '@bba/api';
import { PayApi } from '@bba/api/pay';
import { errorKey, fieldErrorKey, toApiError } from '@bba/core';
import { ButtonComponent, DateInputComponent, FieldComponent, formatMoney, todayInGuatemala } from '@bba/ui';
import { TranslatePipe } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { CERTIFICATE_LENGTH, referenceTextFault } from '../isr-rules';

export interface CertificateDialogData {
  readonly withholding: IsrWithholdingResponse;
}

/**
 * "Registrar constancia" (UC-PAY-017): the number and the date of SAT's certificate of one withholding. A row that has one opens the
 * dialog with it filled, to change it or to clear it ("Quitar constancia", both fields null, A1). The withholding's version on screen
 * goes as `If-Match`; a refusal is said under the form, and a change of the row elsewhere (`412`, `PAY_WITHHOLDING_STATUS_INVALID`)
 * closes the dialog with `'reload'` so the page reads the list again.
 */
@Component({
  selector: 'bba-certificate-dialog',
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
    <h2 mat-dialog-title>{{ 'purchasing.certificate.title' | translate }}</h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        <div class="form-stack">
          <p class="note" data-testid="certificate-subject">
            {{
              (withholding.paymentNumber ? 'purchasing.certificate.subject' : 'purchasing.certificate.subjectAtApplication')
                | translate
                  : {
                      supplier: withholding.supplier.legalName,
                      invoice: withholding.invoice.number,
                      amount: money(withholding.amount),
                      payment: withholding.paymentNumber
                    }
            }}
          </p>
          <bba-field
            data-testid="certificate-number"
            [label]="'purchasing.certificate.number' | translate"
            [control]="form.controls.number"
            [maxLength]="numberLength"
            name="certificateNumber"
          />
          <bba-date-input
            data-testid="certificate-date"
            [label]="'purchasing.certificate.date' | translate"
            [control]="form.controls.date"
            [min]="withholding.withholdingDate"
            [max]="today"
            name="certificateDate"
          />
        </div>
        @if (failure(); as failed) {
          <div class="form-error" role="alert" data-testid="certificate-failure">
            <mat-icon aria-hidden="true">error</mat-icon>
            <span>{{ failed.key | translate: failed.params }}</span>
          </div>
        }
      </mat-dialog-content>
      <mat-dialog-actions align="end">
        <bba-button variant="text" [label]="'purchasing.certificate.cancel' | translate" [disabled]="saving()" (clicked)="cancel()" />
        @if (hasCertificate) {
          <bba-button
            variant="outlined"
            tone="warn"
            data-testid="clear-certificate"
            [label]="'purchasing.certificate.clear' | translate"
            [disabled]="saving()"
            (clicked)="clear()"
          />
        }
        <bba-button
          type="submit"
          variant="filled"
          icon="check"
          data-testid="confirm-certificate"
          [label]="'purchasing.certificate.confirm' | translate"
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
export class CertificateDialog {
  private readonly data = inject<CertificateDialogData>(MAT_DIALOG_DATA);
  private readonly dialogRef = inject<MatDialogRef<CertificateDialog, IsrWithholdingResponse | 'reload'>>(MatDialogRef);
  private readonly api = inject(PayApi);

  protected readonly withholding = this.data.withholding;
  protected readonly hasCertificate = !!this.withholding.certificateNumber;
  protected readonly today = todayInGuatemala();
  protected readonly numberLength = CERTIFICATE_LENGTH;
  protected readonly form = new FormGroup({
    number: new FormControl(this.withholding.certificateNumber ?? '', {
      nonNullable: true,
      validators: [Validators.required, Validators.maxLength(CERTIFICATE_LENGTH), this.format]
    }),
    date: new FormControl(this.withholding.certificateDate ?? '', { nonNullable: true, validators: Validators.required })
  });
  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  /** The reference's alphabet: letters, digits, dashes, slashes and spaces (UC-PAY-017 E2). */
  private format(control: { value: string | null }) {
    return referenceTextFault(control.value ?? '') ? { server: { key: 'purchasing.certificate.numberInvalid', params: {} } } : null;
  }

  protected cancel(): void {
    if (!this.saving()) this.dialogRef.close();
  }

  protected save(): Promise<void> {
    this.form.markAllAsTouched();
    if (this.form.invalid) return Promise.resolve();
    return this.send(this.form.controls.number.value.trim(), this.form.controls.date.value);
  }

  /** UC-PAY-017 A1: both fields null clear the certificate. */
  protected clear(): Promise<void> {
    return this.send(null, null);
  }

  private async send(certificateNumber: string | null, certificateDate: string | null): Promise<void> {
    if (this.saving()) return;
    this.saving.set(true);
    this.failure.set(null);
    this.dialogRef.disableClose = true;
    try {
      const saved = await firstValueFrom(
        this.api.updateIsrWithholdingCertificate(
          { path: { id: this.withholding.id }, header: { 'If-Match': `"${this.withholding.version}"` } },
          { certificateNumber, certificateDate }
        )
      );
      this.dialogRef.close(saved);
    } catch (error) {
      const failure = toApiError(error);
      if (['VERSION_CONFLICT', 'PAY_WITHHOLDING_STATUS_INVALID', 'RESOURCE_NOT_FOUND'].includes(failure.code)) {
        this.dialogRef.close('reload');
        return;
      }
      for (const item of failure.fieldErrors) {
        const control =
          item.field === 'certificateNumber'
            ? this.form.controls.number
            : item.field === 'certificateDate'
              ? this.form.controls.date
              : null;
        control?.setErrors({ server: { key: fieldErrorKey(item.code), params: item.params } });
        control?.markAsTouched();
      }
      this.failure.set({ key: errorKey(failure.code), params: { ...failure.params } as Record<string, unknown> });
      this.saving.set(false);
      this.dialogRef.disableClose = false;
    }
  }
}
