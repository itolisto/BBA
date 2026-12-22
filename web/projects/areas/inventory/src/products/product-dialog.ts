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
import type { AccountResponse, PriceTier, ProductRequest, ProductResponse } from '@bba/api';
import { CoaApi } from '@bba/api/coa';
import { DimApi } from '@bba/api/dim';
import { InvApi } from '@bba/api/inv';
import { SupApi } from '@bba/api/sup';
import { IdempotencyKey, SessionStore, errorKey, fieldErrorKey, toApiError } from '@bba/core';
import {
  ButtonComponent,
  type ComboOption,
  ComboboxComponent,
  FieldComponent,
  MoneyInputComponent,
  type SelectOption,
  SelectComponent,
  SwitchComponent
} from '@bba/ui';
import { loadSuppliers } from '@bba/widgets';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { ACCOUNT_KINDS, type AccountField, type CatalogueNode, accountOptions } from '../catalogue/catalogue-tree';
import { loadAccounts, loadBusinessLines, loadCatalogue } from '../catalogue/item-account-choices';
import { MAX_QUANTITY, MAX_TIERS, type TierDraft, parseQuantity, quantityText, readTiers } from '../inventory-rules';

export interface ProductDialogData {
  /** The product to change (its own answer, with `priceTiers`), or null to create one. */
  readonly product: ProductResponse | null;
}

type Kind = 'PRODUCTO' | 'SERVICIO';
type TierRow = FormGroup<{ from: FormControl<string>; price: FormControl<number | null> }>;

const LIMITS = { code: 30, name: 200, barcode: 50, category: 60, unit: 20 } as const;
const TEXT_FIELDS = ['name', 'barcode', 'category', 'unit'] as const;
type RefField = AccountField | 'businessLineId';
const REF_FIELDS: readonly RefField[] = ['inventoryAccountId', 'salesAccountId', 'costAccountId', 'businessLineId'];
/** A service names no inventory and no cost account (BR-INV-015). */
const GOODS_ONLY: readonly RefField[] = ['inventoryAccountId', 'costAccountId'];
/** BR-INV-016: how an item is bought (V136 L13403), and the most base units one presentation holds. */
const PRESENTATIONS = ['UNIDAD', 'DOCENA', 'CAJA', 'PAQUETE'] as const;
type Presentation = (typeof PRESENTATIONS)[number];
const MAX_UNITS_PER_PRESENTATION = 100_000;

/** A quantity typed in thousandths' terms ("12.5"), or the error `bba-field` shows under it. */
function quantityValidator(control: AbstractControl<string>): ValidationErrors | null {
  const text = control.value.trim();
  if (text === '') return null;
  const value = parseQuantity(text);
  return value === null || value > MAX_QUANTITY ? { server: { key: 'inventory.dialog.quantityInvalid', params: {} } } : null;
}

