import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, inject, input, signal } from '@angular/core';
import { takeUntilDestroyed, toSignal } from '@angular/core/rxjs-interop';
import {
  type AbstractControl,
  FormArray,
  FormControl,
  FormGroup,
  ReactiveFormsModule,
  type ValidationErrors,
  Validators
} from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import type { BankAccountResponse, CashSessionResponse, CustomerResponse, SaleResponse } from '@bba/api';
import { CliApi } from '@bba/api/cli';
import { PosApi } from '@bba/api/pos';
import { SalApi } from '@bba/api/sal';
import { TreApi } from '@bba/api/tre';
import { type ApiError, IdempotencyKey, OriginNav, SessionStore, errorKey, fieldErrorKey, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  type ComboOption,
  ComboboxComponent,
  ConfirmDialogService,
  DateInputComponent,
  ErrorStateComponent,
  FieldComponent,
  MoneyInputComponent,
  PageHeaderComponent,
  ReasonComponent,
  type SelectOption,
  SelectComponent,
  SpinnerComponent,
  StatusTagComponent,
  ToastService,
  formatDate,
  formatMoney,
  todayInGuatemala
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom, startWith } from 'rxjs';
import {
  MAX_APPLICATIONS,
  MAX_RECEIPT_AMOUNT,
  RECEIPT_FORMS,
  RECEIPT_NOTES_LENGTH,
  RECEIPT_REFERENCE_LENGTH,
  type ReceiptForm,
  applicationPath,
  applicationSummary,
  collectableNow,
  earliestCollection,
  daysOverdue,
  isBankForm,
  minimumReceiptDate,
  receiptBody,
  referenceValid,
  type SpreadMode,
  WITHHOLDING_CERTIFICATE_LENGTH,
  linesOnAmountChange,
  nextSpreadMode,
  suggestedVatWithholding,
  vatWithholdingCap,
  withholdingProblem
} from '../receipt-rules';
import { FEL_TONE, dteOf } from '../sale-rules';
import { myOpenSessions } from '../cash/cash-choices';
import { loadBankAccounts, loadCustomers } from '../sales/sale-choices';

const PAGE_SIZE = 200;

