import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import type { SaleResponse } from '@bba/api';
import { CliApi } from '@bba/api/cli';
import { DimApi } from '@bba/api/dim';
import { SalApi } from '@bba/api/sal';
import { type ApiError, OriginNav, SessionStore, errorKey, toApiError } from '@bba/core';
import {
  ButtonComponent,
  ButtonToggleGroupComponent,
  type ComboOption,
  ComboboxComponent,
  DateInputComponent,
  EmptyStateComponent,
  ErrorStateComponent,
  FiltersBarComponent,
  PageHeaderComponent,
  SearchComponent,
  type SelectOption,
  SelectComponent,
  SortHeaderComponent,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  ToastService,
  type ToggleOption,
  formatDate,
  formatMoney
} from '@bba/ui';
import { canLookUpDimensions, loadDimensionOptions } from '@bba/widgets';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { debounceTime, firstValueFrom } from 'rxjs';
import {
  CONDITIONS,
  DEFAULT_SALE_SORT,
  FEL_STATUSES,
  FEL_TONE,
  type FelStatus,
  SALE_STATUSES,
  conditionFilterOf,
  dateFilterOf,
  dteOf,
  felFilterOf,
  idFilterOf,
  paidByCollections,
  openFilterOf,
  pageOf,
  saleListQuery,
  saleSortOf,
  searchOf,
  statusFilterOf
} from '../sale-rules';
import { loadCustomers } from './sale-choices';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; items: SaleResponse[]; hasNext: boolean };

const SIZE = 50;

/**
 * "Facturas de venta" (UC-SAL-001): the company's sales, newest sale date first, filtered by the FEL state chips, the record (issued
 * or annulled), the condition, the customer, the balance (7b-2: "Con saldo" or "Sin saldo"), the branch, the dates and a search of
 * the VTA or DTE number, the receiver's name or NIT; sortable by number, date, total and due date; all in the URL (`?fel=&estado=
 * &condicion=&cliente=&saldo=si|no&sucursal=&desde=&hasta=&q=&orden=&pagina=`). No total: pages say only whether there is a next
 * one. `fel=PENDIENTE` lists what still waits for the certifier. "Saldo" is the total less the posted receipts, and a credit sale
 * collected in full reads "Pagada" beside its FEL state (7b-2).
 * A row opens the sale's page; "Nueva factura" for who holds `sale.create` (UC-SAL-003).
 */
