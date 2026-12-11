import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import { type AbstractControl, FormControl, FormGroup, ReactiveFormsModule, type ValidationErrors, Validators } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { AdvanceRefundResponse, AdvanceResponse } from '@bba/api';
import { PayApi } from '@bba/api/pay';
import { TreApi } from '@bba/api/tre';
import { IdempotencyKey, errorKey, fieldErrorKey, toApiError } from '@bba/core';
import {
  ButtonComponent,
  DateInputComponent,
  FieldComponent,
  MoneyInputComponent,
  type SelectOption,
  SelectComponent,
  formatDate,
  formatMoney,
  todayInGuatemala
} from '@bba/ui';
import { TranslatePipe } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { REFUND_REFERENCE_LENGTH, refundMinDate } from '../advance-rules';

export interface RefundDialogData {
  readonly advance: AdvanceResponse;
}

const PAGE_SIZE = 100;

/**
 * "Registrar reintegro" (UC-PAY-033) on a paid advance with a balance: money the supplier gives back, deposited in one of the
 * company's bank accounts. Cuenta bancaria (active, GTQ), Fecha (today; not before the advance nor its payment), Monto (the balance,
 * at most it), Referencia del depósito (1 to 40, claimed once per bank account, BR-TRE-018). One `Idempotency-Key` per intention.
 * The refund posts its IN entry at once (debit the bank, credit the advance's account); closes with the refund.
 */
