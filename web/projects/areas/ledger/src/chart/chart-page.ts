import { ChangeDetectionStrategy, Component, OnInit, computed, inject, input, signal } from '@angular/core';
import { MatDialog } from '@angular/material/dialog';
import { ActivatedRoute, Router } from '@angular/router';
import type { AccountFamilyResponse } from '@bba/api';
import { CoaApi } from '@bba/api/coa';
import { FinApi } from '@bba/api/fin';
import { type ApiError, SessionStore, toApiError } from '@bba/core';
import {
  ButtonComponent,
  EmptyStateComponent,
  ErrorStateComponent,
  type FilterRailItem,
  FilterRailComponent,
  formatCount,
  formatDate,
  formatMoney,
  InfoTipComponent,
  PageHeaderComponent,
  SearchComponent,
  SpinnerComponent,
  StatusTagComponent,
  ToastService,
  TreeCellDirective,
  TreeTableComponent,
  WorkspaceComponent,
  dialogSize,
  monthEnd,
  todayInGuatemala
} from '@bba/ui';
import { MatIcon } from '@angular/material/icon';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { AccountCardComponent } from './account-card';
import { SubAccountDialogComponent, type SubAccountDialogData } from './sub-account-dialog';
import {
  type Account,
  type AccountRow,
  type ChartTree,
  FAMILIES,
  type Family,
  allExpandable,
  ancestorsOf,
  buildTree,
  childLength,
  firstPosting,
  isAutomatic,
  naturalBalance,
  lineCountOf,
  netBalance,
  proposeCode,
  visibleRows
} from './chart-tree';

/** "Catálogo": the whole chart (UC-COA-002 A2). */
const CATALOGUE = 'ALL';
type Drawer = Family | typeof CATALOGUE;

const PAGE_SIZE = 200;

type Load<T> = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; value: T };

/**
 * The chart of accounts (UC-COA-001..005): seven drawers with their counts, the tree of the chosen drawer, and the card of the
 * selected account. The drawer and the account are in the URL (`?familia=ASSET&cuenta=<id>`), so a view can be shared and
 * reloaded; a link with only `cuenta` opens that account's drawer (UC-COA-003 TC-01). Browsing and searching send no request.
 * A user who may read the reports also sees each account's balance at the end of the current month, read once from the trial
 * balance at level 6 (UC-FIN-001) and added up the tree (UC-COA-002 step 6, UC-COA-003 step 4). "Nueva subcuenta" on the card of
 * an active grouping account opens the dialog that creates one (UC-COA-005).
 */
