import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { MatIcon } from '@angular/material/icon';
import { Router, RouterLink } from '@angular/router';
import type { PayablesResponse } from '@bba/api';
import { PayApi } from '@bba/api/pay';
import { SupApi } from '@bba/api/sup';
import { type ApiError, OriginNav, SessionStore, errorKey, toApiError } from '@bba/core';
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
import { BUCKETS, type Bucket, DEFAULT_PAYABLE_SORT, agingSeries, asOfFilterOf, payableSortOf, payablesQuery } from '../invoice-rules';
import { dateFilterOf, idFilterOf, orderPageOf } from '../order-rules';
import { loadSuppliers, supplierOptions } from '@bba/widgets';

/** `whole`: every row is on screen (loaded for print), so the pager is off. */
type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; answer: PayablesResponse; whole: boolean };

const SIZE = 50;
/** The largest page the list answers (`PAGE_SIZE_INVALID` above it), used to load every row for print. */
const MAX_PAGE_SIZE = 200;
/** Past this many rows print stops loading: the print dialog would freeze the tab. */
const PRINT_MAX_ROWS = 5000;

/**
 * "Cuentas por pagar" (UC-PAY-005): what the company owes each supplier at a date (today by default, never after it) and how overdue
 * it is (BR-PAY-007): the tiles of the totals by bucket, then one row per supplier with an open balance, the totals row over every
 * row, balance descending by default and sortable by balance or name; the date, the supplier, the sort and the page in the URL
 * (`?fecha=&proveedor=&orden=&pagina=`). A supplier's name opens its open invoices (UC-PAY-001 with the supplier and "Con saldo").
 * "Imprimir" (A3) loads every row of the cut and prints the table on the print layout of the books, with its heading. "Pagar" on
 * each row for who holds `payment.prepare` opens "Registrar pago" with the supplier chosen (UC-PAY-008 A1); the figures are net of
 * the posted payments, as the API answers them. "Estado de cuenta" on each row for who holds `supplier_invoice.read` and
 * `payment.read` opens the supplier's statement up to the aging's date (UC-PAY-030).
 */
