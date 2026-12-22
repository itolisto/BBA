import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { MatDialog } from '@angular/material/dialog';
import { Router, RouterLink } from '@angular/router';
import type { BankAccountResponse } from '@bba/api';
import { FinApi } from '@bba/api/fin';
import { TreApi } from '@bba/api/tre';
import { ActionLock, type ApiError, OriginNav, SessionStore, toApiError } from '@bba/core';
import {
  ButtonComponent,
  EmptyStateComponent,
  ErrorStateComponent,
  FiltersBarComponent,
  InfoTipComponent,
  PageHeaderComponent,
  SearchComponent,
  type SelectOption,
  SelectComponent,
  SortHeaderComponent,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  ToastService,
  dialogSize,
  formatCount,
  formatMoney
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { loadBankBalances } from '../bank-balances';
import { bankBalance } from '../movement-rules';
import { DEFAULT_SORT, STATE_FILTERS, listQuery, pageOf, sortOf, stateFilterOf } from '../bank-rules';
import { BankAccountDialog, type BankAccountDialogData } from './bank-account-dialog';
import { runFromTrigger } from '../run-from-trigger';

type Load =
  | { state: 'loading' }
  | { state: 'error'; error: ApiError }
  | { state: 'ready'; items: BankAccountResponse[]; hasNext: boolean; total: number };

const SIZE = 50;

/**
 * "Cuentas bancarias" (UC-TRE-001): search by name, bank or number, a state filter, name order by default, sortable by bank. All
 * in the URL (`?q=&estado=activas&orden=bankName&pagina=2`). An inactive account is listed with its state (BR-TRE-003). "Nueva
 * cuenta bancaria" for who may create one (UC-TRE-003); a row opens the account's page (UC-TRE-002). Who holds `report.read` also
 * sees each account's balance, its ledger account's in the trial balance at level 6 for this year (UC-FIN-001), read once.
 */
@Component({
  selector: 'bba-bank-accounts-page',
  imports: [
    RouterLink,
    PageHeaderComponent,
    ButtonComponent,
    FiltersBarComponent,
    InfoTipComponent,
    SearchComponent,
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
    <bba-page-header [title]="'treasury.list.title' | translate" [subtitle]="'treasury.list.subtitle' | translate">
      <div actions>
        @if (session.can('bank_account.create')) {
          <bba-button
            variant="filled"
            icon="add"
            data-testid="new-bank-account"
            [label]="'treasury.list.new' | translate"
            [disabled]="acting.running()"
            (clicked)="create()"
          />
        }
      </div>
    </bba-page-header>

    <bba-filters-bar [active]="filtered()" (clear)="clearFilters()">
      <bba-search class="search" [label]="'treasury.list.search' | translate" [value]="q() ?? ''" (valueChange)="search($event)" />
      <bba-select
        class="state"
        [label]="'treasury.list.state' | translate"
        [control]="state"
        [options]="stateOptions"
        [emptyLabel]="'treasury.list.allStates' | translate"
      />
    </bba-filters-bar>

    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'treasury.list.loading' | translate" />
      }
      @case ('error') {
        <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
      }
      @default {
        @if ($any(load()).items.length === 0) {
          @if (filtered()) {
            <bba-empty-state variant="filtered" (clearFilters)="clearFilters()" />
          } @else {
            <bba-empty-state
              icon="account_balance"
              [title]="'treasury.list.emptyTitle' | translate"
              [body]="(session.can('bank_account.create') ? 'treasury.list.emptyBody' : 'treasury.list.emptyBodyReader') | translate"
            />
          }
        } @else {
          <p class="text-secondary count" data-testid="bank-account-count">
            {{
              ($any(load()).total === 1 ? 'treasury.list.countOne' : filtered() ? 'treasury.list.countFiltered' : 'treasury.list.count')
                | translate: { count: formatCount($any(load()).total) }
            }}
          </p>
          <bba-table
            data-testid="bank-accounts"
            [stickyFirstColumn]="true"
            [label]="'treasury.list.title' | translate"
            [sort]="sort()"
            [paged]="true"
            [page]="page()"
            [hasNext]="$any(load()).hasNext"
            (sortChange)="sortBy($event)"
            (pageChange)="goToPage($event)"
          >
            <thead>
              <tr>
                <th bba-sort-header="name" [label]="'treasury.fields.name' | translate"></th>
                <th bba-sort-header="bankName" [label]="'treasury.fields.bankName' | translate"></th>
                <th scope="col" class="type">{{ 'treasury.fields.accountType' | translate }}</th>
                <th scope="col" class="number">{{ 'treasury.fields.accountNumber' | translate }}</th>
                <th scope="col" class="ledger">{{ 'treasury.fields.ledgerAccount' | translate }}</th>
                @if (canReport) {
                  <th scope="col" class="num">
                    {{ 'treasury.fields.balance' | translate }}
                    <bba-info-tip text="treasury.fields.balanceTip" [topic]="'treasury.fields.balance' | translate" />
                  </th>
                }
                <th scope="col">{{ 'treasury.fields.state' | translate }}</th>
              </tr>
            </thead>
            <tbody>
              @for (account of $any(load()).items; track account.id) {
                <tr [attr.data-id]="account.id">
                  <th scope="row">
                    <a
                      class="link"
                      data-testid="bank-account-link"
                      [routerLink]="['/tesoreria/cuentas-bancarias', account.id]"
                      [state]="origin.from()"
                      >{{ account.name }}</a
                    >
                  </th>
                  <td>{{ account.bankName }}</td>
                  <td class="type">{{ typeLabel(account.accountType) }}</td>
                  <td class="number mono">{{ account.accountNumber }}</td>
                  <td class="ledger">
                    <span class="mono">{{ account.ledgerAccount.code }}</span>
                    <span class="text-secondary ledger-name">{{ account.ledgerAccount.name }}</span>
                  </td>
                  @if (canReport) {
                    <td class="num cell-nowrap" data-testid="bank-account-balance">{{ balanceOf(account) }}</td>
                  }
                  <td>
                    <bba-status-tag
                      data-testid="bank-account-state"
                      [tone]="account.active ? 'success' : 'neutral'"
                      [label]="(account.active ? 'treasury.state.active' : 'treasury.state.inactive') | translate"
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
    .state {
      flex: 0 0 14rem;
      @include bp.down(xs) {
        flex: 1 1 100%;
      }
    }
    .ledger-name {
      display: block;
      font-size: var(--font-size-caption);
    }
    .type {
      @include bp.down(sm) {
        display: none;
      }
    }
    .number,
    .ledger {
      @include bp.down(xs) {
        display: none;
      }
    }
    .count {
      margin: 0;
    }
  `
})
export class BankAccountsPage implements OnInit {
  protected readonly acting = new ActionLock();
  readonly q = input<string | undefined>();
  readonly estado = input<string | undefined>();
  readonly orden = input<string | undefined>();
  readonly pagina = input<string | undefined>();

  private readonly api = inject(TreApi);
  private readonly fin = inject(FinApi);
  private readonly dialog = inject(MatDialog);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  private readonly router = inject(Router);
  protected readonly origin = inject(OriginNav);
  private readonly destroy = inject(DestroyRef);
  protected readonly session = inject(SessionStore);

  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly canReport = this.session.can('report.read');
  /** The balances by ledger account code; undefined while loading, null when the read failed (UC-TRE-001). */
  private readonly balances = signal<ReadonlyMap<string, number> | null | undefined>(undefined);
  protected readonly state = new FormControl<string | null>(null);
  protected readonly stateOptions: SelectOption[] = STATE_FILTERS.map((value) => ({
    value,
    label: this.translate.instant(`treasury.list.stateFilter.${value}`) as string
  }));
  protected readonly formatCount = formatCount;
  private generation = 0;

  protected readonly sort = computed(() => sortOf(this.orden()));
  protected readonly page = computed(() => pageOf(this.pagina()));
  protected readonly stateFilter = computed(() => stateFilterOf(this.estado()));
  protected readonly filtered = computed(() => !!(this.q() || this.stateFilter()));

  constructor() {
    effect(() => {
      this.q();
      this.stateFilter();
      this.sort();
      this.page();
      untracked(() => void this.reload());
    });
  }

  ngOnInit(): void {
    this.state.setValue(this.stateFilter(), { emitEvent: false });
    this.state.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => this.navigate({ estado: value, pagina: null }));
    if (this.canReport) void this.loadBalances();
  }

  /** The account's balance as text: "…" while it loads, "—" when the read failed. */
  protected balanceOf(account: BankAccountResponse): string {
    const balances = this.balances();
    if (balances === undefined) return '…';
    return balances === null ? '—' : formatMoney(bankBalance(balances, account.ledgerAccount.code));
  }

  private async loadBalances(): Promise<void> {
    try {
      this.balances.set(await loadBankBalances(this.fin));
    } catch {
      this.balances.set(null);
    }
  }

  protected typeLabel(type: string): string {
    const key = `treasury.accountType.${type}`;
    const label = this.translate.instant(key) as string;
    return label === key ? type : label;
  }

  protected search(text: string): void {
    this.navigate({ q: text === '' ? null : text, pagina: null });
  }

  protected sortBy(sort: string): void {
    this.navigate({ orden: sort === DEFAULT_SORT ? null : sort, pagina: null });
  }

  protected goToPage(page: number): void {
    this.navigate({ pagina: page === 1 ? null : page });
  }

  protected clearFilters(): void {
    this.state.setValue(null, { emitEvent: false });
    this.navigate({ q: null, estado: null, pagina: null });
  }

  /** UC-TRE-003: the new account opens on its page. */
  protected create(): Promise<void> {
    return runFromTrigger(this.acting, async () => {
      const saved = await firstValueFrom(
        this.dialog
          .open<BankAccountDialog, BankAccountDialogData, BankAccountResponse>(BankAccountDialog, {
            ...dialogSize('md'),
            data: { account: null },
            autoFocus: 'first-tabbable'
          })
          .afterClosed()
      );
      if (!saved) return;
      this.toast.success('treasury.dialog.created');
      await this.origin.open(`/tesoreria/cuentas-bancarias/${saved.id}`);
    });
  }

  private navigate(params: Record<string, string | number | null>): void {
    void this.router.navigate([], { queryParams: params, queryParamsHandling: 'merge' });
  }

  protected async reload(): Promise<void> {
    const generation = ++this.generation;
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      const answer = await firstValueFrom(
        this.api.listBankAccounts({
          query: listQuery({ q: this.q(), estado: this.estado(), orden: this.orden(), pagina: this.pagina() }, SIZE)
        })
      );
      if (generation === this.generation)
        this.load.set({
          state: 'ready',
          items: answer.items,
          hasNext: answer.page.hasNext,
          total: answer.page.total ?? answer.items.length
        });
    } catch (error) {
      if (generation === this.generation) this.load.set({ state: 'error', error: toApiError(error) });
    }
  }
}