@Component({
  selector: 'bba-chart-page',
  imports: [
    PageHeaderComponent,
    WorkspaceComponent,
    FilterRailComponent,
    TreeTableComponent,
    TreeCellDirective,
    SearchComponent,
    InfoTipComponent,
    ButtonComponent,
    SpinnerComponent,
    ErrorStateComponent,
    EmptyStateComponent,
    StatusTagComponent,
    AccountCardComponent,
    MatIcon,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './chart-page.html',
  styleUrl: './chart-page.scss'
})
export class ChartPage implements OnInit {
  /** Query parameters, bound by the router. */
  readonly familia = input<string | undefined>();
  readonly cuenta = input<string | undefined>();

  private readonly api = inject(CoaApi);
  private readonly fin = inject(FinApi);
  protected readonly session = inject(SessionStore);
  private readonly router = inject(Router);
  private readonly route = inject(ActivatedRoute);
  private readonly translate = inject(TranslateService);
  private readonly dialog = inject(MatDialog);
  private readonly toast = inject(ToastService);

  protected readonly families = signal<Load<AccountFamilyResponse[]>>({ state: 'loading' });
  protected readonly accounts = signal<Load<ChartTree>>({ state: 'loading' });
  protected readonly drawer = signal<Drawer>('ASSET');
  protected readonly selectedId = signal<string | null>(null);
  protected readonly expanded = signal<ReadonlySet<string>>(new Set());
  protected readonly search = signal('');
  /** The linked account could not be read (UC-COA-003 E1): its not-found state shows in the card zone. */
  protected readonly cardError = signal<ApiError | null>(null);
  /** The month the balances close at (`YYYY-MM`), the current one in Guatemala. */
  protected readonly balanceMonth = todayInGuatemala().slice(0, 7);
  /** Debit less credit of every posting account with movement, by code; null without `report.read` or when it could not be read. */
  protected readonly net = signal<ReadonlyMap<string, number> | null>(null);
  protected readonly formatMoney = formatMoney;
  /** The date the balances close at, as shown in the column heading (LED-09). */
  protected readonly asOf = formatDate(monthEnd(this.balanceMonth));
  private generation = 0;

  protected readonly railItems = computed<FilterRailItem[]>(() => {
    const families = this.families();
    const counts = families.state === 'ready' ? families.value : [];
    const detail = (total: number, posting: number): string | null =>
      families.state === 'ready'
        ? (this.translate.instant('ledger.chart.counts', {
            total: formatCount(total),
            posting: formatCount(posting)
          }) as string)
        : null;
    const sum = (key: 'accountCount' | 'postingAccountCount') => counts.reduce((total, item) => total + item[key], 0);
    return [
      {
        id: CATALOGUE,
        label: this.translate.instant('ledger.family.ALL') as string,
        detail: detail(sum('accountCount'), sum('postingAccountCount'))
      },
      ...FAMILIES.map((family) => {
        const item = counts.find((count) => count.family === family);
        return {
          id: family,
          label: this.translate.instant(`ledger.family.${family}`) as string,
          detail: detail(item?.accountCount ?? 0, item?.postingAccountCount ?? 0)
        };
      })
    ];
  });

  protected readonly rows = computed<AccountRow[]>(() => {
    const accounts = this.accounts();
    return accounts.state === 'ready' ? visibleRows(accounts.value, this.expanded(), this.search()) : [];
  });

  protected readonly selected = computed<Account | null>(() => {
    const accounts = this.accounts();
    const id = this.selectedId();
    return accounts.state === 'ready' && id ? (accounts.value.byId.get(id) ?? null) : null;
  });

  protected readonly isEmpty = computed(() => {
    const accounts = this.accounts();
    return accounts.state === 'ready' && accounts.value.byId.size === 0;
  });

  protected readonly isAutomatic = isAutomatic;

  ngOnInit(): void {
    void this.loadFamilies();
    if (this.session.can('report.read')) void this.loadBalances();
    void this.open(this.validDrawer(this.familia()), this.cuenta() ?? null);
  }

  /** The row's balance on its family's side, or null when there is none to show (no access, or zero). */
  protected rowBalance(account: Account): number | null {
    const net = this.net();
    if (net === null) return null;
    const balance = naturalBalance(account, netBalance(account, net));
    return balance === 0 ? null : balance;
  }

  /** The card's balance, debit less credit, or null without access. */
  protected cardBalance(account: Account): number | null {
    const net = this.net();
    return net === null ? null : netBalance(account, net);
  }

  /** The card's number of lines: a grouping account's is the total of the drawer's accounts under it. */
  protected cardLineCount(account: Account): number {
    const accounts = this.accounts();
    return accounts.state === 'ready' ? lineCountOf(account, accounts.value) : account.lineCount;
  }

  /** The closing balances of this year up to this month; a failure only leaves the balances out. */
  private async loadBalances(): Promise<void> {
    const year = this.balanceMonth.slice(0, 4);
    try {
      const query = { from: `${year}-01-01`, to: monthEnd(this.balanceMonth), level: 6 };
      const report = await firstValueFrom(this.fin.getTrialBalance({ query }));
      this.net.set(new Map(report.rows.map((row) => [row.code, row.closingDebit - row.closingCredit])));
    } catch {
      this.net.set(null);
    }
  }

  protected chooseDrawer(id: string): void {
    const drawer = this.validDrawer(id) ?? 'ASSET';
    if (drawer === this.drawer() && this.accounts().state === 'ready') return;
    this.search.set('');
    void this.open(drawer, null);
  }

  protected select(id: string | null): void {
    this.selectedId.set(id);
    this.cardError.set(null);
    this.syncUrl();
  }

  protected toggle(id: string): void {
    const next = new Set(this.expanded());
    if (next.has(id)) next.delete(id);
    else next.add(id);
    this.expanded.set(next);
  }

  protected expandAll(): void {
    const accounts = this.accounts();
    if (accounts.state === 'ready') this.expanded.set(allExpandable(accounts.value));
  }

  protected collapseAll(): void {
    this.expanded.set(new Set());
  }

  protected retryFamilies(): void {
    void this.loadFamilies();
  }

  protected retryAccounts(): void {
    void this.open(this.drawer(), this.selectedId());
  }

  /** "Nueva subcuenta" in the header needs the drawer and `account.create`. */
  protected readonly canAddSub = computed(() => this.session.can('account.create') && this.accounts().state === 'ready');

  /**
   * "Nueva subcuenta" on the card of a grouping account (UC-COA-005): the dialog with this parent fixed and the code proposed from
   * this drawer's accounts; when it answers the created account, a notice, the counts and the drawer again, and the new account
   * selected.
   */
  protected openSubAccount(parent: Account): void {
    this.openSubAccountDialog(parent, null, null);
  }

  /**
   * "Nueva subcuenta" in the chart's header (UC-COA-005 A3): a picker of the active grouping accounts of the open drawer,
   * preselected to the selected grouping account, or to the parent of the selected posting account.
   */
  protected openSubAccountFromHeader(): void {
    const accounts = this.accounts();
    if (accounts.state !== 'ready') return;
    const parents = [...accounts.value.byId.values()].filter(
      (a) => a.role === 'GROUP' && a.status === 'ACTIVE' && childLength(a.code) !== null
    );
    const selected = this.selected();
    const from = selected?.role === 'POSTING' ? (parents.find((a) => a.id === selected.parentId) ?? null) : selected;
    const parent = parents.find((a) => a.id === from?.id) ?? parents[0];
    if (!parent) return;
    this.openSubAccountDialog(parent, parents, from && selected?.role === 'POSTING' ? selected.code : null);
  }

  private openSubAccountDialog(parent: Account, parents: readonly Account[] | null, sibling: string | null): void {
    const accounts = this.accounts();
    if (accounts.state !== 'ready' || childLength(parent.code) === null) return;
    // write-lock-ignore: open() swaps the tree and the card for a spinner in the same turn the dialog closes, so no old button stays
    this.dialog
      .open<SubAccountDialogComponent, SubAccountDialogData, Account>(SubAccountDialogComponent, {
        ...dialogSize('md'),
        data: { parent, parents, sibling, proposeFor: (under) => proposeCode(under, accounts.value) }
      })
      .afterClosed()
      .subscribe((created) => {
        if (!created) return;
        this.toast.success('ledger.subAccount.created', { code: created.code });
        void this.loadFamilies();
        void this.open(this.drawer(), created.id);
      });
  }

  /** A saved or reloaded account replaces its row, so the "Auto" tag follows (UC-COA-004 step 7). */
  protected replace(account: Account): void {
    const accounts = this.accounts();
    if (accounts.state !== 'ready') return;
    const list = [...accounts.value.byId.values()].map((item) => (item.id === account.id ? account : item));
    this.accounts.set({ state: 'ready', value: buildTree(list) });
  }

  private async loadFamilies(): Promise<void> {
    this.families.set({ state: 'loading' });
    try {
      const answer = await firstValueFrom(this.api.listAccountFamilies());
      this.families.set({ state: 'ready', value: answer.items });
    } catch (error) {
      this.families.set({ state: 'error', error: toApiError(error) });
    }
  }

  /** Opens a drawer, selecting `accountId` or else the first posting account, with its path expanded (UC-COA-002 step 5). */
  private async open(drawer: Drawer | null, accountId: string | null): Promise<void> {
    const generation = ++this.generation;
    this.accounts.set({ state: 'loading' });
    this.cardError.set(null);
    try {
      let target = drawer;
      if (!target && accountId) {
        try {
          const linked = await firstValueFrom(this.api.getAccount({ path: { id: accountId } }));
          target = linked.family;
        } catch (error) {
          this.cardError.set(toApiError(error));
          accountId = null;
        }
      }
      target ??= 'ASSET';
      this.drawer.set(target);
      const tree = buildTree(await this.fetchAll(target));
      if (generation !== this.generation) return;
      const selected = (accountId && tree.byId.get(accountId)) || firstPosting(tree);
      if (accountId && !tree.byId.has(accountId) && !this.cardError()) {
        this.cardError.set({ status: 404, code: 'RESOURCE_NOT_FOUND', params: {}, fieldErrors: [], traceId: null });
      }
      this.expanded.set(new Set(selected ? ancestorsOf(tree, selected.id) : []));
      this.selectedId.set(this.cardError() ? null : (selected?.id ?? null));
      this.accounts.set({ state: 'ready', value: tree });
      this.syncUrl();
    } catch (error) {
      if (generation === this.generation) this.accounts.set({ state: 'error', error: toApiError(error) });
    }
  }

  /** Every page of the drawer: a page holds at most 200 accounts, the whole V41 chart is 364 (UC-COA-002 A2). */
  private async fetchAll(drawer: Drawer): Promise<Account[]> {
    const all: Account[] = [];
    for (let page = 1; ; page++) {
      const answer = await firstValueFrom(
        this.api.listAccounts({ query: { family: drawer === CATALOGUE ? undefined : [drawer], size: PAGE_SIZE, page } })
      );
      all.push(...answer.items);
      if (!answer.page.hasNext) return all;
    }
  }

  private validDrawer(value: string | undefined): Drawer | null {
    if (value === CATALOGUE) return CATALOGUE;
    return FAMILIES.find((family) => family === value) ?? null;
  }

  private syncUrl(): void {
    void this.router.navigate([], {
      relativeTo: this.route,
      queryParams: { familia: this.drawer(), cuenta: this.selectedId() ?? undefined },
      replaceUrl: true
    });
  }

  /** "Cuentas del sistema" (UC-COA-006): the roles a module posts by and their accounts. */
  protected openSystemAccounts(): void {
    void this.router.navigate(['/contabilidad/cuentas-del-sistema']);
  }
}
