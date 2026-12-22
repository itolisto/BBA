import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import type { PurchaseOrderResponse } from '@bba/api';
import { InvApi } from '@bba/api/inv';
import { PurApi } from '@bba/api/pur';
import { SupApi } from '@bba/api/sup';
import { type ApiError, OriginNav, SessionStore, toApiError } from '@bba/core';
import {
  ReasonComponent,
  ButtonComponent,
  ButtonToggleGroupComponent,
  ComboboxComponent,
  DateInputComponent,
  EmptyStateComponent,
  ErrorStateComponent,
  FiltersBarComponent,
  formatDate,
  formatMoney,
  InfoTipComponent,
  PageHeaderComponent,
  SearchComponent,
  SortHeaderComponent,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  type ComboOption,
  type ToggleOption
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { debounceTime, firstValueFrom } from 'rxjs';
import {
  DEFAULT_ORDER_SORT,
  ORDER_STATUSES,
  ORDER_TONE,
  type OrderStatus,
  dateFilterOf,
  idFilterOf,
  orderListQuery,
  orderPageOf,
  orderSortOf,
  REVISION_TRAY,
  isTray,
  searchOf,
  statusFilterOf,
  TRAYS
} from '../order-rules';
import { branchOptions, loadBranches, loadSuppliers, supplierOptions } from '@bba/widgets';

type Load =
  { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; items: PurchaseOrderResponse[]; hasNext: boolean };

const SIZE = 50;

/**
 * "Órdenes de compra" (UC-PUR-001): the company's orders, newest order date first, filtered by the trays ("Por revisar" and
 * "Por autorizar", the step an open order waits for, `awaiting`, R3: a level-2 order waits for its authorisation while still
 * pending review; since slice 12c stage 5 also "Revisiones por aprobar", the orders with a pending revision, `revision=PENDIENTE`),
 * the status chips, supplier, branch, dates and a number search, sortable by date, number and total; all in the
 * URL (`?bandeja=revisar&estado=PENDIENTE_REVISION&proveedor=&sucursal=&desde=&hasta=&q=&orden=&pagina=`). No total:
 * pages say only whether there is a next one. The supplier and branch filters are offered to who may read their source
 * (`supplier.read`, `stock.read`). "Nueva orden" for who holds `purchase_order.create` (UC-PUR-003); a row opens the order.
 */
@Component({
  selector: 'bba-orders-page',
  imports: [
    ReasonComponent,
    RouterLink,
    PageHeaderComponent,
    ButtonComponent,
    ButtonToggleGroupComponent,
    FiltersBarComponent,
    SearchComponent,
    ComboboxComponent,
    DateInputComponent,
    TableComponent,
    SortHeaderComponent,
    SpinnerComponent,
    ErrorStateComponent,
    EmptyStateComponent,
    InfoTipComponent,
    StatusTagComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-page-header [title]="'purchasing.list.title' | translate" [subtitle]="'purchasing.list.subtitle' | translate">
      <div actions>
        @if (canCreate) {
          <bba-button
            variant="filled"
            icon="add"
            data-testid="new-order"
            [label]="'purchasing.list.new' | translate"
            (clicked)="create()"
          />
        }
      </div>
    </bba-page-header>

    <div class="chip-row">
      <span class="chip-label text-secondary">{{ 'purchasing.list.trayLabel' | translate }}</span>
      <bba-info-tip text="purchasing.list.trayTip" [topic]="'purchasing.list.trayLabel' | translate" />
      <bba-button-toggle-group
        data-testid="tray-chips"
        [label]="'purchasing.list.tray' | translate"
        [options]="trayOptions"
        [multiple]="false"
        [selected]="trayFilter()"
        (selectedChange)="pickTray($event)"
      />
    </div>

    <div class="chip-row">
      <span class="chip-label text-secondary">{{ 'purchasing.list.statusLabel' | translate }}</span>
      <bba-button-toggle-group
        data-testid="status-chips"
        [label]="'purchasing.list.status' | translate"
        [options]="statusOptions"
        [selected]="statusFilter()"
        (selectedChange)="pickStatuses($event)"
      />
    </div>

    <bba-filters-bar [active]="filtered()" (clear)="clearFilters()">
      @for (key of [searchKey()]; track key) {
        <bba-search
          class="search"
          data-testid="number-search"
          [label]="'purchasing.list.search' | translate"
          [value]="qFilter() ?? ''"
          (valueChange)="search($event)"
        />
      }
      @if (canSuppliers) {
        <bba-combobox
          class="supplier"
          data-testid="supplier-filter"
          [label]="'purchasing.list.supplier' | translate"
          [control]="supplier"
          [options]="supplierChoices()"
        />
      }
      @if (canBranches) {
        <bba-combobox
          class="branch"
          data-testid="branch-filter"
          [label]="'purchasing.list.branch' | translate"
          [control]="branch"
          [options]="branchChoices()"
        />
      }
      <bba-date-input class="date" [label]="'purchasing.list.from' | translate" [control]="from" name="desde" />
      <bba-date-input class="date" [label]="'purchasing.list.to' | translate" [control]="to" name="hasta" />
    </bba-filters-bar>

    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'purchasing.list.loading' | translate" />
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
              icon="shopping_cart"
              [title]="'purchasing.list.emptyTitle' | translate"
              [body]="(canCreate ? 'purchasing.list.emptyBody' : 'purchasing.list.emptyBodyReader') | translate"
            />
          }
        } @else {
          <bba-table
            data-testid="orders"
            [label]="'purchasing.list.title' | translate"
            [sort]="sort()"
            [paged]="true"
            [page]="page()"
            [hasNext]="$any(load()).hasNext"
            (sortChange)="sortBy($event)"
            (pageChange)="goToPage($event)"
          >
            <thead>
              <tr>
                <th bba-sort-header="number" [label]="'purchasing.order.number' | translate"></th>
                <th class="hide-xs" bba-sort-header="orderDate" [label]="'purchasing.order.orderDate' | translate"></th>
                <th scope="col">{{ 'purchasing.order.supplier' | translate }}</th>
                <th scope="col" class="branch-col">{{ 'purchasing.order.branch' | translate }}</th>
                <th scope="col" class="num lines-col">{{ 'purchasing.order.lineCount' | translate }}</th>
                <th class="num" bba-sort-header="total" [label]="'purchasing.order.total' | translate"></th>
                <th scope="col" class="num hide-xs">
                  {{ 'purchasing.order.level' | translate
                  }}<bba-info-tip text="purchasing.order.levelTip" [topic]="'purchasing.order.level' | translate" />
                </th>
                <th scope="col">{{ 'purchasing.order.status' | translate }}</th>
              </tr>
            </thead>
            <tbody>
              @for (order of $any(load()).items; track order.id) {
                <tr [attr.data-id]="order.id" [attr.data-number]="order.number">
                  <th scope="row" class="cell-nowrap">
                    <a class="mono link" data-testid="order-link" [routerLink]="['/compras/ordenes', order.id]" [state]="origin.from()">{{
                      order.number
                    }}</a>
                    <!-- On a phone the date goes under the number, and the level is on the order's page. -->
                    <span class="caption text-secondary date-inline">{{ date(order.orderDate) }}</span>
                  </th>
                  <td class="cell-nowrap hide-xs">{{ date(order.orderDate) }}</td>
                  <td>
                    <span class="supplier-name">{{ order.supplier.legalName }}</span>
                    <span class="caption text-secondary branch-inline">{{ order.branch.name }}</span>
                  </td>
                  <td class="branch-col">{{ order.branch.name }}</td>
                  <td class="num lines-col">{{ order.lineCount }}</td>
                  <td class="num cell-nowrap" data-testid="order-total">{{ money(order.total) }}</td>
                  <td class="num hide-xs" data-testid="order-level">{{ order.approvalLevel }}</td>
                  <td>
                    <bba-status-tag data-testid="order-status" [tone]="tone(order.status)" [label]="statusLabel(order.status)" />
                    @if (order.barred; as bar) {
                      <bba-reason class="barred" data-testid="barred" [text]="'purchasing.barred.' + bar.role" />
                    }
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
    .chip-row {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: var(--space-2);
    }
    .chip-label {
      font-weight: var(--font-weight-semibold);
    }
    :host {
      display: flex;
      flex-direction: column;
      gap: var(--space-4);
    }
    .search {
      flex: 0 1 14rem;
      @include bp.down(xs) {
        flex: 1 1 100%;
      }
    }
    .supplier {
      flex: 1 1 16rem;
    }
    .branch {
      flex: 0 1 14rem;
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
    .supplier-name {
      display: block;
    }
    .caption {
      display: block;
      font-size: var(--font-size-caption);
    }
    /* From sm to lg the branch goes under the supplier, so the row fits beside the menu; on a phone it is on the order's page. */
    .branch-col {
      display: none;
      @include bp.up(lg) {
        display: table-cell;
      }
    }
    .branch-inline {
      @include bp.down(xs) {
        display: none;
      }
      @include bp.up(lg) {
        display: none;
      }
    }
    .date-inline {
      display: none;
      font-weight: var(--font-weight-regular);
      @include bp.down(xs) {
        display: block;
      }
    }
    .lines-col {
      @include bp.down(xs) {
        display: none;
      }
    }
  `
})
export class OrdersPage implements OnInit {
  readonly bandeja = input<string | undefined>();
  readonly estado = input<string | undefined>();
  readonly proveedor = input<string | undefined>();
  readonly sucursal = input<string | undefined>();
  readonly desde = input<string | undefined>();
  readonly hasta = input<string | undefined>();
  readonly q = input<string | undefined>();
  readonly orden = input<string | undefined>();
  readonly pagina = input<string | undefined>();

  private readonly api = inject(PurApi);
  private readonly suppliers = inject(SupApi);
  private readonly inventory = inject(InvApi);
  private readonly translate = inject(TranslateService);
  private readonly router = inject(Router);
  protected readonly origin = inject(OriginNav);
  private readonly destroy = inject(DestroyRef);
  private readonly session = inject(SessionStore);

  protected readonly canCreate = this.session.can('purchase_order.create');
  protected readonly canSuppliers = this.session.can('supplier.read');
  protected readonly canBranches = this.session.can('stock.read');
  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly supplierChoices = signal<ComboOption[]>([]);
  protected readonly branchChoices = signal<ComboOption[]>([]);
  protected readonly supplier = new FormControl<string | null>(null);
  protected readonly branch = new FormControl<string | null>(null);
  protected readonly from = new FormControl('', { nonNullable: true });
  protected readonly to = new FormControl('', { nonNullable: true });
  protected readonly searchKey = signal(0);
  protected readonly statusOptions: ToggleOption[] = ORDER_STATUSES.map((value) => ({
    value,
    label: this.label(`chip.${value}`, value)
  }));
  // The approval's trays, then "Revisiones por aprobar" (UC-PUR-001 `revision=PENDIENTE`, BR-PUR-010; slice 12c stage 5).
  protected readonly trayOptions: ToggleOption[] = [...Object.keys(TRAYS), REVISION_TRAY].map((value) => ({
    value,
    label: this.label(`tray.${value}`, value)
  }));
  private generation = 0;

  protected readonly trayFilter = computed(() => (isTray(this.bandeja()) ? [this.bandeja()!] : []));
  protected readonly statusFilter = computed(() => statusFilterOf(this.estado()));
  protected readonly supplierFilter = computed(() => idFilterOf(this.proveedor()));
  protected readonly branchFilter = computed(() => idFilterOf(this.sucursal()));
  protected readonly fromFilter = computed(() => dateFilterOf(this.desde()));
  protected readonly toFilter = computed(() => dateFilterOf(this.hasta()));
  protected readonly qFilter = computed(() => searchOf(this.q()));
  protected readonly sort = computed(() => orderSortOf(this.orden()));
  protected readonly page = computed(() => orderPageOf(this.pagina()));
  protected readonly filtered = computed(
    () =>
      this.statusFilter().length > 0 ||
      this.trayFilter().length > 0 ||
      !!(this.supplierFilter() || this.branchFilter() || this.fromFilter() || this.toFilter() || this.qFilter())
  );

  constructor() {
    effect(() => {
      this.trayFilter();
      this.statusFilter();
      this.supplierFilter();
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
    this.supplier.setValue(this.supplierFilter(), { emitEvent: false });
    this.branch.setValue(this.branchFilter(), { emitEvent: false });
    this.from.setValue(this.fromFilter() ?? '', { emitEvent: false });
    this.to.setValue(this.toFilter() ?? '', { emitEvent: false });
    this.supplier.valueChanges
      .pipe(takeUntilDestroyed(this.destroy))
      .subscribe((value) => this.navigate({ proveedor: value, pagina: null }));
    this.branch.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => this.navigate({ sucursal: value, pagina: null }));
    this.from.valueChanges.pipe(debounceTime(150), takeUntilDestroyed(this.destroy)).subscribe((value) => this.dateChanged('desde', value));
    this.to.valueChanges.pipe(debounceTime(150), takeUntilDestroyed(this.destroy)).subscribe((value) => this.dateChanged('hasta', value));
    if (this.canSuppliers) void this.loadSupplierChoices();
    if (this.canBranches) void this.loadBranchChoices();
  }

  protected tone(status: OrderStatus) {
    return ORDER_TONE[status] ?? 'neutral';
  }

  protected statusLabel(status: string): string {
    return this.label(`status.${status}`, status);
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  protected date(iso: string): string {
    return formatDate(iso);
  }

  protected pickTray(trays: readonly string[]): void {
    this.navigate({ bandeja: trays[0] ?? null, pagina: null });
  }

  protected pickStatuses(statuses: readonly string[]): void {
    const ordered = ORDER_STATUSES.filter((status) => statuses.includes(status));
    this.navigate({ estado: ordered.length === 0 ? null : ordered.join(','), pagina: null });
  }

  protected search(text: string): void {
    this.navigate({ q: searchOf(text), pagina: null });
  }

  /** A date reaches the URL only when it is complete and real, or when the box is emptied. */
  private dateChanged(name: 'desde' | 'hasta', value: string): void {
    if (value === '' || dateFilterOf(value)) this.navigate({ [name]: value === '' ? null : value, pagina: null });
  }

  protected sortBy(sort: string): void {
    this.navigate({ orden: sort === DEFAULT_ORDER_SORT ? null : sort, pagina: null });
  }

  protected goToPage(page: number): void {
    this.navigate({ pagina: page === 1 ? null : page });
  }

  protected clearFilters(): void {
    this.supplier.setValue(null, { emitEvent: false });
    this.branch.setValue(null, { emitEvent: false });
    this.from.setValue('', { emitEvent: false });
    this.to.setValue('', { emitEvent: false });
    this.searchKey.update((key) => key + 1);
    this.navigate({ bandeja: null, estado: null, proveedor: null, sucursal: null, desde: null, hasta: null, q: null, pagina: null });
  }

  protected create(): void {
    void this.origin.open(this.router.createUrlTree(['/compras/ordenes/nueva']));
  }

  private navigate(params: Record<string, string | number | null>): void {
    void this.router.navigate([], { queryParams: params, queryParamsHandling: 'merge' });
  }

  /** Every supplier, stopped ones too (their orders stay listed); a failure leaves the filter empty. */
  private async loadSupplierChoices(): Promise<void> {
    try {
      this.supplierChoices.set(supplierOptions(await loadSuppliers(this.suppliers)));
    } catch {
      this.supplierChoices.set([]);
    }
  }

  private async loadBranchChoices(): Promise<void> {
    try {
      this.branchChoices.set(branchOptions(await loadBranches(this.inventory)));
    } catch {
      this.branchChoices.set([]);
    }
  }

  protected async reload(): Promise<void> {
    const generation = ++this.generation;
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      const query = orderListQuery(
        {
          bandeja: this.bandeja(),
          estado: this.estado(),
          proveedor: this.proveedor(),
          sucursal: this.sucursal(),
          desde: this.desde(),
          hasta: this.hasta(),
          q: this.q(),
          orden: this.orden(),
          pagina: this.pagina()
        },
        SIZE
      );
      const answer = await firstValueFrom(this.api.listPurchaseOrders({ query }));
      if (generation === this.generation) this.load.set({ state: 'ready', items: answer.items, hasNext: answer.page.hasNext });
    } catch (error) {
      if (generation === this.generation) this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  /** A label of the area, or the raw code when it has none. */
  private label(key: string, raw: string): string {
    const full = `purchasing.${key}`;
    const text = this.translate.instant(full) as string;
    return text === full ? raw : text;
  }
}
