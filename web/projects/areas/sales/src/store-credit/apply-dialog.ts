import { ChangeDetectionStrategy, Component, OnInit, computed, inject, signal } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { StoreCreditBatchResponse } from '@bba/api';
import { SalApi } from '@bba/api/sal';
import { TreApi } from '@bba/api/tre';
import { type ApiError, IdempotencyKey, SessionStore, errorKey, fieldErrorKey, toApiError } from '@bba/core';
import {
  ButtonComponent,
  DateInputComponent,
  FieldComponent,
  MoneyInputComponent,
  ReasonComponent,
  type SelectOption,
  SelectComponent,
  formatMoney,
  todayInGuatemala
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom, startWith } from 'rxjs';
import { required } from '../cash/deposit-dialog';
import { loadBankAccounts } from '../sales/sale-choices';
import { refusalParams } from './batch-rules';

export interface ApplyDialogData {
  readonly batch: StoreCreditBatchResponse;
}

/** The batch, `APLICADA`, or a refusal that changed what the page shows (the batch or its return changed meanwhile): the page reads again. */
export type ApplyDialogResult = { readonly saved: StoreCreditBatchResponse } | { readonly reload: true };

/** UC-SAL-056 step 3: the reference is 1 to 40 of letters, digits, dashes, slashes and spaces. */
const REFERENCE = /^[A-Za-z0-9\-/ ]{1,40}$/;
const REFERENCE_MAX = 40;

/**
 * "Aplicar pago" (UC-SAL-056): the batch's loaded return is applied as one receipt per associate once RR.HH.'s transfer is in the
 * bank: its reference, the pay date (today by default, not before the batch's month nor after today), the bank account (active, in
 * quetzales, for who holds `bank.read`) and the amount received, which must equal the return's total. It shows the file's total and
 * the shortfall. One `Idempotency-Key` per body, kept on a retry. The emitter is refused by the server whatever this dialog shows.
 */