interface Choices {
  readonly customers: readonly CustomerResponse[];
  readonly customerOptions: ComboOption[];
  readonly banks: readonly BankAccountResponse[];
  readonly bankOptions: SelectOption[];
  /** 7d (UC-SAL-009 E12): the recorder's open cash sessions; a cash receipt names the branch of one of them. */
  readonly sessions: readonly CashSessionResponse[];
  readonly branchOptions: SelectOption[];
}

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; choices: Choices };
type Sales = { state: 'idle' } | { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready' };

/** A failure said above the submit button, with an optional link (the system accounts for a missing cash account). */
interface Failure {
  readonly key: string;
  readonly params: Record<string, unknown>;
  readonly link?: { readonly route: string[]; readonly label: string };
}

const serverError = (key: string, params: Record<string, unknown> = {}): ValidationErrors => ({ server: { key, params } });

/** A reference: letters, digits, dashes, slashes and spaces (UC-SAL-009 E2, BR-SAL-018). */
function referenceText(control: AbstractControl<string>): ValidationErrors | null {
  return referenceValid(control.value ?? '') ? null : serverError('sales.collect.referenceInvalid');
}

/** An amount above 0 when typed (an empty one is left out, or is the `required` validator's). */
function positive(control: AbstractControl<number | null>): ValidationErrors | null {
  return control.value !== null && control.value < 1 ? serverError('sales.collect.amountPositive') : null;
}

/** An application never above its sale's balance (BR-SAL-017, UC-SAL-009 E7), said with the balance. */
function withinBalance(balance: number) {
  return (control: AbstractControl<number | null>): ValidationErrors | null =>
    control.value !== null && control.value > balance ? serverError('sales.collect.aboveBalance', { balance: formatMoney(balance) }) : null;
}

/** A withholding never above the rate's share of its sale's IVA (BR-SAL-035, UC-SAL-009 E16), said with that cap. */
function withinCap(cap: number) {
  return (control: AbstractControl<number | null>): ValidationErrors | null =>
    control.value !== null && control.value > cap ? serverError('sales.collect.withheldAboveCap', { max: formatMoney(cap) }) : null;
}

/**
 * One open sale of the customer and the amount typed for it; a sale that cannot be collected now has no amount (UC-SAL-009 E6).
 * Slice 14f (A6): for a withholding agent's sale, the IVA the customer withheld with its certificate's number and date; the amount
 * starts at the suggestion (15 % of the sale's IVA from a total of Q2,500.00) and never goes above that cap.
 */
function newLine(sale: SaleResponse, amount: number | null = null, agent = false) {
  const collectable = collectableNow(sale);
  // A voided sale that owes again takes money only (UC-SAL-009 A9).
  const withholds = collectable && agent && sale.status !== 'ANULADA';
  const cap = vatWithholdingCap(sale.vat);
  return new FormGroup({
    sale: new FormControl<SaleResponse>(sale, { nonNullable: true }),
    amount: new FormControl<number | null>(
      { value: collectable ? amount : null, disabled: !collectable },
      { validators: [positive, withinBalance(sale.balance)] }
    ),
    withheld: new FormControl<number | null>(withholds ? suggestedVatWithholding(sale) : null, {
      validators: [positive, withinCap(cap)]
    }),
    certificateNumber: new FormControl('', { nonNullable: true, validators: Validators.maxLength(WITHHOLDING_CERTIFICATE_LENGTH) }),
    certificateDate: new FormControl('', { nonNullable: true })
  });
}

type Line = ReturnType<typeof newLine>;

/**
 * "Registrar cobro" (UC-SAL-009, `/ventas/cobros/nuevo`; `?cliente=` from a customer's page, a sale's page or a row of "Cuentas por
 * cobrar", and `&venta=` from a sale's page, which fills that sale's balance as its amount and as the amount received): the customer
 * in any status (BR-SAL-017) with its info line, the date (today; not before the chosen sales), the form (Efectivo only without
 * `bank.read`, E4), the bank account for a bank form (active, in GTQ), the reference named by the form, the amount received, notes;
 * below, the customer's open credit sales oldest due date first, a pending one disabled with its state. Typing the amount spreads it
 * oldest due first ("Aplicar a las más antiguas" again on demand); every amount can be changed; "Aplicado" and "Por aplicar" must
 * meet before sending. "Registrar cobro" asks first, then records with one `Idempotency-Key`, kept after a failure and renewed after
 * a receipt; the API's field errors go under their fields and lines, its refusals are said above the button with their figures.
 */
@Component({
  selector: 'bba-receipt-form-page',
  imports: [
    ReactiveFormsModule,
    RouterLink,
    PageHeaderComponent,
    ReasonComponent,
    ButtonComponent,
    BannerComponent,
    FieldComponent,
    DateInputComponent,
    MoneyInputComponent,
    ComboboxComponent,
    SelectComponent,
    StatusTagComponent,
    SpinnerComponent,
    ErrorStateComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: { class: 'navy-workspace' },
  templateUrl: './receipt-form-page.html',
  styleUrl: './receipt-form-page.scss'
})
export class ReceiptFormPage implements OnInit {
  /** The customer chosen from its page, a sale's page or its row of "Cuentas por cobrar" (UC-SAL-009 A1). */
  readonly cliente = input<string | undefined>();
  /** The sale whose page opened this one: its balance is filled as its amount and as the amount received (A1). */
  readonly venta = input<string | undefined>();

  private readonly api = inject(SalApi);
  private readonly customersApi = inject(CliApi);
  private readonly treasury = inject(TreApi);
  private readonly pos = inject(PosApi);
  private readonly session = inject(SessionStore);
  private readonly router = inject(Router);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  private readonly destroy = inject(DestroyRef);
  protected readonly origin = inject(OriginNav);
  /** UX-2: back to the page that opened this one (the list, the aging, a customer or a sale), else to the receipts. Read once. */
  protected readonly backTarget = this.origin.back({
    url: '/ventas/cobros',
    label: this.translate.instant('sales.receipts.title') as string
  });

  protected readonly today = todayInGuatemala();
  /** UC-SAL-009 E4: a bank form needs `bank.read`; without it the page offers cash only and never reads the bank accounts. */
  protected readonly canBanks = this.session.can('bank.read');
  /** 7d (UC-SAL-009 E12): cash goes through the recorder's own open cash session, which needs `cash.operate`. */
  protected readonly canCash = this.session.can('cash.operate');
  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly sales = signal<Sales>({ state: 'idle' });
  protected readonly saving = signal(false);
  protected readonly failure = signal<Failure | null>(null);
  private readonly key = new IdempotencyKey();
  /** Each sent application's row on the page, for the API's `applications[n]` and `params.line`. */
  private sentRows: number[] = [];
  /** The sale of `?venta=`, prefilled once its customer's open sales are read. */
  private prefillSale: string | null = null;
  /** While `&venta=` sets the amount received, it is not spread over the oldest sales. */
  private prefilling = false;
  /** How a change of "Monto recibido" fills the lines (parity P1): oldest first, on the `&venta=` sale, or not at all once typed. */
  private spreadMode: SpreadMode = nextSpreadMode('opened');
  private chosenSale: string | null = null;

  protected readonly customerId = new FormControl<string | null>(null, Validators.required);
  protected readonly receiptDate = new FormControl(this.today, { nonNullable: true, validators: Validators.required });
  /** SALES-09: who may use the bank accounts chooses the form (it starts empty, so no till warning shows before a choice); the cashier's only form is cash. */
  protected readonly form = new FormControl<string | null>(this.canBanks ? null : this.canCash ? 'EFECTIVO' : null, Validators.required);
  protected readonly bankAccountId = new FormControl<string | null>(null);
  protected readonly branchId = new FormControl<string | null>(null);
  protected readonly reference = new FormControl('', {
    nonNullable: true,
    validators: [Validators.maxLength(RECEIPT_REFERENCE_LENGTH), referenceText]
  });
  protected readonly amount = new FormControl<number | null>(null, [Validators.required, positive]);
  protected readonly notes = new FormControl('', { nonNullable: true, validators: Validators.maxLength(RECEIPT_NOTES_LENGTH) });
  protected readonly lines = new FormArray<Line>([]);
  protected readonly group = new FormGroup({
    customerId: this.customerId,
    receiptDate: this.receiptDate,
    form: this.form,
    bankAccountId: this.bankAccountId,
    branchId: this.branchId,
    reference: this.reference,
    amount: this.amount,
    notes: this.notes,
    applications: this.lines
  });

  protected readonly referenceLength = RECEIPT_REFERENCE_LENGTH;
  protected readonly certificateLength = WITHHOLDING_CERTIFICATE_LENGTH;
  protected readonly notesLength = RECEIPT_NOTES_LENGTH;
  protected readonly formatMoney = formatMoney;

  private readonly groupChanges = toSignal(this.group.valueChanges.pipe(startWith(null)));
  private readonly customerChanges = toSignal(this.customerId.valueChanges.pipe(startWith(null)));

  protected readonly choices = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.choices : null;
  });

  protected readonly customer = computed(() => {
    this.customerChanges();
    const id = this.customerId.value;
    return this.choices()?.customers.find((item) => item.id === id) ?? null;
  });

  /**
   * Slice 14f stage 4 (A6, BR-CLI-017): the customer is marked an IVA withholding agent, so each sale's line offers "IVA retenido por
   * el cliente"; for any other customer the page sends none (E14).
   */
  protected readonly agent = computed(() => this.customer()?.vatWithholdingAgent === true);

  /** UC-SAL-009 step 1: the customer's NIT, status and "Saldo CxC" (the API sends the balance with `sale.read`). */
  protected readonly customerInfo = computed(() => {
    const c = this.customer();
    if (!c) return null;
    const status = this.label(`customerStatus.${c.status}`, c.status);
    return c.receivablesBalance === null || c.receivablesBalance === undefined
      ? this.t('collect.customerInfoNoBalance', { nit: c.nit, status })
      : this.t('collect.customerInfo', { nit: c.nit, status, balance: formatMoney(c.receivablesBalance) });
  });

  /** BR-SAL-018: the bank forms for who holds `bank.read` (E4), cash for who may hold a cash session (7d, E12). */
  protected readonly formOptions: SelectOption[] = RECEIPT_FORMS.filter((form) => (form === 'EFECTIVO' ? this.canCash : this.canBanks)).map(
    (form) => ({
      value: form,
      label: this.label(`receiptForm.${form}`, form)
    })
  );

  /** The till warning and the branch of the cash session belong to cash alone, so they wait until "Efectivo" is chosen (SALES-09). */
  protected readonly cashForm = computed(() => {
    this.groupChanges();
    return this.form.value === 'EFECTIVO';
  });

  protected readonly bankForm = computed(() => {
    this.groupChanges();
    return isBankForm(this.form.value);
  });

  /** The hint under "Forma de cobro": what the user's permissions leave out. */
  protected readonly formHint = computed(() =>
    this.canBanks ? (this.canCash ? null : this.t('collect.bankOnly')) : this.t(this.canCash ? 'collect.cashOnly' : 'collect.noForm')
  );

  /** 7d (E12): a cash receipt with no open cash session of the recorder to count it. */
  protected readonly sessionMissing = computed(() => {
    this.groupChanges();
    return this.form.value === 'EFECTIVO' && this.choices() !== null && this.choices()!.sessions.length === 0;
  });

  /** Why "Registrar cobro" is not available: the first thing missing, said beside the button (UX-1). */
  protected readonly sendBlock = computed(() => {
    this.groupChanges();
    if (this.load().state !== 'ready') return null;
    if (!this.customerId.value) return 'sales.collect.block.customer';
    if (this.sales().state === 'ready' && this.lines.length === 0) return 'sales.collect.block.noSales';
    return null;
  });

  /** "Referencia", named by the form: the transfer's, the deposit slip's or the customer's cheque number; optional for cash. */
  protected readonly referenceLabel = computed(() => {
    this.groupChanges();
    return `sales.collect.reference.${this.form.value ?? 'EFECTIVO'}`;
  });

  /** What is applied, what is left, how many sales take an amount, and the earliest date the chosen sales allow. */
  protected readonly summary = computed(() => {
    this.groupChanges();
    const rows = this.lines.controls.map((row) => row.getRawValue());
    const chosen = rows.filter((row) => row.amount !== null && row.amount > 0);
    const agent = this.agent();
    return {
      ...applicationSummary(
        this.amount.value,
        rows.map((row) => row.amount),
        rows.map((row) => (agent ? row.withheld : null))
      ),
      minDate: minimumReceiptDate(chosen.map((row) => earliestCollection(row.sale)))
    };
  });

  ngOnInit(): void {
    this.customerId.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe(() => this.customerChanged());
    this.form.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe(() => this.formChanged());
    // The amount received fills the lines as spreadMode says (UC-SAL-009 step 1, parity P1): oldest due date first until the user
    // types a line's amount, on the `&venta=` sale when the page came from one; a typed line is never overwritten.
    this.amount.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe(() => {
      if (!this.prefilling) this.respread();
    });
    this.formChanged();
    void this.start();
  }

  /** Loads the customers (every status: a customer sent back to approval still owes, BR-SAL-017) and, with `bank.read`, the banks. */
  protected async start(): Promise<void> {
    this.load.set({ state: 'loading' });
    try {
      const [customers, banks, sessions] = await Promise.all([
        loadCustomers(this.customersApi),
        this.canBanks ? loadBankAccounts(this.treasury) : Promise.resolve([] as BankAccountResponse[]),
        this.canCash ? myOpenSessions(this.pos) : Promise.resolve([] as CashSessionResponse[])
      ]);
      this.load.set({
        state: 'ready',
        choices: {
          customers,
          customerOptions: customers.map((customer) => ({ value: customer.id, code: customer.code, label: customer.legalName })),
          banks,
          bankOptions: banks.map((bank) => ({ value: bank.id, label: `${bank.name} · ${bank.bankName} ${bank.accountNumber}` })),
          sessions,
          branchOptions: sessions.map((item) => ({
            value: item.branch.id,
            label: `${item.branch.code} ${item.branch.name} · ${item.number}`
          }))
        }
      });
      this.formChanged();
      const customer = this.cliente();
      if (customer && customers.some((item) => item.id === customer)) {
        this.prefillSale = this.venta() ?? null;
        this.customerId.setValue(customer);
      }
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  /** A bank form asks for its bank account and its reference (UC-SAL-009 E2); cash for neither. */
  private formChanged(): void {
    const bank = isBankForm(this.form.value);
    this.bankAccountId.setValidators(bank ? Validators.required : null);
    if (!bank) this.bankAccountId.setValue(null, { emitEvent: false });
    else if (!this.bankAccountId.value && this.choices()?.banks.length === 1) this.bankAccountId.setValue(this.choices()!.banks[0].id);
    this.reference.setValidators([...(bank ? [Validators.required] : []), Validators.maxLength(RECEIPT_REFERENCE_LENGTH), referenceText]);
    // 7d (E12): cash names the branch of one of the recorder's open sessions, the first proposed.
    const cash = this.form.value === 'EFECTIVO';
    this.branchId.setValidators(cash ? Validators.required : null);
    if (!cash) this.branchId.setValue(null, { emitEvent: false });
    else if (!this.branchId.value && this.choices()?.branchOptions.length) this.branchId.setValue(this.choices()!.branchOptions[0].value);
    this.branchId.updateValueAndValidity({ emitEvent: false });
    this.bankAccountId.updateValueAndValidity({ emitEvent: false });
    this.reference.updateValueAndValidity({ emitEvent: false });
  }

  /** A new customer clears the lines and loads its open sales (UC-SAL-009 A1). */
  private customerChanged(): void {
    this.spreadMode = nextSpreadMode('customerChanged');
    this.chosenSale = null;
    this.lines.clear();
    this.failure.set(null);
    this.sales.set({ state: 'idle' });
    if (this.customerId.value) void this.loadSales();
  }

  /**
   * The customer's open credit sales (UC-SAL-001 with `open=true`, `sort=dueDate`), every page. `keep` carries the amounts typed before
   * (E6: a sale that cannot be collected any more is shown as it is now, the others keep theirs, each capped at its balance now).
   */
  protected async loadSales(keep: ReadonlyMap<string, number | null> | null = null): Promise<void> {
    const customer = this.customerId.value;
    if (!customer) return;
    this.sales.set({ state: 'loading' });
    try {
      const items: SaleResponse[] = [];
      for (let page = 1; ; page++) {
        const answer = await firstValueFrom(
          this.api.listSales({ query: { customerId: customer, open: true, sort: 'dueDate', page, size: PAGE_SIZE } })
        );
        items.push(...answer.items);
        if (!answer.page.hasNext) break;
      }
      if (this.customerId.value !== customer) return;
      this.lines.clear();
      const agent = this.agent();
      for (const sale of items) {
        const kept = keep?.get(sale.id) ?? null;
        const row = newLine(sale, kept === null ? null : Math.min(kept, sale.balance), agent);
        // Slice 14f (A6): a withholding typed settles part of the sale, so the amount received is spread again (not by hand).
        row.controls.withheld.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe(() => {
          if (!this.prefilling) this.respread();
        });
        this.lines.push(row);
      }
      if (keep === null) this.prefill();
      this.sales.set({ state: 'ready' });
    } catch (error) {
      if (this.customerId.value === customer) this.sales.set({ state: 'error', error: toApiError(error) });
    }
  }

  /** `&venta=` (A1): that sale's balance as its amount and as the amount received; otherwise the amount typed is spread again. */
  private prefill(): void {
    const id = this.prefillSale;
    this.prefillSale = null;
    const row = id ? this.lines.controls.find((line) => line.controls.sale.value.id === id && line.controls.amount.enabled) : undefined;
    if (row) {
      // The amount received is that sale's balance, shown in its field; only that sale takes it (not the oldest first).
      const balance = row.controls.sale.value.balance;
      // Slice 14f (A6): an agent's suggested withholding settles part of it, so the money received is the rest.
      const withheld = this.agent() ? Math.max(0, Math.min(balance, row.controls.withheld.value ?? 0)) : 0;
      this.spreadMode = nextSpreadMode('saleChosen');
      this.chosenSale = id;
      this.prefilling = true;
      this.amount.setValue(balance - withheld);
      this.prefilling = false;
      for (const line of this.lines.controls) {
        if (line.controls.amount.enabled) line.controls.amount.setValue(line === row ? balance : null);
      }
      return;
    }
    this.spread();
  }

  /** "Aplicar a las más antiguas": the amount received over the open sales in their order (oldest due date first), from now on. */
  protected spread(): void {
    this.spreadMode = nextSpreadMode('applyOldest');
    this.chosenSale = null;
    this.fill(linesOnAmountChange(this.spreadMode, this.amount.value, this.openSales(), null));
  }

  /** The user typed an amount on a line: a later change of the amount received leaves every line as it is (parity P1). */
  protected lineTyped(): void {
    this.spreadMode = nextSpreadMode('lineTyped');
  }

  /** The amount received over the lines as [spreadMode] says; nothing when the user typed a line (parity P1). */
  private respread(): void {
    this.fill(linesOnAmountChange(this.spreadMode, this.amount.value, this.openSales(), this.chosenSale));
  }

  private openSales() {
    const agent = this.agent();
    return this.lines.controls.map((row) => ({
      id: row.controls.sale.value.id,
      balance: row.controls.sale.value.balance,
      collectable: row.controls.amount.enabled,
      withheld: agent ? (row.controls.withheld.value ?? 0) : 0
    }));
  }

  /** "Sugerido Q 48.21 · hasta Q 48.21" under a withholding: the suggestion from Q2,500.00 and the cap (A6, E16). */
  protected withheldHint(sale: SaleResponse): string {
    const cap = vatWithholdingCap(sale.vat);
    const suggested = suggestedVatWithholding(sale);
    return suggested === null
      ? this.t('collect.withheldHintCap', { max: formatMoney(cap) })
      : this.t('collect.withheldHint', { suggested: formatMoney(suggested), max: formatMoney(cap) });
  }

  /**
   * Slice 14f (A6, E2, E3, E16): each applied line's withholding checked before sending, its error on its field: at most the cap and
   * the line's amount, with the certificate's number (1 to 30) and its date between the sale's and the receipt's. True when all hold.
   */
  private checkWithholdings(): boolean {
    if (!this.agent()) return true;
    let ok = true;
    for (const row of this.lines.controls) {
      const value = row.getRawValue();
      if (value.amount === null || value.amount <= 0) continue;
      const problem = withholdingProblem(
        { amount: value.withheld, certificateNumber: value.certificateNumber, certificateDate: value.certificateDate },
        value.sale,
        value.amount,
        this.receiptDate.value
      );
      if (!problem) continue;
      const params: Record<string, unknown> = { ...(problem.params ?? {}) };
      if (typeof params['max'] === 'number' && problem.field === 'amount') params['max'] = formatMoney(params['max'] as number);
      if (typeof params['date'] === 'string') params['date'] = formatDate(params['date'] as string);
      const control =
        problem.field === 'amount'
          ? row.controls.withheld
          : problem.field === 'certificateNumber'
            ? row.controls.certificateNumber
            : row.controls.certificateDate;
      control.setErrors(serverError(`sales.collect.${problem.key}`, params));
      control.markAsTouched();
      ok = false;
    }
    return ok;
  }

  /** What "no earlier than" means: a sale's date or, with a voided sale among those collected, the day it owes from (A9). */
  private dateFloorKey(): string {
    const voided = this.lines.controls.some((row) => row.controls.amount.value && row.controls.sale.value.status === 'ANULADA');
    return voided ? 'sales.collect.dateBeforeOwed' : 'sales.collect.dateBeforeSale';
  }

  private fill(amounts: (number | null)[] | null): void {
    if (amounts === null) return;
    this.lines.controls.forEach((row, index) => {
      // Emitted, so each amount input shows its new figure.
      if (row.controls.amount.enabled) row.controls.amount.setValue(amounts[index]);
    });
  }

  protected dte(sale: SaleResponse): string | null {
    return dteOf(sale);
  }

  protected overdue(sale: SaleResponse): number {
    return daysOverdue(sale.dueDate, this.today);
  }

  protected felTone(status: SaleResponse['felStatus']) {
    return FEL_TONE[status] ?? 'neutral';
  }

  protected felLabel(status: string): string {
    return this.label(`felStatus.${status}`, status);
  }

  protected date(iso: string): string {
    return formatDate(iso);
  }

  /** "Registrar cobro": checks the page, asks (the receipt posts at once), then records it. */
  protected async save(): Promise<void> {
    if (this.saving()) return;
    this.failure.set(null);
    // An API field error stays on its control until that control changes; every control is checked again before sending.
    for (const control of [...Object.values(this.group.controls), ...this.lines.controls.flatMap((row) => Object.values(row.controls))]) {
      if (control !== this.lines) control.updateValueAndValidity({ emitEvent: false });
    }
    this.group.updateValueAndValidity({ emitEvent: false });
    this.group.markAllAsTouched();
    const summary = this.summary();
    const withholdingsOk = this.checkWithholdings();
    if (this.group.invalid || !withholdingsOk) {
      this.failure.set({ key: 'sales.collect.invalid', params: {} });
      return;
    }
    if (summary.count === 0) {
      this.failure.set({ key: 'sales.collect.noAmount', params: {} });
      return;
    }
    if (summary.count > MAX_APPLICATIONS) {
      this.failure.set({ key: 'sales.collect.tooMany', params: { max: MAX_APPLICATIONS } });
      return;
    }
    if (summary.applied > MAX_RECEIPT_AMOUNT) {
      this.failure.set({ key: 'sales.collect.tooLarge', params: { max: formatMoney(MAX_RECEIPT_AMOUNT) } });
      return;
    }
    // BR-SAL-017, E5: no advance and no more applied than received; the server refuses it too.
    if (summary.unapplied !== 0) {
      this.failure.set({
        key: summary.unapplied > 0 ? 'sales.collect.unappliedLeft' : 'sales.collect.overApplied',
        params: { amount: formatMoney(Math.abs(summary.unapplied)) }
      });
      return;
    }
    if (this.receiptDate.value < summary.minDate) {
      this.receiptDate.setErrors(serverError(this.dateFloorKey(), { date: formatDate(summary.minDate) }));
      this.failure.set({ key: 'sales.collect.invalid', params: {} });
      return;
    }
    const customer = this.customer()!;
    const form = this.form.value as ReceiptForm;
    const bank = this.choices()?.banks.find((item) => item.id === this.bankAccountId.value);
    this.saving.set(true);
    const confirmed = await firstValueFrom(
      this.confirm.confirm({
        title: 'sales.collect.confirm.title',
        message: isBankForm(form) ? 'sales.collect.confirm.messageBank' : 'sales.collect.confirm.messageCash',
        warning: 'sales.collect.confirm.warning',
        params: {
          customer: customer.legalName,
          amount: formatMoney(this.amount.value ?? 0),
          form: this.label(`receiptForm.${form}`, form).toLowerCase(),
          account: bank ? `${bank.name} (${bank.bankName})` : '',
          count: summary.count
        },
        confirmLabel: 'sales.collect.confirm.confirm',
        icon: 'paid'
      })
    );
    if (!confirmed) {
      this.saving.set(false);
      return;
    }
    const { body, rows } = receiptBody(
      {
        customerId: customer.id,
        receiptDate: this.receiptDate.value,
        form,
        bankAccountId: this.bankAccountId.value,
        branchId: this.branchId.value,
        reference: this.reference.value,
        amount: this.amount.value ?? 0,
        notes: this.notes.value
      },
      this.lines.controls.map((row) => {
        const value = row.getRawValue();
        return {
          saleId: value.sale.id,
          amount: row.controls.amount.enabled ? value.amount : null,
          vatWithheld: this.agent()
            ? { amount: value.withheld, certificateNumber: value.certificateNumber, certificateDate: value.certificateDate }
            : null
        };
      })
    );
    this.sentRows = rows;
    try {
      const saved = await firstValueFrom(this.api.recordReceipt({ header: { 'Idempotency-Key': this.key.current() } }, body));
      this.key.renew();
      this.toast.success('sales.collect.done', { number: saved.number, amount: formatMoney(saved.amount), entry: saved.entry.number });
      await this.router.navigate(['/ventas/cobros', saved.id]);
    } catch (error) {
      await this.refused(toApiError(error));
    } finally {
      this.saving.set(false);
    }
  }

  /** A refused record: field errors under their fields and lines; the refusals with their figures and, where useful, a link. */
  private async refused(error: ApiError): Promise<void> {
    for (const item of error.fieldErrors) {
      const control = this.controlOf(item.field);
      if (control) {
        control.setErrors(this.fieldError(item.field, item.code, item.params));
        control.markAsTouched();
      }
    }
    const params = { ...error.params } as Record<string, unknown>;
    const money = (name: string) => (typeof params[name] === 'number' ? formatMoney(params[name] as number) : params[name]);
    switch (error.code) {
      case 'SAL_RECEIPT_ABOVE_BALANCE': {
        // E7: the line is marked with the balance now (another receipt may have taken part of it).
        const row = this.rowOf(Number(params['line']) - 1);
        const figures = { ...params, balance: money('balance'), amount: money('amount') };
        if (row) {
          row.controls.amount.setErrors(serverError('sales.collect.aboveBalanceNow', figures));
          row.controls.amount.markAsTouched();
        }
        this.failure.set({ key: errorKey(error.code), params: figures });
        return;
      }
      case 'SAL_SALE_NOT_COLLECTABLE': {
        // E6: a sale was voided or is pending again; the open sales are read again, the other amounts kept.
        const state = this.felLabel(String(params['felStatus'] ?? ''));
        this.failure.set({ key: 'sales.collect.saleGone', params: { ...params, state } });
        const keep = new Map(this.lines.controls.map((row) => [row.controls.sale.value.id, row.controls.amount.value]));
        await this.loadSales(keep);
        return;
      }
      case 'SAL_RECEIPT_UNAPPLIED':
        this.failure.set({
          key: errorKey(error.code),
          params: { amount: money('amount'), applied: money('applied'), vatWithheld: money('vatWithheld') ?? formatMoney(0) }
        });
        return;
      case 'SAL_VAT_WITHHOLDING_NOT_AGENT':
        // E14 (slice 14f): the customer is not an active, approved agent (its mark waits for approval, or it is stopped).
        this.failure.set({
          key: errorKey(error.code),
          params,
          ...(this.session.can('customer.read') && this.customerId.value
            ? { link: { route: ['/socios/clientes', this.customerId.value], label: 'sales.collect.openCustomer' } }
            : {})
        });
        return;
      case 'SAL_VAT_WITHHOLDING_TAKEN':
      case 'SAL_VAT_WITHHOLDING_ABOVE_RATE': {
        // E15: another live receipt withholds the sale's IVA; E16: above the rate's share of its IVA. The line's field says it.
        const row = this.rowOf(Number(params['line']) - 1);
        const figures = { ...params, max: money('max'), vat: money('vat') };
        if (row) {
          row.controls.withheld.setErrors(
            serverError(
              error.code === 'SAL_VAT_WITHHOLDING_TAKEN' ? 'sales.collect.withheldTaken' : 'sales.collect.withheldAboveCap',
              figures
            )
          );
          row.controls.withheld.markAsTouched();
        }
        this.failure.set({ key: errorKey(error.code), params: figures });
        return;
      }
      case 'POS_SESSION_REQUIRED':
        // 7d (E12): no open cash session of the recorder at the branch (closed in another tab): "Caja" opens one.
        this.failure.set({ key: errorKey(error.code), params, link: { route: ['/ventas/caja'], label: 'sales.collect.openDesk' } });
        return;
      case 'SAL_SYSTEM_ACCOUNT_MISSING':
        // E8: the CASH role (or, since slice 14f, VAT_WITHHELD_RECEIVED) names no account; who may set it is pointed to "Cuentas del
        // sistema" (UC-COA-007).
        this.failure.set({
          key: params['role'] === undefined || params['role'] === 'CASH' ? 'sales.collect.cashMissing' : errorKey(error.code),
          params: { ...params, role: this.label(`role.${String(params['role'])}`, String(params['role'])) },
          ...(this.session.can('account.update')
            ? { link: { route: ['/contabilidad/cuentas-del-sistema'], label: 'sales.collect.systemAccounts' } }
            : {})
        });
        return;
      case 'JRN_PERIOD_CLOSED':
        this.receiptDate.setErrors(serverError(errorKey(error.code), params));
        this.failure.set({
          key: 'sales.collect.periodClosed',
          params: { period: `${String(params['month'] ?? '').padStart(2, '0')}/${String(params['year'] ?? '')}` }
        });
        return;
      default:
        this.failure.set({ key: errorKey(error.code), params });
    }
  }

  /**
   * A field error as its field says it. The receipt date's `OUT_OF_RANGE` (E2, E3: a race past the page's own checks) names what it
   * means (parity P8): before the latest sale chosen (`min`), or after today (`max`); any other field the generic text.
   */
  private fieldError(field: string, code: string, params: Record<string, unknown> | undefined) {
    if (field === 'receiptDate' && code === 'OUT_OF_RANGE') {
      const min = params?.['min'];
      if (typeof min === 'string') return serverError(this.dateFloorKey(), { date: formatDate(min) });
      if (typeof params?.['max'] === 'string') return serverError('sales.collect.dateAfterToday', {});
    }
    if (field.endsWith('.vatWithheld.amount') && code === 'OUT_OF_RANGE' && typeof params?.['max'] === 'number') {
      return serverError('sales.collect.withheldUpTo', { max: formatMoney(params['max']) });
    }
    return serverError(fieldErrorKey(code), this.fieldParams(params));
  }

  /** A field error's params as its text shows them: a date as DD/MM/YYYY. */
  private fieldParams(params: Record<string, unknown> | undefined): Record<string, unknown> {
    const shaped = { ...(params ?? {}) };
    for (const name of ['min', 'max']) {
      const value = shaped[name];
      if (typeof value === 'string' && /^\d{4}-\d{2}-\d{2}$/.test(value)) shaped[name] = formatDate(value);
    }
    return shaped;
  }

  /** The control an API field error names (`reference`, `applications[1].amount`); an application's index maps to its row. */
  private controlOf(path: string): AbstractControl | null {
    const { line, field } = applicationPath(path);
    if (line === null) return field === 'applications' ? null : this.group.get(field);
    const row = this.rowOf(line);
    if (!row) return null;
    // Slice 14f: a withholding's fields have their own controls on the line.
    if (field === 'vatWithheld.certificateNumber') return row.controls.certificateNumber;
    if (field === 'vatWithheld.certificateDate') return row.controls.certificateDate;
    if (field.startsWith('vatWithheld')) return row.controls.withheld;
    return row.controls.amount;
  }

  /** The row of the page a sent application (0-based) came from, or null. */
  private rowOf(sent: number): Line | null {
    const index = this.sentRows[sent];
    return index === undefined || index >= this.lines.length ? null : this.lines.at(index);
  }

  /** A label of the area, or the raw code when it has none. */
  protected label(key: string, raw: string): string {
    const full = `sales.${key}`;
    const text = this.translate.instant(full) as string;
    return text === full ? raw : text;
  }

  private t(key: string, params?: Record<string, unknown>): string {
    return this.translate.instant(`sales.${key}`, params) as string;
  }
}
