import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, inject, signal } from '@angular/core';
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
import { MatIcon } from '@angular/material/icon';
import { Router } from '@angular/router';
import type { BranchStock, ProductResponse } from '@bba/api';
import { CoaApi } from '@bba/api/coa';
import { DimApi } from '@bba/api/dim';
import { InvApi } from '@bba/api/inv';
import { SupApi } from '@bba/api/sup';
import { type ApiError, IdempotencyKey, SessionStore, errorKey, fieldErrorKey, toApiError } from '@bba/core';
import {
  ButtonComponent,
  type ComboOption,
  ComboboxComponent,
  ErrorStateComponent,
  FieldComponent,
  MAX_QUANTITY,
  MoneyInputComponent,
  PageHeaderComponent,
  type SelectOption,
  SelectComponent,
  SpinnerComponent,
  ToastService,
  formatQuantity,
  parseQuantity
} from '@bba/ui';
import { loadBranches, loadDimensionOptions, loadSuppliers, supplierOptions } from '@bba/widgets';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom, startWith } from 'rxjs';
import { linePath } from '../openings/opening-rules';
import { MAX_PAGE_SIZE } from '../shared/all-pages';
import {
  ADJUSTMENT_DIRECTIONS,
  type AdjustmentDirection,
  type AdjustmentReason,
  COUNT_REFERENCE_LENGTH,
  MAX_LINES,
  MAX_VALUE,
  NOTES_LENGTH,
  REASON_RULES,
  exchangeIncomplete,
  lineDirection,
  reasonsFor,
  requestBody,
  takesValue,
  valueAt
} from './adjustment-rules';

type Choices =
  | { state: 'loading' }
  | { state: 'error'; error: ApiError }
  | {
      state: 'ready';
      branches: ComboOption[];
      /** The active goods of the company (BR-INV-003); for internal consumption only those for consumption (BR-INV-017). */
      products: readonly ProductResponse[];
      suppliers: ComboOption[];
      accounts: ComboOption[];
      costCenters: ComboOption[];
    };

type Failure = { key: string; params: Record<string, unknown> };

/** A quantity above zero and within the limit, with at most three decimals (UC-INV-032 E2). */
function lineQuantity(control: AbstractControl<string>): ValidationErrors | null {
  const text = control.value ?? '';
  if (text.trim() === '') return null;
  const value = parseQuantity(text);
  return value === null || value < 1 || value > MAX_QUANTITY
    ? { server: { key: 'inventory.adjustmentForm.quantityInvalid', params: {} } }
    : null;
}

function newLine() {
  return new FormGroup({
    productId: new FormControl<string | null>(null, Validators.required),
    direction: new FormControl<string | null>(null),
    quantity: new FormControl('', { nonNullable: true, validators: [Validators.required, lineQuantity] }),
    value: new FormControl<number | null>(null, [Validators.min(1), Validators.max(MAX_VALUE)])
  });
}

type Line = ReturnType<typeof newLine>;

/**
 * "Nuevo ajuste" (UC-INV-032): the branch, the reason (only those whose extra the user can pick: the supplier needs
 * `supplier.read`, the consumption account `account.read`), the reason's extra (the supplier, the count's reference or the
 * consumption account), a cost centre for who reads them (`dimension.read`), notes, and 1 to 100 lines: the product, the direction
 * only for an exchange, the quantity, and for an entry an optional value (pre-filled for `stock_cost.read` at the product's average
 * at the branch; an exit has no value field: it leaves at the average when approved). Each line shows the product's stock at the
 * branch, and an exit above it is refused here as the API would (BR-INV-002). "Solicitar" sends one `Idempotency-Key`, kept on a
 * retry; field errors go under their fields; the new adjustment opens on its page.
 */
