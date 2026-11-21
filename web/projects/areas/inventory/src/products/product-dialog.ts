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
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import { InvApi, type PriceTier, type ProductRequest, type ProductResponse } from '@bba/api';
import { IdempotencyKey, errorKey, fieldErrorKey, toApiError } from '@bba/core';
import { ButtonComponent, FieldComponent, MoneyInputComponent, type SelectOption, SelectComponent } from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { MAX_QUANTITY, MAX_TIERS, type TierDraft, parseQuantity, quantityText, readTiers, sameTiers } from '../inventory-rules';

export interface ProductDialogData {
  /** The product to change (its own answer, with `priceTiers`), or null to create one. */
  readonly product: ProductResponse | null;
}

type Kind = 'PRODUCTO' | 'SERVICIO';
type TierRow = FormGroup<{ from: FormControl<string>; price: FormControl<number | null> }>;

const LIMITS = { code: 30, name: 200, barcode: 50, category: 60, unit: 20 } as const;
const TEXT_FIELDS = ['name', 'barcode', 'category', 'unit'] as const;

/** A quantity typed in thousandths' terms ("12.5"), or the error `bba-field` shows under it. */
function quantityValidator(control: AbstractControl<string>): ValidationErrors | null {
  const text = control.value.trim();
  if (text === '') return null;
  const value = parseQuantity(text);
  return value === null || value > MAX_QUANTITY ? { server: { key: 'inventory.dialog.quantityInvalid', params: {} } } : null;
}

/** A product code (BR-INV-010): upper-case letters, digits, dot, dash or underscore, not starting with a sign. */
function codeValidator(control: AbstractControl<string>): ValidationErrors | null {
  const text = control.value.trim();
  return text === '' || /^[A-Z0-9][A-Z0-9._-]*$/.test(text) ? null : { server: { key: 'inventory.dialog.codeInvalid', params: {} } };
}

/** A price is zero or more cents (BR-INV-006). */
function priceValidator(control: AbstractControl<number | null>): ValidationErrors | null {
  return control.value !== null && control.value < 0 ? { server: { key: 'inventory.dialog.priceNegative', params: {} } } : null;
}

/**
 * "Nuevo producto" (UC-INV-004) and "Editar" (UC-INV-005): the product's data and its volume prices. The code (upper-cased as it
 * is typed) and the kind are set only at creation (BR-INV-010); a service has no minimum (BR-INV-003). The price table always
 * starts with the row from 0, the base price; at most 10 rows with distinct quantities (BR-INV-006). A create sends one
 * `Idempotency-Key` for the dialog's life; a change sends only what changed, with the version shown as `If-Match`, and on a
 * `412` reloads the product and keeps what the user typed. Closes with the saved product.
 */