@Component({
  selector: 'bba-sales-page',
  imports: [
    RouterLink,
    PageHeaderComponent,
    ButtonComponent,
    ButtonToggleGroupComponent,
    FiltersBarComponent,
    SearchComponent,
    ComboboxComponent,
    SelectComponent,
    DateInputComponent,
    TableComponent,
    SortHeaderComponent,
    SpinnerComponent,
    ErrorStateComponent,
    EmptyStateComponent,
    StatusTagComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-page-header [title]="'sales.list.title' | translate" [subtitle]="'sales.list.subtitle' | translate" [back]="back">
      <div actions>
        @if (canCreate) {
          <bba-button variant="filled" icon="add" data-testid="new-sale" [label]="'sales.list.new' | translate" (clicked)="create()" />
          @if (canAssets) {
            <bba-button
              variant="outlined"
              icon="sell"
              data-testid="new-asset-sale"
              [label]="'sales.list.newAsset' | translate"
              (clicked)="createAssetSale()"
            />
          }
        }
      </div>
    </bba-page-header>

    <bba-button-toggle-group
      data-testid="fel-chips"
      [label]="'sales.list.felStatus' | translate"
      [options]="felOptions"
      [selected]="felFilter()"
      (selectedChange)="pickFel($event)"
    />

    <bba-filters-bar [active]="filtered()" (clear)="clearFilters()">
      @for (key of [searchKey()]; track key) {
        <bba-search
          class="search"
          data-testid="sale-search"
          [label]="'sales.list.search' | translate"
          [value]="qFilter() ?? ''"
          (valueChange)="search($event)"
        />
      }
      @if (canCustomers) {
        <bba-combobox
          class="wide"
          data-testid="customer-filter"
          [label]="'sales.sale.customer' | translate"
          [control]="customer"
          [options]="customerChoices()"
        />
      }
      @if (canDimensions) {
        <bba-combobox
          class="wide"
          data-testid="branch-filter"
          [label]="'sales.sale.branch' | translate"
          [control]="branch"
          [options]="branchChoices()"
        />
      }
      <bba-select
        class="narrow"
        data-testid="status-filter"
        [label]="'sales.list.record' | translate"
        [control]="status"
        [options]="statusOptions"
        [emptyLabel]="'sales.list.anyRecord' | translate"
      />
      <bba-select
        class="narrow"
        data-testid="open-filter"
        [label]="'sales.list.balance' | translate"
        [control]="open"
        [options]="openOptions"
        [emptyLabel]="'sales.list.anyBalance' | translate"
      />
      <bba-select
        class="narrow"
        data-testid="condition-filter"
        [label]="'sales.sale.condition' | translate"
        [control]="condition"
        [options]="conditionOptions"
        [emptyLabel]="'sales.list.anyCondition' | translate"
      />
      <bba-date-input class="date" [label]="'sales.list.from' | translate" [control]="from" name="desde" />
      <bba-date-input class="date" [label]="'sales.list.to' | translate" [control]="to" name="hasta" />
    </bba-filters-bar>

    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'sales.list.loading' | translate" />
      }
      @case ('error') {
        <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
      }
      @default {
        @if ($any(load()).items.length === 0 && page() === 1) {
          @if (filtered()) {
            <bba-empty-state variant="filtered" (clearFilters)="clearFilters()" />
          } @else {
            <bba-empty-state
              icon="sell"
              [title]="'sales.list.emptyTitle' | translate"
              [body]="(canCreate ? 'sales.list.emptyBody' : 'sales.list.emptyBodyReader') | translate"
            />
          }
        } @else {
          <bba-table
            data-testid="sales"
            [label]="'sales.list.title' | translate"
            [sort]="sort()"
            [paged]="page() > 1 || $any(load()).hasNext"
            [page]="page()"
            [hasNext]="$any(load()).hasNext"
            (sortChange)="sortBy($event)"
            (pageChange)="goToPage($event)"
          >
            <thead>
              <tr>
                <th bba-sort-header="number" [label]="'sales.sale.number' | translate"></th>
                <th class="hide-xs" bba-sort-header="saleDate" [label]="'sales.sale.date' | translate"></th>
                <th scope="col">{{ 'sales.sale.customer' | translate }}</th>
                <th scope="col" class="hide-sm">{{ 'sales.sale.dte' | translate }}</th>
                <th scope="col" class="hide-sm">{{ 'sales.sale.condition' | translate }}</th>
                <th class="num" bba-sort-header="total" [label]="'sales.sale.total' | translate"></th>
                <th scope="col" class="num hide-xs">{{ 'sales.sale.balance' | translate }}</th>
                <th class="wide-col" bba-sort-header="dueDate" [label]="'sales.sale.dueDate' | translate"></th>
                <th scope="col">{{ 'sales.sale.felStatus' | translate }}</th>
              </tr>
            </thead>
            <tbody>
              @for (sale of $any(load()).items; track sale.id) {
                <tr [attr.data-id]="sale.id" [attr.data-number]="sale.number">
                  <th scope="row" class="cell-nowrap">
                    <a class="mono link" data-testid="sale-link" [routerLink]="['/ventas', sale.id]" [state]="origin.from()">{{
                      sale.number
                    }}</a>
                    <span class="caption text-secondary date-inline">{{ date(sale.saleDate) }}</span>
                  </th>
                  <td class="cell-nowrap hide-xs">{{ date(sale.saleDate) }}</td>
                  <td data-testid="sale-receiver">
                    <span class="block">{{ sale.receiver.name }}</span>
                    <span class="caption text-secondary mono">{{
                      (sale.receiver.idKind === 'CUI' ? 'sales.sale.cui' : 'sales.sale.nit') | translate: { nit: sale.receiver.nit }
                    }}</span>
                  </td>
                  <td class="mono cell-nowrap hide-sm" data-testid="sale-dte">{{ dte(sale) ?? '—' }}</td>
                  <td class="hide-sm">{{ label('condition.' + sale.condition, sale.condition) }}</td>
                  <td class="num cell-nowrap" data-testid="sale-total">{{ money(sale.total) }}</td>
                  <td class="num cell-nowrap hide-xs" data-testid="sale-balance">{{ money(sale.balance) }}</td>
                  <td class="cell-nowrap wide-col">{{ date(sale.dueDate) }}</td>
                  <td>
                    <div class="tags">
                      <bba-status-tag data-testid="sale-status" [tone]="tone(sale.felStatus)" [label]="felLabel(sale.felStatus)" />
                      @if (sale.kind === 'ANTICIPO') {
                        <!-- Slice 14f (A18): a customer's advance. -->
                        <bba-status-tag data-testid="sale-kind" tone="info" [label]="'sales.kind.ANTICIPO' | translate" />
                      }
                      @if (paid(sale)) {
                        <bba-status-tag data-testid="sale-paid" tone="info" [label]="'sales.paid' | translate" />
                      }
                    </div>
                  </td>
                </tr>
              }
            </tbody>
          </bba-table>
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
    .search {
      flex: 1 1 16rem;
    }
    .wide {
      flex: 1 1 14rem;
    }
    .narrow {
      flex: 0 1 11rem;
      @include bp.down(xs) {
        flex: 1 1 100%;
      }
    }
    .date {
      flex: 0 0 10rem;
      @include bp.down(xs) {
        flex: 1 1 8rem;
      }
    }
    .block,
    .caption {
      display: block;
    }
    .tags {
      display: flex;
      flex-wrap: wrap;
      gap: var(--space-1);
    }
    .caption {
      font-size: var(--font-size-caption);
    }
    .hide-sm {
      @include bp.down(sm) {
        display: none;
      }
    }
    /* Below xl the due date is on the sale's page. */
    .wide-col {
      display: none;
      @include bp.up(xl) {
        display: table-cell;
      }
    }
    .date-inline {
      display: none;
      font-weight: var(--font-weight-regular);
      @include bp.down(xs) {
        display: block;
      }
    }
  `
})
export class SalesPage implements OnInit {
  readonly fel = input<string | undefined>();
  readonly estado = input<string | undefined>();
  readonly condicion = input<string | undefined>();
  readonly cliente = input<string | undefined>();
  readonly saldo = input<string | undefined>();
  readonly sucursal = input<string | undefined>();
  readonly desde = input<string | undefined>();
  readonly hasta = input<string | undefined>();
  readonly q = input<string | undefined>();
  readonly orden = input<string | undefined>();
  readonly pagina = input<string | undefined>();

  private readonly api = inject(SalApi);
  private readonly customers = inject(CliApi);
  private readonly dimensions = inject(DimApi);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  private readonly router = inject(Router);
  private readonly destroy = inject(DestroyRef);
  private readonly session = inject(SessionStore);
  protected readonly origin = inject(OriginNav);
  /** SALES-05: opened from the aging with a customer filter, "Volver a Saldos por cobrar"; from the menu there is no origin and no link. */
  protected readonly back = this.originBack();

  protected readonly canCreate = this.session.can('sale.create');
  /** UC-SAL-003 A14: the invoice of fixed assets lists the authorised assets (`fixed_asset.read`). */
  protected readonly canAssets = this.session.can('fixed_asset.read');
  protected readonly canCustomers = this.session.can('customer.read');
  protected readonly canDimensions = canLookUpDimensions((code) => this.session.can(code));
  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly customerChoices = signal<ComboOption[]>([]);
  protected readonly branchChoices = signal<ComboOption[]>([]);
  protected readonly customer = new FormControl<string | null>(null);
  protected readonly branch = new FormControl<string | null>(null);
  protected readonly status = new FormControl<string | null>(null);
  protected readonly condition = new FormControl<string | null>(null);
  protected readonly open = new FormControl<string | null>(null);
  protected readonly from = new FormControl('', { nonNullable: true });
  protected readonly to = new FormControl('', { nonNullable: true });
  protected readonly searchKey = signal(0);
  protected readonly felOptions: ToggleOption[] = FEL_STATUSES.map((value) => ({ value, label: this.label(`felChip.${value}`, value) }));
  protected readonly statusOptions: SelectOption[] = SALE_STATUSES.map((value) => ({
    value,
    label: this.label(`saleStatus.${value}`, value)
  }));
  protected readonly conditionOptions: SelectOption[] = CONDITIONS.map((value) => ({
    value,
    label: this.label(`condition.${value}`, value)
  }));
  /** 7b-2: "Con saldo" (a live credit sale with a balance) and "Sin saldo" (UC-SAL-001 A2). */
  protected readonly openOptions: SelectOption[] = [
    { value: 'si', label: this.label('list.open', 'si') },
    { value: 'no', label: this.label('list.closed', 'no') }
  ];
  private generation = 0;

  protected readonly felFilter = computed(() => felFilterOf(this.fel()));
  protected readonly statusFilter = computed(() => statusFilterOf(this.estado()));
  protected readonly conditionFilter = computed(() => conditionFilterOf(this.condicion()));
  protected readonly customerFilter = computed(() => idFilterOf(this.cliente()));
  protected readonly openFilter = computed(() => openFilterOf(this.saldo()));
  protected readonly branchFilter = computed(() => idFilterOf(this.sucursal()));
  protected readonly fromFilter = computed(() => dateFilterOf(this.desde()));
  protected readonly toFilter = computed(() => dateFilterOf(this.hasta()));
  protected readonly qFilter = computed(() => searchOf(this.q()));
  protected readonly sort = computed(() => saleSortOf(this.orden()));
  protected readonly page = computed(() => pageOf(this.pagina()));
  protected readonly filtered = computed(
    () =>
      this.felFilter().length > 0 ||
      !!(
        this.statusFilter() ||
        this.conditionFilter() ||
        this.customerFilter() ||
        this.openFilter() !== null ||
        this.branchFilter() ||
        this.fromFilter() ||
        this.toFilter() ||
        this.qFilter()
      )
  );

  constructor() {
    effect(() => {
      this.felFilter();
      this.statusFilter();
      this.conditionFilter();
      this.customerFilter();
      this.openFilter();
      this.branchFilter();
      this.fromFilter();
      this.toFilter();
      this.qFilter();
      this.sort();
      this.page();
      untracked(() => void this.reload());
    });
  }

  ngOnInit(): void {
    this.customer.setValue(this.customerFilter(), { emitEvent: false });
    this.branch.setValue(this.branchFilter(), { emitEvent: false });
    this.status.setValue(this.statusFilter(), { emitEvent: false });
    this.condition.setValue(this.conditionFilter(), { emitEvent: false });
    const open = this.openFilter();
    this.open.setValue(open === null ? null : open ? 'si' : 'no', { emitEvent: false });
    this.open.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => this.navigate({ saldo: value, pagina: null }));
    this.from.setValue(this.fromFilter() ?? '', { emitEvent: false });
    this.to.setValue(this.toFilter() ?? '', { emitEvent: false });
    this.customer.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => this.navigate({ cliente: value, pagina: null }));
    this.branch.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => this.navigate({ sucursal: value, pagina: null }));
    this.status.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => this.navigate({ estado: value, pagina: null }));
    this.condition.valueChanges
      .pipe(takeUntilDestroyed(this.destroy))
      .subscribe((value) => this.navigate({ condicion: value, pagina: null }));
    this.from.valueChanges.pipe(debounceTime(150), takeUntilDestroyed(this.destroy)).subscribe((value) => this.dateChanged('desde', value));
    this.to.valueChanges.pipe(debounceTime(150), takeUntilDestroyed(this.destroy)).subscribe((value) => this.dateChanged('hasta', value));
    if (this.canCustomers) void this.loadCustomerChoices();
    if (this.canDimensions) void this.loadBranchChoices();
  }

  protected tone(status: FelStatus) {
    return FEL_TONE[status] ?? 'neutral';
  }

  protected felLabel(status: string): string {
    return this.label(`felStatus.${status}`, status);
  }

  protected paid(sale: SaleResponse): boolean {
    return paidByCollections(sale);
  }

  protected dte(sale: SaleResponse): string | null {
    return dteOf(sale);
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  protected date(iso: string): string {
    return formatDate(iso);
  }

  protected pickFel(statuses: readonly string[]): void {
    const ordered = FEL_STATUSES.filter((status) => statuses.includes(status));
    this.navigate({ fel: ordered.length === 0 ? null : ordered.join(','), pagina: null });
  }

  protected search(text: string): void {
    this.navigate({ q: searchOf(text), pagina: null });
  }

  /** A date reaches the URL only when it is complete and real, or when the box is emptied. */
  private dateChanged(name: 'desde' | 'hasta', value: string): void {
    if (value === '' || dateFilterOf(value)) this.navigate({ [name]: value === '' ? null : value, pagina: null });
  }

  protected sortBy(sort: string): void {
    this.navigate({ orden: sort === DEFAULT_SALE_SORT ? null : sort, pagina: null });
  }

  protected goToPage(page: number): void {
    this.navigate({ pagina: page === 1 ? null : page });
  }

  protected clearFilters(): void {
    for (const control of [this.customer, this.branch, this.status, this.condition, this.open])
      control.setValue(null, { emitEvent: false });
    this.from.setValue('', { emitEvent: false });
    this.to.setValue('', { emitEvent: false });
    this.searchKey.update((key) => key + 1);
    this.navigate({
      fel: null,
      estado: null,
      condicion: null,
      cliente: null,
      saldo: null,
      sucursal: null,
      desde: null,
      hasta: null,
      q: null,
      pagina: null
    });
  }

  /** The page that opened this list, when one did: only a list opened from another page (the aging) names a way back. */
  private originBack() {
    const back = this.origin.back({ url: '/ventas', label: this.translate.instant('sales.list.title') as string });
    return back.fromOrigin ? back : null;
  }

  protected create(): void {
    void this.router.navigate(['/ventas/nueva'], { state: this.origin.from() });
  }

  protected createAssetSale(): void {
    void this.router.navigate(['/ventas/activos-fijos'], { state: this.origin.from() });
  }

  private navigate(params: Record<string, string | number | null>): void {
    void this.router.navigate([], { queryParams: params, queryParamsHandling: 'merge' });
  }

  /** Every customer, stopped ones too (their sales stay listed); a failure leaves the filter empty. */
  private async loadCustomerChoices(): Promise<void> {
    try {
      const customers = await loadCustomers(this.customers);
      this.customerChoices.set(customers.map((customer) => ({ value: customer.id, code: customer.code, label: customer.legalName })));
    } catch {
      this.customerChoices.set([]);
    }
  }

  private async loadBranchChoices(): Promise<void> {
    try {
      this.branchChoices.set([...(await loadDimensionOptions(this.dimensions)).branches]);
    } catch (error) {
      // A refused or failed lookup is said, never read as \"no branches\" (BR-AUTH-017).
      this.branchChoices.set([]);
      this.toast.error(errorKey(toApiError(error).code));
    }
  }

  protected async reload(): Promise<void> {
    const generation = ++this.generation;
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      const query = saleListQuery(
        {
          fel: this.fel(),
          estado: this.estado(),
          condicion: this.condicion(),
          cliente: this.cliente(),
          saldo: this.saldo(),
          sucursal: this.sucursal(),
          desde: this.desde(),
          hasta: this.hasta(),
          q: this.q(),
          orden: this.orden(),
          pagina: this.pagina()
        },
        SIZE
      );
      const answer = await firstValueFrom(this.api.listSales({ query }));
      if (generation === this.generation) this.load.set({ state: 'ready', items: answer.items, hasNext: answer.page.hasNext });
    } catch (error) {
      if (generation === this.generation) this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  /** A label of the area, or the raw code when it has none. */
  protected label(key: string, raw: string): string {
    const full = `sales.${key}`;
    const text = this.translate.instant(full) as string;
    return text === full ? raw : text;
  }
}