/** BR-INV-016: the base units in one presentation, a whole number from 1 to 100 000. */
function unitsValidator(control: AbstractControl<string>): ValidationErrors | null {
  const text = control.value.trim();
  if (text === '') return null;
  return /^\d{1,6}$/.test(text) && Number(text) >= 1 && Number(text) <= MAX_UNITS_PER_PRESENTATION
    ? null
    : { server: { key: 'inventory.dialog.unitsInvalid', params: { max: MAX_UNITS_PER_PRESENTATION } } };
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
 * "Nuevo producto" (UC-INV-004) and "Editar" (UC-INV-005): the product's data, its class, its accounts and its volume prices. The
 * code (upper-cased as it is typed) is set only at creation; the kind also changes later, but only while the product has no
 * history (BR-INV-010: the answer's `history` is empty; the API decides under its lock, E7). A service has no minimum and names
 * no inventory or cost account (BR-INV-003, BR-INV-015): switching to it sets the minimum to 0 and empties those two in the same
 * request (UC-INV-005 A3). The class is any active node of the catalogue (BR-INV-014); the accounts and the business line show only
 * to who holds `item_account.update`, each picker only with `account.read` or `dimension.read`, and each says what applies when it
 * is left empty (the class's, else the system role's, BR-INV-015). The price table always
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
    ComboboxComponent,
    SwitchComponent,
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
                  @if (!kindEditable) {
                    <div>
                      <dt>{{ 'inventory.fields.kind' | translate }}</dt>
                      <dd data-testid="fixed-kind">{{ 'inventory.kind.' + product.kind | translate }}</dd>
                    </div>
                  }
                </dl>
                @if (kindEditable) {
                  <bba-select [label]="'inventory.fields.kind' | translate" [control]="form.controls.kind" [options]="kinds" />
                } @else {
                  <p class="text-secondary note wide" data-testid="kind-fixed-note">{{ 'inventory.dialog.kindFixed' | translate }}</p>
                }
              } @else {
                <bba-field
                  [label]="'inventory.fields.code' | translate"
                  [control]="form.controls.code"
                  [maxLength]="limits.code"
                  [hint]="codeHint()"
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
                infoTip="inventory.dialog.categoryTip"
                name="category"
              />
              <bba-combobox
                data-testid="class"
                [label]="'inventory.fields.itemClass' | translate"
                [control]="form.controls.classId"
                [options]="classOptions()"
                [hint]="'inventory.dialog.classHint' | translate"
              />
              <bba-select
                data-testid="origin"
                [label]="'inventory.fields.origin' | translate"
                [control]="form.controls.origin"
                [options]="origins"
                [hint]="'inventory.dialog.originHint' | translate"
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
                <bba-field
                  data-testid="coverage-days"
                  [label]="'inventory.fields.coverageDays' | translate"
                  [control]="form.controls.coverageDays"
                  inputMode="numeric"
                  [hint]="'inventory.dialog.coverageHint' | translate"
                  name="coverageDays"
                />
                <bba-select
                  data-testid="purchase-presentation"
                  [label]="'inventory.fields.purchasePresentation' | translate"
                  [control]="form.controls.purchasePresentation"
                  [options]="presentations"
                />
                @if (presentationValue() !== 'UNIDAD') {
                  <bba-field
                    data-testid="units-per-presentation"
                    [label]="'inventory.fields.unitsPerPresentation' | translate"
                    [control]="form.controls.unitsPerPresentation"
                    inputMode="numeric"
                    [hint]="'inventory.dialog.unitsHint' | translate"
                    name="unitsPerPresentation"
                  />
                }
              }
              @if (readSuppliers) {
                <bba-combobox
                  class="wide"
                  data-testid="main-supplier"
                  [label]="'inventory.fields.mainSupplier' | translate"
                  [control]="form.controls.mainSupplierId"
                  [options]="supplierOptions()"
                  [hint]="'inventory.dialog.supplierHint' | translate"
                />
              }
            </div>
            <div class="uses" data-testid="uses">
              <bba-switch data-testid="sellable" [label]="'inventory.fields.sellable' | translate" [control]="form.controls.sellable" />
              @if (kind() === 'PRODUCTO') {
                <bba-switch
                  data-testid="purchasable"
                  [label]="'inventory.fields.purchasable' | translate"
                  [control]="form.controls.purchasable"
                />
                <bba-switch
                  data-testid="consumable"
                  [label]="'inventory.fields.consumable' | translate"
                  [control]="form.controls.consumable"
                />
              }
            </div>
            @if (kind() === 'SERVICIO') {
              <p class="text-secondary note">{{ 'inventory.dialog.serviceNote' | translate }}</p>
            }
          </section>

          @if (canAccounts) {
            <section aria-labelledby="product-accounts">
              <h3 class="text-section" id="product-accounts">{{ 'inventory.dialog.accounts' | translate }}</h3>
              <p class="text-secondary note">{{ 'inventory.dialog.accountsNote' | translate }}</p>
              <div class="grid">
                @if (readAccounts) {
                  @for (account of accountKinds; track account.field) {
                    @if (kind() === 'PRODUCTO' || account.key === 'salesAccount') {
                      <bba-combobox
                        [attr.data-field]="account.field"
                        [label]="'inventory.catalogue.fields.' + account.key | translate"
                        [control]="ref(account.field)"
                        [options]="accountOptionsFor(account.field, account.family)"
                        [hint]="inheritedHint(account.key)"
                      />
                    }
                  }
                } @else {
                  <p class="text-secondary wide">{{ 'inventory.catalogue.dialog.noAccountRead' | translate }}</p>
                }
                @if (readDimensions) {
                  <bba-combobox
                    data-field="businessLineId"
                    [label]="'inventory.catalogue.fields.businessLine' | translate"
                    [control]="form.controls.businessLineId"
                    [options]="businessLines()"
                    [hint]="inheritedHint('businessLine')"
                  />
                } @else {
                  <p class="text-secondary wide">{{ 'inventory.catalogue.dialog.noDimensionRead' | translate }}</p>
                }
              </div>
            </section>
          }

          <!-- UC-INV-004 as revised by slice 12d: the first prices, for sale_price.update; a change of prices is UC-INV-025. -->
          @if (!baseline() && canPrices) {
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
    .uses {
      display: flex;
      flex-wrap: wrap;
      gap: var(--space-3) var(--space-5);
      margin-top: var(--space-3);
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
  private readonly coa = inject(CoaApi);
  private readonly dim = inject(DimApi);
  private readonly session = inject(SessionStore);
  private readonly sup = inject(SupApi);
  private readonly translate = inject(TranslateService);
  private readonly destroy = inject(DestroyRef);
  private readonly key = new IdempotencyKey();

  protected readonly limits = LIMITS;
  protected readonly maxTiers = MAX_TIERS;
  protected readonly baseline = signal<ProductResponse | null>(this.data.product);
  /** UC-INV-005 A3: the kind is offered while the product has no history (an empty `history`; null means unknown, so not offered). */
  protected readonly kindEditable = !this.data.product || (this.data.product.history?.length ?? -1) === 0;
  protected readonly accountKinds = ACCOUNT_KINDS;
  protected readonly canAccounts = this.session.can('item_account.update');
  protected readonly readAccounts = this.canAccounts && this.session.can('account.read');
  protected readonly readDimensions = this.canAccounts && this.session.can('dimension.read');
  private readonly nodes = signal<CatalogueNode[]>([]);
  private readonly accounts = signal<AccountResponse[]>([]);
  protected readonly businessLines = signal<ComboOption[]>([]);
  private readonly classValue = signal<string | null>(this.data.product?.itemClass?.id ?? null);
  /** The active nodes, and the product's own class even if it is no longer active, by path. */
  protected readonly classOptions = computed<ComboOption[]>(() => {
    const stored = this.data.product?.itemClass?.id ?? null;
    return this.nodes()
      .filter((node) => node.active || node.id === stored)
      .map((node) => ({ value: node.id, code: node.path, label: node.name }));
  });
  /** Slice 12a-2: the main supplier is named, and seen, only with `supplier.read` (UC-INV-004 E9, UC-INV-002 A3). */
  protected readonly readSuppliers = this.session.can('supplier.read');
  /** Slice 12d (BR-INV-024): only a holder of `sale_price.update` names a new product's prices; the change of prices is UC-INV-025. */
  protected readonly canPrices = this.session.can('sale_price.update');
  private readonly suppliers = signal<ComboOption[]>([]);
  /** The active suppliers, and the product's own even when it was stopped since (a product keeps it, UC-INV-005). */
  protected readonly supplierOptions = computed<ComboOption[]>(() => {
    const stored = this.data.product?.mainSupplier;
    const options = this.suppliers();
    return stored && !options.some((o) => o.value === stored.id)
      ? [...options, { value: stored.id, code: stored.code, label: stored.name }]
      : options;
  });
  protected readonly origins: SelectOption[] = (['LOCAL', 'IMPORTADO'] as const).map((value) => ({
    value,
    label: this.translate.instant(`inventory.origin.${value}`) as string
  }));
  /** BR-INV-018: the family a new product's code is generated from (the chosen family, or a subfamily's parent), else null. */
  private readonly family = computed<CatalogueNode | null>(() => {
    const node = this.nodes().find((n) => n.id === this.classValue());
    if (!node || node.level < 2) return null;
    return node.level === 2 ? node : (this.nodes().find((n) => n.id === node.parentId) ?? null);
  });
  private readonly codeValue = signal('');
  /** The code's hint: on a family left blank, the code the server generates (UC-INV-004 A2). */
  protected readonly codeHint = computed<string>(() => {
    const family = this.family();
    if (family && this.codeValue().trim() === '') {
      return this.translate.instant('inventory.dialog.codeGenerated', { prefix: family.path.replace('/', '-') }) as string;
    }
    return this.translate.instant('inventory.dialog.codeHint') as string;
  });
  protected readonly presentations: SelectOption[] = PRESENTATIONS.map((value) => ({
    value,
    label: this.translate.instant(`inventory.presentation.${value}`) as string
  }));
  /** BR-INV-016: the units are asked only for a presentation other than Unidad, which holds 1. */
  protected readonly presentationValue = signal<string>(this.data.product?.purchasePresentation ?? 'UNIDAD');
  protected readonly kinds: SelectOption[] = (['PRODUCTO', 'SERVICIO'] as const).map((value) => ({
    value,
    label: this.translate.instant(`inventory.kind.${value}`) as string
  }));

  protected readonly form = new FormGroup({
    // Required unless the product sits on a family or a subfamily, whose code the server generates (checked in save()).
    code: new FormControl('', {
      nonNullable: true,
      validators: [
        Validators.maxLength(LIMITS.code),
        codeValidator,
        // BR-INV-018: a new product needs a code unless it sits on a family or a subfamily, whose code the server generates.
        (control: AbstractControl<string>): ValidationErrors | null =>
          !this.data.product && control.value.trim() === '' && !this.family() ? { required: true } : null
      ]
    }),
    // Required on a new product; a product from before slice 12a-2 may have none until it is set (UC-INV-005).
    origin: new FormControl<string | null>(this.data.product ? (this.data.product.origin ?? null) : 'LOCAL', {
      validators: this.data.product?.origin === null ? [] : [Validators.required]
    }),
    kind: new FormControl<string | null>('PRODUCTO', { validators: [Validators.required] }),
    name: new FormControl('', { nonNullable: true, validators: [Validators.required, Validators.maxLength(LIMITS.name)] }),
    barcode: new FormControl('', { nonNullable: true, validators: [Validators.maxLength(LIMITS.barcode)] }),
    category: new FormControl('', { nonNullable: true, validators: [Validators.maxLength(LIMITS.category)] }),
    unit: new FormControl('unidad', { nonNullable: true, validators: [Validators.required, Validators.maxLength(LIMITS.unit)] }),
    minimum: new FormControl('0', { nonNullable: true, validators: [quantityValidator] }),
    classId: new FormControl<string | null>(null),
    // BR-INV-017: a good is for purchase and for sale by default, a service for sale only.
    purchasable: new FormControl(true, { nonNullable: true }),
    sellable: new FormControl(true, { nonNullable: true }),
    consumable: new FormControl(false, { nonNullable: true }),
    mainSupplierId: new FormControl<string | null>(null),
    coverageDays: new FormControl('', { nonNullable: true, validators: [Validators.pattern(/^\d{1,3}$/)] }),
    purchasePresentation: new FormControl<string | null>('UNIDAD', { validators: [Validators.required] }),
    unitsPerPresentation: new FormControl('1', { nonNullable: true, validators: [Validators.required, unitsValidator] }),
    inventoryAccountId: new FormControl<string | null>(null),
    salesAccountId: new FormControl<string | null>(null),
    costAccountId: new FormControl<string | null>(null),
    businessLineId: new FormControl<string | null>(null),
    tiers: new FormArray<TierRow>([])
  });
  protected readonly tiers = this.form.controls.tiers;
  private readonly kindValue = signal<Kind>(this.data.product?.kind ?? 'PRODUCTO');
  protected readonly kind = computed<Kind>(() => this.kindValue());

  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);
  protected readonly tierProblem = signal<{ key: string; params: Record<string, unknown> } | null>(null);

  ngOnInit(): void {
    const product = this.baseline();
    if (product) {
      this.fill(product);
      // The code never changes, and the kind only without history (BR-INV-010): a fixed one leaves the form's checks.
      this.form.controls.code.disable({ emitEvent: false });
      if (!this.kindEditable) this.form.controls.kind.disable({ emitEvent: false });
      // BR-INV-015 (slice 12b): an inventory account its stock movements fixed no longer changes (UC-INV-005 E9).
      if (product.inventoryAccountFixed) this.form.controls.inventoryAccountId.disable({ emitEvent: false });
    } else {
      this.tiers.push(this.tierRow(0, 0));
    }
    // A code is upper case (BR-INV-010): what is typed becomes upper case at once.
    this.form.controls.code.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => {
      const upper = value.toUpperCase();
      if (upper !== value) this.form.controls.code.setValue(upper);
      this.codeValue.set(upper);
    });
    this.form.controls.kind.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => {
      this.kindValue.set(value === 'SERVICIO' ? 'SERVICIO' : 'PRODUCTO');
      // BR-INV-003, BR-INV-015: a service holds no stock, so it has no minimum and no inventory or cost account (A3).
      if (value === 'SERVICIO') {
        this.form.controls.minimum.setValue('0');
        // BR-INV-017 (UC-INV-005 A5): a service is never for purchase or consumption, and has no coverage.
        this.form.controls.purchasable.setValue(false);
        this.form.controls.consumable.setValue(false);
        this.form.controls.coverageDays.setValue('');
        // BR-INV-016: a service is bought in no presentation; the server sets Unidad/1 back (A5).
        this.form.controls.purchasePresentation.setValue('UNIDAD');
        for (const field of GOODS_ONLY) this.form.controls[field].setValue(null);
      } else if (this.baseline()?.kind === 'PRODUCTO') {
        // Back to the stored kind: what the switch emptied comes back, so a toggle sends nothing it did not mean to.
        const product = this.baseline()!;
        this.form.controls.minimum.setValue(quantityText(product.minimum));
        const own = this.stored(product);
        for (const field of GOODS_ONLY) this.form.controls[field].setValue(own[field]);
        this.form.controls.purchasable.setValue(product.purchasable);
        this.form.controls.consumable.setValue(product.consumable);
        this.form.controls.coverageDays.setValue(
          product.coverageDays === null || product.coverageDays === undefined ? '' : String(product.coverageDays)
        );
        this.form.controls.purchasePresentation.setValue(product.purchasePresentation);
        this.form.controls.unitsPerPresentation.setValue(String(product.unitsPerPresentation));
      } else {
        // A new good, or a stored service becoming one: a good's defaults (BR-INV-017, UC-INV-005 A5).
        this.form.controls.purchasable.setValue(true);
        this.form.controls.consumable.setValue(false);
      }
    });
    this.form.controls.purchasePresentation.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => {
      this.presentationValue.set(value ?? 'UNIDAD');
      // Unidad holds 1 (BR-INV-016); another presentation starts from the stored units, or empty for the user to give them.
      const stored = this.baseline();
      if (value === 'UNIDAD' || !value) this.form.controls.unitsPerPresentation.setValue('1');
      else if (stored && value === stored.purchasePresentation)
        this.form.controls.unitsPerPresentation.setValue(String(stored.unitsPerPresentation));
      else if (this.form.controls.unitsPerPresentation.value === '1') this.form.controls.unitsPerPresentation.setValue('');
    });
    this.form.controls.classId.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((id) => {
      this.classValue.set(id);
      this.form.controls.code.updateValueAndValidity({ emitEvent: false }); // a family makes the code optional
    });
    void this.loadNodes();
    if (this.readAccounts) void this.loadAccounts();
    if (this.readDimensions) void this.loadBusinessLines();
    if (this.readSuppliers) void this.loadSupplierOptions();
    this.tiers.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe(() => this.tierProblem.set(null));
  }

  protected addTier(): void {
    if (this.tiers.length >= MAX_TIERS) return;
    this.tiers.push(this.tierRow(null, null));
  }

  protected removeTier(index: number): void {
    if (index > 0) this.tiers.removeAt(index);
  }

  protected ref(field: RefField): FormControl<string | null> {
    return this.form.controls[field];
  }

  protected accountOptionsFor(field: AccountField, family: string): ComboOption[] {
    return accountOptions(this.accounts(), family, this.baseline() ? this.stored(this.baseline()!)[field] : null);
  }

  /** What an empty picker leaves in force (BR-INV-015): the chosen class's value, else (for an account) the system role's. */
  protected inheritedHint(key: 'inventoryAccount' | 'salesAccount' | 'costAccount' | 'businessLine'): string {
    if (key === 'inventoryAccount' && this.baseline()?.inventoryAccountFixed) {
      return this.translate.instant('inventory.dialog.inventoryFixed') as string;
    }
    const node = this.nodes().find((n) => n.id === this.classValue());
    const inherited = node?.effective?.[key] ?? null;
    if (inherited) {
      return this.translate.instant('inventory.catalogue.dialog.inherits', { code: inherited.code, name: inherited.name }) as string;
    }
    return this.translate.instant(
      key === 'businessLine' ? 'inventory.catalogue.dialog.inheritsNone' : 'inventory.catalogue.dialog.inheritsRole'
    ) as string;
  }

  protected cancel(): void {
    if (!this.saving()) this.dialogRef.close();
  }

  protected async save(): Promise<void> {
    if (this.saving()) return;
    this.form.markAllAsTouched();
    const read = readTiers(this.tiers.getRawValue() as TierDraft[]);
    if ('problem' in read) this.tierProblem.set({ key: `inventory.dialog.tierProblem.${read.problem}`, params: { row: read.row + 1 } });
    const current = this.baseline();
    if (!current) this.form.controls.code.updateValueAndValidity({ emitEvent: false }); // the catalogue may have loaded since
    if (this.form.invalid || 'problem' in read) return;
    // A3: a product that names an inventory or cost account becomes a service only by emptying them, which needs item_account.update.
    const own = current ? this.stored(current) : null;
    if (current && this.kind() === 'SERVICIO' && current.kind === 'PRODUCTO' && !this.canAccounts && GOODS_ONLY.some((f) => own![f])) {
      this.failure.set({ key: 'inventory.dialog.serviceNeedsAccounts', params: {} });
      return;
    }
    const body = current ? this.diff(current) : this.request(read.tiers);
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
      } else if (failure.code === 'INV_ITEM_ACCOUNT_NOT_ALLOWED') {
        // E6/E8: the field and the reason come as params; the text goes under that picker.
        const control = this.form.get(String(failure.params['field'] ?? ''));
        control?.setErrors({ server: { key: `inventory.catalogue.accountReason.${String(failure.params['reason'] ?? '')}`, params: {} } });
        control?.markAsTouched();
        this.failure.set({ key: errorKey(failure.code), params: failure.params });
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

  /** The product's own references as ids. */
  private stored(product: ProductResponse): Record<RefField, string | null> {
    return {
      inventoryAccountId: product.inventoryAccount?.id ?? null,
      salesAccountId: product.salesAccount?.id ?? null,
      costAccountId: product.costAccount?.id ?? null,
      businessLineId: product.businessLine?.id ?? null
    };
  }

  private async loadSupplierOptions(): Promise<void> {
    try {
      const active = await loadSuppliers(this.sup, 'ACTIVO');
      this.suppliers.set(active.map((s) => ({ value: s.id, code: s.code, label: s.legalName })));
    } catch {
      this.suppliers.set([]);
    }
  }

  private async loadNodes(): Promise<void> {
    try {
      this.nodes.set(await loadCatalogue(this.api));
    } catch {
      this.nodes.set([]);
    }
  }

  private async loadAccounts(): Promise<void> {
    try {
      this.accounts.set(await loadAccounts(this.coa));
    } catch {
      this.accounts.set([]);
    }
  }

  private async loadBusinessLines(): Promise<void> {
    try {
      this.businessLines.set(await loadBusinessLines(this.dim, this.baseline()?.businessLine ?? null));
    } catch {
      this.businessLines.set([]);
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

  /** BR-INV-016: the presentation and its units as the API takes them; Unidad holds 1. */
  private presentationBody(
    presentation: string | null,
    units: string
  ): { purchasePresentation: Presentation; unitsPerPresentation: number } {
    const value = (presentation ?? 'UNIDAD') as Presentation;
    return { purchasePresentation: value, unitsPerPresentation: value === 'UNIDAD' ? 1 : Number(units.trim()) };
  }

  /** UC-INV-004: every field; an empty barcode or category is left out. */
  private request(tiers: PriceTier[]): ProductRequest {
    const v = this.form.getRawValue();
    const kind = (v.kind ?? 'PRODUCTO') as Kind;
    return {
      ...(v.code.trim() ? { code: v.code.trim() } : {}),
      name: v.name.trim(),
      origin: (v.origin ?? 'LOCAL') as ProductRequest['origin'],
      ...(v.barcode.trim() ? { barcode: v.barcode.trim() } : {}),
      ...(v.category.trim() ? { category: v.category.trim() } : {}),
      kind,
      unit: v.unit.trim(),
      minimum: kind === 'SERVICIO' ? 0 : (parseQuantity(v.minimum) ?? 0),
      ...(this.canPrices ? { priceTiers: tiers } : {}),
      ...(v.classId ? { classId: v.classId } : {}),
      sellable: v.sellable,
      ...(kind === 'PRODUCTO' ? { purchasable: v.purchasable, consumable: v.consumable } : {}),
      ...(this.readSuppliers && v.mainSupplierId ? { mainSupplierId: v.mainSupplierId } : {}),
      ...(kind === 'PRODUCTO' && v.coverageDays.trim() ? { coverageDays: Number(v.coverageDays.trim()) } : {}),
      ...(kind === 'PRODUCTO' ? this.presentationBody(v.purchasePresentation, v.unitsPerPresentation) : {}),
      ...(this.canAccounts
        ? Object.fromEntries(REF_FIELDS.filter((f) => v[f] && !(kind === 'SERVICIO' && GOODS_ONLY.includes(f))).map((f) => [f, v[f]]))
        : {})
    };
  }

  /** UC-INV-005: only what differs from the stored product; a cleared barcode or category is sent as null. */
  private diff(current: ProductResponse): ProductRequest {
    const v = this.form.getRawValue();
    const body: Record<string, unknown> = {};
    for (const field of TEXT_FIELDS) {
      const typed = v[field].trim();
      const stored = current[field] ?? '';
      if (typed !== stored) body[field] = typed === '' && (field === 'barcode' || field === 'category') ? null : typed;
    }
    const kind = this.kind();
    if (kind !== current.kind) body['kind'] = kind;
    const minimum = kind === 'SERVICIO' ? 0 : (parseQuantity(v.minimum) ?? 0);
    if (minimum !== current.minimum) body['minimum'] = minimum;
    if ((v.classId ?? null) !== (current.itemClass?.id ?? null)) body['classId'] = v.classId ?? null;
    if (v.origin && v.origin !== (current.origin ?? null)) body['origin'] = v.origin;
    // BR-INV-017: a change of kind to SERVICIO turns the flags off on the server (A5), so they are not sent with it.
    if (v.sellable !== current.sellable) body['sellable'] = v.sellable;
    // A change of kind sends a good's flags as shown: the server would otherwise apply its own defaults (A5).
    const kindChanged = kind !== current.kind;
    if (kind === 'PRODUCTO' && (kindChanged || v.purchasable !== current.purchasable)) body['purchasable'] = v.purchasable;
    if (kind === 'PRODUCTO' && (kindChanged || v.consumable !== current.consumable)) body['consumable'] = v.consumable;
    if (this.readSuppliers && (v.mainSupplierId ?? null) !== (current.mainSupplier?.id ?? null)) {
      body['mainSupplierId'] = v.mainSupplierId ?? null;
    }
    const days = kind === 'PRODUCTO' && v.coverageDays.trim() ? Number(v.coverageDays.trim()) : null;
    if (days !== (current.coverageDays ?? null)) body['coverageDays'] = days;
    // BR-INV-016: a change of kind to SERVICIO sets Unidad/1 on the server (A5), so nothing is sent with it.
    if (kind === 'PRODUCTO') {
      const pack = this.presentationBody(v.purchasePresentation, v.unitsPerPresentation);
      if (pack.purchasePresentation !== current.purchasePresentation) Object.assign(body, pack);
      else if (pack.unitsPerPresentation !== current.unitsPerPresentation) body['unitsPerPresentation'] = pack.unitsPerPresentation;
    }
    const stored = this.stored(current);
    for (const field of REF_FIELDS) {
      // A service's inventory and cost accounts are emptied with the switch (A3), whoever may read the pickers.
      const value = kind === 'SERVICIO' && GOODS_ONLY.includes(field) ? null : (v[field] ?? null);
      const readable = field === 'businessLineId' ? this.readDimensions : this.readAccounts;
      if ((readable || value === null) && this.canAccounts && value !== stored[field]) body[field] = value;
    }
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
        minimum: quantityText(product.minimum),
        classId: product.itemClass?.id ?? null,
        origin: product.origin ?? null,
        purchasable: product.purchasable,
        sellable: product.sellable,
        consumable: product.consumable,
        mainSupplierId: product.mainSupplier?.id ?? null,
        coverageDays: product.coverageDays === null || product.coverageDays === undefined ? '' : String(product.coverageDays),
        purchasePresentation: product.purchasePresentation,
        unitsPerPresentation: String(product.unitsPerPresentation),
        ...this.stored(product)
      },
      { emitEvent: false }
    );
    const stored = [...(product.priceTiers ?? [{ fromQuantity: 0, unitPrice: product.basePrice }])].sort(
      (a, b) => a.fromQuantity - b.fromQuantity
    );
    for (const tier of stored) this.tiers.push(this.tierRow(tier.fromQuantity, tier.unitPrice), { emitEvent: false });
  }
}
