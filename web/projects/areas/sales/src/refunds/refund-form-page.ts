import { ChangeDetectionStrategy, Component, OnInit, computed, inject, input, signal } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { type AbstractControl, FormControl, FormGroup, ReactiveFormsModule, type ValidationErrors, Validators } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import type { BankAccountResponse, RefundPayableResponse } from '@bba/api';
import { SalApi } from '@bba/api/sal';
import { TreApi } from '@bba/api/tre';
import { type ApiError, IdempotencyKey, OriginNav, SessionStore, errorKey, fieldErrorKey, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  CardComponent,
  ConfirmDialogService,
  DateInputComponent,
  EmptyStateComponent,
  ErrorStateComponent,
  FieldComponent,
  type KeyValueItem,
  KeyValueComponent,
  MoneyInputComponent,
  PageHeaderComponent,
  ReasonComponent,
  type SelectOption,
  SelectComponent,
  SpinnerComponent,
  ToastService,
  formatDate,
  formatMoney,
  todayInGuatemala
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom, startWith } from 'rxjs';
import { REFUND_METHODS, REFUND_REFERENCE_LENGTH, type RefundMethod, referenceProblem } from '../refund-rules';
import { loadBankAccounts } from '../sales/sale-choices';
import { refundRefusalParams } from './refund-errors';

type Load =
  | { state: 'loading' }
  | { state: 'error'; error: ApiError }
  /** The sale of `?venta=` owes nothing (or none was named). */
  | { state: 'none' }
  | { state: 'ready'; payable: RefundPayableResponse; banks: BankAccountResponse[] };

const serverError = (key: string, params: Record<string, unknown> = {}): ValidationErrors => ({ server: { key, params } });

/**
 * "Preparar reembolso" (UC-SAL-063; `/ventas/reembolsos/nuevo?venta=<id>`): what the sale owes, what other refunds reserve of it and
 * what may be paid now, with what holds the rest (a cheque not confirmed, a note at the certifier); then the amount (filled with all
 * of it), the date (today), cheque or transfer, the bank account (active, in GTQ) and the cheque's number or the transfer's
 * reference. "Preparar reembolso" asks first, then sends with one `Idempotency-Key`, kept after a failure; no money moves until another
 * person approves it (UC-SAL-064).
 */
