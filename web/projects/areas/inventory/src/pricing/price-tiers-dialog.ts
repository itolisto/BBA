import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, inject, signal } from '@angular/core';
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
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { PricedProduct, ProductResponse } from '@bba/api';
import { InvApi } from '@bba/api/inv';
import { type ApiError, errorKey, fieldErrorKey, toApiError } from '@bba/core';
import { ButtonComponent, ErrorStateComponent, FieldComponent, MoneyInputComponent, SpinnerComponent } from '@bba/ui';
import { TranslatePipe } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { MAX_QUANTITY, MAX_TIERS, type TierDraft, parseQuantity, quantityText, readTiers } from '../inventory-rules';
import { BelowCostNotice } from './below-cost-notice';
import { type BelowCostRow, REASON_MAX, REASON_MIN, belowCostRows, reasonLength } from './pricing-rules';

export interface PriceTiersDialogData {
  /** The product of the price list's row; the dialog reads its tiers and version itself (UC-INV-002). */
  readonly product: PricedProduct;
}

type TierRow = FormGroup<{ from: FormControl<string>; price: FormControl<number | null> }>;
type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready' };

/** A quantity typed in thousandths' terms ("12.5"), or the error `bba-field` shows under it. */
function quantityValidator(control: AbstractControl<string>): ValidationErrors | null {
  const text = control.value.trim();
  if (text === '') return null;
  const value = parseQuantity(text);
  return value === null || value > MAX_QUANTITY ? { server: { key: 'inventory.dialog.quantityInvalid', params: {} } } : null;
}

/** A price is zero or more cents (BR-INV-006). */
function priceValidator(control: AbstractControl<number | null>): ValidationErrors | null {
  return control.value !== null && control.value < 0 ? { server: { key: 'inventory.dialog.priceNegative', params: {} } } : null;
}

/**
 * "Precios por volumen" (UC-INV-025, `sale_price.update`): the product's base and tier prices, replaced as a whole with a reason,
 * for every branch without a price of its own (BR-INV-006, BR-INV-024). The dialog reads the product first (its tiers and its
 * version, the `If-Match` sent here). A `409 INV_PRICE_BELOW_COST` names the branches where the lowest tier's associate price falls
 * below the cost and turns the primary into "Guardar de todos modos"; any change of the tiers asks again. A `412` reads the product
 * again and keeps the rows typed. Closes with the product as saved.
 */
