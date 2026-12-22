import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import type { QuoteResponse } from '@bba/api';
import { CliApi } from '@bba/api/cli';
import { SalApi } from '@bba/api/sal';
import { type ApiError, OriginNav, SessionStore, toApiError } from '@bba/core';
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
  SortHeaderComponent,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  type ToggleOption,
  formatDate,
  formatMoney
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { debounceTime, firstValueFrom } from 'rxjs';
import { DEFAULT_QUOTE_SORT, QUOTE_STATUSES, QUOTE_TONE, quoteListQuery, quoteSortOf, quoteStatusFilterOf } from '../quote-rules';
import { dateFilterOf, idFilterOf, pageOf, searchOf } from '../sale-rules';
import { loadCustomers } from '../sales/sale-choices';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; items: QuoteResponse[]; hasNext: boolean };

const SIZE = 50;

/**
 * "Cotizaciones" (UC-SAL-020): the company's quotes, newest quote date first, filtered by the state chips (as read today: open,
 * expired, converted, cancelled), the customer, the dates and a search of the COT number or the prospect's name or NIT; sortable by
 * number, date and total; all in the URL (`?estado=&cliente=&desde=&hasta=&q=&orden=&pagina=`). No total: pages say only whether
 * there is a next one. A row opens the quote's page; "Nueva cotización" for who holds `sale.create` (UC-SAL-022).
 */
