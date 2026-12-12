import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import { type AbstractControl, FormControl, FormGroup, ReactiveFormsModule, type ValidationErrors, Validators } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { BankAccountResponse } from '@bba/api';
import { CoaApi } from '@bba/api/coa';
import { TreApi } from '@bba/api/tre';
import { IdempotencyKey, SessionStore, errorKey, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  type ComboOption,
  ComboboxComponent,
  FieldComponent,
  type SelectOption,
  SelectComponent,
  formatInstant
} from '@bba/ui';
import { bankOptions } from '@bba/widgets';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import {
  ACCOUNT_TYPES,
  type AccountType,
  type BankAccountForm,
  bankFieldErrorKey,
  changeBody,
  createBody,
  isAccountNumber,
  ledgerOptions
} from '../bank-rules';

export interface BankAccountDialogData {
  /** The bank account to change, or null to create one. */
  readonly account: BankAccountResponse | null;
}

const NAME_LENGTH = 80;
const NUMBER_LENGTH = 30;
const ACCOUNTS_PAGE = 200;

/** BR-TRE-002: the number's shape, said in the field's own words. */
function accountNumberShape(control: AbstractControl<string>): ValidationErrors | null {
  const value = control.value.trim();
  return value === '' || isAccountNumber(value) ? null : { server: { key: 'treasury.dialog.numberShape', params: {} } };
}

/**
 * "Nueva cuenta bancaria" (UC-TRE-003) and "Editar" (UC-TRE-004): name, bank, type, number and the ledger account, picked from the
 * active posting asset accounts of the chart (BR-TRE-002, needs `account.read`); once the account has movements it is shown read-only
 * (UC-TRE-004 E6). The currency is quetzales and cannot change. A
 * create carries one `Idempotency-Key` for the dialog's life; a change sends only what changed with the version it opened with as
 * `If-Match`, and a `412` reloads the account, keeps what the user typed and says so. Closes with the saved account.
 */
