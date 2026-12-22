import { ChangeDetectionStrategy, Component, OnInit, computed, inject, input, signal } from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import type { BankAccountResponse, EmployeeResponse, PettyCashFundResponse } from '@bba/api';
import { PayApi } from '@bba/api/pay';
import { SupApi } from '@bba/api/sup';
import { TreApi } from '@bba/api/tre';
import { type ApiError, IdempotencyKey, OriginNav, type PageOrigin, SessionStore, errorKey, fieldErrorKey, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  CardComponent,
  DateInputComponent,
  EmptyStateComponent,
  ErrorStateComponent,
  FieldComponent,
  MoneyInputComponent,
  PageHeaderComponent,
  SelectComponent,
  type SelectOption,
  SpinnerComponent,
  ToastService,
  formatMoney,
  todayInGuatemala
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { carryOrigin } from '../origin-carry';
import { firstValueFrom } from 'rxjs';
import { EMPLOYEE_PAYMENT_METHODS, FIRST_EMPLOYEE_DATE, employeePaymentBody } from '../employees/expense-rules';
import { PAYMENT_NOTES_LENGTH, REFERENCE_LENGTH, REFERENCE_PATTERN, payingAccounts, referenceRequired } from '../payment-rules';

type Load =
  | { state: 'loading' }
  | { state: 'missing' }
  | { state: 'error'; error: ApiError }
  | { state: 'ready'; fund: PettyCashFundResponse; banks: BankAccountResponse[]; employee: EmployeeResponse | null; canEmployees: boolean };

const EMPLOYEES_PAGE = 200;
const MAX_EMPLOYEE_PAGES = 20;

/**
 * "Restituir caja chica" (UC-PAY-060 with a `FONDO` line, `/compras/pagos-empleados/restituir?fondo=<id>`, from the fund's page): a
 * payment to the fund's custodian, the employee linked to the custodian's user, for up to what the fund lacks of its authorised
 * amount (BR-PAY-048). The bank account, method, reference and date are those of any payment to an employee; another person than
 * the custodian and than whoever prepares it approves it (UC-PAY-062). The custodian's employee is found among the active
 * employees (`employee.read`); with no employee linked to that user the API refuses (`PAY_FUND_PAYEE`) and the page says so first.
 */
@Component({
  selector: 'bba-fund-restore-form-page',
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
    MoneyInputComponent,
    SelectComponent,
    SpinnerComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-page-header
      [back]="backLink()"
      [title]="'purchasing.fundRestoreForm.title' | translate"
      [subtitle]="'purchasing.fundRestoreForm.subtitle' | translate"
    />

    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'purchasing.fundRestoreForm.loading' | translate" />
      }
      @case ('missing') {
        <bba-empty-state
          icon="savings"
          [title]="'purchasing.fundRestoreForm.missingTitle' | translate"
          [body]="'purchasing.fundRestoreForm.missingBody' | translate"
        >
          @if (canFunds) {
            <a class="link" data-testid="missing-link" [routerLink]="['/tesoreria/cajas-chicas']" [state]="origin.from()">{{
              'purchasing.missing.toFunds' | translate
            }}</a>
          }
        </bba-empty-state>
      }
      @case ('error') {
        <bba-error-state [error]="$any(load()).error" (retry)="start()" />
      }
      @default {
        @if (fund(); as f) {
          @if (f.status !== 'ACTIVO') {
            <bba-banner tone="warning" data-testid="fund-closed">{{ 'purchasing.fundReportForm.closed' | translate }}</bba-banner>
          }
          @if (lacks() === 0) {
            <bba-banner tone="info" data-testid="fund-full">{{ 'purchasing.fundRestoreForm.full' | translate }}</bba-banner>
          }
          @if (!employee()) {
            <bba-banner tone="warning" data-testid="no-employee">{{
              (canEmployees() ? 'purchasing.fundRestoreForm.noEmployee' : 'purchasing.fundRestoreForm.noEmployeeRead')
                | translate: { name: f.custodian.name }
            }}</bba-banner>
          }
          @if (bankOptions().length === 0) {
            <bba-banner tone="warning" data-testid="no-bank">{{ 'purchasing.employeePaymentForm.noBankAccount' | translate }}</bba-banner>
          }
          <form class="form-stack" [formGroup]="form" (ngSubmit)="save()" novalidate>
            <bba-card [heading]="f.name">
              <dl class="facts" data-testid="fund-facts">
                <div>
                  <dt class="text-caption">{{ 'purchasing.fundRestoreForm.payee' | translate }}</dt>
                  <dd>{{ employee() ? employee()!.code + ' ' + employee()!.name : f.custodian.name }}</dd>
                </div>
                <div>
                  <dt class="text-caption">{{ 'purchasing.voucherForm.fundAmount' | translate }}</dt>
                  <dd class="amount">Q {{ money(f.amount) }}</dd>
                </div>
                <div>
                  <dt class="text-caption">{{ 'purchasing.fundReportForm.ledgerBalance' | translate }}</dt>
                  <dd class="amount">Q {{ money(f.ledgerBalance) }}</dd>
                </div>
                <div>
                  <dt class="text-caption">{{ 'purchasing.fundRestoreForm.lacks' | translate }}</dt>
                  <dd class="amount" data-testid="fund-lacks">Q {{ money(lacks()) }}</dd>
                </div>
              </dl>
            </bba-card>
            <bba-card [heading]="'purchasing.employeePaymentForm.payment' | translate">
              <div class="fields">
                <bba-money-input
                  data-testid="restore-amount"
                  [label]="'purchasing.fundRestoreForm.amount' | translate"
                  [control]="form.controls.amount"
                  [hint]="'purchasing.fundRestoreForm.amountHint' | translate"
                  name="amount"
                />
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
              <bba-banner tone="danger" data-testid="fund-restore-error">{{ failure.key | translate: failure.params }}</bba-banner>
            }
            <div class="row-actions">
              <bba-button
                variant="text"
                [label]="'purchasing.fundRestoreForm.cancel' | translate"
                [disabled]="saving()"
                (clicked)="back()"
              />
              <bba-button
                type="submit"
                variant="filled"
                icon="send"
                data-testid="fund-restore-save"
                [label]="'purchasing.employeePaymentForm.save' | translate"
                [loading]="saving()"
                [disabled]="f.status !== 'ACTIVO' || lacks() === 0 || !employee() || bankOptions().length === 0"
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
export class FundRestoreFormPage implements OnInit {
  readonly fondo = input<string | undefined>();

  private readonly api = inject(PayApi);
  private readonly treasury = inject(TreApi);
  private readonly sup = inject(SupApi);
  private readonly session = inject(SessionStore);
  private readonly translate = inject(TranslateService);
  protected readonly origin = inject(OriginNav);
  protected readonly canFunds = inject(SessionStore).can('petty_cash.read');
  /** UX-2: back to the page this one was opened from, else the list (read once: the page may rewrite its own query). */
  protected readonly backTo = this.origin.back({
    url: '/compras/pagos-empleados',
    label: this.translate.instant('purchasing.employeePayments.title') as string
  });
  /** The link back: where the form was opened from; on a direct link, the record it belongs to, else the list (UX-2). */
  protected readonly backLink = computed<PageOrigin>(() => {
    const id = this.fondo();
    return this.backTo.fromOrigin || !id
      ? this.backTo
      : { url: '/tesoreria/cajas-chicas/' + id, label: this.translate.instant('purchasing.origin.fund') as string };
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
    amount: new FormControl<number | null>(null, { validators: [Validators.required, Validators.min(1)] }),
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

  protected readonly fund = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.fund : null;
  });
  protected readonly employee = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.employee : null;
  });
  protected readonly canEmployees = computed(() => {
    const load = this.load();
    return load.state === 'ready' && load.canEmployees;
  });
  /** What the fund lacks of its authorised amount: the most one restoring line may put back (BR-PAY-048). */
  protected readonly lacks = computed(() => {
    const fund = this.fund();
    return fund ? Math.max(0, fund.amount - fund.ledgerBalance) : 0;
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
    const id = this.fondo();
    if (!id) {
      this.load.set({ state: 'missing' });
      return;
    }
    this.load.set({ state: 'loading' });
    try {
      const canEmployees = this.session.can('employee.read');
      const [fund, banks] = await Promise.all([
        firstValueFrom(this.treasury.getPettyCashFund({ path: { id } })),
        firstValueFrom(this.treasury.listBankAccounts({ query: { page: 1, size: 200, active: true } }))
      ]);
      const employee = canEmployees ? await this.custodianEmployee(fund.custodian.id) : null;
      const accounts = payingAccounts(banks.items);
      if (accounts.length === 1) this.form.controls.bankAccountId.setValue(accounts[0].id);
      this.form.controls.amount.setValue(Math.max(0, fund.amount - fund.ledgerBalance) || null);
      this.load.set({ state: 'ready', fund, banks: accounts, employee, canEmployees });
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  /** The active employee linked to the custodian's user (BR-PAY-048): the payment's payee. */
  private async custodianEmployee(userId: string): Promise<EmployeeResponse | null> {
    for (let page = 1; page <= MAX_EMPLOYEE_PAGES; page++) {
      const answer = await firstValueFrom(this.sup.listEmployees({ query: { status: ['ACTIVO'], page, size: EMPLOYEES_PAGE } }));
      const found = answer.items.find((employee) => employee.user?.id === userId);
      if (found) return found;
      if (!answer.page.hasNext) return null;
    }
    return null;
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  /** Cancelar: back to where the form was opened from (UX-2), as the header's link does. */
  protected back(): void {
    void this.router.navigateByUrl(this.backLink().url);
  }

  protected async save(): Promise<void> {
    if (this.saving()) return;
    const fund = this.fund();
    const employee = this.employee();
    this.form.markAllAsTouched();
    if (!fund || !employee || this.form.invalid) return;
    const v = this.form.getRawValue();
    if (v.amount! > this.lacks()) {
      this.form.controls.amount.setErrors({
        server: { key: 'purchasing.fundRestoreForm.amountAbove', params: { available: this.money(this.lacks()) } }
      });
      return;
    }
    this.saving.set(true);
    this.failure.set(null);
    try {
      const saved = await firstValueFrom(
        this.api.prepareEmployeePayment(
          { header: { 'Idempotency-Key': this.key.current() } },
          employeePaymentBody({
            employeeId: employee.id,
            fund: { fundId: fund.id, amount: v.amount! },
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
        this.failure.set({ key: errorKey(failure.code), params: this.shaped(failure) });
      }
      this.saving.set(false);
    }
  }

  private shaped(failure: ApiError): Record<string, unknown> {
    const params = { ...failure.params } as Record<string, unknown>;
    for (const name of ['available', 'total', 'balance', 'amount']) {
      if (typeof params[name] === 'number') params[name] = formatMoney(params[name] as number);
    }
    return params;
  }
}
