import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { type AbstractControl, FormControl, FormGroup, ReactiveFormsModule, type ValidationErrors, Validators } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import { Router } from '@angular/router';
import type { CashSessionResponse } from '@bba/api';
import { PosApi } from '@bba/api/pos';
import { IdempotencyKey, SessionStore, errorKey, fieldErrorKey, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  FieldComponent,
  MoneyInputComponent,
  type SelectOption,
  SelectComponent,
  formatMoney
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { SLIP_REFERENCE_LENGTH, SLIP_REFERENCE_PATTERN, availableToDeposit } from '../cash-rules';

export interface DepositDialogData {
  readonly session: CashSessionResponse;
}

/** What the dialog answers: the session after the deposit, or after a refusal that changed what the page shows (E5). */
export type DepositDialogResult = { readonly saved: CashSessionResponse } | { readonly reload: true };

function slipText(control: AbstractControl<string>): ValidationErrors | null {
  const text = (control.value ?? '').trim();
  return text === '' || SLIP_REFERENCE_PATTERN.test(text) ? null : { server: { key: 'sales.cash.deposit.slipInvalid', params: {} } };
}

/**
 * "Registrar depósito" (UC-POS-004): the session's expected cash, the bank account (from `depositAccounts`, the active GTQ accounts
 * the API offers the session's cashier), the amount (from Q0.01 up to the expected cash) and the slip's number; it says the deposit
 * posts at once to the bank account and stays pending bank reconciliation. One `Idempotency-Key` per body (a corrected retry is a new
 * intention). An amount above the expected cash now (E3) says the figure; a closed session (E5) closes the dialog and reloads.
 */
@Component({
  selector: 'bba-deposit-dialog',
  imports: [
    MatDialogTitle,
    MatDialogContent,
    MatDialogActions,
    MatIcon,
    ReactiveFormsModule,
    BannerComponent,
    ButtonComponent,
    FieldComponent,
    SelectComponent,
    MoneyInputComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ 'sales.cash.deposit.title' | translate: { number: session.number } }}</h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        <div class="form-stack">
          <dl class="expected">
            <dt class="text-caption">{{ 'sales.cash.deposit.expected' | translate }}</dt>
            <dd class="figure" data-testid="deposit-expected">Q {{ money(session.expectedCash) }}</dd>
            <dt class="text-caption">{{ 'sales.cash.deposit.available' | translate }}</dt>
            <dd class="figure" data-testid="deposit-available">Q {{ money(available()) }}</dd>
            <dd class="text-caption text-secondary">
              {{ (session.status === 'CERRADA' ? 'sales.cash.toDepositHint' : 'sales.cash.deposit.availableHint') | translate }}
            </dd>
          </dl>
          @if (accounts.length === 0) {
            <bba-banner tone="warning" data-testid="no-deposit-account">{{ 'sales.cash.deposit.noAccount' | translate }}</bba-banner>
          }
          <bba-select
            data-testid="deposit-account"
            [label]="'sales.cash.deposit.bankAccount' | translate"
            [control]="form.controls.bankAccountId"
            [options]="accounts"
          />
          <bba-money-input
            data-testid="deposit-amount"
            [label]="'sales.cash.deposit.amount' | translate"
            [control]="form.controls.amount"
            name="amount"
          />
          <bba-field
            data-testid="deposit-slip"
            [label]="'sales.cash.deposit.slip' | translate"
            [control]="form.controls.slipReference"
            [maxLength]="slipLength"
            [hint]="'sales.cash.deposit.slipHint' | translate"
            name="slipReference"
          />
          <p class="text-secondary note">{{ 'sales.cash.deposit.note' | translate }}</p>
        </div>
        @if (failure(); as failed) {
          <div class="form-error" role="alert" data-testid="deposit-failure">
            <mat-icon aria-hidden="true">error</mat-icon>
            <span>{{ failed.key | translate: failed.params }}</span>
          </div>
          @if (failed.systemAccounts) {
            <bba-button
              variant="text"
              icon="account_tree"
              [label]="'sales.form.systemAccounts' | translate"
              (clicked)="goToSystemAccounts()"
            />
          }
        }
      </mat-dialog-content>
      <mat-dialog-actions align="end">
        <bba-button variant="text" [label]="'sales.cash.cancel' | translate" [disabled]="saving()" (clicked)="cancel()" />
        <bba-button
          type="submit"
          variant="filled"
          icon="account_balance"
          data-testid="confirm-deposit"
          [label]="'sales.cash.deposit.confirm' | translate"
          [loading]="saving()"
        />
      </mat-dialog-actions>
    </form>
  `,
  styles: `
    form {
      display: contents;
    }
    .expected {
      margin: 0;
    }
    .expected dd {
      margin: 0;
    }
    .figure {
      font-variant-numeric: tabular-nums;
      font-weight: var(--font-weight-semibold);
      font-size: var(--font-size-subheading);
    }
    .note {
      margin: 0;
    }
    .form-error {
      margin-top: var(--space-4);
    }
  `
})
export class DepositDialog {
  private readonly data = inject<DepositDialogData>(MAT_DIALOG_DATA);
  private readonly dialogRef = inject<MatDialogRef<DepositDialog, DepositDialogResult>>(MatDialogRef);
  private readonly api = inject(PosApi);
  private readonly router = inject(Router);
  private readonly translate = inject(TranslateService);
  private readonly store = inject(SessionStore);
  private readonly key = new IdempotencyKey();
  private sentBody: string | null = null;

  protected readonly session = this.data.session;
  protected readonly slipLength = SLIP_REFERENCE_LENGTH;
  /** BR-POS-002 (7d fix round): the documents' cash, without the float; E3 updates it from the server's `available`. */
  protected readonly available = signal(availableToDeposit(this.session));
  protected readonly accounts: SelectOption[] = (this.session.depositAccounts ?? []).map((account) => ({
    value: account.id,
    label: `${account.name} · ${account.bankName}`
  }));
  protected readonly form = new FormGroup({
    bankAccountId: new FormControl<string | null>(this.accounts.length === 1 ? this.accounts[0].value : null, Validators.required),
    amount: new FormControl<number | null>(null, [
      Validators.required,
      required('sales.cash.deposit.amountPositive'),
      (control: AbstractControl<number | null>) => this.amountRange(control)
    ]),
    slipReference: new FormControl('', {
      nonNullable: true,
      validators: [Validators.required, required('sales.cash.deposit.slipRequired'), Validators.maxLength(SLIP_REFERENCE_LENGTH), slipText]
    })
  });
  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown>; systemAccounts?: boolean } | null>(null);

  /** UC-POS-004 E2, E3: from 1 cent up to the documents' cash the page shows (the server checks it again under the session's lock). */
  private amountRange(control: AbstractControl<number | null>): ValidationErrors | null {
    const value = control.value;
    if (value === null) return null;
    if (value < 1) return { server: { key: 'sales.cash.deposit.amountPositive', params: {} } };
    const available = this.available?.() ?? availableToDeposit(this.session);
    return value > available
      ? { server: { key: 'sales.cash.deposit.aboveAvailable', params: { available: formatMoney(Math.max(available, 0)) } } }
      : null;
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  protected cancel(): void {
    if (!this.saving()) this.dialogRef.close();
  }

  protected goToSystemAccounts(): void {
    this.dialogRef.close();
    void this.router.navigate(['/contabilidad/cuentas-del-sistema']);
  }

  protected async save(): Promise<void> {
    if (this.saving()) return;
    this.form.controls.amount.updateValueAndValidity({ emitEvent: false });
    this.form.markAllAsTouched();
    if (this.form.invalid) return;
    const value = this.form.getRawValue();
    const body = { bankAccountId: value.bankAccountId!, amount: value.amount!, slipReference: value.slipReference.trim() };
    const text = JSON.stringify(body);
    if (this.sentBody !== null && this.sentBody !== text) this.key.renew();
    this.sentBody = text;
    this.saving.set(true);
    this.failure.set(null);
    this.dialogRef.disableClose = true;
    try {
      const saved = await firstValueFrom(
        this.api.depositCash({ path: { id: this.session.id }, header: { 'Idempotency-Key': this.key.current() } }, body)
      );
      this.dialogRef.close({ saved });
    } catch (error) {
      const failure = toApiError(error);
      const params = { ...failure.params } as Record<string, unknown>;
      if (failure.code === 'POS_SESSION_NOT_OPEN') {
        // E5: closed in another tab; the page shows what is stored now.
        this.dialogRef.close({ reload: true });
        return;
      }
      if (failure.fieldErrors.length > 0) {
        for (const field of failure.fieldErrors) {
          const control = this.form.get(field.field);
          // P5: the slip's REQUIRED reads as the use case says, from the server as from the page.
          const key =
            field.field === 'slipReference' && field.code === 'REQUIRED' ? 'sales.cash.deposit.slipRequired' : fieldErrorKey(field.code);
          control?.setErrors({ server: { key, params: field.params } });
          control?.markAsTouched();
        }
        this.failure.set({ key: 'sales.cash.invalid', params: {} });
      } else if (failure.code === 'POS_DEPOSIT_ABOVE_EXPECTED') {
        // E3: the documents' cash now (a void since the page was read lowers it); the dialog keeps the values.
        if (typeof params['available'] === 'number') this.available.set(params['available']);
        this.form.controls.amount.updateValueAndValidity();
        this.failure.set({
          key: errorKey(failure.code),
          params: { available: formatMoney(Number(params['available'] ?? 0)), amount: formatMoney(Number(params['amount'] ?? 0)) }
        });
      } else if (failure.code === 'SAL_SYSTEM_ACCOUNT_MISSING') {
        // E7: the CASH role names no account; who may set it is pointed to "Cuentas del sistema" (UC-COA-007).
        this.failure.set({
          key: 'sales.cash.roleMissing',
          params: { role: this.roleLabel(String(params['role'] ?? 'CASH')) },
          systemAccounts: this.store.can('account.update')
        });
      } else if (failure.code === 'JRN_PERIOD_CLOSED') {
        this.failure.set({ key: 'sales.cash.periodClosed', params: { period: period(params) } });
      } else {
        this.failure.set({ key: errorKey(failure.code), params });
      }
      this.saving.set(false);
      this.dialogRef.disableClose = false;
    }
  }

  private roleLabel(role: string): string {
    const key = `sales.role.${role}`;
    const text = this.translate.instant(key) as string;
    return text === key ? role : text;
  }
}

/** A period as its text shows it: MM/YYYY. */
export function period(params: Record<string, unknown>): string {
  return `${String(params['month'] ?? '').padStart(2, '0')}/${String(params['year'] ?? '')}`;
}

/** A required field with the use case's own text (P5 of the 7d parity check) instead of the generic one; a blank text is empty. */
export function required(key: string) {
  return (control: AbstractControl<unknown>): ValidationErrors | null => {
    const value = control.value;
    const empty = value === null || value === undefined || (typeof value === 'string' && value.trim() === '');
    return empty ? { server: { key, params: {} } } : null;
  };
}
