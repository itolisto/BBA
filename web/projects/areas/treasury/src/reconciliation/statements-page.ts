import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import type { BankStatementResponse } from '@bba/api';
import { TreApi } from '@bba/api/tre';
import { type ApiError, OriginNav, SessionStore, toApiError } from '@bba/core';
import {
  ButtonComponent,
  EmptyStateComponent,
  ErrorStateComponent,
  FiltersBarComponent,
  PageHeaderComponent,
  type SelectOption,
  SelectComponent,
  SortHeaderComponent,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  formatCount,
  formatMoney,
  todayInGuatemala
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import {
  DEFAULT_STATEMENT_SORT,
  STATEMENT_STATUSES,
  STATEMENT_TONE,
  type StatementStatus,
  idFilterOf,
  pageOf,
  statementListQuery,
  statementSortOf,
  statementStatusFilterOf,
  yearFilterOf
} from '../reconciliation-rules';
import { areaLabel, loadAllBankAccounts, periodText } from './shared';

type Load =
  | { state: 'loading' }
  | { state: 'error'; error: ApiError }
  | { state: 'ready'; items: BankStatementResponse[]; hasNext: boolean; total: number | null };

const SIZE = 50;

/**
 * "Conciliación bancaria" (UC-TRE-010): the months' statements of the company's bank accounts, the latest month first, with the bank
 * account, the year and the state in the URL (`?cuenta=&anio=&estado=&orden=&pagina=`); without a state, the open and the reconciled
 * ones (a discarded statement only when asked for). Each row: the account, the month, its state, its lines and those pending, the
 * bank's balance (the closing one once closed, else the last line's running balance) and the book balance; the month opens the
 * statement (UC-TRE-019). "Importar estado de cuenta" (UC-TRE-009) for who holds `bank.reconcile`.
 */
@Component({
  selector: 'bba-statements-page',
  imports: [
    RouterLink,
    PageHeaderComponent,
    ButtonComponent,
    FiltersBarComponent,
    SelectComponent,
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
    <bba-page-header [title]="'treasury.statements.title' | translate" [subtitle]="'treasury.statements.subtitle' | translate">
      <div actions>
        @if (canReconcile) {
          <bba-button
            variant="filled"
            icon="upload"
            data-testid="import-statement"
            [label]="'treasury.statements.import' | translate"
            (clicked)="importStatement()"
          />
        }
      </div>
    </bba-page-header>

    <bba-filters-bar [active]="filtered()" (clear)="clearFilters()">
      <bba-select
        class="account"
        data-testid="account-filter"
        [label]="'treasury.statements.bankAccount' | translate"
        [control]="account"
        [options]="accountOptions()"
        [emptyLabel]="'treasury.statements.allAccounts' | translate"
      />
      <bba-select
        class="narrow"
        data-testid="year-filter"
        [label]="'treasury.statements.year' | translate"
        [control]="year"
        [options]="yearOptions"
        [emptyLabel]="'treasury.statements.allYears' | translate"
      />
      <bba-select
        class="narrow"
        data-testid="status-filter"
        [label]="'treasury.statements.status' | translate"
        [control]="status"
        [options]="statusOptions"
        [emptyLabel]="'treasury.statements.liveStatuses' | translate"
      />
    </bba-filters-bar>

    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'treasury.statements.loading' | translate" />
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
              icon="rule"
              [title]="'treasury.statements.emptyTitle' | translate"
              [body]="(canReconcile ? 'treasury.statements.emptyBody' : 'treasury.statements.emptyBodyReader') | translate"
            />
          }
        } @else {
          <bba-table
            data-testid="statements"
            [stickyFirstColumn]="true"
            [label]="'treasury.statements.title' | translate"
            [sort]="sort()"
            [paged]="true"
            [page]="page()"
            [hasNext]="$any(load()).hasNext"
            (sortChange)="sortBy($event)"
            (pageChange)="goToPage($event)"
          >
            <thead>
              <tr>
                <th bba-sort-header="period" [label]="'treasury.statement.month' | translate"></th>
                <th class="hide-xs" bba-sort-header="bankAccount" [label]="'treasury.statement.bankAccount' | translate"></th>
                <th scope="col">{{ 'treasury.statement.status' | translate }}</th>
                <th scope="col" class="num hide-xs">{{ 'treasury.statement.lines' | translate }}</th>
                <th scope="col" class="num">{{ 'treasury.statement.pending' | translate }}</th>
                <th scope="col" class="num hide-xs">{{ 'treasury.statement.bankBalance' | translate }}</th>
                <th scope="col" class="num hide-xs">{{ 'treasury.statement.bookBalance' | translate }}</th>
              </tr>
            </thead>
            <tbody>
              @for (statement of $any(load()).items; track statement.id) {
                <tr [attr.data-id]="statement.id" [attr.data-account]="statement.bankAccount.name">
                  <th scope="row" class="cell-nowrap">
                    <a
                      class="link"
                      data-testid="statement-link"
                      [routerLink]="['/tesoreria/conciliacion', statement.id]"
                      [state]="origin.from()"
                      >{{ period(statement) }}</a
                    >
                    <!-- On a phone the account goes under the month, so the state and the pending count stay in view. -->
                    <span class="caption text-secondary show-xs">{{ statement.bankAccount.name }}</span>
                  </th>
                  <td class="hide-xs">
                    {{ statement.bankAccount.name }}<span class="caption text-secondary">{{ statement.bankAccount.bankName }}</span>
                  </td>
                  <td>
                    <bba-status-tag
                      data-testid="statement-status"
                      [tone]="tone(statement.status)"
                      [label]="statusLabel(statement.status)"
                    />
                  </td>
                  <td class="num hide-xs" data-testid="statement-lines">{{ count(statement.lineCount) }}</td>
                  <td class="num" data-testid="statement-pending">{{ count(statement.unmatchedCount) }}</td>
                  <td class="num cell-nowrap hide-xs">{{ bankBalance(statement) }}</td>
                  <td class="num cell-nowrap hide-xs">{{ money(statement.bookBalance) }}</td>
                </tr>
              }
            </tbody>
          </bba-table>
          @if ($any(load()).total !== null) {
            <p class="text-secondary text-caption total" data-testid="statements-total">
              {{
                ($any(load()).total === 1 ? 'treasury.statements.totalOne' : 'treasury.statements.total')
                  | translate: { count: count($any(load()).total) }
              }}
            </p>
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
    .account {
      flex: 1 1 16rem;
    }
    .narrow {
      flex: 0 0 12rem;
      @include bp.down(xs) {
        flex: 1 1 100%;
      }
    }
    .caption {
      display: block;
      font-size: var(--font-size-caption);
    }
    .total {
      margin: 0;
    }
    .show-xs {
      display: none;
      @include bp.down(xs) {
        display: block;
      }
    }
  `
})
export class StatementsPage implements OnInit {
  readonly cuenta = input<string | undefined>();
  readonly anio = input<string | undefined>();
  readonly estado = input<string | undefined>();
  readonly orden = input<string | undefined>();
  readonly pagina = input<string | undefined>();

  private readonly api = inject(TreApi);
  private readonly translate = inject(TranslateService);
  private readonly router = inject(Router);
  private readonly destroy = inject(DestroyRef);
  private readonly session = inject(SessionStore);
  protected readonly origin = inject(OriginNav);

  private readonly today = todayInGuatemala();
  protected readonly canReconcile = this.session.can('bank.reconcile');
  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly accountOptions = signal<SelectOption[]>([]);
  protected readonly account = new FormControl<string | null>(null);
  protected readonly year = new FormControl<string | null>(null);
  protected readonly status = new FormControl<string | null>(null);
  protected readonly yearOptions: SelectOption[] = Array.from({ length: Number(this.today.slice(0, 4)) - 2025 }, (_, i) => {
    const value = String(Number(this.today.slice(0, 4)) - i);
    return { value, label: value };
  });
  protected readonly statusOptions: SelectOption[] = STATEMENT_STATUSES.map((value) => ({ value, label: this.statusLabel(value) }));
  private generation = 0;

  protected readonly accountFilter = computed(() => idFilterOf(this.cuenta()));
  protected readonly yearFilter = computed(() => yearFilterOf(this.anio(), this.today));
  protected readonly statusFilter = computed(() => statementStatusFilterOf(this.estado()));
  protected readonly sort = computed(() => statementSortOf(this.orden()));
  protected readonly page = computed(() => pageOf(this.pagina()));
  protected readonly filtered = computed(() => !!(this.accountFilter() || this.yearFilter() || this.statusFilter()));

  constructor() {
    effect(() => {
      this.accountFilter();
      this.yearFilter();
      this.statusFilter();
      this.sort();
      this.page();
      untracked(() => void this.reload());
    });
  }

  ngOnInit(): void {
    this.account.setValue(this.accountFilter(), { emitEvent: false });
    this.year.setValue(this.yearFilter() ? String(this.yearFilter()) : null, { emitEvent: false });
    this.status.setValue(this.statusFilter(), { emitEvent: false });
    this.account.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => this.navigate({ cuenta: value, pagina: null }));
    this.year.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => this.navigate({ anio: value, pagina: null }));
    this.status.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => this.navigate({ estado: value, pagina: null }));
    void this.loadAccounts();
  }

  protected period(statement: BankStatementResponse): string {
    return periodText(this.translate, statement);
  }

  protected tone(status: StatementStatus) {
    return STATEMENT_TONE[status] ?? 'neutral';
  }

  protected statusLabel(status: string): string {
    return areaLabel(this.translate, `statementStatus.${status}`, status);
  }

  /** The bank's balance (UC-TRE-010): the closing one once closed, else the last line's running balance, "—" when unknown. */
  protected bankBalance(statement: BankStatementResponse): string {
    const value = statement.status === 'CERRADO' ? statement.closingBalance : statement.lastBalance;
    return value === null || value === undefined ? '—' : formatMoney(value);
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  protected count(value: number): string {
    return formatCount(value);
  }

  protected importStatement(): void {
    const account = this.accountFilter();
    void this.router.navigate(['/tesoreria/conciliacion/importar'], {
      queryParams: account ? { cuenta: account } : {},
      state: this.origin.from()
    });
  }

  protected sortBy(sort: string): void {
    this.navigate({ orden: sort === DEFAULT_STATEMENT_SORT ? null : sort, pagina: null });
  }

  protected goToPage(page: number): void {
    this.navigate({ pagina: page === 1 ? null : page });
  }

  protected clearFilters(): void {
    this.account.setValue(null, { emitEvent: false });
    this.year.setValue(null, { emitEvent: false });
    this.status.setValue(null, { emitEvent: false });
    this.navigate({ cuenta: null, anio: null, estado: null, pagina: null });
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

  protected async reload(): Promise<void> {
    const generation = ++this.generation;
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      const url = { cuenta: this.cuenta(), anio: this.anio(), estado: this.estado(), orden: this.orden(), pagina: this.pagina() };
      const answer = await firstValueFrom(this.api.listBankStatements({ query: statementListQuery(url, this.today, SIZE) }));
      if (generation === this.generation) {
        this.load.set({ state: 'ready', items: answer.items, hasNext: answer.page.hasNext, total: answer.page.total ?? null });
      }
    } catch (error) {
      if (generation === this.generation) this.load.set({ state: 'error', error: toApiError(error) });
    }
  }
}
