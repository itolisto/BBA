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
import { NavigationCancel, NavigationEnd, NavigationError, NavigationSkipped, Router, RouterLink } from '@angular/router';
import type { AccountResponse, AdvanceResponse, OpenOrderView, SupplierInvoiceRequest, SupplierResponse } from '@bba/api';
import { CoaApi } from '@bba/api/coa';
import { DimApi } from '@bba/api/dim';
import { InvApi } from '@bba/api/inv';
import { PurApi } from '@bba/api/pur';
import { SupApi } from '@bba/api/sup';
import { TreApi } from '@bba/api/tre';
import { PayApi } from '@bba/api/pay';
import { loadAllAccounts, loadBankLedgerIds } from './line-accounts';
import { BudgetHintComponent, budgetHints } from './budget-hint';
import type { HintInput } from './budget-hint-rules';
import { type ApiError, IdempotencyKey, SessionStore, errorKey, fieldErrorKey, sendToStore, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  CardComponent,
  type ComboOption,
  ComboboxComponent,
  ConfirmDialogService,
  DateInputComponent,
  ErrorStateComponent,
  FieldComponent,
  FileUploadComponent,
  MoneyInputComponent,
  type RadioOption,
  RadioGroupComponent,
  type SelectOption,
  SelectComponent,
  SpinnerComponent,
  SwitchComponent,
  formatDate,
  formatMoney,
  formatQuantity,
  parseQuantity,
  quantityText,
  todayInGuatemala
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { filter, firstValueFrom, startWith } from 'rxjs';
import { loadDimensionOptions } from '../dimension-options';
import {
  DTE_LENGTH,
  DTE_PATTERN,
  DTE_TYPES,
  SUPPORT_EXTENSIONS,
  SUPPORT_MAX,
  SUPPORT_TYPES,
  FIRST_INVOICE_DATE,
  INVOICE_DESCRIPTION_LENGTH,
  INVOICE_NOTES_LENGTH,
  type InvoiceDraftLine,
  type InvoiceDteType,
  type InvoiceLineKind,
  LINE_KINDS,
  MAX_INVOICE_LINES,
  MAX_LINE_QUANTITY,
  MAX_UNIT_PRICE,
  type PreviewLine,
  type RoleAccount,
  advanceApplied,
  advanceBar,
  authorizationValid,
  defaultDteType,
  noVatCredit,
  supportTypeAllowed,
  draftInvoiceTotals,
  fieldPath,
  invoiceBody,
  lineAccountOptions,
  orderLines,
  previewEntry,
  vatCreditAllowed,
  vatRateOn
} from './invoice-draft';
import {
  type Pack,
  branchOptions,
  linePack,
  loadBranches,
  loadProducts,
  loadSuppliers,
  packsOf,
  productOptions,
  supplierOptions,
  withSaved
} from './purchase-choices';

interface Choices {
  readonly suppliers: readonly SupplierResponse[];
  readonly supplierOptions: ComboOption[];
  readonly branchOptions: ComboOption[];
  readonly productOptions: ComboOption[];
  /** Each offered product's purchase presentation (BR-INV-016), which its line copies (BR-PUR-008). */
  readonly packs: ReadonlyMap<string, Pack>;
  readonly costCenterOptions: ComboOption[];
  readonly businessLineOptions: ComboOption[];
  readonly projectOptions: ComboOption[];
  readonly accountOptions: ComboOption[];
  /** Every account by id, for the preview's codes. */
  readonly accounts: ReadonlyMap<string, RoleAccount>;
  /** The account each system role names (UC-COA-006), for the preview. */
  readonly roles: ReadonlyMap<string, RoleAccount>;
}

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; choices: Choices };

/** A failure said above the submit button, with an optional link (a duplicate's invoice, the system accounts). */
export interface InvoiceFormFailure {
  readonly key: string;
  readonly params: Record<string, unknown>;
  readonly link?: { readonly route: string[]; readonly query: Record<string, string>; readonly label: string };
}

/**
 * What a received DTE fixes on the form (UC-INT-004): the supplier its NIT names, the DTE's series, number and authorisation, the
 * invoice date and whether the invoice may claim IVA credit (false for a small taxpayer's `FPEQ`, BR-TAX-016, and for a DTE whose
 * IVA SAT's file gives as 0, BR-INT-005), with the reason the hint says. With no order the
 * form starts with one `GASTO` line of the DTE's total on the supplier's debit account; with `order` it starts billing that order;
 * `suggestedOrders` come first in "Facturar una OC". Those fields are read-only; the lines, the branch, the dimensions, the order and
 * the notes stay editable.
 */
export interface InvoicePrefill {
  readonly supplierId: string;
  /** The row's DTE type (slice 11a-1, BR-INT-005): fixed on the form, checked against the row by the API. */
  readonly dteType: InvoiceDteType;
  readonly dteSeries: string;
  readonly dteNumber: string;
  readonly dteAuthorization: string | null;
  readonly invoiceDate: string;
  /** False forces "Crédito fiscal IVA" off whatever the supplier's regime; true follows the regime (BR-PAY-008). */
  readonly vatCredit: boolean;
  /**
   * Why `vatCredit` is false, for the hint under the switch: a small taxpayer's `FPEQ` (BR-TAX-016, the default) or SAT's file giving
   * the DTE's IVA as 0 (BR-INT-005, UC-INT-004 E4).
   */
  readonly vatCreditOff?: 'SMALL_TAXPAYER' | 'FILE_VAT_ZERO' | null;
  readonly order: string | null;
  readonly suggestedOrders: readonly string[];
  /** The direct line: its description and its total (cents), quantity 1. */
  readonly line: { readonly description: string; readonly total: number };
  /**
   * The lines of the DTE's XML in place of the direct line (UC-INT-004 revision 17-rest), when the row has them and no order is
   * picked; at most `MAX_INVOICE_LINES`.
   */
  readonly lines?: readonly InvoicePrefillLine[] | null;
  /**
   * Cents: the DTE's IDP (slice 17-rest stage 5, BR-TAX-030, provisional on a-66), fixed on the form and outside the lines: `line`'s
   * total and `lines`' amounts leave it out, and the invoice's total adds it.
   */
  readonly idp?: number | null;
}

/**
 * A line the host prefills (UC-INT-004 revision 17-rest): an inventory line of an item in its base unit, an empty inventory line for
 * the person to complete (with the supplier's line in `note`), or an expense line on the supplier's debit account.
 */
export interface InvoicePrefillLine {
  readonly kind: 'INVENTARIO' | 'GASTO';
  readonly productId?: string | null;
  readonly description?: string;
  /** Thousandths of the base unit (an inventory line) or of one (an expense line); null keeps the form's default. */
  readonly quantity: number | null;
  /** Cents per base unit, IVA included; null for the person to type. */
  readonly unitPrice: number | null;
  /** What the supplier's DTE says of the line, shown under it; never sent. */
  readonly note?: string | null;
}

/** BR-PAY-041: the support confirmed for the form's supplier (UC-PAY-036). */
export interface InvoiceSupportDraft {
  readonly id: string;
  readonly name: string;
  readonly size: number;
  readonly url: string | null;
}

/**
 * Records the invoice: the host sends the body with the given `Idempotency-Key` (kept on a refusal, renewed after a success) and
 * resolves once it has done what follows a success (a toast, a navigation). A refusal is thrown as the HTTP error.
 */
export type InvoiceSubmit = (body: SupplierInvoiceRequest, idempotencyKey: string) => Promise<void>;

