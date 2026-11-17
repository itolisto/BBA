import { ChangeDetectionStrategy, Component, OnInit, computed, inject, input, signal } from '@angular/core';
import { ActivatedRoute, Router } from '@angular/router';
import { type AccountFamilyResponse, CoaApi } from '@bba/api';
import { type ApiError, toApiError } from '@bba/core';
import {
  ButtonComponent,
  EmptyStateComponent,
  ErrorStateComponent,
  type FilterRailItem,
  FilterRailComponent,
  formatCount,
  PageHeaderComponent,
  SearchComponent,
  SpinnerComponent,
  StatusTagComponent,
  TreeCellDirective,
  TreeTableComponent,
  WorkspaceComponent
} from '@bba/ui';
import { MatIcon } from '@angular/material/icon';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { AccountCardComponent } from './account-card';
import {
  type Account,
  type AccountRow,
  type ChartTree,
  FAMILIES,
  type Family,
  allExpandable,
  ancestorsOf,
  buildTree,
  firstPosting,
  isAutomatic,
  visibleRows
} from './chart-tree';

/** "Catálogo": the whole chart (UC-COA-002 A2). */
const CATALOGUE = 'ALL';
type Drawer = Family | typeof CATALOGUE;

const PAGE_SIZE = 200;

type Load<T> = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; value: T };

/**
 * The chart of accounts (UC-COA-001..004): seven drawers with their counts, the tree of the chosen drawer, and the card of the
 * selected account. The drawer and the account are in the URL (`?familia=ASSET&cuenta=<id>`), so a view can be shared and
 * reloaded; a link with only `cuenta` opens that account's drawer (UC-COA-003 TC-01). Browsing and searching send no request.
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
  private readonly router = inject(Router);
  private readonly route = inject(ActivatedRoute);
  private readonly translate = inject(TranslateService);

  protected readonly families = signal<Load<AccountFamilyResponse[]>>({ state: 'loading' });
  protected readonly accounts = signal<Load<ChartTree>>({ state: 'loading' });
  protected readonly drawer = signal<Drawer>('ASSET');
  protected readonly selectedId = signal<string | null>(null);
  protected readonly expanded = signal<ReadonlySet<string>>(new Set());
  protected readonly search = signal('');
  /** The linked account could not be read (UC-COA-003 E1): its not-found state shows in the card zone. */
  protected readonly cardError = signal<ApiError | null>(null);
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
    void this.open(this.validDrawer(this.familia()), this.cuenta() ?? null);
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
}