@Component({
  selector: 'bba-bank-account-dialog',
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
    ComboboxComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>
      {{ (baseline() ? 'treasury.dialog.editTitle' : 'treasury.dialog.newTitle') | translate: { name: baseline()?.name } }}
    </h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        <div class="form-stack">
          @if (conflict(); as conflict) {
            <bba-banner tone="warning" data-testid="conflict">{{ 'treasury.dialog.conflict' | translate: conflict }}</bba-banner>
          }
          <bba-field
            [label]="'treasury.fields.name' | translate"
            [control]="form.controls.name"
            [maxLength]="nameLength"
            [hint]="'treasury.dialog.nameHint' | translate"
            name="name"
          />
          <div class="grid">
            <bba-field
              [label]="'treasury.fields.bankName' | translate"
              [control]="form.controls.bankName"
              [maxLength]="nameLength"
              name="bankName"
            />
            <bba-select
              data-field="bankCode"
              [label]="'treasury.fields.bankCode' | translate"
              [control]="form.controls.bankCode"
              [options]="banks"
            />
            <bba-select [label]="'treasury.fields.accountType' | translate" [control]="form.controls.accountType" [options]="types" />
            <bba-field
              [label]="'treasury.fields.accountNumber' | translate"
              [control]="form.controls.accountNumber"
              [maxLength]="numberLength"
              inputMode="numeric"
              [hint]="'treasury.dialog.numberHint' | translate"
              name="accountNumber"
            />
            <bba-field [label]="'treasury.fields.currency' | translate" [control]="currency" name="currency" />
          </div>
          @if (baseline()?.hasMovements) {
            <!-- UC-TRE-004 E6 (BR-TRE-002): a bank account with movements keeps its ledger account. -->
            <bba-field
              data-testid="ledger-locked"
              [label]="'treasury.fields.ledgerAccount' | translate"
              [control]="lockedLedger"
              [hint]="'treasury.dialog.ledgerLocked' | translate"
              name="ledgerAccount"
            />
          } @else if (canAccounts) {
            <bba-combobox
              data-field="ledgerAccountId"
              [label]="'treasury.fields.ledgerAccount' | translate"
              [control]="form.controls.ledgerAccountId"
              [options]="accounts()"
              [hint]="'treasury.dialog.ledgerHint' | translate"
            />
            @if (accountsFailed()) {
              <div class="accounts-failed">
                <bba-banner tone="danger">{{ 'treasury.dialog.accountsFailed' | translate }}</bba-banner>
                <bba-button variant="text" icon="refresh" [label]="'treasury.dialog.retry' | translate" (clicked)="loadAccounts()" />
              </div>
            }
          } @else {
            <bba-banner tone="info" data-testid="no-account-read">{{
              (baseline() ? 'treasury.dialog.noAccountReadEdit' : 'treasury.dialog.noAccountRead')
                | translate: { account: baselineLedger() }
            }}</bba-banner>
          }
        </div>
        @if (failure(); as failure) {
          <div class="form-error" role="alert">
            <mat-icon aria-hidden="true">error</mat-icon>
            <span>{{ failure.key | translate: failure.params }}</span>
          </div>
        }
      </mat-dialog-content>
      <mat-dialog-actions align="end">
        <bba-button variant="text" [label]="'treasury.dialog.cancel' | translate" [disabled]="saving()" (clicked)="cancel()" />
        <bba-button
          type="submit"
          variant="filled"
          [icon]="baseline() ? 'check' : 'add'"
          data-testid="save-bank-account"
          [label]="(baseline() ? 'treasury.dialog.save' : 'treasury.dialog.create') | translate"
          [loading]="saving()"
          [disabled]="!canAccounts && !baseline()"
        />
      </mat-dialog-actions>
    </form>
  `,
  styles: `
    form {
      display: contents;
    }
    .grid {
      display: grid;
      grid-template-columns: repeat(auto-fill, minmax(12rem, 1fr));
      gap: var(--space-3) var(--space-4);
    }
    .accounts-failed {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: var(--space-2);
    }
    .form-error {
      margin-top: var(--space-4);
    }
  `
})
export class BankAccountDialog implements OnInit {
  private readonly data = inject<BankAccountDialogData>(MAT_DIALOG_DATA);
  private readonly dialogRef = inject<MatDialogRef<BankAccountDialog, BankAccountResponse>>(MatDialogRef);
  private readonly api = inject(TreApi);
  private readonly coa = inject(CoaApi);
  private readonly translate = inject(TranslateService);
  private readonly session = inject(SessionStore);
  private readonly key = new IdempotencyKey();

  protected readonly nameLength = NAME_LENGTH;
  protected readonly numberLength = NUMBER_LENGTH;
  protected readonly canAccounts = this.session.can('account.read');
  protected readonly baseline = signal<BankAccountResponse | null>(this.data.account);
  protected readonly types: SelectOption[] = ACCOUNT_TYPES.map((value) => ({
    value,
    label: this.translate.instant(`treasury.accountType.${value}`) as string
  }));
  /** BR-PAY-042: the list of banks the bank code is picked from. */
  protected readonly banks = bankOptions();
  protected readonly accounts = signal<ComboOption[]>([]);
  protected readonly accountsFailed = signal(false);

  protected readonly form = new FormGroup({
    name: new FormControl('', { nonNullable: true, validators: [Validators.required, Validators.maxLength(NAME_LENGTH)] }),
    bankName: new FormControl('', { nonNullable: true, validators: [Validators.required, Validators.maxLength(NAME_LENGTH)] }),
    bankCode: new FormControl<string | null>(null),
    accountType: new FormControl<string | null>('MONETARIA', { validators: [Validators.required] }),
    accountNumber: new FormControl('', {
      nonNullable: true,
      validators: [Validators.required, Validators.maxLength(NUMBER_LENGTH), accountNumberShape]
    }),
    ledgerAccountId: new FormControl<string | null>(null, { validators: [Validators.required] })
  });
  /** Quetzales only (BR-TRE-002): shown, never sent. */
  protected readonly currency = new FormControl(
    { value: this.translate.instant('treasury.currency.GTQ') as string, disabled: true },
    {
      nonNullable: true
    }
  );

  /** The ledger account shown read-only once the bank account has movements (UC-TRE-004 E6). */
  protected readonly lockedLedger = new FormControl({ value: '', disabled: true }, { nonNullable: true });

  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);
  protected readonly conflict = signal<{ name: string; when: string } | null>(null);

  ngOnInit(): void {
    const account = this.baseline();
    if (account) {
      this.form.setValue({
        name: account.name,
        bankName: account.bankName,
        bankCode: account.bankCode ?? null,
        accountType: account.accountType,
        accountNumber: account.accountNumber,
        ledgerAccountId: account.ledgerAccount.id
      });
    }
    this.lockedLedger.setValue(this.baselineLedger());
    if (this.canAccounts && !account?.hasMovements) void this.loadAccounts();
  }

  protected baselineLedger(): string {
    const ledger = this.baseline()?.ledgerAccount;
    return ledger ? `${ledger.code} ${ledger.name}` : '';
  }

  protected cancel(): void {
    if (!this.saving()) this.dialogRef.close();
  }

  protected async save(): Promise<void> {
    if (this.saving()) return;
    this.form.markAllAsTouched();
    if (this.form.invalid) return;
    const current = this.baseline();
    const value = this.form.getRawValue();
    const form: BankAccountForm = {
      name: value.name,
      bankName: value.bankName,
      bankCode: value.bankCode,
      accountType: value.accountType as AccountType,
      accountNumber: value.accountNumber,
      ledgerAccountId: value.ledgerAccountId!
    };
    const body = current ? changeBody(current, form) : createBody(form);
    if (current && Object.keys(body).length === 0) {
      this.dialogRef.close(current);
      return;
    }
    this.saving.set(true);
    this.failure.set(null);
    this.dialogRef.disableClose = true;
    try {
      const saved = current
        ? await firstValueFrom(
            this.api.updateBankAccount({ path: { id: current.id }, header: { 'If-Match': `"${current.version}"` } }, body)
          )
        : await firstValueFrom(this.api.createBankAccount({ header: { 'Idempotency-Key': this.key.current() } }, body));
      this.dialogRef.close(saved);
    } catch (error) {
      const failure = toApiError(error);
      if (failure.code === 'VERSION_CONFLICT' && current) {
        // UC-TRE-004 E2: the next save compares with what is stored now and sends its version; the form keeps what was typed.
        await this.reloadBaseline(current.id);
      } else if (failure.fieldErrors.length > 0) {
        for (const field of failure.fieldErrors) {
          const control = this.form.get(field.field);
          control?.setErrors({ server: { key: bankFieldErrorKey(field.field, field.code), params: field.params } });
          control?.markAsTouched();
        }
        const first = failure.fieldErrors[0];
        this.failure.set({ key: bankFieldErrorKey(first.field, first.code), params: first.params });
      } else {
        this.failure.set({ key: errorKey(failure.code), params: failure.params });
      }
      this.saving.set(false);
      this.dialogRef.disableClose = false;
    }
  }

  private async reloadBaseline(id: string): Promise<void> {
    try {
      const fresh = await firstValueFrom(this.api.getBankAccount({ path: { id } }));
      this.baseline.set(fresh);
      this.lockedLedger.setValue(this.baselineLedger());
      // Movements recorded meanwhile fix the ledger account (UC-TRE-004 E6): the next save keeps it.
      if (fresh.hasMovements) this.form.controls.ledgerAccountId.setValue(fresh.ledgerAccount.id);
      this.addCurrentLedger(fresh);
      this.conflict.set({ name: fresh.name, when: formatInstant(fresh.updatedAt) });
    } catch (error) {
      this.failure.set({ key: errorKey(toApiError(error).code), params: {} });
    }
  }

  /** The active posting asset accounts (BR-TRE-002); the account's own ledger account stays offered even if it no longer qualifies. */
  protected async loadAccounts(): Promise<void> {
    this.accountsFailed.set(false);
    try {
      const options: ComboOption[] = [];
      for (let page = 1; ; page++) {
        const answer = await firstValueFrom(this.coa.listAccounts({ query: { family: ['ASSET'], page, size: ACCOUNTS_PAGE } }));
        options.push(...ledgerOptions(answer.items));
        if (!answer.page.hasNext) break;
      }
      this.accounts.set(options);
      const account = this.baseline();
      if (account) this.addCurrentLedger(account);
    } catch {
      this.accounts.set([]);
      this.accountsFailed.set(true);
    }
  }

  private addCurrentLedger(account: BankAccountResponse): void {
    const ledger = account.ledgerAccount;
    if (!this.accounts().some((option) => option.value === ledger.id))
      this.accounts.update((options) => [{ value: ledger.id, code: ledger.code, label: ledger.name }, ...options]);
  }
}
