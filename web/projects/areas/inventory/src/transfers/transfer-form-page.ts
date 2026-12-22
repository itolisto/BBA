import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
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
import { InvApi } from '@bba/api/inv';
import { type ApiError, IdempotencyKey, errorKey, fieldErrorKey, toApiError } from '@bba/core';
import {
  ButtonComponent,
  type ComboOption,
  ComboboxComponent,
  ErrorStateComponent,
  FieldComponent,
  PageHeaderComponent,
  type SelectOption,
  SelectComponent,
  SpinnerComponent,
  ToastService,
  formatQuantity
} from '@bba/ui';
import { loadBranches } from '@bba/widgets';
import { TranslatePipe } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { MAX_QUANTITY, parseQuantity } from '../inventory-rules';
import { linePath } from '../openings/opening-rules';
import { MAX_PAGE_SIZE } from '../shared/all-pages';
import { MAX_LINES, repeatedProducts, transferBody } from './transfer-rules';

interface Product {
  readonly id: string;
  readonly code: string;
  readonly name: string;
  readonly unit: string;
}

type Choices =
  { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; branches: SelectOption[]; products: Product[] };

interface Failure {
  readonly key: string;
  readonly params: Record<string, unknown>;
}

/** A quantity above zero, typed with at most three decimals. */
function positiveQuantity(control: AbstractControl<string>): ValidationErrors | null {
  const text = control.value.trim();
  if (text === '') return null;
  const value = parseQuantity(text);
  return value === null || value === 0 || value > MAX_QUANTITY
    ? { server: { key: 'inventory.transfer.quantityInvalid', params: {} } }
    : null;
}

function newLine() {
  return new FormGroup({
    productId: new FormControl<string | null>(null, { validators: [Validators.required] }),
    quantity: new FormControl('', { nonNullable: true, validators: [Validators.required, positiveQuantity] })
  });
}

type Line = ReturnType<typeof newLine>;

/**
 * "Nuevo traslado" (UC-INV-009, BR-INV-043): the origin and the destination (another branch) and 1 to 100 lines, each an active
 * product of kind PRODUCTO (once) and a quantity. Each line shows the origin's stock of its product and refuses a quantity above
 * it, as the API does (BR-INV-002); the stock moves only when someone else authorises the request (UC-INV-010). One
 * `Idempotency-Key` for the form's life; it opens the new transfer's page. The navy workspace of ADR-0024.
 */
