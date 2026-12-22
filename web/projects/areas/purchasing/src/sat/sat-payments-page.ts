import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import type { SatPaymentResponse } from '@bba/api';
import { PayApi } from '@bba/api/pay';
import { TreApi } from '@bba/api/tre';
import { type ApiError, OriginNav, SessionStore, toApiError } from '@bba/core';
import {
  ReasonComponent,
  ButtonComponent,
  ButtonToggleGroupComponent,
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
  formatMoney,
  todayInGuatemala
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { debounceTime, firstValueFrom } from 'rxjs';
import {
  DEFAULT_SAT_SORT,
  type SatPaymentStatus,
  monthChoices,
  monthFilterOf,
  monthOf,
  monthText,
  satListQuery,
  satSortOf,
  satStatusFilterOf
} from '../isr-rules';
import { dateFilterOf, idFilterOf, orderPageOf } from '../order-rules';
import { ALL_STATUSES, PAYMENT_STATUSES, PAYMENT_TONE, paymentSearchOf } from '../payment-rules';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; items: SatPaymentResponse[]; hasNext: boolean };

const SIZE = 50;
const PAGE_SIZE = 200;

/**
 * "Pagos a SAT" (UC-PAY-018): the payments of a month's ISR withholdings to SAT, newest payment date first, shaped as "Pagos a
 * proveedores": the status chips (a user who approves payments lands on "Por aprobar"), a search of the PSA number or the
 * BancaSAT reference, the month, the bank account (for who holds `bank.read`) and the dates, sortable by date, number and total, all
 * in the URL (`?estado=&q=&mes=&cuenta=&desde=&hasta=&orden=&pagina=`; `estado=todos` for every status on purpose). A row opens the
 * payment; "Nuevo pago a SAT" for who holds `payment.prepare`.
 */
