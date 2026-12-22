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
import { Router } from '@angular/router';
import { AstApi } from '@bba/api/ast';
import { CliApi } from '@bba/api/cli';
import { DimApi } from '@bba/api/dim';
import { SalApi } from '@bba/api/sal';
import { TreApi } from '@bba/api/tre';
import { type ApiError, IdempotencyKey, OriginNav, SessionStore, errorKey, fieldErrorKey, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  CardComponent,
  type ComboOption,
  ComboboxComponent,
  ConfirmDialogService,
  DateInputComponent,
  EmptyStateComponent,
  ErrorStateComponent,
  FieldComponent,
  MoneyInputComponent,
  PageHeaderComponent,
  type SelectOption,
  SelectComponent,
  SpinnerComponent,
  ToastService,
  formatDate,
  formatMoney,
  todayInGuatemala
} from '@bba/ui';
import { loadDimensionOptions } from '@bba/widgets';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom, startWith } from 'rxjs';
import { MAX_ASSET_LINES, type SellableAsset, assetSaleBody, assetSaleTotal, belowMinimum, sellableAssets } from '../asset-sale-rules';
import { PAYMENT_REFERENCE_MAX, SALE_NOTES_LENGTH, paymentReferenceValid } from '../sale-rules';
import { loadBankAccounts, loadCustomers } from './sale-choices';

const PAGE_SIZE = 200;
const serverError = (key: string, params: Record<string, unknown> = {}): ValidationErrors => ({ server: { key, params } });

interface Choices {
  readonly customers: ComboOption[];
  readonly branches: readonly ComboOption[];
  readonly banks: SelectOption[];
  readonly assets: readonly SellableAsset[];
}

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; choices: Choices };

type Line = FormGroup<{ assetId: FormControl<string | null>; unitPrice: FormControl<number | null> }>;

/**
 * "Factura de activos fijos" (UC-SAL-003 A14, slice 19c): the back-office invoice that sells fixed assets, each at a price no lower
 * than the authorisation of its sale (UC-AST-011, UC-AST-013). It has no quantity, no discount, no quote and never goes through
 * "Caja" or a card: credit, or cash received on a bank account (BR-AST-017, the user's decision of 2026-12-09), whatever the
 * customer's segment. The lines are the assets with an approved authorisation in force, read for `fixed_asset.read`; the server
 * decides again at the invoice. The request is sent with one `Idempotency-Key` kept across a retry and renewed after a refusal.
 */
/** Slice 15b (BR-POS-011): the transfer's reference, required and of the server's shape. */
function referenceValidator(control: AbstractControl<string>): ValidationErrors | null {
  const text = control.value ?? '';
  if (!text.trim()) return serverError('sales.form.referenceRequired');
  return paymentReferenceValid(text) ? null : serverError('sales.form.referenceInvalid');
}