@Component({
  selector: 'bba-transfer-form-page',
  host: { class: 'navy-workspace' },
  imports: [
    ReactiveFormsModule,
    MatIcon,
    PageHeaderComponent,
    ButtonComponent,
    ComboboxComponent,
    FieldComponent,
    SelectComponent,
    SpinnerComponent,
    ErrorStateComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-page-header [title]="'inventory.transfer.title' | translate" [subtitle]="'inventory.transfer.note' | translate">
      <div actions>
        <bba-button variant="text" icon="arrow_back" [label]="'inventory.transferForm.back' | translate" (clicked)="back()" />
      </div>
    </bba-page-header>

    @switch (choices().state) {
      @case ('loading') {
        <bba-spinner [label]="'inventory.transferForm.loading' | translate" />
      }
      @case ('error') {
        <bba-error-state [error]="$any(choices()).error" (retry)="start()" />
      }
      @default {
        <form class="form-stack" [formGroup]="header" (ngSubmit)="save()" novalidate>
          <div class="form-row">
            <bba-select
              class="branch"
              data-testid="origin"
              [label]="'inventory.transfer.origin' | translate"
              [control]="origin"
              [options]="branchOptions()"
            />
            <bba-select
              class="branch"
              data-testid="destination"
              [label]="'inventory.transfer.destination' | translate"
              [control]="destination"
              [options]="branchOptions()"
            />
          </div>

          <div class="table-wrap">
            <table class="data-table lines" data-testid="transfer-form-lines">
              <caption class="sr-only">
                {{
                  'inventory.transferPage.lines' | translate
                }}
              </caption>
              <thead>
                <tr>
                  <th scope="col" class="num col-no">#</th>
                  <th scope="col" class="col-item">{{ 'inventory.transfer.product' | translate }}</th>
                  <th scope="col" class="num col-available">{{ 'inventory.transferForm.available' | translate }}</th>
                  <th scope="col" class="num col-quantity">{{ 'inventory.transfer.quantity' | translate }}</th>
                  <th scope="col" class="actions col-actions cell-nowrap">
                    <span class="sr-only">{{ 'inventory.transferForm.lineActions' | translate }}</span>
                  </th>
                </tr>
              </thead>
              <tbody>
                @for (row of lines.controls; track row; let index = $index) {
                  <tr data-testid="transfer-form-line" [attr.data-line]="index + 1">
                    <td class="num line-no">{{ index + 1 }}</td>
                    <td>
                      <bba-combobox
                        data-testid="line-product"
                        [label]="'inventory.transfer.product' | translate"
                        [control]="row.controls.productId"
                        [options]="productOptions()"
                      />
                    </td>
                    <td class="num text-cell" data-testid="line-available">{{ availableText(row) }}</td>
                    <td>
                      <bba-field
                        data-testid="line-quantity"
                        [label]="'inventory.transfer.quantity' | translate"
                        [control]="row.controls.quantity"
                        inputMode="decimal"
                      />
                    </td>
                    <td class="actions">
                      <bba-button
                        variant="icon"
                        icon="close"
                        data-testid="remove-line"
                        [ariaLabel]="'inventory.transferForm.removeLine' | translate: { line: index + 1 }"
                        [disabled]="lines.length <= 1"
                        (clicked)="removeLine(index)"
                      />
                    </td>
                  </tr>
                }
              </tbody>
            </table>
          </div>
          <div>
            <bba-button
              variant="text"
              icon="add"
              data-testid="add-line"
              [label]="'inventory.transferForm.addLine' | translate"
              [disabled]="lines.length >= maxLines"
              (clicked)="addLine()"
            />
          </div>

          @if (failure(); as failed) {
            <div class="form-error" role="alert" data-testid="form-error">
              <mat-icon aria-hidden="true">error</mat-icon>
              <span>{{ failed.key | translate: failed.params }}</span>
            </div>
          }

          <div class="submit">
            <bba-button variant="text" [label]="'inventory.dialog.cancel' | translate" [disabled]="saving()" (clicked)="back()" />
            <bba-button
              variant="filled"
              type="submit"
              icon="send"
              data-testid="request-transfer"
              [label]="'inventory.transfer.submit' | translate"
              [loading]="saving()"
            />
          </div>
        </form>
      }
    }
  `,
  styles: `
    :host {
      display: flex;
      flex-direction: column;
      gap: var(--space-4);
    }
    .form-row {
      flex-wrap: wrap;
    }
    // Wide enough for the longest branch name, as on the price batch's selects (INVENTORY-10); they wrap to the next row when it is full.
    .branch {
      flex: 1 1 20rem;
      min-width: 16rem;
      max-width: 28rem;
    }
    .lines td {
      vertical-align: top;
    }
    .lines {
      // Fixed columns: the inputs share the width instead of pushing the table wider than the page; narrow screens scroll the table.
      table-layout: fixed;
      min-width: 40rem;
    }
    .lines .col-no {
      width: 3rem;
    }
    .lines .col-item {
      width: 45%;
    }
    .lines .col-available,
    .lines .col-quantity {
      width: 20%;
    }
    .lines .col-actions {
      width: 4rem;
    }
    .line-no,
    .text-cell {
      padding-top: var(--space-4);
    }
    .text-cell {
      font-variant-numeric: tabular-nums;
    }
    .submit {
      display: flex;
      justify-content: flex-end;
      flex-wrap: wrap;
      gap: var(--space-2);
    }
  `
})
export class TransferFormPage implements OnInit {
  private readonly api = inject(InvApi);
  private readonly router = inject(Router);
  private readonly toast = inject(ToastService);
  private readonly destroy = inject(DestroyRef);
  private readonly key = new IdempotencyKey();

  protected readonly maxLines = MAX_LINES;
  protected readonly origin = new FormControl<string | null>(null, { validators: [Validators.required] });
  protected readonly destination = new FormControl<string | null>(null, { validators: [Validators.required] });
  protected readonly lines = new FormArray<Line>([newLine()]);
  protected readonly header = new FormGroup({ originBranchId: this.origin, destinationBranchId: this.destination, lines: this.lines });

  protected readonly choices = signal<Choices>({ state: 'loading' });
  protected readonly saving = signal(false);
  protected readonly failure = signal<Failure | null>(null);
  /** The origin's stock of each product asked so far: `loading`, `error` or the quantity (UC-INV-002). */
  private readonly stock = signal<ReadonlyMap<string, number | 'loading' | 'error'>>(new Map());
  private stockGeneration = 0;

  protected readonly branchOptions = computed<SelectOption[]>(() => {
    const choices = this.choices();
    return choices.state === 'ready' ? choices.branches : [];
  });
  protected readonly productOptions = computed<ComboOption[]>(() => {
    const choices = this.choices();
    return choices.state === 'ready'
      ? choices.products.map((product) => ({ value: product.id, code: product.code, label: `${product.name} (${product.unit})` }))
      : [];
  });

  ngOnInit(): void {
    this.origin.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe(() => {
      this.checkDestination();
      this.stockGeneration++;
      this.stock.set(new Map());
      for (const row of this.lines.controls) void this.loadStock(row.controls.productId.value);
    });
    this.destination.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe(() => this.checkDestination());
    this.watch(this.lines.at(0));
    void this.start();
  }

  protected async start(): Promise<void> {
    this.choices.set({ state: 'loading' });
    try {
      const branches = (await loadBranches(this.api))
        .filter((branch) => branch.active)
        .map((branch) => ({ value: branch.id, label: `${branch.code} ${branch.name}` }));
      const products: Product[] = [];
      for (let page = 1; ; page++) {
        const answer = await firstValueFrom(
          this.api.listProducts({ query: { kind: ['PRODUCTO'], active: true, sort: 'code', page, size: MAX_PAGE_SIZE } })
        );
        for (const product of answer.items) products.push({ id: product.id, code: product.code, name: product.name, unit: product.unit });
        if (!answer.page.hasNext) break;
      }
      this.choices.set({ state: 'ready', branches, products });
    } catch (error) {
      this.choices.set({ state: 'error', error: toApiError(error) });
    }
  }

  protected addLine(): void {
    if (this.lines.length >= MAX_LINES) return;
    const row = newLine();
    this.watch(row);
    this.lines.push(row);
  }

  protected removeLine(index: number): void {
    if (this.lines.length > 1) this.lines.removeAt(index);
  }

  protected back(): void {
    if (!this.saving()) void this.router.navigate(['/inventario/traslados']);
  }

  protected availableText(row: Line): string {
    const product = row.controls.productId.value;
    if (!this.origin.value || !product) return '';
    const known = this.stock().get(product);
    if (known === undefined || known === 'loading') return '…';
    if (known === 'error') return '—';
    return `${formatQuantity(known)} ${this.unitOf(product)}`;
  }

  protected async save(): Promise<void> {
    if (this.saving()) return;
    this.failure.set(null);
    this.header.markAllAsTouched();
    this.checkDestination();
    this.markRepeated();
    for (const row of this.lines.controls) this.checkAvailable(row);
    if (this.header.invalid) {
      this.failure.set({ key: 'inventory.transferForm.invalid', params: {} });
      return;
    }
    this.saving.set(true);
    try {
      const saved = await firstValueFrom(
        this.api.createStockTransfer(
          { header: { 'Idempotency-Key': this.key.current() } },
          transferBody(
            { originBranchId: this.origin.value, destinationBranchId: this.destination.value },
            this.lines.controls.map((row) => ({
              productId: row.controls.productId.value,
              quantity: parseQuantity(row.controls.quantity.value)
            }))
          )
        )
      );
      this.toast.success('inventory.transfers.done.created', { number: saved.number });
      await this.router.navigate(['/inventario/traslados', saved.id]);
    } catch (error) {
      this.fail(toApiError(error));
      this.saving.set(false);
    }
  }

  /** Each line watches its product (its stock at the origin) and its quantity (against that stock). */
  private watch(row: Line): void {
    row.controls.productId.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => {
      void this.loadStock(value);
      this.markRepeated();
      this.checkAvailable(row);
    });
    row.controls.quantity.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe(() => this.checkAvailable(row));
  }

  /** The destination is another branch (UC-INV-009 E2). */
  private checkDestination(): void {
    const same = !!this.origin.value && this.origin.value === this.destination.value;
    const errors = { ...(this.destination.errors ?? {}) };
    delete errors['server'];
    if (same) errors['server'] = { key: 'inventory.transfer.sameBranch', params: {} };
    this.destination.setErrors(Object.keys(errors).length ? errors : null);
    if (same) this.destination.markAsTouched();
  }

  /** BR-INV-043: a product once; the form says it on the later line before the API does. */
  private markRepeated(): void {
    const repeated = repeatedProducts(this.lines.controls.map((row) => row.controls.productId.value));
    this.lines.controls.forEach((row, index) => {
      const control = row.controls.productId;
      const errors = { ...(control.errors ?? {}) };
      delete errors['server'];
      if (repeated.has(index)) errors['server'] = { key: 'inventory.transferForm.repeated', params: {} };
      control.setErrors(Object.keys(errors).length ? errors : null);
      if (repeated.has(index)) control.markAsTouched();
    });
  }

  /** A quantity above the origin's stock is refused here as the API would (BR-INV-002). */
  private checkAvailable(row: Line): void {
    const control = row.controls.quantity;
    const product = row.controls.productId.value;
    const known = product ? this.stock().get(product) : undefined;
    const value = parseQuantity(control.value);
    if (typeof known !== 'number' || value === null || control.hasError('required')) return;
    if (control.errors?.['server']?.key === 'inventory.transfer.quantityInvalid') return;
    control.setErrors(
      value > known ? { server: { key: 'inventory.transfer.aboveAvailable', params: { available: formatQuantity(known) } } } : null
    );
  }

  /** UC-INV-002: the origin's stock of the product is its row in the product's stock table, 0 when it never moved there. */
  private async loadStock(product: string | null): Promise<void> {
    const origin = this.origin.value;
    if (!origin || !product || this.stock().has(product)) return;
    const generation = this.stockGeneration;
    this.stock.update((map) => new Map(map).set(product, 'loading'));
    let answer: number | 'error';
    try {
      const found = await firstValueFrom(this.api.getProduct({ path: { id: product } }));
      answer = found.stock?.find((row) => row.branch.id === origin)?.quantity ?? 0;
    } catch {
      answer = 'error';
    }
    if (generation !== this.stockGeneration) return;
    this.stock.update((map) => new Map(map).set(product, answer));
    for (const row of this.lines.controls) if (row.controls.productId.value === product) this.checkAvailable(row);
  }

  private unitOf(product: string): string {
    const choices = this.choices();
    return choices.state === 'ready' ? (choices.products.find((item) => item.id === product)?.unit ?? '') : '';
  }

  private fail(failure: ApiError): void {
    if (failure.code === 'INV_INSUFFICIENT_STOCK') {
      // UC-INV-009 E4: the stock changed since the line was read; the first short line is named with its figures.
      const code = String(failure.params['product'] ?? '');
      const available = Number(failure.params['available'] ?? 0);
      const row = this.lines.controls.find((line) => this.productCode(line.controls.productId.value) === code);
      if (row) {
        this.stock.update((map) => new Map(map).set(row.controls.productId.value!, available));
        this.checkAvailable(row);
        row.controls.quantity.markAsTouched();
      }
      this.failure.set({ key: 'inventory.transferForm.insufficient', params: { product: code, available: formatQuantity(available) } });
      return;
    }
    if (failure.fieldErrors.length > 0) {
      for (const item of failure.fieldErrors) {
        const { line, field } = linePath(item.field);
        const server = { server: { key: fieldErrorKey(item.code), params: { ...item.params } } };
        const control = line !== null ? this.lines.at(line)?.get(field) : this.header.get(field);
        control?.setErrors(server);
        control?.markAsTouched();
      }
      const first = failure.fieldErrors[0];
      this.failure.set({ key: fieldErrorKey(first.code), params: { ...first.params } });
      return;
    }
    this.failure.set({ key: errorKey(failure.code), params: failure.params });
  }

  private productCode(id: string | null): string {
    const choices = this.choices();
    return choices.state === 'ready' ? (choices.products.find((item) => item.id === id)?.code ?? '') : '';
  }
}
