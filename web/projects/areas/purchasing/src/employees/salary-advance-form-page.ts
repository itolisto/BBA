import { ChangeDetectionStrategy, Component, OnInit, computed, inject, input, signal } from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { Router } from '@angular/router';
import type { BankAccountResponse, EmployeePaymentEmployee } from '@bba/api';
import { DimApi } from '@bba/api/dim';
import { InvApi } from '@bba/api/inv';
import { PayApi } from '@bba/api/pay';
import { TreApi } from '@bba/api/tre';
import { type ApiError, IdempotencyKey, OriginNav, type PageOrigin, SessionStore, errorKey, fieldErrorKey, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  CardComponent,
  ComboboxComponent,
  type ComboOption,
  DateInputComponent,
  ErrorStateComponent,
  FieldComponent,
  KeyValueComponent,
  type KeyValueItem,
  MoneyInputComponent,
  PageHeaderComponent,
  SelectComponent,
  type SelectOption,
  SpinnerComponent,
  ToastService,
  todayInGuatemala
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { carryOrigin } from '../origin-carry';
import { firstValueFrom } from 'rxjs';
import { loadDimensionChoices } from '../account-choices';
import { REFERENCE_LENGTH, payingAccounts } from '../payment-rules';
import { FIRST_EMPLOYEE_DATE, MAX_EXPENSE_AMOUNT } from './expense-rules';
import {
  DEFAULT_PURPOSE,
  SALARY_ADVANCE_METHODS,
  fromBatches,
  latestDiscount,
  methodOfMedium,
  monthEnd,
  referenceProblem,
  salaryAdvanceBody
} from './salary-advance-rules';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready' };

const PURPOSE_LENGTH = 200;

/**
 * "Anticipo extraordinario de sueldo" (UC-PAY-071, `/compras/pagos-empleados/anticipo-sueldo`, V338:Q16): the bank account, the
 * medium (a cheque, an ACH or an electronic payment), the cheque number or the bank reference (a transfer's may wait for UC-PAY-072),
 * the date, the employee payroll's window offers (UC-PAY-073), the discount date, the amount and the concept. It records the advance
 * and prepares its payment for another person to approve (UC-PAY-062). `?medio=cheque|transferencia&desde=lotes` is payroll's batches
 * page: it preselects the medium and brings the way back.
 */
@Component({
  selector: 'bba-salary-advance-form-page',
  imports: [
    ReactiveFormsModule,
    PageHeaderComponent,
    ButtonComponent,
    CardComponent,
    BannerComponent,
    ComboboxComponent,
    DateInputComponent,
    ErrorStateComponent,
    FieldComponent,
    MoneyInputComponent,
    SelectComponent,
    SpinnerComponent,
    TranslatePipe,
    KeyValueComponent
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-page-header
      [back]="backLink()"
      [title]="'purchasing.salaryAdvanceForm.title' | translate"
      [subtitle]="'purchasing.salaryAdvanceForm.subtitle' | translate"
    />

    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'purchasing.salaryAdvanceForm.loading' | translate" />
      }
      @case ('error') {
        <bba-error-state [error]="$any(load()).error" (retry)="start()" />
      }
      @default {
        @if (bankOptions().length === 0) {
          <bba-banner tone="warning" data-testid="no-bank">{{ 'purchasing.employeePaymentForm.noBankAccount' | translate }}</bba-banner>
        }
        @if (employeeOptions().length === 0) {
          <bba-banner tone="warning" data-testid="no-employee">{{ 'purchasing.salaryAdvanceForm.noEmployee' | translate }}</bba-banner>
        }
        <form class="form-stack" [formGroup]="form" (ngSubmit)="save()" novalidate>
          <bba-card [heading]="'purchasing.salaryAdvanceForm.advance' | translate">
            <div class="fields">
              <bba-combobox
                data-testid="salary-advance-employee"
                [label]="'purchasing.employeeAdvance.employee' | translate"
                [control]="form.controls.employeeId"
                [options]="employeeOptions()"
              />
              <div class="pair">
                <bba-combobox
                  data-testid="salary-advance-branch"
                  [label]="'purchasing.employeeAdvance.branch' | translate"
                  [control]="form.controls.branchId"
                  [options]="branches()"
                />
                <bba-money-input
                  data-testid="salary-advance-amount"
                  [label]="'purchasing.employeeAdvance.amount' | translate"
                  [control]="form.controls.amount"
                  name="amount"
                />
              </div>
              <div class="pair">
                <bba-date-input
                  data-testid="salary-advance-discount"
                  [label]="'purchasing.salaryAdvanceForm.discountDate' | translate"
                  [control]="form.controls.discountDate"
                  [min]="form.controls.advanceDate.value"
                  [max]="latest()"
                  name="discountDate"
                />
                <bba-key-value data-testid="salary-advance-discounted-by" [items]="discountedBy()" />
              </div>
              <bba-field
                data-testid="salary-advance-purpose"
                [label]="'purchasing.employeeAdvance.purpose' | translate"
                [control]="form.controls.purpose"
                [maxLength]="purposeLength"
                name="purpose"
              />
              <p class="text-secondary text-caption" data-testid="salary-advance-note">
                {{ 'purchasing.salaryAdvanceForm.note' | translate }}
              </p>
            </div>
          </bba-card>
          <bba-card [heading]="'purchasing.salaryAdvanceForm.payment' | translate">
            <div class="fields">
              <div class="pair">
                <bba-select
                  data-testid="salary-advance-bank"
                  [label]="'purchasing.employeePayment.bank' | translate"
                  [control]="form.controls.bankAccountId"
                  [options]="bankOptions()"
                />
                <bba-select
                  data-testid="salary-advance-method"
                  [label]="'purchasing.employeePayment.method' | translate"
                  [control]="form.controls.method"
                  [options]="methodOptions"
                />
              </div>
              <div class="pair">
                <bba-field
                  data-testid="salary-advance-reference"
                  [label]="(cheque() ? 'purchasing.salaryAdvanceForm.chequeNumber' : 'purchasing.employeePayment.reference') | translate"
                  [control]="form.controls.reference"
                  [maxLength]="referenceLength"
                  [hint]="
                    (cheque() ? 'purchasing.salaryAdvanceForm.chequeHint' : 'purchasing.employeePaymentForm.referenceLater') | translate
                  "
                  name="reference"
                />
                <bba-date-input
                  data-testid="salary-advance-date"
                  [label]="'purchasing.employeePayment.date' | translate"
                  [control]="form.controls.advanceDate"
                  [min]="first"
                  [max]="today"
                  name="advanceDate"
                />
              </div>
            </div>
          </bba-card>
          @if (failure(); as failure) {
            <bba-banner tone="danger" data-testid="salary-advance-error">{{ failure.key | translate: failure.params }}</bba-banner>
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
              data-testid="salary-advance-save"
              [label]="'purchasing.salaryAdvanceForm.save' | translate"
              [loading]="saving()"
              [disabled]="bankOptions().length === 0"
            />
          </div>
        </form>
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
export class SalaryAdvanceFormPage implements OnInit {
  readonly medio = input<string | undefined>();
  readonly desde = input<string | undefined>();

  private readonly api = inject(PayApi);
  private readonly treasury = inject(TreApi);
  private readonly inventory = inject(InvApi);
  private readonly dimensions = inject(DimApi);
  private readonly session = inject(SessionStore);
  private readonly translate = inject(TranslateService);
  protected readonly origin = inject(OriginNav);
  /** UX-2: back to the page this one was opened from, else the list (read once: the page may rewrite its own query). */
  protected readonly backTo = this.origin.back({
    url: '/compras/pagos-empleados',
    label: this.translate.instant('purchasing.employeePayments.title') as string
  });
  /** The link back: where the form was opened from; on a direct link, the record it belongs to, else the list (UX-2). */
  protected readonly backLink = computed<PageOrigin>(() => {
    const id = this.batches();
    return this.backTo.fromOrigin || !id
      ? this.backTo
      : { url: '/nomina/lotes', label: this.translate.instant('purchasing.origin.payrollBatches') as string };
  });
  private readonly toast = inject(ToastService);
  private readonly router = inject(Router);
  private readonly key = new IdempotencyKey();

  protected readonly today = todayInGuatemala();
  protected readonly first = FIRST_EMPLOYEE_DATE;
  protected readonly referenceLength = REFERENCE_LENGTH;
  protected readonly purposeLength = PURPOSE_LENGTH;
  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);
  protected readonly banks = signal<BankAccountResponse[]>([]);
  protected readonly employees = signal<EmployeePaymentEmployee[]>([]);
  protected readonly branches = signal<ComboOption[]>([]);
  protected readonly methodOptions: SelectOption[] = SALARY_ADVANCE_METHODS.map((value) => ({
    value,
    label: this.translate.instant(`purchasing.method.${value}`) as string
  }));

  protected readonly form = new FormGroup({
    bankAccountId: new FormControl<string | null>(null, { validators: [Validators.required] }),
    method: new FormControl<string | null>('CHEQUE', { validators: [Validators.required] }),
    reference: new FormControl('', { nonNullable: true, validators: [Validators.maxLength(REFERENCE_LENGTH)] }),
    advanceDate: new FormControl(this.today, { nonNullable: true, validators: [Validators.required] }),
    employeeId: new FormControl<string | null>(null, { validators: [Validators.required] }),
    branchId: new FormControl<string | null>(null, { validators: [Validators.required] }),
    amount: new FormControl<number | null>(null, {
      validators: [Validators.required, Validators.min(1), Validators.max(MAX_EXPENSE_AMOUNT)]
    }),
    discountDate: new FormControl(monthEnd(this.today), { nonNullable: true, validators: [Validators.required] }),
    purpose: new FormControl(DEFAULT_PURPOSE, { nonNullable: true, validators: [Validators.maxLength(PURPOSE_LENGTH)] })
  });
  /** "Descuento: Nómina de fin de mes" (read only, so a line of text and not a disabled field): payroll counts the advance in the closing run of the discount date's month. */
  protected readonly discountedBy = computed<KeyValueItem[]>(() => [
    {
      label: this.translate.instant('purchasing.salaryAdvanceForm.discountedBy') as string,
      value: this.translate.instant('purchasing.salaryAdvanceForm.closingRun') as string
    }
  ]);
  private readonly method = signal<string | null>('CHEQUE');
  private readonly advanceDate = signal(this.today);

  protected readonly batches = computed(() => fromBatches(this.desde()));
  protected readonly cheque = computed(() => this.method() === 'CHEQUE');
  protected readonly latest = computed(() => latestDiscount(this.advanceDate()));
  protected readonly bankOptions = computed<SelectOption[]>(() =>
    this.banks().map((bank) => ({ value: bank.id, label: `${bank.name} · ${bank.bankName} ${bank.accountNumber}` }))
  );
  protected readonly employeeOptions = computed<ComboOption[]>(() =>
    this.employees().map((employee) => ({ value: employee.id, code: employee.code, label: employee.name }))
  );

  ngOnInit(): void {
    const method = methodOfMedium(this.medio());
    this.form.controls.method.setValue(method);
    this.method.set(method);
    this.form.controls.method.valueChanges.subscribe((value) => {
      this.method.set(value);
      this.form.controls.reference.updateValueAndValidity();
    });
    this.form.controls.reference.addValidators((control) => {
      const problem = referenceProblem(this.method(), control.value ?? '');
      return problem === null ? null : { server: { key: `purchasing.salaryAdvanceForm.reference.${problem}`, params: {} } };
    });
    this.form.controls.advanceDate.valueChanges.subscribe((value) => {
      this.advanceDate.set(value);
      if (value) this.form.controls.discountDate.setValue(monthEnd(value));
    });
    void this.start();
  }

  protected async start(): Promise<void> {
    this.load.set({ state: 'loading' });
    try {
      const [banks, offered, choices] = await Promise.all([
        firstValueFrom(this.treasury.listBankAccounts({ query: { page: 1, size: 200, active: true } })),
        firstValueFrom(this.api.listSalaryAdvanceEmployees({ query: { date: this.today } })),
        loadDimensionChoices(this.inventory, this.dimensions, (code) => this.session.can(code))
      ]);
      const accounts = payingAccounts(banks.items);
      if (accounts.length === 1) this.form.controls.bankAccountId.setValue(accounts[0].id);
      this.banks.set(accounts);
      this.employees.set(offered.items);
      this.branches.set(choices.branches);
      this.load.set({ state: 'ready' });
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  /** Cancelar: back to where the form was opened from (UX-2), as the header's link does. */
  protected back(): void {
    void this.router.navigateByUrl(this.backLink().url);
  }

  protected async save(): Promise<void> {
    if (this.saving()) return;
    this.form.markAllAsTouched();
    if (this.form.invalid) return;
    const v = this.form.getRawValue();
    this.saving.set(true);
    this.failure.set(null);
    try {
      const saved = await firstValueFrom(
        this.api.prepareSalaryAdvance(
          { header: { 'Idempotency-Key': this.key.current() } },
          salaryAdvanceBody({
            employeeId: v.employeeId!,
            branchId: v.branchId!,
            bankAccountId: v.bankAccountId!,
            method: v.method as (typeof SALARY_ADVANCE_METHODS)[number],
            reference: v.reference,
            advanceDate: v.advanceDate,
            discountDate: v.discountDate,
            amount: v.amount!,
            purpose: v.purpose
          })
        )
      );
      this.toast.success('purchasing.salaryAdvanceForm.done', { number: saved.number });
      void this.router.navigate(['/compras/pagos-empleados', saved.id], carryOrigin(this.backLink()));
    } catch (error) {
      const failure = toApiError(error);
      if (failure.status >= 400 && failure.status < 500 && failure.code !== 'IDEMPOTENCY_IN_PROGRESS') this.key.renew();
      if (failure.fieldErrors.length > 0) {
        for (const field of failure.fieldErrors) {
          const control = this.form.get(field.field);
          control?.setErrors({ server: { key: fieldErrorKey(field.code), params: field.params } });
          control?.markAsTouched();
        }
        const first = failure.fieldErrors[0];
        this.failure.set({ key: fieldErrorKey(first.code), params: first.params });
      } else {
        this.failure.set({ key: errorKey(failure.code), params: { ...failure.params } as Record<string, unknown> });
      }
      this.saving.set(false);
    }
  }
}
