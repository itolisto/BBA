import { ChangeDetectionStrategy, Component, OnInit, computed, inject, input, signal } from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import type { BankAccountResponse, EmployeeAdvanceResponse } from '@bba/api';
import { PayApi } from '@bba/api/pay';
import { TreApi } from '@bba/api/tre';
import { type ApiError, IdempotencyKey, OriginNav, type PageOrigin, errorKey, fieldErrorKey, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  CardComponent,
  DateInputComponent,
  EmptyStateComponent,
  ErrorStateComponent,
  FieldComponent,
  PageHeaderComponent,
  SelectComponent,
  type SelectOption,
  SpinnerComponent,
  ToastService,
  formatDate,
  formatMoney,
  todayInGuatemala
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { carryOrigin } from '../origin-carry';
import { firstValueFrom } from 'rxjs';
import { PAYMENT_NOTES_LENGTH, REFERENCE_LENGTH, REFERENCE_PATTERN, payingAccounts, referenceRequired } from '../payment-rules';
import { EMPLOYEE_PAYMENT_METHODS, FIRST_EMPLOYEE_DATE, employeePaymentBody } from './expense-rules';

type Load =
  | { state: 'loading' }
  | { state: 'missing' }
  | { state: 'error'; error: ApiError }
  | { state: 'ready'; advance: EmployeeAdvanceResponse; banks: BankAccountResponse[] };

/**
 * "Pagar anticipo a empleado" (UC-PAY-060, `/compras/pagos-empleados/nuevo?anticipo=<id>`, from the advance's page): the bank
 * account it leaves from, the method (a cheque, or an ACH or electronic payment for verified bank details), the reference (an ACH or
 * electronic one may be completed later), the date and notes. It prepares the payment for another person to approve (UC-PAY-062).
 */
@Component({
  selector: 'bba-employee-payment-form-page',
  imports: [
    RouterLink,
    ReactiveFormsModule,
    PageHeaderComponent,
    ButtonComponent,
    CardComponent,
    BannerComponent,
    DateInputComponent,
    EmptyStateComponent,
    ErrorStateComponent,
    FieldComponent,
    SelectComponent,
    SpinnerComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-page-header
      [back]="backLink()"
      [title]="'purchasing.employeePaymentForm.title' | translate"
      [subtitle]="'purchasing.employeePaymentForm.subtitle' | translate"
    />

    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'purchasing.employeePaymentForm.loading' | translate" />
      }
      @case ('missing') {
        <bba-empty-state
          icon="payments"
          [title]="'purchasing.employeePaymentForm.missingTitle' | translate"
          [body]="'purchasing.employeePaymentForm.missingBody' | translate"
        >
          <a
            class="link"
            data-testid="missing-link"
            [routerLink]="['/compras/anticipos-empleados']"
            [queryParams]="{ estado: 'PENDIENTE_PAGO' }"
            [state]="origin.from()"
            >{{ 'purchasing.missing.toAdvances' | translate }}</a
          >
        </bba-empty-state>
      }
      @case ('error') {
        <bba-error-state [error]="$any(load()).error" (retry)="start()" />
      }
      @default {
        @if (advance(); as a) {
          @if (a.status !== 'PENDIENTE_PAGO') {
            <bba-banner tone="warning" data-testid="advance-not-pending">{{
              'purchasing.employeePaymentForm.notPending' | translate
            }}</bba-banner>
          }
          @if (bankOptions().length === 0) {
            <bba-banner tone="warning" data-testid="no-bank">{{ 'purchasing.employeePaymentForm.noBankAccount' | translate }}</bba-banner>
          }
          <form class="form-stack" [formGroup]="form" (ngSubmit)="save()" novalidate>
            <bba-card [heading]="'purchasing.employeePaymentForm.advance' | translate">
              <dl class="facts" data-testid="advance-facts">
                <div>
                  <dt class="text-caption">{{ 'purchasing.employeeAdvance.employee' | translate }}</dt>
                  <dd>{{ a.employee.code }} {{ a.employee.name }}</dd>
                </div>
                <div>
                  <dt class="text-caption">{{ 'purchasing.employeeAdvance.number' | translate }}</dt>
                  <dd class="mono">{{ a.number }} · {{ date(a.advanceDate) }}</dd>
                </div>
                <div>
                  <dt class="text-caption">{{ 'purchasing.employeeAdvance.amount' | translate }}</dt>
                  <dd class="amount" data-testid="advance-amount">Q {{ money(a.amount) }}</dd>
                </div>
              </dl>
            </bba-card>
            <bba-card [heading]="'purchasing.employeePaymentForm.payment' | translate">
              <div class="fields">
                <bba-select
                  data-testid="employee-payment-bank"
                  [label]="'purchasing.employeePayment.bank' | translate"
                  [control]="form.controls.bankAccountId"
                  [options]="bankOptions()"
                />
                <div class="pair">
                  <bba-select
                    data-testid="employee-payment-method"
                    [label]="'purchasing.employeePayment.method' | translate"
                    [control]="form.controls.method"
                    [options]="methodOptions"
                  />
                  <bba-date-input
                    data-testid="employee-payment-date"
                    [label]="'purchasing.employeePayment.date' | translate"
                    [control]="form.controls.paymentDate"
                    [min]="first"
                    [max]="today"
                    name="paymentDate"
                  />
                </div>
                <bba-field
                  data-testid="employee-payment-reference"
                  [label]="'purchasing.employeePayment.reference' | translate"
                  [control]="form.controls.reference"
                  [maxLength]="referenceLength"
                  [hint]="
                    (needsReference() ? 'purchasing.employeePaymentForm.referenceHint' : 'purchasing.employeePaymentForm.referenceLater')
                      | translate
                  "
                  name="reference"
                />
                <bba-field
                  data-testid="employee-payment-notes"
                  [label]="'purchasing.employeePayment.notes' | translate"
                  [control]="form.controls.notes"
                  [maxLength]="notesLength"
                  name="notes"
                />
              </div>
            </bba-card>
            @if (failure(); as failure) {
              <bba-banner tone="danger" data-testid="employee-payment-error">{{ failure.key | translate: failure.params }}</bba-banner>
            }
            <div class="row-actions">
              <bba-button
                variant="text"
                [label]="'purchasing.employeePaymentForm.cancel' | translate"
                [disabled]="saving()"
                (clicked)="back()"
              />
              <bba-button
                type="submit"
                variant="filled"
                icon="send"
                data-testid="employee-payment-save"
                [label]="'purchasing.employeePaymentForm.save' | translate"
                [loading]="saving()"
                [disabled]="a.status !== 'PENDIENTE_PAGO' || bankOptions().length === 0"
              />
            </div>
          </form>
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
    .form-stack,
    .fields {
      display: flex;
      flex-direction: column;
      gap: var(--space-4);
    }
    .facts {
      display: grid;
      grid-template-columns: repeat(auto-fill, minmax(12rem, 1fr));
      gap: var(--space-3) var(--space-4);
      margin: 0;
    }
    dd {
      margin: 0;
    }
    .amount {
      font-variant-numeric: tabular-nums;
      font-weight: var(--font-weight-semibold);
    }
    .pair {
      display: grid;
      gap: var(--space-3);
      grid-template-columns: 1fr 1fr;
      @include bp.down(xs) {
        grid-template-columns: 1fr;
      }
    }
    .row-actions {
      display: flex;
      flex-wrap: wrap;
      justify-content: flex-end;
      gap: var(--space-2);
    }
  `
})
export class EmployeePaymentFormPage implements OnInit {
  readonly anticipo = input<string | undefined>();

  private readonly api = inject(PayApi);
  private readonly treasury = inject(TreApi);
  private readonly translate = inject(TranslateService);
  protected readonly origin = inject(OriginNav);
  /** UX-2: back to the page this one was opened from, else the list (read once: the page may rewrite its own query). */
  protected readonly backTo = this.origin.back({
    url: '/compras/pagos-empleados',
    label: this.translate.instant('purchasing.employeePayments.title') as string
  });
  /** The link back: where the form was opened from; on a direct link, the record it belongs to, else the list (UX-2). */
  protected readonly backLink = computed<PageOrigin>(() => {
    const id = this.anticipo();
    return this.backTo.fromOrigin || !id
      ? this.backTo
      : { url: '/compras/anticipos-empleados/' + id, label: this.translate.instant('purchasing.origin.employeeAdvance') as string };
  });
  private readonly toast = inject(ToastService);
  private readonly router = inject(Router);
  private readonly key = new IdempotencyKey();

  protected readonly today = todayInGuatemala();
  protected readonly first = FIRST_EMPLOYEE_DATE;
  protected readonly referenceLength = REFERENCE_LENGTH;
  protected readonly notesLength = PAYMENT_NOTES_LENGTH;
  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);
  protected readonly methodOptions: SelectOption[] = EMPLOYEE_PAYMENT_METHODS.map((value) => ({
    value,
    label: this.translate.instant(`purchasing.method.${value}`) as string
  }));

  protected readonly form = new FormGroup({
    bankAccountId: new FormControl<string | null>(null, { validators: [Validators.required] }),
    method: new FormControl<string | null>('CHEQUE', { validators: [Validators.required] }),
    paymentDate: new FormControl(this.today, { nonNullable: true, validators: [Validators.required] }),
    reference: new FormControl('', {
      nonNullable: true,
      validators: [Validators.maxLength(REFERENCE_LENGTH), Validators.pattern(REFERENCE_PATTERN)]
    }),
    notes: new FormControl('', { nonNullable: true, validators: [Validators.maxLength(PAYMENT_NOTES_LENGTH)] })
  });
  private readonly method = signal<string | null>('CHEQUE');

  protected readonly advance = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.advance : null;
  });
  protected readonly bankOptions = computed<SelectOption[]>(() => {
    const load = this.load();
    return load.state === 'ready'
      ? load.banks.map((bank) => ({ value: bank.id, label: `${bank.name} · ${bank.bankName} ${bank.accountNumber}` }))
      : [];
  });
  protected readonly needsReference = computed(() => referenceRequired(this.method()));

  ngOnInit(): void {
    this.form.controls.method.valueChanges.subscribe((value) => {
      this.method.set(value);
      this.form.controls.reference.setValidators([
        Validators.maxLength(REFERENCE_LENGTH),
        Validators.pattern(REFERENCE_PATTERN),
        ...(referenceRequired(value) ? [Validators.required] : [])
      ]);
      this.form.controls.reference.updateValueAndValidity();
    });
    this.form.controls.reference.addValidators(Validators.required);
    void this.start();
  }

  protected async start(): Promise<void> {
    const id = this.anticipo();
    if (!id) {
      this.load.set({ state: 'missing' });
      return;
    }
    this.load.set({ state: 'loading' });
    try {
      const [advance, banks] = await Promise.all([
        firstValueFrom(this.api.getEmployeeAdvance({ path: { id } })),
        firstValueFrom(this.treasury.listBankAccounts({ query: { page: 1, size: 200, active: true } }))
      ]);
      const accounts = payingAccounts(banks.items);
      if (accounts.length === 1) this.form.controls.bankAccountId.setValue(accounts[0].id);
      this.load.set({ state: 'ready', advance, banks: accounts });
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  protected date(iso: string): string {
    return formatDate(iso);
  }

  /** Cancelar: back to where the form was opened from (UX-2), as the header's link does. */
  protected back(): void {
    void this.router.navigateByUrl(this.backLink().url);
  }

  protected async save(): Promise<void> {
    if (this.saving()) return;
    const advance = this.advance();
    this.form.markAllAsTouched();
    if (!advance || this.form.invalid) return;
    const v = this.form.getRawValue();
    this.saving.set(true);
    this.failure.set(null);
    try {
      const saved = await firstValueFrom(
        this.api.prepareEmployeePayment(
          { header: { 'Idempotency-Key': this.key.current() } },
          employeePaymentBody({
            employeeId: advance.employee.id,
            advanceId: advance.id,
            bankAccountId: v.bankAccountId!,
            method: v.method as (typeof EMPLOYEE_PAYMENT_METHODS)[number],
            reference: v.reference,
            paymentDate: v.paymentDate,
            notes: v.notes
          })
        )
      );
      this.toast.success('purchasing.employeePaymentForm.done', { number: saved.number });
      void this.router.navigate(['/compras/pagos-empleados', saved.id], carryOrigin(this.backLink()));
    } catch (error) {
      const failure = toApiError(error);
      if (failure.status >= 400 && failure.status < 500 && failure.code !== 'IDEMPOTENCY_IN_PROGRESS') this.key.renew();
      if (failure.fieldErrors.length > 0) {
        const first = failure.fieldErrors[0];
        this.failure.set({ key: fieldErrorKey(first.code), params: first.params });
      } else {
        this.failure.set({ key: errorKey(failure.code), params: failure.params });
      }
      this.saving.set(false);
    }
  }
}
