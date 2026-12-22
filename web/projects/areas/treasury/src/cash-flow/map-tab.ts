import { ChangeDetectionStrategy, Component, OnInit, computed, inject, input, output, signal } from '@angular/core';
import { MatDialog } from '@angular/material/dialog';
import { Router } from '@angular/router';
import type { CashFlowMapRow, CashFlowRubroResponse } from '@bba/api';
import { TreApi } from '@bba/api/tre';
import { ActionLock, type ApiError, SessionStore, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  ButtonToggleGroupComponent,
  ConfirmDialogService,
  EmptyStateComponent,
  ErrorStateComponent,
  InfoTipComponent,
  SearchComponent,
  SpinnerComponent,
  StatusTagComponent,
  ToastService,
  type ToggleOption,
  TreeCellDirective,
  type TreeRow,
  TreeTableComponent,
  dialogSize,
  formatCount
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { AssignDialog, type AssignDialogData } from './assign-dialog';
import {
  type MapFilter,
  allExpandable,
  buildMapTree,
  isUnclassified,
  mapFilterOf,
  unclassifiedCount,
  visibleMapRows
} from './cash-flow-map-rules';
import { runFromTrigger } from '../run-from-trigger';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; rows: CashFlowMapRow[] };

/**
 * The map of accounts to rubros (UC-TRE-027): the chart as a tree with each account's own rubro, the one it takes by inheritance in
 * grey, and "Sin clasificar" on the posting accounts with none (BR-FIN-014); the cash (group 111) takes none. Whoever holds
 * `cash_flow_map.update` assigns an account a rubro (UC-TRE-030) or clears its own (UC-TRE-031); every write reads the map again,
 * since a group's change reaches its sub-accounts. The search and the filter are in the URL (`?q=&filtro=sin-rubro`).
 */
