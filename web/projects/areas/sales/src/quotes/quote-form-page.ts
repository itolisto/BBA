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
import { Router } from '@angular/router';
import type { CustomerResponse, ProductResponse, QuoteResponse } from '@bba/api';
import { CliApi } from '@bba/api/cli';
import { DimApi } from '@bba/api/dim';
import { InvApi } from '@bba/api/inv';
import { SalApi } from '@bba/api/sal';
import { type ApiError, IdempotencyKey, OriginNav, type PageOrigin, SessionStore, errorKey, fieldErrorKey, toApiError } from '@bba/core';
import {
  InfoTipComponent,
  BannerComponent,
  ButtonComponent,
  type ComboOption,
  ComboboxComponent,
  DateInputComponent,
  ErrorStateComponent,
  FieldComponent,
  MoneyInputComponent,
  PageHeaderComponent,
  type RadioOption,
  RadioGroupComponent,
  SpinnerComponent,
  ToastService,
  formatDate,
  formatMoney,
  formatQuantity,
  parseQuantity,
  quantityText,
  todayInGuatemala
} from '@bba/ui';
import { NO_DIMENSIONS, canLookUpDimensions, loadDimensionOptions } from '@bba/widgets';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom, startWith } from 'rxjs';
import {
  DEFAULT_VALIDITY_DAYS,
  MAX_VALIDITY_DAYS,
  PROSPECT_CONTACT_LENGTH,
  PROSPECT_NAME_LENGTH,
  type QuoteParty,
  quoteBody,
  quoteOpen
} from '../quote-rules';
import {
  type BranchListPrice,
  type DraftLine,
  FIRST_SALE_DATE,
  MAX_LINE_QUANTITY,
  MAX_SALE_LINES,
  MAX_UNIT_PRICE,
  SALE_DESCRIPTION_LENGTH,
  SALE_NOTES_LENGTH,
  exemptionExpired,
  fieldPath,
  listPriceOf,
  saleTotals,
  vatRateOn
} from '../sale-rules';
import { loadCustomers, loadProducts } from '../sales/sale-choices';

interface Choices {
  readonly customers: readonly CustomerResponse[];
  readonly customerOptions: ComboOption[];
  readonly products: ReadonlyMap<string, ProductResponse>;
  readonly productOptions: ComboOption[];
  readonly branchOptions: ComboOption[];
}

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; choices: Choices };

/** A failure said above the save button; `prospect` offers to quote the refused customer as a prospect (UC-SAL-022 E4). */
interface Failure {
  readonly key: string;
  readonly params: Record<string, unknown>;
  readonly action?: 'prospect';
}

type PartyKind = QuoteParty['kind'];

const serverError = (key: string, params: Record<string, unknown> = {}): ValidationErrors => ({ server: { key, params } });

function lineQuantity(control: AbstractControl<string>): ValidationErrors | null {
  const text = control.value ?? '';
  if (text.trim() === '') return null;
  const value = parseQuantity(text);
  return value === null || value < 1 || value > MAX_LINE_QUANTITY ? serverError('sales.form.quantityInvalid') : null;
}

/** UC-SAL-022 E3: a whole number of days from 1 to 365. */
function validity(control: AbstractControl<string>): ValidationErrors | null {
  const text = (control.value ?? '').trim();
  if (text === '') return null;
  const days = /^\d{1,3}$/.test(text) ? Number(text) : NaN;
  return days >= 1 && days <= MAX_VALIDITY_DAYS ? null : serverError('sales.quoteForm.validityInvalid', { max: MAX_VALIDITY_DAYS });
}

function newLine() {
  return new FormGroup({
    productId: new FormControl<string | null>(null, Validators.required),
    description: new FormControl('', { nonNullable: true, validators: Validators.maxLength(SALE_DESCRIPTION_LENGTH) }),
    quantity: new FormControl('1', { nonNullable: true, validators: [Validators.required, lineQuantity] }),
    unitPrice: new FormControl<number | null>(null, [Validators.required, Validators.min(1), Validators.max(MAX_UNIT_PRICE)]),
    /** The list price the page last proposed; while the price equals it, a new quantity or branch proposes again. Not sent. */
    proposed: new FormControl<number | null>(null)
  });
}

