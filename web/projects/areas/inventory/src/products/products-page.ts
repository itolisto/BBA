import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { MatDialog } from '@angular/material/dialog';
import { Router, RouterLink } from '@angular/router';
import type { ProductResponse } from '@bba/api';
import { InvApi } from '@bba/api/inv';
import { type ApiError, OriginNav, SessionStore, toApiError, ActionLock } from '@bba/core';
import {
  ButtonComponent,
  type ComboOption,
  ComboboxComponent,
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
  SwitchComponent,
  TableComponent,
  ThumbnailComponent,
  ToastService,
  dialogSize,
  formatCount,
  formatMoney,
  formatQuantity
} from '@bba/ui';
import { runFromTrigger } from '@bba/widgets';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { loadCatalogue } from '../catalogue/item-account-choices';
import { ProductDialog, type ProductDialogData } from './product-dialog';

type Load =
  | { state: 'loading' }
  | { state: 'error'; error: ApiError }
  | { state: 'ready'; items: ProductResponse[]; hasNext: boolean; total: number };

const SIZE = 50;
const SORTS = ['code', '-code', 'name', '-name'] as const;
const KINDS = ['PRODUCTO', 'SERVICIO'] as const;
const STATES = ['activo', 'inactivo'] as const;

/**
 * "Artículos / Productos" (UC-INV-001): search over code, name, barcode and category; kind, state and "bajo mínimo" filters; code
 * order by default, sortable by name; since slice 12a a catalogue node, its products and those under it (`?clase=<id>`). All in the
 * URL (`?q=&tipo=SERVICIO&estado=inactivo&bajo=1&orden=name&pagina=2`). The stock
 * is the total of the branches, with how many are low; cost and value only for who holds `stock_cost.read`. "Nuevo producto" for
 * who may create one (UC-INV-004); a row opens the product.
 */
