import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, effect, inject, input, signal, untracked } from '@angular/core';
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
import { MatDialog } from '@angular/material/dialog';
import { Router, RouterLink } from '@angular/router';
import type {
  AccountLookupResponse,
  BankAccountResponse,
  CashSessionResponse,
  CustomerAdvanceResponse,
  CustomerResponse,
  ProductResponse,
  QuoteResponse,
  SaleResponse
} from '@bba/api';
import { CliApi } from '@bba/api/cli';
import { CoaApi } from '@bba/api/coa';
import { DimApi } from '@bba/api/dim';
import { InvApi } from '@bba/api/inv';
import { PosApi } from '@bba/api/pos';
import { SalApi } from '@bba/api/sal';
import { TreApi } from '@bba/api/tre';
import { type ApiError, IdempotencyKey, OriginNav, SessionStore, errorKey, fieldErrorKey, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  CardComponent,
  CheckboxComponent,
  type ComboOption,
  ComboboxComponent,
  ConfirmDialogService,
  DateInputComponent,
  ErrorStateComponent,
  InfoTipComponent,
  dialogSize,
  FieldComponent,
  MoneyInputComponent,
  PageHeaderComponent,
  type RadioOption,
  RadioGroupComponent,
  type SelectOption,
  SelectComponent,
  SpinnerComponent,
  ToastService,
  formatDate,
  formatMoney,
  formatQuantity,
  parseQuantity,
  quantityText,
  todayInGuatemala
} from '@bba/ui';
import {
  NO_DIMENSIONS,
  canLookUpAccounts,
  canLookUpDimensions,
  loadDimensionOptions,
  lookUpAccountsById,
  lookUpAccountsByRole
} from '@bba/widgets';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom, startWith } from 'rxjs';
import { FelSimulatedBannerComponent } from '../fel-simulated-banner';
import { type CoSignRequest, type CoSignResult, type CoSignStale, CoSignDialog } from '../cosign/cosign-dialog';
import {
  type BranchListPrice,
  type DimensionField,
  type DraftLine,
  type HeldProof,
  FINAL_CONSUMER_LIMIT,
  FIRST_SALE_DATE,
  MAX_ADVANCE_APPLICATIONS,
  MAX_LINE_QUANTITY,
  MAX_SALE_LINES,
  MAX_UNIT_PRICE,
  type PreviewAccount,
  type PreviewLine,
  SALE_DESCRIPTION_LENGTH,
  SALE_NOTES_LENGTH,
  type SaleCondition,
  segmentDiscount,
  segmentDiscountOf,
  type SegmentRates,
  PAYMENT_REFERENCE_MAX,
  advanceBaseOf,
  advanceSaleBody,
  applicableAdvances,
  availableCredit,
  mixedParts,
  proposedAdvance,
  dimensionField,
  discountProofKey,
  exemptionExpired,
  fieldPath,
  idFilterOf,
  itemRequiredDimensions,
  lineProofKey,
  listPriceOf,
  previewEntry,
  proposedDimensions,
  paymentReferenceValid,
  requiredDimensions,
  saleBody,
  saleTotals,
  usableProof,
  vatRateOn
} from '../sale-rules';
import { changeOf } from '../cash-rules';
import { convertedPrice, quoteOpen } from '../quote-rules';
import { myOpenSessions } from '../cash/cash-choices';
import { loadBankAccounts, loadCustomers, loadProducts } from './sale-choices';

/** "Recibido en" for a cash sale received in the cash account (BR-SAL-014). */
const CASH = 'CASH';
/** 7d (UC-SAL-003 A11): "Recibido en" for a card sale, to the card receivable (BR-POS-003). */
const CARD = 'CARD';
/** Slice 15b stage 3 (BR-POS-012): part in "Caja", part by card. */
const MIXED = 'MIXED';
/** Slice 14f stage 4 (UC-SAL-003 A18): the kind of a customer's advance with its own invoice. */
const ADVANCE = 'ANTICIPO';
/** The forms a cash session counts (BR-POS-004): "Caja", "Tarjeta" and, since slice 15b stage 3, "Mixto". */
const inSession = (value: string | null): boolean => value === CASH || value === CARD || value === MIXED;

interface Choices {
  readonly customers: readonly CustomerResponse[];
  readonly customerOptions: ComboOption[];
  readonly products: ReadonlyMap<string, ProductResponse>;
  readonly productOptions: ComboOption[];
  readonly branchOptions: ComboOption[];
  readonly costCenterOptions: ComboOption[];
  readonly businessLineOptions: ComboOption[];
  readonly projectOptions: ComboOption[];
  readonly bankAccounts: readonly BankAccountResponse[];
  /** 7d: the user's own open cash sessions (BR-POS-004): "Caja" and "Tarjeta" need one at the sale's branch. */
  readonly sessions: readonly CashSessionResponse[];
  /** The roles' accounts by id (UC-COA-010, read at the start), for the preview's names and the dimensions each requires; empty without a lookup code. */
  readonly accounts: ReadonlyMap<string, AccountLookupResponse>;
  /** The account each system role names (BR-COA-007). */
  readonly roles: ReadonlyMap<string, PreviewAccount>;
}

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; choices: Choices };

/** A failure said above the submit button, with an optional link (the customer's page, the system accounts). */
interface Failure {
  readonly key: string;
  readonly params: Record<string, unknown>;
  readonly link?: { readonly route: string[]; readonly label: string };
}

/** The roles the sale's entries post by (BR-SAL-014, BR-SAL-015, BR-POS-012, UC-SAL-003 A18). */
const SALE_ROLES = ['CASH', 'CARD_RECEIVABLES', 'RECEIVABLES', 'SALES', 'VAT_DEBIT', 'COST_OF_SALES', 'INVENTORY', 'CUSTOMER_ADVANCES'];

const serverError = (key: string, params: Record<string, unknown> = {}): ValidationErrors => ({ server: { key, params } });
const isCredit = (condition: string | null): boolean => condition === 'CREDITO';

/** A quantity above zero and within the limit, typed with at most three decimals (UC-SAL-003 E2). */
function lineQuantity(control: AbstractControl<string>): ValidationErrors | null {
  const text = control.value ?? '';
  if (text.trim() === '') return null;
  const value = parseQuantity(text);
  return value === null || value < 1 || value > MAX_LINE_QUANTITY ? serverError('sales.form.quantityInvalid') : null;
}

function newLine() {
  return new FormGroup({
    productId: new FormControl<string | null>(null, Validators.required),
    description: new FormControl('', { nonNullable: true, validators: Validators.maxLength(SALE_DESCRIPTION_LENGTH) }),
    quantity: new FormControl('1', { nonNullable: true, validators: [Validators.required, lineQuantity] }),
    unitPrice: new FormControl<number | null>(null, [Validators.required, Validators.min(1), Validators.max(MAX_UNIT_PRICE)]),
    /**
     * The line's list price at the branch (slice 12d, BR-INV-024: the branch's price, else the tier of the quantity); while the price
     * equals it, a new quantity or branch proposes again, and a price other than it needs the supervisor (BR-SAL-023). Not sent.
     */
    proposed: new FormControl<number | null>(null)
  });
}

type Line = ReturnType<typeof newLine>;

/** E29 (BR-SAL-034): an application never above its advance's balance, said with that balance. */
function withinAdvance(balance: number) {
  return (control: AbstractControl<number | null>): ValidationErrors | null =>
    control.value !== null && control.value > balance
      ? serverError('sales.form.advanceAboveBalance', { available: formatMoney(balance) })
      : null;
}

/**
 * Slice 14f stage 4 (A19): one open advance of the customer in "Aplicar anticipo" and the amount it applies (IVA included); the amount
 * is enabled while the advance is picked, so a disabled amount is an advance left out.
 */
function newAdvanceRow(advance: CustomerAdvanceResponse, amount: number | null = null) {
  return new FormGroup({
    advance: new FormControl<CustomerAdvanceResponse>(advance, { nonNullable: true }),
    amount: new FormControl<number | null>({ value: amount, disabled: amount === null }, [
      Validators.required,
      Validators.min(1),
      withinAdvance(advance.balance)
    ])
  });
}

type AdvanceRow = ReturnType<typeof newAdvanceRow>;

/**
 * "Nueva factura" (UC-SAL-003, `/ventas/nueva`, `?cliente=<id>` from a customer's "Facturar"): the customer (the consumer final by
 * default) with its info line, the date, the branch (the customer's default), the condition (credit when the customer has it, else
 * cash; "Crédito" disabled without it), "Recibido en" for cash ("Caja", or an active bank account only for `bank.read`), the cost
 * centre, business line and project (the customer's defaults, else the sales account's), and the lines: product, description, quantity, unit price with IVA
 * (the tier price of the quantity, editable), amount, discount, base and IVA; the header discount, the notes, the totals and the
 * preview of the sale entry. "Emitir factura" asks first, then issues with one `Idempotency-Key` (kept after a failure, renewed after a
 * sale); the API's field errors go under their fields and lines, its refusals are said above the button with their figures. The
 * answer's FEL state chooses the notice: certified, pending (the worker retries) or rejected (the system voided it). Since slice 14f
 * stage 4: "Tipo de factura" "Anticipo" issues a customer's advance with its own invoice (A18: a description and an amount, IVA
 * included, cash only, no discount, never to the consumer final nor from a quote), and "Aplicar anticipo" lists the customer's open,
 * certified advances dated on or before the sale (UC-SAL-026) for a sale to apply, each up to its balance (A19), the totals then
 * showing the balance to invoice.
 */
