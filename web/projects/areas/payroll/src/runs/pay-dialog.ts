import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { PayrollRunResponse } from '@bba/api';
import { PrlApi } from '@bba/api/prl';
import { TreApi } from '@bba/api/tre';
import { IdempotencyKey, errorKey, fieldErrorKey, toApiError } from '@bba/core';
import { ButtonComponent, DateInputComponent, type SelectOption, SelectComponent, formatMoney, todayInGuatemala } from '@bba/ui';
import { TranslatePipe } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';

/** What the dialog is opened with: the run to pay. */
export interface PayRunData {
  readonly run: PayrollRunResponse;
}

/**
 * "Pagar planilla" (UC-PRL-026): the bank account the net leaves and the payment's date, not before the period's end. One payment pays
 * the run's whole net in one entry; the API refuses employees whose bank details are not verified (`PRL_BANK_NOT_VERIFIED`). Closes
 * with the paid run.
 */
@Component({
  selector: 'bba-pay-run-dialog',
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
    <h2 mat-dialog-title>{{ 'payroll.runs.pay.title' | translate }}</h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        <p class="text-secondary intro">{{ 'payroll.runs.pay.intro' | translate: { number: run.number, net: net } }}</p>
        <div class="form-stack">
          <bba-select
            data-testid="pay-bank"
            [label]="'payroll.runs.pay.bank' | translate"
            [control]="form.controls.bankAccountId"
            [options]="bankOptions()"
          />
          <bba-date-input
            data-testid="pay-date"
            name="date"
            [label]="'payroll.runs.pay.date' | translate"
            [control]="form.controls.date"
            [min]="run.periodEnd"
          />
        </div>
        @if (failure(); as failure) {
          <div class="form-error" role="alert" data-testid="pay-run-error">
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
          [label]="'payroll.runs.pay.confirm' | translate"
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
export class PayRunDialog implements OnInit {
  private readonly dialogRef = inject<MatDialogRef<PayRunDialog, PayrollRunResponse>>(MatDialogRef);
  private readonly data = inject<PayRunData>(MAT_DIALOG_DATA);
  private readonly api = inject(PrlApi);
  private readonly treasury = inject(TreApi);
  private readonly key = new IdempotencyKey();

  protected readonly run = this.data.run;
  protected readonly net = formatMoney(this.data.run.net);
  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);
  protected readonly bankOptions = signal<SelectOption[]>([]);

  protected readonly form = new FormGroup({
    bankAccountId: new FormControl<string | null>(null, [Validators.required]),
    date: new FormControl(laterOf(todayInGuatemala(), this.data.run.periodEnd), { nonNullable: true, validators: [Validators.required] })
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
      const run = await firstValueFrom(
        this.api.payPayrollRun(
          { path: { id: this.run.id }, header: { 'Idempotency-Key': this.key.current() } },
          { bankAccountId: this.form.controls.bankAccountId.value as string, date: this.form.controls.date.value }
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

/** The later of two ISO dates (they compare as text). */
function laterOf(a: string, b: string): string {
  return a > b ? a : b;
}
