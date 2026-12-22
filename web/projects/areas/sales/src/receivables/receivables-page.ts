import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { MatIconButton } from '@angular/material/button';
import { MatIcon } from '@angular/material/icon';
import { MatMenu, MatMenuContent, MatMenuItem, MatMenuTrigger } from '@angular/material/menu';
import { Router, RouterLink } from '@angular/router';
import type { ReceivablesResponse } from '@bba/api';
import { CliApi } from '@bba/api/cli';
import { SalApi } from '@bba/api/sal';
import { type ApiError, FileDownload, OriginNav, SessionStore, errorKey, toApiError } from '@bba/core';
import {
  ButtonComponent,
  CardComponent,
  ColumnChartComponent,
  type ComboOption,
  ComboboxComponent,
  DateInputComponent,
  EmptyStateComponent,
  ErrorStateComponent,
  FiltersBarComponent,
  InfoTipComponent,
  KpiTileComponent,
  PrintHeaderComponent,
  SortHeaderComponent,
  SpinnerComponent,
  TableComponent,
  ToastService,
  formatCount,
  formatDate,
  formatMoney,
  todayInGuatemala
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { debounceTime, firstValueFrom } from 'rxjs';
import {
  BUCKETS,
  BUCKET_TONE,
  type Bucket,
  agingSeries,
  DEFAULT_RECEIVABLE_SORT,
  asOfFilterOf,
  receivableSortOf,
  receivablesQuery
} from '../receipt-rules';
import { dateFilterOf, idFilterOf, pageOf } from '../sale-rules';
import { loadCustomers } from '../sales/sale-choices';

/** `whole`: every row is on screen (loaded for print), so the pager is off. */
type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; answer: ReceivablesResponse; whole: boolean };

const SIZE = 50;
/** The largest page the report answers (`PAGE_SIZE_INVALID` above it), used to load every row for print. */
const MAX_PAGE_SIZE = 200;
/** Past this many rows print stops loading: the print dialog would freeze the tab. */
const PRINT_MAX_ROWS = 5000;

/**
 * "Cuentas por cobrar" (UC-SAL-006): what each customer owes at a date (today by default, never after it) and how overdue it is from
 * each sale's due date (BR-SAL-021): the tiles of the totals by bucket, then one row per customer with an open balance (Cliente with
 * its code, NIT, Facturas, Saldo, Corriente, 1–30, 31–60, 61–90 in the warning tone, 91–120 and +120 in the error tone) and the totals row over
 * every row; balance descending by default and sortable by balance or name; the date, the customer, the sort and the page in the URL
 * (`?fecha=&cliente=&orden=&pagina=`). The customer's name opens its open sales (UC-SAL-001 with the customer and "Con saldo"), and
 * "Ficha" its page for who holds `customer.read`; "Cobrar" for who holds `receipt.create` opens "Registrar cobro" with the customer
 * chosen (UC-SAL-009 A1); "Estado de cuenta" for who also holds `receipt.read` opens the customer's statement up to the aging's
 * date (UC-SAL-025). "Imprimir" (A3) loads every row and prints the table with its heading; "Descargar CSV" (A4) asks the API.
 */