@Component({
  selector: 'bba-payables-page',
  imports: [
    RouterLink,
    PrintHeaderComponent,
    MatIcon,
    ButtonComponent,
    CardComponent,
    ColumnChartComponent,
    FiltersBarComponent,
    ComboboxComponent,
    DateInputComponent,
    KpiTileComponent,
    TableComponent,
    SortHeaderComponent,
    SpinnerComponent,
    ErrorStateComponent,
    EmptyStateComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-print-header
      [title]="'purchasing.payables.title' | translate"
      [subtitle]="'purchasing.payables.subtitle' | translate: { date: date(asOfShown()) }"
      [cut]="cut()"
      [printable]="load().state === 'ready'"
      [prepare]="prepare"
    />

    <bba-filters-bar class="no-print" [active]="filtered()" (clear)="clearFilters()">
      <bba-date-input
        class="date"
        data-testid="as-of"
        [label]="'purchasing.payables.asOf' | translate"
        [control]="asOf"
        [max]="today"
        name="fecha"
      />
      @if (canSuppliers) {
        <bba-combobox
          class="supplier"
          data-testid="supplier-filter"
          [label]="'purchasing.invoices.supplier' | translate"
          [control]="supplier"
          [options]="supplierChoices()"
        />
      }
    </bba-filters-bar>

    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'purchasing.payables.loading' | translate" />
      }
      @case ('error') {
        <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
      }
      @default {
        @if (answer(); as a) {
          <div class="tiles no-print" data-testid="payables-tiles">
            <bba-kpi-tile
              data-testid="tile-total"
              [label]="'purchasing.payables.total' | translate"
              [value]="'Q ' + money(a.totals.total)"
              [caption]="overdueCaption(a.totals)"
            />
          </div>

          @if (a.items.length === 0 && page() === 1) {
            @if (filtered()) {
              <bba-empty-state variant="filtered" (clearFilters)="clearFilters()" />
            } @else {
              <bba-empty-state
                icon="request_quote"
                [title]="'purchasing.payables.emptyTitle' | translate"
                [body]="'purchasing.payables.emptyBody' | translate"
              />
            }
          } @else {
            <bba-card data-testid="aging-chart" [heading]="chartTitle()">
              <bba-column-chart
                [categories]="chartCategories()"
                [series]="chartSeries()"
                [accessibleName]="chartName()"
                [caption]="'purchasing.payables.printCut' | translate: { date: date(asOfShown()) }"
                [tableHeadings]="chartHeadings()"
                [totalRow]="true"
              />
            </bba-card>
            <bba-table
              data-testid="payables"
              [label]="'purchasing.payables.title' | translate"
              [sort]="sort()"
              [paged]="!whole()"
              [page]="page()"
              [hasNext]="a.page.hasNext"
              (sortChange)="sortBy($event)"
              (pageChange)="goToPage($event)"
            >
              <thead>
                <tr>
                  <th bba-sort-header="name" [label]="'purchasing.invoice.supplier' | translate"></th>
                  <th scope="col" class="hide-xs">{{ 'purchasing.payables.nit' | translate }}</th>
                  <th scope="col" class="num hide-xs">{{ 'purchasing.payables.invoices' | translate }}</th>
                  <th class="num" bba-sort-header="total" [label]="'purchasing.payables.balance' | translate"></th>
                  @for (bucket of buckets; track bucket) {
                    <th scope="col" class="num">{{ 'purchasing.payables.bucketShort.' + bucket | translate }}</th>
                  }
                  @if (canPay || canStatement) {
                    <th scope="col" class="actions no-print">
                      <span class="sr-only">{{ 'purchasing.payables.actions' | translate }}</span>
                    </th>
                  }
                </tr>
              </thead>
              <tbody>
                @for (row of a.items; track row.supplier.id) {
                  <tr [attr.data-supplier]="row.supplier.code">
                    <th scope="row">
                      @if (canInvoices) {
                        <a
                          class="link"
                          data-testid="supplier-link"
                          [routerLink]="['/compras/facturas']"
                          [queryParams]="{ proveedor: row.supplier.id, saldo: 'si' }"
                          [state]="origin.from()"
                          >{{ row.supplier.legalName }}</a
                        >
                      } @else {
                        <span class="name">{{ row.supplier.legalName }}</span>
                      }
                      @if (canSuppliers) {
                        <a
                          class="caption link mono"
                          data-testid="supplier-page-link"
                          [routerLink]="['/socios/proveedores', row.supplier.id]"
                          [state]="origin.from()"
                          >{{ row.supplier.code }}</a
                        >
                      } @else {
                        <span class="caption text-secondary mono">{{ row.supplier.code }}</span>
                      }
                    </th>
                    <td class="mono cell-nowrap hide-xs">{{ row.supplier.nit }}</td>
                    <td class="num hide-xs">{{ count(row.invoiceCount) }}</td>
                    <td class="num cell-nowrap strong" data-testid="row-total">{{ money(row.total) }}</td>
                    @for (bucket of buckets; track bucket) {
                      <td class="num cell-nowrap" [attr.data-bucket]="bucket">{{ bucketMoney(row[bucket]) }}</td>
                    }
                    @if (canPay || canStatement) {
                      <td class="actions no-print">
                        <div class="row-actions">
                          @if (canStatement) {
                            <a
                              class="link"
                              data-testid="statement-link"
                              [routerLink]="['/compras/estado-de-cuenta']"
                              [queryParams]="{ proveedor: row.supplier.id, hasta: asOfFilter() }"
                              [attr.aria-label]="'purchasing.statement.linkOf' | translate: { supplier: row.supplier.legalName }"
                              [state]="origin.from()"
                              ><mat-icon aria-hidden="true">receipt_long</mat-icon></a
                            >
                          }
                          @if (canPay) {
                            <bba-button
                              variant="text"
                              icon="paid"
                              data-testid="pay-supplier"
                              [label]="'purchasing.payables.pay' | translate"
                              [ariaLabel]="'purchasing.payables.payOf' | translate: { supplier: row.supplier.legalName }"
                              (clicked)="pay(row.supplier.id)"
                            />
                          }
                        </div>
                      </td>
                    }
                  </tr>
                }
              </tbody>
              <tfoot>
                <tr class="totals" data-testid="totals-row">
                  <th scope="row">{{ 'purchasing.payables.totals' | translate: { count: count(a.page.total ?? a.items.length) } }}</th>
                  <td class="hide-xs"></td>
                  <td class="num hide-xs">{{ count(a.totals.invoiceCount) }}</td>
                  <td class="num cell-nowrap">{{ money(a.totals.total) }}</td>
                  @for (bucket of buckets; track bucket) {
                    <td class="num cell-nowrap">{{ bucketMoney(a.totals[bucket]) }}</td>
                  }
                  @if (canPay || canStatement) {
                    <td class="no-print"></td>
                  }
                </tr>
              </tfoot>
            </bba-table>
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
    .supplier {
      flex: 1 1 18rem;
    }
    .tiles {
      display: grid;
      /* Three tiles a row beside the menu, all six from xl, one a row on a phone, so the figure keeps to one line. */
      grid-template-columns: repeat(3, minmax(0, 1fr));
      gap: var(--space-3);
      @include bp.up(xl) {
        grid-template-columns: repeat(6, minmax(0, 1fr));
      }
      @include bp.down(xs) {
        grid-template-columns: minmax(0, 1fr);
      }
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
export class PayablesPage implements OnInit {
  readonly fecha = input<string | undefined>();
  readonly proveedor = input<string | undefined>();
  readonly orden = input<string | undefined>();
  readonly pagina = input<string | undefined>();

  private readonly api = inject(PayApi);
  private readonly suppliers = inject(SupApi);
  private readonly router = inject(Router);
  protected readonly origin = inject(OriginNav);
  private readonly destroy = inject(DestroyRef);
  private readonly session = inject(SessionStore);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);

  protected readonly today = todayInGuatemala();
  protected readonly buckets: readonly Bucket[] = BUCKETS;
  protected readonly canSuppliers = this.session.can('supplier.read');
  protected readonly canInvoices = this.session.can('supplier_invoice.read');
  /** UC-PAY-005 (6c-2): "Pagar" on each row for who prepares payments, to UC-PAY-008 with the supplier chosen. */
  protected readonly canPay = this.session.can('payment.prepare');
  /** UC-PAY-030: "Estado de cuenta" on each row, to the supplier's statement up to the aging's date, for who also reads invoices. */
  protected readonly canStatement = this.session.can('supplier_invoice.read') && this.session.can('payment.read');
  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly supplierChoices = signal<ComboOption[]>([]);
  protected readonly asOf = new FormControl('', { nonNullable: true });
  protected readonly supplier = new FormControl<string | null>(null);
  private generation = 0;

  protected readonly asOfFilter = computed(() => asOfFilterOf(this.fecha(), this.today));
  protected readonly supplierFilter = computed(() => idFilterOf(this.proveedor()));
  protected readonly sort = computed(() => payableSortOf(this.orden()));
  protected readonly page = computed(() => orderPageOf(this.pagina()));
  protected readonly filtered = computed(() => !!(this.asOfFilter() || this.supplierFilter()));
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
  /** The chosen supplier's legal name (A2): the printed cut and the chart's title name it. */
  protected readonly supplierName = computed(() => {
    const id = this.supplierFilter();
    if (!id) return null;
    return (
      this.answer()?.items.find((row) => row.supplier.id === id)?.supplier.legalName ??
      this.supplierChoices().find((option) => option.value === id)?.label ??
      null
    );
  });
  /** The printed heading's cut: the date, and the supplier when one is chosen. */
  protected readonly cut = computed(() => {
    const date = this.translate.instant('purchasing.payables.printCut', { date: formatDate(this.asOfShown()) }) as string;
    const name = this.supplierName();
    return name ? `${date} · ${name}` : date;
  });
  /** The chart "Antigüedad" (slice 11b): the five buckets of `totals`, the supplier's alone with its filter, the title naming it. */
  protected readonly chartTitle = computed(() => {
    const supplier = this.supplierName();
    return this.translate.instant(supplier ? 'purchasing.payables.chartOf' : 'purchasing.payables.chart', { supplier }) as string;
  });
  protected readonly chartName = computed(
    () =>
      this.translate.instant('purchasing.payables.chartName', { title: this.chartTitle(), date: formatDate(this.asOfShown()) }) as string
  );
  protected readonly chartCategories = computed(() =>
    this.buckets.map((bucket) => this.translate.instant(`purchasing.payables.bucket.${bucket}`) as string)
  );
  protected readonly chartHeadings = computed(() => [
    this.translate.instant('purchasing.payables.chartBucket') as string,
    this.translate.instant('purchasing.payables.balance') as string
  ]);
  protected readonly chartSeries = computed(() => {
    const answer = this.answer();
    return answer ? agingSeries(answer.totals, this.chartHeadings()[1]) : [];
  });
  /** Before printing: every row of the cut on screen (UC-PAY-005 A3). */
  protected readonly prepare = (): Promise<boolean> => this.loadAll();

  constructor() {
    effect(() => {
      this.asOfFilter();
      this.supplierFilter();
      this.sort();
      this.page();
      untracked(() => void this.reload());
    });
  }

  ngOnInit(): void {
    this.asOf.setValue(this.asOfFilter() ?? this.today, { emitEvent: false });
    this.supplier.setValue(this.supplierFilter(), { emitEvent: false });
    this.asOf.valueChanges.pipe(debounceTime(150), takeUntilDestroyed(this.destroy)).subscribe((value) => {
      // Today is the API's default, so it stays out of the URL; a date after today is not sent (UC-PAY-005 E2).
      if (value === '' || value === this.today) this.navigate({ fecha: null, pagina: null });
      else if (dateFilterOf(value) && value < this.today) this.navigate({ fecha: value, pagina: null });
    });
    this.supplier.valueChanges
      .pipe(takeUntilDestroyed(this.destroy))
      .subscribe((value) => this.navigate({ proveedor: value, pagina: null }));
    if (this.canSuppliers) void this.loadSupplierChoices();
  }

  /** An aging bucket's cell: "—" when it is empty, so the eye finds the amounts (parity P3, 2026-11-25). */
  protected bucketMoney(cents: number): string {
    return cents === 0 ? '—' : formatMoney(cents);
  }

  /** "Facturas: 12 · vencido Q 1,200.00 (30 %)": the overdue share beside the total, in place of six more tiles (PURCHASING-04). */
  protected overdueCaption(totals: { total: number; invoiceCount: number; current: number }): string {
    const overdue = totals.total - totals.current;
    const share = totals.total > 0 ? Math.round((overdue * 100) / totals.total) : 0;
    return this.translate.instant('purchasing.payables.invoiceCount', {
      count: this.count(totals.invoiceCount),
      overdue: this.money(overdue),
      share
    }) as string;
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

  protected sortBy(sort: string): void {
    this.navigate({ orden: sort === DEFAULT_PAYABLE_SORT ? null : sort, pagina: null });
  }

  protected pay(supplier: string): void {
    void this.origin.open(this.router.createUrlTree(['/compras/pagos/nuevo'], { queryParams: { proveedor: supplier } }));
  }

  protected goToPage(page: number): void {
    this.navigate({ pagina: page === 1 ? null : page });
  }

  protected clearFilters(): void {
    this.asOf.setValue(this.today, { emitEvent: false });
    this.supplier.setValue(null, { emitEvent: false });
    this.navigate({ fecha: null, proveedor: null, pagina: null });
  }

  private navigate(params: Record<string, string | number | null>): void {
    void this.router.navigate([], { queryParams: params, queryParamsHandling: 'merge' });
  }

  /** Every supplier: one stopped since still owes what it was invoiced. */
  private async loadSupplierChoices(): Promise<void> {
    try {
      this.supplierChoices.set(supplierOptions(await loadSuppliers(this.suppliers)));
    } catch {
      this.supplierChoices.set([]);
    }
  }

  protected async reload(): Promise<void> {
    const generation = ++this.generation;
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      const query = payablesQuery(
        { fecha: this.fecha(), proveedor: this.proveedor(), orden: this.orden(), pagina: this.pagina() },
        this.today,
        SIZE
      );
      const answer = await firstValueFrom(this.api.listPayables({ query }));
      if (generation === this.generation) this.load.set({ state: 'ready', answer, whole: false });
    } catch (error) {
      if (generation === this.generation) this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  /** Every row of the cut, with the same date, supplier and sort, or false (with a toast) when it cannot be loaded or is too long. */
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
      const url = { fecha: this.fecha(), proveedor: this.proveedor(), orden: this.orden() };
      const first = await firstValueFrom(this.api.listPayables({ query: { ...payablesQuery(url, this.today, MAX_PAGE_SIZE), page: 1 } }));
      const items = [...first.items];
      let page = first.page;
      for (let next = 2; page.hasNext; next++) {
        if (items.length >= PRINT_MAX_ROWS) {
          this.toast.error('purchasing.common.tooLargeToPrint');
          return false;
        }
        const answer = await firstValueFrom(
          this.api.listPayables({ query: { ...payablesQuery(url, this.today, MAX_PAGE_SIZE), page: next } })
        );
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
