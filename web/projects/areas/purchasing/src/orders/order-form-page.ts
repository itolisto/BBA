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
import { Router, type NavigationExtras } from '@angular/router';
import type { CostProposalView, PurchaseOrderResponse, SupplierResponse } from '@bba/api';
import { CoaApi } from '@bba/api/coa';
import { DimApi } from '@bba/api/dim';
import { InvApi } from '@bba/api/inv';
import { PurApi } from '@bba/api/pur';
import { SupApi } from '@bba/api/sup';
import { TreApi } from '@bba/api/tre';
import { type ApiError, IdempotencyKey, OriginNav, type PageOrigin, SessionStore, errorKey, fieldErrorKey, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  type ComboOption,
  ComboboxComponent,
  DateInputComponent,
  ErrorStateComponent,
  FieldComponent,
  MoneyInputComponent,
  PageHeaderComponent,
  type SelectOption,
  SelectComponent,
  SpinnerComponent,
  ToastService,
  SwitchComponent,
  formatMoney,
  formatQuantity,
  parseQuantity,
  quantityText,
  todayInGuatemala
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { carryOrigin } from '../origin-carry';
import { firstValueFrom, merge, startWith } from 'rxjs';
import {
  DESCRIPTION_LENGTH,
  type DraftLine,
  LINE_KINDS,
  type LineKind,
  MAX_LINES,
  MAX_LINE_QUANTITY,
  NOTES_LENGTH,
  QUOTE_LENGTH,
  draftBody,
  draftLineAmount,
  draftTotal,
  fieldPath,
  quoteNeeded
} from '../order-rules';
import {
  BudgetHintComponent,
  type HintInput,
  type Pack,
  baseOf,
  branchOptions,
  budgetHints,
  loadLineAccounts,
  vatCreditAllowed,
  vatRateOn,
  linePack,
  packsOf,
  loadBranches,
  loadDimensionOptions,
  loadProducts,
  loadSuppliers,
  productOptions,
  supplierOptions,
  withSaved
} from '@bba/widgets';
import type { SubmitRefusal } from './order-page';

type Choices =
  | { state: 'loading' }
  | { state: 'error'; error: ApiError }
  | {
      state: 'ready';
      suppliers: readonly SupplierResponse[];
      supplierOptions: ComboOption[];
      branchOptions: ComboOption[];
      productOptions: ComboOption[];
      /** Each offered product's purchase presentation (BR-INV-016), which its line copies (BR-PUR-008). */
      packs: ReadonlyMap<string, Pack>;
      costCenterOptions: ComboOption[];
      businessLineOptions: ComboOption[];
      /** BR-PUR-026: the accounts a `GASTO` or `ACTIVO_FIJO` line may name (the API decides, UC-PUR-003 E8); empty without `account.read`. */
      accountOptions: ComboOption[];
    };

/** A quantity above zero and within the limit, typed with at most three decimals (UC-PUR-003 E2). */
function lineQuantity(control: AbstractControl<string>): ValidationErrors | null {
  const text = control.value ?? '';
  if (text.trim() === '') return null;
  const value = parseQuantity(text);
  return value === null || value < 1 || value > MAX_LINE_QUANTITY
    ? { server: { key: 'purchasing.form.quantityInvalid', params: {} } }
    : null;
}

function newLine(kind: LineKind = 'INVENTARIO') {
  return new FormGroup({
    kind: new FormControl<string | null>(kind),
    productId: new FormControl<string | null>(null, kind === 'INVENTARIO' ? Validators.required : null),
    description: new FormControl('', {
      nonNullable: true,
      validators:
        kind === 'INVENTARIO' ? [Validators.maxLength(DESCRIPTION_LENGTH)] : [Validators.required, Validators.maxLength(DESCRIPTION_LENGTH)]
    }),
    /** BR-PUR-026: a `GASTO` or `ACTIVO_FIJO` line's account. */
    accountId: new FormControl<string | null>(null),
    quantity: new FormControl('', { nonNullable: true, validators: [Validators.required, lineQuantity] }),
    unitPrice: new FormControl<number | null>(null, [Validators.required, Validators.min(1)]),
    /** BR-PUR-008: an inventory line in single units instead of its product's presentation. */
    inBaseUnit: new FormControl(false, { nonNullable: true })
  });
}

type Line = ReturnType<typeof newLine>;

/**
 * "Nueva orden" (UC-PUR-003) and "Editar" a draft (UC-PUR-004, the same page filled in): the header (supplier with its info line,
 * dates, branch, the cost centre for who may read cost centres, the quote's reference, notes) and the lines (kind, product or
 * description, quantity, unit price with IVA, amount), with the total, the level it falls in and the steps it needs, and a warning
 * when the quote is missing above Q5,000.00. "Guardar borrador" creates or replaces the draft; "Guardar y enviar a revisión" then
 * submits it with the version of that answer (UC-PUR-005), and when the submission is refused it opens the saved draft with the
 * reason. The choices come from the readers' own endpoints (`@bba/widgets`, `purchase-choices.ts`). One `Idempotency-Key` per new order, renewed after
 * a success; an edit sends the version it loaded as `If-Match`, and a `412` reloads it and keeps the user's values to save again.
 */
@Component({
  selector: 'bba-order-form-page',
  imports: [
    ReactiveFormsModule,
    PageHeaderComponent,
    ButtonComponent,
    FieldComponent,
    DateInputComponent,
    MoneyInputComponent,
    ComboboxComponent,
    SelectComponent,
    SwitchComponent,
    BannerComponent,
    BudgetHintComponent,
    SpinnerComponent,
    ErrorStateComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './order-form-page.html',
  styleUrl: './order-form-page.scss'
})
export class OrderFormPage implements OnInit {
  /** The draft's id when editing (`/compras/ordenes/:id/editar`). */
  readonly id = input<string | undefined>();

  private readonly api = inject(PurApi);
  private readonly suppliersApi = inject(SupApi);
  private readonly inventory = inject(InvApi);
  private readonly dimensions = inject(DimApi);
  private readonly coa = inject(CoaApi);
  private readonly treasury = inject(TreApi);
  protected readonly session = inject(SessionStore);
  private readonly router = inject(Router);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  protected readonly origin = inject(OriginNav);
  /** UX-2: back to the page this one was opened from, else the list (read once: the page may rewrite its own query). */
  protected readonly backTo = this.origin.back({
    url: '/compras/ordenes',
    label: this.translate.instant('purchasing.list.title') as string
  });
  /** The link back: where the form was opened from; on a direct link, the record it belongs to, else the list (UX-2). */
  protected readonly backLink = computed<PageOrigin>(() => {
    const id = this.existing()?.id;
    return this.backTo.fromOrigin || !id
      ? this.backTo
      : { url: '/compras/ordenes/' + id, label: this.translate.instant('purchasing.origin.order') as string };
  });
  private readonly destroy = inject(DestroyRef);

  protected readonly today = todayInGuatemala();
  protected readonly canCostCenter = this.session.can('dimension.read');
  protected readonly canAccount = this.session.can('account.read');
  protected readonly choices = signal<Choices>({ state: 'loading' });
  /** The draft being edited, as last read; its version is the `If-Match` of the save. */
  protected readonly existing = signal<PurchaseOrderResponse | null>(null);
  protected readonly saving = signal<'draft' | 'submit' | null>(null);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);
  protected readonly conflict = signal(false);
  private readonly key = new IdempotencyKey();
  /** UC-PUR-032: the proposals of the lines' items for the chosen supplier and date, by product (BR-PUR-023). */
  private readonly proposals = signal<ReadonlyMap<string, CostProposalView>>(new Map());
  /** The lines whose price a person typed: a proposal never overwrites one. */
  private readonly typed = new WeakSet<Line>();
  private applying = false;
  private proposalRun = 0;
  private readonly canPropose = this.session.can('supplier_invoice.read');

  protected readonly supplierId = new FormControl<string | null>(null, Validators.required);
  protected readonly orderDate = new FormControl(this.today, { nonNullable: true, validators: Validators.required });
  protected readonly requiredDate = new FormControl(this.today, { nonNullable: true, validators: Validators.required });
  protected readonly branchId = new FormControl<string | null>(null, Validators.required);
  protected readonly costCenterId = new FormControl<string | null>(null);
  protected readonly businessLineId = new FormControl<string | null>(null);
  protected readonly quoteReference = new FormControl('', { nonNullable: true, validators: Validators.maxLength(QUOTE_LENGTH) });
  protected readonly notes = new FormControl('', { nonNullable: true, validators: Validators.maxLength(NOTES_LENGTH) });
  protected readonly lines = new FormArray<Line>([]);
  protected readonly form = new FormGroup({
    supplierId: this.supplierId,
    orderDate: this.orderDate,
    requiredDate: this.requiredDate,
    branchId: this.branchId,
    costCenterId: this.costCenterId,
    businessLineId: this.businessLineId,
    quoteReference: this.quoteReference,
    notes: this.notes,
    lines: this.lines
  });

  protected readonly kindOptions: SelectOption[] = LINE_KINDS.map((kind) => ({ value: kind, label: this.t(`kind.${kind}`) }));
  protected readonly maxLines = MAX_LINES;
  protected readonly quoteLength = QUOTE_LENGTH;
  protected readonly notesLength = NOTES_LENGTH;
  protected readonly descriptionLength = DESCRIPTION_LENGTH;

  private readonly lineChanges = toSignal(this.lines.valueChanges.pipe(startWith(null)));
  private readonly quoteChanges = toSignal(this.quoteReference.valueChanges.pipe(startWith('')), { initialValue: '' });
  private readonly supplierChanges = toSignal(this.supplierId.valueChanges.pipe(startWith(null)));
  private readonly dateChanges = toSignal(this.orderDate.valueChanges.pipe(startWith('')));
  private readonly dimensionChanges = toSignal(
    merge(this.costCenterId.valueChanges, this.businessLineId.valueChanges).pipe(startWith(null))
  );

  protected readonly summary = computed(() => {
    this.lineChanges();
    const lines = this.draftLines();
    const { total, level } = draftTotal(lines);
    return {
      total,
      level,
      amounts: lines.map((line) => draftLineAmount(line)),
      quoteMissing: quoteNeeded(total, this.quoteChanges() ?? '')
    };
  });

  /** UC-PUR-003 step 1: the chosen supplier's NIT, credit days, limit and payment method. */
  protected readonly supplierInfo = computed(() => {
    this.supplierChanges();
    const choices = this.choices();
    const id = this.supplierId.value;
    if (choices.state !== 'ready' || !id) return null;
    const supplier = choices.suppliers.find((item) => item.id === id);
    if (!supplier) return null;
    return this.t('form.supplierInfo', {
      nit: supplier.nit,
      days: supplier.creditDays,
      limit: `${supplier.currency === 'USD' ? 'US$' : 'Q'} ${formatMoney(supplier.creditLimit)}`,
      method: this.t(`paymentMethod.${supplier.paymentMethod}`)
    });
  });

  /**
   * BR-REP-034 (UC-PUR-003 A3): the draft's lines for the budget hint: the order date's month, the order's cost centre and business
   * line, and each line's base (the IVA credited out when the supplier gives credit, BR-PAY-008). The cell is the API's (UC-PUR-033).
   */
  private readonly hintInput = computed<HintInput | null>(() => {
    this.lineChanges();
    this.supplierChanges();
    this.dateChanges();
    this.dimensionChanges();
    const choices = this.choices();
    if (choices.state !== 'ready') return null;
    const supplier = choices.suppliers.find((item) => item.id === this.supplierId.value) ?? null;
    const credit = vatCreditAllowed(supplier);
    const rate = vatRateOn(this.orderDate.value);
    const lines = this.draftLines();
    return {
      date: this.orderDate.value,
      costCenterId: this.costCenterId.value,
      businessLineId: this.businessLineId.value,
      document: this.existing() ? { type: 'PURCHASE_ORDER', id: this.existing()!.id } : null,
      lines: lines.map((line, index) => {
        const amount = this.summary().amounts[index];
        return {
          amount: amount === null || amount === undefined ? null : baseOf(amount, credit, rate),
          draft: { kind: line.kind, id: line.kind === 'INVENTARIO' ? line.productId : (line.accountId ?? null) }
        };
      })
    };
  });
  protected readonly hints = budgetHints(() => this.hintInput());

  protected readonly formatMoney = formatMoney;

  ngOnInit(): void {
    void this.start();
    // The proposal depends on the supplier (its IVA regime) and the date (the rate): ask again when either changes.
    this.supplierId.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe(() => void this.refreshProposals());
    this.orderDate.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe(() => void this.refreshProposals());
  }

  protected isEdit(): boolean {
    return !!this.id();
  }

  /** Loads the choices, then the draft when editing; a new order starts with one line. */
  protected async start(): Promise<void> {
    this.choices.set({ state: 'loading' });
    try {
      const order = this.id() ? await firstValueFrom(this.api.getPurchaseOrder({ path: { id: this.id()! } })) : null;
      if (order && (order.status !== 'BORRADOR' || order.creator.id !== this.session.me()?.user.id)) {
        // Only the creator changes a draft (BR-PUR-002): anyone else, or an order no longer a draft, sees the order's page.
        void this.router.navigate(['/compras/ordenes', order.id], { replaceUrl: true });
        return;
      }
      const [suppliers, branches, products, dimensions, lineAccounts] = await Promise.all([
        loadSuppliers(this.suppliersApi, 'ACTIVO'),
        loadBranches(this.inventory),
        loadProducts(this.inventory),
        this.canCostCenter ? loadDimensionOptions(this.dimensions) : Promise.resolve(null),
        this.canAccount ? loadLineAccounts(this.coa, this.treasury, this.session.can('bank.read')) : Promise.resolve(null)
      ]);
      let supplierChoices = supplierOptions(suppliers);
      let branchChoices = branchOptions(branches.filter((branch) => branch.active));
      let productChoices = productOptions(products);
      let costCenterChoices = [...(dimensions?.['cost-centers'] ?? [])];
      let businessLineChoices = [...(dimensions?.['business-lines'] ?? [])];
      let accountChoices = [...(lineAccounts?.options ?? [])];
      if (order) {
        // A reference made inactive since the draft was saved stays shown; the API names it on save or submission (UC-PUR-005 E5).
        supplierChoices = withSaved(supplierChoices, {
          value: order.supplier.id,
          code: order.supplier.code,
          label: order.supplier.legalName
        });
        branchChoices = withSaved(branchChoices, { value: order.branch.id, code: order.branch.code, label: order.branch.name });
        if (order.costCenter) {
          costCenterChoices = withSaved(costCenterChoices, {
            value: order.costCenter.id,
            code: order.costCenter.code,
            label: order.costCenter.name
          });
        }
        if (order.businessLine) {
          businessLineChoices = withSaved(businessLineChoices, {
            value: order.businessLine.id,
            code: order.businessLine.code,
            label: order.businessLine.name
          });
        }
        for (const line of order.lines ?? []) {
          // An account made inactive since the draft was saved stays shown; the API names it on save (UC-PUR-003 E3).
          if (line.account) {
            accountChoices = withSaved(accountChoices, { value: line.account.id, code: line.account.code, label: line.account.name });
          }
          if (line.product) {
            productChoices = withSaved(productChoices, {
              value: line.product.id,
              code: line.product.code,
              label: `${line.product.name} (${line.product.unit})`
            });
          }
        }
      }
      this.choices.set({
        state: 'ready',
        suppliers,
        supplierOptions: supplierChoices,
        branchOptions: branchChoices,
        productOptions: productChoices,
        packs: packsOf(products),
        costCenterOptions: costCenterChoices,
        businessLineOptions: businessLineChoices,
        accountOptions: accountChoices
      });
      if (order) this.fill(order);
      else if (this.lines.length === 0) this.addLine();
      void this.refreshProposals();
    } catch (error) {
      this.choices.set({ state: 'error', error: toApiError(error) });
    }
  }

  private fill(order: PurchaseOrderResponse): void {
    this.existing.set(order);
    this.form.patchValue({
      supplierId: order.supplier.id,
      orderDate: order.orderDate,
      requiredDate: order.requiredDate,
      branchId: order.branch.id,
      costCenterId: order.costCenter?.id ?? null,
      businessLineId: order.businessLine?.id ?? null,
      quoteReference: order.quoteReference ?? '',
      notes: order.notes ?? ''
    });
    this.lines.clear();
    for (const line of order.lines ?? []) {
      const row = this.addLine(line.kind);
      // A line saved in units while its card has another presentation was in units on purpose (BR-PUR-008).
      const card = line.product ? this.packOf(line.product.id) : null;
      row.patchValue({
        productId: line.product?.id ?? null,
        description: line.description ?? '',
        accountId: line.account?.id ?? null,
        quantity: quantityText(line.quantity),
        unitPrice: line.unitPrice,
        inBaseUnit: line.kind === 'INVENTARIO' && line.factor === 1 && !!card && card.factor > 1
      });
    }
  }

  protected addLine(kind: LineKind = 'INVENTARIO'): Line {
    const row = newLine(kind);
    // UC-PUR-003 A2: changing the kind clears the product and the description, and swaps which one is required.
    row.controls.kind.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => {
      const inventory = value === 'INVENTARIO';
      row.controls.productId.setValue(null);
      row.controls.description.setValue('');
      // BR-PUR-026: changing the kind clears the account too; a `GASTO` or `ACTIVO_FIJO` line needs one (when the user can pick it).
      row.controls.accountId.setValue(null);
      row.controls.accountId.setValidators(!inventory && this.canAccount ? Validators.required : null);
      row.controls.accountId.updateValueAndValidity();
      row.controls.productId.setValidators(inventory ? Validators.required : null);
      row.controls.description.setValidators(
        inventory ? [Validators.maxLength(DESCRIPTION_LENGTH)] : [Validators.required, Validators.maxLength(DESCRIPTION_LENGTH)]
      );
      row.controls.productId.updateValueAndValidity();
      row.controls.description.updateValueAndValidity();
    });
    // UC-PUR-032: a typed price is kept for good; an emptied one takes the proposal again.
    row.controls.unitPrice.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => {
      if (this.applying) return;
      if (value === null) this.typed.delete(row);
      else this.typed.add(row);
    });
    row.controls.productId.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe(() => void this.refreshProposals());
    row.controls.inBaseUnit.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe(() => this.applyProposals());
    if (this.lines.length < MAX_LINES) this.lines.push(row);
    return row;
  }

  protected removeLine(index: number): void {
    if (this.lines.length > 1) this.lines.removeAt(index);
  }

  protected kindOf(row: Line): string | null {
    return row.controls.kind.value;
  }

  /** UC-PUR-032: asks for the proposals of the inventory lines' items, then fills the lines whose price nobody typed. */
  private async refreshProposals(): Promise<void> {
    const supplier = this.supplierId.value;
    const ids = [
      ...new Set(
        this.lines.controls
          .filter((row) => row.controls.kind.value === 'INVENTARIO')
          .map((row) => row.controls.productId.value)
          .filter((id): id is string => !!id)
      )
    ].slice(0, MAX_LINES);
    const run = ++this.proposalRun;
    if (!this.canPropose || !supplier || ids.length === 0) {
      this.proposals.set(new Map());
      return;
    }
    const date = /^\d{4}-\d{2}-\d{2}$/.test(this.orderDate.value) ? { date: this.orderDate.value } : {};
    try {
      const answer = await firstValueFrom(this.api.proposePurchaseCosts({ query: { supplierId: supplier, productId: ids, ...date } }));
      if (run !== this.proposalRun) return;
      this.proposals.set(new Map(answer.items.map((item) => [item.productId, item])));
      this.applyProposals();
    } catch {
      // A proposal is only a suggestion: a failure leaves the lines as they are.
      if (run === this.proposalRun) this.proposals.set(new Map());
    }
  }

  /** The proposal's price for a line: per presentation, or per unit when the line is in single units. */
  private proposedFor(row: Line): number | null {
    const proposal = this.proposals().get(row.controls.productId.value ?? '');
    if (!proposal || proposal.proposedPrice === null || proposal.proposedPrice === undefined) return null;
    return row.controls.inBaseUnit.value && proposal.factor > 1
      ? Math.round(proposal.proposedPrice / proposal.factor)
      : proposal.proposedPrice;
  }

  private applyProposals(): void {
    this.applying = true;
    try {
      for (const row of this.lines.controls) {
        if (row.controls.kind.value !== 'INVENTARIO' || this.typed.has(row)) continue;
        row.controls.unitPrice.setValue(this.proposedFor(row));
      }
    } finally {
      this.applying = false;
    }
  }

  /** The line's price is still the proposal (nobody typed it): shown in grey. */
  protected isProposed(row: Line): boolean {
    return !this.typed.has(row) && this.proposedFor(row) !== null;
  }

  /** "Costo de referencia sin IVA: Q ... por Caja": the last net purchase in the line's own unit (UC-PUR-032). */
  protected referenceCost(row: Line): string | null {
    const proposal = this.proposals().get(row.controls.productId.value ?? '');
    if (row.controls.kind.value !== 'INVENTARIO' || !proposal || proposal.lastNetCost === null || proposal.lastNetCost === undefined) {
      return null;
    }
    const inUnits = row.controls.inBaseUnit.value || proposal.factor === 1;
    return this.t('form.referenceCost', {
      amount: formatMoney(inUnits ? proposal.lastNetCost : proposal.lastNetCost * proposal.factor),
      unit: this.t(`presentation.${inUnits ? 'UNIDAD' : proposal.presentation}`).toLowerCase()
    });
  }

  private packOf(productId: string | null): Pack | null {
    const choices = this.choices();
    return choices.state === 'ready' ? (choices.packs.get(productId ?? '') ?? null) : null;
  }

  /** The card's presentation of an inventory line's product (BR-INV-016), or null when it is Unidad. */
  protected cardPack(row: Line): Pack | null {
    if (row.controls.kind.value !== 'INVENTARIO') return null;
    const card = this.packOf(row.controls.productId.value);
    return card && card.factor > 1 ? card : null;
  }

  /** BR-PUR-008: under the quantity, the presentation the line is in and the base units it gives. */
  protected packHint(row: Line): string | null {
    const card = this.cardPack(row);
    if (!card) return null;
    const pack = linePack(card, row.controls.inBaseUnit.value);
    if (pack.factor === 1) return this.t('form.inUnits');
    const quantity = parseQuantity(row.controls.quantity.value);
    return this.t('form.packHint', {
      presentation: this.t(`presentation.${pack.presentation}`),
      factor: pack.factor,
      units: quantity === null ? '—' : formatQuantity(quantity * pack.factor)
    });
  }

  protected choiceList(
    name: 'supplierOptions' | 'branchOptions' | 'productOptions' | 'costCenterOptions' | 'businessLineOptions' | 'accountOptions'
  ): ComboOption[] {
    const choices = this.choices();
    return choices.state === 'ready' ? choices[name] : [];
  }

  protected amount(index: number): string {
    const amount = this.summary().amounts[index];
    return amount === null || amount === undefined ? '—' : formatMoney(amount);
  }

  protected title(): string {
    const order = this.existing();
    return order ? this.t('form.editTitle', { number: order.number }) : this.t('form.newTitle');
  }

  private draftLines(): DraftLine[] {
    return this.lines.controls.map((row) => {
      const value = row.getRawValue();
      return {
        kind: (value.kind ?? 'INVENTARIO') as LineKind,
        productId: value.productId,
        description: value.description,
        accountId: value.accountId,
        quantity: value.quantity,
        unitPrice: value.unitPrice,
        inBaseUnit: value.inBaseUnit
      };
    });
  }

  /** "Guardar borrador" or "Guardar y enviar a revisión". */
  protected async save(mode: 'draft' | 'submit'): Promise<void> {
    if (this.saving()) return;
    this.failure.set(null);
    // An API field error stays on its control until that control changes; the user may have fixed it through another one (the
    // order date for the required date, the quantity for a line's amount), so every control is checked again before sending.
    for (const control of [...Object.values(this.form.controls), ...this.lines.controls.flatMap((row) => Object.values(row.controls))]) {
      if (control !== this.lines) control.updateValueAndValidity({ emitEvent: false });
    }
    this.form.updateValueAndValidity({ emitEvent: false });
    this.form.markAllAsTouched();
    if (this.form.invalid) {
      this.failure.set({ key: 'purchasing.form.invalid', params: {} });
      return;
    }
    this.saving.set(mode);
    const body = draftBody(
      {
        supplierId: this.supplierId.value!,
        orderDate: this.orderDate.value,
        requiredDate: this.requiredDate.value,
        branchId: this.branchId.value!,
        costCenterId: this.costCenterId.value,
        businessLineId: this.businessLineId.value,
        quoteReference: this.quoteReference.value,
        notes: this.notes.value
      },
      this.draftLines()
    );
    const existing = this.existing();
    let saved: PurchaseOrderResponse;
    try {
      saved = existing
        ? await firstValueFrom(
            this.api.updatePurchaseOrder({ path: { id: existing.id }, header: { 'If-Match': `"${existing.version}"` } }, body)
          )
        : await firstValueFrom(this.api.createPurchaseOrder({ header: { 'Idempotency-Key': this.key.current() } }, body));
    } catch (error) {
      await this.refused(toApiError(error));
      this.saving.set(null);
      return;
    }
    this.key.renew();
    this.conflict.set(false);
    if (mode === 'draft') {
      this.toast.success('purchasing.done.savedDraft', { number: saved.number });
      try {
        await this.router.navigate(['/compras/ordenes', saved.id], carryOrigin(this.backLink()));
      } finally {
        this.saving.set(null);
      }
      return;
    }
    let next: NavigationExtras;
    try {
      const submitted = await firstValueFrom(
        this.api.submitPurchaseOrder({ path: { id: saved.id }, header: { 'If-Match': `"${saved.version}"` } })
      );
      this.toast.success('purchasing.done.submittedNumber', { number: submitted.number });
      next = carryOrigin(this.backLink());
    } catch (error) {
      // UC-PUR-003 A1: the draft is saved; its page opens and says why the submission was refused.
      const refusal = toApiError(error);
      const state: { submitRefusal: SubmitRefusal } = { submitRefusal: { code: refusal.code, params: { ...refusal.params } } };
      this.toast.success('purchasing.done.savedDraft', { number: saved.number });
      next = { state: { ...state, ...carryOrigin(this.backLink()).state } };
    }
    try {
      await this.router.navigate(['/compras/ordenes', saved.id], next);
    } finally {
      this.saving.set(null);
    }
  }

  /** A refused save: field errors under their fields and lines, a `412` reloads the draft and keeps the user's values. */
  private async refused(error: ApiError): Promise<void> {
    const existing = this.existing();
    if (error.code === 'VERSION_CONFLICT' && existing) {
      try {
        const current = await firstValueFrom(this.api.getPurchaseOrder({ path: { id: existing.id } }));
        if (current.status !== 'BORRADOR') {
          void this.router.navigate(['/compras/ordenes', current.id]);
          return;
        }
        this.existing.set(current);
        this.conflict.set(true);
        return;
      } catch (reload) {
        error = toApiError(reload);
      }
    }
    if (error.code === 'PUR_ORDER_STATUS_INVALID' && existing) {
      void this.router.navigate(['/compras/ordenes', existing.id]);
      return;
    }
    for (const item of error.fieldErrors) {
      const control = this.controlOf(item.field);
      if (control) {
        control.setErrors({ server: { key: fieldErrorKey(item.code), params: item.params } });
        control.markAsTouched();
      }
    }
    // BR-PUR-026: the reason a line's account is refused is said in words (`NOT_FOR_INVENTORY`, `EXPENSE_ACCOUNT`, `ASSET_ACCOUNT`).
    const params: Record<string, unknown> = { ...error.params };
    if (error.code === 'PUR_LINE_ACCOUNT_NOT_ALLOWED' && typeof params['reason'] === 'string') {
      params['reason'] = this.t(`accountReason.${params['reason']}`);
    }
    this.failure.set({ key: errorKey(error.code), params });
  }

  /** The control an API field error names (`supplierId`, `lines[1].productId`); a whole line's error goes on its price. */
  private controlOf(path: string): AbstractControl | null {
    const { line, field } = fieldPath(path);
    if (line === null) return this.form.get(field);
    const row = this.lines.at(line);
    if (!row) return null;
    return row.get(field === '' ? 'unitPrice' : field);
  }

  private t(key: string, params?: Record<string, unknown>): string {
    return this.translate.instant(`purchasing.${key}`, params) as string;
  }
}