@Component({
  selector: 'bba-price-tiers-dialog',
  imports: [
    MatDialogTitle,
    MatDialogContent,
    MatDialogActions,
    MatIcon,
    ReactiveFormsModule,
    ButtonComponent,
    FieldComponent,
    MoneyInputComponent,
    SpinnerComponent,
    ErrorStateComponent,
    BelowCostNotice,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ 'inventory.pricing.tiers.title' | translate: { code: data.product.code } }}</h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        @switch (load().state) {
          @case ('loading') {
            <bba-spinner [compact]="true" [label]="'inventory.product.loading' | translate" />
          }
          @case ('error') {
            <bba-error-state [compact]="true" [error]="$any(load()).error" (retry)="read()" />
          }
          @default {
            <div class="form-stack">
              <p class="text-secondary note">{{ 'inventory.pricing.tiers.note' | translate: { max: maxTiers } }}</p>
              <ol class="tiers" data-testid="tiers">
                @for (row of tiers.controls; track row; let i = $index) {
                  <li class="tier" [attr.data-tier]="i">
                    <bba-field
                      [label]="'inventory.dialog.from' | translate"
                      [control]="row.controls.from"
                      inputMode="decimal"
                      [name]="'tier-from-' + i"
                    />
                    <bba-money-input
                      [label]="'inventory.dialog.unitPrice' | translate"
                      [control]="row.controls.price"
                      [name]="'tier-price-' + i"
                    />
                    @if (i > 0) {
                      <bba-button
                        class="remove"
                        variant="icon"
                        icon="close"
                        [ariaLabel]="'inventory.dialog.removeTier' | translate: { row: i + 1 }"
                        (clicked)="removeTier(i)"
                      />
                    } @else {
                      <span class="remove" aria-hidden="true"></span>
                    }
                  </li>
                }
              </ol>
              <div>
                <bba-button
                  variant="text"
                  icon="add"
                  data-testid="add-tier"
                  [label]="'inventory.dialog.addTier' | translate"
                  [disabled]="tiers.length >= maxTiers"
                  (clicked)="addTier()"
                />
              </div>
              @if (tierProblem(); as problem) {
                <div class="form-error" role="alert" data-testid="tier-problem">
                  <mat-icon aria-hidden="true">error</mat-icon>
                  <span>{{ problem.key | translate: problem.params }}</span>
                </div>
              }
              <bba-field
                data-testid="price-reason"
                [label]="'inventory.pricing.dialog.reason' | translate"
                [hint]="'inventory.pricing.dialog.reasonHint' | translate: { min: reasonMin, max: reasonMax }"
                [control]="reason"
                [maxLength]="reasonMax"
                name="reason"
              />
              @if (belowCost(); as rows) {
                <bba-below-cost-notice [rows]="rows" />
              }
            </div>
          }
        }
        @if (failure(); as failed) {
          <div class="form-error" role="alert" data-testid="tiers-failure">
            <mat-icon aria-hidden="true">error</mat-icon>
            <span>{{ failed.key | translate: failed.params }}</span>
          </div>
        }
      </mat-dialog-content>
      <mat-dialog-actions align="end">
        <bba-button variant="text" [label]="'inventory.dialog.cancel' | translate" [disabled]="saving()" (clicked)="cancel()" />
        <bba-button
          type="submit"
          variant="filled"
          [tone]="belowCost() ? 'warn' : 'default'"
          icon="check"
          data-testid="save-tiers"
          [label]="(belowCost() ? 'inventory.pricing.belowCost.confirm' : 'inventory.dialog.save') | translate"
          [disabled]="load().state !== 'ready'"
          [loading]="saving()"
        />
      </mat-dialog-actions>
    </form>
  `,
  styles: `
    form {
      display: contents;
    }
    .note {
      margin: 0;
    }
    .tiers {
      display: flex;
      flex-direction: column;
      gap: var(--space-3);
      margin: 0;
      padding: 0;
      list-style: none;
    }
    .tier {
      display: grid;
      grid-template-columns: minmax(0, 1fr) minmax(0, 1fr) var(--control-height);
      align-items: start;
      gap: var(--space-2);
    }
    .form-error {
      margin-top: var(--space-2);
    }
  `
})
export class PriceTiersDialog implements OnInit {
  protected readonly data = inject<PriceTiersDialogData>(MAT_DIALOG_DATA);
  private readonly dialogRef = inject<MatDialogRef<PriceTiersDialog, ProductResponse>>(MatDialogRef);
  private readonly api = inject(InvApi);
  private readonly destroy = inject(DestroyRef);

  protected readonly maxTiers = MAX_TIERS;
  protected readonly reasonMin = REASON_MIN;
  protected readonly reasonMax = REASON_MAX;
  protected readonly load = signal<Load>({ state: 'loading' });
  /** The product as last read: its version is the `If-Match`. */
  private product: ProductResponse | null = null;

  protected readonly tiers = new FormArray<TierRow>([]);
  protected readonly reason = new FormControl('', { nonNullable: true, validators: [Validators.required, reasonLength] });
  /** The form's group, so its submit is Angular's (a bare form would submit natively and reload the page). */
  protected readonly form = new FormGroup({ tiers: this.tiers, reason: this.reason });

  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);
  protected readonly tierProblem = signal<{ key: string; params: Record<string, unknown> } | null>(null);
  /** The branches of the last `INV_PRICE_BELOW_COST`, while the tiers it answered for are still the ones typed. */
  protected readonly belowCost = signal<BelowCostRow[] | null>(null);
  /** The tiers the last `INV_PRICE_BELOW_COST` answered for: `confirmBelowCost` is sent only while the rows still say them. */
  private belowCostFor: string | null = null;

  ngOnInit(): void {
    this.tiers.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe(() => {
      this.tierProblem.set(null);
      if (this.belowCostFor !== this.asked()) {
        this.belowCost.set(null);
        this.belowCostFor = null;
      }
    });
    void this.read();
  }

  /** Reads the product's tiers and version (UC-INV-002); the rows are filled only the first time. */
  protected async read(): Promise<void> {
    this.load.set({ state: 'loading' });
    try {
      this.product = await firstValueFrom(this.api.getProduct({ path: { id: this.data.product.id } }));
      this.fillRows(this.product);
      this.load.set({ state: 'ready' });
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  protected addTier(): void {
    if (this.tiers.length >= MAX_TIERS) return;
    this.tiers.push(this.tierRow(null, null));
  }

  protected removeTier(index: number): void {
    if (index > 0) this.tiers.removeAt(index);
  }

  protected cancel(): void {
    if (!this.saving()) this.dialogRef.close();
  }

  protected async save(): Promise<void> {
    if (this.saving() || !this.product) return;
    this.form.markAllAsTouched();
    const read = readTiers(this.tiers.getRawValue() as TierDraft[]);
    if ('problem' in read) this.tierProblem.set({ key: `inventory.dialog.tierProblem.${read.problem}`, params: { row: read.row + 1 } });
    if (this.form.invalid || 'problem' in read) return;
    const asked = this.asked();
    const confirm = this.belowCost() !== null && this.belowCostFor === asked;
    this.saving.set(true);
    this.failure.set(null);
    this.dialogRef.disableClose = true;
    try {
      const saved = await firstValueFrom(
        this.api.setPriceTiers(
          { path: { id: this.product.id }, header: { 'If-Match': `"${this.product.version}"` } },
          { priceTiers: read.tiers, reason: this.reason.value.trim(), ...(confirm ? { confirmBelowCost: true } : {}) }
        )
      );
      this.dialogRef.close(saved);
    } catch (error) {
      const failure = toApiError(error);
      if (failure.code === 'INV_PRICE_BELOW_COST') {
        this.belowCost.set(belowCostRows(failure.params));
        this.belowCostFor = asked;
      } else if (failure.code === 'VERSION_CONFLICT') {
        // E3: the product changed since it was read: read it again (its version), say so, keep the rows typed.
        try {
          this.product = await firstValueFrom(this.api.getProduct({ path: { id: this.product.id } }));
        } catch {
          // The next save answers again.
        }
        this.belowCost.set(null);
        this.belowCostFor = null;
        this.failure.set({ key: 'inventory.pricing.tiers.conflict', params: {} });
      } else if (failure.fieldErrors.length > 0) {
        for (const field of failure.fieldErrors) {
          const text = { key: fieldErrorKey(field.code), params: field.params };
          if (field.field.startsWith('priceTiers')) {
            this.tierProblem.set(text);
          } else if (field.field === 'reason') {
            this.reason.setErrors({ server: text });
            this.reason.markAsTouched();
          }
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

  /** The rows as typed, as a key (a confirmation answers for these tiers only, BR-INV-026). */
  private asked(): string {
    return JSON.stringify(this.tiers.getRawValue());
  }

  private fillRows(product: ProductResponse): void {
    if (this.tiers.length > 0) return;
    const stored = [...(product.priceTiers ?? [{ fromQuantity: 0, unitPrice: product.basePrice }])].sort(
      (a, b) => a.fromQuantity - b.fromQuantity
    );
    if (stored.length === 0 || stored[0].fromQuantity !== 0) stored.unshift({ fromQuantity: 0, unitPrice: 0 });
    for (const tier of stored) this.tiers.push(this.tierRow(tier.fromQuantity, tier.unitPrice), { emitEvent: false });
  }

  private tierRow(from: number | null, price: number | null): TierRow {
    const first = from === 0 && this.tiers.length === 0;
    return new FormGroup({
      from: new FormControl(
        { value: from === null ? '' : quantityText(from), disabled: first },
        { nonNullable: true, validators: first ? [] : [Validators.required, quantityValidator] }
      ),
      price: new FormControl<number | null>(price, { validators: [Validators.required, priceValidator] })
    });
  }
}