@Component({
  selector: 'bba-products-page',
  imports: [
    RouterLink,
    PageHeaderComponent,
    ButtonComponent,
    FiltersBarComponent,
    InfoTipComponent,
    SearchComponent,
    SelectComponent,
    ComboboxComponent,
    SwitchComponent,
    TableComponent,
    SortHeaderComponent,
    SpinnerComponent,
    ErrorStateComponent,
    EmptyStateComponent,
    StatusTagComponent,
    ThumbnailComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-page-header [title]="'inventory.products.title' | translate" [subtitle]="'inventory.products.subtitle' | translate">
      <div actions>
        @if (session.can('product.import')) {
          <!-- Slice 12g (UC-INV-035, UC-INV-036): the item master from a file. -->
          <bba-button
            variant="outlined"
            icon="upload"
            data-testid="import-products"
            [label]="'inventory.products.import' | translate"
            (clicked)="importProducts()"
          />
        }
        @if (session.can('product.create')) {
          <bba-button
            variant="filled"
            icon="add"
            data-testid="new-product"
            [label]="'inventory.products.new' | translate"
            [disabled]="creating.running()"
            (clicked)="create()"
          />
        }
      </div>
    </bba-page-header>

    <bba-filters-bar [active]="filtered()" (clear)="clearFilters()">
      <bba-search class="search" [label]="'inventory.products.search' | translate" [value]="q() ?? ''" (valueChange)="search($event)" />
      <bba-select
        class="select"
        data-testid="kind-filter"
        [label]="'inventory.products.kind' | translate"
        [control]="kind"
        [options]="kindOptions"
        [emptyLabel]="'inventory.products.allKinds' | translate"
      />
      <bba-combobox
        class="select"
        data-testid="class-filter"
        [label]="'inventory.products.itemClass' | translate"
        [control]="itemClass"
        [options]="classOptions()"
        [hint]="'inventory.products.itemClassHint' | translate"
      />
      <bba-select
        class="select"
        data-testid="state-filter"
        [label]="'inventory.products.state' | translate"
        [control]="state"
        [options]="stateOptions"
        [emptyLabel]="'inventory.products.allStates' | translate"
      />
      <bba-switch class="low" data-testid="low-filter" [label]="'inventory.products.onlyLow' | translate" [control]="low" />
    </bba-filters-bar>

    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'inventory.products.loading' | translate" />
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
              icon="inventory_2"
              [title]="'inventory.products.emptyTitle' | translate"
              [body]="'inventory.products.emptyBody' | translate"
            />
          }
        } @else {
          <p class="text-secondary count" data-testid="product-count">
            {{
              ($any(load()).total === 1
                ? 'inventory.products.countOne'
                : filtered()
                  ? 'inventory.products.countFiltered'
                  : 'inventory.products.count'
              ) | translate: { count: formatCount($any(load()).total) }
            }}
          </p>
          <bba-table
            data-testid="products"
            [label]="'inventory.products.title' | translate"
            [sort]="sort()"
            [paged]="true"
            [page]="page()"
            [hasNext]="$any(load()).hasNext"
            (sortChange)="sortBy($event)"
            (pageChange)="goToPage($event)"
          >
            <thead>
              <tr>
                <th bba-sort-header="code" [label]="'inventory.products.code' | translate"></th>
                <th bba-sort-header="name" [label]="'inventory.products.product' | translate"></th>
                <th scope="col" class="hide-sm">
                  {{ 'inventory.products.category' | translate }}
                  <bba-info-tip text="inventory.products.categoryTip" [topic]="'inventory.products.category' | translate" />
                </th>
                <th scope="col" class="num">{{ 'inventory.products.stock' | translate }}</th>
                <th scope="col" class="num hide-sm">{{ 'inventory.products.minimum' | translate }}</th>
                @if (costs) {
                  <th scope="col" class="num">{{ 'inventory.products.averageCost' | translate }}</th>
                  <th scope="col" class="num">{{ 'inventory.products.value' | translate }}</th>
                }
                <th scope="col" class="num">{{ 'inventory.products.basePrice' | translate }}</th>
                <th scope="col">{{ 'inventory.products.state' | translate }}</th>
              </tr>
            </thead>
            <tbody>
              @for (product of $any(load()).items; track product.id) {
                <tr [attr.data-code]="product.code">
                  <td class="mono cell-nowrap">{{ product.code }}</td>
                  <th scope="row">
                    <span class="name-cell" [class.with-photo]="!!product.photo">
                      @if (product.photo) {
                        <!-- BR-INV-019: the thumbnail beside the name, nothing without one (V136's list); the name says what it is. -->
                        <bba-thumbnail data-testid="product-thumbnail" [src]="product.photo.thumbnailUrl" alt="" />
                      }
                      <a
                        class="name"
                        data-testid="product-link"
                        [routerLink]="['/inventario/articulos', product.id]"
                        [state]="origin.from()"
                        >{{ product.name }}</a
                      >
                      @if (product.kind === 'SERVICIO') {
                        <bba-status-tag data-testid="service-tag" tone="info" [label]="'inventory.kind.SERVICIO' | translate" />
                      }
                    </span>
                  </th>
                  <td class="hide-sm">{{ product.category ?? '—' }}</td>
                  <td class="num" data-testid="product-stock">
                    @if (product.quantity === null || product.quantity === undefined) {
                      —
                    } @else {
                      <span class="stock-cell">
                        <span class="cell-nowrap">{{ quantity(product.quantity) }}</span>
                        @if (product.lowBranches > 0) {
                          <bba-status-tag
                            data-testid="low-tag"
                            tone="warning"
                            [label]="
                              (product.lowBranches === 1 ? 'inventory.products.lowAtOne' : 'inventory.products.lowAt')
                                | translate: { count: product.lowBranches }
                            "
                          />
                        }
                      </span>
                    }
                  </td>
                  <td class="num hide-sm cell-nowrap">{{ product.kind === 'SERVICIO' ? '—' : quantity(product.minimum) }}</td>
                  @if (costs) {
                    <td class="num cell-nowrap">{{ money(product.averageCost) }}</td>
                    <!-- One empty-value convention (INVENTORY-09): no cost and no value are both a dash, not "—" beside "0.00". -->
                    <td class="num cell-nowrap">
                      {{
                        product.averageCost === null || product.averageCost === undefined
                          ? money(product.averageCost)
                          : money(product.value)
                      }}
                    </td>
                  }
                  <td class="num cell-nowrap">{{ money(product.basePrice) }}</td>
                  <td>
                    <bba-status-tag
                      data-testid="product-status"
                      [tone]="product.active ? 'success' : 'neutral'"
                      [label]="(product.active ? 'inventory.state.active' : 'inventory.state.inactive') | translate"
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
    .select {
      flex: 0 0 12rem;
      @include bp.down(xs) {
        flex: 1 1 100%;
      }
    }
    .low {
      align-self: center;
    }
    .name-cell,
    .stock-cell {
      display: inline-flex;
      flex-wrap: wrap;
      align-items: center;
      gap: var(--space-1) var(--space-2);
    }
    // The product's name keeps room: the narrow column wrapped it onto three lines (INVENTORY-09).
    th[scope='row'] {
      min-width: 14rem;
    }
    .name-cell.with-photo {
      flex-wrap: nowrap;
    }
    .stock-cell {
      flex-direction: column;
      align-items: flex-end;
    }
    .name {
      color: var(--text-primary);
      font-weight: var(--font-weight-semibold);
    }
    .hide-sm {
      @include bp.down(sm) {
        display: none;
      }
    }
    .count {
      margin: 0;
    }
  `
})
export class ProductsPage implements OnInit {
  readonly q = input<string | undefined>();
  readonly tipo = input<string | undefined>();
  readonly estado = input<string | undefined>();
  /** A catalogue node's id: the products on it and on the nodes under it (UC-INV-001, revision 12a). */
  readonly clase = input<string | undefined>();
  readonly bajo = input<string | undefined>();
  readonly orden = input<string | undefined>();
  readonly pagina = input<string | undefined>();

  private readonly api = inject(InvApi);
  private readonly dialog = inject(MatDialog);
  private readonly toast = inject(ToastService);
  /** Locked from "Nuevo artículo" until the new product's page shows. */
  protected readonly creating = new ActionLock();
  private readonly translate = inject(TranslateService);
  private readonly router = inject(Router);
  protected readonly origin = inject(OriginNav);
  private readonly destroy = inject(DestroyRef);
  protected readonly session = inject(SessionStore);

  protected readonly costs = this.session.can('stock_cost.read');
  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly kind = new FormControl<string | null>(null);
  protected readonly state = new FormControl<string | null>(null);
  protected readonly low = new FormControl(false, { nonNullable: true });
  protected readonly itemClass = new FormControl<string | null>(null);
  protected readonly classOptions = signal<ComboOption[]>([]);
  protected readonly kindOptions: SelectOption[] = KINDS.map((value) => ({
    value,
    label: this.translate.instant(`inventory.kind.${value}`) as string
  }));
  protected readonly stateOptions: SelectOption[] = STATES.map((value) => ({
    value,
    label: this.translate.instant(`inventory.products.states.${value}`) as string
  }));
  protected readonly formatCount = formatCount;
  private generation = 0;

  protected readonly sort = computed(() => ((SORTS as readonly string[]).includes(this.orden() ?? '') ? this.orden()! : 'code'));
  protected readonly page = computed(() => Math.max(1, Number(this.pagina()) || 1));
  private readonly kindFilter = computed(() => ((KINDS as readonly string[]).includes(this.tipo() ?? '') ? this.tipo()! : null));
  private readonly stateFilter = computed(() => ((STATES as readonly string[]).includes(this.estado() ?? '') ? this.estado()! : null));
  private readonly lowFilter = computed(() => this.bajo() === '1');
  private readonly classFilter = computed(() => (/^[0-9a-f-]{36}$/i.test(this.clase() ?? '') ? this.clase()! : null));
  protected readonly filtered = computed(
    () => !!(this.q() || this.kindFilter() || this.stateFilter() || this.lowFilter() || this.classFilter())
  );

  constructor() {
    effect(() => {
      this.q();
      this.kindFilter();
      this.stateFilter();
      this.lowFilter();
      this.classFilter();
      this.sort();
      this.page();
      untracked(() => void this.reload());
    });
  }

  ngOnInit(): void {
    this.kind.setValue(this.kindFilter(), { emitEvent: false });
    this.state.setValue(this.stateFilter(), { emitEvent: false });
    this.low.setValue(this.lowFilter(), { emitEvent: false });
    this.itemClass.setValue(this.classFilter(), { emitEvent: false });
    this.itemClass.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => this.navigate({ clase: value, pagina: null }));
    void this.loadClasses();
    this.kind.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => this.navigate({ tipo: value, pagina: null }));
    this.state.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => this.navigate({ estado: value, pagina: null }));
    this.low.valueChanges
      .pipe(takeUntilDestroyed(this.destroy))
      .subscribe((value) => this.navigate({ bajo: value ? '1' : null, pagina: null }));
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

  protected sortBy(sort: string): void {
    this.navigate({ orden: sort === 'code' ? null : sort, pagina: null });
  }

  protected goToPage(page: number): void {
    this.navigate({ pagina: page === 1 ? null : page });
  }

  protected clearFilters(): void {
    this.kind.setValue(null, { emitEvent: false });
    this.state.setValue(null, { emitEvent: false });
    this.low.setValue(false, { emitEvent: false });
    this.itemClass.setValue(null, { emitEvent: false });
    this.navigate({ q: null, tipo: null, estado: null, bajo: null, clase: null, pagina: null });
  }

  /** UC-INV-004: the new product opens on its page. */
  /** Slice 12g: "Importar artículos" (UC-INV-035, UC-INV-036). */
  protected importProducts(): void {
    void this.router.navigate(['/inventario/articulos/importar']);
  }

  protected create(): Promise<void> {
    return runFromTrigger(this.creating, async () => {
      const saved = await firstValueFrom(
        this.dialog
          .open<ProductDialog, ProductDialogData, ProductResponse>(ProductDialog, {
            ...dialogSize('lg'),
            data: { product: null },
            autoFocus: 'first-tabbable'
          })
          .afterClosed()
      );
      if (!saved) return;
      this.toast.success('inventory.dialog.created');
      // Stays locked until the product's page shows.
      await this.router.navigate(['/inventario/articulos', saved.id]);
    });
  }

  /** The catalogue's nodes for the class filter, by path; the filter keeps working if they cannot be read. */
  private async loadClasses(): Promise<void> {
    try {
      this.classOptions.set((await loadCatalogue(this.api)).map((node) => ({ value: node.id, code: node.path, label: node.name })));
    } catch {
      this.classOptions.set([]);
    }
  }

  private navigate(params: Record<string, string | number | null>): void {
    void this.router.navigate([], { queryParams: params, queryParamsHandling: 'merge' });
  }

  protected async reload(): Promise<void> {
    const generation = ++this.generation;
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    const kind = this.kindFilter() as (typeof KINDS)[number] | null;
    const state = this.stateFilter();
    try {
      const answer = await firstValueFrom(
        this.api.listProducts({
          query: {
            ...(this.q() ? { q: this.q()!.slice(0, 50) } : {}),
            ...(kind ? { kind: [kind] } : {}),
            ...(state ? { active: state === 'activo' } : {}),
            ...(this.lowFilter() ? { low: true } : {}),
            ...(this.classFilter() ? { classId: this.classFilter()! } : {}),
            sort: this.sort(),
            page: this.page(),
            size: SIZE
          }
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