@Component({
  selector: 'bba-quotes-page',
  imports: [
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
    StatusTagComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-page-header [title]="'sales.quotes.title' | translate" [subtitle]="'sales.quotes.subtitle' | translate">
      <div actions>
        @if (canCreate) {
          <bba-button variant="filled" icon="add" data-testid="new-quote" [label]="'sales.quotes.new' | translate" (clicked)="create()" />
        }
      </div>
    </bba-page-header>

    <bba-button-toggle-group
      data-testid="quote-chips"
      [label]="'sales.quotes.status' | translate"
      [options]="statusOptions"
      [selected]="statusFilter()"
      (selectedChange)="pickStatus($event)"
    />

    <bba-filters-bar [active]="filtered()" (clear)="clearFilters()">
      @for (key of [searchKey()]; track key) {
        <bba-search
          class="search"
          data-testid="quote-search"
          [label]="'sales.quotes.search' | translate"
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
      <bba-date-input class="date" [label]="'sales.list.from' | translate" [control]="from" name="desde" />
      <bba-date-input class="date" [label]="'sales.list.to' | translate" [control]="to" name="hasta" />
    </bba-filters-bar>

    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'sales.quotes.loading' | translate" />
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
              icon="description"
              [title]="'sales.quotes.emptyTitle' | translate"
              [body]="(canCreate ? 'sales.quotes.emptyBody' : 'sales.quotes.emptyBodyReader') | translate"
            />
          }
        } @else {
          <bba-table
            data-testid="quotes"
            [label]="'sales.quotes.title' | translate"
            [sort]="sort()"
            [paged]="page() > 1 || $any(load()).hasNext"
            [page]="page()"
            [hasNext]="$any(load()).hasNext"
            (sortChange)="sortBy($event)"
            (pageChange)="goToPage($event)"
          >
            <thead>
              <tr>
                <th bba-sort-header="number" [label]="'sales.quote.number' | translate"></th>
                <th class="hide-xs" bba-sort-header="quoteDate" [label]="'sales.quote.date' | translate"></th>
                <th scope="col">{{ 'sales.quote.party' | translate }}</th>
                <th class="num" bba-sort-header="total" [label]="'sales.quote.total' | translate"></th>
                <th scope="col" class="hide-xs">{{ 'sales.quote.validUntil' | translate }}</th>
                <th scope="col">{{ 'sales.quote.status' | translate }}</th>
              </tr>
            </thead>
            <tbody>
              @for (quote of $any(load()).items; track quote.id) {
                <tr [attr.data-id]="quote.id" [attr.data-number]="quote.number">
                  <th scope="row" class="cell-nowrap">
                    <a
                      class="mono link"
                      data-testid="quote-link"
                      [routerLink]="['/ventas/cotizaciones', quote.id]"
                      [state]="origin.from()"
                      >{{ quote.number }}</a
                    >
                    <span class="caption text-secondary date-inline">{{ date(quote.quoteDate) }}</span>
                  </th>
                  <td class="cell-nowrap hide-xs">{{ date(quote.quoteDate) }}</td>
                  <td data-testid="quote-party">
                    <span class="block">{{ partyName(quote) }}</span>
                    <span class="caption text-secondary">
                      {{ (quote.customer ? 'sales.quote.customerTag' : 'sales.quote.prospectTag') | translate }}
                    </span>
                  </td>
                  <td class="num cell-nowrap" data-testid="quote-total">{{ money(quote.total) }}</td>
                  <td class="cell-nowrap hide-xs">{{ date(quote.validUntil) }}</td>
                  <td>
                    <bba-status-tag
                      data-testid="quote-status"
                      [tone]="tone(quote.status)"
                      [label]="label('quoteStatus.' + quote.status, quote.status)"
                    />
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
    .caption {
      font-size: var(--font-size-caption);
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
export class QuotesPage implements OnInit {
  readonly estado = input<string | undefined>();
  readonly cliente = input<string | undefined>();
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

  protected readonly canCreate = this.session.can('sale.create');
  protected readonly canCustomers = this.session.can('customer.read');
  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly customerChoices = signal<ComboOption[]>([]);
  protected readonly customer = new FormControl<string | null>(null);
  protected readonly from = new FormControl('', { nonNullable: true });
  protected readonly to = new FormControl('', { nonNullable: true });
  protected readonly searchKey = signal(0);
  protected readonly statusOptions: ToggleOption[] = QUOTE_STATUSES.map((value) => ({
    value,
    label: this.label(`quoteChip.${value}`, value)
  }));
  private generation = 0;

  protected readonly statusFilter = computed(() => quoteStatusFilterOf(this.estado()));
  protected readonly customerFilter = computed(() => idFilterOf(this.cliente()));
  protected readonly fromFilter = computed(() => dateFilterOf(this.desde()));
  protected readonly toFilter = computed(() => dateFilterOf(this.hasta()));
  protected readonly qFilter = computed(() => searchOf(this.q()));
  protected readonly sort = computed(() => quoteSortOf(this.orden()));
  protected readonly page = computed(() => pageOf(this.pagina()));
  protected readonly filtered = computed(
    () => this.statusFilter().length > 0 || !!(this.customerFilter() || this.fromFilter() || this.toFilter() || this.qFilter())
  );

  constructor() {
    effect(() => {
      this.statusFilter();
      this.customerFilter();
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
    this.from.setValue(this.fromFilter() ?? '', { emitEvent: false });
    this.to.setValue(this.toFilter() ?? '', { emitEvent: false });
    this.customer.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => this.navigate({ cliente: value, pagina: null }));
    this.from.valueChanges.pipe(debounceTime(150), takeUntilDestroyed(this.destroy)).subscribe((value) => this.dateChanged('desde', value));
    this.to.valueChanges.pipe(debounceTime(150), takeUntilDestroyed(this.destroy)).subscribe((value) => this.dateChanged('hasta', value));
    if (this.canCustomers) void this.loadCustomerChoices();
  }

  protected tone(status: QuoteResponse['status']) {
    return QUOTE_TONE[status] ?? 'neutral';
  }

  protected partyName(quote: QuoteResponse): string {
    return quote.customer?.legalName ?? quote.prospect?.name ?? '—';
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  protected date(iso: string): string {
    return formatDate(iso);
  }

  protected pickStatus(statuses: readonly string[]): void {
    const ordered = QUOTE_STATUSES.filter((status) => statuses.includes(status));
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
    this.navigate({ orden: sort === DEFAULT_QUOTE_SORT ? null : sort, pagina: null });
  }

  protected goToPage(page: number): void {
    this.navigate({ pagina: page === 1 ? null : page });
  }

  protected clearFilters(): void {
    this.customer.setValue(null, { emitEvent: false });
    this.from.setValue('', { emitEvent: false });
    this.to.setValue('', { emitEvent: false });
    this.searchKey.update((key) => key + 1);
    this.navigate({ estado: null, cliente: null, desde: null, hasta: null, q: null, pagina: null });
  }

  protected create(): void {
    void this.router.navigate(['/ventas/cotizaciones/nueva'], { state: this.origin.from() });
  }

  private navigate(params: Record<string, string | number | null>): void {
    void this.router.navigate([], { queryParams: params, queryParamsHandling: 'merge' });
  }

  /** Every customer, stopped ones too (their quotes stay listed); a failure leaves the filter empty. */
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
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      const query = quoteListQuery(
        {
          estado: this.estado(),
          cliente: this.cliente(),
          desde: this.desde(),
          hasta: this.hasta(),
          q: this.q(),
          orden: this.orden(),
          pagina: this.pagina()
        },
        SIZE
      );
      const answer = await firstValueFrom(this.api.listQuotes({ query }));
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
