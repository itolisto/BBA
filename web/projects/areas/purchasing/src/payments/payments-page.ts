import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { MatDialog } from '@angular/material/dialog';
import { Router, RouterLink } from '@angular/router';
import type { SupplierPaymentResponse } from '@bba/api';
import { PayApi } from '@bba/api/pay';
import { SupApi } from '@bba/api/sup';
import { TreApi } from '@bba/api/tre';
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
  dialogSize,
  formatDate,
  formatMoney
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { debounceTime, firstValueFrom } from 'rxjs';
import { dateFilterOf, idFilterOf, orderPageOf } from '../order-rules';
import { loadSuppliers, supplierOptions } from '@bba/widgets';
import { PaymentSettingsDialog } from './payment-settings-dialog';
import {
  ALL_STATUSES,
  DEFAULT_PAYMENT_SORT,
  PAYMENT_STATUSES,
  PAYMENT_TONE,
  type PaymentStatus,
  paymentListQuery,
  paymentSearchOf,
  paymentSortOf,
  paymentStatusFilterOf
} from '../payment-rules';

type Load =
  { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; items: SupplierPaymentResponse[]; hasNext: boolean };

const SIZE = 50;
const PAGE_SIZE = 200;

/**
 * "Pagos a proveedores" (UC-PAY-006): the company's supplier payments, newest payment date first, filtered by the status chips (a
 * user who approves payments lands on "Por aprobar"), a search of the PAG number or the reference, the supplier, the bank account
 * (for who holds `bank.read`) and the dates, sortable by date, number and total; all in the URL
 * (`?estado=&q=&proveedor=&cuenta=&desde=&hasta=&orden=&pagina=`, `estado=todos` for every status on purpose). No total: pages say
 * only whether there is a next one. A row opens the payment; the entry's number opens the entry for who holds `journal.read`.
 * "Registrar pago" for who holds `payment.prepare` (UC-PAY-008).
 */
