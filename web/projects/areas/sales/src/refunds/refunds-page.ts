import { BreakpointObserver } from '@angular/cdk/layout';
import { NgTemplateOutlet } from '@angular/common';
import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { takeUntilDestroyed, toSignal } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import type { CustomerRefundResponse, RefundPayableResponse } from '@bba/api';
import { CliApi } from '@bba/api/cli';
import { SalApi } from '@bba/api/sal';
import { type ApiError, OriginNav, SessionStore, toApiError } from '@bba/core';
import {
  BREAKPOINTS,
  ButtonComponent,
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
  type TabLink,
  TableComponent,
  TabsComponent,
  formatDate,
  formatMoney
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { debounceTime, firstValueFrom, map } from 'rxjs';
import {
  DEFAULT_PAYABLE_SORT,
  DEFAULT_REFUND_SORT,
  REFUND_STATUSES,
  REFUND_TONE,
  payableSortOf,
  refundListQuery,
  refundSearchOf,
  refundSortOf,
  refundStatusOf,
  refundViewOf
} from '../refund-rules';
import { dateFilterOf, idFilterOf, pageOf } from '../sale-rules';
import { loadCustomers } from '../sales/sale-choices';

type Load =
  | { state: 'loading' }
  | { state: 'error'; error: ApiError }
  | { state: 'refunds'; items: CustomerRefundResponse[]; hasNext: boolean }
  | { state: 'payables'; items: RefundPayableResponse[]; hasNext: boolean };

const SIZE = 50;

/**
 * "Reembolsos a clientes" (UC-SAL-060, UC-SAL-062; `/ventas/reembolsos`), two views in `?vista=`: the refunds, newest date first,
 * filtered by customer, status, dates and a search of the RCL number or the reference; and "Por reembolsar", the credit sales that owe
 * money back with what holds it (a cheque not confirmed, a note at the certifier, another refund waiting), oldest sale first. Filters,
 * order and page live in the URL (`?vista=&cliente=&venta=&estado=&desde=&hasta=&q=&orden=&pagina=`; `venta`, a sale's id, is the
 * history of one invoice). "Preparar reembolso" on a row for who holds `customer_refund.prepare` and `bank.read` (UC-SAL-063).
 */
@Component({
  selector: 'bba-refunds-page',
  imports: [
    RouterLink,
    NgTemplateOutlet,
    PageHeaderComponent,
    TabsComponent,
    ButtonComponent,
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
  host: { class: 'navy-workspace' },
  template: `
    <bba-page-header [title]="'sales.customerRefunds.title' | translate" [subtitle]="'sales.customerRefunds.subtitle' | translate" />

    <bba-tabs [label]="'sales.customerRefunds.title' | translate" [tabs]="tabs()">
      <bba-filters-bar [active]="filtered()" (clear)="clearFilters()">
        @for (key of [searchKey()]; track key) {
          <bba-search
            class="search"
            data-testid="refund-search"
            [label]="(view() === 'lista' ? 'sales.customerRefunds.search' : 'sales.customerRefunds.searchSale') | translate"
            [value]="qFilter() ?? ''"
            (valueChange)="search($event)"
          />
        }
        @if (canCustomers) {
          <bba-combobox
            class="wide"
            data-testid="customer-filter"
            [label]="'sales.customerRefunds.customer' | translate"
            [control]="customer"
            [options]="customerChoices()"
          />
        }
        @if (view() === 'lista') {
          <bba-select
            class="narrow"
            data-testid="status-filter"
            [label]="'sales.customerRefunds.status' | translate"
            [control]="status"
            [options]="statusOptions"
            [emptyLabel]="'sales.customerRefunds.anyStatus' | translate"
          />
          <bba-date-input class="date" [label]="'sales.list.from' | translate" [control]="from" name="desde" />
          <bba-date-input class="date" [label]="'sales.list.to' | translate" [control]="to" name="hasta" />
        }
      </bba-filters-bar>

      @switch (load().state) {
        @case ('loading') {
          <bba-spinner [label]="'sales.customerRefunds.loading' | translate" />
        }
        @case ('error') {
          <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
        }
        @case ('refunds') {
          @if ($any(load()).items.length === 0 && page() === 1) {
            @if (filtered()) {
              <bba-empty-state variant="filtered" (clearFilters)="clearFilters()" />
            } @else {
              <bba-empty-state
                icon="payments"
                [title]="'sales.customerRefunds.emptyTitle' | translate"
                [body]="'sales.customerRefunds.emptyBody' | translate"
              >
                <bba-button
                  variant="text"
                  icon="payments"
                  data-testid="see-payables"
                  [label]="'sales.customerRefunds.seePayables' | translate"
                  (clicked)="showPayables()"
                />
              </bba-empty-state>
            }
          } @else {
            <bba-table
              data-testid="refunds"
              [label]="'sales.customerRefunds.title' | translate"
              [sort]="sort()"
              [paged]="page() > 1 || $any(load()).hasNext"
              [page]="page()"
              [hasNext]="$any(load()).hasNext"
              (sortChange)="sortBy($event)"
              (pageChange)="goToPage($event)"
            >
              <thead>
                <tr>
                  <th class="hide-xs" bba-sort-header="refundDate" [label]="'sales.customerRefunds.date' | translate"></th>
                  <th bba-sort-header="number" [label]="'sales.customerRefunds.number' | translate"></th>
                  @if (!phone()) {
                    <th scope="col">{{ 'sales.customerRefunds.customer' | translate }}</th>
                  }
                  <th scope="col" class="mid-col">{{ 'sales.customerRefunds.sale' | translate }}</th>
                  <th scope="col" class="mid-col">{{ 'sales.customerRefunds.method' | translate }}</th>
                  <th class="num" bba-sort-header="amount" [label]="'sales.customerRefunds.amount' | translate"></th>
                  @if (!phone()) {
                    <th scope="col">{{ 'sales.customerRefunds.status' | translate }}</th>
                  }
                </tr>
              </thead>
              <tbody>
                @for (refund of $any(load()).items; track refund.id) {
                  <tr [attr.data-id]="refund.id" [attr.data-number]="refund.number">
                    <td class="cell-nowrap hide-xs">{{ date(refund.refundDate) }}</td>
                    <th scope="row" class="cell-nowrap">
                      <a
                        class="mono link"
                        data-testid="refund-link"
                        [routerLink]="['/ventas/reembolsos', refund.id]"
                        [state]="origin.from()"
                        >{{ refund.number }}</a
                      >
                      @if (phone()) {
                        <span class="block stacked">{{ refund.customer.legalName }}</span>
                        <bba-status-tag data-testid="refund-status" [tone]="tone(refund.status)" [label]="statusLabel(refund.status)" />
                      }
                    </th>
                    @if (!phone()) {
                      <td>
                        <span class="block">{{ refund.customer.legalName }}</span>
                        <span class="caption text-secondary mono">{{ refund.customer.code }}</span>
                      </td>
                    }
                    <td class="mid-col mono cell-nowrap">{{ refund.sale.number }}</td>
                    <td class="mid-col">
                      <span class="block">{{ methodLabel(refund.method) }}</span>
                      <span class="caption text-secondary mono">{{ refund.reference }}</span>
                    </td>
                    <td class="num cell-nowrap" data-testid="refund-amount">{{ money(refund.amount) }}</td>
                    @if (!phone()) {
                      <td>
                        <bba-status-tag data-testid="refund-status" [tone]="tone(refund.status)" [label]="statusLabel(refund.status)" />
                      </td>
                    }
                  </tr>
                }
              </tbody>
            </bba-table>
          }
        }
        @case ('payables') {
          @if ($any(load()).items.length === 0 && page() === 1) {
            @if (filtered()) {
              <bba-empty-state variant="filtered" (clearFilters)="clearFilters()" />
            } @else {
              <bba-empty-state
                icon="task_alt"
                [title]="'sales.customerRefunds.payables.emptyTitle' | translate"
                [body]="'sales.customerRefunds.payables.emptyBody' | translate"
              />
            }
          } @else {
            <bba-table
              data-testid="refund-payables"
              [label]="'sales.customerRefunds.tabs.porReembolsar' | translate"
              [sort]="sort()"
              [paged]="page() > 1 || $any(load()).hasNext"
              [page]="page()"
              [hasNext]="$any(load()).hasNext"
              (sortChange)="sortBy($event)"
              (pageChange)="goToPage($event)"
            >
              <thead>
                <tr>
                  @if (!narrow()) {
                    <th bba-sort-header="saleDate" [label]="'sales.customerRefunds.date' | translate"></th>
                  }
                  <th bba-sort-header="number" [label]="'sales.customerRefunds.sale' | translate"></th>
                  @if (!phone()) {
                    <th scope="col">{{ 'sales.customerRefunds.customer' | translate }}</th>
                  }
                  <th scope="col" class="num mid-col">{{ 'sales.customerRefunds.payables.balance' | translate }}</th>
                  <th class="num" bba-sort-header="owed" [label]="'sales.customerRefunds.payables.owed' | translate"></th>
                  <th scope="col" class="num">{{ 'sales.customerRefunds.payables.available' | translate }}</th>
                  @if (!phone()) {
                    <th scope="col">
                      <span class="cdk-visually-hidden">{{ 'sales.customerRefunds.payables.action' | translate }}</span>
                    </th>
                  }
                </tr>
              </thead>
              <tbody>
                @for (row of $any(load()).items; track row.sale.id) {
                  <tr [attr.data-id]="row.sale.id" [attr.data-number]="row.sale.number">
                    @if (!narrow()) {
                      <td class="cell-nowrap">{{ date(row.sale.saleDate) }}</td>
                    }
                    <th scope="row">
                      @if (canSales) {
                        <a
                          class="mono link cell-nowrap"
                          data-testid="sale-link"
                          [routerLink]="['/ventas', row.sale.id]"
                          [state]="origin.from()"
                          >{{ row.sale.number }}</a
                        >
                      } @else {
                        <span class="mono cell-nowrap">{{ row.sale.number }}</span>
                      }
                      @if (narrow()) {
                        <span class="caption text-secondary">{{ date(row.sale.saleDate) }}</span>
                      }
                      @if (phone()) {
                        <span class="stacked">
                          <ng-container [ngTemplateOutlet]="who" [ngTemplateOutletContext]="{ row }" />
                        </span>
                        <ng-container [ngTemplateOutlet]="act" [ngTemplateOutletContext]="{ row }" />
                      }
                    </th>
                    @if (!phone()) {
                      <td>
                        <ng-container [ngTemplateOutlet]="who" [ngTemplateOutletContext]="{ row }" />
                      </td>
                    }
                    <td class="num cell-nowrap mid-col">{{ money(row.sale.balance) }}</td>
                    <td class="num cell-nowrap" data-testid="payable-owed">{{ money(row.owed) }}</td>
                    <td class="num cell-nowrap" data-testid="payable-available">{{ money(row.available) }}</td>
                    @if (!phone()) {
                      <td class="cell-nowrap">
                        <ng-container [ngTemplateOutlet]="act" [ngTemplateOutletContext]="{ row }" />
                      </td>
                    }
                  </tr>
                }
              </tbody>
            </bba-table>
          }
        }
      }
    </bba-tabs>

    <!-- A payable's customer with what holds its money, in its own column or, on a phone, under the sale's number. -->
    <ng-template #who let-row="row">
      <span class="block">{{ row.customer.legalName }}</span>
      <span class="caption text-secondary mono">{{ row.customer.code }}</span>
      @for (receipt of row.waitingReceipts; track receipt.id) {
        <span class="caption warning-text" data-testid="waiting-receipt">
          {{ 'sales.customerRefunds.payables.waiting' | translate }}
          <a class="mono link" [routerLink]="['/ventas/cobros', receipt.id]" [state]="origin.from()">{{ receipt.number }}</a>
        </span>
      }
      @if (row.pendingNotes.length > 0) {
        <span class="caption warning-text" data-testid="pending-note">{{
          'sales.customerRefunds.payables.pendingNote' | translate: { notes: row.pendingNotes.join(', ') }
        }}</span>
      }
      @if (row.pending > 0) {
        <span class="caption text-secondary" data-testid="pending-refund">{{
          'sales.customerRefunds.payables.reserved' | translate: { amount: money(row.pending) }
        }}</span>
      }
    </ng-template>

    <ng-template #act let-row="row">
      @if (canPrepare && row.available > 0 && row.pendingNotes.length === 0) {
        <bba-button
          variant="text"
          icon="add"
          data-testid="prepare-refund"
          [label]="(phone() ? 'sales.customerRefunds.payables.prepareShort' : 'sales.customerRefunds.payables.prepare') | translate"
          (clicked)="prepare(row.sale.id)"
        />
      }
    </ng-template>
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
      flex: 0 1 13rem;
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
    .stacked,
    .caption {
      display: block;
    }
    .caption {
      font-size: var(--font-size-caption);
    }
    .stacked {
      white-space: normal;
    }
    @include bp.down(xs) {
      th,
      td {
        padding-inline: var(--space-2);
      }
    }
    .warning-text {
      color: var(--warning);
    }
    .mid-col {
      display: none;
      @include bp.up(lg) {
        display: table-cell;
      }
    }
  `
})
export class RefundsPage implements OnInit {
  readonly vista = input<string | undefined>();
  readonly cliente = input<string | undefined>();
  readonly venta = input<string | undefined>();
  readonly estado = input<string | undefined>();
  readonly desde = input<string | undefined>();
  readonly hasta = input<string | undefined>();
  readonly q = input<string | undefined>();
  readonly orden = input<string | undefined>();
  readonly pagina = input<string | undefined>();

  private readonly api = inject(SalApi);
  private readonly customers = inject(CliApi);
  private readonly translate = inject(TranslateService);
  private readonly router = inject(Router);
  private readonly destroy = inject(DestroyRef);
  private readonly session = inject(SessionStore);
  protected readonly origin = inject(OriginNav);
  private readonly breakpoints = inject(BreakpointObserver);

  /** Below the phone's width the customer and the status go under the number; below `md`, "Por reembolsar" drops the date column. */
  protected readonly phone = this.matches(BREAKPOINTS.xs);
  protected readonly narrow = this.matches(BREAKPOINTS.belowMd);

  protected readonly canCustomers = this.session.can('customer.read');
  protected readonly canSales = this.session.can('sale.read');
  /** UC-SAL-063: preparing also chooses a bank account, so it needs `bank.read`. */
  protected readonly canPrepare = this.session.can('customer_refund.prepare') && this.session.can('bank.read');
  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly customerChoices = signal<ComboOption[]>([]);
  protected readonly customer = new FormControl<string | null>(null);
  protected readonly status = new FormControl<string | null>(null);
  protected readonly from = new FormControl('', { nonNullable: true });
  protected readonly to = new FormControl('', { nonNullable: true });
  protected readonly searchKey = signal(0);
  protected readonly statusOptions: SelectOption[] = REFUND_STATUSES.map((value) => ({ value, label: this.statusLabel(value) }));
  private generation = 0;

  protected readonly view = computed(() => refundViewOf(this.vista()));
  protected readonly customerFilter = computed(() => idFilterOf(this.cliente()));
  protected readonly saleFilter = computed(() => idFilterOf(this.venta()));
  protected readonly statusFilter = computed(() => refundStatusOf(this.estado()));
  protected readonly fromFilter = computed(() => dateFilterOf(this.desde()));
  protected readonly toFilter = computed(() => dateFilterOf(this.hasta()));
  protected readonly qFilter = computed(() => refundSearchOf(this.q()));
  protected readonly sort = computed(() => (this.view() === 'lista' ? refundSortOf(this.orden()) : payableSortOf(this.orden())));
  protected readonly page = computed(() => pageOf(this.pagina()));
  protected readonly filtered = computed(
    () =>
      !!(
        this.customerFilter() ||
        this.qFilter() ||
        (this.view() === 'lista' && (this.saleFilter() || this.statusFilter() || this.fromFilter() || this.toFilter()))
      )
  );

  protected readonly tabs = computed<TabLink[]>(() =>
    (['lista', 'porReembolsar'] as const).map((view) => ({
      id: view,
      label: this.translate.instant(`sales.customerRefunds.tabs.${view}`) as string,
      route: '/ventas/reembolsos',
      // The other view starts clean: its filters, order and page differ.
      queryParams: {
        cliente: null,
        venta: null,
        estado: null,
        desde: null,
        hasta: null,
        q: null,
        orden: null,
        pagina: null,
        vista: view === 'lista' ? null : view
      },
      active: this.view() === view
    }))
  );

  constructor() {
    effect(() => {
      this.view();
      this.customerFilter();
      this.saleFilter();
      this.statusFilter();
      this.fromFilter();
      this.toFilter();
      this.qFilter();
      this.sort();
      this.page();
      untracked(() => void this.reload());
    });
    // A change of view through its tab empties the controls the other view left.
    effect(() => {
      this.view();
      untracked(() => this.fill());
    });
  }

  ngOnInit(): void {
    this.fill();
    this.customer.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => this.navigate({ cliente: value, pagina: null }));
    this.status.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => this.navigate({ estado: value, pagina: null }));
    this.from.valueChanges.pipe(debounceTime(150), takeUntilDestroyed(this.destroy)).subscribe((value) => this.dateChanged('desde', value));
    this.to.valueChanges.pipe(debounceTime(150), takeUntilDestroyed(this.destroy)).subscribe((value) => this.dateChanged('hasta', value));
    if (this.canCustomers) void this.loadCustomerChoices();
  }

  /** The controls show what the URL says. */
  private fill(): void {
    this.customer.setValue(this.customerFilter(), { emitEvent: false });
    this.status.setValue(this.statusFilter(), { emitEvent: false });
    this.from.setValue(this.fromFilter() ?? '', { emitEvent: false });
    this.to.setValue(this.toFilter() ?? '', { emitEvent: false });
  }

  protected tone(status: CustomerRefundResponse['status']) {
    return REFUND_TONE[status] ?? 'neutral';
  }

  protected statusLabel(status: string): string {
    return this.label(`customerRefundStatus.${status}`, status);
  }

  protected methodLabel(method: string): string {
    return this.label(`customerRefundMethod.${method}`, method);
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  protected date(iso: string): string {
    return formatDate(iso);
  }

  protected search(text: string): void {
    this.navigate({ q: refundSearchOf(text), pagina: null });
  }

  /** A date reaches the URL only when it is complete and real, or when the box is emptied. */
  private dateChanged(name: 'desde' | 'hasta', value: string): void {
    if (value === '' || dateFilterOf(value)) this.navigate({ [name]: value === '' ? null : value, pagina: null });
  }

  protected sortBy(sort: string): void {
    const standard = this.view() === 'lista' ? DEFAULT_REFUND_SORT : DEFAULT_PAYABLE_SORT;
    this.navigate({ orden: sort === standard ? null : sort, pagina: null });
  }

  protected goToPage(page: number): void {
    this.navigate({ pagina: page === 1 ? null : page });
  }

  protected clearFilters(): void {
    this.customer.setValue(null, { emitEvent: false });
    this.status.setValue(null, { emitEvent: false });
    this.from.setValue('', { emitEvent: false });
    this.to.setValue('', { emitEvent: false });
    this.searchKey.update((key) => key + 1);
    this.navigate({ cliente: null, venta: null, estado: null, desde: null, hasta: null, q: null, pagina: null });
  }

  protected showPayables(): void {
    this.navigate({ vista: 'porReembolsar' });
  }

  protected prepare(saleId: string): void {
    void this.router.navigate(['/ventas/reembolsos/nuevo'], { queryParams: { venta: saleId }, state: this.origin.from() });
  }

  private matches(query: string) {
    return toSignal(this.breakpoints.observe(query).pipe(map((state) => state.matches)), { requireSync: true });
  }

  private navigate(params: Record<string, string | number | null>): void {
    void this.router.navigate([], { queryParams: params, queryParamsHandling: 'merge' });
  }

  private async loadCustomerChoices(): Promise<void> {
    try {
      const customers = await loadCustomers(this.customers);
      this.customerChoices.set(customers.map((customer) => ({ value: customer.id, code: customer.code, label: customer.legalName })));
    } catch {
      this.customerChoices.set([]);
    }
  }

  protected async reload(): Promise<void> {
    const generation = ++this.generation;
    const view = this.view();
    const shown = view === 'lista' ? 'refunds' : 'payables';
    if (this.load().state !== shown) this.load.set({ state: 'loading' });
    try {
      if (view === 'lista') {
        const query = refundListQuery(
          {
            cliente: this.cliente(),
            venta: this.venta(),
            estado: this.estado(),
            desde: this.desde(),
            hasta: this.hasta(),
            q: this.q(),
            orden: this.orden(),
            pagina: this.pagina()
          },
          SIZE
        );
        const answer = await firstValueFrom(this.api.listCustomerRefunds({ query }));
        if (generation === this.generation) this.load.set({ state: 'refunds', items: answer.items, hasNext: answer.page.hasNext });
      } else {
        const customer = this.customerFilter();
        const q = this.qFilter();
        const answer = await firstValueFrom(
          this.api.listCustomerRefundPayables({
            query: { ...(customer ? { customerId: customer } : {}), ...(q ? { q } : {}), sort: this.sort(), page: this.page(), size: SIZE }
          })
        );
        if (generation === this.generation) this.load.set({ state: 'payables', items: answer.items, hasNext: answer.page.hasNext });
      }
    } catch (error) {
      if (generation === this.generation) this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  /** A label of the area, or the raw code when it has none. */
  private label(key: string, raw: string): string {
    const full = `sales.${key}`;
    const text = this.translate.instant(full) as string;
    return text === full ? raw : text;
  }
}
