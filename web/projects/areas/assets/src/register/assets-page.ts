import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import type { FixedAssetClassResponse, FixedAssetSummary } from '@bba/api';
import { AstApi } from '@bba/api/ast';
import { DimApi } from '@bba/api/dim';
import { type ApiError, SessionStore, toApiError } from '@bba/core';
import {
  ButtonComponent,
  CardComponent,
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
  formatCount,
  formatDate,
  formatMoney
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { pageOf, rateText, uuidOrNull } from '../asset-rules';

type View = 'register' | 'location';
type Load =
  | { state: 'loading' }
  | { state: 'error'; error: ApiError }
  | { state: 'ready'; items: FixedAssetSummary[]; hasNext: boolean; total: number };
type Classes = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; items: FixedAssetClassResponse[] };

const SIZE = 50;
const SORTS = ['code', '-code', 'acquisitionDate', '-acquisitionDate', 'location', '-location'];
const DIMENSION_SIZE = 200;

/**
 * "Maestro de activos fijos" and "Existencias por ubicación" (UC-AST-002, with UC-AST-001's panel "Parámetros de depreciación"):
 * one page in two views, chosen by the route. The master lists the assets in code order with their cost, accumulated depreciation and
 * book value; the location view lists them by branch and cost centre, a heading per place. The search, the class, the branch and the
 * cost centre (these two for who reads the dimensions), the status, the sort and the page are in the URL
 * (`?q=hilux&clase=<id>&estado=anulados&orden=-code&pagina=2`). Active assets by default; "Anulados" and "Todos" show the voided.
 */