@Component({
  selector: 'bba-payments-page',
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
    <bba-page-header
      [title]="'purchasing.payments.title' | translate"
      [subtitle]="'purchasing.payments.subtitle' | translate"
      [back]="arrivedFrom"
    >
      <div actions>
        @if (canSettings) {
          <bba-button
            variant="text"
            icon="settings"
            data-testid="payment-settings"
            [label]="'purchasing.paymentSettings.open' | translate"
            (clicked)="settings()"
          />
        }
        @if (canPrepare && canRecord) {
          <!-- UC-PAY-003 A6 (slice 14b stage 2): record a supplier's document and prepare its payment on one screen. -->
          <bba-button
            variant="outlined"
            icon="receipt_long"
            data-testid="invoice-and-pay"
            [label]="'purchasing.invoiceAndPay.title' | translate"
            (clicked)="invoiceAndPay()"
          />
        }
        @if (canPrepare) {
          <bba-button
            variant="filled"
            icon="paid"
            data-testid="new-payment"
            [label]="'purchasing.payments.new' | translate"
            (clicked)="create()"
          />
        }
      </div>
    </bba-page-header>

    <bba-button-toggle-group
      data-testid="status-chips"
      [label]="'purchasing.payments.status' | translate"
      [options]="statusOptions"
      [selected]="statusFilter()"
      (selectedChange)="pickStatuses($event)"
    />

    <bba-filters-bar [active]="filtered()" (clear)="clearFilters()">
      @for (key of [searchKey()]; track key) {
        <bba-search
          class="search"
          data-testid="payment-search"
          [label]="'purchasing.payments.search' | translate"
          [value]="qFilter() ?? ''"
          (valueChange)="search($event)"
        />
      }
      @if (canSuppliers) {
        <bba-combobox
          class="supplier"
          data-testid="supplier-filter"
          [label]="'purchasing.payments.supplier' | translate"
          [control]="supplier"
          [options]="supplierChoices()"
        />
      }
      @if (canBanks) {
        <bba-select
          class="bank"
          data-testid="bank-filter"
          [label]="'purchasing.payments.bankAccount' | translate"
          [control]="bank"
          [options]="bankChoices()"
          [emptyLabel]="'purchasing.payments.anyBank' | translate"
        />
      }
      <bba-date-input class="date" [label]="'purchasing.payments.from' | translate" [control]="from" name="desde" />
      <bba-date-input class="date" [label]="'purchasing.payments.to' | translate" [control]="to" name="hasta" />
    </bba-filters-bar>

    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'purchasing.payments.loading' | translate" />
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
              icon="paid"
              [title]="'purchasing.payments.emptyTitle' | translate"
              [body]="(canPrepare ? 'purchasing.payments.emptyBody' : 'purchasing.payments.emptyBodyReader') | translate"
            />
          }
        } @else {
          <bba-table
            data-testid="payments"
            [label]="'purchasing.payments.title' | translate"
            [sort]="sort()"
            [paged]="true"
            [page]="page()"
            [hasNext]="$any(load()).hasNext"
            (sortChange)="sortBy($event)"
            (pageChange)="goToPage($event)"
          >
            <thead>
              <tr>
                <th class="hide-xs" bba-sort-header="paymentDate" [label]="'purchasing.payment.date' | translate"></th>
                <th bba-sort-header="number" [label]="'purchasing.payment.number' | translate"></th>
                <th scope="col">{{ 'purchasing.payment.supplier' | translate }}</th>
                <th scope="col" class="wide-col">{{ 'purchasing.payment.bankAccount' | translate }}</th>
                <th scope="col" class="hide-xs">{{ 'purchasing.payment.method' | translate }}</th>
                <th scope="col" class="wide-col">{{ 'purchasing.payment.reference' | translate }}</th>
                <th class="num" bba-sort-header="total" [label]="'purchasing.payment.total' | translate"></th>
                <th scope="col" class="num hide-xs">{{ 'purchasing.payment.bankAmount' | translate }}</th>
                <th scope="col">{{ 'purchasing.payment.status' | translate }}</th>
                <th scope="col" class="hide-xs">{{ 'purchasing.payment.entry' | translate }}</th>
              </tr>
            </thead>
            <tbody>
              @for (payment of $any(load()).items; track payment.id) {
                <tr [attr.data-id]="payment.id" [attr.data-number]="payment.number">
                  <td class="cell-nowrap hide-xs">{{ date(payment.paymentDate) }}</td>
                  <th scope="row" class="cell-nowrap">
                    <a class="mono link" data-testid="payment-link" [routerLink]="['/compras/pagos', payment.id]" [state]="origin.from()">{{
                      payment.number
                    }}</a>
                    <span class="caption text-secondary date-inline">{{ date(payment.paymentDate) }}</span>
                  </th>
                  <td>
                    <span class="block">{{ payment.supplier.legalName }}</span>
                    <span class="caption text-secondary narrow-only"
                      >{{ payment.bankAccount.name }} · <span class="mono">{{ payment.reference }}</span></span
                    >
                  </td>
                  <td class="wide-col">{{ payment.bankAccount.name }}</td>
                  <td class="hide-xs">{{ methodLabel(payment.method) }}</td>
                  <td class="mono wide-col" data-testid="payment-reference">{{ payment.reference }}</td>
                  <td class="num cell-nowrap" data-testid="payment-total">{{ money(payment.total) }}</td>
                  <!-- Slice 14c-1: what the bank pays, the applied total less the ISR plus the advances (UC-PAY-006). -->
                  <td class="num cell-nowrap hide-xs" data-testid="payment-bank-amount">{{ money(payment.bankAmount) }}</td>
                  <td>
                    <bba-status-tag data-testid="payment-status" [tone]="tone(payment.status)" [label]="statusLabel(payment.status)" />
                    @if (payment.barred; as bar) {
                      <bba-reason class="barred" data-testid="barred" [text]="'purchasing.barred.' + bar.role" />
                    }
                  </td>
                  <td class="cell-nowrap hide-xs">
                    @if (payment.entry; as entry) {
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
                      <span class="text-secondary">—</span>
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
    .bank {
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
    .block {
      display: block;
    }
    .caption {
      display: block;
      font-size: var(--font-size-caption);
    }
    /* Below xl the bank account and the reference go under the supplier. */
    .wide-col {
      display: none;
      @include bp.up(xl) {
        display: table-cell;
      }
    }
    .narrow-only {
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
export class PaymentsPage implements OnInit {
  readonly estado = input<string | undefined>();
  readonly proveedor = input<string | undefined>();
  readonly cuenta = input<string | undefined>();
  readonly desde = input<string | undefined>();
  readonly hasta = input<string | undefined>();
  readonly q = input<string | undefined>();
  readonly orden = input<string | undefined>();
  readonly pagina = input<string | undefined>();

  private readonly api = inject(PayApi);
  private readonly suppliers = inject(SupApi);
  private readonly treasury = inject(TreApi);
  private readonly translate = inject(TranslateService);
  private readonly router = inject(Router);
  protected readonly origin = inject(OriginNav);
  /** "Volver a <the page that sent the person here>" (UX-2); none when the page was reached from the menu or a bookmark. Read once. */
  protected readonly arrivedFrom = this.origin.arrived();
  private readonly destroy = inject(DestroyRef);
  private readonly session = inject(SessionStore);

  protected readonly canPrepare = this.session.can('payment.prepare');
  protected readonly canSettings = this.session.can('payment_setting.update');
  private readonly dialog = inject(MatDialog);
  protected readonly canRecord = this.session.can('supplier_invoice.post');
  /** UC-PAY-006 step 2: who approves payments lands on "Por aprobar". */
  private readonly approver = this.session.can('payment.approve');
  protected readonly canSuppliers = this.session.can('supplier.read');
  protected readonly canBanks = this.session.can('bank.read');
  protected readonly canJournal = this.session.can('journal.read');
  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly supplierChoices = signal<ComboOption[]>([]);
  protected readonly bankChoices = signal<SelectOption[]>([]);
  protected readonly supplier = new FormControl<string | null>(null);
  protected readonly bank = new FormControl<string | null>(null);
  protected readonly from = new FormControl('', { nonNullable: true });
  protected readonly to = new FormControl('', { nonNullable: true });
  protected readonly searchKey = signal(0);
  protected readonly statusOptions: ToggleOption[] = PAYMENT_STATUSES.map((value) => ({
    value,
    label: this.label(`paymentChip.${value}`, value)
  }));
  private generation = 0;

  private readonly url = computed(() => ({
    estado: this.estado(),
    proveedor: this.proveedor(),
    cuenta: this.cuenta(),
    desde: this.desde(),
    hasta: this.hasta(),
    q: this.q(),
    orden: this.orden(),
    pagina: this.pagina()
  }));
  protected readonly statusFilter = computed(() => paymentStatusFilterOf(this.url(), this.approver));
  protected readonly supplierFilter = computed(() => idFilterOf(this.proveedor()));
  protected readonly bankFilter = computed(() => idFilterOf(this.cuenta()));
  protected readonly fromFilter = computed(() => dateFilterOf(this.desde()));
  protected readonly toFilter = computed(() => dateFilterOf(this.hasta()));
  protected readonly qFilter = computed(() => paymentSearchOf(this.q()));
  protected readonly sort = computed(() => paymentSortOf(this.orden()));
  protected readonly page = computed(() => orderPageOf(this.pagina()));
  protected readonly filtered = computed(
    () =>
      this.statusFilter().length > 0 ||
      !!(this.supplierFilter() || this.bankFilter() || this.fromFilter() || this.toFilter() || this.qFilter())
  );

  constructor() {
    effect(() => {
      this.url();
      untracked(() => void this.reload());
    });
  }

  ngOnInit(): void {
    this.supplier.setValue(this.supplierFilter(), { emitEvent: false });
    this.bank.setValue(this.bankFilter(), { emitEvent: false });
    this.from.setValue(this.fromFilter() ?? '', { emitEvent: false });
    this.to.setValue(this.toFilter() ?? '', { emitEvent: false });
    this.supplier.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => this.filterBy({ proveedor: value }));
    this.bank.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => this.filterBy({ cuenta: value }));
    this.from.valueChanges.pipe(debounceTime(150), takeUntilDestroyed(this.destroy)).subscribe((value) => this.dateChanged('desde', value));
    this.to.valueChanges.pipe(debounceTime(150), takeUntilDestroyed(this.destroy)).subscribe((value) => this.dateChanged('hasta', value));
    if (this.canSuppliers) void this.loadSupplierChoices();
    if (this.canBanks) void this.loadBankChoices();
  }

  protected tone(status: PaymentStatus) {
    return PAYMENT_TONE[status] ?? 'neutral';
  }

  protected statusLabel(status: string): string {
    return this.label(`paymentStatus.${status}`, status);
  }

  protected methodLabel(method: string): string {
    return this.label(`method.${method}`, method);
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  protected date(iso: string): string {
    return formatDate(iso);
  }

  /** No chip on means every status; an approver's "every status" is written down, or the page would land on "Por aprobar" again. */
  protected pickStatuses(statuses: readonly string[]): void {
    const ordered = PAYMENT_STATUSES.filter((status) => statuses.includes(status));
    this.navigate({ estado: ordered.length > 0 ? ordered.join(',') : this.approver ? ALL_STATUSES : null, pagina: null });
  }

  protected search(text: string): void {
    this.filterBy({ q: paymentSearchOf(text) });
  }

  /** A filter changed: the statuses on screen stay as they are (written down, so the approver's landing does not come back). */
  private filterBy(params: Record<string, string | null>): void {
    this.navigate({ ...params, estado: this.statusParam(), pagina: null });
  }

  private statusParam(): string | null {
    const statuses = this.statusFilter();
    if (statuses.length > 0) return statuses.join(',');
    return this.approver ? ALL_STATUSES : null;
  }

  /** A date reaches the URL only when it is complete and real, or when the box is emptied. */
  private dateChanged(name: 'desde' | 'hasta', value: string): void {
    if (value === '' || dateFilterOf(value)) this.filterBy({ [name]: value === '' ? null : value });
  }

  protected sortBy(sort: string): void {
    this.navigate({ orden: sort === DEFAULT_PAYMENT_SORT ? null : sort, pagina: null });
  }

  protected goToPage(page: number): void {
    this.navigate({ pagina: page === 1 ? null : page });
  }

  protected clearFilters(): void {
    this.supplier.setValue(null, { emitEvent: false });
    this.bank.setValue(null, { emitEvent: false });
    this.from.setValue('', { emitEvent: false });
    this.to.setValue('', { emitEvent: false });
    this.searchKey.update((key) => key + 1);
    this.navigate({
      estado: this.approver ? ALL_STATUSES : null,
      proveedor: null,
      cuenta: null,
      desde: null,
      hasta: null,
      q: null,
      pagina: null
    });
  }

  protected invoiceAndPay(): void {
    void this.origin.open(this.router.createUrlTree(['/compras/pagos/registrar-y-pagar']));
  }

  /** UC-PAY-038, UC-PAY-039: the account groups an adjustment may not use. */
  protected settings(): void {
    this.dialog.open(PaymentSettingsDialog, { ...dialogSize('sm'), autoFocus: 'first-tabbable' });
  }

  protected create(): void {
    void this.origin.open(this.router.createUrlTree(['/compras/pagos/nuevo']));
  }

  private navigate(params: Record<string, string | number | null>): void {
    void this.router.navigate([], { queryParams: params, queryParamsHandling: 'merge' });
  }

  /** Every supplier, stopped ones too (their payments stay listed); a failure leaves the filter empty. */
  private async loadSupplierChoices(): Promise<void> {
    try {
      this.supplierChoices.set(supplierOptions(await loadSuppliers(this.suppliers)));
    } catch {
      this.supplierChoices.set([]);
    }
  }

  /** Every bank account, inactive ones too (their payments stay listed); a failure leaves the filter empty. */
  private async loadBankChoices(): Promise<void> {
    try {
      const options: SelectOption[] = [];
      for (let page = 1; ; page++) {
        const answer = await firstValueFrom(this.treasury.listBankAccounts({ query: { page, size: PAGE_SIZE } }));
        options.push(...answer.items.map((account) => ({ value: account.id, label: `${account.name} · ${account.bankName}` })));
        if (!answer.page.hasNext) break;
      }
      this.bankChoices.set(options);
    } catch {
      this.bankChoices.set([]);
    }
  }

  protected async reload(): Promise<void> {
    const generation = ++this.generation;
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      const query = paymentListQuery(this.url(), this.approver, SIZE);
      const answer = await firstValueFrom(this.api.listSupplierPayments({ query }));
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
