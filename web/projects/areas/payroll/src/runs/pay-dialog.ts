import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import { type AbstractControl, FormControl, FormGroup, ReactiveFormsModule, type ValidationErrors, Validators } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { PayrollLotResponse, PayrollRunResponse } from '@bba/api';
import { PrlApi } from '@bba/api/prl';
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
import { TranslatePipe } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { CHEQUE_NUMBER, REFERENCE_LIMITS, isAdvance, payMethods, paymentSplit } from './runs-rules';

/** What the dialog is opened with: the run to pay and, since RUN-1, the lot (UC-PRL-074) whose payment it records. */
export interface PayRunData {
  readonly run: PayrollRunResponse;
  /** The lot to pay; absent for a run built before the lots, paid whole. */
  readonly lot?: PayrollLotResponse;
}

function chequeValidator(control: AbstractControl<string>): ValidationErrors | null {
  return control.value === '' || CHEQUE_NUMBER.test(control.value)
    ? null
    : { server: { key: 'core.fieldErrors.INVALID_FORMAT', params: {} } };
}

/**
 * "Pagar" a lot (UC-PRL-026, RUN-1): the bank account the net leaves (the run's first payment fixes it, `PRL_LOT_BANK_MISMATCH` after), the
 * payment's date (not before the period's end), the transfer's bank reference when anyone is paid by transfer, and the number of the cheque
 * of each employee paid by cheque, from the lot's lines. The payment posts the lot's two entries (NOM and PROV); the body carries the
 * `lotId`. A run built before the lots is paid whole, with no `lotId`. One payment pays the net in one entry whose bank credit has a line
 * for the transfer and one for each cheque. The API refuses a transfer employee whose bank
 * details are not verified (`PRL_BANK_NOT_VERIFIED`) or changed since the run was sent (`PRL_RECIPIENT_CHANGED`), a payer who prepared,
 * reviewed or approved the run, made an input of it or decided one of its held cases (`PRL_PAYER_NOT_INDEPENDENT`), cheques that are not the run's (`PRL_CHEQUES_MISMATCH`) and a reference the account already holds
 * (`TRE_REFERENCE_DUPLICATE`). A fortnight advance (T-PRL P2) is paid whole by one transfer, from `APROBADA`: no cheque is asked for it.
 * Closes with the paid run.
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
    FieldComponent,
    SelectComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ 'payroll.runs.pay.title' | translate }}</h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        <p class="text-secondary intro">
          {{ 'payroll.runs.pay.intro' | translate: { number: lot ? lot.number : run.number, net: net } }}
        </p>
        @if (advance) {
          <p class="text-secondary intro" data-testid="pay-advance-note">{{ 'payroll.runs.pay.advanceNote' | translate }}</p>
        }
        <p class="text-secondary intro" data-testid="pay-split">
          {{
            'payroll.runs.pay.summary'
              | translate
                : {
                    transfers: split.transfer,
                    transferTotal: money(split.transferTotal),
                    cheques: split.cheques,
                    chequeTotal: money(split.chequeTotal)
                  }
          }}
        </p>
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
          @if (split.transfer > 0) {
            <bba-field
              data-testid="pay-reference"
              name="transferReference"
              [label]="'payroll.runs.pay.reference' | translate"
              [hint]="'payroll.runs.pay.referenceHint' | translate"
              [control]="form.controls.transferReference"
              [maxLength]="limits.max"
            />
          }
          @for (cheque of cheques; track cheque.employee.fileId) {
            <bba-field
              data-testid="pay-cheque"
              [attr.data-code]="cheque.employee.employeeCode"
              inputMode="numeric"
              [name]="'cheque-' + cheque.employee.employeeCode"
              [label]="'payroll.runs.pay.cheque' | translate: { code: cheque.employee.employeeCode, amount: money(cheque.employee.net) }"
              [control]="cheque.control"
              [maxLength]="20"
            />
          }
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
  protected readonly lot = this.data.lot;
  protected readonly net = formatMoney(this.data.lot ? this.data.lot.amount : this.data.run.net);
  protected readonly advance = isAdvance(this.data.run.kind);
  /** The people paid: the lot's lines with the method taken when the run was sent, or the run's employees. An advance is one transfer. */
  private readonly payees = payMethods({
    kind: this.data.run.kind,
    employees: this.data.lot
      ? this.data.lot.lines.map((line) => ({
          fileId: line.employeeId,
          employeeCode: line.employeeCode,
          paymentMethod: line.method,
          net: line.net
        }))
      : this.data.run.employees
  });
  protected readonly split = paymentSplit(this.payees);
  protected readonly limits = REFERENCE_LIMITS;
  /** One number to type for each employee paid by cheque (a net of 0 is paid by neither method). */
  protected readonly cheques = this.payees
    .filter((employee) => employee.paymentMethod === 'CHEQUE' && employee.net > 0)
    .map((employee) => ({
      employee,
      control: new FormControl('', { nonNullable: true, validators: [Validators.required, chequeValidator] })
    }));
  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);
  protected readonly bankOptions = signal<SelectOption[]>([]);

  protected readonly form = new FormGroup({
    bankAccountId: new FormControl<string | null>(null, [Validators.required]),
    date: new FormControl(laterOf(todayInGuatemala(), this.data.run.periodEnd), { nonNullable: true, validators: [Validators.required] }),
    transferReference: new FormControl('', {
      nonNullable: true,
      validators: this.split.transfer > 0 ? [Validators.required, Validators.minLength(3), Validators.maxLength(40)] : []
    })
  });

  protected money(cents: number): string {
    return formatMoney(cents);
  }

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
    for (const cheque of this.cheques) cheque.control.markAsTouched();
    if (this.form.invalid || this.cheques.some((cheque) => cheque.control.invalid)) return;
    this.saving.set(true);
    this.failure.set(null);
    this.dialogRef.disableClose = true;
    try {
      const run = await firstValueFrom(
        this.api.payPayrollRun(
          { path: { id: this.run.id }, header: { 'Idempotency-Key': this.key.current() } },
          {
            bankAccountId: this.form.controls.bankAccountId.value as string,
            date: this.form.controls.date.value,
            ...(this.lot ? { lotId: this.lot.id } : {}),
            transferReference: this.split.transfer > 0 ? this.form.controls.transferReference.value.trim() : null,
            cheques: this.cheques.map((cheque) => ({ employeeId: cheque.employee.fileId, number: cheque.control.value.trim() }))
          }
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
