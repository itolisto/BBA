import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import type { ReceiptResponse } from '@bba/api';
import { CliApi } from '@bba/api/cli';
import { SalApi } from '@bba/api/sal';
import { TreApi } from '@bba/api/tre';
import { type ApiError, OriginNav, SessionStore, toApiError } from '@bba/core';
import {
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
  SwitchComponent,
  TableComponent,
  formatDate,
  formatMoney
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { debounceTime, firstValueFrom } from 'rxjs';
import {
  DEFAULT_RECEIPT_SORT,
  RECEIPT_FORMS,
  RECEIPT_STATUSES,
  RECEIPT_TONE,
  receiptFormFilterOf,
  receiptListQuery,
  receiptSearchOf,
  receiptSortOf,
  receiptStatusFilterOf,
  receivedInOf,
  waitingFilterOf
} from '../receipt-rules';
import { dateFilterOf, idFilterOf, pageOf } from '../sale-rules';
import { loadCustomers } from '../sales/sale-choices';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; items: ReceiptResponse[]; hasNext: boolean };

const SIZE = 50;
const BANK_PAGE = 200;

/**
 * "Cobros" (UC-SAL-007): the company's receipts, newest receipt date first, filtered by the customer, the status, the form, the bank
 * account (for who holds `bank.read`), the dates and a search of the REC number or the reference; sortable by date, number and
 * amount; all in the URL (`?cliente=&estado=&forma=&cuenta=&desde=&hasta=&q=&orden=&pagina=`). No total: pages say only whether
 * there is a next one. "Cuenta" is Caja, the bank account's name, or "Banco" when the API names no account (a session without
 * `bank.read`, 2026-11-25). A row opens the receipt; the entry's number opens the entry for who holds `journal.read`. "Registrar
 * cobro" for who holds `receipt.create` (UC-SAL-009). "Solo cheques por confirmar" (`?porConfirmar=si`) lists the posted cheques
 * whose funds treasury has not confirmed (UC-SAL-007 A2).
 */