/**
 * A host's own reading of a refusal before the form's: a failure to show, `'handled'` when the host dealt with it (a reload, a
 * navigation), or null to let the form explain it (UC-PAY-003's codes).
 */
export type InvoiceRefusal = (error: ApiError) => InvoiceFormFailure | 'handled' | null;

const serverError = (key: string, params: Record<string, unknown> = {}): ValidationErrors => ({ server: { key, params } });

/** A quantity above zero and within the limit, typed with at most three decimals (UC-PAY-003 E2). */
function lineQuantity(control: AbstractControl<string>): ValidationErrors | null {
  const text = control.value ?? '';
  if (text.trim() === '') return null;
  const value = parseQuantity(text);
  return value === null || value < 1 || value > MAX_LINE_QUANTITY ? serverError('widgets.invoiceForm.quantityInvalid') : null;
}

/** A DTE series or number: letters, digits and dashes (UC-PAY-003 E2). */
function dteText(control: AbstractControl<string>): ValidationErrors | null {
  const text = (control.value ?? '').trim();
  return text === '' || DTE_PATTERN.test(text) ? null : serverError('widgets.invoiceForm.dteInvalid');
}

function authorization(control: AbstractControl<string>): ValidationErrors | null {
  return authorizationValid(control.value ?? '') ? null : serverError('widgets.invoiceForm.authorizationInvalid');
}

/** The invoice date: on or after 2026-01-01, when the IVA rate on record starts (UC-PAY-003 E2). */
function invoiceDate(control: AbstractControl<string>): ValidationErrors | null {
  const value = control.value ?? '';
  return value !== '' && value < FIRST_INVOICE_DATE
    ? serverError('widgets.invoiceForm.dateTooEarly', { date: formatDate(FIRST_INVOICE_DATE) })
    : null;
}

function newLine(kind: InvoiceLineKind = 'INVENTARIO') {
  const inventory = kind === 'INVENTARIO';
  return new FormGroup({
    kind: new FormControl<string | null>(kind),
    orderLineNo: new FormControl<number | null>(null),
    /** The order line's pending quantity (thousandths), said under the line; not sent. */
    pending: new FormControl<number | null>(null),
    /** The supplier's DTE line a prefilled line comes from (UC-INT-004 revision 17-rest), said under the line; not sent. */
    note: new FormControl<string | null>(null),
    productId: new FormControl<string | null>(null, inventory ? Validators.required : null),
    description: new FormControl('', {
      nonNullable: true,
      validators: inventory ? [] : [Validators.required, Validators.maxLength(INVOICE_DESCRIPTION_LENGTH)]
    }),
    accountId: new FormControl<string | null>(null, inventory ? null : Validators.required),
    // A direct line starts at 1, as the prototype's `newLine20` (L6036); a line from an order takes its pending quantity.
    quantity: new FormControl('1', { nonNullable: true, validators: [Validators.required, lineQuantity] }),
    /** BR-PUR-008: an inventory line in single units instead of its product's presentation. */
    inBaseUnit: new FormControl(false, { nonNullable: true }),
    unitPrice: new FormControl<number | null>(null, [Validators.required, Validators.min(1), Validators.max(MAX_UNIT_PRICE)])
  });
}

type Line = ReturnType<typeof newLine>;

/**
 * The invoice form of UC-PAY-003, shared by purchasing's "Registrar factura" (`/compras/facturas/nueva`) and integrations'
 * "Registrar DTE como factura" (UC-INT-004), which may not import each other's area: the supplier with its info line, the DTE's
 * type (since slice 11a-1: preselected from the supplier's IVA regime, `PEQUENO` a small taxpayer's invoice, else "Factura"; a small
 * taxpayer's turns "Crédito fiscal IVA" off and disables it, BR-PAY-008), series, number and authorisation, the invoice date, the branch, the cost centre (the supplier's suggested one), the business line
 * and the project, "Crédito fiscal IVA" (on for a `GENERAL_12` supplier, off and disabled otherwise), "Facturar una OC" (the
 * supplier's open orders, UC-PUR-010) and the lines: kind, product or description and account, quantity, unit price with IVA,
 * amount, base and IVA at the rate of the invoice date; the totals and the entry's preview. "Contabilizar" asks first, then hands the
 * body to the host's `submit` with one `Idempotency-Key` per invoice; the API's field errors go under their fields and lines, its
 * refusals are said above the button with their figures. With `expected`, the DTE's total, the form shows its total against it and
 * keeps "Contabilizar" disabled until they agree (UC-INT-004 E4).
 */