@Component({
  selector: 'bba-map-tab',
  imports: [
    BannerComponent,
    ButtonComponent,
    ButtonToggleGroupComponent,
    EmptyStateComponent,
    ErrorStateComponent,
    InfoTipComponent,
    SearchComponent,
    SpinnerComponent,
    StatusTagComponent,
    TreeCellDirective,
    TreeTableComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'treasury.flow.map.loading' | translate" />
      }
      @case ('error') {
        <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
      }
      @default {
        @if (missing() > 0 && filter() !== 'sin-rubro') {
          <bba-banner tone="warning" data-testid="map-missing">
            {{ 'treasury.flow.map.missing' | translate: { count: formatCount(missing()) } }}
            <bba-button
              action
              variant="text"
              size="sm"
              [label]="'treasury.flow.map.showMissing' | translate"
              (clicked)="setFilter('sin-rubro')"
            />
          </bba-banner>
        }
        <div class="toolbar" role="search">
          <bba-search
            class="search"
            [label]="'treasury.flow.map.search' | translate"
            [value]="q() ?? ''"
            (valueChange)="setSearch($event)"
          />
          <bba-button-toggle-group
            class="filters"
            data-testid="map-filter"
            [label]="'treasury.flow.map.filter' | translate"
            [options]="filterOptions()"
            [selected]="filter() === 'all' ? [] : [filter()]"
            (selectedChange)="chooseFilter($event)"
          />
          <bba-button
            variant="text"
            size="sm"
            icon="expand_more"
            [label]="'treasury.flow.map.expandAll' | translate"
            (clicked)="expandAll()"
          />
          <bba-button
            variant="text"
            size="sm"
            icon="chevron_right"
            [label]="'treasury.flow.map.collapseAll' | translate"
            (clicked)="collapseAll()"
          />
          <bba-info-tip text="treasury.flow.map.tip.inherited" [topic]="'treasury.flow.map.inheritedTopic' | translate" />
        </div>
        @if (rows().length === 0) {
          <bba-empty-state variant="filtered" (clearFilters)="clear()" />
        } @else {
          <bba-tree-table
            data-testid="cash-flow-map"
            [label]="'treasury.flow.map.title' | translate"
            [rows]="rows()"
            (toggled)="toggle($event)"
          >
            <ng-template bbaTreeCell let-row>
              @let account = accountOf(row);
              <span class="line">
                <span class="code mono" data-testid="map-code">{{ account.code }}</span>
                <span class="name" [class.group]="account.role === 'GROUP'">{{ account.name }}</span>
                <span class="rubro" [attr.data-account]="account.code">
                  @if (account.cash) {
                    <bba-status-tag tone="info" data-testid="map-cash" [label]="'treasury.flow.map.cash' | translate" />
                  } @else if (account.effective; as effective) {
                    <span [class.inherited]="!account.own" data-testid="map-effective">
                      {{ effective.name }}
                      <span class="text-secondary activity">{{ 'treasury.flow.activity.' + effective.activity | translate }}</span>
                      @if (effective.inheritedFrom) {
                        <span class="text-secondary activity">{{
                          'treasury.flow.map.inheritedFrom' | translate: { from: inheritedLabel(effective.inheritedFrom) }
                        }}</span>
                      }
                    </span>
                  } @else if (isUnclassified(account)) {
                    <bba-status-tag tone="warning" data-testid="map-unclassified" [label]="'treasury.flow.map.unclassified' | translate" />
                  }
                </span>
                @if (canEdit() && !account.cash) {
                  <span class="actions">
                    <bba-button
                      variant="text"
                      size="sm"
                      icon="edit"
                      data-testid="map-assign"
                      [label]="(account.own ? 'treasury.flow.map.change' : 'treasury.flow.map.assign') | translate"
                      [disabled]="acting.running()"
                      (clicked)="assign(account)"
                    />
                    @if (account.own) {
                      <bba-button
                        variant="text"
                        size="sm"
                        icon="close"
                        data-testid="map-clear"
                        [label]="'treasury.flow.map.clear' | translate"
                        [disabled]="acting.running()"
                        (clicked)="clearOwn(account)"
                      />
                    }
                  </span>
                }
              </span>
            </ng-template>
          </bba-tree-table>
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
    .toolbar {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: var(--space-3);
    }
    .search {
      flex: 1 1 16rem;
      max-width: 26rem;
    }
    .line {
      display: flex;
      flex: 1 1 0;
      flex-wrap: wrap;
      align-items: center;
      column-gap: var(--space-3);
      row-gap: var(--space-1);
      min-width: 0;
      padding-block: var(--space-1);
    }
    .code {
      flex: 0 0 8.5rem;
      color: var(--text-secondary);
    }
    .name {
      flex: 1 1 14rem;
      min-width: 0;
      overflow-wrap: anywhere;
    }
    .name.group {
      font-weight: var(--font-weight-semibold);
    }
    .rubro {
      flex: 1 1 14rem;
      min-width: 0;
      overflow-wrap: anywhere;
    }
    .inherited {
      color: var(--text-secondary);
    }
    .activity {
      margin-inline-start: var(--space-2);
      font-size: var(--font-size-caption);
    }
    .actions {
      display: inline-flex;
      flex: 0 0 11rem;
      justify-content: flex-end;
      gap: var(--space-1);
      white-space: nowrap;
    }
    @include bp.down(sm) {
      .actions {
        flex-basis: auto;
      }
    }
    @include bp.down(xs) {
      .code {
        flex-basis: 100%;
      }
    }
  `
})
export class MapTab implements OnInit {
  readonly rubros = input.required<readonly CashFlowRubroResponse[]>();
  readonly q = input<string | undefined>();
  readonly filtro = input<string | undefined>();
  /** An account was assigned or cleared: the rubros' counts changed. */
  readonly changed = output<void>();

  private readonly api = inject(TreApi);
  private readonly dialog = inject(MatDialog);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly toast = inject(ToastService);
  private readonly router = inject(Router);
  private readonly translate = inject(TranslateService);
  private readonly session = inject(SessionStore);

  protected readonly canEdit = computed(() => this.session.can('cash_flow_map.update'));
  protected readonly acting = new ActionLock();
  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly expanded = signal<ReadonlySet<string>>(new Set());
  protected readonly filter = computed<MapFilter>(() => mapFilterOf(this.filtro()));
  private readonly all = computed(() => {
    const state = this.load();
    return state.state === 'ready' ? state.rows : [];
  });
  protected readonly tree = computed(() => buildMapTree(this.all()));
  protected readonly missing = computed(() => unclassifiedCount(this.all()));
  protected readonly rows = computed(() => visibleMapRows(this.tree(), this.expanded(), this.q() ?? '', this.filter()));
  protected readonly filterOptions = computed<ToggleOption[]>(() => [
    { value: 'own', label: this.translate.instant('treasury.flow.map.onlyOwn') as string },
    { value: 'sin-rubro', label: this.translate.instant('treasury.flow.map.onlyMissing') as string }
  ]);
  protected isUnclassified = isUnclassified;
  protected formatCount = formatCount;

  ngOnInit(): void {
    void this.reload();
  }

  /** "3 PATRIMONIO": the group an inherited rubro comes from, by its code and name. */
  protected inheritedLabel(code: string): string {
    const group = this.all().find((row) => row.code === code);
    return group ? `${group.code} ${group.name}` : code;
  }

  protected accountOf(row: TreeRow): CashFlowMapRow {
    return this.tree().byId.get(row.id)!;
  }

  protected async reload(): Promise<void> {
    const first = this.load().state !== 'ready';
    if (first) this.load.set({ state: 'loading' });
    try {
      const answer = await firstValueFrom(this.api.getCashFlowMap());
      this.load.set({ state: 'ready', rows: answer.items });
      // The first reading opens the chart down to the second level; later ones keep what the user opened.
      if (first) this.expanded.set(this.firstLevels(answer.items));
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  private firstLevels(rows: readonly CashFlowMapRow[]): ReadonlySet<string> {
    const tree = buildMapTree(rows);
    return new Set([...allExpandable(tree)].filter((id) => (tree.byId.get(id)?.level ?? 9) <= 1));
  }

  protected toggle(id: string): void {
    this.expanded.update((set) => {
      const next = new Set(set);
      if (!next.delete(id)) next.add(id);
      return next;
    });
  }

  protected expandAll(): void {
    this.expanded.set(allExpandable(this.tree()));
  }

  protected collapseAll(): void {
    this.expanded.set(new Set());
  }

  private navigate(params: Record<string, string | null>): void {
    void this.router.navigate([], { queryParams: params, queryParamsHandling: 'merge' });
  }

  protected setSearch(text: string): void {
    this.navigate({ q: text.trim() || null });
  }

  protected setFilter(filter: MapFilter): void {
    this.navigate({ filtro: filter === 'all' ? null : filter });
  }

  protected chooseFilter(selected: readonly string[]): void {
    this.setFilter(selected.length ? mapFilterOf(selected[selected.length - 1]) : 'all');
  }

  protected clear(): void {
    this.navigate({ q: null, filtro: null });
  }

  protected assign(account: CashFlowMapRow): Promise<void> {
    return runFromTrigger(this.acting, async () => {
      const data: AssignDialogData = { account, rubros: this.rubros() };
      const saved = await firstValueFrom(
        this.dialog.open<AssignDialog, AssignDialogData, boolean>(AssignDialog, { ...dialogSize('sm'), data }).afterClosed()
      );
      if (!saved) return;
      this.toast.success('treasury.flow.map.assigned');
      this.changed.emit();
      await this.reload();
    });
  }

  protected clearOwn(account: CashFlowMapRow): void {
    const own = account.own;
    if (!own) return;
    this.confirm
      .confirm({
        title: 'treasury.flow.map.clearTitle',
        message: 'treasury.flow.map.clearMessage',
        params: { code: account.code, name: account.name },
        confirmLabel: 'treasury.flow.map.clear',
        icon: 'close',
        action: () =>
          firstValueFrom(
            this.api.clearCashFlowMapAccount({ path: { accountId: account.accountId }, header: { 'If-Match': `"${own.version}"` } })
          ),
        refresh: () => this.reload()
      })
      .subscribe((done) => {
        if (!done) return;
        this.toast.success('treasury.flow.map.cleared');
        this.changed.emit();
      });
  }
}