@Component({
  selector: 'bba-adjustment-form-page',
  host: { class: 'navy-workspace' },
  imports: [
    ReactiveFormsModule,
    MatIcon,
    PageHeaderComponent,
    ButtonComponent,
    ComboboxComponent,
    SelectComponent,
    FieldComponent,
    MoneyInputComponent,
    SpinnerComponent,
    ErrorStateComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './adjustment-form-page.html',
  styleUrl: './adjustment-form-page.scss'
})
export class AdjustmentFormPage implements OnInit {
  private readonly api = inject(InvApi);
  private readonly coa = inject(CoaApi);
  private readonly dimensions = inject(DimApi);
  private readonly suppliersApi = inject(SupApi);
  private readonly session = inject(SessionStore);
  private readonly router = inject(Router);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  private readonly destroy = inject(DestroyRef);

  protected readonly canCostCenter = this.session.can('dimension.read');
  private readonly canCosts = this.session.can('stock_cost.read');
  protected readonly maxLines = MAX_LINES;
  protected readonly notesLength = NOTES_LENGTH;
  protected readonly countLength = COUNT_REFERENCE_LENGTH;
  protected readonly choices = signal<Choices>({ state: 'loading' });
  protected readonly saving = signal(false);
  protected readonly failure = signal<Failure | null>(null);
  /** Each chosen product's stock per branch (UC-INV-002), read once when a line names it. */
  private readonly stock = signal<ReadonlyMap<string, readonly BranchStock[] | 'loading' | 'error'>>(new Map());
  private readonly key = new IdempotencyKey();

  protected readonly reasonOptions: SelectOption[] = reasonsFor((code) => this.session.can(code)).map((value) => ({
    value,
    label: this.translate.instant(`inventory.adjustmentReason.${value}`) as string
  }));
  protected readonly directionOptions: SelectOption[] = ADJUSTMENT_DIRECTIONS.map((value) => ({
    value,
    label: this.translate.instant(`inventory.adjustmentDirection.${value}`) as string
  }));

  protected readonly branchId = new FormControl<string | null>(null, Validators.required);
  protected readonly reason = new FormControl<string | null>(null, Validators.required);
  protected readonly supplierId = new FormControl<string | null>(null);
  protected readonly countReference = new FormControl('', { nonNullable: true });
  protected readonly consumptionAccountId = new FormControl<string | null>(null);
  protected readonly costCenterId = new FormControl<string | null>(null);
  protected readonly notes = new FormControl('', { nonNullable: true, validators: Validators.maxLength(NOTES_LENGTH) });
  protected readonly lines = new FormArray<Line>([newLine()]);
  protected readonly header = new FormGroup({
    branchId: this.branchId,
    reason: this.reason,
    supplierId: this.supplierId,
    countReference: this.countReference,
    consumptionAccountId: this.consumptionAccountId,
    costCenterId: this.costCenterId,
    notes: this.notes
  });

  private readonly reasonValue = toSignal(this.reason.valueChanges.pipe(startWith(this.reason.value)), { initialValue: null });
  private readonly branchValue = toSignal(this.branchId.valueChanges.pipe(startWith(this.branchId.value)), { initialValue: null });
  private readonly lineChanges = toSignal(this.lines.valueChanges.pipe(startWith(null)));

  protected readonly chosenReason = computed(() => this.reasonValue() as AdjustmentReason | null);
  protected readonly extra = computed(() => {
    const reason = this.chosenReason();
    return reason ? REASON_RULES[reason].extra : null;
  });
  protected readonly exchange = computed(() => this.chosenReason() === 'CAMBIO_PROVEEDOR');
  /** The products a line may name: the active goods, only those for consumption for internal use (BR-INV-017). */
  protected readonly productOptions = computed<ComboOption[]>(() => {
    const choices = this.choices();
    if (choices.state !== 'ready') return [];
    const consumption = this.chosenReason() === 'CONSUMO_INTERNO';
    return choices.products
      .filter((product) => !consumption || product.consumable)
      .map((product) => ({ value: product.id, code: product.code, label: `${product.name} (${product.unit})` }));
  });
  private readonly units = computed(() => {
    const choices = this.choices();
    return new Map(choices.state === 'ready' ? choices.products.map((product) => [product.id, product.unit]) : []);
  });

  ngOnInit(): void {
    this.reason.valueChanges
      .pipe(takeUntilDestroyed(this.destroy))
      .subscribe((value) => this.reasonChanged(value as AdjustmentReason | null));
    this.branchId.valueChanges
      .pipe(takeUntilDestroyed(this.destroy))
      .subscribe(() => this.lines.controls.forEach((_, i) => this.lineChanged(i)));
    this.watchLine(this.lines.at(0));
    void this.start();
  }

  protected async start(): Promise<void> {
    this.choices.set({ state: 'loading' });
    try {
      const [branches, products, suppliers, accounts, dimensions] = await Promise.all([
        loadBranches(this.api),
        this.loadProducts(),
        this.session.can('supplier.read') ? loadSuppliers(this.suppliersApi) : Promise.resolve([]),
        this.session.can('account.read') ? this.loadConsumptionAccounts() : Promise.resolve([]),
        this.canCostCenter ? loadDimensionOptions(this.dimensions) : Promise.resolve(null)
      ]);
      this.choices.set({
        state: 'ready',
        branches: branches.filter((branch) => branch.active).map((branch) => ({ value: branch.id, code: branch.code, label: branch.name })),
        products,
        suppliers: supplierOptions(suppliers),
        accounts,
        costCenters: [...(dimensions?.['cost-centers'] ?? [])]
      });
    } catch (error) {
      this.choices.set({ state: 'error', error: toApiError(error) });
    }
  }

  /** The active goods (UC-INV-001, `product.read`), every page. */
  private async loadProducts(): Promise<ProductResponse[]> {
    const products: ProductResponse[] = [];
    for (let page = 1; ; page++) {
      const answer = await firstValueFrom(
        this.api.listProducts({ query: { kind: ['PRODUCTO'], active: true, sort: 'code', page, size: MAX_PAGE_SIZE } })
      );
      products.push(...answer.items);
      if (!answer.page.hasNext) return products;
    }
  }

  /**
   * The consumption accounts (BR-INV-032): active posting accounts of the expense family (UC-COA-006, `account.read`). The API also
   * refuses one a system role, a subledger group, a bank or an item names; those come back as its refusal.
   */
  private async loadConsumptionAccounts(): Promise<ComboOption[]> {
    const options: ComboOption[] = [];
    for (let page = 1; ; page++) {
      const answer = await firstValueFrom(this.coa.listAccounts({ query: { family: ['EXPENSE'], page, size: MAX_PAGE_SIZE } }));
      for (const account of answer.items) {
        if (account.role === 'POSTING' && account.status === 'ACTIVE')
          options.push({ value: account.id, code: account.code, label: account.name });
      }
      if (!answer.page.hasNext) return options;
    }
  }

  protected choiceList(name: 'branches' | 'suppliers' | 'accounts' | 'costCenters'): ComboOption[] {
    const choices = this.choices();
    return choices.state === 'ready' ? choices[name] : [];
  }

  /** The reason's extra is required, the others are cleared (the API refuses an extra the reason does not take). */
  private reasonChanged(reason: AdjustmentReason | null): void {
    const extra = reason ? REASON_RULES[reason].extra : null;
    const set = (control: AbstractControl, needed: boolean, max?: number) => {
      control.setValidators(needed ? [Validators.required, ...(max ? [Validators.maxLength(max)] : [])] : null);
      if (!needed) control.reset(control instanceof FormControl && typeof control.value === 'string' ? '' : null, { emitEvent: false });
      control.updateValueAndValidity({ emitEvent: false });
    };
    set(this.supplierId, extra === 'supplier');
    set(this.countReference, extra === 'countReference', COUNT_REFERENCE_LENGTH);
    set(this.consumptionAccountId, extra === 'consumptionAccount');
    for (const [i, row] of this.lines.controls.entries()) {
      const direction = row.controls.direction;
      direction.setValidators(reason === 'CAMBIO_PROVEEDOR' ? Validators.required : null);
      if (reason !== 'CAMBIO_PROVEEDOR') direction.setValue(null, { emitEvent: false });
      direction.updateValueAndValidity({ emitEvent: false });
      this.lineChanged(i);
    }
  }

  protected addLine(): void {
    if (this.lines.length >= MAX_LINES) return;
    const row = newLine();
    if (this.exchange()) row.controls.direction.setValidators(Validators.required);
    this.lines.push(row);
    this.watchLine(row);
  }

  protected removeLine(index: number): void {
    if (this.lines.length > 1) this.lines.removeAt(index);
  }

  private watchLine(row: Line): void {
    const changed = () => this.lineChanged(this.lines.controls.indexOf(row));
    row.controls.productId.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe(() => {
      const id = row.controls.productId.value;
      if (id) void this.loadStock(id).then(changed);
      changed();
    });
    row.controls.direction.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe(changed);
    row.controls.quantity.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe(changed);
  }

  /** UC-INV-002: a product's stock at every branch, read once per product. */
  private async loadStock(productId: string): Promise<void> {
    if (this.stock().has(productId) && this.stock().get(productId) !== 'error') return;
    this.stock.update((map) => new Map(map).set(productId, 'loading'));
    try {
      const product = await firstValueFrom(this.api.getProduct({ path: { id: productId } }));
      this.stock.update((map) => new Map(map).set(productId, product.stock ?? []));
    } catch {
      this.stock.update((map) => new Map(map).set(productId, 'error'));
    }
  }

  /** A line's direction now (the reason's, or the one chosen for an exchange). */
  protected direction(row: Line): AdjustmentDirection | null {
    this.lineChanges();
    return lineDirection(this.chosenReason(), row.controls.direction.value as AdjustmentDirection | null);
  }

  protected takesValue(row: Line): boolean {
    return takesValue(this.direction(row));
  }

  /** The product's row at the chosen branch: its quantity (0 when it never moved there) and average; null while unknown. */
  private branchStock(row: Line): { quantity: number; averageCost: number | null } | 'loading' | 'error' | null {
    const branch = this.branchValue();
    const product = row.controls.productId.value;
    if (!branch || !product) return null;
    const rows = this.stock().get(product);
    if (rows === undefined || rows === 'loading') return 'loading';
    if (rows === 'error') return 'error';
    const at = rows.find((item) => item.branch.id === branch);
    return { quantity: at?.quantity ?? 0, averageCost: at?.averageCost ?? null };
  }

  /** The line's stock at the branch in words (UC-INV-032 step 1: the form shows each exit's stock). */
  protected availableText(row: Line): string {
    this.lineChanges();
    const stock = this.branchStock(row);
    if (stock === null) return '—';
    if (stock === 'loading') return this.t('adjustmentForm.availableLoading');
    if (stock === 'error') return this.t('adjustmentForm.availableUnknown');
    const unit = this.units().get(row.controls.productId.value ?? '') ?? '';
    return `${formatQuantity(stock.quantity)} ${unit}`.trim();
  }

  /**
   * After a change of a line, the branch or the reason: an exit above the branch's stock is refused next to its quantity (BR-INV-002);
   * an exit loses its value; an entry's empty value is pre-filled at the average for `stock_cost.read` (UC-INV-032 step 1).
   */
  private lineChanged(index: number): void {
    const row = this.lines.at(index);
    if (!row) return;
    const direction = lineDirection(this.chosenReason(), row.controls.direction.value as AdjustmentDirection | null);
    const value = row.controls.value;
    if (!takesValue(direction) && value.value !== null) value.setValue(null, { emitEvent: false });
    const stock = this.branchStock(row);
    const quantity = parseQuantity(row.controls.quantity.value);
    if (takesValue(direction) && this.canCosts && value.pristine && typeof stock === 'object' && stock !== null) {
      value.setValue(valueAt(stock.averageCost, quantity), { emitEvent: false });
    }
    const control = row.controls.quantity;
    if (control.errors?.['server']?.key === 'inventory.adjustmentForm.aboveAvailable') {
      control.setErrors(null);
      control.updateValueAndValidity({ emitEvent: false });
    }
    if (
      direction === 'SALIDA' &&
      typeof stock === 'object' &&
      stock !== null &&
      quantity !== null &&
      !control.invalid &&
      quantity > stock.quantity
    ) {
      control.setErrors({
        server: { key: 'inventory.adjustmentForm.aboveAvailable', params: { available: formatQuantity(stock.quantity) } }
      });
      control.markAsTouched();
    }
  }

  protected back(): void {
    if (!this.saving()) void this.router.navigate(['/inventario/ajustes']);
  }

  /** "Solicitar": checks the form, then sends the request with the page's `Idempotency-Key`. */
  protected async save(): Promise<void> {
    if (this.saving()) return;
    this.failure.set(null);
    // A refusal's marks (set by `refused`) are cleared first: each control is checked again by its own validators, then the stock.
    for (const control of [...Object.values(this.header.controls), ...this.lines.controls.flatMap((row) => Object.values(row.controls))]) {
      control.updateValueAndValidity({ emitEvent: false });
    }
    this.header.markAllAsTouched();
    this.lines.markAllAsTouched();
    this.lines.controls.forEach((_, i) => this.lineChanged(i));
    const directions = this.lines.controls.map((row) => this.direction(row));
    if (this.header.invalid || this.lines.invalid) {
      this.failure.set({ key: 'inventory.adjustmentForm.invalid', params: {} });
      return;
    }
    if (exchangeIncomplete(this.chosenReason(), directions)) {
      this.failure.set({ key: 'inventory.adjustmentForm.exchangeIncomplete', params: {} });
      return;
    }
    const body = requestBody(
      {
        branchId: this.branchId.value,
        reason: this.chosenReason(),
        supplierId: this.supplierId.value,
        countReference: this.countReference.value,
        consumptionAccountId: this.consumptionAccountId.value,
        costCenterId: this.costCenterId.value,
        notes: this.notes.value
      },
      this.lines.controls.map((row) => ({
        productId: row.controls.productId.value,
        direction: row.controls.direction.value as AdjustmentDirection | null,
        quantity: parseQuantity(row.controls.quantity.value),
        value: row.controls.value.value
      }))
    );
    this.saving.set(true);
    try {
      const saved = await firstValueFrom(this.api.createStockAdjustment({ header: { 'Idempotency-Key': this.key.current() } }, body));
      this.key.renew();
      this.toast.success('inventory.adjustmentForm.requested', { number: saved.number });
      void this.router.navigate(['/inventario/ajustes', saved.id]);
    } catch (error) {
      this.refused(toApiError(error));
    } finally {
      this.saving.set(false);
    }
  }

  /** A refusal: field errors under their fields (a line's on its row), a line a code names on that line, the rest above the button. */
  private refused(error: ApiError): void {
    const onLine = (line: number, field: string, failure: Failure) => {
      const control = this.lines.at(line)?.get(field === '' ? 'productId' : field);
      if (control) {
        control.setErrors({ server: failure });
        control.markAsTouched();
      }
    };
    for (const item of error.fieldErrors) {
      const { line, field } = linePath(item.field);
      const failure = { key: fieldErrorKey(item.code), params: { ...item.params } };
      if (line !== null) onLine(line, field, failure);
      else {
        const control = this.header.get(field);
        if (control) {
          control.setErrors({ server: failure });
          control.markAsTouched();
        }
      }
    }
    const params: Record<string, unknown> = { ...error.params };
    let key = errorKey(error.code);
    if (error.fieldErrors.length > 0) {
      key = 'inventory.adjustmentForm.invalid';
      // An error on `lines` itself (an exchange without both sides, or the count) has no field of its own: said here.
      const own = error.fieldErrors.find((item) => item.field === 'lines');
      if (own) key = fieldErrorKey(own.code);
    } else if (error.code === 'INV_PRODUCT_NOT_FOR_CONSUMPTION' && typeof params['line'] === 'number') {
      onLine(params['line'] - 1, 'productId', { key, params });
    } else if (error.code === 'INV_INSUFFICIENT_STOCK') {
      // E6: the stock changed since the form read it; said on the line of that product, with the figures.
      const available = formatQuantity(Number(params['available'] ?? 0));
      const line = this.lineOfCode(String(params['product'] ?? ''));
      if (line !== null) onLine(line, 'quantity', { key: 'inventory.adjustmentForm.aboveAvailable', params: { available } });
      key = 'inventory.adjustmentForm.insufficient';
      params['available'] = available;
      params['requested'] = formatQuantity(Number(params['requested'] ?? 0));
    }
    this.failure.set({ key, params });
  }

  private lineOfCode(code: string): number | null {
    const choices = this.choices();
    if (choices.state !== 'ready') return null;
    const product = choices.products.find((item) => item.code === code);
    const index = product ? this.lines.controls.findIndex((row) => row.controls.productId.value === product.id) : -1;
    return index >= 0 ? index : null;
  }

  private t(key: string, params?: Record<string, unknown>): string {
    return this.translate.instant(`inventory.${key}`, params) as string;
  }
}