@Component({
  selector: 'bba-invoice-form',
  imports: [
    ReactiveFormsModule,
    RouterLink,
    BannerComponent,
    ButtonComponent,
    CardComponent,
    FieldComponent,
    RadioGroupComponent,
    DateInputComponent,
    MoneyInputComponent,
    ComboboxComponent,
    SelectComponent,
    SwitchComponent,
    SpinnerComponent,
    ErrorStateComponent,
    FileUploadComponent,
    BudgetHintComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './invoice-form.html',
  styleUrl: './invoice-form.scss'
})
export class InvoiceFormComponent implements OnInit {
  /** The supplier and the order to bill, from an order's "Registrar factura" (UC-PAY-003 A1). */
  readonly supplier0 = input<string | undefined>(undefined, { alias: 'supplier' });
  readonly order0 = input<string | undefined>(undefined, { alias: 'order' });
  /** A received DTE's fixed fields (UC-INT-004). */
  readonly prefill = input<InvoicePrefill | null>(null);
  /** The total the lines must reach (cents), or null. */
  readonly expected = input<number | null>(null);
  readonly submit = input.required<InvoiceSubmit>();
  readonly refusal = input<InvoiceRefusal | null>(null);
  /**
   * Slice 14b stage 2 (UC-PAY-003 A6, N-13 a): the type fixed to `NOFEL`, a non-FEL document with its support. "Registrar factura y
   * pagar" types only that: a FEL is picked from SAT's received DTEs, never typed.
   */
  readonly nonFel = input(false);
  /**
   * Slice 14b stage 2 (UC-PAY-003 A6): a direct invoice of goods or services only; an order's invoice and an asset line are recorded
   * in Compras (the 14-rest list, N-13 a, c-54 a), so "Facturar una OC" and the kind "Activo fijo" are not offered.
   */
  readonly direct = input(false);

  private readonly purchasing = inject(PurApi);
  private readonly suppliersApi = inject(SupApi);
  private readonly inventory = inject(InvApi);
  private readonly dimensions = inject(DimApi);
  private readonly coa = inject(CoaApi);
  private readonly treasury = inject(TreApi);
  private readonly payments = inject(PayApi);
  protected readonly session = inject(SessionStore);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly router = inject(Router);
  private readonly translate = inject(TranslateService);
  private readonly destroy = inject(DestroyRef);

  protected readonly today = todayInGuatemala();
  protected readonly firstDate = FIRST_INVOICE_DATE;
  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly openOrders = signal<readonly OpenOrderView[]>([]);
  protected readonly ordersLoading = signal(false);
  protected readonly saving = signal(false);
  protected readonly failure = signal<InvoiceFormFailure | null>(null);
  /** BR-PAY-041: a NOFEL document's support once confirmed (UC-PAY-035, UC-PAY-036), and its send in progress. */
  protected readonly support = signal<InvoiceSupportDraft | null>(null);
  protected readonly supportBusy = signal(false);
  protected readonly supportFailure = signal<string | null>(null);
  protected readonly supportAccept = SUPPORT_TYPES.join(',');
  protected readonly supportExtensions = SUPPORT_EXTENSIONS;
  protected readonly supportMax = SUPPORT_MAX;
  private readonly key = new IdempotencyKey();
  /** True while a received DTE's fields are being disabled (UC-INT-004): their events change nothing. */
  private locking = false;
  /** The DTE type the credit was last synced for (slice 11a-1). */
  private lastDteType: string | null = 'FACT';

  protected readonly supplierId = new FormControl<string | null>(null, Validators.required);
  protected readonly dteType = new FormControl<string | null>('FACT', Validators.required);
  protected readonly dteSeries = new FormControl('', {
    nonNullable: true,
    validators: [Validators.required, Validators.maxLength(DTE_LENGTH), dteText]
  });
  protected readonly dteNumber = new FormControl('', {
    nonNullable: true,
    validators: [Validators.required, Validators.maxLength(DTE_LENGTH), dteText]
  });
  protected readonly dteAuthorization = new FormControl('', { nonNullable: true, validators: authorization });
  protected readonly invoiceDate = new FormControl(this.today, { nonNullable: true, validators: [Validators.required, invoiceDate] });
  protected readonly branchId = new FormControl<string | null>(null, Validators.required);
  protected readonly costCenterId = new FormControl<string | null>(null);
  protected readonly businessLineId = new FormControl<string | null>(null);
  protected readonly projectId = new FormControl<string | null>(null);
  protected readonly purchaseOrderId = new FormControl<string | null>(null);
  protected readonly vatCredit = new FormControl(false, { nonNullable: true });
  protected readonly notes = new FormControl('', { nonNullable: true, validators: Validators.maxLength(INVOICE_NOTES_LENGTH) });
  /** BR-TAX-030 (slice 17-rest stage 5, provisional): a fuel purchase's IDP, outside the lines and the IVA base; optional. */
  protected readonly idp = new FormControl<number | null>(null, [Validators.min(0), Validators.max(MAX_UNIT_PRICE)]);
  protected readonly lines = new FormArray<Line>([]);
  protected readonly form = new FormGroup({
    supplierId: this.supplierId,
    dteType: this.dteType,
    dteSeries: this.dteSeries,
    dteNumber: this.dteNumber,
    dteAuthorization: this.dteAuthorization,
    invoiceDate: this.invoiceDate,
    branchId: this.branchId,
    costCenterId: this.costCenterId,
    businessLineId: this.businessLineId,
    projectId: this.projectId,
    purchaseOrderId: this.purchaseOrderId,
    vatCredit: this.vatCredit,
    notes: this.notes,
    idp: this.idp,
    lines: this.lines
  });

  protected readonly kindOptions = computed<SelectOption[]>(() =>
    LINE_KINDS.filter((kind) => !this.direct() || kind !== 'ACTIVO_FIJO').map((kind) => ({ value: kind, label: this.t(`kind.${kind}`) }))
  );
  protected readonly dteTypeOptions: SelectOption[] = DTE_TYPES.map((type) => ({ value: type, label: this.t(`dteType.${type}`) }));
  protected readonly maxLines = MAX_INVOICE_LINES;
  protected readonly dteLength = DTE_LENGTH;
  protected readonly notesLength = INVOICE_NOTES_LENGTH;
  protected readonly descriptionLength = INVOICE_DESCRIPTION_LENGTH;
  protected readonly formatMoney = formatMoney;

  private readonly formChanges = toSignal(this.form.valueChanges.pipe(startWith(null)));
  private readonly supplierChanges = toSignal(this.supplierId.valueChanges.pipe(startWith(null)));
  /** Slice 12b: the inventory account of each product an inventory line names, as read ([loadInventoryAccount]). */
  private readonly inventoryAccounts = signal<ReadonlyMap<string, RoleAccount | null>>(new Map());

  /**
   * Slice 14c-1 stage d (BR-PAY-032, N-13 a): the supplier's open advances (`PROVEEDOR`, `PAGADO`, a balance above 0), read for who
   * holds `advance.read`; and the numbers a refusal named (UC-PAY-003 E24), for who does not. While either is there the panel asks
   * "Aplicar anticipo" or "Independiente del anticipo", nothing chosen beforehand.
   */
  protected readonly openAdvances = signal<readonly AdvanceResponse[]>([]);
  protected readonly namedAdvances = signal<readonly string[]>([]);
  protected readonly advanceChoice = new FormControl<string | null>(null);
  private readonly advanceChanges = toSignal(this.advanceChoice.valueChanges.pipe(startWith(null)));
  private advanceGeneration = 0;
  protected readonly advancePanel = computed(() => this.openAdvances().length > 0 || this.namedAdvances().length > 0);
  protected readonly advanceNumbers = computed(() => {
    const numbers = this.openAdvances().map((advance) => advance.number);
    return (numbers.length > 0 ? numbers : this.namedAdvances()).join(', ');
  });
  /** Each open advance (disabled with its reason when the invoice cannot apply it as it stands, E25), then "Independiente". */
  protected readonly advanceOptions = computed<RadioOption[]>(() => {
    this.formChanges();
    const invoice = { branchId: this.branchId.value, orderId: this.purchaseOrderId.value, invoiceDate: this.invoiceDate.value };
    return [
      ...this.openAdvances().map((advance) => {
        const bar = advanceBar(
          { branchId: advance.branch.id, orderId: advance.purchaseOrder?.id ?? null, advanceDate: advance.advanceDate },
          invoice
        );
        return {
          value: advance.id,
          label: this.t('advance.apply', { number: advance.number, balance: formatMoney(advance.balance) }),
          hint: bar
            ? this.t(`advance.bar.${bar}`, {
                branch: advance.branch.name,
                order: advance.purchaseOrder?.number ?? '',
                date: formatDate(advance.advanceDate)
              })
            : advance.purpose,
          disabled: bar !== null
        };
      }),
      { value: INDEPENDENT, label: this.t('advance.independent'), hint: this.t('advance.independentHint') }
    ];
  });
  /** The advance chosen and still applicable, or null. */
  protected readonly chosenAdvance = computed(() => {
    this.advanceChanges();
    const id = this.advanceChoice.value;
    const option = this.advanceOptions().find((item) => item.value === id);
    return option && !option.disabled ? (this.openAdvances().find((advance) => advance.id === id) ?? null) : null;
  });

  protected readonly choices = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.choices : null;
  });

  protected readonly supplier = computed(() => {
    this.supplierChanges();
    const id = this.supplierId.value;
    return this.choices()?.suppliers.find((item) => item.id === id) ?? null;
  });

  /** UC-PAY-003 step 1: the supplier's NIT, credit days, limit and IVA regime. */
  protected readonly supplierInfo = computed(() => {
    const supplier = this.supplier();
    if (!supplier) return null;
    return this.t('supplierInfo', {
      nit: supplier.nit,
      days: supplier.creditDays,
      limit: supplier.creditLimit > 0 ? `Q ${formatMoney(supplier.creditLimit)}` : this.t('noLimit'),
      regime: this.t(`vatRegime.${supplier.vatRegime}`)
    });
  });

  protected readonly billing = computed(() => {
    this.formChanges();
    return this.purchaseOrderId.value !== null;
  });

  /** The supplier's open orders; a received DTE's suggested ones first (UC-INT-004 A1). */
  protected readonly orderChoices = computed<ComboOption[]>(() => {
    const suggested = this.prefill()?.suggestedOrders ?? [];
    const rank = (id: string) => (suggested.includes(id) ? 0 : 1);
    return [...this.openOrders()]
      .sort((a, b) => rank(a.id) - rank(b.id))
      .map((order) => ({
        value: order.id,
        code: order.number,
        label: this.t(suggested.includes(order.id) ? 'orderSuggested' : 'orderOption', {
          date: formatDate(order.orderDate),
          branch: order.branch.name,
          pending: formatMoney(order.pendingAmount)
        })
      }));
  });

  /** The rate of the invoice date (BR-TAX-001), the lines' figures and the totals, and the entry's preview. */
  protected readonly summary = computed(() => {
    this.formChanges();
    const rate = vatRateOn(this.invoiceDate.value);
    const draft = this.draftLines();
    const lineTotals = draftInvoiceTotals(draft, this.vatCredit.value, rate);
    // The invoice's total is the lines' and the IDP (BR-TAX-030): the lines' total is shown under the lines, the invoice's below.
    const idp = this.idp.value ?? 0;
    const totals = { ...lineTotals, linesTotal: lineTotals.total, idp, total: lineTotals.total + idp };
    const choices = this.choices();
    const supplier = this.supplier();
    const ref = (id: string | null | undefined) => (id ? (choices?.accounts.get(id) ?? null) : null);
    const preview: PreviewLine[] = previewEntry(
      draft.map((line) => ({
        kind: line.kind,
        description: line.kind === 'INVENTARIO' ? this.productName(line.productId) : line.description.trim() || null,
        account:
          line.kind === 'INVENTARIO'
            ? ((line.productId ? this.inventoryAccounts().get(line.productId) : null) ?? null)
            : ref(line.accountId)
      })),
      totals.lines,
      {
        inventory: choices?.roles.get('INVENTORY') ?? null,
        vat: ref(supplier?.vatCreditAccount?.id) ?? choices?.roles.get('VAT_CREDIT') ?? null,
        payables: ref(supplier?.payablesAccount?.id) ?? choices?.roles.get('SUPPLIERS') ?? null,
        idp: choices?.roles.get('FUEL_IDP') ?? null
      },
      idp,
      this.chosenAdvanceDraft()
    );
    return { rate, ...totals, preview };
  });

  /**
   * BR-REP-034 (UC-PAY-003 A7): each line's cell and base for the budget hint, the invoice date's month, the invoice's cost centre
   * and business line; a line's cell is resolved by the API (UC-PUR-033), never here.
   */
  private readonly hintInput = computed<HintInput | null>(() => {
    this.formChanges();
    const figures = this.summary().lines;
    return {
      date: this.invoiceDate.value,
      costCenterId: this.costCenterId.value,
      businessLineId: this.businessLineId.value,
      lines: this.draftLines().map((line, index) => ({
        amount: figures[index]?.base ?? null,
        draft: { kind: line.kind, id: line.kind === 'INVENTARIO' ? line.productId : line.accountId }
      }))
    };
  });
  protected readonly hints = budgetHints(() => this.hintInput());

  /**
   * The hint under "Crédito fiscal IVA": the rate it splits at; why it is off when the supplier's regime gives none (BR-PAY-008); and,
   * for a received DTE, why it is off whatever the regime: a small taxpayer's invoice (BR-TAX-016) or a DTE whose IVA SAT gives as 0
   * (BR-INT-005). Without a prefill (purchasing's own form) only the first two apply.
   */
  protected readonly vatHintKey = computed(() => {
    this.formChanges();
    const allowed = vatCreditAllowed(this.supplier());
    const prefill = this.prefill();
    if (prefill && allowed && !prefill.vatCredit) {
      return prefill.vatCreditOff === 'FILE_VAT_ZERO' ? 'widgets.invoiceForm.vatFileZero' : 'widgets.invoiceForm.vatSmallTaxpayer';
    }
    if (this.supplierId.value && !allowed) return 'widgets.invoiceForm.vatNotAllowed';
    // Slice 11a-1: a small taxpayer's DTE gives no credit whatever the regime (BR-PAY-008, BR-TAX-006).
    if (this.dteType.value === 'FPEQ') return 'widgets.invoiceForm.vatSmallTaxpayer';
    // Slice 14b stage 2: nor does a non-FEL document (BR-PAY-041).
    if (this.dteType.value === 'NOFEL') return 'widgets.invoiceForm.vatNonFel';
    return 'widgets.invoiceForm.vatHint';
  });

  /** What the chosen advance pays of this invoice (BR-PAY-032), shown read only: the API takes no amount. */
  protected readonly advanceAppliedNow = computed(() => {
    const advance = this.chosenAdvance();
    return advance ? advanceApplied(this.summary().total, advance.balance) : 0;
  });

  /** UC-INT-004 E4: the lines' total less the DTE's, or null without a DTE. */
  protected readonly difference = computed(() => {
    const expected = this.expected();
    return expected === null ? null : this.summary().total - expected;
  });

  ngOnInit(): void {
    // The IVA credit follows the supplier's regime (BR-PAY-008): off and disabled until one is chosen.
    this.vatCredit.disable({ emitEvent: false });
    this.supplierId.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe(() => this.supplierChanged());
    // Slice 14c-1: the advances follow the supplier even while a received DTE's fields are locked (UC-INT-004).
    this.supplierId.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((id) => {
      this.advanceChoice.setValue(null);
      this.namedAdvances.set([]);
      void this.loadAdvances(id);
    });
    // Only a change to or from a small taxpayer's DTE re-syncs the credit: FACT to FCAM keeps what the user chose.
    this.dteType.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((type) => {
      const before = this.lastDteType;
      this.lastDteType = type;
      if (!this.locking && (noVatCredit(type) || noVatCredit(before))) this.syncVatCredit();
      if (!this.locking) this.syncNonFel();
    });
    this.purchaseOrderId.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((id) => this.orderChanged(id));
    void this.start();
  }

  /** Loads the choices; a page opened from an order then picks its supplier and the order; a received DTE fills its fields. */
  protected async start(): Promise<void> {
    this.load.set({ state: 'loading' });
    try {
      const canDimensions = this.session.can('dimension.read');
      // Slice 14b stage 2: a treasurer records from "Registrar factura y pagar" without `stock.read` or `product.read`: the branches
      // then come from the dimensions, and an inventory line has no product to pick.
      const canStock = this.session.can('stock.read');
      const [suppliers, branches, products, dimensions, accounts, roles, bankLedger] = await Promise.all([
        loadSuppliers(this.suppliersApi, 'ACTIVO'),
        canStock ? loadBranches(this.inventory) : Promise.resolve(null),
        this.session.can('product.read') ? loadProducts(this.inventory) : Promise.resolve([]),
        canDimensions ? loadDimensionOptions(this.dimensions) : Promise.resolve(null),
        this.allAccounts(),
        firstValueFrom(this.coa.listSystemAccounts()),
        this.bankLedgerIds()
      ]);
      const roleAccounts = new Map<string, RoleAccount>();
      for (const item of roles.items) {
        if (item.account) roleAccounts.set(item.role, { id: item.account.id, code: item.account.code, name: item.account.name });
      }
      const subledger = new Set(['RECEIVABLES', 'SUPPLIERS', 'INVENTORY'].map((role) => roleAccounts.get(role)?.id ?? ''));
      this.load.set({
        state: 'ready',
        choices: {
          suppliers,
          supplierOptions: supplierOptions(suppliers),
          branchOptions: branches ? branchOptions(branches.filter((branch) => branch.active)) : [...(dimensions?.branches ?? [])],
          productOptions: productOptions(products),
          packs: packsOf(products),
          costCenterOptions: [...(dimensions?.['cost-centers'] ?? [])],
          businessLineOptions: [...(dimensions?.['business-lines'] ?? [])],
          projectOptions: [...(dimensions?.projects ?? [])],
          accountOptions: lineAccountOptions(
            accounts,
            new Set([...roleAccounts.values()].map((account) => account.id)),
            subledger,
            bankLedger
          ),
          accounts: new Map(accounts.map((account) => [account.id, { id: account.id, code: account.code, name: account.name }])),
          roles: roleAccounts
        }
      });
      const prefill = this.prefill();
      if (prefill) {
        await this.applyPrefill(prefill, suppliers);
        return;
      }
      if (this.lines.length === 0) this.addLine(this.nonFel() ? 'GASTO' : 'INVENTARIO');
      const supplier = this.supplier0();
      if (supplier && suppliers.some((item) => item.id === supplier)) {
        this.supplierId.setValue(supplier);
        await this.loadOpenOrders();
        const order = this.order0();
        if (order && this.openOrders().some((item) => item.id === order)) this.purchaseOrderId.setValue(order);
      }
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  /**
   * UC-INT-004 step 1, in this order because the supplier's change resets what depends on it: the supplier (its IVA credit, cost
   * centre and open orders), the DTE's fields, the order or the one direct line, then the IVA credit the DTE forbids (`vatCredit`);
   * the DTE's fields are disabled last, so nothing resets them.
   */
  private async applyPrefill(prefill: InvoicePrefill, suppliers: readonly SupplierResponse[]): Promise<void> {
    if (this.lines.length === 0) this.addLine('GASTO');
    if (suppliers.some((item) => item.id === prefill.supplierId)) {
      this.supplierId.setValue(prefill.supplierId);
      await this.loadOpenOrders();
    }
    // The row's type, not the regime's preselection: an FCAM row of a GENERAL_12 supplier stays FCAM (UC-INT-004 E4).
    this.dteType.setValue(prefill.dteType);
    this.dteSeries.setValue(prefill.dteSeries);
    this.dteNumber.setValue(prefill.dteNumber);
    this.dteAuthorization.setValue(prefill.dteAuthorization ?? '');
    this.invoiceDate.setValue(prefill.invoiceDate);
    if (prefill.order && this.openOrders().some((item) => item.id === prefill.order)) {
      this.purchaseOrderId.setValue(prefill.order);
    } else if (prefill.lines?.length) {
      this.fillLines(prefill.lines);
    } else {
      const row = this.lines.at(0);
      row.patchValue({ description: prefill.line.description, quantity: '1', unitPrice: prefill.line.total });
    }
    if (!prefill.vatCredit) this.vatCredit.setValue(false);
    this.idp.setValue(prefill.idp ? prefill.idp : null);
    // Disabled with their events, so the fields show it; the supplier's and the order's handlers ignore the lock's own events.
    this.locking = true;
    for (const control of [
      this.supplierId,
      this.dteType,
      this.dteSeries,
      this.dteNumber,
      this.dteAuthorization,
      this.invoiceDate,
      this.vatCredit,
      this.idp
    ]) {
      control.disable();
    }
    this.locking = false;
  }

  private allAccounts(): Promise<AccountResponse[]> {
    return loadAllAccounts(this.coa);
  }

  /** The bank accounts' ledger accounts, for who may list them (`bank.read`); the API refuses the others by name (BR-PAY-009). */
  private bankLedgerIds(): Promise<Set<string>> {
    return loadBankLedgerIds(this.treasury, this.session.can('bank.read'));
  }

  /**
   * A new supplier re-syncs what depends on it (the prototype's re-sync, UC-PAY-003): the DTE type its IVA regime suggests (slice
   * 11a-1), the IVA credit (on for `GENERAL_12` unless the type is a small taxpayer's, off and disabled otherwise, BR-PAY-008), the
   * cost centre it suggests, the default account of the asset and expense lines without one,
   * and the open orders; an order of the previous supplier is dropped with its lines.
   */
  private supplierChanged(): void {
    if (this.locking) return;
    const supplier = this.supplier();
    const choices = this.choices();
    this.dteType.setValue(this.nonFel() ? 'NOFEL' : defaultDteType(supplier), { emitEvent: false });
    this.lastDteType = this.dteType.value;
    // A support is the supplier's (UC-PAY-035): another supplier's invoice cannot cite it.
    this.support.set(null);
    this.supportFailure.set(null);
    this.syncVatCredit();
    this.syncNonFel();
    const suggested = supplier?.suggestedCostCenter?.id;
    if (suggested && choices?.costCenterOptions.some((option) => option.value === suggested)) this.costCenterId.setValue(suggested);
    if (this.purchaseOrderId.value !== null) {
      // The previous supplier's order goes with the lines it filled.
      this.purchaseOrderId.setValue(null, { emitEvent: false });
      this.lines.clear();
      this.addLine();
    }
    const account = this.defaultAccount();
    for (const row of this.lines.controls) {
      if (row.controls.kind.value !== 'INVENTARIO' && !row.controls.accountId.value) row.controls.accountId.setValue(account);
    }
    this.openOrders.set([]);
    if (supplier) void this.loadOpenOrders();
  }

  /** The supplier's open advances (UC-PAY-027 with `open=true`, `PROVEEDOR`), oldest first; none without `advance.read`. */
  protected async loadAdvances(supplierId: string | null): Promise<void> {
    const generation = ++this.advanceGeneration;
    this.openAdvances.set([]);
    if (!supplierId || !this.session.can('advance.read')) return;
    try {
      const answer = await firstValueFrom(
        this.payments.listAdvances({ query: { supplierId, open: true, kind: ['PROVEEDOR'], sort: 'advanceDate', size: 50 } })
      );
      if (generation === this.advanceGeneration && this.supplierId.value === supplierId) this.openAdvances.set(answer.items);
    } catch {
      // Unread advances leave no panel: the API then answers E24 and the refusal opens it with the numbers it names.
    }
  }

  /** The chosen advance as the preview shows it: its number, balance and the account it lives on (fixed at its payment). */
  private chosenAdvanceDraft(): { number: string; balance: number; account: RoleAccount | null } | null {
    const advance = this.chosenAdvance();
    if (!advance) return null;
    return {
      number: advance.number,
      balance: advance.balance,
      account: advance.account ? { id: advance.account.id, code: advance.account.code, name: advance.account.name } : null
    };
  }

  /** "Crédito fiscal IVA" on and enabled only when the supplier's regime and the DTE type allow it (BR-PAY-008), else off and disabled. */
  private syncVatCredit(): void {
    if (vatCreditAllowed(this.supplier()) && !noVatCredit(this.dteType.value)) {
      this.vatCredit.setValue(true);
      this.vatCredit.enable();
    } else {
      this.vatCredit.setValue(false);
      this.vatCredit.disable();
    }
  }

  /**
   * BR-PAY-041: a non-FEL document has no authorisation (the field cleared and disabled) and asks for its support; a DTE has no
   * support. On "Registrar factura y pagar" the type stays NOFEL.
   */
  private syncNonFel(): void {
    if (this.prefill()) return;
    if (this.nonFel()) {
      if (this.dteType.value !== 'NOFEL') this.dteType.setValue('NOFEL', { emitEvent: false });
      this.dteType.disable({ emitEvent: false });
    }
    if (this.dteType.value === 'NOFEL') {
      this.dteAuthorization.setValue('', { emitEvent: false });
      this.dteAuthorization.disable({ emitEvent: false });
    } else {
      this.dteAuthorization.enable({ emitEvent: false });
      this.support.set(null);
      this.supportFailure.set(null);
    }
  }

  /** UC-PAY-035, UC-PAY-036: the picked support asked for, sent to the store and confirmed for the supplier. */
  protected async supportChosen(file: File): Promise<void> {
    if (this.supportBusy()) return;
    this.supportFailure.set(null);
    const supplier = this.supplierId.value;
    if (!supplier) {
      this.supportFailure.set('widgets.invoiceForm.support.noSupplier');
      return;
    }
    if (!supportTypeAllowed(file.type)) {
      this.supportFailure.set('widgets.invoiceForm.support.wrongType');
      return;
    }
    this.supportBusy.set(true);
    try {
      const upload = await firstValueFrom(
        this.payments.askInvoiceSupportUpload(
          { path: { id: supplier } },
          { file: { contentType: file.type as (typeof SUPPORT_TYPES)[number], size: file.size } }
        )
      );
      try {
        await sendToStore(upload.file.url, upload.file.headers, file);
      } catch {
        this.supportFailure.set('widgets.invoiceForm.support.sendFailed');
        return;
      }
      const confirmed = await firstValueFrom(this.payments.confirmInvoiceSupport({ path: { uploadId: upload.uploadId } }));
      this.support.set({ id: confirmed.id, name: file.name, size: confirmed.size, url: confirmed.download?.url ?? null });
    } catch (error) {
      this.supportFailure.set(errorKey(toApiError(error).code));
    } finally {
      this.supportBusy.set(false);
    }
  }

  /** Forgets the support on the form; the nightly clean-up releases it, never cited (UC-PAY-036 A1). */
  protected removeSupport(): void {
    this.support.set(null);
    this.supportFailure.set(null);
  }

  /** UC-PUR-010: the supplier's orders open for invoicing; a failure leaves "Facturar una OC" empty (the invoice is direct). */
  protected async loadOpenOrders(): Promise<void> {
    const supplier = this.supplierId.value;
    if (!supplier) return;
    this.ordersLoading.set(true);
    try {
      const answer = await firstValueFrom(this.purchasing.listOrdersOpenForInvoice({ query: { supplierId: supplier } }));
      if (this.supplierId.value === supplier) this.openOrders.set(answer.items);
    } catch {
      this.openOrders.set([]);
    } finally {
      this.ordersLoading.set(false);
    }
  }

  /**
   * UC-PAY-003 A1: picking an order fills one line per order line with a pending quantity (its kind and product fixed, its quantity
   * the line's pending quantity and its price the order's, both editable down) and takes the order's branch; dropping it makes the
   * lines direct again.
   */
  private orderChanged(id: string | null): void {
    if (this.locking) return;
    const order = id ? (this.openOrders().find((item) => item.id === id) ?? null) : null;
    if (order) {
      // An order's product no longer offered (inactive or not for purchase since, BR-INV-017) stays shown on its line; the API
      // names the refusal when the invoice is recorded (UC-PAY-003 E19).
      this.load.update((load) =>
        load.state !== 'ready'
          ? load
          : {
              ...load,
              choices: {
                ...load.choices,
                productOptions: order.lines.reduce<ComboOption[]>(
                  (options, line) =>
                    line.product
                      ? withSaved(options, {
                          value: line.product.id,
                          code: line.product.code,
                          label: `${line.product.name} (${line.product.unit})`
                        })
                      : options,
                  load.choices.productOptions
                )
              }
            }
      );
      this.lines.clear();
      const account = this.defaultAccount();
      orderLines(order, account, this.choices()?.packs).forEach((line, index) => {
        const row = this.addLine(line.kind);
        row.patchValue({
          orderLineNo: line.orderLineNo,
          pending: order.lines[index].pendingQuantity,
          productId: line.productId,
          description: line.description,
          accountId: line.accountId,
          quantity: line.quantity,
          unitPrice: line.unitPrice,
          inBaseUnit: line.inBaseUnit ?? false
        });
        row.controls.kind.disable({ emitEvent: false });
        row.controls.productId.disable({ emitEvent: false });
      });
      if (this.choices()?.branchOptions.some((option) => option.value === order.branch.id)) this.branchId.setValue(order.branch.id);
      // UC-PAY-003 B3 revision: the order's business line is proposed, editable (BR-PUR-026).
      const line = order.businessLine?.id ?? null;
      if (line && this.choices()?.businessLineOptions.some((option) => option.value === line)) this.businessLineId.setValue(line);
      return;
    }
    for (const row of this.lines.controls) {
      if (row.controls.orderLineNo.value === null) continue;
      row.patchValue({ orderLineNo: null, pending: null }, { emitEvent: false });
      row.controls.kind.enable({ emitEvent: false });
      row.controls.productId.enable({ emitEvent: false });
    }
    this.lines.updateValueAndValidity();
  }

  /**
   * UC-INT-004 revision 17-rest ("Usar el detalle del XML" of a `CON_OC` row): drops the order, then fills the DTE's lines. The
   * host calls it once the form is ready.
   */
  useLines(lines: readonly InvoicePrefillLine[]): void {
    if (this.purchaseOrderId.value !== null) this.purchaseOrderId.setValue(null);
    this.fillLines(lines);
  }

  /** The prefilled lines in place of the form's: an item in its base unit (BR-PUR-008), or an expense line on the debit account. */
  private fillLines(lines: readonly InvoicePrefillLine[]): void {
    this.lines.clear();
    for (const line of lines) {
      const row = this.addLine(line.kind);
      const pack = line.productId ? this.choices()?.packs.get(line.productId) : undefined;
      // An item no longer offered (inactive or not for purchase since the lines were read) is left for the person to pick.
      const known = !!pack;
      row.patchValue({
        productId: known ? (line.productId ?? null) : null,
        description: line.description ?? '',
        note: line.note ?? null,
        unitPrice: known || line.kind !== 'INVENTARIO' ? line.unitPrice : null,
        inBaseUnit: line.kind === 'INVENTARIO' && !!pack && pack.factor > 1,
        ...(line.quantity === null || (line.kind === 'INVENTARIO' && !known) ? {} : { quantity: quantityText(line.quantity) })
      });
    }
    if (this.lines.length === 0) this.addLine('GASTO');
  }

  /** The supplier's DTE line a prefilled line comes from, said under it. */
  protected noteText(row: Line): string | null {
    return row.controls.note.value;
  }

  /** The supplier's debit account, when the picker offers it (BR-PAY-009 still applies; UC-PAY-003 A3). */
  private defaultAccount(): string | null {
    const id = this.supplier()?.debitAccount?.id ?? null;
    return id && this.choices()?.accountOptions.some((option) => option.value === id) ? id : null;
  }

  protected addLine(kind: InvoiceLineKind = 'INVENTARIO'): Line {
    const row = newLine(kind);
    // UC-PAY-003 A4: changing the kind clears the product, the description and the account, and swaps which are required.
    row.controls.kind.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => {
      const inventory = value === 'INVENTARIO';
      row.controls.productId.setValue(null);
      row.controls.description.setValue('');
      row.controls.accountId.setValue(inventory ? null : this.defaultAccount());
      row.controls.productId.setValidators(inventory ? Validators.required : null);
      row.controls.description.setValidators(inventory ? [] : [Validators.required, Validators.maxLength(INVOICE_DESCRIPTION_LENGTH)]);
      row.controls.accountId.setValidators(inventory ? null : Validators.required);
      row.controls.productId.updateValueAndValidity();
      row.controls.description.updateValueAndValidity();
      row.controls.accountId.updateValueAndValidity();
    });
    row.controls.productId.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((id) => void this.loadInventoryAccount(id));
    if (kind !== 'INVENTARIO') row.controls.accountId.setValue(this.defaultAccount());
    if (this.lines.length < MAX_INVOICE_LINES) this.lines.push(row);
    return row;
  }

  protected removeLine(index: number): void {
    if (this.lines.length > 1) this.lines.removeAt(index);
  }

  protected kindOf(row: Line): string | null {
    return row.controls.kind.value;
  }

  protected pendingText(row: Line): string | null {
    const pending = row.controls.pending.value;
    const line = row.controls.orderLineNo.value;
    return line === null || pending === null ? null : this.t('pending', { line, pending: formatQuantity(pending) });
  }

  /** The card's presentation of an inventory line's product (BR-INV-016), or null for a line in units or of no such product. */
  protected cardPack(row: Line): Pack | null {
    if (row.controls.kind.value !== 'INVENTARIO') return null;
    const card = this.choices()?.packs.get(row.controls.productId.value ?? '');
    return card && card.factor > 1 ? card : null;
  }

  /** BR-PUR-008: under the quantity, the presentation the line is in and the base units it gives ("Caja de 24 · 48 unidades"). */
  protected packHint(row: Line): string | null {
    const card = this.cardPack(row);
    if (!card) return null;
    const pack = linePack(card, row.controls.inBaseUnit.value);
    const quantity = parseQuantity(row.controls.quantity.value);
    const presentation = this.translate.instant(`widgets.presentation.${pack.presentation}`) as string;
    return pack.factor === 1
      ? this.t('inUnits')
      : this.t('packHint', {
          presentation,
          factor: pack.factor,
          units: quantity === null ? '—' : formatQuantity(quantity * pack.factor)
        });
  }

  protected figure(index: number, field: 'amount' | 'base' | 'vat'): string {
    const figure = this.summary().lines[index];
    return figure ? formatMoney(figure[field]) : '—';
  }

  protected choiceList(
    name:
      | 'supplierOptions'
      | 'branchOptions'
      | 'productOptions'
      | 'costCenterOptions'
      | 'businessLineOptions'
      | 'projectOptions'
      | 'accountOptions'
  ): ComboOption[] {
    return this.choices()?.[name] ?? [];
  }

  protected canDimensions(): boolean {
    return this.session.can('dimension.read');
  }

  protected rateText(): string {
    const rate = this.summary().rate;
    return rate === null ? '' : formatQuantity(rate * 10);
  }

  /**
   * Slice 12b (BR-PAY-012, BR-INV-015): the account an inventory line of [id] debits, the one fixed on the product or the one it
   * would be fixed on, as its detail answers it (`effective`), read once per product; until it is read, the preview shows the role's.
   */
  private async loadInventoryAccount(id: string | null): Promise<void> {
    if (!id || this.inventoryAccounts().has(id) || !this.session.can('product.read')) return;
    try {
      const product = await firstValueFrom(this.inventory.getProduct({ path: { id } }));
      const account = product.effective?.inventoryAccount ?? null;
      const ref: RoleAccount | null = account ? { id: account.id, code: account.code, name: account.name } : null;
      this.inventoryAccounts.update((map) => new Map(map).set(id, ref));
    } catch {
      // The preview keeps the role's account; the server posts the product's.
    }
  }

  private productName(id: string | null): string | null {
    if (!id) return null;
    return this.choices()?.productOptions.find((option) => option.value === id)?.label ?? null;
  }

  private draftLines(): InvoiceDraftLine[] {
    return this.lines.controls.map((row) => {
      const value = row.getRawValue();
      return {
        kind: (value.kind ?? 'INVENTARIO') as InvoiceLineKind,
        orderLineNo: value.orderLineNo,
        productId: value.productId,
        description: value.description,
        accountId: value.accountId,
        quantity: value.quantity,
        unitPrice: value.unitPrice,
        inBaseUnit: value.inBaseUnit
      };
    });
  }

  /** "Contabilizar": checks the form, asks (the invoice posts at once), then hands it to the host. */
  protected async save(): Promise<void> {
    if (this.saving()) return;
    this.failure.set(null);
    // An API field error stays on its control until that control changes; every control is checked again before sending.
    for (const control of [...Object.values(this.form.controls), ...this.lines.controls.flatMap((row) => Object.values(row.controls))]) {
      if (control !== this.lines) control.updateValueAndValidity({ emitEvent: false });
    }
    this.form.updateValueAndValidity({ emitEvent: false });
    this.form.markAllAsTouched();
    if (this.form.invalid || this.summary().rate === null) {
      this.failure.set({ key: 'widgets.invoiceForm.invalid', params: {} });
      return;
    }
    if ((this.difference() ?? 0) !== 0) return;
    // N-13 a: with an open advance the invoice says which applies or that it is independent; nothing is chosen for the person.
    const choice = this.advanceChoice.value;
    if (this.advancePanel() && (choice === null || (choice !== INDEPENDENT && !this.chosenAdvance()))) {
      this.advanceChoice.setErrors({ required: true });
      this.advanceChoice.markAsTouched();
      this.failure.set({ key: 'widgets.invoiceForm.advance.choose', params: {} });
      return;
    }
    const supplier = this.supplier();
    const summary = this.summary();
    const stock = this.draftLines().some((line) => line.kind === 'INVENTARIO');
    this.saving.set(true);
    // BR-PAY-041, UC-PAY-003 E22: a non-FEL document goes with its support.
    if (this.dteType.value === 'NOFEL' && !this.support()) {
      this.supportFailure.set('widgets.invoiceForm.support.required');
      this.saving.set(false);
      return;
    }
    const confirmed = await firstValueFrom(
      this.confirm.confirm({
        title: 'widgets.invoiceForm.confirm.title',
        message: this.chosenAdvance() ? 'widgets.invoiceForm.confirm.messageAdvance' : 'widgets.invoiceForm.confirm.message',
        warning: stock ? 'widgets.invoiceForm.confirm.stock' : 'widgets.invoiceForm.confirm.noStock',
        params: {
          dte: `${this.dteSeries.value.trim()}-${this.dteNumber.value.trim()}`,
          supplier: supplier?.legalName ?? '',
          total: formatMoney(summary.total),
          advance: this.chosenAdvance()?.number ?? '',
          applied: formatMoney(this.advanceAppliedNow())
        },
        confirmLabel: 'widgets.invoiceForm.confirm.confirm',
        icon: 'task_alt'
      })
    );
    if (!confirmed) {
      this.saving.set(false);
      return;
    }
    const value = this.form.getRawValue();
    const support = this.support();
    const body = invoiceBody(
      {
        supplierId: value.supplierId!,
        dteType: value.dteType as InvoiceDteType,
        dteSeries: value.dteSeries,
        dteNumber: value.dteNumber,
        dteAuthorization: value.dteAuthorization,
        invoiceDate: value.invoiceDate,
        branchId: value.branchId!,
        costCenterId: value.costCenterId,
        businessLineId: value.businessLineId,
        projectId: value.projectId,
        purchaseOrderId: value.purchaseOrderId,
        vatCredit: value.vatCredit,
        notes: value.notes,
        idp: value.idp,
        supportFileId: support?.id ?? null,
        advanceId: this.advancePanel() ? (this.chosenAdvance()?.id ?? null) : null,
        independentOfAdvance: this.advancePanel() && this.advanceChoice.value === INDEPENDENT
      },
      this.draftLines()
    );
    try {
      await this.submit()(body, this.key.current());
      this.key.renew();
      await this.navigated();
    } catch (error) {
      await this.refused(toApiError(error));
    } finally {
      this.saving.set(false);
    }
  }

  /** Waits for a navigation the host started without awaiting it: the button stays locked until the next screen shows. */
  private async navigated(): Promise<void> {
    if (!this.router.currentNavigation()) return;
    await firstValueFrom(
      this.router.events.pipe(
        filter(
          (event) =>
            event instanceof NavigationEnd ||
            event instanceof NavigationCancel ||
            event instanceof NavigationError ||
            event instanceof NavigationSkipped
        )
      ),
      { defaultValue: undefined }
    );
  }

  /** A refused record: the host's reading first; then field errors under their fields and lines, the refusals with their figures. */
  private async refused(error: ApiError): Promise<void> {
    const own = this.refusal()?.(error) ?? null;
    if (own === 'handled') return;
    if (own) {
      this.failure.set(own);
      return;
    }
    for (const item of error.fieldErrors) {
      const control = this.controlOf(item.field);
      if (control) {
        control.setErrors(serverError(fieldErrorKey(item.code), item.params));
        control.markAsTouched();
      }
    }
    const params = { ...error.params } as Record<string, unknown>;
    const money = (name: string) => (typeof params[name] === 'number' ? formatMoney(params[name] as number) : params[name]);
    switch (error.code) {
      case 'PAY_QUANTITY_ABOVE_PENDING': {
        const pending = typeof params['pending'] === 'number' ? formatQuantity(params['pending'] as number) : '';
        const row = this.lines.at(Number(params['line']) - 1);
        if (row) {
          row.controls.quantity.setErrors(serverError('widgets.invoiceForm.abovePending', { pending }));
          row.controls.quantity.markAsTouched();
        }
        this.failure.set({ key: errorKey(error.code), params: { ...params, pending } });
        return;
      }
      case 'PAY_CREDIT_LIMIT_EXCEEDED':
        this.failure.set({
          key: errorKey(error.code),
          params: { limit: money('limit'), balance: money('balance'), total: money('total') }
        });
        return;
      case 'PAY_DUPLICATE_INVOICE':
        this.failure.set({
          key: errorKey(error.code),
          params,
          ...(this.session.can('supplier_invoice.read')
            ? {
                link: {
                  route: ['/compras/facturas'],
                  query: { q: String(params['invoice'] ?? '') },
                  label: 'widgets.invoiceForm.seeDuplicate'
                }
              }
            : {})
        });
        return;
      case 'PAY_DUPLICATE_AUTHORIZATION': {
        // UC-PAY-003 E17 (BR-PAY-002 as widened 2026-11-28): the invoice that carries the authorisation, linked when the check named it;
        // two records at once refused by the index answer without it, and the text then names none.
        const invoice = typeof params['invoice'] === 'string' && params['invoice'] !== '' ? (params['invoice'] as string) : null;
        this.failure.set({
          key: invoice ? 'widgets.invoiceForm.duplicateAuthorization' : errorKey(error.code),
          params: invoice ? { invoice } : {},
          ...(invoice && this.session.can('supplier_invoice.read')
            ? { link: { route: ['/compras/facturas'], query: { q: invoice }, label: 'widgets.invoiceForm.seeDuplicate' } }
            : {})
        });
        return;
      }
      case 'PAY_SYSTEM_ACCOUNT_MISSING':
        this.failure.set({
          key: errorKey(error.code),
          params: { role: this.t(`role.${String(params['role'])}`) },
          ...(this.session.can('account.update')
            ? { link: { route: ['/contabilidad/cuentas-del-sistema'], query: {}, label: 'widgets.invoiceForm.systemAccounts' } }
            : {})
        });
        return;
      case 'PAY_VAT_CREDIT_NOT_ALLOWED':
        // E6: the supplier's regime (params.vatRegime) or, since slice 11a-1, a small taxpayer's DTE (params.dteType); since 14b a
        // non-FEL document.
        this.failure.set({
          key:
            params['dteType'] === 'NOFEL'
              ? 'widgets.invoiceForm.vatNonFel'
              : params['dteType']
                ? 'widgets.invoiceForm.vatSmallTaxpayer'
                : errorKey(error.code),
          params
        });
        return;
      case 'PAY_SUPPORT_NOT_ALLOWED':
        // UC-PAY-003 E23: another supplier's, another person's, or no longer citable: attached again.
        this.support.set(null);
        this.failure.set({ key: `widgets.invoiceForm.support.reason.${String(params['reason'])}`, params: {} });
        return;
      case 'PAY_SUPPLIER_NOT_ACTIVE':
        this.failure.set({
          key: errorKey(error.code),
          params: { ...params, status: this.t(`supplierStatus.${String(params['status'])}`) }
        });
        return;
      case 'PAY_ADVANCE_CONFIRMATION_REQUIRED': {
        // UC-PAY-003 E24: the supplier has open advances the form did not know of; the panel opens with the numbers named.
        const named = Array.isArray(params['advances']) ? (params['advances'] as unknown[]).map(String) : [];
        this.namedAdvances.set(named);
        this.advanceChoice.setValue(null);
        await this.loadAdvances(this.supplierId.value);
        this.failure.set({ key: 'widgets.invoiceForm.advance.confirmRequired', params: { advances: this.advanceNumbers() } });
        return;
      }
      case 'PAY_ADVANCE_NOT_ALLOWED':
      case 'PAY_ADVANCE_STATUS_INVALID':
        // E25: the advance cannot be applied (its reason), or it changed meanwhile; the advances are read again.
        this.failure.set({
          key:
            error.code === 'PAY_ADVANCE_NOT_ALLOWED'
              ? `widgets.invoiceForm.advance.reason.${String(params['reason'])}`
              : errorKey(error.code),
          params: { ...params, status: String(params['status'] ?? '') }
        });
        this.advanceChoice.setValue(null);
        await this.loadAdvances(this.supplierId.value);
        return;
      case 'PAY_ORDER_NOT_OPEN':
        // UC-PAY-003 E7: the order changed meanwhile; the supplier's open orders are read again.
        this.failure.set({ key: errorKey(error.code), params });
        await this.loadOpenOrders();
        if (!this.openOrders().some((order) => order.id === this.purchaseOrderId.value)) this.purchaseOrderId.setValue(null);
        return;
      default:
        this.failure.set({ key: errorKey(error.code), params });
    }
  }

  /** The control an API field error names (`dteSeries`, `lines[1].accountId`); a whole line's error goes on its price. */
  private controlOf(path: string): AbstractControl | null {
    const { line, field } = fieldPath(path);
    if (line === null) return path === 'lines' ? null : this.form.get(field);
    const row = this.lines.at(line);
    if (!row) return null;
    return row.get(field === '' ? 'unitPrice' : field);
  }

  private t(key: string, params?: Record<string, unknown>): string {
    return this.translate.instant(`widgets.invoiceForm.${key}`, params) as string;
  }
}

/** The panel's choice for an invoice that applies none of the supplier's open advances (N-13 a). */
const INDEPENDENT = 'INDEPENDIENTE';