@Component({
  selector: 'bba-store-credit-apply-dialog',
  imports: [
    MatDialogTitle,
    MatDialogContent,
    MatDialogActions,
    MatIcon,
    ReactiveFormsModule,
    ButtonComponent,
    DateInputComponent,
    FieldComponent,
    MoneyInputComponent,
    ReasonComponent,
    SelectComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ 'sales.storeCredit.apply.title' | translate: { month: monthShown } }}</h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        <div class="form-stack">
          <dl class="facts" data-testid="apply-facts">
            <div>
              <dt class="text-caption">{{ 'sales.storeCredit.apply.sent' | translate }}</dt>
              <dd class="figure" data-testid="apply-sent">Q {{ money(batch.total) }}</dd>
            </div>
            <div>
              <dt class="text-caption">{{ 'sales.storeCredit.apply.returned' | translate }}</dt>
              <dd class="figure" data-testid="apply-returned">Q {{ money(returned) }}</dd>
            </div>
            <div>
              <dt class="text-caption">{{ 'sales.storeCredit.apply.shortfall' | translate }}</dt>
              <dd class="figure" data-testid="apply-shortfall">Q {{ money(batch.total - returned) }}</dd>
            </div>
          </dl>
          @if (!canBank) {
            <p class="form-error" role="alert" data-testid="apply-no-bank">
              <mat-icon aria-hidden="true">error</mat-icon>
              <span>{{ 'sales.storeCredit.apply.needsBank' | translate }}</span>
            </p>
          } @else {
            <bba-select
              data-testid="apply-bank"
              [label]="'sales.storeCredit.apply.bank' | translate"
              [control]="form.controls.bankAccountId"
              [options]="banks()"
              [hint]="banksHint()"
            />
          }
          <bba-field
            data-testid="apply-reference"
            [label]="'sales.storeCredit.apply.reference' | translate"
            [control]="form.controls.reference"
            [maxLength]="referenceMax"
            [hint]="'sales.storeCredit.apply.referenceHint' | translate"
            name="reference"
          />
          <bba-date-input
            data-testid="apply-date"
            [label]="'sales.storeCredit.apply.payDate' | translate"
            [control]="form.controls.payDate"
            [min]="firstDay"
            [max]="today"
            name="payDate"
          />
          <bba-money-input
            data-testid="apply-received"
            [label]="'sales.storeCredit.apply.received' | translate"
            [control]="form.controls.received"
            [hint]="'sales.storeCredit.apply.receivedHint' | translate: { total: money(returned) }"
            name="received"
          />
          @if (mismatch(); as shown) {
            <p class="text-secondary text-caption note" data-testid="apply-mismatch" aria-live="polite">
              {{ 'sales.storeCredit.apply.mismatch' | translate: { received: money(shown), file: money(returned) } }}
            </p>
          }
        </div>
        @if (failure(); as failed) {
          <div class="form-error" role="alert" data-testid="apply-failure">
            <mat-icon aria-hidden="true">error</mat-icon>
            <span>{{ failed.key | translate: failed.params }}</span>
          </div>
        }
      </mat-dialog-content>
      <mat-dialog-actions align="end">
        <bba-reason [text]="block()" />
        <bba-button variant="text" [label]="'sales.storeCredit.cancel' | translate" [disabled]="saving()" (clicked)="cancel()" />
        <bba-button
          type="submit"
          variant="filled"
          icon="payments"
          data-testid="confirm-apply"
          [label]="'sales.storeCredit.apply.confirm' | translate"
          [loading]="saving()"
          [disabled]="!ready()"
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
      grid-template-columns: repeat(auto-fill, minmax(min(9rem, 100%), 1fr));
      gap: var(--space-3) var(--space-4);
      margin: 0;
    }
    dd {
      margin: 0;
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
export class ApplyDialog implements OnInit {
  private readonly data = inject<ApplyDialogData>(MAT_DIALOG_DATA);
  private readonly dialogRef = inject<MatDialogRef<ApplyDialog, ApplyDialogResult>>(MatDialogRef);
  private readonly api = inject(SalApi);
  private readonly tre = inject(TreApi);
  private readonly session = inject(SessionStore);
  private readonly translate = inject(TranslateService);
  private readonly key = new IdempotencyKey();
  private sentBody: string | null = null;

  protected readonly batch = this.data.batch;
  protected readonly returned = this.batch.returnTotal ?? 0;
  protected readonly monthShown = `${this.batch.month.slice(5, 7)}/${this.batch.month.slice(0, 4)}`;
  protected readonly referenceMax = REFERENCE_MAX;
  protected readonly today = todayInGuatemala();
  /** The pay date is not before the 1st of the batch's month (E5; the server adds the latest sale date among the allocated lines). */
  protected readonly firstDay = `${this.batch.month}-01`;
  /** UC-SAL-056 E1: the bank form needs `bank.read` as well as `store_credit.post` (BR-SAL-018). */
  protected readonly canBank = this.session.can('bank.read');

  protected readonly form = new FormGroup({
    bankAccountId: new FormControl<string | null>(null, Validators.required),
    reference: new FormControl('', {
      nonNullable: true,
      validators: [required('sales.storeCredit.apply.referenceRequired'), Validators.pattern(REFERENCE)]
    }),
    payDate: new FormControl(this.today, { nonNullable: true, validators: [Validators.required] }),
    received: new FormControl<number | null>(null, [Validators.required, required('sales.storeCredit.apply.receivedRequired')])
  });
  private readonly values = toSignal(this.form.valueChanges.pipe(startWith(null)), { initialValue: null });
  /** What was typed when it is not the return's total (E4: the server answers `SAL_STORE_CREDIT_TOTAL_MISMATCH` too). */
  protected readonly mismatch = computed(() => {
    this.values();
    const received = this.form.controls.received.value;
    return received !== null && received !== this.returned ? received : null;
  });
  protected readonly ready = computed(() => {
    this.values();
    const value = this.form.getRawValue();
    return (
      this.canBank &&
      value.bankAccountId !== null &&
      REFERENCE.test(value.reference.trim()) &&
      value.payDate.length === 10 &&
      !this.form.controls.payDate.errors &&
      value.received !== null &&
      value.received === this.returned &&
      this.returned > 0
    );
  });
  /** Why "Aplicar pago" is disabled: the first thing missing, said beside the button (UX-1). */
  protected readonly block = computed(() => {
    if (this.ready() || !this.canBank) return null;
    const value = this.form.getRawValue();
    if (value.bankAccountId === null) return 'sales.storeCredit.apply.block.bank';
    if (!REFERENCE.test(value.reference.trim())) return 'sales.storeCredit.apply.block.reference';
    if (value.received === null) return 'sales.storeCredit.apply.block.received';
    if (value.received !== this.returned) return 'sales.storeCredit.apply.block.mismatch';
    return null;
  });
  protected readonly banks = signal<SelectOption[]>([]);
  protected readonly banksHint = signal<string | null>(null);
  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);

  ngOnInit(): void {
    if (this.canBank) void this.loadBanks();
  }

  private async loadBanks(): Promise<void> {
    try {
      const accounts = await loadBankAccounts(this.tre);
      this.banks.set(accounts.map((account) => ({ value: account.id, label: `${account.name} · ${account.bankName}` })));
      if (accounts.length === 1) this.form.controls.bankAccountId.setValue(accounts[0].id);
    } catch {
      this.banksHint.set(this.translate.instant('sales.storeCredit.apply.banksFailed') as string);
    }
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  protected cancel(): void {
    if (!this.saving()) this.dialogRef.close();
  }

  protected async save(): Promise<void> {
    if (this.saving() || !this.ready()) return;
    const value = this.form.getRawValue();
    const body = {
      reference: value.reference.trim(),
      payDate: value.payDate,
      bankAccountId: value.bankAccountId!,
      received: value.received!
    };
    const text = JSON.stringify(body);
    if (this.sentBody !== null && this.sentBody !== text) this.key.renew();
    this.sentBody = text;
    this.saving.set(true);
    this.failure.set(null);
    this.dialogRef.disableClose = true;
    try {
      const saved = await firstValueFrom(
        this.api.applyStoreCreditReturn(
          { path: { id: this.batch.id }, header: { 'If-Match': `"${this.batch.version}"`, 'Idempotency-Key': this.key.current() } },
          body
        )
      );
      this.key.renew();
      this.dialogRef.close({ saved });
    } catch (error) {
      if (this.refused(toApiError(error))) return;
      this.saving.set(false);
      this.dialogRef.disableClose = false;
    }
  }

  /** The refusal in words under the form; true when the dialog closed so the page reads the batch again. */
  private refused(failure: ApiError): boolean {
    switch (failure.code) {
      case 'VERSION_CONFLICT':
      case 'SAL_STORE_CREDIT_STATUS_INVALID':
        // E2, E12: the batch was applied or its return loaded again meanwhile; the page shows what is stored now.
        this.dialogRef.close({ reload: true });
        return true;
      default:
        if (failure.fieldErrors.length > 0) {
          for (const field of failure.fieldErrors) {
            const control = this.form.get(field.field);
            control?.setErrors({ server: { key: fieldErrorKey(field.code), params: field.params } });
            control?.markAsTouched();
          }
          this.failure.set({ key: 'sales.storeCredit.apply.invalid', params: {} });
          return false;
        }
        this.failure.set({ key: errorKey(failure.code), params: refusalParams(failure.params) });
        return false;
    }
  }
}