@Component({
  selector: 'bba-assets-page',
  imports: [
    PageHeaderComponent,
    ButtonComponent,
    CardComponent,
    FiltersBarComponent,
    SearchComponent,
    SelectComponent,
    TableComponent,
    SortHeaderComponent,
    StatusTagComponent,
    SpinnerComponent,
    ErrorStateComponent,
    EmptyStateComponent,
    RouterLink,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-page-header
      [title]="(location() ? 'assets.location.title' : 'assets.register.title') | translate"
      [subtitle]="(location() ? 'assets.location.subtitle' : 'assets.register.subtitle') | translate"
    >
      <div actions class="actions">
        @if (location()) {
          <bba-button
            variant="outlined"
            icon="domain"
            data-testid="to-register"
            [label]="'assets.location.toRegister' | translate"
            (clicked)="go('maestro')"
          />
        } @else {
          <bba-button
            variant="outlined"
            icon="menu_book"
            data-testid="to-book"
            [label]="'assets.register.toBook' | translate"
            (clicked)="go('libro')"
          />
          @if (session.can('fixed_asset.import')) {
            <bba-button
              variant="filled"
              icon="upload"
              data-testid="to-load"
              [label]="'assets.register.toLoad' | translate"
              (clicked)="go('carga-inicial')"
            />
          }
        }
      </div>
    </bba-page-header>

    @if (!location()) {
      <bba-card [heading]="'assets.classes.title' | translate" data-testid="classes">
        <p class="text-secondary note">{{ 'assets.classes.note' | translate }}</p>
        @switch (classes().state) {
          @case ('loading') {
            <bba-spinner [label]="'assets.classes.loading' | translate" />
          }
          @case ('error') {
            <bba-error-state [error]="$any(classes()).error" (retry)="loadClasses()" />
          }
          @default {
            <bba-table [label]="'assets.classes.title' | translate">
              <thead>
                <tr>
                  <th scope="col">{{ 'assets.common.class' | translate }}</th>
                  <th scope="col" class="num">{{ 'assets.classes.rate' | translate }}</th>
                  <th scope="col" class="hide-xs">{{ 'assets.classes.assetAccount' | translate }}</th>
                  <th scope="col" class="hide-xs">{{ 'assets.classes.accumulatedAccount' | translate }}</th>
                  <th scope="col" class="hide-xs">{{ 'assets.classes.expenseAccount' | translate }}</th>
                  <th scope="col" class="num">{{ 'assets.classes.assets' | translate }}</th>
                </tr>
              </thead>
              <tbody>
                @for (type of classItems(); track type.id) {
                  <tr data-testid="class-row" [attr.data-code]="type.code">
                    <th scope="row">
                      <span class="mono">{{ type.code }}</span> {{ type.name }}
                      @if (!type.active) {
                        <bba-status-tag tone="neutral" [label]="'assets.state.inactiveClass' | translate" />
                      }
                    </th>
                    <td class="num cell-nowrap" data-testid="class-rate">{{ rate(type.rateBp) }}</td>
                    <td class="mono hide-xs" data-testid="class-asset-account">{{ type.assetAccount.code }}</td>
                    <td class="mono hide-xs">{{ type.accumulatedAccount.code }}</td>
                    <td class="mono hide-xs">{{ type.expenseAccount.code }}</td>
                    <td class="num">{{ count(type.assetCount) }}</td>
                  </tr>
                }
              </tbody>
            </bba-table>
          }
        }
      </bba-card>
    }

    <bba-filters-bar [active]="filtered()" (clear)="clearFilters()">
      <bba-search
        class="search"
        data-testid="asset-search"
        [label]="'assets.register.search' | translate"
        [value]="q() ?? ''"
        (valueChange)="search($event)"
      />
      @if (!location()) {
        <bba-select
          class="select"
          data-testid="class-filter"
          [label]="'assets.common.class' | translate"
          [control]="classControl"
          [options]="classOptions()"
          [emptyLabel]="'assets.common.allClasses' | translate"
        />
      }
      @if (location() && canReadDimensions) {
        <bba-select
          class="select"
          data-testid="branch-filter"
          [label]="'assets.common.branch' | translate"
          [control]="branchControl"
          [options]="branchOptions()"
          [emptyLabel]="'assets.common.allBranches' | translate"
        />
        <bba-select
          class="select"
          data-testid="center-filter"
          [label]="'assets.common.costCenter' | translate"
          [control]="centerControl"
          [options]="centerOptions()"
          [emptyLabel]="'assets.common.allCostCenters' | translate"
        />
      }
      <bba-select
        class="select"
        data-testid="status-filter"
        [label]="'assets.common.status' | translate"
        [control]="statusControl"
        [options]="statusOptions()"
      />
    </bba-filters-bar>

    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'assets.register.loading' | translate" />
      }
      @case ('error') {
        <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
      }
      @default {
        @if (ready(); as data) {
          @if (data.items.length === 0) {
            <bba-empty-state
              data-testid="assets-empty"
              icon="domain"
              [variant]="filtered() ? 'filtered' : 'default'"
              [title]="(filtered() ? 'assets.register.emptyFiltered' : 'assets.register.empty') | translate"
              [body]="filtered() ? null : ('assets.register.emptyBody' | translate)"
            />
          } @else {
            <p class="text-secondary count" data-testid="asset-count">
              {{ (data.total === 1 ? 'assets.register.countOne' : 'assets.register.count') | translate: { count: count(data.total) } }}
            </p>
            <bba-table
              data-testid="assets"
              [label]="(location() ? 'assets.location.title' : 'assets.register.title') | translate"
              [sort]="sort()"
              [paged]="true"
              [page]="page()"
              [hasNext]="data.hasNext"
              (sortChange)="sortBy($event)"
              (pageChange)="goToPage($event)"
            >
              <thead>
                <tr>
                  <th bba-sort-header="code" [label]="'assets.common.code' | translate"></th>
                  <th scope="col">{{ 'assets.common.asset' | translate }}</th>
                  @if (location()) {
                    <th scope="col">{{ 'assets.common.class' | translate }}</th>
                    <th scope="col" class="hide-xs">{{ 'assets.common.custodian' | translate }}</th>
                  } @else {
                    <th scope="col" class="hide-xs">{{ 'assets.common.class' | translate }}</th>
                    <th bba-sort-header="acquisitionDate" class="hide-xs" [label]="'assets.common.acquisitionDate' | translate"></th>
                    <th scope="col" class="num">{{ 'assets.common.cost' | translate }}</th>
                    <th scope="col" class="num hide-xs">{{ 'assets.common.accumulated' | translate }}</th>
                    <th scope="col" class="num">{{ 'assets.common.bookValue' | translate }}</th>
                  }
                  <th scope="col">{{ 'assets.common.status' | translate }}</th>
                </tr>
              </thead>
              <tbody>
                @for (asset of data.items; track asset.id; let i = $index) {
                  @if (location() && placeOf(asset) !== placeOf(data.items[i - 1])) {
                    <tr class="place" data-testid="place-row">
                      <th scope="colgroup" colspan="5">{{ placeOf(asset) }}</th>
                    </tr>
                  }
                  <tr data-testid="asset-row" [attr.data-code]="asset.code">
                    <td class="mono cell-nowrap">
                      <a [routerLink]="['/activos-fijos/maestro', asset.id]" data-testid="asset-link">{{ asset.code }}</a>
                      @if (asset.previousCode) {
                        <div class="sub">{{ asset.previousCode }}</div>
                      }
                    </td>
                    <td>
                      {{ asset.description }}
                      @if (!location() && asset.branch) {
                        <div class="sub">{{ asset.branch.code }} {{ asset.branch.name }}</div>
                      }
                    </td>
                    @if (location()) {
                      <td>{{ asset.class.name }}</td>
                      <td class="hide-xs">{{ asset.custodian ?? '—' }}</td>
                    } @else {
                      <td class="hide-xs">{{ asset.class.name }}</td>
                      <td class="cell-nowrap hide-xs">{{ date(asset.acquisitionDate) }}</td>
                      <td class="num cell-nowrap">{{ money(asset.cost) }}</td>
                      <td class="num cell-nowrap hide-xs">{{ money(asset.accumulated) }}</td>
                      <td class="num cell-nowrap" data-testid="asset-book-value">{{ money(asset.bookValue) }}</td>
                    }
                    <td>
                      <bba-status-tag [tone]="asset.status === 'ACTIVO' ? 'success' : 'neutral'" [label]="statusLabel(asset.status)" />
                    </td>
                  </tr>
                }
              </tbody>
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
    .actions {
      display: flex;
      flex-wrap: wrap;
      gap: var(--space-2);
    }
    .note,
    .count {
      margin: 0 0 var(--space-2);
    }
    .search {
      flex: 1 1 14rem;
    }
    .select {
      flex: 0 0 14rem;
      @include bp.down(xs) {
        flex: 1 1 100%;
      }
    }
    .sub {
      color: var(--text-secondary);
      font-size: var(--font-size-caption);
    }
    .place th {
      background: var(--bg-sunken);
      color: var(--text-primary);
      font-weight: var(--font-weight-semibold);
      text-align: left;
    }
  `
})
export class AssetsPage implements OnInit {
  readonly view = input<View>('register');
  readonly q = input<string | undefined>();
  readonly clase = input<string | undefined>();
  readonly sucursal = input<string | undefined>();
  readonly centro = input<string | undefined>();
  readonly estado = input<string | undefined>();
  readonly orden = input<string | undefined>();
  readonly pagina = input<string | undefined>();

  private readonly api = inject(AstApi);
  private readonly dim = inject(DimApi);
  private readonly router = inject(Router);
  private readonly translate = inject(TranslateService);
  private readonly destroy = inject(DestroyRef);
  protected readonly session = inject(SessionStore);
  protected readonly canReadDimensions = this.session.can('dimension.read');

  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly ready = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load : null;
  });
  protected readonly classes = signal<Classes>({ state: 'loading' });
  protected readonly classItems = computed(() => {
    const classes = this.classes();
    return classes.state === 'ready' ? classes.items : [];
  });
  protected readonly classOptions = computed<SelectOption[]>(() =>
    this.classItems().map((type) => ({ value: type.id, label: `${type.code} ${type.name}` }))
  );
  protected readonly branchOptions = signal<SelectOption[]>([]);
  protected readonly centerOptions = signal<SelectOption[]>([]);
  protected readonly statusOptions = computed<SelectOption[]>(() => [
    { value: 'activos', label: this.translate.instant('assets.filter.active') as string },
    { value: 'anulados', label: this.translate.instant('assets.filter.voided') as string },
    { value: 'todos', label: this.translate.instant('assets.filter.all') as string }
  ]);
  protected readonly classControl = new FormControl<string | null>(null);
  protected readonly branchControl = new FormControl<string | null>(null);
  protected readonly centerControl = new FormControl<string | null>(null);
  protected readonly statusControl = new FormControl<string | null>('activos');
  private generation = 0;

  protected readonly location = computed(() => this.view() === 'location');
  protected readonly page = computed(() => pageOf(this.pagina()));
  protected readonly status = computed(() => (this.estado() === 'anulados' || this.estado() === 'todos' ? this.estado()! : 'activos'));
  protected readonly sort = computed(() => {
    const sort = this.orden();
    return sort && SORTS.includes(sort) ? sort : this.location() ? 'location' : 'code';
  });
  private readonly classFilter = computed(() => (this.location() ? null : uuidOrNull(this.clase())));
  private readonly branchFilter = computed(() => (this.location() ? uuidOrNull(this.sucursal()) : null));
  private readonly centerFilter = computed(() => (this.location() ? uuidOrNull(this.centro()) : null));
  protected readonly filtered = computed(
    () => !!(this.q() || this.classFilter() || this.branchFilter() || this.centerFilter() || this.status() !== 'activos')
  );
  private readonly query = computed(() => ({
    sort: this.sort(),
    page: this.page(),
    size: SIZE,
    ...(this.q() ? { q: this.q()!.slice(0, 50) } : {}),
    ...(this.classFilter() ? { classId: this.classFilter()! } : {}),
    ...(this.branchFilter() ? { branchId: this.branchFilter()! } : {}),
    ...(this.centerFilter() ? { costCenterId: this.centerFilter()! } : {}),
    ...(this.status() === 'todos' ? {} : { status: [this.status() === 'anulados' ? 'ANULADO' : 'ACTIVO'] as ('ACTIVO' | 'ANULADO')[] })
  }));

  constructor() {
    effect(() => {
      this.query();
      untracked(() => void this.reload());
    });
    effect(() => {
      this.classControl.setValue(this.classFilter(), { emitEvent: false });
      this.branchControl.setValue(this.branchFilter(), { emitEvent: false });
      this.centerControl.setValue(this.centerFilter(), { emitEvent: false });
      this.statusControl.setValue(this.status(), { emitEvent: false });
    });
  }

  ngOnInit(): void {
    void this.loadClasses();
    if (this.location() && this.canReadDimensions) void this.loadPlaces();
    this.classControl.valueChanges
      .pipe(takeUntilDestroyed(this.destroy))
      .subscribe((value) => this.navigate({ clase: value, pagina: null }));
    this.branchControl.valueChanges
      .pipe(takeUntilDestroyed(this.destroy))
      .subscribe((value) => this.navigate({ sucursal: value, pagina: null }));
    this.centerControl.valueChanges
      .pipe(takeUntilDestroyed(this.destroy))
      .subscribe((value) => this.navigate({ centro: value, pagina: null }));
    this.statusControl.valueChanges
      .pipe(takeUntilDestroyed(this.destroy))
      .subscribe((value) => this.navigate({ estado: value === 'activos' ? null : value, pagina: null }));
  }

  protected count(value: number): string {
    return formatCount(value);
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  protected date(iso: string): string {
    return formatDate(iso);
  }

  protected rate(bp: number): string {
    return rateText(bp);
  }

  protected statusLabel(status: string): string {
    const key = `assets.status.${status}`;
    const text = this.translate.instant(key) as string;
    return text === key ? status : text;
  }

  /** The place heading of the location view: branch and cost centre. */
  protected placeOf(asset: FixedAssetSummary | undefined): string {
    // A pending asset (slice 19a stage 2) has no location yet.
    if (!asset?.branch || !asset.costCenter) return asset ? '—' : '';
    return `${asset.branch.code} ${asset.branch.name} · ${asset.costCenter.code} ${asset.costCenter.name}`;
  }

  protected go(path: string): void {
    void this.router.navigate(['/activos-fijos', path]);
  }

  protected search(text: string): void {
    this.navigate({ q: text === '' ? null : text.slice(0, 50), pagina: null });
  }

  protected sortBy(sort: string): void {
    this.navigate({ orden: sort === (this.location() ? 'location' : 'code') ? null : sort, pagina: null });
  }

  protected goToPage(page: number): void {
    this.navigate({ pagina: page === 1 ? null : page });
  }

  protected clearFilters(): void {
    this.navigate({ q: null, clase: null, sucursal: null, centro: null, estado: null, pagina: null });
  }

  private navigate(params: Record<string, string | number | null>): void {
    void this.router.navigate([], { queryParams: params, queryParamsHandling: 'merge' });
  }

  protected async reload(): Promise<void> {
    const generation = ++this.generation;
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      const answer = await firstValueFrom(this.api.listFixedAssets({ query: this.query() }));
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

  protected async loadClasses(): Promise<void> {
    this.classes.set({ state: 'loading' });
    try {
      const answer = await firstValueFrom(this.api.listFixedAssetClasses());
      this.classes.set({ state: 'ready', items: answer.items });
    } catch (error) {
      this.classes.set({ state: 'error', error: toApiError(error) });
    }
  }

  /** The branches and cost centres of the location view's filters (`dimension.read`): a company has tens of each. */
  private async loadPlaces(): Promise<void> {
    try {
      const [branches, centers] = await Promise.all([
        firstValueFrom(this.dim.listDimensionValues({ path: { kind: 'branches' }, query: { size: DIMENSION_SIZE } })),
        firstValueFrom(this.dim.listDimensionValues({ path: { kind: 'cost-centers' }, query: { size: DIMENSION_SIZE } }))
      ]);
      this.branchOptions.set(branches.items.map((value) => ({ value: value.id, label: `${value.code} ${value.name}` })));
      this.centerOptions.set(centers.items.map((value) => ({ value: value.id, label: `${value.code} ${value.name}` })));
    } catch {
      // Without the lists the view still works: the filters stay empty.
    }
  }
}