type Line = ReturnType<typeof newLine>;

/**
 * "Nueva cotización" (UC-SAL-022, `/ventas/cotizaciones/nueva`) and "Editar cotización" (UC-SAL-023, `/ventas/cotizaciones/:id/editar`):
 * the party (an active customer, or a prospect: a name, an optional NIT and one contact text), the date, the validity in days (15
 * by default) with the date it ends, the branch, the lines (product, description, quantity, unit price with IVA: the list price of
 * the quantity at the branch proposed, BR-INV-024, editable), the header discount, the notes and the totals as the issue page computes them (the customer's
 * exemption when valid on the date). A quote moves no stock, credit or account. Saving creates the quote with one `Idempotency-Key`
 * (kept after a failure, so a retry is the same intention), or sends the whole quote as a change with the version read as `If-Match`;
 * the API's field errors go under their fields and lines, its refusals above the button. Then the quote's page opens.
 */
@Component({
  selector: 'bba-quote-form-page',
  imports: [
    ReactiveFormsModule,
    PageHeaderComponent,
    ButtonComponent,
    BannerComponent,
    FieldComponent,
    DateInputComponent,
    MoneyInputComponent,
    ComboboxComponent,
    RadioGroupComponent,
    SpinnerComponent,
    ErrorStateComponent,
    InfoTipComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './quote-form-page.html',
  styleUrl: './quote-form-page.scss'
})
export class QuoteFormPage implements OnInit {
  /** The quote to change (`:id` of the edit route); none for a new one. */
  readonly id = input<string | undefined>();

  private readonly api = inject(SalApi);
  private readonly customersApi = inject(CliApi);
  private readonly inventory = inject(InvApi);
  private readonly dimensions = inject(DimApi);
  private readonly session = inject(SessionStore);
  private readonly router = inject(Router);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  private readonly destroy = inject(DestroyRef);
  private readonly origin = inject(OriginNav);
  /** UX-2: the page that opened the form, read once while the route activates. */
  private readonly opener = this.origin.back({
    url: '/ventas/cotizaciones',
    label: this.translate.instant('sales.quotes.title') as string
  });

  protected readonly canCustomers = this.session.can('customer.read');
  protected readonly today = todayInGuatemala();
  protected readonly firstDate = FIRST_SALE_DATE;
  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly saving = signal(false);
  protected readonly failure = signal<Failure | null>(null);
  /** The quote being changed, as read: its number and version. */
  private readonly original = signal<QuoteResponse | null>(null);
  private readonly details = signal<ReadonlyMap<string, ProductResponse>>(new Map());
  /** Slice 12d (UC-INV-023): each product's list price at a branch, keyed `branch|product`; null where the branch has none. */
  private readonly branchPrices = signal<ReadonlyMap<string, BranchListPrice | null>>(new Map());
  private readonly key = new IdempotencyKey();

  protected readonly partyKind = new FormControl<string | null>(this.canCustomers ? 'customer' : 'prospect', Validators.required);
  protected readonly customerId = new FormControl<string | null>(null);
  protected readonly prospectName = new FormControl('', { nonNullable: true, validators: Validators.maxLength(PROSPECT_NAME_LENGTH) });
  protected readonly prospectNit = new FormControl('', { nonNullable: true, validators: Validators.maxLength(20) });
  protected readonly prospectContact = new FormControl('', {
    nonNullable: true,
    validators: Validators.maxLength(PROSPECT_CONTACT_LENGTH)
  });
  protected readonly quoteDate = new FormControl(this.today, { nonNullable: true, validators: Validators.required });
  protected readonly validityDays = new FormControl(String(DEFAULT_VALIDITY_DAYS), {
    nonNullable: true,
    validators: [Validators.required, validity]
  });
  protected readonly branchId = new FormControl<string | null>(null, Validators.required);
  protected readonly discount = new FormControl<number | null>(null, [Validators.min(0), Validators.max(MAX_UNIT_PRICE)]);
  protected readonly notes = new FormControl('', { nonNullable: true, validators: Validators.maxLength(SALE_NOTES_LENGTH) });
  protected readonly lines = new FormArray<Line>([]);
  protected readonly form = new FormGroup({
    partyKind: this.partyKind,
    customerId: this.customerId,
    prospectName: this.prospectName,
    prospectNit: this.prospectNit,
    prospectContact: this.prospectContact,
    quoteDate: this.quoteDate,
    validityDays: this.validityDays,
    branchId: this.branchId,
    discount: this.discount,
    notes: this.notes,
    lines: this.lines
  });

  protected readonly maxLines = MAX_SALE_LINES;
  protected readonly notesLength = SALE_NOTES_LENGTH;
  protected readonly descriptionLength = SALE_DESCRIPTION_LENGTH;
  protected readonly prospectNameLength = PROSPECT_NAME_LENGTH;
  protected readonly prospectContactLength = PROSPECT_CONTACT_LENGTH;
  protected readonly formatMoney = formatMoney;

  private readonly formChanges = toSignal(this.form.valueChanges.pipe(startWith(null)));

  protected readonly editing = computed(() => !!this.id());
  protected readonly number = computed(() => this.original()?.number ?? '');
  /** "Volver": to the page that opened the form, else the quote being edited, else the list. */
  protected readonly backTarget = computed<PageOrigin>(() => {
    const original = this.original();
    return this.opener.fromOrigin || !original ? this.opener : { url: `/ventas/cotizaciones/${original.id}`, label: original.number };
  });
  protected readonly choices = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.choices : null;
  });

  protected readonly partyOptions = computed<RadioOption[]>(() => [
    { value: 'customer', label: this.t('quoteForm.partyCustomer') },
    { value: 'prospect', label: this.t('quoteForm.partyProspect'), hint: this.t('quoteForm.partyProspectHint') }
  ]);

  protected readonly customer = computed(() => {
    this.formChanges();
    if (this.partyKind.value !== 'customer') return null;
    const id = this.customerId.value;
    return this.choices()?.customers.find((item) => item.id === id) ?? null;
  });

  protected readonly customerInfo = computed(() => {
    const c = this.customer();
    return c ? `NIT ${c.nit}` : null;
  });

  /** UC-SAL-022 A2: an ended exemption is not refused; the quote is taxed (a sale would be refused). */
  protected readonly exemptionEnded = computed(() => {
    this.formChanges();
    return exemptionExpired(this.customer(), this.quoteDate.value);
  });
  protected readonly exemptionUntilText = computed(() => {
    const until = this.customer()?.exemptionValidUntil;
    return until ? formatDate(until) : '—';
  });

  /** The date the validity ends: the quote date plus the days (BR-SAL-030), or "—" while either is not valid. */
  protected readonly validUntilText = computed(() => {
    this.formChanges();
    const date = this.quoteDate.value;
    if (!/^\d{4}-\d{2}-\d{2}$/.test(date) || this.validityDays.invalid) return '—';
    const end = new Date(`${date}T00:00:00Z`);
    end.setUTCDate(end.getUTCDate() + Number(this.validityDays.value));
    return formatDate(end.toISOString().slice(0, 10));
  });

  protected readonly summary = computed(() => {
    this.formChanges();
    const rate = vatRateOn(this.quoteDate.value);
    const customer = this.customer();
    const exempt = !!customer?.vatExempt && !exemptionExpired(customer, this.quoteDate.value);
    const draft: DraftLine[] = this.lines.controls.map((row) => ({
      kind: this.product(row.controls.productId.value)?.kind ?? null,
      quantity: row.controls.quantity.value,
      unitPrice: row.controls.unitPrice.value
    }));
    return { rate, exempt, totals: saleTotals(draft, this.discount.value ?? 0, exempt, rate) };
  });

  protected readonly discountTooHigh = computed(() => {
    this.formChanges();
    return (this.discount.value ?? 0) > this.summary().totals.subtotal;
  });

  ngOnInit(): void {
    this.partyKind.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe(() => this.failure.set(null));
    this.branchId.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe(() => void this.repriceAll());
    void this.start();
  }

  /** Loads the choices and, to change a quote, the quote; a quote that can no longer change goes back to its page. */
  protected async start(): Promise<void> {
    this.load.set({ state: 'loading' });
    try {
      const id = this.id();
      const [customers, products, dimensions, quote] = await Promise.all([
        this.canCustomers ? loadCustomers(this.customersApi, 'ACTIVO') : Promise.resolve([]),
        this.session.can('product.read') ? loadProducts(this.inventory) : Promise.resolve([]),
        canLookUpDimensions((code) => this.session.can(code)) ? loadDimensionOptions(this.dimensions) : Promise.resolve(NO_DIMENSIONS),
        id ? firstValueFrom(this.api.getQuote({ path: { id } })) : Promise.resolve(null)
      ]);
      if (quote && !quoteOpen(quote)) {
        this.toast.error('sales.quoteForm.notOpen', { number: quote.number });
        void this.router.navigate(['/ventas/cotizaciones', quote.id]);
        return;
      }
      const productOptions = products.map((product) => ({
        value: product.id,
        code: product.code,
        label: `${product.name} (${product.unit})`
      }));
      // A changed quote's products stay named even when no longer listed for sale; the API refuses them when the lines are sent (E7).
      for (const line of quote?.lines ?? []) {
        if (!productOptions.some((option) => option.value === line.product.id)) {
          productOptions.push({ value: line.product.id, code: line.product.code, label: `${line.product.name} (${line.product.unit})` });
        }
      }
      const customerOptions = customers.map((c) => ({ value: c.id, code: c.code, label: c.legalName }));
      if (quote?.customer && !customerOptions.some((option) => option.value === quote.customer!.id)) {
        customerOptions.push({ value: quote.customer.id, code: quote.customer.code, label: quote.customer.legalName });
      }
      this.load.set({
        state: 'ready',
        choices: {
          customers,
          customerOptions,
          products: new Map(products.map((product) => [product.id, product])),
          productOptions,
          branchOptions: [...dimensions.branches]
        }
      });
      if (quote) this.fill(quote);
      else {
        if (this.lines.length === 0) this.addLine();
        const branch = dimensions.branches.length === 1 ? dimensions.branches[0].value : null;
        if (branch) this.branchId.setValue(branch);
      }
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  /** The form from the quote as read (UC-SAL-023): the party, the header and the lines at their quoted prices. */
  private fill(quote: QuoteResponse): void {
    this.original.set(quote);
    if (quote.customer) {
      this.partyKind.setValue('customer');
      this.customerId.setValue(quote.customer.id);
    } else {
      this.partyKind.setValue('prospect');
      this.prospectName.setValue(quote.prospect?.name ?? '');
      this.prospectNit.setValue(quote.prospect?.nit ?? '');
      this.prospectContact.setValue(quote.prospect?.contact ?? '');
    }
    this.quoteDate.setValue(quote.quoteDate);
    this.validityDays.setValue(String(quote.validityDays));
    this.branchId.setValue(quote.branch.id);
    this.discount.setValue(quote.discount > 0 ? quote.discount : null);
    this.notes.setValue(quote.notes ?? '');
    this.lines.clear();
    for (const line of quote.lines ?? []) {
      const row = this.addLine();
      // Set without the product's own proposal: the quoted price stays; a new quantity proposes again only while it equals the list price.
      row.setValue(
        {
          productId: line.product.id,
          description: line.description ?? '',
          quantity: quantityText(line.quantity),
          unitPrice: line.unitPrice,
          proposed: line.listPrice
        },
        { emitEvent: false }
      );
      void this.readDetail(line.product.id).then(() => this.readBranchPrice(this.branchId.value, line.product.id));
    }
    if (this.lines.length === 0) this.addLine();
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

  private async readDetail(id: string): Promise<void> {
    if (this.details().has(id)) return;
    try {
      const detail = await firstValueFrom(this.inventory.getProduct({ path: { id } }));
      this.details.update((map) => new Map(map).set(id, detail));
    } catch {
      // Without the detail the list's base price is proposed; the server prices a line sent without a price at its list price.
    }
  }

  private async productChanged(row: Line, id: string | null): Promise<void> {
    if (!id) return;
    const before = row.controls.unitPrice.value;
    await this.readDetail(id);
    await this.readBranchPrice(this.branchId.value, id);
    if (row.controls.productId.value !== id) return;
    // A price typed while the product's prices were read stays: the list price only replaces the one the line had at the pick.
    if (row.controls.unitPrice.value === before) this.propose(row, true);
    else this.proposeListOnly(row);
  }

  /**
   * Slice 12d (UC-INV-023), as the sale form: a product's list price at a branch, read once per branch and product; nothing without
   * `product.read` (the tiers stand in, and the server keeps the list price it computes as the line's `listPrice`).
   */
  private async readBranchPrice(branchId: string | null, productId: string): Promise<void> {
    const code = this.product(productId)?.code;
    const key = `${branchId}|${productId}`;
    if (!branchId || !code || this.branchPrices().has(key) || !this.session.can('product.read')) return;
    try {
      const list = await firstValueFrom(this.inventory.listSalePrices({ query: { branchId, q: code, size: 20 } }));
      const item = list.items.find((entry) => entry.product.id === productId);
      this.branchPrices.update((map) => new Map(map).set(key, item ? { source: item.source, listPrice: item.listPrice } : null));
    } catch {
      // The tiers stand in.
    }
  }

  /** Another branch, so every line's list price again; a price the user typed stays. */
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
   * BR-INV-024 (since the rebase on slice 12d): the list price at the quote's branch, the branch's own price or else the tier of the
   * quantity (BR-INV-006), as the sale proposes it; a new quantity or branch changes the price only while the user has not typed one.
   */
  private propose(row: Line, force = false): void {
    const price = this.listPrice(row);
    const current = row.controls.unitPrice.value;
    if (price !== null && (force || current === null || current === row.controls.proposed.value)) {
      row.patchValue({ unitPrice: price, proposed: price });
    }
  }

  /** The line's list price as [propose] computes it, set as the proposal while the price the user typed stays. */
  private proposeListOnly(row: Line): void {
    const price = this.listPrice(row);
    if (price !== null) row.controls.proposed.setValue(price);
  }

  private listPrice(row: Line): number | null {
    const id = row.controls.productId.value;
    if (!id) return null;
    const detail = this.details().get(id);
    const branch = this.branchPrices().get(`${this.branchId.value}|${id}`);
    return listPriceOf(branch, detail?.priceTiers, parseQuantity(row.controls.quantity.value), this.product(id)?.basePrice);
  }

  private product(id: string | null): ProductResponse | null {
    return id ? (this.choices()?.products.get(id) ?? this.details().get(id) ?? null) : null;
  }

  protected figure(index: number, field: 'amount' | 'discount' | 'base' | 'vat'): string {
    const figure = this.summary().totals.lines[index];
    return figure ? formatMoney(figure[field]) : '—';
  }

  protected choiceList(name: 'customerOptions' | 'productOptions' | 'branchOptions'): ComboOption[] {
    return this.choices()?.[name] ?? [];
  }

  protected rateText(): string {
    const rate = this.summary().rate;
    return rate === null ? '' : formatQuantity(rate * 10);
  }

  /** UC-SAL-022 E4: the refused customer's name becomes a prospect's. */
  protected asProspect(): void {
    const c = this.choices()?.customers.find((item) => item.id === this.customerId.value);
    this.partyKind.setValue('prospect');
    if (c) {
      this.prospectName.setValue(c.legalName);
      this.prospectNit.setValue(c.nit === 'CF' ? '' : c.nit);
    }
  }

  protected async save(): Promise<void> {
    if (this.saving()) return;
    this.failure.set(null);
    const prospect = this.partyKind.value === 'prospect';
    this.customerId.setValidators(prospect ? null : Validators.required);
    this.prospectName.setValidators(prospect ? [Validators.required, Validators.maxLength(PROSPECT_NAME_LENGTH)] : null);
    for (const control of [...Object.values(this.form.controls), ...this.lines.controls.flatMap((row) => Object.values(row.controls))]) {
      if (control !== this.lines) control.updateValueAndValidity({ emitEvent: false });
    }
    this.form.updateValueAndValidity({ emitEvent: false });
    this.form.markAllAsTouched();
    const summary = this.summary();
    if (this.discountTooHigh()) {
      this.discount.setErrors(serverError('sales.form.discountAbove', { max: formatMoney(summary.totals.subtotal) }));
    }
    if (this.form.invalid || summary.rate === null || summary.totals.total <= 0) {
      this.failure.set({ key: summary.totals.total <= 0 && this.form.valid ? 'sales.form.zeroTotal' : 'sales.form.invalid', params: {} });
      return;
    }
    const value = this.form.getRawValue();
    const party: QuoteParty = prospect
      ? { kind: 'prospect', name: value.prospectName, nit: value.prospectNit, contact: value.prospectContact }
      : { kind: 'customer', customerId: value.customerId! };
    const original = this.original();
    const body = quoteBody(
      {
        party,
        quoteDate: value.quoteDate,
        validityDays: Number(value.validityDays),
        branchId: value.branchId!,
        discount: value.discount ?? 0,
        notes: value.notes
      },
      value.lines.map((line) => ({
        productId: line.productId!,
        description: line.description,
        quantity: line.quantity,
        unitPrice: line.unitPrice ?? 0
      })),
      !!original
    );
    this.saving.set(true);
    try {
      const quote = original
        ? await firstValueFrom(this.api.updateQuote({ path: { id: original.id }, header: { 'If-Match': `"${original.version}"` } }, body))
        : await firstValueFrom(this.api.createQuote({ header: { 'Idempotency-Key': this.key.current() } }, body));
      if (!original) this.key.renew();
      this.toast.success(original ? 'sales.quoteForm.updated' : 'sales.quoteForm.created', { number: quote.number });
      await this.router.navigate(['/ventas/cotizaciones', quote.id]);
    } catch (error) {
      this.refused(toApiError(error));
    } finally {
      this.saving.set(false);
    }
  }

  private refused(error: ApiError): void {
    for (const item of error.fieldErrors) {
      const control = this.controlOf(item.field);
      if (!control) continue;
      const params = { ...item.params } as Record<string, unknown>;
      for (const name of ['min', 'max']) {
        if (typeof params[name] === 'string') params[name] = formatDate(params[name] as string);
      }
      control.setErrors(serverError(fieldErrorKey(item.code), params));
      control.markAsTouched();
    }
    const params = { ...error.params } as Record<string, unknown>;
    switch (error.code) {
      case 'SAL_CUSTOMER_NOT_ACTIVE':
        this.failure.set({ key: errorKey(error.code), params, action: 'prospect' });
        return;
      case 'INV_PRODUCT_NOT_FOR_SALE': {
        const row = typeof params['lineNo'] === 'number' ? this.lines.at((params['lineNo'] as number) - 1) : null;
        row?.controls.productId.setErrors(serverError(errorKey(error.code), params));
        row?.controls.productId.markAsTouched();
        this.failure.set({ key: errorKey(error.code), params });
        return;
      }
      default:
        this.failure.set({ key: errorKey(error.code), params });
    }
  }

  /** The control an API field error names (`quoteDate`, `prospect.nit`, `lines[1].unitPrice`); a whole line's on its price. */
  private controlOf(path: string): AbstractControl | null {
    if (path === 'prospect.name') return this.prospectName;
    if (path === 'prospect.nit') return this.prospectNit;
    if (path === 'prospect.contact') return this.prospectContact;
    if (path === 'prospect') return this.partyKind;
    const { line, field } = fieldPath(path);
    if (line === null) return path === 'lines' ? null : this.form.get(field);
    const row = this.lines.at(line);
    if (!row) return null;
    return row.get(field === '' ? 'unitPrice' : field);
  }

  private t(key: string, params?: Record<string, unknown>): string {
    return this.translate.instant(`sales.${key}`, params) as string;
  }
}
