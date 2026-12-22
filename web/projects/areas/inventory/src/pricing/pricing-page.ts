import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { MatDialog } from '@angular/material/dialog';
import { Router, RouterLink } from '@angular/router';
import type { BranchPriceResponse, BranchRef, ProductResponse, SalePriceItem, SalePriceListResponse } from '@bba/api';
import { DimApi } from '@bba/api/dim';
import { InvApi } from '@bba/api/inv';
import { type ApiError, OriginNav, SessionStore, errorKey, toApiError, ActionLock } from '@bba/core';
import {
  ButtonComponent,
  EmptyStateComponent,
  InfoTipComponent,
  ErrorStateComponent,
  FiltersBarComponent,
  PageHeaderComponent,
  SearchComponent,
  type SelectOption,
  SelectComponent,
  SortHeaderComponent,
  SpinnerComponent,
  StatusTagComponent,
  type TabLink,
  TableComponent,
  RowMenuComponent,
  type RowMenuItem,
  TabsComponent,
  ToastService,
  dialogSize,
  formatDate,
  formatMoney
} from '@bba/ui';
import { canLookUpDimensions, runFromTrigger } from '@bba/widgets';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { BranchPriceDialog, type BranchPriceDialogData } from './branch-price-dialog';
import { MarginLights } from './margin-lights';
import { AbcProfitability } from './abc-profitability';
import { BreakEvenSheet } from './break-even-sheet';
import { FamilyMargins } from './family-margins';
import { PriceBatch } from './price-batch';
import { PriceHistory } from './price-history';
import { PriceTiersDialog, type PriceTiersDialogData } from './price-tiers-dialog';
import { formatPercent, isId, lightTone, mayPrice } from './pricing-rules';

type View = 'listas' | 'margenes' | 'historial' | 'semaforo' | 'modificar' | 'familias' | 'abc' | 'cedula';
type Branches =
  | { state: 'loading' }
  | { state: 'error'; error: ApiError }
  /** Neither `stock.read` nor `dimension.read`: nothing lists the branches for this person. */
  | { state: 'none' }
  | { state: 'ready'; items: BranchRef[] };
type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; answer: SalePriceListResponse };

const ROUTE = '/inventario/precios';
const SIZE = 50;
const SORTS = ['code', '-code', 'name', '-name'] as const;

/**
 * "Fijación de precios" (V136 `PRICE67`; UC-INV-023..028), behind `product.read`. A branch picker (the branches of the stock
 * answer, else of the dimensions; `?sucursal=<id>`, the first active branch by default) and three tabs in `?vista=`:
 * "Listas de precios" (UC-INV-023: the list price at the branch, its source "Sucursal" or "Escala", the store-segment price, "Sin precio"
 * at 0; for `sale_price.update` "Fijar precio", UC-INV-024, and "Precios por volumen", UC-INV-025), "Márgenes de venta" (the same
 * list with the average cost and the public and store-segment margins, for `stock_cost.read` only) and "Historial de cambios"
 * (UC-INV-026, its own filters). Search, sort and page in the URL (`?q=&orden=name&pagina=2`). "Descuentos por segmento" (stage 5,
 * UC-INV-027, UC-INV-028) is its own page, linked from here; the list shows the store-segment price at the higher of the SOCIO's and
 * the EMPLEADO's rates (BR-INV-026).
 * T-PRICE stage 1 (V231's workbench): "Márgenes de venta" adds the last net purchase with its margin (BR-INV-028) and the light of
 * the public margin (BR-INV-027); a fourth tab, "Semáforo de márgenes" (`?vista=semaforo`, `stock_cost.read`), shows and sets the
 * light rules (UC-INV-029, UC-INV-040, UC-INV-043); "Fijar precio" may ask a price as a margin on a cost (BR-INV-040). The menu
 * entries stay T-UI's: the tabs are reached from the page.
 * G-43: the counter's "Revisar precio" opens this page in a new tab for its branch and a line's product (`producto`, see the input).
 */
