import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import type { BranchRef, StockOpeningSummary } from '@bba/api';
import { InvApi } from '@bba/api/inv';
import { type ApiError, OriginNav, SessionStore, toApiError } from '@bba/core';
import {
  ButtonComponent,
  DateInputComponent,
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
  formatDate,
  formatMoney
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { debounceTime, firstValueFrom } from 'rxjs';
import { OPENING_STATUSES, OPENING_TONE, type OpeningStatus, dateFilterOf } from './opening-rules';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; items: StockOpeningSummary[]; hasNext: boolean };

const SIZE = 50;
const SORTS = ['cutDate', '-cutDate', 'number', '-number'] as const;
const DEFAULT_SORT = '-cutDate';
/** The API's default (UC-INV-019): newest cut date first, then the number. */
const API_DEFAULT = '-cutDate,-number';

/**
 * "Carga inicial" (UC-INV-019): the company's opening loads, newest cut date first, with the branch, status and cut-date filters and the sort
 * by cut date or number, all in the URL (`?sucursal=<id>&estado=ANULADA&desde=&hasta=&orden=number&pagina=2`). A row opens the load (UC-INV-020).
 * "Nueva carga" for who may record one (UC-INV-021). The branches come from the stock answer (UC-INV-006), as the transfers take
 * them: a logistics manager holds no `dimension.read`.
 */
