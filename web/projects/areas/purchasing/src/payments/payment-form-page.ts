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
import type { AccountResponse, AdvanceResponse, BankAccountResponse, SupplierInvoiceResponse, SupplierResponse } from '@bba/api';
import { CoaApi } from '@bba/api/coa';
import { PayApi } from '@bba/api/pay';
import { SupApi } from '@bba/api/sup';
import { TreApi } from '@bba/api/tre';
import { type ApiError, IdempotencyKey, OriginNav, SessionStore, errorKey, fieldErrorKey, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  CheckboxComponent,
  type ComboOption,
  ComboboxComponent,
  ConfirmDialogService,
  DateInputComponent,
  ErrorStateComponent,
  FieldComponent,
  MoneyInputComponent,
  PageHeaderComponent,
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
import { carryOrigin } from '../origin-carry';
import { firstValueFrom, startWith } from 'rxjs';
import { fieldPath } from '../order-rules';
import { PaymentNotes } from './payment-notes';
import { MAX_PAYMENT_OFFSETS, type NoteDraft, noteTotals, notesBody, notesFault, offsetAboveOpenParams } from './payment-notes-rules';
import { loadSuppliers, supplierOptions } from '@bba/widgets';
import {
  FIRST_PAYMENT_DATE,
  MAX_PAYMENT_LINES,
  MAX_PAYMENT_TOTAL,
  PAYMENT_METHODS,
  PAYMENT_NOTES_LENGTH,
  type PaymentMethod,
  CHEQUE_LENGTH,
  REFERENCE_LENGTH,
  ADJUSTMENT_DESCRIPTION_MAX,
  ADJUSTMENT_DESCRIPTION_MIN,
  type DraftAdjustment,
  MAX_PAYMENT_ADJUSTMENTS,
  adjustmentsNet,
  availableOf,
  bankAmountOf,
  destinationBankFault,
  payableAdvances,
  defaultBankAccount,
  defaultMethod,
  draftIsrTotal,
  draftPaymentTotal,
  isrAdjusted,
  isrSubject,
  isrSuggestionOf,
  methodAllowed,
  minimumPaymentDate,
  PAYMENT_REASON_LENGTH,
  paymentBody,
  payingAccounts,
  referenceFault,
  referenceRequired
} from '../payment-rules';

const PAGE_SIZE = 200;

interface Choices {
  readonly suppliers: readonly SupplierResponse[];
  readonly supplierOptions: ComboOption[];
  readonly banks: readonly BankAccountResponse[];
  readonly bankOptions: SelectOption[];
  /** The ledger account the `BANK` system role names, the supplier's payment account when it names none (UC-SUP-002). */
  readonly bankRoleAccountId: string | null;
}

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; choices: Choices };
type Invoices = { state: 'idle' } | { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready' };

/** A failure said above the submit button, with an optional link (the payment that used a cheque number). */
interface Failure {
  readonly key: string;
  readonly params: Record<string, unknown>;
  readonly link?: { readonly route: string[]; readonly query: Record<string, string>; readonly label: string };
}

const serverError = (key: string, params: Record<string, unknown> = {}): ValidationErrors => ({ server: { key, params } });

/** The reference is required, except for an ACH or electronic payment, whose bank gives it later (UC-PAY-008 A6, UC-PAY-025). */
function referenceGiven(method: () => string | null) {
  return (control: AbstractControl<string>): ValidationErrors | null =>
    referenceRequired(method()) && (control.value ?? '').trim() === '' ? { required: true } : null;
}

/** A reference: letters, digits, dashes, slashes and spaces; a cheque number digits only (UC-PAY-008 E2, BR-PAY-016). */
function referenceText(method: () => string | null) {
  return (control: AbstractControl<string>): ValidationErrors | null => {
    switch (referenceFault(method(), control.value ?? '')) {
      case 'format':
        return serverError('purchasing.paymentForm.referenceInvalid');
      case 'cheque':
        return serverError('purchasing.paymentForm.chequeInvalid', { max: CHEQUE_LENGTH });
      default:
        return null;
    }
  };
}

/**
 * One open invoice of the supplier and the amount typed for it. An invoice that is a subject of ISR (its suggestion at the payment
 * date is above 0) is paid whole and by "Pagar saldo" only: its amount cannot be typed (UC-PAY-008 E13), and it takes the ISR
 * withheld (the suggestion by default, up to it) and a reason when that differs (BR-PAY-026).
 */
function newLine(invoice: SupplierInvoiceResponse, amount: number | null = null) {
  const row = new FormGroup({
    invoice: new FormControl<SupplierInvoiceResponse>(invoice, { nonNullable: true }),
    amount: new FormControl<number | null>(amount, [Validators.min(1), Validators.max(availableOf(invoice))]),
    isrAmount: new FormControl<number | null>(null, [Validators.min(0), Validators.max(isrSuggestionOf(invoice))]),
    isrReason: new FormControl('', { nonNullable: true, validators: Validators.maxLength(PAYMENT_REASON_LENGTH) })
  });
  if (isrSubject(invoice)) {
    row.controls.amount.disable({ emitEvent: false });
    if (amount !== null) row.controls.isrAmount.setValue(isrSuggestionOf(invoice), { emitEvent: false });
  }
  return row;
}

type Line = ReturnType<typeof newLine>;

/** BR-PAY-043: one adjustment row of the form. */
type AdjustmentRow = FormGroup<{
  accountId: FormControl<string | null>;
  side: FormControl<string | null>;
  description: FormControl<string>;
  amount: FormControl<number | null>;
}>;

/**
 * "Registrar pago" (UC-PAY-008, `/compras/pagos/nuevo`, `?proveedor=` from a supplier's page or a row of "Cuentas por pagar"):
 * the active supplier with its info line and whether its bank details are verified, its open invoices oldest due date first with
 * their total, balance, what pending payments hold and what is available, an amount for each ("Pagar saldo" fills the available
 * amount), the bank account (active, in GTQ; by default the one on the supplier's payment ledger account, or on the `BANK` role's
 * when it names none), the method (the
 * supplier's by default; the electronic ones disabled while its bank details are not verified, BR-PAY-015), the reference or
 * cheque number, the date (today; not before the chosen invoices), the beneficiary (read-only) and notes, and the total.
 * "Enviar a aprobación" asks first, then prepares the payment with one `Idempotency-Key` per body (a retry of the same body reuses
 * it); the API's field errors go under their fields and invoices, its refusals are said above the button with their figures.
 */
@Component({
  selector: 'bba-payment-form-page',
  imports: [
    ReactiveFormsModule,
    RouterLink,
    PageHeaderComponent,
    ButtonComponent,
    BannerComponent,
    CheckboxComponent,
    FieldComponent,
    DateInputComponent,
    MoneyInputComponent,
    ComboboxComponent,
    SelectComponent,
    StatusTagComponent,
    SpinnerComponent,
    ErrorStateComponent,
    PaymentNotes,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './payment-form-page.html',
  styleUrl: './payment-form-page.scss'
})
export class PaymentFormPage implements OnInit {
  /** The supplier chosen from its page or its row of "Cuentas por pagar" (UC-PAY-008 A1). */
  readonly proveedor = input<string | undefined>();
  /** The advance chosen from its page ("Pagar anticipo", UC-PAY-008 A7): picked once the supplier's advances are read. */
  readonly anticipo = input<string | undefined>();

  private readonly api = inject(PayApi);
  private readonly suppliersApi = inject(SupApi);
  private readonly treasury = inject(TreApi);
  private readonly coa = inject(CoaApi);
  private readonly session = inject(SessionStore);
  private readonly router = inject(Router);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  protected readonly origin = inject(OriginNav);
  /** UX-2: back to the page this one was opened from, else the list (read once: the page may rewrite its own query). */
  protected readonly backTo = this.origin.back({
    url: '/compras/pagos',
    label: this.translate.instant('purchasing.payments.title') as string
  });
  private readonly destroy = inject(DestroyRef);

  protected readonly today = todayInGuatemala();
  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly invoices = signal<Invoices>({ state: 'idle' });
  /** UC-PAY-008 A7 (slice 14c-1): the supplier's advances a payment may pay, for who reads them (`advance.read`). */
  protected readonly advances = signal<readonly AdvanceResponse[]>([]);
  protected readonly chosenAdvances = signal<ReadonlySet<string>>(new Set());
  protected readonly canAdvances = this.session.can('advance.read');
  /** The adjustment panel needs the chart of accounts to name an account (`account.read`). */
  protected readonly canAdjust = this.session.can('account.read');
  protected readonly saving = signal(false);
  protected readonly failure = signal<Failure | null>(null);
  private readonly key = new IdempotencyKey();
  /** The body the key was last sent with: another body is another intention, with a new key. */
  private sentBody: string | null = null;
  /** Each sent line's row on the page, for the API's `lines[n]` and `params.line`. */
  private sentRows: number[] = [];

  protected readonly supplierId = new FormControl<string | null>(null, Validators.required);
  protected readonly bankAccountId = new FormControl<string | null>(null, Validators.required);
  protected readonly method = new FormControl<string | null>(null, Validators.required);
  protected readonly reference = new FormControl('', {
    nonNullable: true,
    validators: [referenceGiven(() => this.method.value), Validators.maxLength(REFERENCE_LENGTH), referenceText(() => this.method.value)]
  });
  protected readonly paymentDate = new FormControl(this.today, { nonNullable: true, validators: Validators.required });
  protected readonly beneficiary = new FormControl({ value: '', disabled: true }, { nonNullable: true });
  protected readonly notes = new FormControl('', { nonNullable: true, validators: Validators.maxLength(PAYMENT_NOTES_LENGTH) });
  protected readonly lines = new FormArray<Line>([]);
  /** BR-PAY-043 (slice 14b-5): the adjustment lines the preparer adds; at most 30. */
  protected readonly adjustments = new FormArray<AdjustmentRow>([]);
  /** BR-PAY-052 (slice 14d-2): the regularisation and credit notes the preparer picked to spend, from `bba-payment-notes`. */
  protected readonly noteDrafts = signal<NoteDraft[]>([]);
  protected readonly accountOptions = signal<ComboOption[]>([]);
  protected readonly accountsFailed = signal(false);
  protected readonly maxAdjustments = MAX_PAYMENT_ADJUSTMENTS;
  protected readonly adjustmentDescriptionMin = ADJUSTMENT_DESCRIPTION_MIN;
  protected readonly adjustmentDescriptionMax = ADJUSTMENT_DESCRIPTION_MAX;
  protected readonly sideOptions: SelectOption[] = [
    { value: 'DEBITO', label: this.t('paymentForm.side.DEBITO') },
    { value: 'CREDITO', label: this.t('paymentForm.side.CREDITO') }
  ];
  protected readonly form = new FormGroup({
    supplierId: this.supplierId,
    bankAccountId: this.bankAccountId,
    method: this.method,
    reference: this.reference,
    paymentDate: this.paymentDate,
    notes: this.notes,
    lines: this.lines,
    adjustments: this.adjustments
  });

  protected readonly referenceLength = REFERENCE_LENGTH;
  protected readonly chequeLength = CHEQUE_LENGTH;
  protected readonly notesLength = PAYMENT_NOTES_LENGTH;
  protected readonly reasonLength = PAYMENT_REASON_LENGTH;
  protected readonly formatMoney = formatMoney;

  private readonly formChanges = toSignal(this.form.valueChanges.pipe(startWith(null)));
  private readonly supplierChanges = toSignal(this.supplierId.valueChanges.pipe(startWith(null)));

  protected readonly choices = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.choices : null;
  });

  protected readonly supplier = computed(() => {
    this.supplierChanges();
    const id = this.supplierId.value;
    return this.choices()?.suppliers.find((item) => item.id === id) ?? null;
  });

  /** UC-PAY-008 step 1: the supplier's NIT, bank, account number and payment method. */
  protected readonly supplierInfo = computed(() => {
    const supplier = this.supplier();
    if (!supplier) return null;
    return this.t('paymentForm.supplierInfo', {
      nit: supplier.nit,
      bank: supplier.bankName ?? this.t('paymentForm.noBank'),
      account: supplier.bankAccountNumber ?? '—',
      method: this.label(`method.${supplier.paymentMethod}`, supplier.paymentMethod)
    });
  });

  /** BR-PAY-015: the four methods, the electronic ones disabled while the supplier's bank details are not verified. */
  protected readonly methodOptions = computed<SelectOption[]>(() => {
    const verified = this.supplier()?.bankVerified ?? false;
    return PAYMENT_METHODS.map((method) => ({
      value: method,
      label: this.label(`method.${method}`, method),
      disabled: !methodAllowed(method, verified)
    }));
  });

  protected readonly cheque = computed(() => {
    this.formChanges();
    return this.method.value === 'CHEQUE';
  });
  /** UC-PAY-008 A6: an ACH or electronic payment's reference may wait for the bank. */
  protected readonly referenceLater = computed(() => {
    this.formChanges();
    return !referenceRequired(this.method.value);
  });

  /** The total, the earliest date the chosen invoices allow, and how many invoices are paid. */
  protected readonly summary = computed(() => {
    this.formChanges();
    const rows = this.lines.controls.map((row) => row.getRawValue());
    const chosen = rows.filter((row) => row.amount !== null && row.amount > 0);
    const drafts = rows.map((row) => ({
      invoiceId: row.invoice.id,
      amount: row.amount,
      isrAmount: isrSubject(row.invoice) ? row.isrAmount : null
    }));
    const total = draftPaymentTotal(drafts);
    const isr = draftIsrTotal(drafts);
    const advances = this.chosenAdvanceLines();
    const notes = noteTotals(this.noteDrafts());
    const advanceDates = this.advances()
      .filter((advance) => this.chosenAdvances().has(advance.id))
      .map((advance) => advance.advanceDate);
    return {
      total,
      isr,
      advances: advances.reduce((sum, advance) => sum + advance.amount, 0),
      adjustments: adjustmentsNet(this.adjustmentDrafts()),
      // UC-PAY-008 as revised (BR-PAY-052): an `ABONO` note paid adds to what the bank pays, an offset takes from it.
      net: bankAmountOf(total, isr, advances, this.adjustmentDrafts()) + notes.regularisations - notes.offsets,
      regularisations: notes.regularisations,
      offsets: notes.offsets,
      count: chosen.length + advances.length + notes.count - notes.offsetCount,
      invoices: chosen.length,
      minDate: minimumPaymentDate([...chosen.map((row) => row.invoice.invoiceDate), ...advanceDates])
    };
  });

  /** The chosen advances as the body's `ANTICIPO` lines, each paid whole, in the list's order. */
  private chosenAdvanceLines(): { advanceId: string; amount: number }[] {
    const chosen = this.chosenAdvances();
    return this.advances()
      .filter((advance) => chosen.has(advance.id))
      .map((advance) => ({ advanceId: advance.id, amount: advance.amount }));
  }

  protected toggleAdvance(id: string, on: boolean): void {
    const next = new Set(this.chosenAdvances());
    if (on) next.add(id);
    else next.delete(id);
    this.chosenAdvances.set(next);
  }

  /** Nothing to pay: no open invoice and no advance waiting for its payment. */
  protected readonly nothingToPay = computed(() => {
    this.formChanges();
    return this.lines.length === 0 && this.advances().length === 0;
  });

  /** The adjustment rows as drafts (BR-PAY-043). */
  private adjustmentDrafts(): DraftAdjustment[] {
    return this.adjustments.controls.map((row) => {
      const value = row.getRawValue();
      return { accountId: value.accountId, side: value.side as 'DEBITO' | 'CREDITO', description: value.description, amount: value.amount };
    });
  }

  protected addAdjustment(): void {
    if (this.adjustments.length >= MAX_PAYMENT_ADJUSTMENTS) return;
    this.adjustments.push(
      new FormGroup({
        accountId: new FormControl<string | null>(null, Validators.required),
        side: new FormControl<string | null>('DEBITO', Validators.required),
        description: new FormControl('', {
          nonNullable: true,
          validators: [
            Validators.required,
            Validators.minLength(ADJUSTMENT_DESCRIPTION_MIN),
            Validators.maxLength(ADJUSTMENT_DESCRIPTION_MAX)
          ]
        }),
        amount: new FormControl<number | null>(null, [Validators.required, Validators.min(1), Validators.max(MAX_PAYMENT_TOTAL)])
      })
    );
    if (this.accountOptions().length === 0) void this.loadAccounts();
  }

  protected removeAdjustment(index: number): void {
    this.adjustments.removeAt(index);
  }

  /** Posting accounts that are active, for who may read the chart; the API refuses the ones an adjustment cannot use (E17). */
  protected async loadAccounts(): Promise<void> {
    this.accountsFailed.set(false);
    try {
      const items: AccountResponse[] = [];
      for (let page = 1; ; page++) {
        const answer = await firstValueFrom(this.coa.listAccounts({ query: { page, size: PAGE_SIZE } }));
        items.push(...answer.items);
        if (!answer.page.hasNext) break;
      }
      this.accountOptions.set(
        items
          .filter((account) => account.role === 'POSTING' && account.status === 'ACTIVE')
          .map((account) => ({ value: account.id, code: account.code, label: account.name }))
      );
    } catch {
      this.accountsFailed.set(true);
    }
  }

  /** BR-PAY-042: why the payee's bank and the paying account's do not fit the method (the API decides, UC-PAY-008 E18). */
  protected readonly destinationFault = computed(() => {
    this.formChanges();
    const bank = this.choices()?.banks.find((account) => account.id === this.bankAccountId.value);
    return destinationBankFault(this.method.value, bank?.bankCode, this.supplier()?.bankCode);
  });

  /** UC-PAY-008: the ISR columns and totals show once an open invoice is a subject of withholding. */
  protected readonly hasIsr = computed(() => {
    this.formChanges();
    return this.lines.controls.some((row) => isrSubject(row.controls.invoice.value));
  });

  ngOnInit(): void {
    this.supplierId.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe(() => this.supplierChanged());
    this.method.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe(() => this.reference.updateValueAndValidity());
    this.paymentDate.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe(() => void this.refreshSuggestions());
    void this.start();
  }

  /** Loads the active suppliers and bank accounts; a page opened for a supplier then picks it. */
  protected async start(): Promise<void> {
    this.load.set({ state: 'loading' });
    try {
      const [suppliers, banks, bankRole] = await Promise.all([
        loadSuppliers(this.suppliersApi, 'ACTIVO'),
        this.payingBanks(),
        this.bankRoleAccount()
      ]);
      this.load.set({
        state: 'ready',
        choices: {
          suppliers,
          supplierOptions: supplierOptions(suppliers),
          banks,
          bankOptions: banks.map((bank) => ({ value: bank.id, label: `${bank.name} · ${bank.bankName} ${bank.accountNumber}` })),
          bankRoleAccountId: bankRole
        }
      });
      const supplier = this.proveedor();
      if (supplier && suppliers.some((item) => item.id === supplier)) this.supplierId.setValue(supplier);
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  /** Every active bank account in GTQ (BR-PAY-006); none without `bank.read`, and the page then says there is none. */
  private async payingBanks(): Promise<BankAccountResponse[]> {
    if (!this.session.can('bank.read')) return [];
    const items: BankAccountResponse[] = [];
    for (let page = 1; ; page++) {
      const answer = await firstValueFrom(this.treasury.listBankAccounts({ query: { page, size: PAGE_SIZE, active: true } }));
      items.push(...answer.items);
      if (!answer.page.hasNext) return payingAccounts(items);
    }
  }

  /** The `BANK` system role's account, for who may read the system accounts (`account.read`); a failure only loses the default. */
  private async bankRoleAccount(): Promise<string | null> {
    if (!this.session.can('account.read')) return null;
    try {
      const roles = await firstValueFrom(this.coa.listSystemAccounts());
      return roles.items.find((item) => item.role === 'BANK')?.account?.id ?? null;
    } catch {
      return null;
    }
  }

  /**
   * A new supplier clears the lines and loads its open invoices (UC-PAY-008 A1), proposes its bank account and its method (a cheque
   * when its bank details do not allow its own), and shows its beneficiary.
   */
  private supplierChanged(): void {
    const supplier = this.supplier();
    this.lines.clear();
    this.advances.set([]);
    this.chosenAdvances.set(new Set());
    this.failure.set(null);
    this.invoices.set({ state: 'idle' });
    if (!supplier) {
      this.beneficiary.setValue('');
      return;
    }
    this.beneficiary.setValue(supplier.beneficiary?.trim() || supplier.legalName);
    this.method.setValue(defaultMethod(supplier));
    const choices = this.choices();
    const bank = defaultBankAccount(supplier, choices?.bankRoleAccountId ?? null, choices?.banks ?? []);
    if (bank) this.bankAccountId.setValue(bank);
    void this.loadInvoices();
  }

  /**
   * The supplier's open invoices (UC-PAY-001 with `open=true`), oldest due date first, every page. `keep` carries the amounts typed
   * before (E4: an invoice voided meanwhile is gone, the others keep theirs, each capped at what is available now).
   */
  protected async loadInvoices(keep: ReadonlyMap<string, number | null> = new Map()): Promise<void> {
    const supplier = this.supplierId.value;
    if (!supplier) return;
    this.invoices.set({ state: 'loading' });
    try {
      const items: SupplierInvoiceResponse[] = [];
      for (let page = 1; ; page++) {
        const answer = await firstValueFrom(
          this.api.listSupplierInvoices({
            query: { supplierId: supplier, open: true, sort: 'dueDate', page, size: PAGE_SIZE, ...this.isrDate() }
          })
        );
        items.push(...answer.items);
        if (!answer.page.hasNext) break;
      }
      const advances = await this.payableAdvancesOf(supplier);
      if (this.supplierId.value !== supplier) return;
      this.lines.clear();
      for (const invoice of items) this.lines.push(newLine(invoice, keep.get(invoice.id) ?? null));
      this.advances.set(advances);
      const asked = this.anticipo();
      const kept = [...this.chosenAdvances()].filter((id) => advances.some((advance) => advance.id === id));
      if (asked && advances.some((advance) => advance.id === asked) && !kept.includes(asked)) kept.push(asked);
      this.chosenAdvances.set(new Set(kept));
      this.invoices.set({ state: 'ready' });
    } catch (error) {
      if (this.supplierId.value === supplier) this.invoices.set({ state: 'error', error: toApiError(error) });
    }
  }

  /** UC-PAY-008 A7: the supplier's advances waiting for their payment (UC-PAY-027 `status=PENDIENTE_PAGO`), oldest first. */
  private async payableAdvancesOf(supplier: string): Promise<AdvanceResponse[]> {
    if (!this.canAdvances) return [];
    const answer = await firstValueFrom(
      this.api.listAdvances({
        query: { supplierId: supplier, status: ['PENDIENTE_PAGO'], kind: ['PROVEEDOR', 'IMPORTACION'], sort: 'advanceDate', size: 100 }
      })
    );
    return payableAdvances(answer.items);
  }

  /** The date the invoices' ISR suggestions are read at (BR-TAX-009): the payment's date, when it is a whole real date. */
  private isrDate(): { isrDate?: string } {
    const date = this.paymentDate.value;
    return /^\d{4}-\d{2}-\d{2}$/.test(date) && date <= this.today && date >= FIRST_PAYMENT_DATE ? { isrDate: date } : {};
  }

  private refreshing = 0;

  /**
   * A new payment date moves the suggestions (the rate and the base are read at the date): the open invoices are read again at it
   * and each row takes its invoice's new figures; an ISR amount that was the old suggestion follows the new one, a typed one stays.
   */
  private async refreshSuggestions(): Promise<void> {
    const supplier = this.supplierId.value;
    const date = this.isrDate().isrDate;
    if (!supplier || !date || !this.hasIsr()) return;
    const generation = ++this.refreshing;
    try {
      const items: SupplierInvoiceResponse[] = [];
      for (let page = 1; ; page++) {
        const answer = await firstValueFrom(
          this.api.listSupplierInvoices({
            query: { supplierId: supplier, open: true, sort: 'dueDate', page, size: PAGE_SIZE, isrDate: date }
          })
        );
        items.push(...answer.items);
        if (!answer.page.hasNext) break;
      }
      if (generation !== this.refreshing || this.supplierId.value !== supplier) return;
      for (const row of this.lines.controls) {
        const fresh = items.find((item) => item.id === row.controls.invoice.value.id);
        if (!fresh) continue;
        const before = isrSuggestionOf(row.controls.invoice.value);
        const followed = row.controls.isrAmount.value === before;
        row.controls.invoice.setValue(fresh);
        row.controls.isrAmount.setValidators([Validators.min(0), Validators.max(isrSuggestionOf(fresh))]);
        if (followed && row.controls.amount.value !== null) row.controls.isrAmount.setValue(isrSuggestionOf(fresh));
        row.controls.isrAmount.updateValueAndValidity({ emitEvent: false });
      }
    } catch {
      // A failed refresh leaves the figures on screen; the API checks the suggestion again when the payment is prepared.
    }
  }

  /** "Pagar saldo": the amount available on the invoice; on an invoice with ISR, the whole of it with the suggested ISR withheld. */
  protected payBalance(row: Line): void {
    const available = availableOf(row.controls.invoice.value);
    row.controls.amount.setValue(available > 0 ? available : null);
    row.controls.amount.markAsTouched();
    if (this.subject(row)) {
      row.controls.isrAmount.setValue(available > 0 ? isrSuggestionOf(row.controls.invoice.value) : null);
      row.controls.isrReason.setValue('');
    }
  }

  /** The locked line is emptied with "Quitar", as its amount cannot be typed. */
  protected clearLine(row: Line): void {
    row.controls.amount.setValue(null);
    row.controls.isrAmount.setValue(null);
    row.controls.isrReason.setValue('');
  }

  protected subject(row: Line): boolean {
    return isrSubject(row.controls.invoice.value);
  }

  protected suggestion(row: Line): number {
    return isrSuggestionOf(row.controls.invoice.value);
  }

  /** BR-PAY-026: the amount withheld is not the suggestion, so its reason is asked. */
  protected adjusted(row: Line): boolean {
    return isrAdjusted(row.controls.isrAmount.value, this.suggestion(row));
  }

  protected available(row: Line): number {
    return availableOf(row.controls.invoice.value);
  }

  protected date(iso: string): string {
    return formatDate(iso);
  }

  /** "Enviar a aprobación": checks the form, asks (the payment goes to a finance manager), then prepares it. */
  protected async save(): Promise<void> {
    if (this.saving()) return;
    this.failure.set(null);
    // An API field error stays on its control until that control changes; every control is checked again before sending.
    for (const control of [...Object.values(this.form.controls), ...this.lines.controls.flatMap((row) => Object.values(row.controls))]) {
      if (control !== this.lines) control.updateValueAndValidity({ emitEvent: false });
    }
    this.form.updateValueAndValidity({ emitEvent: false });
    this.form.markAllAsTouched();
    const summary = this.summary();
    if (this.form.invalid) {
      this.failure.set({ key: 'purchasing.form.invalid', params: {} });
      return;
    }
    if (summary.count === 0) {
      this.failure.set({ key: 'purchasing.paymentForm.noAmount', params: {} });
      return;
    }
    const notesProblem = notesFault(this.noteDrafts(), summary.invoices);
    if (notesProblem) {
      this.failure.set({ key: `purchasing.paymentForm.notes.${notesProblem}`, params: { max: MAX_PAYMENT_OFFSETS } });
      return;
    }
    if (summary.count > MAX_PAYMENT_LINES) {
      this.failure.set({ key: 'purchasing.paymentForm.tooManyLines', params: { max: MAX_PAYMENT_LINES } });
      return;
    }
    if (summary.total > MAX_PAYMENT_TOTAL) {
      this.failure.set({ key: 'purchasing.paymentForm.totalTooLarge', params: { max: formatMoney(MAX_PAYMENT_TOTAL) } });
      return;
    }
    if (this.paymentDate.value < summary.minDate) {
      this.paymentDate.setErrors(serverError('purchasing.paymentForm.dateBeforeInvoice', { date: formatDate(summary.minDate) }));
      this.failure.set({ key: 'purchasing.form.invalid', params: {} });
      return;
    }
    let missingReason = false;
    for (const row of this.lines.controls) {
      if (this.subject(row) && row.controls.amount.value !== null && this.adjusted(row) && row.controls.isrReason.value.trim() === '') {
        row.controls.isrReason.setErrors(serverError('purchasing.paymentForm.isrReasonRequired'));
        row.controls.isrReason.markAsTouched();
        missingReason = true;
      }
    }
    if (missingReason) {
      this.failure.set({ key: 'purchasing.form.invalid', params: {} });
      return;
    }
    const supplier = this.supplier()!;
    const bank = this.choices()?.banks.find((item) => item.id === this.bankAccountId.value);
    this.saving.set(true);
    const confirmed = await firstValueFrom(
      this.confirm.confirm({
        title: 'purchasing.paymentForm.confirm.title',
        message:
          summary.advances > 0
            ? 'purchasing.paymentForm.confirm.messageAdvance'
            : summary.isr > 0
              ? 'purchasing.paymentForm.confirm.messageIsr'
              : 'purchasing.paymentForm.confirm.message',
        warning: 'purchasing.paymentForm.confirm.warning',
        params: {
          supplier: supplier.legalName,
          isr: formatMoney(summary.isr),
          net: formatMoney(summary.net),
          total: formatMoney(summary.total),
          advances: formatMoney(summary.advances),
          count: summary.invoices,
          bank: bank?.name ?? '',
          method: this.label(`method.${this.method.value}`, this.method.value ?? ''),
          reference: this.reference.value.trim()
        },
        confirmLabel: 'purchasing.paymentForm.confirm.confirm',
        icon: 'send'
      })
    );
    if (!confirmed) {
      this.saving.set(false);
      return;
    }
    const { body, rows } = paymentBody(
      {
        supplierId: supplier.id,
        bankAccountId: this.bankAccountId.value!,
        method: this.method.value as PaymentMethod,
        reference: this.reference.value,
        paymentDate: this.paymentDate.value,
        notes: this.notes.value
      },
      this.lines.controls.map((row) => {
        const subject = this.subject(row);
        return {
          invoiceId: row.controls.invoice.value.id,
          amount: row.controls.amount.value,
          ...(subject ? { isrAmount: row.controls.isrAmount.value, isrReason: this.adjusted(row) ? row.controls.isrReason.value : '' } : {})
        };
      }),
      this.chosenAdvanceLines(),
      this.adjustmentDrafts(),
      notesBody(this.noteDrafts())
    );
    const text = JSON.stringify(body);
    if (this.sentBody !== null && this.sentBody !== text) this.key.renew();
    this.sentBody = text;
    this.sentRows = rows;
    try {
      const saved = await firstValueFrom(this.api.prepareSupplierPayment({ header: { 'Idempotency-Key': this.key.current() } }, body));
      this.key.renew();
      this.sentBody = null;
      this.toast.success('purchasing.paymentForm.done', { number: saved.number });
      void this.router.navigate(['/compras/pagos', saved.id], carryOrigin(this.backTo));
    } catch (error) {
      await this.refused(toApiError(error));
    } finally {
      this.saving.set(false);
    }
  }

  /** A refused preparation: field errors under their fields and invoices; the refusals with their figures and, where useful, a link. */
  private async refused(error: ApiError): Promise<void> {
    for (const item of error.fieldErrors) {
      const control = this.controlOf(item.field);
      if (control) {
        control.setErrors(serverError(fieldErrorKey(item.code), this.fieldParams(item.params)));
        control.markAsTouched();
      }
    }
    const params = { ...error.params } as Record<string, unknown>;
    const money = (name: string) => (typeof params[name] === 'number' ? formatMoney(params[name] as number) : params[name]);
    switch (error.code) {
      case 'PAY_AMOUNT_ABOVE_BALANCE': {
        const row = this.rowOf(Number(params['line']) - 1);
        const figures = { ...params, balance: money('balance'), pending: money('pending'), amount: money('amount') };
        if (row) {
          row.controls.amount.setErrors(serverError('purchasing.paymentForm.aboveAvailable', figures));
          row.controls.amount.markAsTouched();
        }
        this.failure.set({ key: errorKey(error.code), params: figures });
        return;
      }
      case 'PAY_INVOICE_STATUS_INVALID': {
        // UC-PAY-008 E4: an invoice was voided meanwhile; the open invoices are read again, the other amounts kept.
        this.failure.set({ key: 'purchasing.paymentForm.invoiceGone', params });
        const keep = new Map(this.lines.controls.map((row) => [row.controls.invoice.value.id, row.controls.amount.value]));
        await this.loadInvoices(keep);
        return;
      }
      case 'PAY_ISR_FULL_PAYMENT_REQUIRED': {
        const figures = { ...params, isr: money('isr'), total: money('total') };
        const row = this.rowOf(Number(params['line']) - 1);
        if (row) row.controls.amount.markAsTouched();
        this.failure.set({ key: errorKey(error.code), params: figures });
        return;
      }
      case 'PAY_ADVANCE_STATUS_INVALID':
      case 'PAY_ADVANCE_IN_USE':
      case 'PAY_ADVANCE_NOT_ALLOWED': {
        // UC-PAY-008 E15, E16: an advance was paid, cancelled or taken by another payment meanwhile; the advances are read again.
        this.failure.set({ key: errorKey(error.code), params });
        const keep = new Map(this.lines.controls.map((row) => [row.controls.invoice.value.id, row.controls.amount.value]));
        await this.loadInvoices(keep);
        return;
      }
      case 'PAY_OFFSET_ABOVE_OPEN': {
        // UC-PAY-008 E21: a note holds less than the payment names (another payment took part of it meanwhile).
        const number = (id: string) => this.noteDrafts().find((draft) => draft.source.id === id)?.source.number;
        this.failure.set({ key: errorKey(error.code), params: offsetAboveOpenParams(params, number, formatMoney) });
        return;
      }
      case 'PAY_SUPPLIER_NOT_ACTIVE':
        this.failure.set({
          key: 'purchasing.paymentForm.supplierNotActive',
          params: { ...params, status: this.label(`supplierStatus.${String(params['status'])}`, String(params['status'])) }
        });
        return;
      case 'PAY_BANK_NOT_VERIFIED':
        this.failure.set({
          key: errorKey(error.code),
          params: { ...params, method: this.label(`method.${String(params['method'])}`, String(params['method'])) }
        });
        return;
      case 'PAY_CHEQUE_DUPLICATE':
        this.reference.setErrors(serverError('purchasing.paymentForm.chequeUsed'));
        this.reference.markAsTouched();
        this.failure.set(
          params['payment']
            ? {
                key: errorKey(error.code),
                params,
                link: { route: ['/compras/pagos'], query: { q: String(params['payment']) }, label: 'purchasing.paymentForm.seeCheque' }
              }
            : { key: 'purchasing.paymentForm.chequeUsedNow', params: {} }
        );
        return;
      default:
        this.failure.set({ key: errorKey(error.code), params });
    }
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

  /** The control an API field error names (`reference`, `lines[1].amount`); a line's index is the sent line's, mapped to its row. */
  private controlOf(path: string): AbstractControl | null {
    const { line, field } = fieldPath(path);
    if (line === null) return path === 'lines' ? null : this.form.get(field);
    const row = this.rowOf(line);
    if (field === 'isrAmount') return row?.controls.isrAmount ?? null;
    if (field === 'isrReason') return row?.controls.isrReason ?? null;
    return row?.controls.amount ?? null;
  }

  /** The row of the page a sent line (0-based) came from, or null. */
  private rowOf(sent: number): Line | null {
    const index = this.sentRows[sent];
    return index === undefined || index >= this.lines.length ? null : this.lines.at(index);
  }

  /** A label of the area, or the raw code when it has none. */
  protected label(key: string, raw: string): string {
    const full = `purchasing.${key}`;
    const text = this.translate.instant(full) as string;
    return text === full ? raw : text;
  }

  private t(key: string, params?: Record<string, unknown>): string {
    return this.translate.instant(`purchasing.${key}`, params) as string;
  }
}
