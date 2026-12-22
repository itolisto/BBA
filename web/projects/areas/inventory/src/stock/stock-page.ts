import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import type { BranchRef, StockResponse } from '@bba/api';
import { InvApi } from '@bba/api/inv';
import { type ApiError, OriginNav, SessionStore, errorKey, toApiError } from '@bba/core';
import {
  EmptyStateComponent,
  ErrorStateComponent,
  FiltersBarComponent,
  SearchComponent,
  type SelectOption,
  SelectComponent,
  SpinnerComponent,
  StatusTagComponent,
  SwitchComponent,
  TableComponent,
  ToastService,
  formatCount,
  formatMoney,
  formatQuantity
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { type MatrixRow, stockMatrix } from '../inventory-rules';
import { allPages } from '../shared/all-pages';
import { DocumentHeaderComponent } from '../shared/document-header';

type Load =
  | { state: 'loading' }
  | { state: 'error'; error: ApiError }
  | {
      state: 'ready';
      branches: BranchRef[];
      rows: MatrixRow[];
      totalValue: number | null;
      hasNext: boolean;
      total: number;
      /** Every page is on screen (loaded for print): no pager. */
      whole: boolean;
    };

const SIZE = 50;

/**
 * "Existencias" (UC-INV-006): one row per product (kind PRODUCTO), one column per branch of the answer, the total and, with
 * `stock_cost.read`, the value and the footer "Valor total del inventario". The low flag is per branch, on the cell, never on the
 * total (BR-INV-004, c-09 a). Search, one branch, only low, paging; all in the URL (`?q=&sucursal=<id>&bajo=1&pagina=2`). The
 * branches of the filter come from the answer itself (a buyer holds no `dimension.read`). "Imprimir" loads every page first.
 */
@Component({
  selector: 'bba-stock-page',
  imports: [
    RouterLink,
    DocumentHeaderComponent,
    FiltersBarComponent,
    SearchComponent,
    SelectComponent,
    SwitchComponent,
    TableComponent,
    StatusTagComponent,
    SpinnerComponent,
    ErrorStateComponent,
    EmptyStateComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-inventory-document-header
      [title]="'inventory.stock.title' | translate"
      [subtitle]="'inventory.stock.subtitle' | translate"
      [cut]="cut()"
      [printable]="load().state === 'ready'"
      [prepare]="prepare"
    />

    <bba-filters-bar class="no-print" [active]="filtered()" (clear)="clearFilters()">
      <bba-search class="search" [label]="'inventory.stock.search' | translate" [value]="q() ?? ''" (valueChange)="search($event)" />
      <bba-select
        class="select"
        data-testid="branch-filter"
        [label]="'inventory.common.branch' | translate"
        [control]="branch"
        [options]="branchOptions()"
        [emptyLabel]="'inventory.common.allBranches' | translate"
      />
      <bba-switch class="low" data-testid="low-filter" [label]="'inventory.stock.onlyLow' | translate" [control]="low" />
      <bba-switch class="low" data-testid="with-stock-filter" [label]="'inventory.stock.withStock' | translate" [control]="withStock" />
    </bba-filters-bar>

    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'inventory.stock.loading' | translate" />
      }
      @case ('error') {
        <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
      }
      @default {
        @if (ready(); as data) {
          @if (data.rows.length === 0) {
            @if (filtered()) {
              <bba-empty-state variant="filtered" (clearFilters)="clearFilters()" />
            } @else {
              <bba-empty-state
                icon="warehouse"
                [title]="'inventory.stock.emptyTitle' | translate"
                [body]="'inventory.stock.emptyBody' | translate"
              />
            }
          } @else {
            <p class="text-secondary count no-print" data-testid="stock-count">
              {{
                (data.total === 1 ? 'inventory.stock.countOne' : 'inventory.stock.count') | translate: { count: formatCount(data.total) }
              }}
            </p>
            @if (costs && data.totalValue !== null) {
              <dl class="summary no-print" data-testid="value-summary">
                <dt>{{ 'inventory.stock.totalValue' | translate }}</dt>
                <dd>{{ money(data.totalValue) }}</dd>
              </dl>
            }
            <bba-table
              data-testid="stock"
              [stickyFirstColumn]="true"
              [label]="'inventory.stock.title' | translate"
              [paged]="!data.whole"
              [page]="page()"
              [hasNext]="data.hasNext"
              (pageChange)="goToPage($event)"
            >
              <thead>
                <tr>
                  <th scope="col">{{ 'inventory.common.code' | translate }}</th>
                  <th scope="col">{{ 'inventory.common.product' | translate }}</th>
                  <th scope="col" class="num">{{ 'inventory.common.total' | translate }}</th>
                  @for (branch of data.branches; track branch.id) {
                    <th scope="col" class="num branch-head" [attr.data-branch]="branch.code">
                      <span class="mono">{{ branch.code }}</span>
                      <span class="branch-name">{{ branch.name }}</span>
                    </th>
                  }
                  @if (costs) {
                    <th scope="col" class="num">{{ 'inventory.common.value' | translate }}</th>
                  }
                </tr>
              </thead>
              <tbody>
                @for (row of data.rows; track row.id) {
                  <tr [attr.data-code]="row.code">
                    <td class="mono cell-nowrap">{{ row.code }}</td>
                    <th scope="row" class="product">
                      @if (canProducts) {
                        <a class="name link" [routerLink]="['/inventario/articulos', row.id]" [state]="origin.from()">{{ row.name }}</a>
                      } @else {
                        <span class="name">{{ row.name }}</span>
                      }
                    </th>
                    <td class="num cell-nowrap strong" data-testid="row-total">{{ quantity(row.quantity) }}</td>
                    @for (cell of row.cells; track cell.branchId; let i = $index) {
                      <td class="num" [attr.data-branch]="data.branches[i].code" [class.zero]="cell.quantity === 0">
                        <span class="cell">
                          <span class="cell-nowrap">{{ quantity(cell.quantity) }}</span>
                          @if (cell.low) {
                            <bba-status-tag data-testid="low-tag" tone="warning" [label]="'inventory.common.low' | translate" />
                          }
                        </span>
                      </td>
                    }
                    @if (costs) {
                      <td class="num cell-nowrap">{{ money(row.value) }}</td>
                    }
                  </tr>
                }
              </tbody>
              @if (costs && data.totalValue !== null) {
                <tfoot>
                  <tr class="footer" data-testid="total-value">
                    <th scope="row" [attr.colspan]="data.branches.length + 3">{{ 'inventory.stock.totalValue' | translate }}</th>
                    <td class="num cell-nowrap">{{ money(data.totalValue) }}</td>
                  </tr>
                </tfoot>
              }
            </bba-table>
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
    .search {
      flex: 1 1 16rem;
    }
    .select {
      flex: 0 0 16rem;
      @include bp.down(xs) {
        flex: 1 1 100%;
      }
    }
    .low {
      align-self: center;
    }
    .count,
    .summary,
    .summary dd {
      margin: 0;
    }
    // The total above the table too: with many columns the footer is scrolled out of sight on screen (paper shows the footer).
    .summary {
      display: flex;
      flex-wrap: wrap;
      gap: var(--space-2);
    }
    .summary dt,
    .zero {
      color: var(--text-secondary);
    }
    .name {
      font-weight: var(--font-weight-semibold);
    }
    .strong,
    .summary dd,
    .footer th,
    .footer td {
      font-weight: var(--font-weight-semibold);
      color: var(--text-primary);
    }
    .branch-head span {
      display: block;
    }
    .branch-name {
      font-weight: var(--font-weight-regular);
      font-size: var(--font-size-caption);
      // The navy header's own text token: a grey text-secondary on the navy vanished in light (INVENTORY-01).
      color: var(--table-head-text);
      white-space: nowrap;
      // On paper the header is ink on white (ui _print.scss): the name takes the header's ink.
      @media print {
        color: inherit;
      }
    }
    .cell {
      display: inline-flex;
      flex-direction: column;
      align-items: flex-end;
      gap: var(--space-1);
    }
    .product {
      min-width: 12rem;
    }
    .footer th,
    .footer td {
      background: var(--bg-sunken);
      border-top: 2px solid var(--text-primary);
    }
    .footer th {
      text-align: right;
    }
  `
})
export class StockPage implements OnInit {
  readonly q = input<string | undefined>();
  readonly sucursal = input<string | undefined>();
  readonly bajo = input<string | undefined>();
  /** `?todos=1`: the zero-stock rows too (INVENTORY-02: the list opens on the products that hold stock). */
  readonly todos = input<string | undefined>();
  readonly pagina = input<string | undefined>();

  private readonly api = inject(InvApi);
  private readonly router = inject(Router);
  protected readonly origin = inject(OriginNav);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  private readonly destroy = inject(DestroyRef);
  private readonly session = inject(SessionStore);

  protected readonly costs = this.session.can('stock_cost.read');
  protected readonly canProducts = this.session.can('product.read');
  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly ready = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load : null;
  });
  /** Every branch column of the company, from an answer without a branch filter. */
  private readonly allBranches = signal<BranchRef[]>([]);
  protected readonly branchOptions = computed<SelectOption[]>(() =>
    this.allBranches().map((branch) => ({ value: branch.id, label: `${branch.code} ${branch.name}` }))
  );
  protected readonly branch = new FormControl<string | null>(null);
  protected readonly low = new FormControl(false, { nonNullable: true });
  protected readonly withStock = new FormControl(true, { nonNullable: true });
  protected readonly formatCount = formatCount;
  protected readonly prepare = (): Promise<boolean> => this.loadAll();
  private generation = 0;

  protected readonly page = computed(() => Math.max(1, Number(this.pagina()) || 1));
  private readonly branchFilter = computed(() => (/^[0-9a-f-]{36}$/i.test(this.sucursal() ?? '') ? this.sucursal()! : null));
  private readonly lowFilter = computed(() => this.bajo() === '1');
  private readonly withStockFilter = computed(() => this.todos() !== '1');
  protected readonly filtered = computed(() => !!(this.q() || this.branchFilter() || this.lowFilter() || !this.withStockFilter()));
  /** The printed heading: the branch and the filters in words. */
  protected readonly cut = computed(() => {
    const branch = this.allBranches().find((item) => item.id === this.branchFilter());
    const parts = [
      branch ? `${branch.code} ${branch.name}` : (this.translate.instant('inventory.common.allBranches') as string),
      ...(this.q() ? [this.translate.instant('inventory.stock.printSearch', { q: this.q() }) as string] : []),
      ...(this.lowFilter() ? [this.translate.instant('inventory.stock.onlyLow') as string] : []),
      ...(this.withStockFilter() ? [this.translate.instant('inventory.stock.withStock') as string] : [])
    ];
    return parts.join(' · ');
  });

  constructor() {
    effect(() => {
      this.q();
      this.branchFilter();
      this.lowFilter();
      this.withStockFilter();
      this.page();
      untracked(() => void this.reload());
    });
  }

  ngOnInit(): void {
    this.branch.setValue(this.branchFilter(), { emitEvent: false });
    this.low.setValue(this.lowFilter(), { emitEvent: false });
    this.withStock.setValue(this.withStockFilter(), { emitEvent: false });
    this.branch.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => this.navigate({ sucursal: value, pagina: null }));
    this.low.valueChanges
      .pipe(takeUntilDestroyed(this.destroy))
      .subscribe((value) => this.navigate({ bajo: value ? '1' : null, pagina: null }));
    this.withStock.valueChanges
      .pipe(takeUntilDestroyed(this.destroy))
      .subscribe((value) => this.navigate({ todos: value ? null : '1', pagina: null }));
    // Opened on one branch: the filter still offers every branch.
    if (this.branchFilter()) void this.loadBranches();
  }

  protected quantity(thousandths: number): string {
    return formatQuantity(thousandths);
  }

  protected money(cents: number | null | undefined): string {
    return cents === null || cents === undefined ? '—' : formatMoney(cents);
  }

  protected search(text: string): void {
    this.navigate({ q: text === '' ? null : text.slice(0, 50), pagina: null });
  }

  protected goToPage(page: number): void {
    this.navigate({ pagina: page === 1 ? null : page });
  }

  protected clearFilters(): void {
    this.branch.setValue(null, { emitEvent: false });
    this.low.setValue(false, { emitEvent: false });
    this.withStock.setValue(true, { emitEvent: false });
    this.navigate({ q: null, sucursal: null, bajo: null, todos: null, pagina: null });
  }

  private navigate(params: Record<string, string | number | null>): void {
    void this.router.navigate([], { queryParams: params, queryParamsHandling: 'merge' });
  }

  private fetch(page: number, size: number): Promise<StockResponse> {
    return firstValueFrom(
      this.api.getStock({
        query: {
          ...(this.q() ? { q: this.q()!.slice(0, 50) } : {}),
          ...(this.branchFilter() ? { branchId: this.branchFilter()! } : {}),
          ...(this.lowFilter() ? { low: true } : {}),
          ...(this.withStockFilter() ? { withStock: true } : {}),
          page,
          size
        }
      })
    );
  }

  private show(answer: StockResponse, whole: boolean): void {
    if (!this.branchFilter()) this.allBranches.set(answer.branches);
    const matrix = stockMatrix(answer);
    this.load.set({
      state: 'ready',
      branches: matrix.branches,
      rows: matrix.rows,
      totalValue: answer.totalValue ?? null,
      hasNext: answer.page.hasNext,
      total: answer.page.total ?? answer.items.length,
      whole
    });
  }

  protected async reload(): Promise<void> {
    const generation = ++this.generation;
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      const answer = await this.fetch(this.page(), SIZE);
      if (generation === this.generation) this.show(answer, false);
    } catch (error) {
      if (generation === this.generation) this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  private async loadBranches(): Promise<void> {
    try {
      const answer = await firstValueFrom(this.api.getStock({ query: { size: 1 } }));
      this.allBranches.set(answer.branches);
    } catch {
      // The filter then offers only "Todas"; the matrix shows its own error state.
    }
  }

  /** Before printing: every matching product on screen, or a refusal when there are too many to print from here. */
  private async loadAll(): Promise<boolean> {
    const current = this.ready();
    if (!current) return false;
    if (current.whole || (this.page() === 1 && !current.hasNext)) return true;
    const generation = ++this.generation;
    try {
      const answer = await allPages((page, size) => this.fetch(page, size));
      if (generation !== this.generation) return false;
      if (!answer) {
        this.toast.error('inventory.common.tooLargeToPrint');
        return false;
      }
      this.show(answer, true);
      return true;
    } catch (error) {
      this.toast.error(errorKey(toApiError(error).code));
      return false;
    }
  }
}