@Component({
  selector: 'bba-refund-dialog',
  imports: [
    MatDialogTitle,
    MatDialogContent,
    MatDialogActions,
    MatIcon,
    ReactiveFormsModule,
    ButtonComponent,
    FieldComponent,
    SelectComponent,
    DateInputComponent,
    MoneyInputComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ 'purchasing.refundDialog.title' | translate: { number: advance.number } }}</h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        <p class="text-secondary intro" data-testid="refund-subject">
          {{
            'purchasing.refundDialog.subject'
              | translate: { supplier: advance.supplier.legalName, balance: money(advance.balance), date: date(minDate) }
          }}
        </p>
        <div class="form-stack">
          <bba-select
            data-testid="refund-bank"
            [label]="'purchasing.refund.bankAccount' | translate"
            [control]="form.controls.bankAccountId"
            [options]="banks()"
          />
          <div class="pair">
            <bba-date-input
              data-testid="refund-date"
              [label]="'purchasing.refund.date' | translate"
              [control]="form.controls.refundDate"
              [min]="minDate"
              [max]="today"
              name="refundDate"
            />
            <bba-money-input
              data-testid="refund-amount"
              [label]="'purchasing.refund.amount' | translate"
              [control]="form.controls.amount"
              [hint]="'purchasing.refundDialog.amountHint' | translate: { balance: money(advance.balance) }"
              name="amount"
            />
          </div>
          <bba-field
            data-testid="refund-reference"
            [label]="'purchasing.refund.reference' | translate"
            [control]="form.controls.reference"
            [maxLength]="referenceLength"
            name="reference"
          />
          <p class="text-secondary text-caption intro">{{ 'purchasing.refundDialog.posts' | translate }}</p>
        </div>
        @if (failure(); as failed) {
          <div class="form-error" role="alert" data-testid="refund-error">
            <mat-icon aria-hidden="true">error</mat-icon>
            <span>{{ failed.key | translate: failed.params }}</span>
          </div>
        }
      </mat-dialog-content>
      <mat-dialog-actions align="end">
        <bba-button variant="text" [label]="'purchasing.refundDialog.cancel' | translate" [disabled]="saving()" (clicked)="cancel()" />
        <bba-button
          type="submit"
          variant="filled"
          icon="undo"
          data-testid="refund-save"
          [label]="'purchasing.refundDialog.save' | translate"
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
    .intro {
      margin: 0 0 var(--space-3);
    }
    .pair {
      display: grid;
      grid-template-columns: 1fr 1fr;
      gap: var(--space-3);
      @include bp.down(xs) {
        grid-template-columns: 1fr;
      }
    }
  `
})
export class RefundDialog implements OnInit {
  private readonly data = inject<RefundDialogData>(MAT_DIALOG_DATA);
  private readonly dialogRef = inject<MatDialogRef<RefundDialog, AdvanceRefundResponse>>(MatDialogRef);
  private readonly api = inject(PayApi);
  private readonly treasury = inject(TreApi);

  protected readonly advance = this.data.advance;
  protected readonly today = todayInGuatemala();
  protected readonly minDate = refundMinDate(this.advance);
  protected readonly referenceLength = REFUND_REFERENCE_LENGTH;
  private readonly key = new IdempotencyKey();
  protected readonly banks = signal<SelectOption[]>([]);
  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);

  protected readonly form = new FormGroup({
    bankAccountId: new FormControl<string | null>(null, { validators: [Validators.required] }),
    refundDate: new FormControl(this.today, { nonNullable: true, validators: [Validators.required] }),
    amount: new FormControl<number | null>(this.advance.balance, {
      validators: [Validators.required, upTo(this.advance.balance)]
    }),
    reference: new FormControl('', {
      nonNullable: true,
      validators: [Validators.required, Validators.maxLength(REFUND_REFERENCE_LENGTH), notBlank]
    })
  });

  ngOnInit(): void {
    void this.loadBanks();
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  protected date(iso: string): string {
    return formatDate(iso);
  }

  protected cancel(): void {
    if (!this.saving()) this.dialogRef.close();
  }

  protected async save(): Promise<void> {
    if (this.saving()) return;
    this.form.markAllAsTouched();
    if (this.form.invalid) return;
    const v = this.form.getRawValue();
    this.saving.set(true);
    this.failure.set(null);
    this.dialogRef.disableClose = true;
    try {
      const saved = await firstValueFrom(
        this.api.createAdvanceRefund(
          { header: { 'Idempotency-Key': this.key.current() } },
          {
            advanceId: this.advance.id,
            bankAccountId: v.bankAccountId!,
            refundDate: v.refundDate,
            amount: v.amount!,
            reference: v.reference.trim()
          }
        )
      );
      this.dialogRef.close(saved);
    } catch (error) {
      const failure = toApiError(error);
      if (failure.status >= 400 && failure.status < 500 && failure.code !== 'IDEMPOTENCY_IN_PROGRESS') this.key.renew();
      for (const field of failure.fieldErrors) {
        const control = this.form.get(field.field);
        control?.setErrors({ server: { key: fieldErrorKey(field.code), params: field.params } });
        control?.markAsTouched();
      }
      if (failure.code === 'TRE_REFERENCE_DUPLICATE') {
        this.form.controls.reference.setErrors({ server: { key: 'purchasing.bankReference.used', params: {} } });
        this.form.controls.reference.markAsTouched();
      }
      const first = failure.fieldErrors[0];
      const params = { ...failure.params } as Record<string, unknown>;
      // PAY_REFUND_ABOVE_BALANCE names what is left in cents.
      if (typeof params['available'] === 'number') params['available'] = formatMoney(params['available']);
      this.failure.set(first ? { key: fieldErrorKey(first.code), params: first.params } : { key: errorKey(failure.code), params });
      this.saving.set(false);
      this.dialogRef.disableClose = false;
    }
  }

  /** The active bank accounts in GTQ (UC-PAY-033 E5); the first is chosen when it is the only one. */
  private async loadBanks(): Promise<void> {
    try {
      const options: SelectOption[] = [];
      for (let page = 1; ; page++) {
        const answer = await firstValueFrom(this.treasury.listBankAccounts({ query: { page, size: PAGE_SIZE, active: true } }));
        for (const bank of answer.items) {
          if (bank.currency === 'GTQ') options.push({ value: bank.id, label: `${bank.name} · ${bank.bankName} ${bank.accountNumber}` });
        }
        if (!answer.page.hasNext) break;
      }
      this.banks.set(options);
      if (options.length === 1) this.form.controls.bankAccountId.setValue(options[0].value);
    } catch (error) {
      const failure = toApiError(error);
      this.failure.set({ key: errorKey(failure.code), params: failure.params });
    }
  }
}

function upTo(max: number) {
  return (control: AbstractControl<number | null>): ValidationErrors | null =>
    control.value === null || (control.value >= 1 && control.value <= max)
      ? null
      : { server: { key: 'purchasing.refundDialog.amountInvalid', params: { balance: formatMoney(max) } } };
}

/** The deposit's reference: any text on one line (UC-PAY-033 E2), not blank. */
function notBlank(control: AbstractControl<string>): ValidationErrors | null {
  return control.value.trim() === '' ? { required: true } : null;
}
