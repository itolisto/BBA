import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import { PayApi, type PayablesResponse, SupApi } from '@bba/api';
import { type ApiError, SessionStore, toApiError } from '@bba/core';
import {
  type ComboOption,
  ComboboxComponent,
  DateInputComponent,
  EmptyStateComponent,
  ErrorStateComponent,
  FiltersBarComponent,
  KpiTileComponent,
  PageHeaderComponent,
  SortHeaderComponent,
  SpinnerComponent,
  TableComponent,
  formatCount,
  formatDate,
  formatMoney,
  todayInGuatemala
} from '@bba/ui';
import { TranslatePipe } from '@ngx-translate/core';
import { debounceTime, firstValueFrom } from 'rxjs';
import { BUCKETS, type Bucket, DEFAULT_PAYABLE_SORT, asOfFilterOf, payableSortOf, payablesQuery } from '../invoice-rules';
import { dateFilterOf, idFilterOf, orderPageOf } from '../order-rules';
import { loadSuppliers, supplierOptions } from '../orders/order-choices';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; answer: PayablesResponse };

const SIZE = 50;

/**
 * "Cuentas por pagar" (UC-PAY-005): what the company owes each supplier at a date (today by default, never after it) and how overdue
 * it is (BR-PAY-007): the tiles of the totals by bucket, then one row per supplier with an open balance, the totals row over every
 * row, balance descending by default and sortable by balance or name; the date, the supplier, the sort and the page in the URL
 * (`?fecha=&proveedor=&orden=&pagina=`). A supplier's name opens its open invoices (UC-PAY-001 with the supplier and "Con saldo").
 */
@Component({
  selector: 'bba-payables-page',
  imports: [
    RouterLink,
    PageHeaderComponent,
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
    <bba-page-header
      [title]="'purchasing.payables.title' | translate"
      [subtitle]="'purchasing.payables.subtitle' | translate: { date: date(asOfShown()) }"
    />

    <bba-filters-bar [active]="filtered()" (clear)="clearFilters()">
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
          <div class="tiles" data-testid="payables-tiles">
            <bba-kpi-tile
              data-testid="tile-total"
              [label]="'purchasing.payables.total' | translate"
              [value]="'Q ' + money(a.totals.total)"
              [caption]="'purchasing.payables.invoiceCount' | translate: { count: count(a.totals.invoiceCount) }"
            />
            @for (bucket of buckets; track bucket) {
              <bba-kpi-tile
                [attr.data-testid]="'tile-' + bucket"
                [label]="'purchasing.payables.bucket.' + bucket | translate"
                [value]="'Q ' + money(a.totals[bucket])"
              />
            }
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
            <bba-table
              data-testid="payables"
              [label]="'purchasing.payables.title' | translate"
              [sort]="sort()"
              [paged]="true"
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
                    <th scope="col" class="num">{{ 'purchasing.payables.bucket.' + bucket | translate }}</th>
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
                          >{{ row.supplier.legalName }}</a
                        >
                      } @else {
                        <span class="name">{{ row.supplier.legalName }}</span>
                      }
                      <span class="caption text-secondary mono">{{ row.supplier.code }}</span>
                    </th>
                    <td class="mono cell-nowrap hide-xs">{{ row.supplier.nit }}</td>
                    <td class="num hide-xs">{{ count(row.invoiceCount) }}</td>
                    <td class="num cell-nowrap strong" data-testid="row-total">{{ money(row.total) }}</td>
                    @for (bucket of buckets; track bucket) {
                      <td class="num cell-nowrap" [attr.data-bucket]="bucket">{{ money(row[bucket]) }}</td>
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
                    <td class="num cell-nowrap">{{ money(a.totals[bucket]) }}</td>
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
    .link {
      color: var(--text-primary);
      font-weight: var(--font-weight-semibold);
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
  private readonly destroy = inject(DestroyRef);
  private readonly session = inject(SessionStore);

  protected readonly today = todayInGuatemala();
  protected readonly buckets: readonly Bucket[] = BUCKETS;
  protected readonly canSuppliers = this.session.can('supplier.read');
  protected readonly canInvoices = this.session.can('supplier_invoice.read');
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
      if (generation === this.generation) this.load.set({ state: 'ready', answer });
    } catch (error) {
      if (generation === this.generation) this.load.set({ state: 'error', error: toApiError(error) });
    }
  }
}
