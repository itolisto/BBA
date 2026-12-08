import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { type AbstractControl, FormControl, FormGroup, ReactiveFormsModule, type ValidationErrors, Validators } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { BranchPriceResponse, BranchRef, SalePriceItem } from '@bba/api';
import { InvApi } from '@bba/api/inv';
import { errorKey, fieldErrorKey, toApiError } from '@bba/core';
import {
  ButtonComponent,
  FieldComponent,
  type KeyValueItem,
  KeyValueComponent,
  MoneyInputComponent,
  SwitchComponent,
  formatMoney
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { BelowCostNotice } from './below-cost-notice';
import { type BelowCostRow, MAX_UNIT_PRICE, REASON_MAX, REASON_MIN, belowCostRows, reasonLength } from './pricing-rules';

export interface BranchPriceDialogData {
  /** The branch of the price list. */
  readonly branch: BranchRef;
  /** The row as the list showed it: its `branchPriceVersion` is the `If-Match` (0 when the branch has no price of its own). */
  readonly item: SalePriceItem;
}

/** A price is 1 cent or more and at most 99 999 999 999 (UC-INV-024 E2). */
function priceRange(control: AbstractControl<number | null>): ValidationErrors | null {
  const value = control.value;
  if (value === null) return null;
  return value < 1 || value > MAX_UNIT_PRICE ? { server: { key: 'inventory.pricing.dialog.priceRange', params: {} } } : null;
}

/**
 * "Fijar precio" (UC-INV-024, `sale_price.update`): the product's own price at the branch, which replaces its tiers there
 * (BR-INV-024), with a reason; or, where the branch has a price, "Quitar el precio de la sucursal" (the list applies again). The
 * `If-Match` is the row's branch-price version, sent here: the generated client would otherwise send the product's. A
 * `409 INV_PRICE_BELOW_COST` shows the branches below cost and turns the primary into "Guardar de todos modos", which sends
 * `confirmBelowCost`; a change of the price asks again. A `412` reads the row again and keeps what the user typed. Closes with the
 * branch's price as saved.
 */
@Component({
  selector: 'bba-branch-price-dialog',
  imports: [
    MatDialogTitle,
    MatDialogContent,
    MatDialogActions,
    MatIcon,
    ReactiveFormsModule,
    ButtonComponent,
    FieldComponent,
    KeyValueComponent,
    MoneyInputComponent,
    SwitchComponent,
    BelowCostNotice,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ 'inventory.pricing.dialog.branchTitle' | translate: { code: item().product.code } }}</h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        <div class="form-stack">
          <bba-key-value data-testid="branch-price-current" [items]="current()" />
          @if (hasOwn()) {
            <bba-switch
              data-testid="remove-branch-price"
              [label]="'inventory.pricing.dialog.remove' | translate"
              [hint]="'inventory.pricing.dialog.removeHint' | translate"
              [control]="remove"
            />
          }
          @if (!removing()) {
            <bba-money-input
              data-testid="branch-price"
              [label]="'inventory.pricing.dialog.newPrice' | translate"
              [hint]="'inventory.pricing.dialog.priceHint' | translate"
              [control]="price"
              name="unitPrice"
            />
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
        @if (failure(); as failed) {
          <div class="form-error" role="alert" data-testid="branch-price-failure">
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
          data-testid="save-branch-price"
          [label]="(belowCost() ? 'inventory.pricing.belowCost.confirm' : 'inventory.dialog.save') | translate"
          [loading]="saving()"
        />
      </mat-dialog-actions>
    </form>
  `,
  styles: `
    form {
      display: contents;
    }
    .form-error {
      margin-top: var(--space-4);
    }
  `
})
export class BranchPriceDialog implements OnInit {
  private readonly data = inject<BranchPriceDialogData>(MAT_DIALOG_DATA);
  private readonly dialogRef = inject<MatDialogRef<BranchPriceDialog, BranchPriceResponse>>(MatDialogRef);
  private readonly api = inject(InvApi);
  private readonly translate = inject(TranslateService);
  private readonly destroy = inject(DestroyRef);

  protected readonly reasonMin = REASON_MIN;
  protected readonly reasonMax = REASON_MAX;
  /** The row as last read: its version is the `If-Match`. */
  protected readonly item = signal<SalePriceItem>(this.data.item);
  protected readonly hasOwn = computed(() => this.item().source === 'BRANCH');

  protected readonly remove = new FormControl(false, { nonNullable: true });
  protected readonly price = new FormControl<number | null>(this.data.item.source === 'BRANCH' ? this.data.item.listPrice : null, [
    Validators.required,
    priceRange
  ]);
  protected readonly reason = new FormControl('', { nonNullable: true, validators: [Validators.required, reasonLength] });
  /** The form's group, so its submit is Angular's (a bare form would submit natively and reload the page). */
  protected readonly form = new FormGroup({ remove: this.remove, price: this.price, reason: this.reason });
  protected readonly removing = signal(false);

  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);
  /** The branches of the last `INV_PRICE_BELOW_COST`, while the price it answered for is still the one typed. */
  protected readonly belowCost = signal<BelowCostRow[] | null>(null);
  /** What the last `INV_PRICE_BELOW_COST` answered for: `confirmBelowCost` is sent only while the form still says it. */
  private belowCostFor: string | null = null;

  protected readonly current = computed<KeyValueItem[]>(() => {
    const item = this.item();
    return [
      { label: this.t('inventory.pricing.dialog.product'), value: `${item.product.code} ${item.product.name}` },
      { label: this.t('inventory.common.branch'), value: `${this.data.branch.code} ${this.data.branch.name}` },
      {
        label: this.t('inventory.pricing.dialog.currentPrice'),
        value: item.listPrice === 0 ? this.t('inventory.pricing.noPrice') : formatMoney(item.listPrice)
      },
      { label: this.t('inventory.pricing.list.source'), value: this.t(`inventory.pricing.source.${item.source}`) }
    ];
  });

  ngOnInit(): void {
    this.remove.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((on) => {
      this.removing.set(on);
      if (on) this.price.setErrors(null);
      else this.price.updateValueAndValidity({ emitEvent: false });
      this.forgetStaleConfirmation();
    });
    // A confirmation answers for one price only (BR-INV-026): another price is checked again.
    this.price.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe(() => this.forgetStaleConfirmation());
  }

  /** The price the form would send, as a key: the removal, or the cents typed. */
  private asked(): string {
    return this.removing() ? 'remove' : String(this.price.value);
  }

  private forgetStaleConfirmation(): void {
    if (this.belowCostFor !== this.asked()) {
      this.belowCost.set(null);
      this.belowCostFor = null;
    }
  }

  protected cancel(): void {
    if (!this.saving()) this.dialogRef.close();
  }

  protected async save(): Promise<void> {
    if (this.saving()) return;
    this.reason.markAsTouched();
    this.price.markAsTouched();
    const removing = this.removing();
    if (this.reason.invalid || (!removing && this.price.invalid)) return;
    const asked = this.asked();
    const confirm = this.belowCost() !== null && this.belowCostFor === asked;
    this.saving.set(true);
    this.failure.set(null);
    this.dialogRef.disableClose = true;
    try {
      const item = this.item();
      const saved = await firstValueFrom(
        this.api.setBranchPrice(
          {
            path: { id: item.product.id, branchId: this.data.branch.id },
            header: { 'If-Match': `"${item.branchPriceVersion}"` }
          },
          {
            unitPrice: removing ? null : this.price.value,
            reason: this.reason.value.trim(),
            ...(confirm ? { confirmBelowCost: true } : {})
          }
        )
      );
      this.dialogRef.close(saved);
    } catch (error) {
      const failure = toApiError(error);
      if (failure.code === 'INV_PRICE_BELOW_COST') {
        this.belowCost.set(belowCostRows(failure.params));
        this.belowCostFor = asked;
      } else if (failure.code === 'VERSION_CONFLICT') {
        // E3: another person changed this branch's price: read the row again, say so, keep what the user typed.
        await this.reread();
        this.belowCost.set(null);
        this.belowCostFor = null;
        this.failure.set({ key: 'inventory.pricing.dialog.conflict', params: {} });
      } else if (failure.fieldErrors.length > 0) {
        for (const field of failure.fieldErrors) {
          const control = field.field === 'unitPrice' ? this.price : field.field === 'reason' ? this.reason : null;
          control?.setErrors({ server: { key: fieldErrorKey(field.code), params: field.params } });
          control?.markAsTouched();
        }
        // E4: an inactive branch takes no new price; the error names `branchId`, which has no field here.
        const first = failure.fieldErrors[0];
        this.failure.set(
          first.field === 'branchId' && first.code === 'REFERENCE_INACTIVE'
            ? { key: 'inventory.pricing.dialog.branchInactive', params: {} }
            : { key: fieldErrorKey(first.code), params: first.params }
        );
      } else {
        this.failure.set({ key: errorKey(failure.code), params: failure.params });
      }
      this.saving.set(false);
      this.dialogRef.disableClose = false;
    }
  }

  /** The row as stored now, from the branch's list searched by the product's code. */
  private async reread(): Promise<void> {
    const product = this.item().product;
    try {
      const answer = await firstValueFrom(
        this.api.listSalePrices({ query: { branchId: this.data.branch.id, q: product.code.slice(0, 50), size: 200 } })
      );
      const fresh = answer.items.find((row) => row.product.id === product.id);
      if (fresh) this.item.set(fresh);
    } catch {
      // The next save answers again.
    }
  }

  private t(key: string): string {
    return this.translate.instant(key) as string;
  }
}