@Component({
  selector: 'bba-receivables-page',
  imports: [
    RouterLink,
    MatIconButton,
    MatIcon,
    MatMenu,
    MatMenuContent,
    MatMenuItem,
    MatMenuTrigger,
    PrintHeaderComponent,
    ButtonComponent,
    CardComponent,
    ColumnChartComponent,
    FiltersBarComponent,
    ComboboxComponent,
    DateInputComponent,
    InfoTipComponent,
    KpiTileComponent,
    TableComponent,
    SortHeaderComponent,
    SpinnerComponent,
    ErrorStateComponent,
    EmptyStateComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: { class: 'navy-workspace' },
  template: `
    <bba-print-header
      [title]="'sales.receivables.title' | translate"
      [subtitle]="'sales.receivables.subtitle' | translate: { date: date(asOfShown()) }"
      [cut]="cut()"
      [printable]="load().state === 'ready'"
      [prepare]="prepare"
    >
      <bba-button
        actions
        variant="outlined"
        icon="download"
        data-testid="csv"
        [label]="'sales.receivables.csv' | translate"
        [loading]="downloading()"
        [disabled]="load().state !== 'ready'"
        (clicked)="download()"
      />
    </bba-print-header>

    <bba-filters-bar class="no-print" [active]="filtered()" (clear)="clearFilters()">
      <bba-date-input
        class="date"
        data-testid="as-of"
        [label]="'sales.receivables.asOf' | translate"
        [control]="asOf"
        [min]="firstDate"
        [max]="today"
        name="fecha"
      />
      @if (canCustomers) {
        <bba-combobox
          class="customer"
          data-testid="customer-filter"
          [label]="'sales.receivables.customer' | translate"
          [control]="customer"
          [options]="customerChoices()"
        />
      }
    </bba-filters-bar>

    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'sales.receivables.loading' | translate" />
      }
      @case ('error') {
        <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
      }
      @default {
        @if (answer(); as a) {
          <div class="tiles no-print" data-testid="receivables-tiles">
            <bba-kpi-tile
              data-testid="tile-total"
              [label]="'sales.receivables.total' | translate"
              [value]="'Q ' + money(a.totals.total)"
              [caption]="'sales.receivables.saleCount' | translate: { count: count(a.totals.saleCount) }"
            >
              <bba-info-tip text="sales.receivables.tip.total" [topic]="'sales.receivables.total' | translate" />
            </bba-kpi-tile>
          </div>

          @if (a.items.length === 0 && page() === 1) {
            @if (filtered()) {
              <bba-empty-state variant="filtered" (clearFilters)="clearFilters()" />
            } @else {
              <bba-empty-state
                icon="request_quote"
                [title]="'sales.receivables.emptyTitle' | translate"
                [body]="'sales.receivables.emptyBody' | translate"
              />
            }
          } @else {
            <bba-card data-testid="aging-chart" [heading]="chartTitle()">
              <bba-column-chart
                [categories]="chartCategories()"
                [series]="chartSeries()"
                [accessibleName]="chartName()"
                [caption]="'sales.receivables.printCut' | translate: { date: date(asOfShown()) }"
                [tableHeadings]="chartHeadings()"
                [totalRow]="true"
              />
            </bba-card>
            <bba-table
              data-testid="receivables"
              [label]="'sales.receivables.title' | translate"
              [stickyFirstColumn]="true"
              [sort]="sort()"
              [paged]="!whole()"
              [page]="page()"
              [hasNext]="a.page.hasNext"
              (sortChange)="sortBy($event)"
              (pageChange)="goToPage($event)"
            >
              <thead>
                <tr>
                  <th class="customer-col" bba-sort-header="name" [label]="'sales.receivables.customer' | translate"></th>
                  <th scope="col" class="hide-xs">{{ 'sales.receivables.nit' | translate }}</th>
                  <th scope="col" class="num hide-xs">{{ 'sales.receivables.invoices' | translate }}</th>
                  <th class="num" bba-sort-header="total" [label]="'sales.receivables.balance' | translate"></th>
                  @for (bucket of buckets; track bucket) {
                    <th scope="col" class="num">
                      {{ 'sales.receivables.column.' + bucket | translate }}
                      @if (bucket === 'current' || bucket === 'due1To30') {
                        <bba-info-tip
                          [text]="'sales.receivables.tip.' + bucket"
                          [topic]="'sales.receivables.bucket.' + bucket | translate"
                        />
                      }
                    </th>
                  }
                  @if (canCollect || canCustomers || canStatement) {
                    <th scope="col" class="actions no-print">
                      <span class="sr-only">{{ 'sales.receivables.actions' | translate }}</span>
                    </th>
                  }
                </tr>
              </thead>
              <tbody>
                @for (row of a.items; track row.customer.id) {
                  <tr [attr.data-customer]="row.customer.code">
                    <th scope="row">
                      <a
                        class="link"
                        data-testid="customer-sales-link"
                        [routerLink]="['/ventas']"
                        [queryParams]="{ cliente: row.customer.id, saldo: 'si' }"
                        [state]="origin.from()"
                        [attr.aria-label]="'sales.receivables.openSales' | translate: { customer: row.customer.legalName }"
                        >{{ row.customer.legalName }}</a
                      >
                      <span class="caption text-secondary mono">{{ row.customer.code }}</span>
                    </th>
                    <td class="mono cell-nowrap hide-xs">{{ row.customer.nit }}</td>
                    <td class="num hide-xs">{{ count(row.saleCount) }}</td>
                    <td class="num cell-nowrap strong" data-testid="row-total">{{ money(row.total) }}</td>
                    @for (bucket of buckets; track bucket) {
                      <td
                        class="num cell-nowrap"
                        [class.tone-warning]="tone(bucket, row[bucket]) === 'warning'"
                        [class.tone-danger]="tone(bucket, row[bucket]) === 'danger'"
                        [attr.data-bucket]="bucket"
                      >
                        {{ bucketMoney(row[bucket]) }}
                      </td>
                    }
                    @if (canCollect || canCustomers || canStatement) {
                      <td class="actions no-print">
                        <div class="row-actions">
                          @if (canCollect) {
                            <bba-button
                              variant="text"
                              icon="paid"
                              data-testid="collect-customer"
                              [label]="'sales.receivables.collect' | translate"
                              [ariaLabel]="'sales.receivables.collectOf' | translate: { customer: row.customer.legalName }"
                              (clicked)="collect(row.customer.id)"
                            />
                          }
                          @if (canCustomers || canStatement) {
                            <!-- prettier-ignore -->
                            <button
                              type="button"
                              data-testid="row-menu"
                              mat-icon-button [matMenuTriggerFor]="rowMenu"
                              [matMenuTriggerData]="{ row }"
                              [attr.aria-label]="'sales.receivables.rowActions' | translate: { customer: row.customer.legalName }"
                            >
                              <mat-icon aria-hidden="true">expand_more</mat-icon>
                            </button>
                          }
                        </div>
                      </td>
                    }
                  </tr>
                }
              </tbody>
              <tfoot>
                <tr class="totals" data-testid="totals-row">
                  <th scope="row">{{ 'sales.receivables.totals' | translate: { count: count(a.page.total ?? a.items.length) } }}</th>
                  <td class="hide-xs"></td>
                  <td class="num hide-xs">{{ count(a.totals.saleCount) }}</td>
                  <td class="num cell-nowrap">{{ money(a.totals.total) }}</td>
                  @for (bucket of buckets; track bucket) {
                    <td class="num cell-nowrap" [attr.data-bucket]="bucket">{{ bucketMoney(a.totals[bucket]) }}</td>
                  }
                  @if (canCollect || canCustomers || canStatement) {
                    <td class="no-print"></td>
                  }
                </tr>
              </tfoot>
            </bba-table>
            <mat-menu #rowMenu="matMenu">
              <ng-template matMenuContent let-row="row">
                @if (canStatement) {
                  <a
                    mat-menu-item
                    data-testid="statement-link"
                    [routerLink]="['/ventas/estado-de-cuenta']"
                    [queryParams]="{ cliente: row.customer.id, hasta: asOfFilter() }"
                    [state]="origin.from()"
                  >
                    <mat-icon aria-hidden="true">receipt_long</mat-icon>
                    <span>{{ 'sales.statement.link' | translate }}</span>
                  </a>
                }
                @if (canCustomers) {
                  <a mat-menu-item data-testid="customer-link" [routerLink]="['/socios/clientes', row.customer.id]" [state]="origin.from()">
                    <mat-icon aria-hidden="true">badge</mat-icon>
                    <span>{{ 'sales.receivables.openCustomer' | translate }}</span>
                  </a>
                }
              </ng-template>
            </mat-menu>
          }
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
    .date {
      flex: 0 0 11rem;
      @include bp.down(xs) {
        flex: 1 1 100%;
      }
    }
    .customer {
      flex: 1 1 18rem;
    }
    .tiles {
      display: grid;
      /* One total tile: the chart below already shows the buckets. */
      grid-template-columns: minmax(0, 22rem);
      @include bp.down(xs) {
        grid-template-columns: minmax(0, 1fr);
      }
    }
    .customer-col,
    th[scope='row'] {
      min-width: 14rem;
    }
    th[scope='row'] {
      font-weight: var(--font-weight-regular);
    }
    .caption {
      display: block;
      font-size: var(--font-size-caption);
    }
    .strong {
      font-weight: var(--font-weight-semibold);
    }
    /* UC-SAL-006 step 5: an overdue amount above 0 in its bucket's tone; the column's heading says what it is. */
    .tone-warning {
      color: var(--warning);
      font-weight: var(--font-weight-semibold);
    }
    .tone-danger {
      color: var(--danger);
      font-weight: var(--font-weight-semibold);
    }
    .row-actions {
      display: flex;
      align-items: center;
      justify-content: flex-end;
      gap: var(--space-2);
    }
    .totals th,
    .totals td {
      font-weight: var(--font-weight-semibold);
      background: var(--bg-sunken);
    }
  `
})
export class ReceivablesPage implements OnInit {
  readonly fecha = input<string | undefined>();
  readonly cliente = input<string | undefined>();
  readonly orden = input<string | undefined>();
  readonly pagina = input<string | undefined>();

  private readonly api = inject(SalApi);
  private readonly customers = inject(CliApi);
  private readonly files = inject(FileDownload);
  private readonly router = inject(Router);
  private readonly destroy = inject(DestroyRef);
  private readonly session = inject(SessionStore);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  protected readonly origin = inject(OriginNav);

  protected readonly today = todayInGuatemala();
  protected readonly firstDate = '2026-01-01';
  protected readonly buckets: readonly Bucket[] = BUCKETS;
  protected readonly canCustomers = this.session.can('customer.read');
  /** UC-SAL-006: "Cobrar" on each row for who records receipts, to UC-SAL-009 with the customer chosen. */
  protected readonly canCollect = this.session.can('receipt.create');
  /** UC-SAL-025: "Estado de cuenta" on each row, to the customer's statement up to the aging's date, for who also reads receipts. */
  protected readonly canStatement = this.session.can('sale.read') && this.session.can('receipt.read');
  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly downloading = signal(false);
  protected readonly customerChoices = signal<ComboOption[]>([]);
  protected readonly asOf = new FormControl('', { nonNullable: true });
  protected readonly customer = new FormControl<string | null>(null);
  private generation = 0;

  protected readonly asOfFilter = computed(() => asOfFilterOf(this.fecha(), this.today));
  protected readonly customerFilter = computed(() => idFilterOf(this.cliente()));
  protected readonly sort = computed(() => receivableSortOf(this.orden()));
  protected readonly page = computed(() => pageOf(this.pagina()));
  protected readonly filtered = computed(() => !!(this.asOfFilter() || this.customerFilter()));
  protected readonly answer = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.answer : null;
  });
  /** The date of the figures: the answer's, else the one asked. */
  protected readonly asOfShown = computed(() => this.answer()?.asOf ?? this.asOfFilter() ?? this.today);
  protected readonly whole = computed(() => {
    const load = this.load();
    return load.state === 'ready' && load.whole;
  });
  /** The chosen customer's legal name (A2): the printed cut and the chart's title name it. */
  protected readonly customerName = computed(() => {
    const id = this.customerFilter();
    if (!id) return null;
    return (
      this.answer()?.items.find((row) => row.customer.id === id)?.customer.legalName ??
      this.customerChoices().find((option) => option.value === id)?.label ??
      null
    );
  });
  /** The printed heading's cut: the report's name with the date, and the customer when one is chosen (A3). */
  protected readonly cut = computed(() => {
    const date = this.translate.instant('sales.receivables.printCut', { date: formatDate(this.asOfShown()) }) as string;
    const title = this.translate.instant('sales.receivables.printTitle') as string;
    return [title, date, this.customerName()].filter(Boolean).join(' · ');
  });
  /** The chart "Antigüedad" (slice 11b): the five buckets of `totals`, the customer's alone with its filter, the title naming it. */
  protected readonly chartTitle = computed(() => {
    const customer = this.customerName();
    return this.translate.instant(customer ? 'sales.receivables.chartOf' : 'sales.receivables.chart', { customer }) as string;
  });
  protected readonly chartName = computed(
    () => this.translate.instant('sales.receivables.chartName', { title: this.chartTitle(), date: formatDate(this.asOfShown()) }) as string
  );
  protected readonly chartCategories = computed(() =>
    this.buckets.map((bucket) => this.translate.instant(`sales.receivables.bucket.${bucket}`) as string)
  );
  protected readonly chartHeadings = computed(() => [
    this.translate.instant('sales.receivables.chartBucket') as string,
    this.translate.instant('sales.receivables.balance') as string
  ]);
  protected readonly chartSeries = computed(() => {
    const answer = this.answer();
    return answer ? agingSeries(answer.totals, this.chartHeadings()[1]) : [];
  });
  /** Before printing: every row of the cut on screen (UC-SAL-006 A3). */
  protected readonly prepare = (): Promise<boolean> => this.loadAll();

  constructor() {
    effect(() => {
      this.asOfFilter();
      this.customerFilter();
      this.sort();
      this.page();
      untracked(() => void this.reload());
    });
  }

  ngOnInit(): void {
    this.asOf.setValue(this.asOfFilter() ?? this.today, { emitEvent: false });
    this.customer.setValue(this.customerFilter(), { emitEvent: false });
    this.asOf.valueChanges.pipe(debounceTime(150), takeUntilDestroyed(this.destroy)).subscribe((value) => {
      // Today is the API's default, so it stays out of the URL; a date after today or before 2026 is not sent (UC-SAL-006 E2).
      if (value === '' || value === this.today) this.navigate({ fecha: null, pagina: null });
      else if (dateFilterOf(value) && value < this.today && value >= this.firstDate) this.navigate({ fecha: value, pagina: null });
    });
    this.customer.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => this.navigate({ cliente: value, pagina: null }));
    if (this.canCustomers) void this.loadCustomerChoices();
  }

  /** An aging bucket's cell: "—" when it is empty, so the eye finds the amounts (parity P3, 2026-11-25; the CSV keeps 0). */
  protected bucketMoney(cents: number): string {
    return cents === 0 ? '—' : formatMoney(cents);
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  protected count(value: number): string {
    return formatCount(value);
  }

  protected date(iso: string): string {
    return formatDate(iso);
  }

  /** 61–90 in the warning tone and 91–120 and +120 in the error tone (UC-SAL-006 step 5), only when there is something in them. */
  protected tone(bucket: Bucket, cents: number): 'warning' | 'danger' | null {
    return cents > 0 ? (BUCKET_TONE[bucket] ?? null) : null;
  }

  protected sortBy(sort: string): void {
    this.navigate({ orden: sort === DEFAULT_RECEIVABLE_SORT ? null : sort, pagina: null });
  }

  protected collect(customer: string): void {
    void this.router.navigate(['/ventas/cobros/nuevo'], { queryParams: { cliente: customer }, state: this.origin.from() });
  }

  protected goToPage(page: number): void {
    this.navigate({ pagina: page === 1 ? null : page });
  }

  protected clearFilters(): void {
    this.asOf.setValue(this.today, { emitEvent: false });
    this.customer.setValue(null, { emitEvent: false });
    this.navigate({ fecha: null, cliente: null, pagina: null });
  }

  private navigate(params: Record<string, string | number | null>): void {
    void this.router.navigate([], { queryParams: params, queryParamsHandling: 'merge' });
  }

  /** Every customer: one stopped since still owes what it was invoiced. */
  private async loadCustomerChoices(): Promise<void> {
    try {
      const customers = await loadCustomers(this.customers);
      this.customerChoices.set(customers.map((customer) => ({ value: customer.id, code: customer.code, label: customer.legalName })));
    } catch {
      this.customerChoices.set([]);
    }
  }

  private url() {
    return { fecha: this.fecha(), cliente: this.cliente(), orden: this.orden(), pagina: this.pagina() };
  }

  protected async reload(): Promise<void> {
    const generation = ++this.generation;
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      const answer = await firstValueFrom(this.api.listReceivables({ query: receivablesQuery(this.url(), this.today, SIZE) }));
      if (generation === this.generation) this.load.set({ state: 'ready', answer, whole: false });
    } catch (error) {
      if (generation === this.generation) this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  /** A4: the same request as text/csv, every row and the totals; the API names the file and writes `report.export`. */
  protected async download(): Promise<void> {
    if (this.downloading()) return;
    this.downloading.set(true);
    try {
      const { sort, asOf, customerId } = receivablesQuery(this.url(), this.today, SIZE);
      const query: Record<string, string> = { sort, ...(asOf ? { asOf } : {}), ...(customerId ? { customerId } : {}) };
      await this.files.get('/api/v1/receivables', query, 'text/csv', `antiguedad-cuentas-por-cobrar-${this.asOfShown()}.csv`);
    } catch (error) {
      const failure = toApiError(error);
      this.toast.error(errorKey(failure.code), failure.params);
    } finally {
      this.downloading.set(false);
    }
  }

  /** Every row of the cut, with the same date, customer and sort, or false (with a toast) when it cannot be loaded or is too long. */
  private async loadAll(): Promise<boolean> {
    const load = this.load();
    if (load.state !== 'ready') return false;
    if (load.whole) return true;
    if (this.page() === 1 && !load.answer.page.hasNext) {
      // Every row is already on screen: only the pager goes, so paper does not show it.
      this.load.set({ ...load, whole: true });
      return true;
    }
    const generation = ++this.generation;
    try {
      const query = receivablesQuery(this.url(), this.today, MAX_PAGE_SIZE);
      const first = await firstValueFrom(this.api.listReceivables({ query: { ...query, page: 1 } }));
      const items = [...first.items];
      let page = first.page;
      for (let next = 2; page.hasNext; next++) {
        if (items.length >= PRINT_MAX_ROWS) {
          this.toast.error('sales.receivables.tooLargeToPrint');
          return false;
        }
        const answer = await firstValueFrom(this.api.listReceivables({ query: { ...query, page: next } }));
        items.push(...answer.items);
        page = answer.page;
      }
      if (generation !== this.generation) return false;
      this.load.set({ state: 'ready', answer: { ...first, items, page: { ...page, hasNext: false } }, whole: true });
      return true;
    } catch (error) {
      this.toast.error(errorKey(toApiError(error).code));
      return false;
    }
  }
}