@Component({
  selector: 'bba-asset-sale-page',
  imports: [
    ReactiveFormsModule,
    PageHeaderComponent,
    ButtonComponent,
    CardComponent,
    BannerComponent,
    FieldComponent,
    DateInputComponent,
    MoneyInputComponent,
    ComboboxComponent,
    SelectComponent,
    SpinnerComponent,
    ErrorStateComponent,
    EmptyStateComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-page-header
      [title]="'sales.assetSale.title' | translate"
      [subtitle]="'sales.assetSale.subtitle' | translate"
      [back]="backTarget"
    />

    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'sales.form.loading' | translate" />
      }
      @case ('error') {
        <bba-error-state [error]="$any(load()).error" (retry)="start()" />
      }
      @default {
        <bba-banner tone="info" data-testid="asset-sale-rules">{{ 'sales.assetSale.rules' | translate }}</bba-banner>
        @if ((choices()?.assets ?? []).length === 0) {
          <!-- SALES-18: with nothing to sell there is no form to fill. -->
          <bba-empty-state
            data-testid="asset-sale-none"
            icon="domain"
            [title]="'sales.assetSale.noneTitle' | translate"
            [body]="'sales.assetSale.none' | translate"
          >
            @if (canAssets) {
              <bba-button
                variant="outlined"
                icon="domain"
                data-testid="asset-sale-open-assets"
                [label]="'sales.assetSale.openAssets' | translate"
                (clicked)="openAssets()"
              />
            }
          </bba-empty-state>
        } @else {
          <form class="form-stack" [formGroup]="form" (ngSubmit)="save()" novalidate>
            <bba-card [heading]="'sales.form.header' | translate">
              <div class="form-row">
                <bba-combobox
                  class="customer"
                  data-testid="asset-sale-customer"
                  [label]="'sales.sale.customer' | translate"
                  [control]="form.controls.customerId"
                  [required]="true"
                  [options]="choices()?.customers ?? []"
                />
                <bba-date-input
                  data-testid="asset-sale-date"
                  [label]="'sales.sale.date' | translate"
                  [control]="form.controls.saleDate"
                  [max]="today"
                  name="saleDate"
                />
                <bba-combobox
                  class="dimension"
                  data-testid="asset-sale-branch"
                  [label]="'sales.sale.branch' | translate"
                  [control]="form.controls.branchId"
                  [required]="true"
                  [options]="choices()?.branches ?? []"
                />
              </div>
              <div class="form-row">
                <bba-select
                  data-testid="asset-sale-condition"
                  [label]="'sales.sale.condition' | translate"
                  [control]="form.controls.condition"
                  [options]="conditionOptions()"
                />
                @if (cash()) {
                  <bba-select
                    data-testid="asset-sale-bank"
                    [label]="'sales.assetSale.bank' | translate"
                    [control]="form.controls.bankAccountId"
                    [required]="true"
                    [options]="choices()?.banks ?? []"
                  />
                  <bba-field
                    data-testid="asset-sale-reference"
                    [label]="'sales.form.referenceBank' | translate"
                    [control]="form.controls.paymentReference"
                    [required]="true"
                    [maxLength]="referenceMax"
                    [hint]="'sales.form.referenceHint' | translate"
                    name="paymentReference"
                  />
                }
              </div>
            </bba-card>

            <bba-card [heading]="'sales.assetSale.lines' | translate">
              @for (row of lines.controls; track row; let index = $index) {
                <div class="line" data-testid="asset-sale-line">
                  <bba-combobox
                    class="asset"
                    data-testid="line-asset"
                    [label]="'sales.assetSale.asset' | translate"
                    [control]="row.controls.assetId"
                    [options]="assetOptions()"
                    [hint]="minimumHint(row)"
                  />
                  <bba-money-input
                    data-testid="line-price"
                    [label]="'sales.assetSale.price' | translate"
                    [control]="row.controls.unitPrice"
                    [name]="'price' + index"
                  />
                  <bba-button
                    variant="text"
                    tone="warn"
                    icon="close"
                    data-testid="line-remove"
                    [label]="'sales.form.removeLine' | translate: { line: index + 1 }"
                    [disabled]="lines.length === 1"
                    (clicked)="removeLine(index)"
                  />
                </div>
              }
              <div class="line-actions">
                <bba-button
                  variant="outlined"
                  icon="add"
                  data-testid="line-add"
                  [label]="'sales.form.addLine' | translate"
                  [disabled]="lines.length >= maxLines"
                  (clicked)="addLine()"
                />
                <span class="total" data-testid="asset-sale-total">{{ 'sales.assetSale.total' | translate: { total: totalText() } }}</span>
              </div>
            </bba-card>

            <bba-card>
              <bba-field
                data-testid="asset-sale-notes"
                [label]="'sales.sale.notes' | translate"
                [control]="form.controls.notes"
                [maxLength]="notesLength"
                [multiline]="true"
                name="notes"
              />
            </bba-card>

            @if (failure(); as failure) {
              <bba-banner tone="danger" data-testid="asset-sale-error">{{ failure.key | translate: failure.params }}</bba-banner>
            }
            <div class="submit">
              <bba-button
                type="submit"
                variant="filled"
                icon="task_alt"
                data-testid="asset-sale-save"
                [label]="'sales.assetSale.save' | translate"
                [loading]="saving()"
              />
            </div>
          </form>
        }
      }
    }
  `,
  styles: `
    @use 'breakpoints' as bp;
    :host {
      display: flex;
      flex-direction: column;
      gap: var(--space-4);
    }
    .form-stack {
      display: flex;
      flex-direction: column;
      gap: var(--space-4);
    }
    .form-row,
    .line {
      display: flex;
      flex-wrap: wrap;
      gap: var(--space-3);
      align-items: flex-start;
    }
    .customer {
      flex: 2 1 18rem;
    }
    .dimension,
    .asset {
      flex: 1 1 14rem;
    }
    .line > bba-money-input {
      flex: 0 1 12rem;
    }
    // A phone stacks the row (.form-row is a column there), where a flex basis would become a height.
    .form-row > * {
      @include bp.down(xs) {
        flex: 0 0 auto;
      }
    }

    .line-actions {
      display: flex;
      align-items: center;
      justify-content: space-between;
      margin-top: var(--space-3);
    }
    .total {
      font-weight: var(--font-weight-semibold);
      font-variant-numeric: tabular-nums;
    }
    .submit {
      display: flex;
      justify-content: flex-end;
      @include bp.down(xs) {
        justify-content: stretch;
      }
    }
  `
})
export class AssetSalePage implements OnInit {
  private readonly api = inject(SalApi);
  private readonly customersApi = inject(CliApi);
  private readonly dimensions = inject(DimApi);
  private readonly assetsApi = inject(AstApi);
  private readonly treasury = inject(TreApi);
  private readonly session = inject(SessionStore);
  private readonly router = inject(Router);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  private readonly origin = inject(OriginNav);
  /** UX-2: back to the page that opened the form, else to the invoices. Read once. */
  protected readonly backTarget = this.origin.back({ url: '/ventas', label: this.translate.instant('sales.list.title') as string });
  protected readonly canAssets = this.session.can('fixed_asset.read');
  private readonly destroy = inject(DestroyRef);
  private readonly key = new IdempotencyKey();

  protected readonly today = todayInGuatemala();
  protected readonly maxLines = MAX_ASSET_LINES;
  protected readonly notesLength = SALE_NOTES_LENGTH;
  protected readonly referenceMax = PAYMENT_REFERENCE_MAX;
  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly choices = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.choices : null;
  });
  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);

  protected readonly lines = new FormArray<Line>([]);
  protected readonly form = new FormGroup({
    customerId: new FormControl<string | null>(null, { validators: [Validators.required] }),
    saleDate: new FormControl(this.today, { nonNullable: true, validators: [Validators.required] }),
    branchId: new FormControl<string | null>(null, { validators: [Validators.required] }),
    condition: new FormControl<'CREDITO' | 'CONTADO'>('CREDITO', { nonNullable: true }),
    bankAccountId: new FormControl<string | null>(null),
    /** Slice 15b (BR-POS-011, D2): the transfer's reference of a sale received on a bank account. */
    paymentReference: new FormControl('', { nonNullable: true }),
    notes: new FormControl('', { nonNullable: true, validators: [Validators.maxLength(SALE_NOTES_LENGTH)] }),
    lines: this.lines
  });
  protected readonly cash = toSignal(this.form.controls.condition.valueChanges.pipe(startWith(this.form.controls.condition.value)), {
    initialValue: 'CREDITO' as const
  });
  private readonly tick = signal(0);
  protected readonly totalText = computed(() => {
    this.tick();
    return formatMoney(assetSaleTotal(this.lines.controls.map((row) => ({ unitPrice: row.controls.unitPrice.value }))));
  });
  protected readonly assetOptions = computed<ComboOption[]>(() =>
    (this.choices()?.assets ?? []).map((a) => ({ value: a.assetId, code: a.code, label: a.description }))
  );
  protected readonly conditionOptions = computed<SelectOption[]>(() => [
    { value: 'CREDITO', label: this.translate.instant('sales.condition.CREDITO') as string },
    { value: 'CONTADO', label: this.translate.instant('sales.assetSale.cashOnBank') as string }
  ]);

  constructor() {
    this.addLine();
    // A cash sale names its bank account; a credit one has none (the server refuses it, UC-SAL-003 A14).
    this.form.controls.condition.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((condition) => {
      const bank = this.form.controls.bankAccountId;
      bank.setValidators(condition === 'CONTADO' ? [Validators.required] : []);
      if (condition !== 'CONTADO') bank.setValue(null, { emitEvent: false });
      bank.updateValueAndValidity({ emitEvent: false });
      const reference = this.form.controls.paymentReference;
      reference.setValidators(condition === 'CONTADO' ? [referenceValidator] : []);
      if (condition !== 'CONTADO') reference.setValue('', { emitEvent: false });
      reference.updateValueAndValidity({ emitEvent: false });
    });
  }

  ngOnInit(): void {
    void this.start();
  }

  protected async start(): Promise<void> {
    this.load.set({ state: 'loading' });
    try {
      const canBanks = this.session.can('bank.read');
      const [customers, dimensions, banks, movements] = await Promise.all([
        loadCustomers(this.customersApi, 'ACTIVO'),
        loadDimensionOptions(this.dimensions),
        canBanks ? loadBankAccounts(this.treasury).catch(() => []) : Promise.resolve([]),
        firstValueFrom(
          this.assetsApi.listFixedAssetMovements({ query: { kind: ['VENTA'], status: ['APROBADO'], size: PAGE_SIZE, page: 1 } })
        )
      ]);
      this.load.set({
        state: 'ready',
        choices: {
          customers: customers.map((c) => ({ value: c.id, code: c.code, label: c.legalName })),
          branches: dimensions.branches,
          banks: banks.map((b) => ({ value: b.id, label: b.name })),
          assets: sellableAssets(movements.items, this.today)
        }
      });
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  protected addLine(): void {
    if (this.lines.length >= MAX_ASSET_LINES) return;
    const row: Line = new FormGroup({
      assetId: new FormControl<string | null>(null, { validators: [Validators.required] }),
      unitPrice: new FormControl<number | null>(null, { validators: [Validators.required, Validators.min(1)] })
    });
    // The authorised minimum is the price offered; the seller may ask more.
    row.controls.assetId.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((id) => {
      const asset = this.choices()?.assets.find((a) => a.assetId === id);
      if (asset && (row.controls.unitPrice.value ?? 0) < asset.minimum) row.controls.unitPrice.setValue(asset.minimum);
    });
    row.controls.unitPrice.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe(() => this.tick.update((n) => n + 1));
    this.lines.push(row);
    this.tick.update((n) => n + 1);
  }

  protected removeLine(index: number): void {
    if (this.lines.length > 1) this.lines.removeAt(index);
    this.tick.update((n) => n + 1);
  }

  /** The authorised minimum and its last day, under the asset chosen on the line. */
  protected minimumHint(row: Line): string {
    const asset = this.choices()?.assets.find((a) => a.assetId === row.controls.assetId.value);
    return asset ? `${formatMoney(asset.minimum)} · ${formatDate(asset.until)}` : '';
  }

  protected openAssets(): void {
    void this.router.navigate(['/activos-fijos/maestro'], { state: this.origin.from() });
  }

  protected async save(): Promise<void> {
    if (this.saving()) return;
    this.failure.set(null);
    const chosen = this.lines.controls.map((row) => row.controls.assetId.value);
    this.lines.controls.forEach((row, index) => {
      const asset = this.choices()?.assets.find((a) => a.assetId === row.controls.assetId.value);
      if (chosen.indexOf(row.controls.assetId.value) !== index) row.controls.assetId.setErrors(serverError('sales.assetSale.repeated'));
      else if (asset && belowMinimum(row.controls.unitPrice.value, asset.minimum))
        row.controls.unitPrice.setErrors(serverError('sales.assetSale.belowMinimum', { minimum: formatMoney(asset.minimum) }));
    });
    this.form.markAllAsTouched();
    if (this.form.invalid) {
      this.failure.set({ key: 'sales.form.invalid', params: {} });
      return;
    }
    const value = this.form.getRawValue();
    const customer = this.choices()?.customers.find((c) => c.value === value.customerId);
    const total = assetSaleTotal(value.lines);
    this.saving.set(true);
    const confirmed = await firstValueFrom(
      this.confirm.confirm({
        title: 'sales.assetSale.confirm.title',
        message: 'sales.assetSale.confirm.message',
        warning: 'sales.assetSale.confirm.warning',
        params: { total: formatMoney(total), customer: customer?.label ?? '' },
        confirmLabel: 'sales.assetSale.confirm.confirm',
        icon: 'task_alt'
      })
    );
    if (!confirmed) {
      this.saving.set(false);
      return;
    }
    const body = assetSaleBody(
      {
        customerId: value.customerId!,
        saleDate: value.saleDate,
        branchId: value.branchId!,
        condition: value.condition,
        bankAccountId: value.bankAccountId,
        paymentReference: value.paymentReference,
        notes: value.notes
      },
      value.lines.map((line) => ({ assetId: line.assetId!, unitPrice: line.unitPrice! }))
    );
    try {
      const sale = await firstValueFrom(this.api.issueSale({ header: { 'Idempotency-Key': this.key.current() } }, body));
      this.key.renew();
      this.toast.success('sales.assetSale.done', { number: sale.number ?? '' });
      void this.router.navigate(['/ventas', sale.id]);
    } catch (error) {
      this.refused(toApiError(error));
    } finally {
      this.saving.set(false);
    }
  }

  /** A field error goes under its field; any other refusal on the page's error line (UC-SAL-003 E26). */
  private refused(error: ApiError): void {
    // A refusal is final for this body: the next try is a new request. A lost answer or a lock wait keeps the key.
    if (error.status >= 400 && error.status < 500 && error.code !== 'IDEMPOTENCY_IN_PROGRESS') this.key.renew();
    for (const item of error.fieldErrors) {
      const control = this.controlOf(item.field);
      if (!control) continue;
      control.setErrors(serverError(fieldErrorKey(item.code), item.params as Record<string, unknown>));
      control.markAsTouched();
    }
    const params = { ...error.params } as Record<string, unknown>;
    if (typeof params['minimum'] === 'number') params['minimum'] = formatMoney(params['minimum']);
    this.failure.set({ key: error.fieldErrors.length > 0 ? 'sales.form.invalid' : errorKey(error.code), params });
  }

  private controlOf(path: string) {
    const line = /^lines\[(\d+)\]\.(fixedAssetId|unitPrice)$/.exec(path);
    if (line) {
      const row = this.lines.at(Number(line[1]));
      return line[2] === 'fixedAssetId' ? row?.controls.assetId : row?.controls.unitPrice;
    }
    const names: Record<string, FormControl | undefined> = {
      customerId: this.form.controls.customerId,
      saleDate: this.form.controls.saleDate,
      branchId: this.form.controls.branchId,
      receivedIn: this.form.controls.bankAccountId,
      'receivedIn.bankAccountId': this.form.controls.bankAccountId,
      'receivedIn.reference': this.form.controls.paymentReference,
      notes: this.form.controls.notes
    };
    return names[path];
  }
}