@Component({
  selector: 'bba-receipts-page',
  imports: [
    RouterLink,
    PageHeaderComponent,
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
    SwitchComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: { class: 'navy-workspace' },
  template: `
    <bba-page-header [title]="'sales.receipts.title' | translate" [subtitle]="'sales.receipts.subtitle' | translate">
      <div actions>
        @if (canCreate) {
          <bba-button
            variant="filled"
            icon="add"
            data-testid="new-receipt"
            [label]="'sales.receipts.new' | translate"
            (clicked)="create()"
          />
        }
      </div>
    </bba-page-header>

    <bba-filters-bar [active]="filtered()" (clear)="clearFilters()">
      @for (key of [searchKey()]; track key) {
        <bba-search
          class="search"
          data-testid="receipt-search"
          [label]="'sales.receipts.search' | translate"
          [value]="qFilter() ?? ''"
          (valueChange)="search($event)"
        />
      }
      @if (canCustomers) {
        <bba-combobox
          class="wide"
          data-testid="customer-filter"
          [label]="'sales.receipt.customer' | translate"
          [control]="customer"
          [options]="customerChoices()"
        />
      }
      <bba-select
        class="narrow"
        data-testid="status-filter"
        [label]="'sales.receipt.status' | translate"
        [control]="status"
        [options]="statusOptions"
        [emptyLabel]="'sales.receipts.anyStatus' | translate"
      />
      <bba-select
        class="narrow"
        data-testid="form-filter"
        [label]="'sales.receipt.form' | translate"
        [control]="form"
        [options]="formOptions"
        [emptyLabel]="'sales.receipts.anyForm' | translate"
      />
      @if (canBanks) {
        <bba-select
          class="wide"
          data-testid="bank-filter"
          [label]="'sales.receipts.bankAccount' | translate"
          [control]="bank"
          [options]="bankChoices()"
          [emptyLabel]="'sales.receipts.anyForm' | translate"
        />
      }
      <bba-date-input class="date" [label]="'sales.list.from' | translate" [control]="from" name="desde" />
      <bba-date-input class="date" [label]="'sales.list.to' | translate" [control]="to" name="hasta" />
      <bba-switch data-testid="waiting-filter" [label]="'sales.receipts.waiting' | translate" [control]="waiting" />
    </bba-filters-bar>

    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'sales.receipts.loading' | translate" />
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
              [title]="'sales.receipts.emptyTitle' | translate"
              [body]="'sales.receipts.emptyBody' | translate"
            />
          }
        } @else {
          <bba-table
            data-testid="receipts"
            [label]="'sales.receipts.title' | translate"
            [sort]="sort()"
            [paged]="page() > 1 || $any(load()).hasNext"
            [page]="page()"
            [hasNext]="$any(load()).hasNext"
            (sortChange)="sortBy($event)"
            (pageChange)="goToPage($event)"
          >
            <thead>
              <tr>
                <th class="hide-xs" bba-sort-header="receiptDate" [label]="'sales.receipt.date' | translate"></th>
                <th bba-sort-header="number" [label]="'sales.receipt.number' | translate"></th>
                <th scope="col">{{ 'sales.receipt.customer' | translate }}</th>
                <th scope="col" class="mid-col">{{ 'sales.receipt.form' | translate }}</th>
                <th scope="col" class="mid-col">{{ 'sales.receipt.account' | translate }}</th>
                <th scope="col" class="wide-col">{{ 'sales.receipt.reference' | translate }}</th>
                <th class="num" bba-sort-header="amount" [label]="'sales.receipt.amount' | translate"></th>
                <th scope="col">{{ 'sales.receipt.status' | translate }}</th>
                <th scope="col" class="hide-sm">{{ 'sales.receipt.entry' | translate }}</th>
              </tr>
            </thead>
            <tbody>
              @for (receipt of $any(load()).items; track receipt.id) {
                <tr [attr.data-id]="receipt.id" [attr.data-number]="receipt.number">
                  <td class="cell-nowrap hide-xs">{{ date(receipt.receiptDate) }}</td>
                  <th scope="row" class="cell-nowrap">
                    <a class="mono link" data-testid="receipt-link" [routerLink]="['/ventas/cobros', receipt.id]" [state]="origin.from()">{{
                      receipt.number
                    }}</a>
                    <span class="caption text-secondary date-inline">{{ date(receipt.receiptDate) }}</span>
                  </th>
                  <td data-testid="receipt-customer">
                    <span class="block">{{ receipt.customer.legalName }}</span>
                    <span class="caption text-secondary mono">{{ receipt.customer.code }}</span>
                    <span class="caption text-secondary form-inline">{{ formLabel(receipt.form) }} · {{ account(receipt) }}</span>
                    @if (receipt.reference) {
                      <span class="caption text-secondary mono reference-inline">{{ receipt.reference }}</span>
                    }
                  </td>
                  <td class="mid-col" data-testid="receipt-form">{{ formLabel(receipt.form) }}</td>
                  <td class="mid-col" data-testid="receipt-account">{{ account(receipt) }}</td>
                  <td class="mono cell-nowrap wide-col" data-testid="receipt-reference">{{ receipt.reference ?? '—' }}</td>
                  <td class="num cell-nowrap" data-testid="receipt-amount">{{ money(receipt.amount) }}</td>
                  <td>
                    <bba-status-tag data-testid="receipt-status" [tone]="tone(receipt.status)" [label]="statusLabel(receipt.status)" />
                  </td>
                  <td class="cell-nowrap hide-sm">
                    @if (canJournal) {
                      <a
                        class="mono link"
                        data-testid="entry-link"
                        [routerLink]="['/contabilidad/partidas', receipt.entry.id]"
                        [state]="origin.from()"
                        >{{ receipt.entry.number }}</a
                      >
                    } @else {
                      <span class="mono">{{ receipt.entry.number }}</span>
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
    .caption {
      font-size: var(--font-size-caption);
    }
    .hide-sm {
      @include bp.down(sm) {
        display: none;
      }
    }
    /* Below lg the form and the account go under the customer, below xl the reference. */
    .mid-col {
      display: none;
      @include bp.up(lg) {
        display: table-cell;
      }
    }
    .wide-col {
      display: none;
      @include bp.up(xl) {
        display: table-cell;
      }
    }
    .form-inline {
      @include bp.up(lg) {
        display: none;
      }
    }
    .reference-inline {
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
export class ReceiptsPage implements OnInit {
  readonly cliente = input<string | undefined>();
  readonly estado = input<string | undefined>();
  readonly forma = input<string | undefined>();
  readonly cuenta = input<string | undefined>();
  readonly desde = input<string | undefined>();
  readonly hasta = input<string | undefined>();
  readonly q = input<string | undefined>();
  readonly porConfirmar = input<string | undefined>();
  readonly orden = input<string | undefined>();
  readonly pagina = input<string | undefined>();

  private readonly api = inject(SalApi);
  private readonly customers = inject(CliApi);
  private readonly treasury = inject(TreApi);
  private readonly translate = inject(TranslateService);
  private readonly router = inject(Router);
  private readonly destroy = inject(DestroyRef);
  private readonly session = inject(SessionStore);
  protected readonly origin = inject(OriginNav);

  protected readonly canCreate = this.session.can('receipt.create');
  protected readonly canCustomers = this.session.can('customer.read');
  protected readonly canBanks = this.session.can('bank.read');
  protected readonly canJournal = this.session.can('journal.read');
  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly customerChoices = signal<ComboOption[]>([]);
  protected readonly bankChoices = signal<SelectOption[]>([]);
  protected readonly customer = new FormControl<string | null>(null);
  protected readonly status = new FormControl<string | null>(null);
  protected readonly form = new FormControl<string | null>(null);
  protected readonly bank = new FormControl<string | null>(null);
  protected readonly waiting = new FormControl(false, { nonNullable: true });
  protected readonly from = new FormControl('', { nonNullable: true });
  protected readonly to = new FormControl('', { nonNullable: true });
  protected readonly searchKey = signal(0);
  protected readonly statusOptions: SelectOption[] = RECEIPT_STATUSES.map((value) => ({
    value,
    label: this.label(`receiptStatus.${value}`, value)
  }));
  protected readonly formOptions: SelectOption[] = RECEIPT_FORMS.map((value) => ({
    value,
    label: this.label(`receiptForm.${value}`, value)
  }));
  private generation = 0;

  protected readonly customerFilter = computed(() => idFilterOf(this.cliente()));
  protected readonly statusFilter = computed(() => receiptStatusFilterOf(this.estado()));
  protected readonly formFilter = computed(() => receiptFormFilterOf(this.forma()));
  protected readonly bankFilter = computed(() => idFilterOf(this.cuenta()));
  protected readonly fromFilter = computed(() => dateFilterOf(this.desde()));
  protected readonly toFilter = computed(() => dateFilterOf(this.hasta()));
  protected readonly qFilter = computed(() => receiptSearchOf(this.q()));
  protected readonly waitingFilter = computed(() => waitingFilterOf(this.porConfirmar()));
  protected readonly sort = computed(() => receiptSortOf(this.orden()));
  protected readonly page = computed(() => pageOf(this.pagina()));
  protected readonly filtered = computed(
    () =>
      !!(
        this.customerFilter() ||
        this.statusFilter() ||
        this.formFilter() ||
        this.bankFilter() ||
        this.fromFilter() ||
        this.toFilter() ||
        this.qFilter() ||
        this.waitingFilter()
      )
  );

  constructor() {
    effect(() => {
      this.customerFilter();
      this.statusFilter();
      this.formFilter();
      this.bankFilter();
      this.fromFilter();
      this.toFilter();
      this.qFilter();
      this.waitingFilter();
      this.sort();
      this.page();
      untracked(() => void this.reload());
    });
  }

  ngOnInit(): void {
    this.customer.setValue(this.customerFilter(), { emitEvent: false });
    this.status.setValue(this.statusFilter(), { emitEvent: false });
    this.form.setValue(this.formFilter(), { emitEvent: false });
    this.bank.setValue(this.bankFilter(), { emitEvent: false });
    this.waiting.setValue(this.waitingFilter(), { emitEvent: false });
    this.from.setValue(this.fromFilter() ?? '', { emitEvent: false });
    this.to.setValue(this.toFilter() ?? '', { emitEvent: false });
    this.customer.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => this.navigate({ cliente: value, pagina: null }));
    this.status.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => this.navigate({ estado: value, pagina: null }));
    this.form.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => this.navigate({ forma: value, pagina: null }));
    this.bank.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => this.navigate({ cuenta: value, pagina: null }));
    this.waiting.valueChanges
      .pipe(takeUntilDestroyed(this.destroy))
      .subscribe((value) => this.navigate({ porConfirmar: value ? 'si' : null, pagina: null }));
    this.from.valueChanges.pipe(debounceTime(150), takeUntilDestroyed(this.destroy)).subscribe((value) => this.dateChanged('desde', value));
    this.to.valueChanges.pipe(debounceTime(150), takeUntilDestroyed(this.destroy)).subscribe((value) => this.dateChanged('hasta', value));
    if (this.canCustomers) void this.loadCustomerChoices();
    if (this.canBanks) void this.loadBankChoices();
  }

  protected tone(status: ReceiptResponse['status']) {
    return RECEIPT_TONE[status] ?? 'neutral';
  }

  protected statusLabel(status: string): string {
    return this.label(`receiptStatus.${status}`, status);
  }

  protected formLabel(form: string): string {
    return this.label(`receiptForm.${form}`, form);
  }

  /** "Cuenta": Caja, the bank account's name, or "Banco" when the API withholds it (no `bank.read`). */
  protected account(receipt: ReceiptResponse): string {
    const received = receivedInOf(receipt);
    if (received.kind === 'CASH') return this.label('receipt.cash', 'CASH');
    return received.name ?? this.label('receipt.bank', 'BANK');
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  protected date(iso: string): string {
    return formatDate(iso);
  }

  protected search(text: string): void {
    this.navigate({ q: receiptSearchOf(text), pagina: null });
  }

  /** A date reaches the URL only when it is complete and real, or when the box is emptied. */
  private dateChanged(name: 'desde' | 'hasta', value: string): void {
    if (value === '' || dateFilterOf(value)) this.navigate({ [name]: value === '' ? null : value, pagina: null });
  }

  protected sortBy(sort: string): void {
    this.navigate({ orden: sort === DEFAULT_RECEIPT_SORT ? null : sort, pagina: null });
  }

  protected goToPage(page: number): void {
    this.navigate({ pagina: page === 1 ? null : page });
  }

  protected clearFilters(): void {
    for (const control of [this.customer, this.status, this.form, this.bank]) control.setValue(null, { emitEvent: false });
    this.from.setValue('', { emitEvent: false });
    this.to.setValue('', { emitEvent: false });
    this.waiting.setValue(false, { emitEvent: false });
    this.searchKey.update((key) => key + 1);
    this.navigate({
      cliente: null,
      estado: null,
      forma: null,
      cuenta: null,
      desde: null,
      hasta: null,
      q: null,
      porConfirmar: null,
      pagina: null
    });
  }

  protected create(): void {
    void this.router.navigate(['/ventas/cobros/nuevo'], { state: this.origin.from() });
  }

  private navigate(params: Record<string, string | number | null>): void {
    void this.router.navigate([], { queryParams: params, queryParamsHandling: 'merge' });
  }

  /** Every customer, stopped ones too (their receipts stay listed); a failure leaves the filter empty. */
  private async loadCustomerChoices(): Promise<void> {
    try {
      const customers = await loadCustomers(this.customers);
      this.customerChoices.set(customers.map((customer) => ({ value: customer.id, code: customer.code, label: customer.legalName })));
    } catch {
      this.customerChoices.set([]);
    }
  }

  /** Every bank account, inactive ones too (their receipts stay listed), for who holds `bank.read`. */
  private async loadBankChoices(): Promise<void> {
    try {
      const options: SelectOption[] = [];
      for (let page = 1; ; page++) {
        const answer = await firstValueFrom(this.treasury.listBankAccounts({ query: { page, size: BANK_PAGE } }));
        options.push(...answer.items.map((bank) => ({ value: bank.id, label: `${bank.name} · ${bank.bankName}` })));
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
      const query = receiptListQuery(
        {
          cliente: this.cliente(),
          estado: this.estado(),
          forma: this.forma(),
          // The bank account filter needs bank.read (UC-SAL-007 E3): an old link's `cuenta=` is left out for a session without it.
          cuenta: this.canBanks ? this.cuenta() : undefined,
          desde: this.desde(),
          hasta: this.hasta(),
          q: this.q(),
          porConfirmar: this.porConfirmar(),
          orden: this.orden(),
          pagina: this.pagina()
        },
        SIZE
      );
      const answer = await firstValueFrom(this.api.listReceipts({ query }));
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