@Component({
  selector: 'bba-pricing-page',
  imports: [
    RouterLink,
    PageHeaderComponent,
    RowMenuComponent,
    TabsComponent,
    ButtonComponent,
    FiltersBarComponent,
    SearchComponent,
    SelectComponent,
    TableComponent,
    SortHeaderComponent,
    SpinnerComponent,
    ErrorStateComponent,
    EmptyStateComponent,
    InfoTipComponent,
    StatusTagComponent,
    PriceHistory,
    MarginLights,
    PriceBatch,
    FamilyMargins,
    AbcProfitability,
    BreakEvenSheet,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-page-header [title]="'inventory.pricing.title' | translate" [subtitle]="'inventory.pricing.subtitle' | translate">
      <div meta>
        @if (rate() !== null) {
          <span class="text-secondary" data-testid="store-rate-meta"
            >{{ 'inventory.pricing.rateMeta' | translate: { rate: percent(rate()) } }}
            <bba-info-tip text="inventory.pricing.tip.storePrice" [topic]="'inventory.pricing.list.storePrice' | translate"
          /></span>
        }
      </div>
      <div actions>
        <bba-button
          variant="outlined"
          icon="savings"
          data-testid="open-price-settings"
          [label]="'inventory.pricing.settings.title' | translate"
          (clicked)="openSettings()"
        />
      </div>
    </bba-page-header>

    <bba-tabs [label]="'inventory.pricing.title' | translate" [tabs]="tabs()" [wrap]="true">
      @if (view() === 'semaforo') {
        <bba-margin-lights />
      } @else if (view() === 'modificar') {
        <bba-price-batch [branches]="branchList()" [nodo]="nodo()" [margen]="margen()" [lista]="lista()" />
      } @else if (view() === 'familias') {
        <bba-family-margins [branches]="branchList()" />
      } @else if (view() === 'abc') {
        <bba-abc-profitability [branches]="branchList()" />
      } @else if (view() === 'cedula') {
        <bba-break-even-sheet [vatRateBp]="vatRateBp()" />
      } @else if (view() === 'historial') {
        <bba-price-history
          [branches]="branchList()"
          [ambito]="ambito()"
          [articulo]="articulo()"
          [desde]="desde()"
          [hasta]="hasta()"
          [hpagina]="hpagina()"
          [lote]="lote()"
        />
      } @else {
        @switch (branches().state) {
          @case ('loading') {
            <bba-spinner [label]="'inventory.pricing.loadingBranches' | translate" />
          }
          @case ('error') {
            <bba-error-state [error]="$any(branches()).error" (retry)="loadBranches()" />
          }
          @case ('none') {
            <bba-empty-state
              icon="warehouse"
              [title]="'inventory.pricing.noBranchesTitle' | translate"
              [body]="'inventory.pricing.noBranchesBody' | translate"
            />
          }
          @default {
            <bba-filters-bar [active]="!!q()" (clear)="clearSearch()">
              <bba-select
                class="branch"
                data-testid="price-branch"
                [label]="'inventory.common.branch' | translate"
                [control]="branch"
                [options]="branchOptions()"
              />
              <bba-search
                class="search"
                [label]="'inventory.pricing.search' | translate"
                [value]="q() ?? ''"
                (valueChange)="search($event)"
              />
            </bba-filters-bar>

            @switch (load().state) {
              @case ('loading') {
                <bba-spinner [label]="'inventory.pricing.loading' | translate" />
              }
              @case ('error') {
                <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
              }
              @default {
                @if (items().length === 0) {
                  @if (q()) {
                    <bba-empty-state variant="filtered" (clearFilters)="clearSearch()" />
                  } @else {
                    <bba-empty-state
                      icon="sell"
                      [title]="'inventory.pricing.emptyTitle' | translate"
                      [body]="'inventory.pricing.emptyBody' | translate"
                    />
                  }
                } @else if (view() === 'margenes') {
                  @if (vatMissing()) {
                    <p class="text-secondary note" data-testid="no-vat-rate">{{ 'inventory.pricing.margins.noVat' | translate }}</p>
                  }
                  <bba-table
                    data-testid="price-margins"
                    [stickyFirstColumn]="true"
                    [label]="'inventory.pricing.tabs.margins' | translate"
                    [sort]="sort()"
                    [paged]="true"
                    [page]="page()"
                    [hasNext]="hasNext()"
                    (sortChange)="sortBy($event)"
                    (pageChange)="goToPage($event)"
                  >
                    <thead>
                      <tr>
                        <th bba-sort-header="code" [label]="'inventory.common.code' | translate"></th>
                        <th bba-sort-header="name" [label]="'inventory.common.product' | translate"></th>
                        <th scope="col" class="num">{{ 'inventory.pricing.list.listPrice' | translate }}</th>
                        <th scope="col" class="num">{{ 'inventory.pricing.list.storePrice' | translate }}</th>
                        <th scope="col" class="num">{{ 'inventory.common.averageCost' | translate }}</th>
                        <th scope="col" class="num">{{ 'inventory.pricing.margins.public' | translate }}</th>
                        <th scope="col" class="num">{{ 'inventory.pricing.margins.store' | translate }}</th>
                        <th scope="col" class="num">{{ 'inventory.pricing.margins.lastPurchase' | translate }}</th>
                        <th scope="col" class="num">{{ 'inventory.pricing.margins.lastPurchaseMargin' | translate }}</th>
                        <th scope="col">{{ 'inventory.pricing.margins.light' | translate }}</th>
                      </tr>
                    </thead>
                    <tbody>
                      @for (item of items(); track item.product.id) {
                        <tr [attr.data-code]="item.product.code">
                          <td class="mono cell-nowrap">{{ item.product.code }}</td>
                          <th scope="row">{{ item.product.name }}</th>
                          <td class="num cell-nowrap" data-testid="list-price">{{ price(item.listPrice) }}</td>
                          <td class="num cell-nowrap" data-testid="store-price">{{ store(item) }}</td>
                          <td class="num cell-nowrap" data-testid="average-cost">{{ money(item.averageCost) }}</td>
                          <td class="num cell-nowrap" data-testid="public-margin">{{ percent(item.publicMarginBp) }}</td>
                          <td class="num cell-nowrap" data-testid="store-margin">{{ percent(item.storeMarginBp) }}</td>
                          <td class="num cell-nowrap" data-testid="last-purchase">
                            {{ money(item.lastPurchase?.unitCost) }}
                            @if (item.lastPurchase; as last) {
                              <span class="text-caption text-secondary sub"
                                >{{ date(last.date) }}{{ last.invoiceNumber ? ' · ' + last.invoiceNumber : '' }}</span
                              >
                            }
                          </td>
                          <td class="num cell-nowrap" data-testid="last-purchase-margin">{{ percent(item.lastPurchaseMarginBp) }}</td>
                          <td data-testid="margin-light">
                            @if (item.light; as light) {
                              <bba-status-tag [tone]="tone(light)" [label]="'inventory.pricing.light.' + light | translate" />
                            } @else {
                              —
                            }
                          </td>
                        </tr>
                      }
                    </tbody>
                  </bba-table>
                } @else {
                  <bba-table
                    data-testid="price-list"
                    [label]="'inventory.pricing.tabs.lists' | translate"
                    [sort]="sort()"
                    [paged]="true"
                    [page]="page()"
                    [hasNext]="hasNext()"
                    (sortChange)="sortBy($event)"
                    (pageChange)="goToPage($event)"
                  >
                    <thead>
                      <tr>
                        <th bba-sort-header="code" [label]="'inventory.common.code' | translate"></th>
                        <th bba-sort-header="name" [label]="'inventory.common.product' | translate"></th>
                        <th scope="col" class="num">{{ 'inventory.pricing.list.listPrice' | translate }}</th>
                        <th scope="col">
                          {{ 'inventory.pricing.list.source' | translate }}
                          <bba-info-tip text="inventory.pricing.tip.source" [topic]="'inventory.pricing.list.source' | translate" />
                        </th>
                        <th scope="col" class="num">
                          {{ 'inventory.pricing.list.storePrice' | translate }}
                          <bba-info-tip text="inventory.pricing.tip.storePrice" [topic]="'inventory.pricing.list.storePrice' | translate" />
                        </th>
                        @if (canSet) {
                          <th scope="col">
                            <span class="sr-only">{{ 'inventory.pricing.list.actions' | translate }}</span>
                          </th>
                        }
                      </tr>
                    </thead>
                    <tbody>
                      @for (item of items(); track item.product.id) {
                        <tr [attr.data-code]="item.product.code">
                          <td class="mono cell-nowrap">{{ item.product.code }}</td>
                          <th scope="row">
                            <span class="name-cell">
                              <a class="name link" [routerLink]="['/inventario/articulos', item.product.id]" [state]="origin.from()">{{
                                item.product.name
                              }}</a>
                              @if (item.product.kind === 'SERVICIO') {
                                <bba-status-tag tone="info" [label]="'inventory.kind.SERVICIO' | translate" />
                              }
                            </span>
                          </th>
                          <td class="num cell-nowrap" data-testid="list-price">{{ price(item.listPrice) }}</td>
                          <td data-testid="price-source">
                            {{ 'inventory.pricing.source.' + item.source | translate }}
                            @if (item.tiered && item.source === 'TIER') {
                              <span class="text-caption text-secondary tiered">{{ 'inventory.pricing.list.tiered' | translate }}</span>
                            }
                          </td>
                          <td class="num cell-nowrap" data-testid="store-price">{{ store(item) }}</td>
                          @if (canSet) {
                            <td>
                              @if (mayPrice(item)) {
                                <div class="row-actions">
                                  <bba-row-menu
                                    [items]="rowActions()"
                                    [ariaLabel]="'inventory.pricing.list.actionsFor' | translate: { name: item.product.name }"
                                    (selected)="onRowAction(item, $event)"
                                  />
                                </div>
                              }
                            </td>
                          }
                        </tr>
                      }
                    </tbody>
                  </bba-table>
                }
              }
            }
          }
        }
      }
    </bba-tabs>
  `,
  styles: `
    @use 'breakpoints' as bp;
    :host {
      display: flex;
      flex-direction: column;
      gap: var(--space-4);
    }
    .branch {
      flex: 0 0 16rem;
      @include bp.down(xs) {
        flex: 1 1 100%;
      }
    }
    .search {
      flex: 1 1 16rem;
    }
    .name-cell {
      display: inline-flex;
      flex-wrap: wrap;
      align-items: center;
      gap: var(--space-1) var(--space-2);
    }
    .name {
      color: var(--text-primary);
      font-weight: var(--font-weight-semibold);
    }
    .tiered,
    .sub {
      display: block;
    }
    .row-actions {
      display: flex;
      justify-content: flex-end;
    }
    .note {
      margin: 0;
    }
  `
})
export class PricingPage implements OnInit {
  readonly sucursal = input<string | undefined>();
  readonly vista = input<string | undefined>();
  readonly q = input<string | undefined>();
  readonly orden = input<string | undefined>();
  readonly pagina = input<string | undefined>();
  readonly ambito = input<string | undefined>();
  readonly articulo = input<string | undefined>();
  readonly desde = input<string | undefined>();
  readonly hasta = input<string | undefined>();
  readonly hpagina = input<string | undefined>();
  /** "Historial de cambios" of one batch (`MP-…`, UC-INV-026), where a published batch opens. */
  readonly lote = input<string | undefined>();
  /** "Modificar precios" opened from "Márgenes por familia" (UC-REP-020): the family, the margin in basis points and the list. */
  readonly nodo = input<string | undefined>();
  readonly margen = input<string | undefined>();
  readonly lista = input<string | undefined>();
  /**
   * G-43: a product to review, from the counter's "Revisar precio" (`?sucursal=<id>&q=<code>&producto=<id>`): once the list shows it,
   * its "Fijar precio" opens for who may price it, and the parameter leaves the URL so a reload does not open it again.
   */
  readonly producto = input<string | undefined>();

  private readonly api = inject(InvApi);
  private readonly dim = inject(DimApi);
  private readonly dialog = inject(MatDialog);
  private readonly toast = inject(ToastService);
  /** The rows' actions wait while a price is set and the list read again. */
  protected readonly pricing = new ActionLock();
  private readonly translate = inject(TranslateService);
  private readonly router = inject(Router);
  protected readonly origin = inject(OriginNav);
  private readonly destroy = inject(DestroyRef);
  private readonly session = inject(SessionStore);

  protected readonly canSet = this.session.can('sale_price.update');
  private readonly costs = this.session.can('stock_cost.read');
  private readonly reports = this.session.can('report.read');
  /** A good's prices only with `stock_cost.read` as well (BR-INV-026, user decision 2026-12-07); a service's with the first alone. */
  protected mayPrice(item: { product: { kind: string } }): boolean {
    return mayPrice(item.product.kind, this.canSet, this.costs);
  }
  protected readonly branches = signal<Branches>({ state: 'loading' });
  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly branch = new FormControl<string | null>(null);
  private generation = 0;
  /** G-43: the `producto` already handled, so the dialog opens once per review. */
  private reviewed: string | null = null;

  /** The margins and the lights' tabs only for who sees costs (the margins and the rules need `stock_cost.read`). */
  protected readonly view = computed<View>(() => {
    const view = this.vista();
    if (view === 'historial') return 'historial';
    if (view === 'semaforo' && this.costs) return 'semaforo';
    // "Modificar precios" (T-PRICE stage 2): batches need both codes, UC-INV-041 and UC-INV-042.
    if (view === 'modificar' && this.costs && this.canSet) return 'modificar';
    // T-PRICE stage 3: the workbench's reports need a cost (UC-REP-020, UC-REP-021) and the break-even sheet one too (N-3d).
    if ((view === 'familias' || view === 'abc') && this.costs && this.reports) return view;
    if (view === 'cedula' && this.costs) return 'cedula';
    return view === 'margenes' && this.costs ? 'margenes' : 'listas';
  });
  protected readonly tabs = computed<TabLink[]>(() => {
    const view = this.view();
    return [
      { id: 'lists', label: this.t('inventory.pricing.tabs.lists'), route: ROUTE, queryParams: { vista: null }, active: view === 'listas' },
      ...(this.costs
        ? [
            {
              id: 'margins',
              label: this.t('inventory.pricing.tabs.margins'),
              route: ROUTE,
              queryParams: { vista: 'margenes' },
              active: view === 'margenes'
            }
          ]
        : []),
      {
        id: 'history',
        label: this.t('inventory.pricing.tabs.history'),
        route: ROUTE,
        queryParams: { vista: 'historial' },
        active: view === 'historial'
      },
      ...(this.costs && this.canSet
        ? [
            {
              id: 'batch',
              label: this.t('inventory.pricing.tabs.batch'),
              route: ROUTE,
              queryParams: { vista: 'modificar' },
              active: view === 'modificar'
            }
          ]
        : []),
      ...(this.costs && this.reports
        ? [
            {
              id: 'families',
              label: this.t('inventory.pricing.tabs.families'),
              route: ROUTE,
              queryParams: { vista: 'familias' },
              active: view === 'familias'
            },
            {
              id: 'abc',
              label: this.t('inventory.pricing.tabs.abc'),
              route: ROUTE,
              queryParams: { vista: 'abc' },
              active: view === 'abc'
            }
          ]
        : []),
      ...(this.costs
        ? [
            {
              id: 'breakEven',
              label: this.t('inventory.pricing.tabs.breakEven'),
              route: ROUTE,
              queryParams: { vista: 'cedula' },
              active: view === 'cedula'
            }
          ]
        : []),
      ...(this.costs
        ? [
            {
              id: 'lights',
              label: this.t('inventory.pricing.tabs.lights'),
              route: ROUTE,
              queryParams: { vista: 'semaforo' },
              active: view === 'semaforo'
            }
          ]
        : [])
    ];
  });
  protected readonly branchList = computed(() => {
    const branches = this.branches();
    return branches.state === 'ready' ? branches.items : [];
  });
  protected readonly branchOptions = computed<SelectOption[]>(() =>
    this.branchList().map((branch) => ({
      value: branch.id,
      label: `${branch.code} ${branch.name}${branch.active ? '' : ` (${this.t('inventory.state.inactive')})`}`
    }))
  );
  /** The URL's branch when it is one of the list, else the first active one. */
  private readonly branchId = computed(() => {
    const list = this.branchList();
    const chosen = this.sucursal();
    if (chosen && list.some((branch) => branch.id === chosen)) return chosen;
    return (list.find((branch) => branch.active) ?? list[0])?.id ?? null;
  });
  protected readonly sort = computed(() => ((SORTS as readonly string[]).includes(this.orden() ?? '') ? this.orden()! : 'code'));
  protected readonly page = computed(() => Math.max(1, Number(this.pagina()) || 1));
  protected readonly items = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.answer.items : [];
  });
  protected readonly hasNext = computed(() => {
    const load = this.load();
    return load.state === 'ready' && load.answer.page.hasNext;
  });
  protected readonly rate = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.answer.storeDiscountBp : null;
  });
  protected readonly vatRateBp = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? (load.answer.vatRateBp ?? null) : null;
  });
  protected readonly vatMissing = computed(() => {
    const load = this.load();
    return load.state === 'ready' && (load.answer.vatRateBp === null || load.answer.vatRateBp === undefined);
  });

  constructor() {
    effect(() => {
      const id = this.branchId();
      this.q();
      this.sort();
      this.page();
      const list = this.view() === 'listas' || this.view() === 'margenes' || this.view() === 'cedula';
      untracked(() => {
        if (id && this.branch.value !== id) this.branch.setValue(id, { emitEvent: false });
        if (id && list) void this.reload();
      });
    });
  }

  /** G-43: the reviewed product's "Fijar precio", once its row is on the list (not found or not priceable: the list alone). */
  private reviewProduct(answer: SalePriceListResponse): void {
    const id = this.producto();
    if (!id || this.reviewed === id || this.view() !== 'listas') return;
    this.reviewed = id;
    void this.router.navigate([], { queryParams: { producto: null }, queryParamsHandling: 'merge', replaceUrl: true });
    const item = answer.items.find((entry) => entry.product.id === id);
    if (item && this.canSet && this.mayPrice(item)) void this.setPrice(item);
  }

  ngOnInit(): void {
    void this.loadBranches();
    this.branch.valueChanges
      .pipe(takeUntilDestroyed(this.destroy))
      .subscribe((value) => this.navigate({ sucursal: isId(value) ? value : null, pagina: null }));
  }

  protected price(cents: number): string {
    return cents === 0 ? this.t('inventory.pricing.noPrice') : formatMoney(cents);
  }

  /** The store-segment price; none while the product has no price ("Sin precio" says it on the list price). */
  protected store(item: SalePriceItem): string {
    return item.listPrice === 0 ? '—' : formatMoney(item.storePrice);
  }

  protected money(cents: number | null | undefined): string {
    return cents === null || cents === undefined ? '—' : formatMoney(cents);
  }

  protected percent(bp: number | null | undefined): string {
    return formatPercent(bp);
  }

  protected date(iso: string): string {
    return formatDate(iso);
  }

  protected tone(light: string): 'danger' | 'warning' | 'success' | 'neutral' {
    return lightTone(light);
  }

  protected search(text: string): void {
    this.navigate({ q: text === '' ? null : text.slice(0, 50), pagina: null });
  }

  protected clearSearch(): void {
    this.navigate({ q: null, pagina: null });
  }

  protected sortBy(sort: string): void {
    this.navigate({ orden: sort === 'code' ? null : sort, pagina: null });
  }

  protected goToPage(page: number): void {
    this.navigate({ pagina: page === 1 ? null : page });
  }

  /** UC-INV-024: the row's branch price; the list is read again after a change (the margins and the source follow). */
  /** The two actions of a price-list row, in one menu so the rows stay one line tall (INVENTORY-11). */
  protected readonly rowActions = computed<RowMenuItem[]>(() => [
    {
      id: 'price',
      label: this.translate.instant('inventory.pricing.list.setPrice') as string,
      icon: 'edit',
      testId: 'set-branch-price',
      disabled: this.pricing.running()
    },
    {
      id: 'tiers',
      label: this.translate.instant('inventory.pricing.list.tiers') as string,
      icon: 'list_alt',
      testId: 'set-price-tiers',
      disabled: this.pricing.running()
    }
  ]);

  protected onRowAction(item: SalePriceItem, action: string): void {
    if (action === 'price') void this.setPrice(item);
    else void this.setTiers(item);
  }

  protected setPrice(item: SalePriceItem): Promise<void> {
    return runFromTrigger(this.pricing, async () => {
      // The branch of the answer the row came from: while another branch's list loads, the rows on screen are still this one's.
      const load = this.load();
      if (load.state !== 'ready') return;
      const branch = load.answer.branch;
      const saved = await firstValueFrom(
        this.dialog
          .open<BranchPriceDialog, BranchPriceDialogData, BranchPriceResponse>(BranchPriceDialog, {
            ...dialogSize('md'),
            data: { branch, item, vatRateBp: load.answer.vatRateBp ?? null, costs: this.costs },
            autoFocus: 'first-tabbable'
          })
          .afterClosed()
      );
      if (!saved) return;
      this.toast.success(saved.belowCost ? 'inventory.pricing.done.priceBelowCost' : 'inventory.pricing.done.price');
      await this.reload();
    });
  }

  /** UC-INV-025: the product's base and tier prices. */
  protected setTiers(item: SalePriceItem): Promise<void> {
    return runFromTrigger(this.pricing, async () => {
      const saved = await firstValueFrom(
        this.dialog
          .open<PriceTiersDialog, PriceTiersDialogData, ProductResponse>(PriceTiersDialog, {
            ...dialogSize('md'),
            data: { product: item.product },
            autoFocus: 'first-tabbable'
          })
          .afterClosed()
      );
      if (!saved) return;
      this.toast.success('inventory.pricing.done.tiers');
      await this.reload();
    });
  }

  /** "Descuentos por segmento" (UC-INV-027, UC-INV-028), its own page since stage 5. */
  protected openSettings(): void {
    void this.router.navigate(['/inventario/descuentos']);
  }

  /** The branches to pick from: the stock answer's (`stock.read`), else the dimension lookup's (`dimension.lookup` or `dimension.read`). */
  protected async loadBranches(): Promise<void> {
    this.branches.set({ state: 'loading' });
    try {
      let items: BranchRef[] = [];
      if (this.session.can('stock.read')) {
        items = (await firstValueFrom(this.api.getStock({ query: { size: 1 } }))).branches;
      } else if (canLookUpDimensions((code) => this.session.can(code))) {
        // UC-DIM-005: the active branches (`dimension.lookup` or `dimension.read`).
        const answer = await firstValueFrom(this.dim.lookupDimensionValues({ path: { kind: 'branches' }, query: { size: 200 } }));
        items = answer.items.map((value) => ({ id: value.id, code: value.code, name: value.name, active: true }));
      }
      this.branches.set(items.length > 0 ? { state: 'ready', items } : { state: 'none' });
    } catch (error) {
      this.branches.set({ state: 'error', error: toApiError(error) });
    }
  }

  private navigate(params: Record<string, string | number | null>): void {
    void this.router.navigate([], { queryParams: params, queryParamsHandling: 'merge' });
  }

  protected async reload(): Promise<void> {
    const branchId = this.branchId();
    if (!branchId) return;
    const generation = ++this.generation;
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      const answer = await firstValueFrom(
        this.api.listSalePrices({
          query: {
            branchId,
            ...(this.q() ? { q: this.q()!.slice(0, 50) } : {}),
            sort: this.sort(),
            page: this.page(),
            size: SIZE
          }
        })
      );
      if (generation === this.generation) {
        this.load.set({ state: 'ready', answer });
        this.reviewProduct(answer);
      }
    } catch (error) {
      if (generation === this.generation) this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  private t(key: string): string {
    return this.translate.instant(key) as string;
  }
}