@Component({
  selector: 'bba-product-dialog',
  imports: [
    MatDialogTitle,
    MatDialogContent,
    MatDialogActions,
    MatIcon,
    ReactiveFormsModule,
    ButtonComponent,
    FieldComponent,
    SelectComponent,
    MoneyInputComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>
      {{ (baseline() ? 'inventory.dialog.editTitle' : 'inventory.dialog.newTitle') | translate: { code: baseline()?.code } }}
    </h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        <div class="form-stack">
          <section aria-labelledby="product-data">
            <h3 class="text-section" id="product-data">{{ 'inventory.dialog.data' | translate }}</h3>
            <div class="grid">
              @if (baseline(); as product) {
                <dl class="fixed">
                  <div>
                    <dt>{{ 'inventory.fields.code' | translate }}</dt>
                    <dd class="mono" data-testid="fixed-code">{{ product.code }}</dd>
                  </div>
                  <div>
                    <dt>{{ 'inventory.fields.kind' | translate }}</dt>
                    <dd>{{ 'inventory.kind.' + product.kind | translate }}</dd>
                  </div>
                </dl>
              } @else {
                <bba-field
                  [label]="'inventory.fields.code' | translate"
                  [control]="form.controls.code"
                  [maxLength]="limits.code"
                  [hint]="'inventory.dialog.codeHint' | translate"
                  name="code"
                />
                <bba-select [label]="'inventory.fields.kind' | translate" [control]="form.controls.kind" [options]="kinds" />
              }
              <bba-field
                class="wide"
                [label]="'inventory.fields.name' | translate"
                [control]="form.controls.name"
                [maxLength]="limits.name"
                name="name"
              />
              <bba-field
                [label]="'inventory.fields.barcode' | translate"
                [control]="form.controls.barcode"
                [maxLength]="limits.barcode"
                inputMode="numeric"
                name="barcode"
              />
              <bba-field
                [label]="'inventory.fields.category' | translate"
                [control]="form.controls.category"
                [maxLength]="limits.category"
                name="category"
              />
              <bba-field
                [label]="'inventory.fields.unit' | translate"
                [control]="form.controls.unit"
                [maxLength]="limits.unit"
                name="unit"
              />
              @if (kind() === 'PRODUCTO') {
                <bba-field
                  [label]="'inventory.fields.minimum' | translate"
                  [control]="form.controls.minimum"
                  inputMode="decimal"
                  [hint]="'inventory.dialog.minimumHint' | translate"
                  name="minimum"
                />
              }
            </div>
            @if (kind() === 'SERVICIO') {
              <p class="text-secondary note">{{ 'inventory.dialog.serviceNote' | translate }}</p>
            }
          </section>

          <section aria-labelledby="product-prices">
            <h3 class="text-section" id="product-prices">{{ 'inventory.dialog.prices' | translate }}</h3>
            <p class="text-secondary note">{{ 'inventory.dialog.pricesNote' | translate: { max: maxTiers } }}</p>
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
          </section>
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
          icon="check"
          data-testid="save-product"
          [label]="(baseline() ? 'inventory.dialog.save' : 'inventory.dialog.create') | translate"
          [loading]="saving()"
        />
      </mat-dialog-actions>
    </form>
  `,
  styles: `
    form {
      display: contents;
    }
    section {
      display: flex;
      flex-direction: column;
      gap: var(--space-3);
    }
    h3,
    .note {
      margin: 0;
    }
    .grid {
      display: grid;
      grid-template-columns: repeat(auto-fill, minmax(14rem, 1fr));
      gap: var(--space-3) var(--space-4);
    }
    .wide {
      grid-column: 1 / -1;
    }
    .fixed {
      grid-column: 1 / -1;
      display: flex;
      flex-wrap: wrap;
      gap: var(--space-2) var(--space-6);
      margin: 0;
    }
    .fixed div {
      display: flex;
      flex-direction: column;
      gap: var(--space-1);
    }
    .fixed dt {
      color: var(--text-secondary);
      font-size: var(--font-size-caption);
    }
    .fixed dd {
      margin: 0;
      color: var(--text-primary);
      font-weight: var(--font-weight-semibold);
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
export class ProductDialog implements OnInit {
  private readonly data = inject<ProductDialogData>(MAT_DIALOG_DATA);
  private readonly dialogRef = inject<MatDialogRef<ProductDialog, ProductResponse>>(MatDialogRef);
  private readonly api = inject(InvApi);
  private readonly translate = inject(TranslateService);
  private readonly destroy = inject(DestroyRef);
  private readonly key = new IdempotencyKey();

  protected readonly limits = LIMITS;
  protected readonly maxTiers = MAX_TIERS;
  protected readonly baseline = signal<ProductResponse | null>(this.data.product);
  protected readonly kinds: SelectOption[] = (['PRODUCTO', 'SERVICIO'] as const).map((value) => ({
    value,
    label: this.translate.instant(`inventory.kind.${value}`) as string
  }));

  protected readonly form = new FormGroup({
    code: new FormControl('', {
      nonNullable: true,
      validators: [Validators.required, Validators.maxLength(LIMITS.code), codeValidator]
    }),
    kind: new FormControl<string | null>('PRODUCTO', { validators: [Validators.required] }),
    name: new FormControl('', { nonNullable: true, validators: [Validators.required, Validators.maxLength(LIMITS.name)] }),
    barcode: new FormControl('', { nonNullable: true, validators: [Validators.maxLength(LIMITS.barcode)] }),
    category: new FormControl('', { nonNullable: true, validators: [Validators.maxLength(LIMITS.category)] }),
    unit: new FormControl('unidad', { nonNullable: true, validators: [Validators.required, Validators.maxLength(LIMITS.unit)] }),
    minimum: new FormControl('0', { nonNullable: true, validators: [quantityValidator] }),
    tiers: new FormArray<TierRow>([])
  });
  protected readonly tiers = this.form.controls.tiers;
  private readonly kindValue = signal<Kind>('PRODUCTO');
  protected readonly kind = computed<Kind>(() => this.baseline()?.kind ?? this.kindValue());

  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);
  protected readonly tierProblem = signal<{ key: string; params: Record<string, unknown> } | null>(null);

  ngOnInit(): void {
    const product = this.baseline();
    if (product) {
      this.fill(product);
      // The code and the kind never change (BR-INV-010): their controls leave the form's checks.
      this.form.controls.code.disable({ emitEvent: false });
      this.form.controls.kind.disable({ emitEvent: false });
    } else {
      this.tiers.push(this.tierRow(0, 0));
    }
    // A code is upper case (BR-INV-010): what is typed becomes upper case at once.
    this.form.controls.code.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => {
      const upper = value.toUpperCase();
      if (upper !== value) this.form.controls.code.setValue(upper);
    });
    this.form.controls.kind.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => {
      this.kindValue.set(value === 'SERVICIO' ? 'SERVICIO' : 'PRODUCTO');
      // BR-INV-003: a service holds no stock, so it has no minimum.
      if (value === 'SERVICIO') this.form.controls.minimum.setValue('0');
    });
    this.tiers.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe(() => this.tierProblem.set(null));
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
    if (this.saving()) return;
    this.form.markAllAsTouched();
    const read = readTiers(this.tiers.getRawValue() as TierDraft[]);
    if ('problem' in read) this.tierProblem.set({ key: `inventory.dialog.tierProblem.${read.problem}`, params: { row: read.row + 1 } });
    if (this.form.invalid || 'problem' in read) return;
    const current = this.baseline();
    const body = current ? this.diff(current, read.tiers) : this.request(read.tiers);
    if (current && Object.keys(body).length === 0) {
      this.dialogRef.close(current);
      return;
    }
    this.saving.set(true);
    this.failure.set(null);
    this.dialogRef.disableClose = true;
    try {
      const saved = current
        ? await firstValueFrom(this.api.updateProduct({ path: { id: current.id }, header: { 'If-Match': `"${current.version}"` } }, body))
        : await firstValueFrom(this.api.createProduct({ header: { 'Idempotency-Key': this.key.current() } }, body));
      this.dialogRef.close(saved);
    } catch (error) {
      const failure = toApiError(error);
      if (failure.code === 'VERSION_CONFLICT' && current) {
        // UC-INV-005 E2: the next save compares with what is stored now and sends its version; what the user typed stays.
        try {
          this.baseline.set(await firstValueFrom(this.api.getProduct({ path: { id: current.id } })));
        } catch {
          // The conflict is said below either way.
        }
        this.failure.set({ key: 'inventory.dialog.conflict', params: {} });
      } else if (failure.fieldErrors.length > 0) {
        for (const field of failure.fieldErrors) {
          const text = { key: fieldErrorKey(field.code), params: field.params };
          if (field.field.startsWith('priceTiers')) {
            this.tierProblem.set(text);
            continue;
          }
          const control = this.form.get(field.field);
          control?.setErrors({ server: text });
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

  /** UC-INV-004: every field; an empty barcode or category is left out. */
  private request(tiers: PriceTier[]): ProductRequest {
    const v = this.form.getRawValue();
    const kind = (v.kind ?? 'PRODUCTO') as Kind;
    return {
      code: v.code.trim(),
      name: v.name.trim(),
      ...(v.barcode.trim() ? { barcode: v.barcode.trim() } : {}),
      ...(v.category.trim() ? { category: v.category.trim() } : {}),
      kind,
      unit: v.unit.trim(),
      minimum: kind === 'SERVICIO' ? 0 : (parseQuantity(v.minimum) ?? 0),
      priceTiers: tiers
    };
  }

  /** UC-INV-005: only what differs from the stored product; a cleared barcode or category is sent as null. */
  private diff(current: ProductResponse, tiers: PriceTier[]): ProductRequest {
    const v = this.form.getRawValue();
    const body: Record<string, unknown> = {};
    for (const field of TEXT_FIELDS) {
      const typed = v[field].trim();
      const stored = current[field] ?? '';
      if (typed !== stored) body[field] = typed === '' && (field === 'barcode' || field === 'category') ? null : typed;
    }
    if (current.kind === 'PRODUCTO') {
      const minimum = parseQuantity(v.minimum) ?? 0;
      if (minimum !== current.minimum) body['minimum'] = minimum;
    }
    if (!sameTiers(tiers, current.priceTiers ?? [])) body['priceTiers'] = tiers;
    return body as ProductRequest;
  }

  private fill(product: ProductResponse): void {
    this.form.patchValue(
      {
        code: product.code,
        kind: product.kind,
        name: product.name,
        barcode: product.barcode ?? '',
        category: product.category ?? '',
        unit: product.unit,
        minimum: quantityText(product.minimum)
      },
      { emitEvent: false }
    );
    const stored = [...(product.priceTiers ?? [{ fromQuantity: 0, unitPrice: product.basePrice }])].sort(
      (a, b) => a.fromQuantity - b.fromQuantity
    );
    for (const tier of stored) this.tiers.push(this.tierRow(tier.fromQuantity, tier.unitPrice), { emitEvent: false });
  }
}