@Component({
  selector: 'bba-sat-payments-page',
  imports: [
    ReasonComponent,
    RouterLink,
    PageHeaderComponent,
    ButtonComponent,
    ButtonToggleGroupComponent,
    FiltersBarComponent,
    SearchComponent,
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
    <bba-page-header [title]="'purchasing.sat.title' | translate" [subtitle]="'purchasing.sat.subtitle' | translate" [back]="arrivedFrom">
      <div actions>
        @if (canPrepare) {
          <bba-button
            variant="filled"
            icon="account_balance"
            data-testid="new-sat-payment"
            [label]="'purchasing.sat.new' | translate"
            (clicked)="create()"
          />
        }
      </div>
    </bba-page-header>

    <bba-button-toggle-group
      data-testid="status-chips"
      [label]="'purchasing.sat.status' | translate"
      [options]="statusOptions"
      [selected]="statusFilter()"
      (selectedChange)="pickStatuses($event)"
    />

    <bba-filters-bar [active]="filtered()" (clear)="clearFilters()">
      @for (key of [searchKey()]; track key) {
        <bba-search
          class="search"
          data-testid="sat-search"
          [label]="'purchasing.sat.search' | translate"
          [value]="qFilter() ?? ''"
          (valueChange)="search($event)"
        />
      }
      <bba-select
        class="month-filter"
        data-testid="month-filter"
        [label]="'purchasing.sat.month' | translate"
        [control]="month"
        [options]="monthOptions"
        [emptyLabel]="'purchasing.sat.anyMonth' | translate"
      />
      @if (canBanks) {
        <bba-select
          class="bank"
          data-testid="bank-filter"
          [label]="'purchasing.sat.bankAccount' | translate"
          [control]="bank"
          [options]="bankChoices()"
          [emptyLabel]="'purchasing.sat.anyBank' | translate"
        />
      }
      <bba-date-input class="date" [label]="'purchasing.sat.from' | translate" [control]="from" name="desde" />
      <bba-date-input class="date" [label]="'purchasing.sat.to' | translate" [control]="to" name="hasta" />
    </bba-filters-bar>

    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'purchasing.sat.loading' | translate" />
      }
      @case ('error') {
        <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
      }
      @default {
        @if ($any(load()).items.length === 0 && page() === 1) {
          @if (onlyDefaultChip()) {
            <bba-empty-state data-testid="empty-pending" icon="task_alt" [title]="'purchasing.sat.nonePending' | translate">
              <bba-button variant="text" data-testid="show-all" [label]="'purchasing.showAll' | translate" (clicked)="showAll()" />
            </bba-empty-state>
          } @else if (filtered()) {
            <bba-empty-state variant="filtered" (clearFilters)="clearFilters()" />
          } @else {
            <bba-empty-state
              icon="account_balance"
              [title]="'purchasing.sat.emptyTitle' | translate"
              [body]="(canPrepare ? 'purchasing.sat.emptyBody' : 'purchasing.sat.emptyBodyReader') | translate"
            />
          }
        } @else {
          <bba-table
            data-testid="sat-payments"
            [label]="'purchasing.sat.title' | translate"
            [sort]="sort()"
            [paged]="true"
            [page]="page()"
            [hasNext]="$any(load()).hasNext"
            (sortChange)="sortBy($event)"
            (pageChange)="goToPage($event)"
          >
            <thead>
              <tr>
                <th class="hide-xs" bba-sort-header="paymentDate" [label]="'purchasing.sat.date' | translate"></th>
                <th bba-sort-header="number" [label]="'purchasing.sat.number' | translate"></th>
                <th scope="col" class="hide-xs">{{ 'purchasing.sat.monthColumn' | translate }}</th>
                <th scope="col" class="hide-xs">{{ 'purchasing.sat.bankAccountColumn' | translate }}</th>
                <th scope="col" class="hide-xs">{{ 'purchasing.sat.reference' | translate }}</th>
                <th class="num" bba-sort-header="total" [label]="'purchasing.sat.total' | translate"></th>
                <th scope="col" class="hide-xs">{{ 'purchasing.sat.concept' | translate }}</th>
                <th scope="col">{{ 'purchasing.sat.statusColumn' | translate }}</th>
                <th scope="col" class="hide-xs">{{ 'purchasing.sat.entry' | translate }}</th>
              </tr>
            </thead>
            <tbody>
              @for (payment of $any(load()).items; track payment.id) {
                <tr [attr.data-id]="payment.id" [attr.data-number]="payment.number">
                  <td class="cell-nowrap hide-xs">{{ date(payment.paymentDate) }}</td>
                  <th scope="row" class="cell-nowrap">
                    <a class="mono link" data-testid="sat-link" [routerLink]="['/compras/pagos-sat', payment.id]" [state]="origin.from()">{{
                      payment.number
                    }}</a>
                    <span class="caption text-secondary narrow-only">{{ monthLabel(payment.periodMonth) }}</span>
                  </th>
                  <td class="mono cell-nowrap hide-xs">{{ monthLabel(payment.periodMonth) }}</td>
                  <td class="hide-xs">{{ payment.bankAccount.name }}</td>
                  <td class="mono hide-xs" data-testid="sat-reference">
                    @if (payment.reference) {
                      {{ payment.reference }}
                    } @else {
                      <span class="text-secondary">—</span>
                    }
                  </td>
                  <td class="num cell-nowrap" data-testid="sat-total">{{ money(payment.total) }}</td>
                  <td class="hide-xs" data-testid="sat-concept">
                    <!-- Slice 14h: a month's withholdings say how many; another tax says which (BR-PAY-030). -->
                    @if (payment.kind === 'IMPUESTO') {
                      {{ label('satTaxType.' + payment.taxType, payment.taxType ?? '') }}
                    } @else if (payment.kind === 'DUCA') {
                      <span data-testid="sat-lines">{{ label('satKind.DUCA', 'DUCA') }}</span>
                    } @else {
                      <span data-testid="sat-lines">{{
                        'purchasing.sat.withholdingsCount' | translate: { count: payment.lineCount }
                      }}</span>
                    }
                  </td>
                  <td>
                    <bba-status-tag data-testid="sat-status" [tone]="tone(payment.status)" [label]="statusLabel(payment.status)" />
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
    .month-filter {
      flex: 0 1 12rem;
      @include bp.down(xs) {
        flex: 1 1 100%;
      }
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
    .caption {
      display: block;
      font-size: var(--font-size-caption);
    }
    .narrow-only {
      display: none;
      @include bp.down(xs) {
        display: block;
      }
    }
  `
})
export class SatPaymentsPage implements OnInit {
  readonly estado = input<string | undefined>();
  readonly mes = input<string | undefined>();
  readonly cuenta = input<string | undefined>();
  readonly desde = input<string | undefined>();
  readonly hasta = input<string | undefined>();
  readonly q = input<string | undefined>();
  readonly orden = input<string | undefined>();
  readonly pagina = input<string | undefined>();

  private readonly api = inject(PayApi);
  private readonly treasury = inject(TreApi);
  private readonly translate = inject(TranslateService);
  private readonly router = inject(Router);
  protected readonly origin = inject(OriginNav);
  /** "Volver a <the page that sent the person here>" (UX-2); none when the page was reached from the menu or a bookmark. Read once. */
  protected readonly arrivedFrom = this.origin.arrived();
  private readonly destroy = inject(DestroyRef);
  private readonly session = inject(SessionStore);

  protected readonly canPrepare = this.session.can('payment.prepare');
  /** UC-PAY-018 step 2: who approves payments lands on "Por aprobar". */
  private readonly approver = this.session.can('payment.approve');
  protected readonly canBanks = this.session.can('bank.read');
  protected readonly canJournal = this.session.can('journal.read');
  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly bankChoices = signal<SelectOption[]>([]);
  protected readonly bank = new FormControl<string | null>(null);
  protected readonly month = new FormControl<string | null>(null);
  protected readonly from = new FormControl('', { nonNullable: true });
  protected readonly to = new FormControl('', { nonNullable: true });
  protected readonly searchKey = signal(0);
  protected readonly monthOptions: SelectOption[] = monthChoices(todayInGuatemala());
  protected readonly statusOptions: ToggleOption[] = PAYMENT_STATUSES.map((value) => ({
    value,
    label: this.label(`paymentChip.${value}`, value)
  }));
  private generation = 0;

  private readonly url = computed(() => ({
    estado: this.estado(),
    mes: this.mes(),
    cuenta: this.cuenta(),
    desde: this.desde(),
    hasta: this.hasta(),
    q: this.q(),
    orden: this.orden(),
    pagina: this.pagina()
  }));
  protected readonly statusFilter = computed(() => satStatusFilterOf(this.url(), this.approver));
  protected readonly qFilter = computed(() => paymentSearchOf(this.q()));
  protected readonly sort = computed(() => satSortOf(this.orden()));
  protected readonly page = computed(() => orderPageOf(this.pagina()));
  /** Every filter but the status chip. */
  protected readonly otherFilters = computed(
    () =>
      !!(
        monthFilterOf(this.mes()) ||
        idFilterOf(this.cuenta()) ||
        dateFilterOf(this.desde()) ||
        dateFilterOf(this.hasta()) ||
        this.qFilter()
      )
  );
  protected readonly filtered = computed(() => this.statusFilter().length > 0 || this.otherFilters());
  /** Only the approver's default chip is on, so an empty list means nothing waits: not a search that found nothing (PURCHASING-06). */
  protected readonly onlyDefaultChip = computed(() => this.approver && this.estado() === undefined && !this.otherFilters());

  constructor() {
    effect(() => {
      this.url();
      untracked(() => void this.reload());
    });
  }

  ngOnInit(): void {
    this.bank.setValue(idFilterOf(this.cuenta()), { emitEvent: false });
    this.month.setValue(monthFilterOf(this.mes()), { emitEvent: false });
    this.from.setValue(dateFilterOf(this.desde()) ?? '', { emitEvent: false });
    this.to.setValue(dateFilterOf(this.hasta()) ?? '', { emitEvent: false });
    this.bank.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => this.filterBy({ cuenta: value }));
    this.month.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => this.filterBy({ mes: value }));
    this.from.valueChanges.pipe(debounceTime(150), takeUntilDestroyed(this.destroy)).subscribe((value) => this.dateChanged('desde', value));
    this.to.valueChanges.pipe(debounceTime(150), takeUntilDestroyed(this.destroy)).subscribe((value) => this.dateChanged('hasta', value));
    if (this.canBanks) void this.loadBankChoices();
  }

  protected tone(status: SatPaymentStatus) {
    return PAYMENT_TONE[status] ?? 'neutral';
  }

  protected statusLabel(status: string): string {
    return this.label(`paymentStatus.${status}`, status);
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  protected date(iso: string): string {
    return formatDate(iso);
  }

  protected monthLabel(iso: string): string {
    return monthText(monthOf(iso));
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
    const statuses = this.statusFilter();
    const estado = statuses.length > 0 ? statuses.join(',') : this.approver ? ALL_STATUSES : null;
    this.navigate({ ...params, estado, pagina: null });
  }

  private dateChanged(name: 'desde' | 'hasta', value: string): void {
    if (value === '' || dateFilterOf(value)) this.filterBy({ [name]: value === '' ? null : value });
  }

  protected sortBy(sort: string): void {
    this.navigate({ orden: sort === DEFAULT_SAT_SORT ? null : sort, pagina: null });
  }

  protected goToPage(page: number): void {
    this.navigate({ pagina: page === 1 ? null : page });
  }

  /** "Ver todos": clears the default chip, every status. */
  protected showAll(): void {
    this.navigate({ estado: ALL_STATUSES, pagina: null });
  }

  protected clearFilters(): void {
    this.bank.setValue(null, { emitEvent: false });
    this.month.setValue(null, { emitEvent: false });
    this.from.setValue('', { emitEvent: false });
    this.to.setValue('', { emitEvent: false });
    this.searchKey.update((key) => key + 1);
    this.navigate({
      estado: this.approver ? ALL_STATUSES : null,
      mes: null,
      cuenta: null,
      desde: null,
      hasta: null,
      q: null,
      pagina: null
    });
  }

  protected create(): void {
    void this.origin.open(this.router.createUrlTree(['/compras/pagos-sat/nuevo']));
  }

  private navigate(params: Record<string, string | number | null>): void {
    void this.router.navigate([], { queryParams: params, queryParamsHandling: 'merge' });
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
      const answer = await firstValueFrom(this.api.listSatPayments({ query: satListQuery(this.url(), this.approver, SIZE) }));
      if (generation === this.generation) this.load.set({ state: 'ready', items: answer.items, hasNext: answer.page.hasNext });
    } catch (error) {
      if (generation === this.generation) this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  protected label(key: string, raw: string): string {
    const full = `purchasing.${key}`;
    const text = this.translate.instant(full) as string;
    return text === full ? raw : text;
  }
}
