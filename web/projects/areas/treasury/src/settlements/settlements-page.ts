import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import type { CardSettlementResponse } from '@bba/api';
import { CoaApi } from '@bba/api/coa';
import { FinApi } from '@bba/api/fin';
import { TreApi } from '@bba/api/tre';
import { type ApiError, OriginNav, SessionStore, toApiError } from '@bba/core';
import {
  DateInputComponent,
  ButtonComponent,
  EmptyStateComponent,
  InfoTipComponent,
  ErrorStateComponent,
  FiltersBarComponent,
  KpiTileComponent,
  PageHeaderComponent,
  SearchComponent,
  type SelectOption,
  SelectComponent,
  SortHeaderComponent,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  formatDate,
  formatMoney
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { debounceTime, firstValueFrom } from 'rxjs';
import { loadBankBalances } from '../bank-balances';
import { bankBalance } from '../movement-rules';
import {
  DEFAULT_SETTLEMENT_SORT,
  SETTLEMENT_STATUSES,
  SETTLEMENT_TONE,
  type SettlementStatus,
  dateFilterOf,
  idFilterOf,
  pageOf,
  settlementListQuery,
  settlementSortOf,
  settlementStatusFilterOf
} from '../reconciliation-rules';
import { areaLabel, loadAllBankAccounts, periodShort } from '../reconciliation/shared';

type Load =
  { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; items: CardSettlementResponse[]; hasNext: boolean };

const SIZE = 50;

/**
 * "Liquidaciones de tarjetas" (UC-TRE-016): the card processors' payouts recorded, the latest first, by bank account, processor,
 * state and dates, all in the URL (`?cuenta=&procesador=&estado=&desde=&hasta=&orden=&pagina=`): date, bank account, processor, its
 * reference (a link to the settlement), gross, commission, net, state, the month it is reconciled in, and its entry. Above them,
 * "Ventas con tarjeta por liquidar": the `CARD_RECEIVABLES` account's balance for who reads the reports and the chart. A settlement
 * is recorded only from its payout line, in "Conciliación bancaria" (UC-TRE-015); no total, pages say whether there is a next one.
 */
@Component({
  selector: 'bba-settlements-page',
  imports: [
    RouterLink,
    PageHeaderComponent,
    FiltersBarComponent,
    SearchComponent,
    SelectComponent,
    DateInputComponent,
    KpiTileComponent,
    TableComponent,
    SortHeaderComponent,
    SpinnerComponent,
    ErrorStateComponent,
    EmptyStateComponent,
    ButtonComponent,
    InfoTipComponent,
    StatusTagComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-page-header [title]="'treasury.settlements.title' | translate" [subtitle]="'treasury.settlements.subtitle' | translate" />

    @if (pending() !== undefined) {
      <div class="tiles">
        <bba-kpi-tile
          data-testid="card-receivables"
          [label]="'treasury.settlements.pending' | translate"
          [value]="pending() === null ? '—' : 'Q ' + money(pending()!)"
          [caption]="'treasury.settlements.pendingCaption' | translate"
        >
          <bba-info-tip text="treasury.settlements.tip.pending" [topic]="'treasury.settlements.pending' | translate" />
          @if (pendingAccountId(); as accountId) {
            <a
              class="link"
              data-testid="pending-ledger-link"
              routerLink="/reportes/libro-mayor"
              [queryParams]="{ cuenta: accountId }"
              [state]="origin.from()"
              >{{ 'treasury.settlements.openLedger' | translate }}</a
            >
          }
        </bba-kpi-tile>
      </div>
    }

    <bba-filters-bar [active]="filtered()" (clear)="clearFilters()">
      <bba-search
        class="processor"
        [label]="'treasury.settlements.processor' | translate"
        [value]="processorFilter()"
        (valueChange)="processorChanged($event)"
      />
      <bba-select
        class="account"
        [label]="'treasury.settlements.bankAccount' | translate"
        [control]="account"
        [options]="accountOptions()"
        [emptyLabel]="'treasury.statements.allAccounts' | translate"
      />
      <bba-select
        class="narrow"
        [label]="'treasury.settlements.status' | translate"
        [control]="status"
        [options]="statusOptions"
        [emptyLabel]="'treasury.movements.allStatuses' | translate"
      />
      <bba-date-input class="date" [label]="'treasury.movements.from' | translate" [control]="from" name="desde" />
      <bba-date-input class="date" [label]="'treasury.movements.to' | translate" [control]="to" name="hasta" />
    </bba-filters-bar>

    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'treasury.settlements.loading' | translate" />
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
              icon="credit_card"
              [title]="'treasury.settlements.emptyTitle' | translate"
              [body]="'treasury.settlements.emptyBody' | translate"
            >
              @if (canReconcile) {
                <bba-button
                  variant="outlined"
                  icon="account_balance"
                  data-testid="go-reconciliation"
                  [label]="'treasury.settlements.goReconciliation' | translate"
                  (clicked)="goReconciliation()"
                />
              }
            </bba-empty-state>
          }
        } @else {
          <bba-table
            data-testid="settlements"
            [stickyFirstColumn]="true"
            [label]="'treasury.settlements.title' | translate"
            [sort]="sort()"
            [paged]="true"
            [page]="page()"
            [hasNext]="$any(load()).hasNext"
            (sortChange)="sortBy($event)"
            (pageChange)="goToPage($event)"
          >
            <thead>
              <tr>
                <th bba-sort-header="date" [label]="'treasury.settlement.date' | translate"></th>
                <th scope="col">{{ 'treasury.settlement.processor' | translate }}</th>
                <th scope="col" class="hide-xs">{{ 'treasury.settlement.bankAccount' | translate }}</th>
                <th class="num" bba-sort-header="gross" [label]="'treasury.settlement.gross' | translate"></th>
                <th scope="col" class="num hide-xs">{{ 'treasury.settlement.fee' | translate }}</th>
                <th scope="col" class="num hide-sm">{{ 'treasury.settlement.vatWithheld' | translate }}</th>
                <th scope="col" class="num">{{ 'treasury.settlement.net' | translate }}</th>
                <th scope="col">{{ 'treasury.settlement.status' | translate }}</th>
                <th scope="col" class="hide-sm">{{ 'treasury.settlement.reconciled' | translate }}</th>
                <th scope="col" class="hide-sm">{{ 'treasury.settlement.entry' | translate }}</th>
              </tr>
            </thead>
            <tbody>
              @for (settlement of $any(load()).items; track settlement.id) {
                <tr [attr.data-reference]="settlement.processorReference" [attr.data-id]="settlement.id">
                  <th scope="row" class="cell-nowrap">{{ date(settlement.date) }}</th>
                  <td>
                    {{ settlement.processor }}
                    <a
                      class="mono link caption"
                      data-testid="settlement-link"
                      [routerLink]="['/tesoreria/liquidaciones', settlement.id]"
                      [state]="origin.from()"
                      >{{ settlement.processorReference }}</a
                    >
                  </td>
                  <td class="hide-xs">{{ settlement.bankAccount.name }}</td>
                  <td class="num cell-nowrap" data-testid="settlement-gross">{{ money(settlement.gross) }}</td>
                  <td class="num cell-nowrap hide-xs" data-testid="settlement-fee">{{ money(settlement.fee) }}</td>
                  <td class="num cell-nowrap hide-sm" data-testid="settlement-vat-withheld">{{ money(settlement.vatWithheld) }}</td>
                  <td class="num cell-nowrap" data-testid="settlement-net">{{ money(settlement.net) }}</td>
                  <td>
                    <bba-status-tag
                      data-testid="settlement-status"
                      [tone]="tone(settlement.status)"
                      [label]="statusLabel(settlement.status)"
                    />
                  </td>
                  <td class="hide-sm cell-nowrap">{{ settlement.match ? short(settlement.match) : '—' }}</td>
                  <td class="hide-sm mono cell-nowrap">
                    @if (canJournal) {
                      <a class="link" [routerLink]="['/contabilidad/partidas', settlement.entry.id]" [state]="origin.from()">{{
                        settlement.entry.number
                      }}</a>
                    } @else {
                      {{ settlement.entry.number }}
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
    .tiles {
      display: grid;
      grid-template-columns: minmax(0, 22rem);
    }
    .processor,
    .account {
      flex: 1 1 14rem;
    }
    .narrow {
      flex: 0 0 11rem;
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
    .hide-sm {
      @include bp.down(sm) {
        display: none;
      }
    }
  `
})
export class SettlementsPage implements OnInit {
  readonly cuenta = input<string | undefined>();
  readonly procesador = input<string | undefined>();
  readonly estado = input<string | undefined>();
  readonly desde = input<string | undefined>();
  readonly hasta = input<string | undefined>();
  readonly orden = input<string | undefined>();
  readonly pagina = input<string | undefined>();

  private readonly api = inject(TreApi);
  private readonly coa = inject(CoaApi);
  private readonly fin = inject(FinApi);
  private readonly translate = inject(TranslateService);
  private readonly router = inject(Router);
  private readonly destroy = inject(DestroyRef);
  private readonly session = inject(SessionStore);
  protected readonly origin = inject(OriginNav);
  protected readonly canJournal = this.session.can('journal.read');
  protected readonly canReconcile = this.session.can('bank.reconcile');
  /** The ledger account of the card sales pending settlement, for the tile's link to its general ledger. */
  protected readonly pendingAccountId = signal<string | null>(null);

  protected readonly load = signal<Load>({ state: 'loading' });
  /** The card sales pending settlement: undefined when not shown, null when it could not be read. */
  protected readonly pending = signal<number | null | undefined>(undefined);
  protected readonly accountOptions = signal<SelectOption[]>([]);
  protected readonly account = new FormControl<string | null>(null);
  protected readonly status = new FormControl<string | null>(null);
  protected readonly from = new FormControl('', { nonNullable: true });
  protected readonly to = new FormControl('', { nonNullable: true });
  protected readonly statusOptions: SelectOption[] = SETTLEMENT_STATUSES.map((value) => ({ value, label: this.statusLabel(value) }));
  private generation = 0;

  protected readonly accountFilter = computed(() => idFilterOf(this.cuenta()));
  protected readonly processorFilter = computed(() => (this.procesador() ?? '').trim());
  protected readonly statusFilter = computed(() => settlementStatusFilterOf(this.estado()));
  protected readonly fromFilter = computed(() => dateFilterOf(this.desde()));
  protected readonly toFilter = computed(() => dateFilterOf(this.hasta()));
  protected readonly sort = computed(() => settlementSortOf(this.orden()));
  protected readonly page = computed(() => pageOf(this.pagina()));
  protected readonly filtered = computed(
    () => !!(this.accountFilter() || this.processorFilter() || this.statusFilter() || this.fromFilter() || this.toFilter())
  );

  constructor() {
    effect(() => {
      this.accountFilter();
      this.processorFilter();
      this.statusFilter();
      this.fromFilter();
      this.toFilter();
      this.sort();
      this.page();
      untracked(() => void this.reload());
    });
  }

  ngOnInit(): void {
    this.account.setValue(this.accountFilter(), { emitEvent: false });
    this.status.setValue(this.statusFilter(), { emitEvent: false });
    this.from.setValue(this.fromFilter() ?? '', { emitEvent: false });
    this.to.setValue(this.toFilter() ?? '', { emitEvent: false });
    this.account.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => this.navigate({ cuenta: value, pagina: null }));
    this.status.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => this.navigate({ estado: value, pagina: null }));
    this.from.valueChanges.pipe(debounceTime(150), takeUntilDestroyed(this.destroy)).subscribe((value) => this.dateChanged('desde', value));
    this.to.valueChanges.pipe(debounceTime(150), takeUntilDestroyed(this.destroy)).subscribe((value) => this.dateChanged('hasta', value));
    void this.loadAccounts();
    void this.loadPending();
  }

  protected tone(status: SettlementStatus) {
    return SETTLEMENT_TONE[status] ?? 'neutral';
  }

  protected statusLabel(status: string): string {
    return areaLabel(this.translate, `settlementStatus.${status}`, status);
  }

  protected short(period: { year: number; month: number }): string {
    return periodShort(this.translate, period);
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  protected date(iso: string): string {
    return formatDate(iso);
  }

  protected processorChanged(value: string): void {
    this.navigate({ procesador: value.trim() || null, pagina: null });
  }

  private dateChanged(name: 'desde' | 'hasta', value: string): void {
    if (value === '' || dateFilterOf(value)) this.navigate({ [name]: value === '' ? null : value, pagina: null });
  }

  protected sortBy(sort: string): void {
    this.navigate({ orden: sort === DEFAULT_SETTLEMENT_SORT ? null : sort, pagina: null });
  }

  protected goToPage(page: number): void {
    this.navigate({ pagina: page === 1 ? null : page });
  }

  protected clearFilters(): void {
    this.account.setValue(null, { emitEvent: false });
    this.status.setValue(null, { emitEvent: false });
    this.from.setValue('', { emitEvent: false });
    this.to.setValue('', { emitEvent: false });
    this.navigate({ cuenta: null, procesador: null, estado: null, desde: null, hasta: null, pagina: null });
  }

  protected goReconciliation(): void {
    void this.origin.open('/tesoreria/conciliacion');
  }

  private navigate(params: Record<string, string | number | null>): void {
    void this.router.navigate([], { queryParams: params, queryParamsHandling: 'merge' });
  }

  private async loadAccounts(): Promise<void> {
    try {
      const accounts = await loadAllBankAccounts(this.api);
      this.accountOptions.set(accounts.map((account) => ({ value: account.id, label: account.name })));
    } catch {
      this.accountOptions.set([]);
    }
  }

  /** UC-TRE-016: the `CARD_RECEIVABLES` account's balance, read from the trial balance (UC-FIN-001) for who may read both. */
  private async loadPending(): Promise<void> {
    if (!this.session.can('report.read') || !this.session.can('account.read')) return;
    try {
      const roles = await firstValueFrom(this.coa.listSystemAccounts());
      const account = roles.items.find((role) => role.role === 'CARD_RECEIVABLES')?.account;
      this.pendingAccountId.set(account?.id ?? null);
      this.pending.set(account ? bankBalance(await loadBankBalances(this.fin), account.code) : null);
    } catch {
      this.pending.set(null);
    }
  }

  protected async reload(): Promise<void> {
    const generation = ++this.generation;
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      const url = {
        cuenta: this.cuenta(),
        procesador: this.procesador(),
        estado: this.estado(),
        desde: this.desde(),
        hasta: this.hasta(),
        orden: this.orden(),
        pagina: this.pagina()
      };
      const answer = await firstValueFrom(this.api.listCardSettlements({ query: settlementListQuery(url, SIZE) }));
      if (generation === this.generation) this.load.set({ state: 'ready', items: answer.items, hasNext: answer.page.hasNext });
    } catch (error) {
      if (generation === this.generation) this.load.set({ state: 'error', error: toApiError(error) });
    }
  }
}
