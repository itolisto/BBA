import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { ContributionPaymentResponse } from '@bba/api';
import { PrlApi } from '@bba/api/prl';
import { TreApi } from '@bba/api/tre';
import { IdempotencyKey, errorKey, fieldErrorKey, toApiError } from '@bba/core';
import { ButtonComponent, DateInputComponent, type SelectOption, SelectComponent, formatMoney, todayInGuatemala } from '@bba/ui';
import { TranslatePipe } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { type ContributionKind, monthLabel } from './contributions-rules';

/** What the dialog is opened with: the kind and month to pay and what is left to pay of it. */
export interface PayContributionData {
  readonly kind: ContributionKind;
  readonly month: string;
  readonly left: number;
}

/**
 * "Pagar cuotas" (UC-PRL-030): the bank account the month's IGSS (with INTECAP) or IRTRA leaves and the payment's date. The amount is
 * what the month's approved runs owe, never typed; the payment posts when recorded (BR-PRL-035). Closes with the payment.
 */
@Component({
  selector: 'bba-pay-contribution-dialog',
  imports: [
    MatDialogTitle,
    MatDialogContent,
    MatDialogActions,
    MatIcon,
    ReactiveFormsModule,
    ButtonComponent,
    DateInputComponent,
    SelectComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ 'payroll.contributions.pay.title' | translate }}</h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        <p class="text-secondary intro">
          {{
            'payroll.contributions.pay.intro'
              | translate: { kind: 'payroll.contributions.kind.' + data.kind | translate, month: month, amount: amount }
          }}
        </p>
        <div class="form-stack">
          <bba-select
            data-testid="pay-bank"
            [label]="'payroll.contributions.pay.bank' | translate"
            [control]="form.controls.bankAccountId"
            [options]="bankOptions()"
          />
          <bba-date-input
            data-testid="pay-date"
            name="date"
            [label]="'payroll.contributions.pay.date' | translate"
            [control]="form.controls.date"
          />
        </div>
        @if (failure(); as failure) {
          <div class="form-error" role="alert" data-testid="pay-contribution-error">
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
          data-testid="save-pay"
          [label]="'payroll.contributions.pay.confirm' | translate"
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
export class PayContributionDialog implements OnInit {
  private readonly dialogRef = inject<MatDialogRef<PayContributionDialog, ContributionPaymentResponse>>(MatDialogRef);
  protected readonly data = inject<PayContributionData>(MAT_DIALOG_DATA);
  private readonly api = inject(PrlApi);
  private readonly treasury = inject(TreApi);
  private readonly key = new IdempotencyKey();

  protected readonly month = monthLabel(this.data.month);
  protected readonly amount = formatMoney(this.data.left);
  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);
  protected readonly bankOptions = signal<SelectOption[]>([]);

  protected readonly form = new FormGroup({
    bankAccountId: new FormControl<string | null>(null, [Validators.required]),
    date: new FormControl(todayInGuatemala(), { nonNullable: true, validators: [Validators.required] })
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
    if (this.form.invalid) return;
    this.saving.set(true);
    this.failure.set(null);
    this.dialogRef.disableClose = true;
    try {
      const payment = await firstValueFrom(
        this.api.payPayrollContribution(
          { header: { 'Idempotency-Key': this.key.current() } },
          {
            kind: this.data.kind,
            month: this.data.month,
            bankAccountId: this.form.controls.bankAccountId.value as string,
            date: this.form.controls.date.value
          }
        )
      );
      this.dialogRef.close(payment);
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
