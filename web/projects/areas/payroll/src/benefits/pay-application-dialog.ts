import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import { TreApi } from '@bba/api/tre';
import { IdempotencyKey, errorKey, fieldErrorKey, toApiError } from '@bba/core';
import {
  ButtonComponent,
  DateInputComponent,
  FieldComponent,
  type SelectOption,
  SelectComponent,
  formatMoney,
  todayInGuatemala
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { BenefitApi } from './benefits-api';
import type { BenefitApplication, PayMethod } from './benefits-models';
import { BENEFIT_LIMITS, benefitErrorParams, referenceValid } from './benefits-rules';

export interface PayApplicationDialogData {
  readonly application: BenefitApplication;
}

const METHODS: readonly PayMethod[] = ['TRANSFERENCIA', 'CHEQUE'];

/**
 * "Pagar" an authorised application (UC-PRL-071, BR-PRL-050): the active GTQ bank account the amount leaves, the payment's date (not
 * before the application's date nor after today), and the voucher: a transfer's reference (3 to 40 characters) or a cheque's number
 * (1 to 20 digits). One entry EG debits the benefit's provision and credits the bank. The API refuses a payer who requested or
 * approved the application (`PRL_PAYER_NOT_INDEPENDENT`), a transfer to an employee whose bank details are not verified
 * (`PRL_BANK_NOT_VERIFIED`; a cheque needs none), a reference the account already holds (`TRE_REFERENCE_DUPLICATE`) and an amount
 * above the balance now (`PRL_BENEFIT_BALANCE_EXCEEDED`). Closes with the paid application.
 */
@Component({
  selector: 'bba-pay-application-dialog',
  imports: [
    MatDialogTitle,
    MatDialogContent,
    MatDialogActions,
    MatIcon,
    ReactiveFormsModule,
    ButtonComponent,
    DateInputComponent,
    FieldComponent,
    SelectComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ 'payroll.benefits.pay.title' | translate }}</h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        <p class="text-secondary intro" data-testid="pay-application-intro">
          {{ 'payroll.benefits.pay.intro' | translate: { code: application.employee.code, benefit: benefitLabel, amount: amount } }}
        </p>
        <div class="form-stack">
          <bba-select
            data-testid="pay-application-bank"
            [label]="'payroll.runs.pay.bank' | translate"
            [control]="form.controls.bankAccountId"
            [options]="bankOptions()"
          />
          <bba-date-input
            data-testid="pay-application-date"
            name="date"
            [label]="'payroll.runs.pay.date' | translate"
            [control]="form.controls.date"
            [min]="application.date"
            [max]="today"
          />
          <bba-select
            data-testid="pay-application-method"
            [label]="'payroll.benefits.pay.method' | translate"
            [control]="form.controls.method"
            [options]="methodOptions"
          />
          <bba-field
            data-testid="pay-application-reference"
            name="reference"
            [label]="
              (form.controls.method.value === 'CHEQUE' ? 'payroll.benefits.pay.chequeNumber' : 'payroll.runs.pay.reference') | translate
            "
            [hint]="
              (form.controls.method.value === 'CHEQUE' ? 'payroll.benefits.pay.chequeHint' : 'payroll.runs.pay.referenceHint') | translate
            "
            [control]="form.controls.reference"
            [maxLength]="form.controls.method.value === 'CHEQUE' ? 20 : limits.transferReference.max"
          />
        </div>
        @if (failure(); as failure) {
          <div class="form-error" role="alert" data-testid="pay-application-error">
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
          data-testid="save-pay-application"
          [label]="'payroll.benefits.pay.confirm' | translate"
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
export class PayApplicationDialog implements OnInit {
  private readonly data = inject<PayApplicationDialogData>(MAT_DIALOG_DATA);
  private readonly dialogRef = inject<MatDialogRef<PayApplicationDialog, BenefitApplication>>(MatDialogRef);
  private readonly api = inject(BenefitApi);
  private readonly treasury = inject(TreApi);
  private readonly translate = inject(TranslateService);
  private readonly key = new IdempotencyKey();

  protected readonly application = this.data.application;
  protected readonly today = todayInGuatemala();
  protected readonly limits = BENEFIT_LIMITS;
  protected readonly amount = formatMoney(this.data.application.amount);
  protected readonly benefitLabel = this.translate.instant(`payroll.benefits.kind.${this.data.application.benefit}`) as string;
  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);
  protected readonly bankOptions = signal<SelectOption[]>([]);
  protected readonly methodOptions: SelectOption[] = METHODS.map((value) => ({
    value,
    label: this.translate.instant(`payroll.paymentMethods.${value}`) as string
  }));

  protected readonly form = new FormGroup({
    bankAccountId: new FormControl<string | null>(null, [Validators.required]),
    date: new FormControl(this.today, { nonNullable: true, validators: [Validators.required] }),
    method: new FormControl<string | null>('TRANSFERENCIA', [Validators.required]),
    reference: new FormControl('', { nonNullable: true, validators: [Validators.required] })
  });

  async ngOnInit(): Promise<void> {
    try {
      const accounts = await firstValueFrom(this.treasury.listBankAccounts({ query: { size: 200, active: true } }));
      this.bankOptions.set(
        accounts.items
          .filter((account) => account.active && account.currency === 'GTQ')
          .map((account) => ({ value: account.id, label: `${account.name} · ${account.bankName}` }))
      );
    } catch (error) {
      const failure = toApiError(error);
      this.failure.set({ key: errorKey(failure.code), params: failure.params });
    }
  }

  protected cancel(): void {
    if (!this.saving()) this.dialogRef.close();
  }

  protected async save(): Promise<void> {
    if (this.saving()) return;
    this.form.markAllAsTouched();
    const v = this.form.getRawValue();
    if (!referenceValid(v.method, v.reference)) {
      this.form.controls.reference.setErrors({ server: { key: 'core.fieldErrors.INVALID_FORMAT', params: {} } });
      return;
    }
    if (this.form.invalid) return;
    this.saving.set(true);
    this.failure.set(null);
    this.dialogRef.disableClose = true;
    try {
      const paid = await firstValueFrom(
        this.api.payApplication(this.application.id, this.key.current(), {
          bankAccountId: v.bankAccountId as string,
          date: v.date,
          method: v.method as PayMethod,
          reference: v.reference.trim()
        })
      );
      this.dialogRef.close(paid);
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
      } else if (failure.code === 'PRL_PAYER_NOT_INDEPENDENT') {
        // The run's text names the run's steps; an application's payer is neither who requested nor who approved it (BR-PRL-050).
        this.failure.set({ key: 'payroll.benefits.pay.notIndependent', params: { role: failure.params['role'] ?? '' } });
      } else {
        this.failure.set({ key: errorKey(failure.code), params: benefitErrorParams(failure) });
      }
      this.saving.set(false);
      this.dialogRef.disableClose = false;
    }
  }
}
