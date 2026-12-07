import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { type AbstractControl, FormControl, FormGroup, ReactiveFormsModule, type ValidationErrors, Validators } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { BranchRef, TransferResponse } from '@bba/api';
import { InvApi } from '@bba/api/inv';
import { IdempotencyKey, errorKey, fieldErrorKey, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  type ComboOption,
  ComboboxComponent,
  FieldComponent,
  type SelectOption,
  SelectComponent,
  formatQuantity
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { MAX_QUANTITY, parseQuantity } from '../inventory-rules';
import { MAX_PAGE_SIZE } from '../shared/all-pages';

export interface TransferDialogData {
  /** The company's branches, from the stock answer (the requester may hold no `dimension.read`). */
  readonly branches: readonly BranchRef[];
}

interface Picked {
  readonly id: string;
  readonly code: string;
  readonly unit: string;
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

/**
 * "Nuevo traslado" (UC-INV-009): origin, destination (another branch), an active product of kind PRODUCTO, and the quantity. The
 * dialog shows the origin's current stock of the product and refuses a quantity above it, as the API does (BR-INV-002); the stock
 * moves only when someone else authorises the request (UC-INV-010). One `Idempotency-Key` for the dialog's life. Closes with the
 * new transfer.
 */
@Component({
  selector: 'bba-transfer-dialog',
  imports: [
    MatDialogTitle,
    MatDialogContent,
    MatDialogActions,
    MatIcon,
    ReactiveFormsModule,
    BannerComponent,
    ButtonComponent,
    FieldComponent,
    SelectComponent,
    ComboboxComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ 'inventory.transfer.title' | translate }}</h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        <div class="form-stack">
          <p class="text-secondary">{{ 'inventory.transfer.note' | translate }}</p>
          <div class="grid">
            <bba-select
              data-testid="origin"
              [label]="'inventory.transfer.origin' | translate"
              [control]="form.controls.originBranchId"
              [options]="branchOptions"
            />
            <bba-select
              data-testid="destination"
              [label]="'inventory.transfer.destination' | translate"
              [control]="form.controls.destinationBranchId"
              [options]="branchOptions"
            />
          </div>
          <bba-combobox
            data-testid="product"
            name="product"
            [label]="'inventory.transfer.product' | translate"
            [control]="form.controls.productId"
            [options]="products()"
            [hint]="productsHint()"
          />
          <bba-field
            [label]="'inventory.transfer.quantity' | translate"
            [control]="form.controls.quantity"
            inputMode="decimal"
            name="quantity"
          />
          @switch (available().state) {
            @case ('loading') {
              <p class="text-secondary available" role="status">{{ 'inventory.transfer.availableLoading' | translate }}</p>
            }
            @case ('ready') {
              <bba-banner tone="info" data-testid="available">
                {{
                  'inventory.transfer.available'
                    | translate: { branch: originName(), quantity: quantity($any(available()).quantity), unit: picked()?.unit ?? '' }
                }}
              </bba-banner>
            }
            @case ('error') {
              <p class="text-secondary available" role="status">{{ 'inventory.transfer.availableUnknown' | translate }}</p>
            }
          }
        </div>
        @if (failure(); as failure) {
          <div class="form-error" role="alert">
            <mat-icon aria-hidden="true">error</mat-icon>
            <span>{{ failure.key | translate: failure.params }}</span>
          </div>
        }
      </mat-dialog-content>
      <mat-dialog-actions align="end">
        <bba-button variant="text" [label]="'inventory.dialog.cancel' | translate" [disabled]="saving()" (clicked)="cancel()" />
        <bba-button
          type="submit"
          variant="filled"
          icon="send"
          data-testid="request-transfer"
          [label]="'inventory.transfer.submit' | translate"
          [loading]="saving()"
        />
      </mat-dialog-actions>
    </form>
  `,
  styles: `
    form {
      display: contents;
    }
    .grid {
      display: grid;
      grid-template-columns: repeat(auto-fill, minmax(12rem, 1fr));
      gap: var(--space-3) var(--space-4);
    }
    .available {
      margin: 0;
    }
    .form-error {
      margin-top: var(--space-4);
    }
  `
})
export class TransferDialog implements OnInit {
  private readonly data = inject<TransferDialogData>(MAT_DIALOG_DATA);
  private readonly dialogRef = inject<MatDialogRef<TransferDialog, TransferResponse>>(MatDialogRef);
  private readonly api = inject(InvApi);
  private readonly translate = inject(TranslateService);
  private readonly destroy = inject(DestroyRef);
  private readonly key = new IdempotencyKey();

  protected readonly branchOptions: SelectOption[] = this.data.branches
    .filter((branch) => branch.active)
    .map((branch) => ({ value: branch.id, label: `${branch.code} ${branch.name}` }));
  protected readonly form = new FormGroup({
    originBranchId: new FormControl<string | null>(null, { validators: [Validators.required] }),
    destinationBranchId: new FormControl<string | null>(null, { validators: [Validators.required] }),
    productId: new FormControl<string | null>(null, { validators: [Validators.required] }),
    quantity: new FormControl('', { nonNullable: true, validators: [Validators.required, positiveQuantity] })
  });
  protected readonly products = signal<ComboOption[]>([]);
  private readonly productUnits = new Map<string, Picked>();
  protected readonly productsHint = signal<string | null>(null);
  protected readonly picked = signal<Picked | null>(null);
  private readonly origin = signal<string | null>(null);
  protected readonly available = signal<
    { state: 'idle' } | { state: 'loading' } | { state: 'error' } | { state: 'ready'; quantity: number }
  >({
    state: 'idle'
  });
  protected readonly originName = computed(() => this.branchOptions.find((option) => option.value === this.origin())?.label ?? '');
  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);
  private availableGeneration = 0;

  ngOnInit(): void {
    const { originBranchId, destinationBranchId, productId, quantity } = this.form.controls;
    originBranchId.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => {
      this.origin.set(value);
      this.checkDestination();
      void this.loadAvailable();
    });
    destinationBranchId.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe(() => this.checkDestination());
    productId.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => {
      this.picked.set(value ? (this.productUnits.get(value) ?? null) : null);
      void this.loadAvailable();
    });
    quantity.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe(() => this.checkAvailable());
    void this.loadProducts();
  }

  protected quantity(thousandths: number): string {
    return formatQuantity(thousandths);
  }

  protected cancel(): void {
    if (!this.saving()) this.dialogRef.close();
  }

  protected async save(): Promise<void> {
    if (this.saving()) return;
    this.form.markAllAsTouched();
    this.checkDestination();
    this.checkAvailable();
    if (this.form.invalid) return;
    const v = this.form.getRawValue();
    this.saving.set(true);
    this.failure.set(null);
    this.dialogRef.disableClose = true;
    try {
      const saved = await firstValueFrom(
        this.api.createStockTransfer(
          { header: { 'Idempotency-Key': this.key.current() } },
          {
            originBranchId: v.originBranchId!,
            destinationBranchId: v.destinationBranchId!,
            productId: v.productId!,
            quantity: parseQuantity(v.quantity)!
          }
        )
      );
      this.dialogRef.close(saved);
    } catch (error) {
      const failure = toApiError(error);
      if (failure.code === 'INV_INSUFFICIENT_STOCK') {
        // UC-INV-009 E4: the stock changed since the dialog read it; the available quantity is said next to the field.
        const available = Number(failure.params['available'] ?? 0);
        this.available.set({ state: 'ready', quantity: available });
        this.checkAvailable();
        this.failure.set({ key: 'inventory.transfer.insufficient', params: { available: formatQuantity(available) } });
      } else if (failure.fieldErrors.length > 0) {
        for (const field of failure.fieldErrors) {
          const control = this.form.get(field.field);
          control?.setErrors({ server: { key: fieldErrorKey(field.code), params: field.params } });
          control?.markAsTouched();
        }
        const first = failure.fieldErrors[0];
        this.failure.set({ key: fieldErrorKey(first.code), params: first.params });
      } else {
        this.failure.set({ key: errorKey(failure.code), params: failure.params });
      }
      this.saving.set(false);
      this.dialogRef.disableClose = false;
    }
  }

  /** The destination is another branch (UC-INV-009 E2: the prototype's "Origen y destino deben ser distintos"). */
  private checkDestination(): void {
    const { originBranchId, destinationBranchId } = this.form.controls;
    const same = !!originBranchId.value && originBranchId.value === destinationBranchId.value;
    const errors = { ...(destinationBranchId.errors ?? {}) };
    delete errors['server'];
    if (same) errors['server'] = { key: 'inventory.transfer.sameBranch', params: {} };
    destinationBranchId.setErrors(Object.keys(errors).length ? errors : null);
    if (same) destinationBranchId.markAsTouched();
  }

  /** A quantity above the origin's stock is refused here as the API would (BR-INV-002). */
  private checkAvailable(): void {
    const control = this.form.controls.quantity;
    const available = this.available();
    const value = parseQuantity(control.value);
    if (available.state !== 'ready' || value === null || control.hasError('required')) return;
    if (control.errors?.['server']?.key === 'inventory.transfer.quantityInvalid') return;
    control.setErrors(
      value > available.quantity
        ? { server: { key: 'inventory.transfer.aboveAvailable', params: { available: formatQuantity(available.quantity) } } }
        : null
    );
  }

  /** UC-INV-002: the origin's stock of the product is its row in the product's stock table, 0 when it never moved there. */
  private async loadAvailable(): Promise<void> {
    const origin = this.origin();
    const product = this.form.controls.productId.value;
    const generation = ++this.availableGeneration;
    if (!origin || !product) {
      this.available.set({ state: 'idle' });
      return;
    }
    this.available.set({ state: 'loading' });
    try {
      const answer = await firstValueFrom(this.api.getProduct({ path: { id: product } }));
      if (generation !== this.availableGeneration) return;
      this.available.set({ state: 'ready', quantity: answer.stock?.find((row) => row.branch.id === origin)?.quantity ?? 0 });
      this.checkAvailable();
    } catch {
      if (generation === this.availableGeneration) this.available.set({ state: 'error' });
    }
  }

  /** The active products of kind PRODUCTO (BR-INV-003, BR-INV-010), every page. */
  private async loadProducts(): Promise<void> {
    try {
      const options: ComboOption[] = [];
      for (let page = 1; ; page++) {
        const answer = await firstValueFrom(
          this.api.listProducts({ query: { kind: ['PRODUCTO'], active: true, sort: 'code', page, size: MAX_PAGE_SIZE } })
        );
        for (const product of answer.items) {
          options.push({ value: product.id, code: product.code, label: product.name });
          this.productUnits.set(product.id, { id: product.id, code: product.code, unit: product.unit });
        }
        if (!answer.page.hasNext) break;
      }
      this.products.set(options);
      if (options.length === 0) this.productsHint.set(this.translate.instant('inventory.transfer.noProducts') as string);
    } catch (error) {
      this.failure.set({ key: errorKey(toApiError(error).code), params: {} });
    }
  }
}
