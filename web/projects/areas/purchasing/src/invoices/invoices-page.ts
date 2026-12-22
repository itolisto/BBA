import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import type { SupplierInvoiceResponse } from '@bba/api';
import { PayApi } from '@bba/api/pay';
import { SupApi } from '@bba/api/sup';
import { type ApiError, OriginNav, SessionStore, toApiError } from '@bba/core';
import {
  ReasonComponent,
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
  type ToggleOption,
  formatDate,
  formatMoney
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { debounceTime, firstValueFrom } from 'rxjs';
import {
  DEFAULT_INVOICE_SORT,
  INVOICE_STATUSES,
  INVOICE_TONE,
  type InvoiceStatus,
  invoiceListQuery,
  invoiceSearchOf,
  invoiceSortOf,
  invoiceStatusFilterOf,
  openFilterOf,
  supportFilterOf
} from '../invoice-rules';
import { dateFilterOf, idFilterOf, orderPageOf } from '../order-rules';
import { isPaid } from '../payment-rules';
import { loadSuppliers, supplierOptions } from '@bba/widgets';

type Load =
  { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; items: SupplierInvoiceResponse[]; hasNext: boolean };

const SIZE = 50;

/**
 * "Facturas de proveedor" (UC-PAY-001): the company's supplier invoices, newest invoice date first, filtered by the status chips,
 * a search of the CMP or DTE number, the supplier, "Con saldo", the dates and the order they bill (from an order's page or a row of
 * "Cuentas por pagar"), sortable by number, date, total and due date; all in the URL
 * (`?estado=&q=&proveedor=&saldo=si|no&desde=&hasta=&oc=&orden=&pagina=`). No total: pages say only whether there is a next one.
 * A row opens the invoice; the entry's number opens the entry for who holds `journal.read`. "Saldo" is the total less the posted
 * payments, and an invoice paid in full reads "Pagada" beside its status (6c-2). "Registrar factura" for who holds
 * `supplier_invoice.post` (UC-PAY-003).
 */
@Component({
  selector: 'bba-invoices-page',
  imports: [
    ReasonComponent,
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
    <bba-page-header [title]="'purchasing.invoices.title' | translate" [subtitle]="'purchasing.invoices.subtitle' | translate">
      <div actions>
        @if (canPost) {
          <bba-button
            variant="filled"
            icon="add"
            data-testid="new-invoice"
            [label]="'purchasing.invoices.new' | translate"
            (clicked)="create()"
          />
        }
      </div>
    </bba-page-header>

    <bba-button-toggle-group
      data-testid="status-chips"
      [label]="'purchasing.invoices.status' | translate"
      [options]="statusOptions"
      [selected]="statusFilter()"
      (selectedChange)="pickStatuses($event)"
    />

    <bba-filters-bar [active]="filtered()" (clear)="clearFilters()">
      @for (key of [searchKey()]; track key) {
        <bba-search
          class="search"
          data-testid="invoice-search"
          [label]="'purchasing.invoices.search' | translate"
          [value]="qFilter() ?? ''"
          (valueChange)="search($event)"
        />
      }
      @if (canSuppliers) {
        <bba-combobox
          class="supplier"
          data-testid="supplier-filter"
          [label]="'purchasing.invoices.supplier' | translate"
          [control]="supplier"
          [options]="supplierChoices()"
        />
      }
      <bba-select
        class="open"
        data-testid="open-filter"
        [label]="'purchasing.invoices.balance' | translate"
        [control]="open"
        [options]="openOptions"
        [emptyLabel]="'purchasing.invoices.anyBalance' | translate"
      />
      <bba-select
        class="open"
        data-testid="support-filter"
        [label]="'purchasing.invoices.support' | translate"
        [control]="support"
        [options]="supportOptions"
        [emptyLabel]="'purchasing.invoices.anySupport' | translate"
      />
      <bba-date-input class="date" [label]="'purchasing.invoices.from' | translate" [control]="from" name="desde" />
      <bba-date-input class="date" [label]="'purchasing.invoices.to' | translate" [control]="to" name="hasta" />
    </bba-filters-bar>

    @if (orderFilter()) {
      <p class="text-secondary order-note" data-testid="order-filter">{{ 'purchasing.invoices.orderFilter' | translate }}</p>
    }

    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'purchasing.invoices.loading' | translate" />
      }
      @case ('error') {
        <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
      }
      @default {
        @if (items().length === 0 && page() === 1) {
          @if (filtered()) {
            <bba-empty-state variant="filtered" (clearFilters)="clearFilters()" />
          } @else {
            <bba-empty-state
              icon="receipt"
              [title]="'purchasing.invoices.emptyTitle' | translate"
              [body]="(canPost ? 'purchasing.invoices.emptyBody' : 'purchasing.invoices.emptyBodyReader') | translate"
            />
          }
        } @else {
          <bba-table
            data-testid="invoices"
            [label]="'purchasing.invoices.title' | translate"
            [sort]="sort()"
            [paged]="true"
            [page]="page()"
            [hasNext]="$any(load()).hasNext"
            (sortChange)="sortBy($event)"
            (pageChange)="goToPage($event)"
          >
            <thead>
              <tr>
                <th bba-sort-header="number" [label]="'purchasing.invoice.number' | translate"></th>
                <th class="hide-xs" bba-sort-header="invoiceDate" [label]="'purchasing.invoice.date' | translate"></th>
                <th scope="col">{{ 'purchasing.invoice.supplier' | translate }}</th>
                <th scope="col" class="wide-col">{{ 'purchasing.invoice.dte' | translate }}</th>
                <th scope="col" class="wide-col">{{ 'purchasing.invoice.order' | translate }}</th>
                <th class="num" bba-sort-header="total" [label]="'purchasing.invoice.total' | translate"></th>
                <th scope="col" class="num hide-xs">{{ 'purchasing.invoice.balance' | translate }}</th>
                <th class="wide-col" bba-sort-header="dueDate" [label]="'purchasing.invoice.dueDate' | translate"></th>
                <th scope="col">{{ 'purchasing.invoice.status' | translate }}</th>
                <th scope="col" class="hide-xs">{{ 'purchasing.invoice.entry' | translate }}</th>
              </tr>
            </thead>
            <tbody>
              @for (invoice of items(); track invoice.id) {
                <tr [attr.data-id]="invoice.id" [attr.data-number]="invoice.number">
                  <th scope="row" class="cell-nowrap">
                    <a
                      class="mono link"
                      data-testid="invoice-link"
                      [routerLink]="['/compras/facturas', invoice.id]"
                      [state]="origin.from()"
                      >{{ invoice.number }}</a
                    >
                    <span class="caption text-secondary date-inline">{{ date(invoice.invoiceDate) }}</span>
                  </th>
                  <td class="cell-nowrap hide-xs">{{ date(invoice.invoiceDate) }}</td>
                  <td>
                    <span class="block">{{ invoice.supplier.legalName }}</span>
                    <span class="caption text-secondary mono dte-inline">{{ dte(invoice) }}</span>
                  </td>
                  <td class="mono cell-nowrap wide-col" data-testid="invoice-dte">{{ dte(invoice) }}</td>
                  <td class="cell-nowrap wide-col">
                    @if (invoice.purchaseOrder; as order) {
                      <span class="mono">{{ order.number }}</span>
                    } @else {
                      <span class="text-secondary">{{ 'purchasing.invoice.direct' | translate }}</span>
                    }
                  </td>
                  <td class="num cell-nowrap" data-testid="invoice-total">{{ money(invoice.total) }}</td>
                  <td class="num cell-nowrap hide-xs" data-testid="invoice-balance">{{ money(invoice.balance) }}</td>
                  <td class="cell-nowrap wide-col">{{ date(invoice.dueDate) }}</td>
                  <td>
                    <div class="tags">
                      <bba-status-tag data-testid="invoice-status" [tone]="tone(invoice.status)" [label]="statusLabel(invoice.status)" />
                      @if (invoice.barred; as bar) {
                        <bba-reason class="barred" data-testid="barred" [text]="'purchasing.barred.' + bar.role" />
                      }
                      @if (paid(invoice)) {
                        <bba-status-tag data-testid="invoice-paid" tone="info" [label]="'purchasing.invoice.paid' | translate" />
                      }
                    </div>
                  </td>
                  <td class="cell-nowrap hide-xs">
                    <!-- An invoice waiting for the authorisation of its differences has no entry yet (UC-PAY-003 A5, slice 12c). -->
                    @if (invoice.entry; as entry) {
                      @if (canJournal) {
                        <a
                          class="mono link"
                          data-testid="entry-link"
                          [routerLink]="['/contabilidad/partidas', entry.id]"
                          [state]="origin.from()"
                          >{{ entry.number }}</a
                        >
                      } @else {
                        <span class="mono" data-testid="entry-number">{{ entry.number }}</span>
                      }
                    } @else {
                      <span class="text-secondary" data-testid="entry-none">—</span>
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
    :host {
      display: flex;
      flex-direction: column;
      gap: var(--space-4);
    }
    .search {
      flex: 0 1 16rem;
      @include bp.down(xs) {
        flex: 1 1 100%;
      }
    }
    .supplier {
      flex: 1 1 16rem;
    }
    .open {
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
    .order-note {
      margin: 0;
    }
    .tags {
      display: flex;
      flex-wrap: wrap;
      gap: var(--space-1);
    }
    .block {
      display: block;
    }
    .caption {
      display: block;
      font-size: var(--font-size-caption);
    }
    /* Below xl the DTE goes under the supplier, and the order and the due date are on the invoice's page. */
    .wide-col {
      display: none;
      @include bp.up(xl) {
        display: table-cell;
      }
    }
    .dte-inline {
      @include bp.up(xl) {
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
  `
})
export class InvoicesPage implements OnInit {
  readonly estado = input<string | undefined>();
  readonly proveedor = input<string | undefined>();
  readonly oc = input<string | undefined>();
  readonly saldo = input<string | undefined>();
  readonly soporte = input<string | undefined>();
  readonly desde = input<string | undefined>();
  readonly hasta = input<string | undefined>();
  readonly q = input<string | undefined>();
  readonly orden = input<string | undefined>();
  readonly pagina = input<string | undefined>();

  private readonly api = inject(PayApi);
  private readonly suppliers = inject(SupApi);
  private readonly translate = inject(TranslateService);
  private readonly router = inject(Router);
  protected readonly origin = inject(OriginNav);
  private readonly destroy = inject(DestroyRef);
  private readonly session = inject(SessionStore);

  protected readonly canPost = this.session.can('supplier_invoice.post');
  protected readonly canSuppliers = this.session.can('supplier.read');
  protected readonly canJournal = this.session.can('journal.read');
  protected readonly load = signal<Load>({ state: 'loading' });
  /** The rows, typed, so the template checker sees which of their fields may be null (a waiting invoice's entry). */
  protected readonly items = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.items : [];
  });
  protected readonly supplierChoices = signal<ComboOption[]>([]);
  protected readonly supplier = new FormControl<string | null>(null);
  protected readonly open = new FormControl<string | null>(null);
  protected readonly support = new FormControl<string | null>(null);
  protected readonly from = new FormControl('', { nonNullable: true });
  protected readonly to = new FormControl('', { nonNullable: true });
  protected readonly searchKey = signal(0);
  protected readonly statusOptions: ToggleOption[] = INVOICE_STATUSES.map((value) => ({
    value,
    label: this.label(`invoiceChip.${value}`, value)
  }));
  protected readonly openOptions: SelectOption[] = [
    { value: 'si', label: this.label('invoices.open', 'si') },
    { value: 'no', label: this.label('invoices.closed', 'no') }
  ];
  protected readonly supportOptions: SelectOption[] = [
    { value: 'por-revisar', label: this.label('invoices.supportPending', 'por-revisar') }
  ];
  private generation = 0;

  protected readonly statusFilter = computed(() => invoiceStatusFilterOf(this.estado()));
  protected readonly supplierFilter = computed(() => idFilterOf(this.proveedor()));
  protected readonly orderFilter = computed(() => idFilterOf(this.oc()));
  protected readonly openFilter = computed(() => openFilterOf(this.saldo()));
  protected readonly supportFilter = computed(() => supportFilterOf(this.soporte()));
  protected readonly fromFilter = computed(() => dateFilterOf(this.desde()));
  protected readonly toFilter = computed(() => dateFilterOf(this.hasta()));
  protected readonly qFilter = computed(() => invoiceSearchOf(this.q()));
  protected readonly sort = computed(() => invoiceSortOf(this.orden()));
  protected readonly page = computed(() => orderPageOf(this.pagina()));
  protected readonly filtered = computed(
    () =>
      this.statusFilter().length > 0 ||
      this.openFilter() !== null ||
      this.supportFilter() ||
      !!(this.supplierFilter() || this.orderFilter() || this.fromFilter() || this.toFilter() || this.qFilter())
  );

  constructor() {
    effect(() => {
      this.statusFilter();
      this.supplierFilter();
      this.orderFilter();
      this.openFilter();
      this.supportFilter();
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
    const open = this.openFilter();
    this.open.setValue(open === null ? null : open ? 'si' : 'no', { emitEvent: false });
    this.support.setValue(this.supportFilter() ? 'por-revisar' : null, { emitEvent: false });
    this.from.setValue(this.fromFilter() ?? '', { emitEvent: false });
    this.to.setValue(this.toFilter() ?? '', { emitEvent: false });
    this.supplier.valueChanges
      .pipe(takeUntilDestroyed(this.destroy))
      .subscribe((value) => this.navigate({ proveedor: value, pagina: null }));
    this.open.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => this.navigate({ saldo: value, pagina: null }));
    this.support.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => this.navigate({ soporte: value, pagina: null }));
    this.from.valueChanges.pipe(debounceTime(150), takeUntilDestroyed(this.destroy)).subscribe((value) => this.dateChanged('desde', value));
    this.to.valueChanges.pipe(debounceTime(150), takeUntilDestroyed(this.destroy)).subscribe((value) => this.dateChanged('hasta', value));
    if (this.canSuppliers) void this.loadSupplierChoices();
  }

  protected tone(status: InvoiceStatus) {
    return INVOICE_TONE[status] ?? 'neutral';
  }

  protected statusLabel(status: string): string {
    return this.label(`invoiceStatus.${status}`, status);
  }

  /** UC-PAY-009 A2: "Pagada" beside the status once the balance is 0. */
  protected paid(invoice: SupplierInvoiceResponse): boolean {
    return isPaid(invoice);
  }

  protected dte(invoice: SupplierInvoiceResponse): string {
    return `${invoice.dteSeries}-${invoice.dteNumber}`;
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  protected date(iso: string): string {
    return formatDate(iso);
  }

  protected pickStatuses(statuses: readonly string[]): void {
    const ordered = INVOICE_STATUSES.filter((status) => statuses.includes(status));
    this.navigate({ estado: ordered.length === 0 ? null : ordered.join(','), pagina: null });
  }

  protected search(text: string): void {
    this.navigate({ q: invoiceSearchOf(text), pagina: null });
  }

  /** A date reaches the URL only when it is complete and real, or when the box is emptied. */
  private dateChanged(name: 'desde' | 'hasta', value: string): void {
    if (value === '' || dateFilterOf(value)) this.navigate({ [name]: value === '' ? null : value, pagina: null });
  }

  protected sortBy(sort: string): void {
    this.navigate({ orden: sort === DEFAULT_INVOICE_SORT ? null : sort, pagina: null });
  }

  protected goToPage(page: number): void {
    this.navigate({ pagina: page === 1 ? null : page });
  }

  protected clearFilters(): void {
    this.supplier.setValue(null, { emitEvent: false });
    this.open.setValue(null, { emitEvent: false });
    this.support.setValue(null, { emitEvent: false });
    this.from.setValue('', { emitEvent: false });
    this.to.setValue('', { emitEvent: false });
    this.searchKey.update((key) => key + 1);
    this.navigate({ estado: null, proveedor: null, oc: null, saldo: null, soporte: null, desde: null, hasta: null, q: null, pagina: null });
  }

  protected create(): void {
    void this.origin.open(this.router.createUrlTree(['/compras/facturas/nueva']));
  }

  private navigate(params: Record<string, string | number | null>): void {
    void this.router.navigate([], { queryParams: params, queryParamsHandling: 'merge' });
  }

  /** Every supplier, stopped ones too (their invoices stay listed); a failure leaves the filter empty. */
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
      const query = invoiceListQuery(
        {
          estado: this.estado(),
          proveedor: this.proveedor(),
          oc: this.oc(),
          saldo: this.saldo(),
          soporte: this.soporte(),
          desde: this.desde(),
          hasta: this.hasta(),
          q: this.q(),
          orden: this.orden(),
          pagina: this.pagina()
        },
        SIZE
      );
      const answer = await firstValueFrom(this.api.listSupplierInvoices({ query }));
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