@Component({
  selector: 'bba-sale-form-page',
  imports: [
    ReactiveFormsModule,
    RouterLink,
    PageHeaderComponent,
    ButtonComponent,
    CardComponent,
    CheckboxComponent,
    RadioGroupComponent,
    BannerComponent,
    FieldComponent,
    DateInputComponent,
    MoneyInputComponent,
    ComboboxComponent,
    SelectComponent,
    SpinnerComponent,
    ErrorStateComponent,
    FelSimulatedBannerComponent,
    InfoTipComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './sale-form-page.html',
  styleUrl: './sale-form-page.scss'
})
export class SaleFormPage implements OnInit {
  /** The customer chosen by a customer's "Facturar" (UC-CLI-002 A3). */
  readonly cliente = input<string | undefined>();
  /** 15a (UC-SAL-003 A13): the quote "Convertir a venta" converts. */
  readonly cotizacion = input<string | undefined>();

  private readonly api = inject(SalApi);
  private readonly customersApi = inject(CliApi);
  private readonly inventory = inject(InvApi);
  private readonly dimensions = inject(DimApi);
  private readonly coa = inject(CoaApi);
  private readonly treasury = inject(TreApi);
  private readonly pos = inject(PosApi);
  protected readonly session = inject(SessionStore);
  /** 7d (UC-SAL-003 E18): only who may hold a cash session receives in "Caja" or by card. */
  protected readonly canCash = this.session.can('cash.operate');
  private readonly router = inject(Router);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  protected readonly origin = inject(OriginNav);
  /** UX-2: back to the page that opened the form (the list, a customer, a quote), else to the invoices. Read once. */
  protected readonly backTarget = this.origin.back({ url: '/ventas', label: this.translate.instant('sales.list.title') as string });
  private readonly destroy = inject(DestroyRef);

  protected readonly today = todayInGuatemala();
  protected readonly firstDate = FIRST_SALE_DATE;
  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly saving = signal(false);
  protected readonly failure = signal<Failure | null>(null);
  /** Each product's detail (its tiers and its stock per branch), read once when a line first names it. */
  private readonly details = signal<ReadonlyMap<string, ProductResponse>>(new Map());
  /** UC-COA-010 A2: the accounts read by id after the start (the customer's, the bank account's, the items'), and the ids already asked. */
  private readonly namedAccounts = signal<ReadonlyMap<string, AccountLookupResponse>>(new Map());
  private readonly asked = new Set<string>();
  /** Slice 12d (UC-INV-023): each product's list price at a branch, by `branch|product`; null when the branch list has none. */
  private readonly branchPrices = signal<ReadonlyMap<string, BranchListPrice | null>>(new Map());
  /** BR-SAL-024: the company's discount rate of each segment (UC-INV-027); null until read (or without `product.read`). */
  private readonly rates = signal<SegmentRates | null>(null);
  /** BR-AUTH-011: the supervisor's proofs the page holds, per line and for the discount, reused while their values hold. */
  private readonly lineProofs = new Map<Line, HeldProof>();
  private discountProof: HeldProof | null = null;
  private readonly dialog = inject(MatDialog);
  private readonly key = new IdempotencyKey();
  /** 15a (A13): the quote the sale converts, sent as `quoteId`; its prospect, when it has no customer, is said above the form. */
  protected readonly quote = signal<QuoteResponse | null>(null);
  /** 15a (A13): the quoted price each converted line takes once its list price is read; the list price stays beside it. */
  private readonly quotedPrices = new Map<Line, number>();
  protected readonly canCreateCustomer = this.session.can('customer.create');
  /** UC-SAL-026: the customer's advances are read with `sale.read`; without it "Aplicar anticipo" is not offered. */
  private readonly canReadAdvances = this.session.can('sale.read');
  /** The advances' read in flight: an answer for an earlier customer or date is dropped. */
  private advanceRequest = 0;
  /** The rows sent as `advanceApplications`, in order, so a refusal's index names its row (E2, E29, E30). */
  private sentAdvanceRows: AdvanceRow[] = [];
  protected readonly maxAdvances = MAX_ADVANCE_APPLICATIONS;

  protected readonly customerId = new FormControl<string | null>(null, Validators.required);
  protected readonly saleDate = new FormControl(this.today, { nonNullable: true, validators: Validators.required });
  protected readonly branchId = new FormControl<string | null>(null, Validators.required);
  protected readonly costCenterId = new FormControl<string | null>(null);
  protected readonly businessLineId = new FormControl<string | null>(null);
  protected readonly projectId = new FormControl<string | null>(null);
  protected readonly condition = new FormControl<string | null>('CONTADO', Validators.required);
  protected readonly receivedIn = new FormControl<string | null>(this.canCash ? CASH : null, Validators.required);
  /** 7d (BR-POS-003): the cash the customer handed over, for "Caja" only; optional on this page. */
  protected readonly cashTendered = new FormControl<number | null>(null, [Validators.min(0), Validators.max(MAX_UNIT_PRICE)]);
  /** Slice 15b (BR-POS-011): the card voucher's authorisation or the transfer's reference; checked at the issue. */
  protected readonly paymentReference = new FormControl('', { nonNullable: true });
  /** Slice 15b stage 3 (BR-POS-012): a mixed payment's cash part; the card part is the rest of the total, never typed. */
  protected readonly mixedCash = new FormControl<number | null>(null);
  protected readonly referenceMax = PAYMENT_REFERENCE_MAX;
  protected readonly discount = new FormControl<number | null>(null, [Validators.min(0), Validators.max(MAX_UNIT_PRICE)]);
  protected readonly notes = new FormControl('', { nonNullable: true, validators: Validators.maxLength(SALE_NOTES_LENGTH) });
  protected readonly lines = new FormArray<Line>([]);
  /** Slice 14f stage 4 (A18): "Venta" or "Anticipo". */
  protected readonly kind = new FormControl<string | null>('VENTA', Validators.required);
  /** A18: the advance's one line, its description and its amount (IVA included); enabled in "Anticipo" only. */
  protected readonly advanceDescription = new FormControl(
    { value: '', disabled: true },
    { nonNullable: true, validators: [Validators.required, Validators.maxLength(SALE_DESCRIPTION_LENGTH)] }
  );
  protected readonly advanceAmount = new FormControl<number | null>({ value: null, disabled: true }, [
    Validators.required,
    Validators.min(1),
    Validators.max(MAX_UNIT_PRICE)
  ]);
  /** A19: the customer's open advances and what the sale applies of each. */
  protected readonly advanceRows = new FormArray<AdvanceRow>([]);
  protected readonly form = new FormGroup({
    kind: this.kind,
    advanceDescription: this.advanceDescription,
    advanceAmount: this.advanceAmount,
    advanceApplications: this.advanceRows,
    customerId: this.customerId,
    saleDate: this.saleDate,
    branchId: this.branchId,
    costCenterId: this.costCenterId,
    businessLineId: this.businessLineId,
    projectId: this.projectId,
    condition: this.condition,
    receivedIn: this.receivedIn,
    cashTendered: this.cashTendered,
    paymentReference: this.paymentReference,
    mixedCash: this.mixedCash,
    discount: this.discount,
    notes: this.notes,
    lines: this.lines
  });

  protected readonly maxLines = MAX_SALE_LINES;
  protected readonly notesLength = SALE_NOTES_LENGTH;
  protected readonly descriptionLength = SALE_DESCRIPTION_LENGTH;
  protected readonly formatMoney = formatMoney;
  protected readonly formatDate = formatDate;
  protected readonly limitText = formatMoney(FINAL_CONSUMER_LIMIT);

  private readonly formChanges = toSignal(this.form.valueChanges.pipe(startWith(null)));

  protected readonly choices = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.choices : null;
  });

  /** Slice 14f stage 4 (A18): the page issues a customer's advance. */
  protected readonly advanceMode = computed(() => {
    this.formChanges();
    return this.kind.value === ADVANCE;
  });

  /** "Venta" and "Anticipo"; an advance is not a quote's conversion (A18 step 3, `quoteId`). */
  protected readonly kindOptions = computed<RadioOption[]>(() => [
    { value: 'VENTA', label: this.t('kind.VENTA') },
    {
      value: ADVANCE,
      label: this.t('kind.ANTICIPO'),
      hint: this.quote() ? this.t('form.advanceNoQuote') : this.t('form.advanceHint'),
      disabled: this.quote() !== null
    }
  ]);

  /** A19: the advances the sale applies (picked, with an amount above 0), their sum and its estimated base. */
  private readonly appliedAdvances = computed(() => {
    this.formChanges();
    if (this.kind.value === ADVANCE) return null;
    const rate = vatRateOn(this.saleDate.value);
    const exempt = this.customer()?.vatExempt ?? false;
    let amount = 0;
    let base = 0;
    for (const row of this.advanceRows.controls) {
      const value = row.controls.amount.value;
      if (row.controls.amount.disabled || value === null || value <= 0) continue;
      amount += value;
      base += advanceBaseOf(value, exempt, rate);
    }
    return amount > 0 ? { amount, base } : null;
  });

  protected readonly customer = computed(() => {
    this.formChanges();
    const id = this.customerId.value;
    return this.choices()?.customers.find((item) => item.id === id) ?? null;
  });

  /** UC-SAL-003 step 1: the customer's NIT, credit terms with balance and available, and its exemption. */
  protected readonly customerInfo = computed(() => {
    const c = this.customer();
    if (!c) return null;
    const parts = [`NIT ${c.nit}`];
    if (c.creditEnabled) {
      const available = availableCredit(c);
      parts.push(
        this.t('form.creditInfo', { days: c.creditDays, limit: formatMoney(c.creditLimit) }),
        ...(c.receivablesBalance !== null && c.receivablesBalance !== undefined
          ? [this.t('form.balanceInfo', { balance: formatMoney(c.receivablesBalance), available: formatMoney(available ?? 0) })]
          : [])
      );
    } else {
      parts.push(this.t('condition.CONTADO'));
    }
    if (c.vatExempt) {
      parts.push(
        this.t('form.exemptInfo', {
          document: c.exemptionDocument ?? '—',
          until: c.exemptionValidUntil ? formatDate(c.exemptionValidUntil) : '—'
        })
      );
    }
    return parts.join(' · ');
  });

  protected readonly conditionOptions = computed<SelectOption[]>(() => {
    const credit = this.customer()?.creditEnabled ?? false;
    return [
      { value: 'CONTADO', label: this.t('condition.CONTADO') },
      { value: 'CREDITO', label: this.t('condition.CREDITO'), disabled: !credit }
    ];
  });

  /**
   * "Caja" and "Tarjeta" for who may hold a cash session (7d, E18), and the active bank accounts in GTQ for who may read them (E17).
   */
  protected readonly receivedOptions = computed<SelectOption[]>(() => [
    ...(this.canCash
      ? [
          { value: CASH, label: this.t('receivedIn.CASH') },
          { value: CARD, label: this.t('receivedIn.CARD') },
          { value: MIXED, label: this.t('receivedIn.MIXED') }
        ]
      : []),
    ...(this.choices()?.bankAccounts ?? []).map((account) => ({ value: account.id, label: `${account.name} · ${account.bankName}` }))
  ]);

  /** The hint under "Recibido en": what the user's permissions leave out. */
  protected readonly receivedHint = computed(() => {
    const banks = this.session.can('bank.read');
    if (this.canCash) return banks ? null : this.t('form.cashOnly');
    return banks ? this.t('form.bankOnly') : this.t('form.noCashForm');
  });

  /**
   * "Caja" or "Tarjeta" chosen on a cash sale, or a credit sale to an associate (SOCIO, T-PRICE stage 5): the sale is counted in a
   * cash session (BR-POS-004).
   */
  protected readonly counted = computed(() => {
    this.formChanges();
    if (this.condition.value === 'CREDITO') return this.customer()?.segment === 'SOCIO';
    return inSession(this.receivedIn.value);
  });

  /** 7d (E18): the user's open session at the chosen branch, or null; "Caja" and "Tarjeta" need it. */
  protected readonly branchSession = computed(() => {
    this.formChanges();
    const branch = this.branchId.value;
    return this.choices()?.sessions.find((item) => item.branch.id === branch) ?? null;
  });
  protected readonly sessionMissing = computed(() => {
    // Read with the form's changes: `counted` and `branchSession` may keep their values while the branch changes.
    this.formChanges();
    return this.counted() && !!this.branchId.value && !this.branchSession();
  });
  protected readonly branchCode = computed(() => {
    this.formChanges();
    return this.choices()?.branchOptions.find((option) => option.value === this.branchId.value)?.code ?? '';
  });

  /** Slice 15b stage 3 (BR-POS-012): a mixed payment's card part, the total less the cash typed, or null while it is not valid. */
  protected readonly mixedCard = computed(() => {
    this.formChanges();
    if (this.receivedIn.value !== MIXED) return null;
    return mixedParts(this.summary().totals.total, this.mixedCash.value)?.cardAmount ?? null;
  });

  /** BR-POS-003: the change for "Caja", never below 0. */
  protected readonly change = computed(() => {
    this.formChanges();
    return this.receivedIn.value === CASH ? changeOf(this.cashTendered.value, this.summary().totals.total) : null;
  });

  /** BR-SAL-024: the discount of the customer's segment on this sale (the server's own test, `segmentDiscountOf`, A12). */
  protected readonly segmentSaving = computed(() =>
    // A18: an advance takes no discount, the segment's none either.
    this.advanceMode() ? null : segmentDiscountOf(this.customer()?.segment, this.counted(), this.rates())
  );
  protected readonly segmentAtTill = computed(() => this.segmentSaving() !== null);
  protected savingRateText(): string {
    const saving = this.segmentSaving();
    return saving === null ? '—' : formatQuantity(saving.rateBp * 10);
  }

  protected readonly cash = computed(() => {
    this.formChanges();
    return this.condition.value !== 'CREDITO';
  });

  /** Slice 15b (BR-POS-011): a cash sale by card or on a bank account asks for its payment reference. */
  protected readonly referenceNeeded = computed(() => {
    this.formChanges();
    return this.condition.value !== 'CREDITO' && !!this.receivedIn.value && this.receivedIn.value !== CASH;
  });

  /** The figures, the accounts the postings use, the dimensions they require and the sale entry's preview. */
  protected readonly summary = computed(() => {
    this.formChanges();
    const choices = this.choices();
    const customer = this.customer();
    const rate = vatRateOn(this.saleDate.value);
    const exempt = customer?.vatExempt ?? false;
    const advanceMode = this.kind.value === ADVANCE;
    // A18: an advance's one line is its amount, quantity 1, counted as a service ("Money and quantities", 6).
    const draft: DraftLine[] = advanceMode
      ? [{ kind: 'SERVICIO', quantity: '1', unitPrice: this.advanceAmount.value }]
      : this.lines.controls.map((row) => ({
          kind: this.product(row.controls.productId.value)?.kind ?? null,
          quantity: row.controls.quantity.value,
          unitPrice: row.controls.unitPrice.value
        }));
    // BR-SAL-024: a sale that takes its segment's discount takes the one the server computes, never a typed one.
    const saving = this.segmentSaving();
    const typed = advanceMode || saving ? 0 : (this.discount.value ?? 0);
    const firstTotals = saleTotals(draft, typed, exempt, rate);
    const discount = saving ? segmentDiscount(firstTotals.subtotal, saving.rateBp) : typed;
    // A19: the advances applied make the total the balance to invoice (the page's base of each is an estimate, advanceBaseOf).
    const applied = this.appliedAdvances();
    const totals = saving || applied ? saleTotals(draft, discount, exempt, rate, applied) : firstTotals;
    const credit = this.condition.value === 'CREDITO';
    const role = (name: string) => choices?.roles.get(name) ?? null;
    const named = (ref: { id: string; code: string; name: string } | null | undefined): PreviewAccount | null =>
      ref ? { id: ref.id, code: ref.code, name: ref.name } : null;
    const bank = !credit ? (choices?.bankAccounts.find((account) => account.id === this.receivedIn.value) ?? null) : null;
    const card = !credit && this.receivedIn.value === CARD;
    const isMixed = !credit && this.receivedIn.value === MIXED;
    const debit = credit
      ? (named(customer?.receivablesAccount) ?? role('RECEIVABLES'))
      : bank
        ? named(bank.ledgerAccount)
        : card
          ? role('CARD_RECEIVABLES')
          : role('CASH');
    const vat = named(customer?.vatDebitAccount) ?? role('VAT_DEBIT');
    const goods = draft.some((line) => line.kind === 'PRODUCTO');
    const named_ = this.namedAccounts();
    const flags = (account: PreviewAccount | null) =>
      account ? (choices?.accounts.get(account.id) ?? named_.get(account.id) ?? null) : null;
    // Slice 12b (BR-SAL-014, BR-SAL-015): each line on its item's accounts as its detail answers them (`effective`, the role's
    // included); until the detail is read, the role's. T-PRICE stage 4 (D3 narrowed, BR-SAL-014 as revised): the item's own or its
    // node's sales account first, the customer's own only where the item's is the role's. A node's account for the branch (R-21 b)
    // is not in the detail: the preview shows the node's own there, and the posting answers the branch's.
    const details = this.details();
    const advances = role('CUSTOMER_ADVANCES');
    const lineItems = this.lines.controls.map((row) => {
      const id = row.controls.productId.value;
      const effective = id ? details.get(id)?.effective : undefined;
      const good = this.product(id)?.kind === 'PRODUCTO';
      const itemSales = effective?.salesAccount && effective.salesAccount.source !== 'ROLE' ? effective.salesAccount : null;
      return {
        name: this.product(id)?.name ?? null,
        sales: named(itemSales) ?? named(customer?.salesAccount) ?? named(effective?.salesAccount) ?? role('SALES'),
        cost: good ? (named(effective?.costAccount) ?? role('COST_OF_SALES')) : null,
        inventory: good ? (named(effective?.inventoryAccount) ?? role('INVENTORY')) : null,
        businessLine: !!effective?.businessLine
      };
    });
    // A18 step 4: an advance's base is credited to CUSTOMER_ADVANCES's account; no stock, no cost.
    const items = advanceMode
      ? [{ name: this.advanceDescription.value.trim() || null, sales: advances, cost: null, inventory: null, businessLine: false }]
      : lineItems;
    // Slice 15b stage 3 (BR-POS-012): a mixed sale's card part on CARD_RECEIVABLES's account, line 2 (its cash part is `debit`).
    const cardPart = isMixed ? role('CARD_RECEIVABLES') : null;
    const parts = isMixed ? mixedParts(totals.total, this.mixedCash.value) : null;
    const required = new Set([
      ...requiredDimensions([debit, cardPart, totals.vat > 0 ? vat : null, totals.advanceBase > 0 ? advances : null].map(flags)),
      ...itemRequiredDimensions(
        items.map((item) => ({ accounts: [item.sales, item.cost, item.inventory].map(flags), businessLine: item.businessLine }))
      )
    ]);
    const preview: PreviewLine[] = previewEntry(items, totals, {
      debit,
      vat,
      mixed: parts ? { parts, card: cardPart } : null,
      advances
    });
    return { rate, exempt, totals, preview, required, goods };
  });

  protected readonly finalConsumer = computed(() => this.customer()?.finalConsumer ?? false);
  /** Parity P5: the chosen customer's exemption ended before the sale's date; the issue would be refused (E8). */
  protected readonly exemptionEnded = computed(() => {
    this.formChanges();
    return exemptionExpired(this.customer(), this.saleDate.value);
  });
  protected readonly exemptionUntilText = computed(() => {
    const until = this.customer()?.exemptionValidUntil;
    return until ? formatDate(until) : '—';
  });
  protected readonly overLimit = computed(() => this.finalConsumer() && this.summary().totals.total >= FINAL_CONSUMER_LIMIT);
  /** A18 (BR-SAL-033): the consumer final cannot give an advance. */
  protected readonly advanceToFinalConsumer = computed(() => this.advanceMode() && this.finalConsumer());
  /** A19: the sale's total before the advances, the most they may take being 1 cent less (step 4). */
  protected readonly totalBeforeAdvances = computed(() => {
    const totals = this.summary().totals;
    return totals.total + totals.advanceApplied;
  });
  /** A19: how many advances the sale applies (at most 10). */
  protected readonly pickedAdvances = computed(() => {
    this.formChanges();
    return this.advanceRows.controls.filter((row) => row.controls.amount.enabled).length;
  });
  protected readonly discountTooHigh = computed(() => {
    this.formChanges();
    return !this.segmentAtTill() && (this.discount.value ?? 0) > this.summary().totals.subtotal;
  });

  /** The ids of the accounts the preview names beyond the roles': the customer's own, the chosen bank account's ledger account, the items'. */
  private readonly wantedAccountIds = computed(() => {
    this.formChanges();
    const customer = this.customer();
    const bank = this.condition.value !== 'CREDITO' ? this.choices()?.bankAccounts.find((item) => item.id === this.receivedIn.value) : null;
    const ids: ({ id: string } | null | undefined)[] = [
      customer?.salesAccount,
      customer?.receivablesAccount,
      customer?.vatDebitAccount,
      bank?.ledgerAccount
    ];
    for (const detail of this.details().values()) {
      ids.push(detail.effective?.salesAccount, detail.effective?.costAccount, detail.effective?.inventoryAccount);
    }
    return ids.flatMap((account) => (account ? [account.id] : []));
  });
  private readonly readNamedAccounts = effect(() => {
    const ids = this.wantedAccountIds();
    untracked(() => void this.ensureAccounts(ids));
  });

  ngOnInit(): void {
    this.customerId.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe(() => this.customerChanged());
    // Slice 14f stage 4: "Anticipo" holds the cash condition and leaves the lines, the discount and the advances' panel out.
    this.kind.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => this.kindChanged(value === ADVANCE));
    // E30: only advances dated on or before the sale apply, so another date reads them again.
    this.saleDate.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe(() => void this.loadAdvances());
    this.condition.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => {
      if (value === 'CREDITO') this.receivedIn.setValue(this.receivedOptions()[0]?.value ?? null, { emitEvent: false });
      this.receivedIn.setValidators(value === 'CREDITO' ? null : Validators.required);
      this.receivedIn.updateValueAndValidity({ emitEvent: false });
      this.paymentReference.updateValueAndValidity({ emitEvent: false });
      this.mixedCash.updateValueAndValidity({ emitEvent: false });
    });
    // Slice 12d (BR-INV-024): another branch has its own list prices.
    this.branchId.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe(() => void this.repriceAll());
    // 7d (BR-POS-004): "Caja" or "Tarjeta" propose the branch of the user's open session when the branch has none of its own.
    this.receivedIn.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => {
      if (value !== CASH) this.cashTendered.setValue(null, { emitEvent: false });
      if (value !== MIXED) this.mixedCash.setValue(null, { emitEvent: false });
      // A refusal set on a field the new form hides no longer holds the form back.
      this.paymentReference.updateValueAndValidity({ emitEvent: false });
      this.mixedCash.updateValueAndValidity({ emitEvent: false });
      if (inSession(value)) this.proposeSessionBranch();
    });
    void this.start();
  }

  /** Loads the choices; the customer of `?cliente=` when it is active, else the consumer final (UC-SAL-003 step 1). */
  protected async start(): Promise<void> {
    this.load.set({ state: 'loading' });
    try {
      const canAccounts = canLookUpAccounts((code) => this.session.can(code));
      const canBanks = this.session.can('bank.read');
      const canProducts = this.session.can('product.read');
      // UC-COA-010: one request for the roles the entry posts by; the accounts a customer, a bank account or an item names are asked by id.
      const [customers, products, dimensions, roleAccountList, banks, sessions, settings] = await Promise.all([
        loadCustomers(this.customersApi, 'ACTIVO'),
        this.session.can('product.read') ? loadProducts(this.inventory) : Promise.resolve([]),
        canLookUpDimensions((code) => this.session.can(code)) ? loadDimensionOptions(this.dimensions) : Promise.resolve(NO_DIMENSIONS),
        canAccounts ? lookUpAccountsByRole(this.coa, SALE_ROLES) : Promise.resolve([]),
        canBanks ? loadBankAccounts(this.treasury).catch(() => []) : Promise.resolve([]),
        this.canCash ? myOpenSessions(this.pos).catch(() => []) : Promise.resolve([]),
        canProducts ? firstValueFrom(this.inventory.getPriceSettings()).catch(() => null) : Promise.resolve(null)
      ]);
      this.rates.set(settings);
      const roleAccounts = new Map<string, PreviewAccount>();
      for (const account of roleAccountList) {
        for (const role of account.systemRoles) roleAccounts.set(role, { id: account.id, code: account.code, name: account.name });
      }
      this.load.set({
        state: 'ready',
        choices: {
          customers,
          customerOptions: customers.map((c) => ({ value: c.id, code: c.code, label: c.legalName })),
          products: new Map(products.map((product) => [product.id, product])),
          productOptions: products.map((product) => ({
            value: product.id,
            code: product.code,
            label: `${product.name} (${product.unit})`
          })),
          branchOptions: [...dimensions.branches],
          costCenterOptions: [...dimensions['cost-centers']],
          businessLineOptions: [...dimensions['business-lines']],
          projectOptions: [...dimensions.projects],
          bankAccounts: banks,
          sessions,
          accounts: new Map(roleAccountList.map((account) => [account.id, account])),
          roles: roleAccounts
        }
      });
      if (this.lines.length === 0) this.addLine();
      if (!this.receivedIn.value) this.receivedIn.setValue(this.receivedOptions()[0]?.value ?? null, { emitEvent: false });
      const asked = idFilterOf(this.cliente());
      const chosen = customers.find((c) => c.id === asked) ?? customers.find((c) => c.finalConsumer) ?? null;
      if (chosen) this.customerId.setValue(chosen.id);
      const quoteId = idFilterOf(this.cotizacion());
      if (quoteId) await this.applyQuote(quoteId);
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  /**
   * 15a (UC-SAL-003 A13): the quote's customer when it is active (a prospect's quote leaves the consumer final, the seller picks or
   * requests the customer), its branch, discount, notes and lines, each line at its quoted price while the sale's date is not after
   * the quote's validity, else at the day's list price at the branch (BR-INV-024). The seller may change anything; the sale is not
   * compared with the quote. A quoted price other than the line's list price, like a typed one, and the quote's discount, like a
   * typed one, ask the supervisor at "Emitir factura" (BR-SAL-023, the 15a list's decision 3).
   */
  private async applyQuote(id: string): Promise<void> {
    let quote: QuoteResponse;
    try {
      quote = await firstValueFrom(this.api.getQuote({ path: { id } }));
    } catch (error) {
      this.toast.error(errorKey(toApiError(error).code));
      return;
    }
    if (!quoteOpen(quote)) {
      this.toast.error('sales.form.quoteNotOpen', { number: quote.number });
      return;
    }
    const choices = this.choices();
    if (!choices) return;
    this.quote.set(quote);
    if (quote.customer && choices.customers.some((c) => c.id === quote.customer!.id)) this.customerId.setValue(quote.customer.id);
    if (choices.branchOptions.some((option) => option.value === quote.branch.id)) this.branchId.setValue(quote.branch.id);
    this.discount.setValue(quote.discount > 0 ? quote.discount : null);
    if (quote.notes) this.notes.setValue(quote.notes.slice(0, SALE_NOTES_LENGTH));
    this.lines.clear();
    for (const line of quote.lines ?? []) {
      const row = this.addLine();
      const price = convertedPrice(line.unitPrice, quote.validUntil, this.saleDate.value);
      if (price !== null) this.quotedPrices.set(row, price);
      row.patchValue({ description: line.description ?? '', quantity: quantityText(line.quantity) }, { emitEvent: false });
      row.controls.productId.setValue(line.product.id);
    }
    if (this.lines.length === 0) this.addLine();
  }

  /** "Crear cliente" from a prospect's quote: the customers' page opens the request with its name and NIT (A13). */
  protected readonly prospectCustomerLink = computed(() => {
    const prospect = this.quote()?.prospect;
    return prospect ? { nuevo: 'si', nombre: prospect.name, ...(prospect.nit ? { nit: prospect.nit } : {}) } : null;
  });

  /**
   * A new customer re-syncs what depends on it (UC-SAL-003 step 1, BR-SAL-016, BR-CLI-007): the condition (credit when it has it,
   * else cash), the branch it names by default, and the cost centre, business line and project: the customer's defaults, else the
   * sales account's (the user's decision 2026-11-25), each when the pickers offer it. The account's are read with `account.read`
   * only; without it, or with neither, the field is left for the user.
   */
  private customerChanged(): void {
    // Read by id: the form's own change (which the `customer` signal follows) is emitted after this control's.
    const choices = this.choices();
    const c = choices?.customers.find((item) => item.id === this.customerId.value) ?? null;
    void this.loadAdvances(false);
    if (!c || !choices) return;
    // A18: an advance is always cash.
    this.condition.setValue(c.creditEnabled && this.kind.value !== ADVANCE ? 'CREDITO' : 'CONTADO');
    const offer = (control: FormControl<string | null>, options: readonly ComboOption[], id: string | null | undefined) => {
      if (id && options.some((option) => option.value === id)) control.setValue(id);
    };
    // 7d: a sale received in "Caja" or by card goes to the branch of the user's open session (BR-SAL-016 as revised); otherwise the
    // customer's default branch.
    if (!this.proposeSessionBranch()) offer(this.branchId, choices.branchOptions, c.defaultBranch?.id);
    const salesAccount = c.salesAccount ?? choices.roles.get('SALES') ?? null;
    const options: Record<DimensionField, readonly ComboOption[]> = {
      costCenterId: choices.costCenterOptions,
      businessLineId: choices.businessLineOptions,
      projectId: choices.projectOptions
    };
    // The customer's own sales account is read by id (UC-COA-010 A2) before its defaults are proposed.
    const asked = c.id;
    void this.ensureAccounts(c.salesAccount ? [c.salesAccount.id] : []).then(() => {
      if (this.customerId.value !== asked) return;
      const account = salesAccount ? (choices.accounts.get(salesAccount.id) ?? this.namedAccounts().get(salesAccount.id) ?? null) : null;
      const proposed = proposedDimensions(c, account, (field, id) => options[field].some((option) => option.value === id));
      offer(this.costCenterId, choices.costCenterOptions, proposed.costCenterId);
      offer(this.businessLineId, choices.businessLineOptions, proposed.businessLineId);
      offer(this.projectId, choices.projectOptions, proposed.projectId);
    });
  }

  /**
   * UC-COA-010 A2: the accounts the preview takes from the customer, the bank account and the lines' items, which the roles' request
   * did not bring, read by id with their flags and defaults. A lookup that fails is said above the submit button, never read as
   * "no flags" (BR-AUTH-017); the server decides at the posting.
   */
  private async ensureAccounts(ids: readonly string[]): Promise<void> {
    const choices = this.choices();
    if (!choices || !canLookUpAccounts((code) => this.session.can(code))) return;
    const missing = [...new Set(ids)].filter((id) => !choices.accounts.has(id) && !this.asked.has(id));
    if (missing.length === 0) return;
    missing.forEach((id) => this.asked.add(id));
    try {
      const found = await lookUpAccountsById(this.coa, missing);
      this.namedAccounts.update(
        (known) => new Map([...known, ...found.map((account): [string, AccountLookupResponse] => [account.id, account])])
      );
    } catch (error) {
      missing.forEach((id) => this.asked.delete(id));
      const refused = toApiError(error);
      this.failure.set({ key: errorKey(refused.code), params: { ...refused.params } });
    }
  }

  /**
   * Slice 14f stage 4 (A18): "Anticipo" disables the product lines and the discount and holds "Contado"; "Venta" gives them back,
   * with the customer's condition, and reads the customer's advances for "Aplicar anticipo".
   */
  private kindChanged(advance: boolean): void {
    if (advance) {
      this.lines.disable({ emitEvent: false });
      this.discount.setValue(null, { emitEvent: false });
      this.discount.disable({ emitEvent: false });
      this.condition.setValue('CONTADO');
      this.condition.disable({ emitEvent: false });
      this.advanceDescription.enable({ emitEvent: false });
      this.advanceAmount.enable({ emitEvent: false });
      this.advanceRequest++;
      this.advanceRows.clear({ emitEvent: false });
    } else {
      this.lines.enable({ emitEvent: false });
      this.discount.enable({ emitEvent: false });
      this.condition.enable({ emitEvent: false });
      this.condition.setValue(this.customer()?.creditEnabled ? 'CREDITO' : 'CONTADO');
      this.advanceDescription.disable({ emitEvent: false });
      this.advanceAmount.disable({ emitEvent: false });
      void this.loadAdvances(false);
    }
    this.form.updateValueAndValidity();
  }

  /**
   * A19 (UC-SAL-026): the customer's open advances the sale may apply: certified, dated on or before the sale (E30). None for the
   * consumer final, an advance or without `sale.read`. With [keep] the amounts picked stay on the advances read again (E29 says the
   * balance now; an amount above it is marked).
   */
  private async loadAdvances(keep = true): Promise<void> {
    const request = ++this.advanceRequest;
    const kept = new Map<string, number | null>();
    if (keep) {
      for (const row of this.advanceRows.controls) {
        if (row.controls.amount.enabled) kept.set(row.controls.advance.value.id, row.controls.amount.value);
      }
    } else {
      // Another customer: the previous one's advances never stay picked while the new list loads.
      this.advanceRows.clear();
    }
    const customer = this.choices()?.customers.find((item) => item.id === this.customerId.value) ?? null;
    const date = this.saleDate.value;
    if (!customer || customer.finalConsumer || this.kind.value === ADVANCE || !this.canReadAdvances || !date) {
      this.advanceRows.clear();
      return;
    }
    try {
      const page = await firstValueFrom(
        this.api.listCustomerAdvances({ query: { customerId: customer.id, open: true, to: date, sort: 'saleDate', size: 50 } })
      );
      if (request !== this.advanceRequest) return;
      this.advanceRows.clear({ emitEvent: false });
      for (const advance of applicableAdvances(page.items, date)) {
        const row = newAdvanceRow(advance, kept.has(advance.id) ? (kept.get(advance.id) ?? null) : null);
        if (kept.has(advance.id)) row.controls.amount.markAsTouched();
        this.advanceRows.push(row, { emitEvent: false });
      }
      this.advanceRows.updateValueAndValidity();
    } catch {
      // Without the list the sale is issued without applying an advance; the server decides anyway (E29, E30).
      if (request === this.advanceRequest) this.advanceRows.clear();
    }
  }

  /** A19 step 1: picking an advance proposes the lesser of its balance and what the sale still owes; leaving it out clears it. */
  protected pickAdvance(row: AdvanceRow, picked: boolean): void {
    if (!picked) {
      row.controls.amount.setValue(null, { emitEvent: false });
      row.controls.amount.disable();
      return;
    }
    const others = this.advanceRows.controls
      .filter((other) => other !== row && other.controls.amount.enabled)
      .reduce((sum, other) => sum + Math.max(0, other.controls.amount.value ?? 0), 0);
    row.controls.amount.enable({ emitEvent: false });
    row.controls.amount.setValue(proposedAdvance(row.controls.advance.value.balance, this.totalBeforeAdvances(), others));
  }

  /**
   * 7d (UC-SAL-003 step 1): for "Caja" or "Tarjeta", the branch of the user's open session when the chosen branch has none (the
   * first, newest, when there are several). True when a session's branch is the sale's.
   */
  private proposeSessionBranch(): boolean {
    const choices = this.choices();
    if (!choices || this.condition.value === 'CREDITO' || !inSession(this.receivedIn.value)) return false;
    if (choices.sessions.some((item) => item.branch.id === this.branchId.value)) return true;
    const first = choices.sessions.find((item) => choices.branchOptions.some((option) => option.value === item.branch.id));
    if (!first) return false;
    this.branchId.setValue(first.branch.id);
    return true;
  }

  protected addLine(): Line {
    const row = newLine();
    row.controls.productId.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((id) => void this.productChanged(row, id));
    row.controls.quantity.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe(() => this.propose(row));
    if (this.lines.length < MAX_SALE_LINES) this.lines.push(row);
    return row;
  }

  protected removeLine(index: number): void {
    if (this.lines.length > 1) this.lines.removeAt(index);
  }

  /**
   * A product chosen: its detail is read once (tiers, stock per branch) and its list price at the branch (slice 12d), then the list
   * price replaces the line's price.
   */
  private async productChanged(row: Line, id: string | null): Promise<void> {
    if (!id) return;
    const before = row.controls.unitPrice.value;
    if (!this.details().has(id)) {
      try {
        const detail = await firstValueFrom(this.inventory.getProduct({ path: { id } }));
        this.details.update((map) => new Map(map).set(id, detail));
      } catch {
        // Without the detail the list's base price is proposed; the server takes the list price anyway (A9).
      }
    }
    await this.readBranchPrice(this.branchId.value, id);
    if (row.controls.productId.value !== id) return;
    // A price typed while the product's prices were read stays (it is off the list, so it still asks for the supervisor).
    this.propose(row, row.controls.unitPrice.value === before);
    const quoted = this.quotedPrices.get(row);
    if (quoted !== undefined) {
      // 15a (A13, BR-SAL-031): the quoted price over the list price just proposed, which the line keeps beside it, so a quoted price
      // off the list asks the supervisor at "Emitir factura" as a typed one does (BR-SAL-023, the 15a list's decision 3).
      this.quotedPrices.delete(row);
      row.patchValue({ unitPrice: quoted });
    }
  }

  /** Slice 12d (UC-INV-023): a product's list price at a branch, read once per branch and product; nothing without `product.read`. */
  private async readBranchPrice(branchId: string | null, productId: string): Promise<void> {
    const code = this.product(productId)?.code;
    const key = `${branchId}|${productId}`;
    if (!branchId || !code || this.branchPrices().has(key) || !this.session.can('product.read')) return;
    try {
      const list = await firstValueFrom(this.inventory.listSalePrices({ query: { branchId, q: code, size: 20 } }));
      const item = list.items.find((entry) => entry.product.id === productId);
      this.branchPrices.update((map) => new Map(map).set(key, item ? { source: item.source, listPrice: item.listPrice } : null));
    } catch {
      // The tiers stand in; the server answers with the list price if it differs (E21).
    }
  }

  /** Slice 12d: another branch, so every line's list price again; a price the user typed stays. */
  private async repriceAll(): Promise<void> {
    const branch = this.branchId.value;
    await Promise.all(
      this.lines.controls.map(async (row) => {
        const id = row.controls.productId.value;
        if (!id) return;
        await this.readBranchPrice(branch, id);
        this.propose(row);
      })
    );
  }

  /**
   * The list price of the line (BR-INV-024, the branch's, else the tier of the quantity). A new product always takes it ([force]); a
   * new quantity or branch changes the price only while the user has not typed one of their own; the list price is kept either way,
   * so a price off it asks for the supervisor (BR-SAL-023).
   */
  private propose(row: Line, force = false): void {
    const id = row.controls.productId.value;
    if (!id) return;
    const detail = this.details().get(id);
    const branch = this.branchPrices().get(`${this.branchId.value}|${id}`);
    const price = listPriceOf(branch, detail?.priceTiers, parseQuantity(row.controls.quantity.value), this.product(id)?.basePrice);
    if (price === null) return;
    const current = row.controls.unitPrice.value;
    if (force || current === null || current === row.controls.proposed.value) {
      row.patchValue({ unitPrice: price, proposed: price });
    } else {
      row.patchValue({ proposed: price });
    }
  }

  /** "Precio de lista Q 50.00: requiere autorización" under a price off the list (BR-SAL-023); null at the list price. */
  protected offList(row: Line): string | null {
    this.formChanges();
    const list = row.controls.proposed.value;
    const price = row.controls.unitPrice.value;
    return list !== null && price !== null && price !== list ? formatMoney(list) : null;
  }

  private product(id: string | null): ProductResponse | null {
    return id ? (this.choices()?.products.get(id) ?? null) : null;
  }

  /** "Existencia en 0101: 120 unidad", for a good at the chosen branch when the user may read the stock (a hint; the server decides). */
  protected stockHint(row: Line): string | null {
    this.formChanges();
    const id = row.controls.productId.value;
    const branch = this.branchId.value;
    const detail = id ? this.details().get(id) : undefined;
    if (!detail || detail.kind !== 'PRODUCTO' || !branch || !detail.stock) return null;
    const stock = detail.stock.find((item) => item.branch.id === branch);
    return this.t('form.stock', {
      branch: stock?.branch.code ?? this.choices()?.branchOptions.find((option) => option.value === branch)?.code ?? '',
      quantity: formatQuantity(stock?.quantity ?? 0),
      unit: detail.unit
    });
  }

  protected isService(row: Line): boolean {
    this.formChanges();
    return this.product(row.controls.productId.value)?.kind === 'SERVICIO';
  }

  protected figure(index: number, field: 'amount' | 'discount' | 'base' | 'vat'): string {
    const figure = this.summary().totals.lines[index];
    return figure ? formatMoney(figure[field]) : '—';
  }

  protected choiceList(
    name: 'customerOptions' | 'productOptions' | 'branchOptions' | 'costCenterOptions' | 'businessLineOptions' | 'projectOptions'
  ): ComboOption[] {
    return this.choices()?.[name] ?? [];
  }

  protected dimensionHint(field: DimensionField): string {
    return this.t(this.summary().required.has(field) ? 'form.dimensionRequiredHint' : 'form.optional');
  }

  protected rateText(): string {
    const rate = this.summary().rate;
    return rate === null ? '' : formatQuantity(rate * 10);
  }

  /** "Emitir factura": checks the form, asks (the sale posts at once and goes to the certifier), then issues it. */
  protected async save(): Promise<void> {
    if (this.saving()) return;
    this.failure.set(null);
    // An API field error stays on its control until that control changes; every control is checked again before sending.
    for (const control of [
      ...Object.values(this.form.controls),
      ...this.lines.controls.flatMap((row) => Object.values(row.controls)),
      ...this.advanceRows.controls.map((row) => row.controls.amount)
    ]) {
      if (control !== this.lines && control !== this.advanceRows) control.updateValueAndValidity({ emitEvent: false });
    }
    this.form.updateValueAndValidity({ emitEvent: false });
    this.form.markAllAsTouched();
    const summary = this.summary();
    for (const field of summary.required) {
      const control = this.form.controls[field];
      if (!control.value) control.setErrors(serverError('sales.form.dimensionRequired'));
    }
    const tendered = this.cashTendered.value;
    if (this.receivedIn.value === CASH && !isCredit(this.condition.value) && tendered !== null && tendered < summary.totals.total) {
      this.cashTendered.setErrors(serverError('sales.form.tenderedBelow', { total: formatMoney(summary.totals.total) }));
    }
    if (this.receivedIn.value === MIXED && !isCredit(this.condition.value) && !mixedParts(summary.totals.total, this.mixedCash.value)) {
      this.mixedCash.setErrors(serverError('sales.form.mixedInvalid'));
    }
    if (this.referenceNeeded() && !paymentReferenceValid(this.paymentReference.value)) {
      this.paymentReference.setErrors(
        serverError(this.paymentReference.value.trim() ? 'sales.form.referenceInvalid' : 'sales.form.referenceRequired')
      );
    }
    if (this.discountTooHigh()) {
      this.discount.setErrors(serverError('sales.form.discountAbove', { max: formatMoney(summary.totals.subtotal) }));
    }
    const advanceMode = this.kind.value === ADVANCE;
    if (this.advanceToFinalConsumer()) {
      // A18 (BR-SAL-033): an advance needs an identified customer.
      this.customerId.setErrors(serverError('sales.form.advanceFinalConsumer'));
    }
    // A19 step 4: the advances applied leave at least 1 cent to invoice.
    const requested = this.advanceRows.controls.reduce(
      (sum, row) => sum + (row.controls.amount.enabled ? Math.max(0, row.controls.amount.value ?? 0) : 0),
      0
    );
    if (!advanceMode && requested > 0 && requested > this.totalBeforeAdvances() - 1) {
      this.failure.set({ key: 'sales.form.advanceAboveTotal', params: { max: formatMoney(Math.max(0, this.totalBeforeAdvances() - 1)) } });
      return;
    }
    if (this.form.invalid || summary.rate === null || summary.totals.total <= 0) {
      this.failure.set({ key: summary.totals.total <= 0 && this.form.valid ? 'sales.form.zeroTotal' : 'sales.form.invalid', params: {} });
      return;
    }
    const customer = this.customer()!;
    const credit = this.condition.value === 'CREDITO';
    this.saving.set(true);
    // Slice 12d (BR-SAL-023): a price off the list and a manual discount, each with the supervisor's authorisation first; an advance
    // has neither (A18).
    const authorised = advanceMode || (await this.authorise(customer.id, summary.totals.subtotal));
    if (!authorised) {
      this.saving.set(false);
      return;
    }
    const confirmed = await firstValueFrom(
      this.confirm.confirm({
        title: 'sales.form.confirm.title',
        message: advanceMode
          ? 'sales.form.confirm.messageAdvance'
          : credit
            ? 'sales.form.confirm.messageCredit'
            : 'sales.form.confirm.messageCash',
        warning: 'sales.form.confirm.warning',
        params: { total: formatMoney(summary.totals.total), customer: customer.legalName, received: this.receivedText() },
        confirmLabel: 'sales.form.confirm.confirm',
        icon: 'task_alt'
      })
    );
    if (!confirmed) {
      this.saving.set(false);
      return;
    }
    const value = this.form.getRawValue();
    this.sentAdvanceRows = advanceMode
      ? []
      : this.advanceRows.controls.filter((row) => row.controls.amount.enabled && (row.controls.amount.value ?? 0) > 0);
    const header = {
      customerId: value.customerId!,
      saleDate: value.saleDate,
      branchId: value.branchId!,
      costCenterId: value.costCenterId,
      businessLineId: value.businessLineId,
      projectId: value.projectId,
      condition: (value.condition ?? 'CONTADO') as SaleCondition,
      bankAccountId: value.receivedIn && !inSession(value.receivedIn) ? value.receivedIn : null,
      mixed: value.receivedIn === MIXED ? mixedParts(summary.totals.total, value.mixedCash) : null,
      card: value.receivedIn === CARD,
      cashTendered: value.receivedIn === CASH ? value.cashTendered : null,
      paymentReference: value.receivedIn !== CASH ? value.paymentReference : null,
      discount: this.segmentAtTill() ? 0 : (value.discount ?? 0),
      discountCosignatureId: this.segmentAtTill() ? null : (this.discountProof?.id ?? null),
      notes: value.notes,
      quoteId: this.quote()?.id ?? null,
      advanceApplications: this.sentAdvanceRows.map((row) => ({
        advanceSaleId: row.controls.advance.value.id,
        amount: row.controls.amount.value!
      }))
    };
    const body = advanceMode
      ? advanceSaleBody(header, { description: value.advanceDescription, amount: value.advanceAmount! })
      : saleBody(
          header,
          value.lines.map((line, index) => ({
            productId: line.productId!,
            description: line.description,
            quantity: line.quantity,
            unitPrice: line.unitPrice ?? 0,
            priceCosignatureId: line.unitPrice !== line.proposed ? (this.lineProofs.get(this.lines.at(index))?.id ?? null) : null
          }))
        );
    try {
      const sale = await firstValueFrom(this.api.issueSale({ header: { 'Idempotency-Key': this.key.current() } }, body));
      this.key.renew();
      this.forgetProofs();
      this.announce(sale);
      await this.router.navigate(['/ventas', sale.id]);
    } catch (error) {
      this.refused(toApiError(error));
    } finally {
      this.saving.set(false);
    }
  }

  /**
   * BR-SAL-023: for each line priced off its list price and for a manual discount, the supervisor's proof (UC-AUTH-015), asked in
   * the dialog unless one the page holds is still good for the same values. False when the user cancels; a price the server says is
   * the list price now takes it and needs none.
   */
  private async authorise(customerId: string, subtotal: number): Promise<boolean> {
    const branchId = this.branchId.value!;
    const now = Date.now();
    for (const [index, row] of this.lines.controls.entries()) {
      const { productId, unitPrice, proposed } = row.getRawValue();
      const quantity = parseQuantity(row.controls.quantity.value);
      if (!productId || unitPrice === null || proposed === null || quantity === null || unitPrice === proposed) {
        this.lineProofs.delete(row);
        continue;
      }
      const key = lineProofKey(branchId, customerId, productId, quantity, proposed, unitPrice);
      if (usableProof(this.lineProofs.get(row), key, now)) continue;
      const product = this.product(productId);
      const answer = await this.cosign({
        purpose: 'PRICE_OVERRIDE',
        subject: { branchId, customerId, productId, quantity, unitPrice },
        summary: this.t('cosign.lineSummary', {
          no: index + 1,
          product: product ? `${product.code} ${product.name}` : '',
          price: formatMoney(unitPrice),
          list: formatMoney(proposed)
        })
      });
      if (!answer) return false;
      if ('stale' in answer) {
        // The price typed is the list price now (UC-AUTH-015 E2): nothing to authorise for it; another price asks again.
        if (answer.listPrice === null) return false;
        this.relist(row, answer.listPrice);
        if (row.controls.unitPrice.value !== row.controls.proposed.value) return this.authorise(customerId, subtotal);
        continue;
      }
      this.lineProofs.set(row, { id: answer.id, key, at: now, cosigner: answer.cosigner.name });
    }
    const discount = this.discount.value ?? 0;
    if (this.segmentAtTill() || discount <= 0) {
      this.discountProof = null;
      return true;
    }
    const key = discountProofKey(branchId, customerId, subtotal, discount);
    if (usableProof(this.discountProof, key, now)) return true;
    const answer = await this.cosign({
      purpose: 'SALE_DISCOUNT',
      subject: { branchId, customerId, subtotal, discount },
      summary: this.t('cosign.discountSummary', { discount: formatMoney(discount), subtotal: formatMoney(subtotal) })
    });
    if (!answer || 'stale' in answer) return false;
    this.discountProof = { id: answer.id, key, at: now, cosigner: answer.cosigner.name };
    return true;
  }

  /**
   * The server's list price for a line (E21, E23, or the dialog's stale answer): a price the user had not typed follows it, one they
   * typed keeps and asks the supervisor; the product's prices are read again so a new quantity proposes the server's.
   */
  private relist(row: Line, listPrice: number): void {
    const { unitPrice, proposed, productId } = row.getRawValue();
    row.patchValue(unitPrice === null || unitPrice === proposed ? { unitPrice: listPrice, proposed: listPrice } : { proposed: listPrice });
    this.lineProofs.delete(row);
    if (!productId) return;
    this.branchPrices.update((map) => {
      const next = new Map(map);
      next.delete(`${this.branchId.value}|${productId}`);
      return next;
    });
    this.details.update((map) => {
      const next = new Map(map);
      next.delete(productId);
      return next;
    });
    void this.reread(productId);
  }

  /** A product's detail and its branch price read again, without proposing (the line keeps the price [relist] gave it). */
  private async reread(productId: string): Promise<void> {
    try {
      const detail = await firstValueFrom(this.inventory.getProduct({ path: { id: productId } }));
      this.details.update((map) => new Map(map).set(productId, detail));
    } catch {
      // The server's answer stays the line's list price until the next read.
    }
    await this.readBranchPrice(this.branchId.value, productId);
  }

  private cosign(request: CoSignRequest): Promise<CoSignResult | CoSignStale | undefined> {
    return firstValueFrom(
      this.dialog
        .open<CoSignDialog, CoSignRequest, CoSignResult | CoSignStale>(CoSignDialog, { ...dialogSize('sm'), data: request })
        .afterClosed()
    );
  }

  private forgetProofs(): void {
    this.lineProofs.clear();
    this.discountProof = null;
  }

  /** UC-SAL-003 steps 15, A1 and A2: the notice follows the FEL state the answer carries. */
  private announce(sale: SaleResponse): void {
    switch (sale.felStatus) {
      case 'CERTIFICADO':
        this.toast.success('sales.form.done.CERTIFICADO', { number: sale.number });
        return;
      case 'RECHAZADO':
        this.toast.error('sales.form.done.RECHAZADO', { number: sale.number, code: sale.fel.rejectCode ?? '—' });
        return;
      default:
        this.toast.success('sales.form.done.PENDIENTE', { number: sale.number });
    }
  }

  private receivedText(): string {
    if (this.condition.value === 'CREDITO') return this.t('form.receivedCredit');
    return this.receivedOptions().find((option) => option.value === this.receivedIn.value)?.label ?? this.t('receivedIn.CASH');
  }

  /** A refused issue: field errors under their fields and lines; the refusals with their figures and, where useful, a link. */
  private refused(error: ApiError): void {
    // E22 (slice 12d): a proof the server does not know any more (another user's, or gone) is asked again.
    if (error.fieldErrors.some((item) => item.field.endsWith('osignatureId'))) this.forgetProofs();
    // A19 step 4: the advances applied leave no balance; `max` is the most they may take.
    const overTotal = error.fieldErrors.find((item) => item.field === 'advanceApplications' && typeof item.params?.['max'] === 'number');
    for (const item of error.fieldErrors) {
      if (item.field === 'kind') {
        // A18 (BR-SAL-033): the consumer final's advance.
        this.customerId.setErrors(serverError('sales.form.advanceFinalConsumer'));
        this.customerId.markAsTouched();
        continue;
      }
      const control = this.controlOf(item.field);
      if (!control) continue;
      const params = item.params as Record<string, unknown>;
      if (item.field === 'saleDate' && item.code === 'OUT_OF_RANGE') {
        const bound = typeof params['min'] === 'string' ? params['min'] : params['max'];
        control.setErrors(
          serverError(typeof params['min'] === 'string' ? 'sales.form.dateTooEarly' : 'sales.form.dateTooLate', {
            date: typeof bound === 'string' ? formatDate(bound) : ''
          })
        );
      } else {
        control.setErrors(serverError(fieldErrorKey(item.code), params));
      }
      control.markAsTouched();
    }
    const params = { ...error.params } as Record<string, unknown>;
    const money = (name: string) => (typeof params[name] === 'number' ? formatMoney(params[name] as number) : params[name]);
    const customerLink =
      this.session.can('customer.read') && this.customerId.value
        ? { route: ['/socios/clientes', this.customerId.value], label: 'sales.form.openCustomer' }
        : undefined;
    switch (error.code) {
      case 'SAL_ADVANCE_ABOVE_BALANCE': {
        // E29: the advance's balance now, on its row; the advances are read again with the amounts picked.
        const row = typeof params['line'] === 'number' ? this.sentAdvanceRows[(params['line'] as number) - 1] : undefined;
        if (row && typeof params['available'] === 'number') {
          row.controls.amount.setErrors(serverError('sales.form.advanceAboveBalance', { available: money('available') }));
          row.controls.amount.markAsTouched();
        }
        this.failure.set({ key: errorKey(error.code), params: { ...params, available: money('available') } });
        void this.loadAdvances();
        return;
      }
      case 'SAL_ADVANCE_NOT_APPLICABLE':
        // E30: voided, pending, of another customer or dated after the sale: the advances are read again.
        this.failure.set({ key: errorKey(error.code), params });
        void this.loadAdvances();
        return;
      case 'SAL_PRICE_COSIGNATURE_REQUIRED':
      case 'SAL_LIST_PRICE_CHANGED': {
        // E21, E23 (slice 12d): the line's list price as the server has it now; "Emitir factura" asks the supervisor again.
        const row = typeof params['lineNo'] === 'number' ? this.lines.at((params['lineNo'] as number) - 1) : null;
        if (row && typeof params['listPrice'] === 'number') this.relist(row, params['listPrice'] as number);
        this.failure.set({ key: errorKey(error.code), params: { ...params, listPrice: money('listPrice') } });
        return;
      }
      case 'SAL_COSIGNATURE_INVALID':
        // E22: a proof used, expired or for other values; the next "Emitir factura" asks again.
        this.forgetProofs();
        this.failure.set({ key: errorKey(error.code), params });
        return;
      case 'SAL_CREDIT_NOT_ALLOWED':
        // E6 (T-AR): the segment buys on cash only, or the customer has no credit.
        this.failure.set({ key: params['reason'] === 'SEGMENT' ? 'sales.form.creditSegment' : errorKey(error.code), params });
        return;
      case 'SAL_CREDIT_LIMIT_EXCEEDED':
        this.failure.set({
          key: errorKey(error.code),
          params: { limit: money('limit'), balance: money('balance'), total: money('total') }
        });
        return;
      case 'SAL_MIXED_SUM_MISMATCH':
        // E27 (slice 15b stage 3): the server's total differs from the page's (a list price moved): the parts are typed again.
        this.mixedCash.setErrors(serverError('sales.form.mixedInvalid'));
        this.failure.set({
          key: errorKey(error.code),
          params: { total: money('total'), cashAmount: money('cashAmount'), cardAmount: money('cardAmount') }
        });
        return;
      case 'SAL_FINAL_CONSUMER_LIMIT':
        // E9: the receiver must be identified: pick the customer above, or request it where customers are requested.
        this.failure.set({
          key: errorKey(error.code),
          params: { limit: money('limit'), total: money('total') },
          ...(this.session.can('customer.create') ? { link: { route: ['/socios/clientes'], label: 'sales.form.requestCustomer' } } : {})
        });
        return;
      case 'SAL_EXEMPTION_EXPIRED':
        this.failure.set({
          key: errorKey(error.code),
          params: { validUntil: typeof params['validUntil'] === 'string' ? formatDate(params['validUntil']) : '' },
          ...(customerLink ? { link: customerLink } : {})
        });
        return;
      case 'SAL_CUSTOMER_ACCOUNT_NOT_ALLOWED':
        this.failure.set({ key: errorKey(error.code), params, ...(customerLink ? { link: customerLink } : {}) });
        return;
      case 'SAL_CUSTOMER_NOT_ACTIVE':
        this.failure.set({ key: errorKey(error.code), params });
        return;
      case 'POS_SESSION_REQUIRED':
        // 7d (E18): no open cash session of the user at the branch; "Caja" opens one.
        this.failure.set({ key: errorKey(error.code), params, link: { route: ['/ventas/caja'], label: 'sales.form.openDesk' } });
        void this.reloadSessions();
        return;
      case 'SAL_SYSTEM_ACCOUNT_MISSING':
        this.failure.set({
          key: errorKey(error.code),
          params: { role: this.label(`role.${String(params['role'])}`, String(params['role'])) },
          ...(this.session.can('account.update')
            ? { link: { route: ['/contabilidad/cuentas-del-sistema'], label: 'sales.form.systemAccounts' } }
            : {})
        });
        return;
      case 'INV_INSUFFICIENT_STOCK': {
        const available = typeof params['available'] === 'number' ? formatQuantity(params['available'] as number) : '';
        for (const row of this.lines.controls) {
          if (this.product(row.controls.productId.value)?.code === params['product']) {
            row.controls.quantity.setErrors(serverError('sales.form.available', { available }));
            row.controls.quantity.markAsTouched();
          }
        }
        this.failure.set({ key: errorKey(error.code), params });
        return;
      }
      case 'JRN_LINE_DIMENSION_REQUIRED':
      case 'JRN_LINE_DIMENSION_INACTIVE': {
        const field = dimensionField(params['dimension']);
        if (field) {
          this.form.controls[field].setErrors(
            serverError(error.code === 'JRN_LINE_DIMENSION_REQUIRED' ? 'sales.form.dimensionRequired' : 'sales.form.dimensionInactive')
          );
          this.form.controls[field].markAsTouched();
        }
        this.failure.set({ key: errorKey(error.code), params });
        return;
      }
      default:
        this.failure.set(
          overTotal
            ? { key: 'sales.form.advanceAboveTotal', params: { max: formatMoney(overTotal.params['max'] as number) } }
            : { key: errorKey(error.code), params }
        );
    }
  }

  /** 7d: the user's open sessions again, after E18 said the branch has none (closed in another tab). */
  private async reloadSessions(): Promise<void> {
    const load = this.load();
    if (load.state !== 'ready' || !this.canCash) return;
    try {
      const sessions = await myOpenSessions(this.pos);
      this.load.set({ state: 'ready', choices: { ...load.choices, sessions } });
    } catch {
      // The notice stays; the next issue answers again.
    }
  }

  /** The control an API field error names (`saleDate`, `receivedIn.bankAccountId`, `lines[1].unitPrice`); a whole line's on its price. */
  private controlOf(path: string): AbstractControl | null {
    if (path === 'receivedIn.reference') return this.paymentReference;
    // Slice 14f stage 4: an application's errors on its row; an advance's one line on its own fields (A18, A19).
    const application = /^advanceApplications\[(\d+)\]/.exec(path);
    if (application) return this.sentAdvanceRows[Number(application[1])]?.controls.amount ?? null;
    if (path === 'advanceApplications') return null;
    if (this.kind.value === ADVANCE && path.startsWith('lines')) {
      return path.endsWith('.description') ? this.advanceDescription : path.startsWith('lines[') ? this.advanceAmount : null;
    }
    if (path === 'receivedIn.cashAmount' || path === 'receivedIn.cardAmount') return this.mixedCash;
    const { line, field } = fieldPath(path);
    if (line === null) return path === 'lines' ? null : this.form.get(field);
    const row = this.lines.at(line);
    if (!row) return null;
    return row.get(field === '' ? 'unitPrice' : field);
  }

  /** A label of the area, or the raw code when it has none. */
  private label(key: string, raw: string): string {
    const full = `sales.${key}`;
    const text = this.translate.instant(full) as string;
    return text === full ? raw : text;
  }

  protected t(key: string, params?: Record<string, unknown>): string {
    return this.translate.instant(`sales.${key}`, params) as string;
  }
}