@Component({
  selector: 'bba-refund-form-page',
  imports: [
    ReactiveFormsModule,
    RouterLink,
    PageHeaderComponent,
    BannerComponent,
    ButtonComponent,
    CardComponent,
    KeyValueComponent,
    MoneyInputComponent,
    DateInputComponent,
    SelectComponent,
    FieldComponent,
    ReasonComponent,
    SpinnerComponent,
    ErrorStateComponent,
    EmptyStateComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: { class: 'navy-workspace' },
  template: `
    <bba-page-header
      [title]="'sales.customerRefundForm.title' | translate"
      [subtitle]="'sales.customerRefundForm.subtitle' | translate"
      [back]="backTarget"
    />

    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'sales.customerRefundForm.loading' | translate" />
      }
      @case ('error') {
        <bba-error-state [error]="$any(load()).error" (retry)="start()" />
      }
      @case ('none') {
        <bba-empty-state
          icon="task_alt"
          [title]="'sales.customerRefundForm.noneTitle' | translate"
          [body]="'sales.customerRefundForm.noneBody' | translate"
        />
        <p class="center">
          <a class="link" data-testid="see-payables" routerLink="/ventas/reembolsos" [queryParams]="{ vista: 'porReembolsar' }">{{
            'sales.customerRefundForm.seePayables' | translate
          }}</a>
        </p>
      }
      @default {
        @if (payable(); as p) {
          <bba-card [heading]="'sales.customerRefundForm.sale' | translate" data-testid="refund-sale">
            <bba-key-value [items]="saleItems()" />
          </bba-card>

          @if (p.pendingNotes.length > 0) {
            <bba-banner tone="warning" data-testid="note-pending">{{
              'sales.customerRefundForm.pendingNotes' | translate: { notes: p.pendingNotes.join(', ') }
            }}</bba-banner>
          }
          @if (p.waitingReceipts.length > 0) {
            <bba-banner tone="warning" data-testid="cheques-waiting">
              {{ 'sales.customerRefundForm.waiting' | translate: { receipts: waitingNumbers() } }}
              <a action class="link" [routerLink]="['/ventas/cobros', p.waitingReceipts[0].id]" [state]="origin.from()">{{
                'sales.customerRefundForm.openReceipt' | translate
              }}</a>
            </bba-banner>
          }
          @if (p.available === 0 && p.pending > 0) {
            <bba-banner tone="info" data-testid="all-reserved">{{ 'sales.customerRefundForm.reserved' | translate }}</bba-banner>
          }
          @if (p.customerBalance > 0) {
            <bba-banner tone="info" data-testid="customer-owes">{{
              'sales.customerRefundForm.customerOwes' | translate: { amount: money(p.customerBalance) }
            }}</bba-banner>
          }

          @if (p.available > 0 && p.pendingNotes.length === 0) {
            <form class="form-stack" [formGroup]="group" (ngSubmit)="save()" novalidate>
              <div class="form-row">
                <bba-money-input
                  class="amount"
                  data-testid="refund-amount"
                  [label]="'sales.customerRefundForm.amount' | translate"
                  [control]="amount"
                  name="amount"
                />
                <bba-date-input
                  class="date"
                  data-testid="refund-date"
                  [label]="'sales.customerRefundForm.date' | translate"
                  [control]="refundDate"
                  [required]="true"
                  [max]="today"
                  name="refundDate"
                />
              </div>
              @if (p.earliestRefundDate; as earliest) {
                <p class="note text-secondary" data-testid="earliest-date">
                  {{ 'sales.customerRefundForm.dateHint' | translate: { date: date(earliest) } }}
                </p>
              }
              <div class="form-row">
                <bba-select
                  class="method"
                  data-testid="refund-method"
                  [label]="'sales.customerRefundForm.method' | translate"
                  [control]="method"
                  [required]="true"
                  [options]="methodOptions"
                />
                <bba-select
                  class="bank"
                  data-testid="refund-bank"
                  [label]="'sales.customerRefundForm.bankAccount' | translate"
                  [control]="bankAccountId"
                  [required]="true"
                  [options]="bankOptions()"
                />
                <bba-field
                  class="reference"
                  data-testid="refund-reference"
                  [label]="referenceLabel() | translate"
                  [control]="reference"
                  [required]="true"
                  [maxLength]="referenceLength"
                  name="reference"
                />
              </div>
              @if (bankOptions().length === 0 && canBanks) {
                <bba-banner tone="warning" data-testid="no-bank">{{ 'sales.customerRefundForm.noBank' | translate }}</bba-banner>
              }
              @if (failure(); as failed) {
                <div class="form-error" role="alert" data-testid="form-error">
                  <span>{{ failed.key | translate: failed.params }}</span>
                </div>
              }
              <div class="submit">
                <bba-reason [text]="canBanks ? null : 'sales.customerRefundForm.bankRead'" />
                <bba-button
                  variant="filled"
                  type="submit"
                  icon="payments"
                  data-testid="send-refund"
                  [label]="'sales.customerRefundForm.send' | translate"
                  [loading]="saving()"
                  [disabled]="saving() || !canBanks"
                />
              </div>
            </form>
          } @else if (failure(); as failed) {
            <div class="form-error" role="alert" data-testid="form-error">
              <span>{{ failed.key | translate: failed.params }}</span>
            </div>
          }
        }
      }
    }
  `,
  styles: `
    @use 'breakpoints' as bp;
    :host {
      display: flex;
      flex-direction: column;
      gap: var(--space-4);
    }
    .form-row {
      flex-wrap: wrap;
    }
    .amount {
      flex: 1 1 12rem;
    }
    .date {
      flex: 0 0 11rem;
    }
    .method {
      flex: 1 1 12rem;
    }
    .bank {
      flex: 2 1 20rem;
    }
    .reference {
      flex: 1 1 14rem;
    }
    // A phone stacks the row (the form row is a column there), where a flex basis would become a height.
    .form-row > * {
      @include bp.down(xs) {
        flex: 0 0 auto;
      }
    }
    .note {
      margin: 0;
    }
    .center {
      text-align: center;
    }
    .submit {
      display: flex;
      justify-content: flex-end;
      align-items: center;
      flex-wrap: wrap;
      gap: var(--space-2);
    }
  `
})
export class RefundFormPage implements OnInit {
  /** The sale whose money is paid back, from "Por reembolsar" or a sale's page. */
  readonly venta = input<string | undefined>();

  private readonly api = inject(SalApi);
  private readonly treasury = inject(TreApi);
  private readonly session = inject(SessionStore);
  private readonly router = inject(Router);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  protected readonly origin = inject(OriginNav);
  protected readonly backTarget = this.origin.back({
    url: '/ventas/reembolsos',
    label: this.translate.instant('sales.customerRefunds.title') as string
  });

  protected readonly today = todayInGuatemala();
  protected readonly canBanks = this.session.can('bank.read');
  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);
  private readonly key = new IdempotencyKey();

  protected readonly amount = new FormControl<number | null>(null, [Validators.required, (control) => this.withinAvailable(control)]);
  protected readonly refundDate = new FormControl(this.today, { nonNullable: true, validators: Validators.required });
  protected readonly method = new FormControl<string | null>('TRANSFERENCIA', Validators.required);
  protected readonly bankAccountId = new FormControl<string | null>(null, Validators.required);
  protected readonly reference = new FormControl('', { nonNullable: true, validators: (control) => this.referenceRule(control) });
  protected readonly group = new FormGroup({
    amount: this.amount,
    refundDate: this.refundDate,
    method: this.method,
    bankAccountId: this.bankAccountId,
    reference: this.reference
  });
  protected readonly referenceLength = REFUND_REFERENCE_LENGTH;
  protected readonly methodOptions: SelectOption[] = REFUND_METHODS.map((value) => ({
    value,
    label: this.label(`customerRefundMethod.${value}`, value)
  }));

  private readonly methodChanges = toSignal(this.method.valueChanges.pipe(startWith(this.method.value)));

  protected readonly payable = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.payable : null;
  });

  protected readonly bankOptions = computed<SelectOption[]>(() => {
    const load = this.load();
    return load.state === 'ready'
      ? load.banks.map((bank) => ({ value: bank.id, label: `${bank.name} · ${bank.bankName} ${bank.accountNumber}` }))
      : [];
  });

  protected readonly referenceLabel = computed(() =>
    this.methodChanges() === 'CHEQUE' ? 'sales.customerRefund.chequeNumber' : 'sales.customerRefund.transferReference'
  );

  protected readonly waitingNumbers = computed(() => (this.payable()?.waitingReceipts ?? []).map((receipt) => receipt.number).join(', '));

  protected readonly saleItems = computed<KeyValueItem[]>(() => {
    const p = this.payable()!;
    return [
      { label: this.t('customerRefund.sale'), value: `${p.sale.number} · ${formatDate(p.sale.saleDate)}`, mono: true },
      { label: this.t('customerRefund.customer'), value: `${p.customer.code} ${p.customer.legalName}` },
      { label: this.t('customerRefund.saleTotal'), value: `Q ${formatMoney(p.sale.total)}` },
      { label: this.t('customerRefundForm.owed'), value: `Q ${formatMoney(p.owed)}` },
      { label: this.t('customerRefundForm.pending'), value: `Q ${formatMoney(p.pending)}` },
      { label: this.t('customerRefundForm.available'), value: `Q ${formatMoney(p.available)}` }
    ];
  });

  ngOnInit(): void {
    this.method.valueChanges.subscribe(() => this.reference.updateValueAndValidity());
    void this.start();
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  protected date(iso: string): string {
    return formatDate(iso);
  }

  protected async start(): Promise<void> {
    this.load.set({ state: 'loading' });
    const sale = this.venta();
    if (!sale) {
      this.load.set({ state: 'none' });
      return;
    }
    try {
      const [payable, banks] = await Promise.all([this.readPayable(sale), this.canBanks ? loadBankAccounts(this.treasury) : []]);
      if (!payable) {
        this.load.set({ state: 'none' });
        return;
      }
      this.load.set({ state: 'ready', payable, banks });
      this.amount.setValue(payable.available > 0 ? payable.available : null);
      if (banks.length === 1) this.bankAccountId.setValue(banks[0].id);
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  private async readPayable(saleId: string): Promise<RefundPayableResponse | null> {
    const answer = await firstValueFrom(this.api.listCustomerRefundPayables({ query: { saleId, page: 1, size: 1 } }));
    return answer.items[0] ?? null;
  }

  private withinAvailable(control: AbstractControl<number | null>): ValidationErrors | null {
    const value = control.value;
    if (value === null) return null;
    if (value < 1) return serverError('sales.customerRefundForm.amountPositive');
    const available = this.payable()?.available;
    return available !== undefined && value > available
      ? serverError('sales.customerRefundForm.amountAbove', { available: formatMoney(available) })
      : null;
  }

  private referenceRule(control: AbstractControl<string>): ValidationErrors | null {
    // The group is not built yet when the control takes its first value.
    const method = (this.method?.value ?? 'TRANSFERENCIA') as RefundMethod;
    const problem = referenceProblem(method, control.value ?? '');
    if (problem === null) return null;
    return problem === 'required' ? { required: true } : serverError(`sales.customerRefundForm.${problem}Invalid`);
  }

  protected async save(): Promise<void> {
    if (this.saving() || !this.canBanks) return;
    this.failure.set(null);
    // A server's field error stays on its control until that control changes; every control is checked again before sending.
    for (const control of Object.values(this.group.controls)) control.updateValueAndValidity({ emitEvent: false });
    this.group.updateValueAndValidity({ emitEvent: false });
    this.group.markAllAsTouched();
    if (this.group.invalid) {
      this.failure.set({ key: 'sales.customerRefundForm.invalid', params: {} });
      return;
    }
    const payable = this.payable()!;
    const method = this.method.value as RefundMethod;
    this.saving.set(true);
    const confirmed = await firstValueFrom(
      this.confirm.confirm({
        title: 'sales.customerRefundForm.confirm.title',
        message: 'sales.customerRefundForm.confirm.message',
        params: {
          customer: payable.customer.legalName,
          amount: formatMoney(this.amount.value ?? 0),
          method: this.label(`customerRefundMethod.${method}`, method).toLowerCase()
        },
        confirmLabel: 'sales.customerRefundForm.confirm.confirm',
        icon: 'payments'
      })
    );
    if (!confirmed) {
      this.saving.set(false);
      return;
    }
    try {
      const saved = await firstValueFrom(
        this.api.prepareCustomerRefund(
          { header: { 'Idempotency-Key': this.key.current() } },
          {
            saleId: payable.sale.id,
            amount: this.amount.value!,
            refundDate: this.refundDate.value,
            method,
            bankAccountId: this.bankAccountId.value!,
            reference: this.reference.value.trim()
          }
        )
      );
      this.key.renew();
      this.toast.success('sales.customerRefundForm.done', { number: saved.number });
      await this.router.navigate(['/ventas/reembolsos', saved.id]);
    } catch (error) {
      await this.refused(toApiError(error));
    } finally {
      this.saving.set(false);
    }
  }

  /** A refused preparation: field errors under their fields; a refusal about what is owed reads the sale again and says why. */
  private async refused(error: ApiError): Promise<void> {
    let onField = false;
    for (const item of error.fieldErrors) {
      const control = (this.group.controls as Record<string, FormControl | undefined>)[item.field];
      if (!control) continue;
      const params: Record<string, unknown> = { ...item.params };
      for (const name of ['min', 'max']) if (typeof params[name] === 'string') params[name] = formatDate(params[name] as string);
      control.setErrors(
        item.field === 'refundDate' && item.code === 'OUT_OF_RANGE'
          ? serverError(params['min'] ? 'sales.customerRefundForm.dateBefore' : 'sales.customerRefundForm.dateAfter', params)
          : serverError(fieldErrorKey(item.code), params)
      );
      control.markAsTouched();
      onField = true;
    }
    const params = refundRefusalParams(error, (key, raw) => this.label(key, raw));
    this.failure.set(onField ? { key: 'sales.customerRefundForm.invalid', params: {} } : { key: errorKey(error.code), params });
    if (error.code === 'TRE_REFERENCE_DUPLICATE') {
      this.reference.setErrors(serverError(errorKey(error.code), params));
      this.reference.markAsTouched();
    }
    if (['SAL_REFUND_ABOVE_PAYABLE', 'SAL_REFUND_CHEQUE_UNCONFIRMED', 'SAL_REFUND_NOTE_PENDING'].includes(error.code)) {
      const sale = this.venta()!;
      const load = this.load();
      const payable = await this.readPayable(sale).catch(() => null);
      if (load.state === 'ready' && payable) this.load.set({ ...load, payable });
    }
  }

  private label(key: string, raw: string): string {
    const full = `sales.${key}`;
    const text = this.translate.instant(full) as string;
    return text === full ? raw : text;
  }

  private t(key: string): string {
    return this.translate.instant(`sales.${key}`) as string;
  }
}