@Component({
  selector: 'bba-openings-page',
  imports: [
    RouterLink,
    PageHeaderComponent,
    ButtonComponent,
    FiltersBarComponent,
    SelectComponent,
    DateInputComponent,
    TableComponent,
    SortHeaderComponent,
    StatusTagComponent,
    SpinnerComponent,
    ErrorStateComponent,
    EmptyStateComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-page-header [title]="'inventory.openings.title' | translate" [subtitle]="'inventory.openings.subtitle' | translate">
      <div actions>
        @if (session.can('stock_opening.create')) {
          <bba-button
            variant="filled"
            icon="add"
            data-testid="new-opening"
            [label]="'inventory.openings.new' | translate"
            (clicked)="create()"
          />
        }
      </div>
    </bba-page-header>

    <bba-filters-bar [active]="filtered()" (clear)="clearFilters()">
      <bba-select
        class="select"
        data-testid="branch-filter"
        [label]="'inventory.openings.branch' | translate"
        [control]="branch"
        [options]="branchOptions()"
        [emptyLabel]="'inventory.openings.allBranches' | translate"
      />
      <bba-select
        class="select"
        data-testid="status-filter"
        [label]="'inventory.openings.status' | translate"
        [control]="status"
        [options]="statusOptions"
        [emptyLabel]="'inventory.openings.allStatuses' | translate"
      />
      <bba-date-input class="date" [label]="'inventory.openings.from' | translate" [control]="from" name="desde" />
      <bba-date-input class="date" [label]="'inventory.openings.to' | translate" [control]="to" name="hasta" />
    </bba-filters-bar>

    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'inventory.openings.loading' | translate" />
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
              icon="inventory"
              [title]="'inventory.openings.emptyTitle' | translate"
              [body]="'inventory.openings.emptyBody' | translate"
            />
          }
        } @else {
          <bba-table
            data-testid="openings"
            [label]="'inventory.openings.title' | translate"
            [sort]="sort()"
            [paged]="true"
            [page]="page()"
            [hasNext]="$any(load()).hasNext"
            (sortChange)="sortBy($event)"
            (pageChange)="goToPage($event)"
          >
            <thead>
              <tr>
                <th bba-sort-header="number" [label]="'inventory.openings.number' | translate"></th>
                <th bba-sort-header="cutDate" [label]="'inventory.openings.cutDate' | translate"></th>
                <th scope="col">{{ 'inventory.openings.branch' | translate }}</th>
                <th scope="col" class="hide-xs">{{ 'inventory.openings.counterAccount' | translate }}</th>
                <th scope="col" class="num hide-xs">{{ 'inventory.openings.lines' | translate }}</th>
                <th scope="col" class="num">{{ 'inventory.openings.total' | translate }}</th>
                <th scope="col">{{ 'inventory.openings.status' | translate }}</th>
              </tr>
            </thead>
            <tbody>
              @for (opening of $any(load()).items; track opening.id) {
                <tr data-testid="opening-row" [attr.data-number]="opening.number" [attr.data-status]="opening.status">
                  <th scope="row" class="mono cell-nowrap">
                    <a class="link" [routerLink]="['/inventario/carga-inicial', opening.id]" [state]="origin.from()">{{
                      opening.number
                    }}</a>
                  </th>
                  <td class="cell-nowrap">{{ date(opening.cutDate) }}</td>
                  <td>
                    <span class="mono">{{ opening.branch.code }}</span> {{ opening.branch.name }}
                  </td>
                  <td class="hide-xs">
                    <span class="mono">{{ opening.counterAccount.code }}</span> {{ opening.counterAccount.name }}
                  </td>
                  <td class="num hide-xs">{{ count(opening.lineCount) }}</td>
                  <td class="num cell-nowrap" data-testid="opening-total">{{ money(opening.total) }}</td>
                  <td>
                    <bba-status-tag [tone]="tone(opening.status)" [label]="'inventory.openingStatus.' + opening.status | translate" />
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
    .select {
      flex: 0 0 14rem;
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
  `
})
export class OpeningsPage implements OnInit {
  readonly sucursal = input<string | undefined>();
  readonly estado = input<string | undefined>();
  readonly desde = input<string | undefined>();
  readonly hasta = input<string | undefined>();
  readonly orden = input<string | undefined>();
  readonly pagina = input<string | undefined>();

  private readonly api = inject(InvApi);
  private readonly translate = inject(TranslateService);
  private readonly router = inject(Router);
  protected readonly origin = inject(OriginNav);
  private readonly destroy = inject(DestroyRef);
  protected readonly session = inject(SessionStore);

  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly branches = signal<BranchRef[]>([]);
  protected readonly branch = new FormControl<string | null>(null);
  protected readonly status = new FormControl<string | null>(null);
  protected readonly from = new FormControl('', { nonNullable: true });
  protected readonly to = new FormControl('', { nonNullable: true });
  protected readonly statusOptions: SelectOption[] = OPENING_STATUSES.map((value) => ({
    value,
    label: this.translate.instant(`inventory.openingStatus.${value}`) as string
  }));
  protected readonly branchOptions = computed<SelectOption[]>(() =>
    this.branches().map((branch) => ({ value: branch.id, label: `${branch.code} ${branch.name}` }))
  );
  private generation = 0;

  protected readonly sort = computed(() => ((SORTS as readonly string[]).includes(this.orden() ?? '') ? this.orden()! : DEFAULT_SORT));
  protected readonly page = computed(() => Math.max(1, Number(this.pagina()) || 1));
  private readonly statusFilter = computed(() =>
    (OPENING_STATUSES as readonly string[]).includes(this.estado() ?? '') ? (this.estado() as OpeningStatus) : null
  );
  private readonly branchFilter = computed(() => (/^[0-9a-f-]{36}$/i.test(this.sucursal() ?? '') ? this.sucursal()! : null));
  private readonly fromFilter = computed(() => dateFilterOf(this.desde()));
  private readonly toFilter = computed(() => dateFilterOf(this.hasta()));
  protected readonly filtered = computed(() => !!(this.statusFilter() || this.branchFilter() || this.fromFilter() || this.toFilter()));

  constructor() {
    effect(() => {
      this.statusFilter();
      this.branchFilter();
      this.fromFilter();
      this.toFilter();
      this.sort();
      this.page();
      untracked(() => void this.reload());
    });
  }

  ngOnInit(): void {
    this.status.setValue(this.statusFilter(), { emitEvent: false });
    this.branch.setValue(this.branchFilter(), { emitEvent: false });
    this.from.setValue(this.fromFilter() ?? '', { emitEvent: false });
    this.to.setValue(this.toFilter() ?? '', { emitEvent: false });
    this.status.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => this.navigate({ estado: value, pagina: null }));
    this.branch.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => this.navigate({ sucursal: value, pagina: null }));
    this.from.valueChanges.pipe(debounceTime(150), takeUntilDestroyed(this.destroy)).subscribe((value) => this.dateChanged('desde', value));
    this.to.valueChanges.pipe(debounceTime(150), takeUntilDestroyed(this.destroy)).subscribe((value) => this.dateChanged('hasta', value));
    void this.loadBranches();
  }

  private dateChanged(name: 'desde' | 'hasta', value: string): void {
    if (value === '' || dateFilterOf(value)) this.navigate({ [name]: value === '' ? null : value, pagina: null });
  }

  protected tone(status: OpeningStatus) {
    return OPENING_TONE[status] ?? 'neutral';
  }

  protected date(iso: string): string {
    return formatDate(iso);
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  protected count(value: number): string {
    return formatCount(value);
  }

  protected create(): void {
    void this.router.navigate(['/inventario/carga-inicial/nueva']);
  }

  protected sortBy(sort: string): void {
    this.navigate({ orden: sort === DEFAULT_SORT ? null : sort, pagina: null });
  }

  protected goToPage(page: number): void {
    this.navigate({ pagina: page === 1 ? null : page });
  }

  protected clearFilters(): void {
    this.status.setValue(null, { emitEvent: false });
    this.branch.setValue(null, { emitEvent: false });
    this.from.setValue('', { emitEvent: false });
    this.to.setValue('', { emitEvent: false });
    this.navigate({ estado: null, sucursal: null, desde: null, hasta: null, pagina: null });
  }

  private navigate(params: Record<string, string | number | null>): void {
    void this.router.navigate([], { queryParams: params, queryParamsHandling: 'merge' });
  }

  /** The branch filter's choices; without `stock.read` the filter offers only "Todas". */
  private async loadBranches(): Promise<void> {
    if (!this.session.can('stock.read')) return;
    try {
      this.branches.set((await firstValueFrom(this.api.getStock({ query: { size: 1 } }))).branches);
    } catch {
      // The list still works without the filter's choices.
    }
  }

  protected async reload(): Promise<void> {
    const generation = ++this.generation;
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    const status = this.statusFilter();
    const branch = this.branchFilter();
    const from = this.fromFilter();
    const to = this.toFilter();
    // The number is the API's tiebreaker in the first key's direction; a sort by cut date sends its default pair.
    const sort = this.sort() === DEFAULT_SORT ? API_DEFAULT : this.sort();
    try {
      const answer = await firstValueFrom(
        this.api.listStockOpenings({
          query: {
            ...(status ? { status: [status] } : {}),
            ...(branch ? { branchId: branch } : {}),
            ...(from ? { from } : {}),
            ...(to ? { to } : {}),
            sort,
            page: this.page(),
            size: SIZE
          }
        })
      );
      if (generation === this.generation) this.load.set({ state: 'ready', items: answer.items, hasNext: answer.page.hasNext });
    } catch (error) {
      if (generation === this.generation) this.load.set({ state: 'error', error: toApiError(error) });
    }
  }
}
