import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import type { BranchRef, StockAdjustmentSummary } from '@bba/api';
import { InvApi } from '@bba/api/inv';
import { type ApiError, OriginNav, SessionStore, toApiError } from '@bba/core';
import {
  ButtonComponent,
  DateInputComponent,
  EmptyStateComponent,
  ErrorStateComponent,
  FiltersBarComponent,
  KpiTileComponent,
  ReasonComponent,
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
  formatInstant,
  formatMoney
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { debounceTime, firstValueFrom } from 'rxjs';
import { dateFilterOf } from '../openings/opening-rules';
import { AdjustmentDecisions } from './adjustment-decisions';
import {
  ADJUSTMENT_DIRECTIONS,
  ADJUSTMENT_REASONS,
  ADJUSTMENT_STATUSES,
  ADJUSTMENT_TILES,
  ADJUSTMENT_TONE,
  type AdjustmentReason,
  type AdjustmentStatus,
  type AdjustmentTile,
  adjustmentBarred,
  oneOf,
  tileOf,
  tileParams,
  tileQuery
} from './adjustment-rules';

type Load =
  | { state: 'loading' }
  | { state: 'error'; error: ApiError }
  | { state: 'ready'; items: StockAdjustmentSummary[]; hasNext: boolean; total: number };

const SIZE = 50;
const SORTS = ['number', '-number', 'requestedOn', '-requestedOn'] as const;
const DEFAULT_SORT = '-number';

/**
 * "Ajustes de inventario" (UC-INV-030): V231's four tiles (Entradas, Salidas, Autorizaciones, Historial), each with its count, as
 * filters of one table; a search over the number, the count's reference and the lines' products, the branch, reason, status and
 * date filters, and the sort by number or date, all in the URL (`?direccion=ENTRADA`, `?estado=PENDIENTE` (the control centre's and
 * "Por atender"'s link), `?q=&sucursal=&motivo=&desde=&hasta=&orden=requestedOn&pagina=2`). A row opens the adjustment (UC-INV-031).
 * "Nuevo ajuste" for `stock_adjustment.create` (UC-INV-032). On a pending row "Aprobar" and "Rechazar" for
 * `stock_adjustment.approve` (UC-INV-033, UC-INV-034), disabled with the reason for its requester (BR-APR-002); the API decides.
 * Light, like the module's other documents (UX-5).
 */
@Component({
  selector: 'bba-adjustments-page',
  imports: [
    RouterLink,
    PageHeaderComponent,
    ButtonComponent,
    KpiTileComponent,
    ReasonComponent,
    FiltersBarComponent,
    SearchComponent,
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
  providers: [AdjustmentDecisions],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-page-header [title]="'inventory.adjustments.title' | translate" [subtitle]="'inventory.adjustments.subtitle' | translate">
      <div actions>
        @if (session.can('stock_adjustment.create')) {
          <bba-button
            variant="filled"
            icon="add"
            data-testid="new-adjustment"
            [label]="'inventory.adjustments.new' | translate"
            (clicked)="create()"
          />
        }
      </div>
    </bba-page-header>

    <p class="text-secondary tiles-note">{{ 'inventory.adjustments.tilesNote' | translate }}</p>
    <ul class="tiles" data-testid="adjustment-tiles" [attr.aria-label]="'inventory.adjustments.tilesLabel' | translate">
      @for (key of tiles; track key) {
        <li>
          <bba-kpi-tile
            [attr.data-tile]="key"
            [label]="tileLabel(key) | translate"
            [value]="counts()[key] === undefined ? '…' : formatCount(counts()[key]!)"
            [caption]="'inventory.adjustments.tileCaption.' + key | translate"
            [pressed]="tile() === key"
            (toggled)="pickTile(key)"
          />
        </li>
      }
    </ul>

    <bba-filters-bar [active]="filtered()" (clear)="clearFilters()">
      <bba-search class="search" [label]="'inventory.adjustments.search' | translate" [value]="q() ?? ''" (valueChange)="search($event)" />
      <bba-select
        class="select"
        data-testid="branch-filter"
        [label]="'inventory.adjustments.branch' | translate"
        [control]="branch"
        [options]="branchOptions()"
        [emptyLabel]="'inventory.adjustments.allBranches' | translate"
      />
      <bba-select
        class="select"
        data-testid="reason-filter"
        [label]="'inventory.adjustments.reason' | translate"
        [control]="reason"
        [options]="reasonOptions"
        [emptyLabel]="'inventory.adjustments.allReasons' | translate"
      />
      <bba-select
        class="select"
        data-testid="status-filter"
        [label]="'inventory.adjustments.status' | translate"
        [control]="status"
        [options]="statusOptions"
        [emptyLabel]="'inventory.adjustments.allStatuses' | translate"
      />
      <bba-date-input class="date" [label]="'inventory.adjustments.from' | translate" [control]="from" name="desde" />
      <bba-date-input class="date" [label]="'inventory.adjustments.to' | translate" [control]="to" name="hasta" />
    </bba-filters-bar>

    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'inventory.adjustments.loading' | translate" />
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
              [title]="'inventory.adjustments.empty.' + tile() + '.title' | translate"
              [body]="'inventory.adjustments.empty.' + tile() + '.body' | translate"
            />
          }
        } @else {
          <p class="text-secondary count" data-testid="adjustment-count">
            {{
              ($any(load()).total === 1 ? 'inventory.adjustments.countOne' : 'inventory.adjustments.count')
                | translate: { count: formatCount($any(load()).total) }
            }}
          </p>
          <bba-table
            data-testid="adjustments"
            [label]="'inventory.adjustments.title' | translate"
            [sort]="sort()"
            [paged]="true"
            [page]="page()"
            [hasNext]="$any(load()).hasNext"
            (sortChange)="sortBy($event)"
            (pageChange)="goToPage($event)"
          >
            <thead>
              <tr>
                <th bba-sort-header="number" [label]="'inventory.adjustments.number' | translate"></th>
                <th bba-sort-header="requestedOn" [label]="'inventory.adjustments.date' | translate"></th>
                <th scope="col">{{ 'inventory.adjustments.branch' | translate }}</th>
                <th scope="col">{{ 'inventory.adjustments.reason' | translate }}</th>
                <th scope="col" class="num hide-xs">{{ 'inventory.adjustments.lines' | translate }}</th>
                <th scope="col">{{ 'inventory.adjustments.status' | translate }}</th>
                <th scope="col" class="hide-xs">{{ 'inventory.adjustments.requestedBy' | translate }}</th>
                @if (showValues()) {
                  <th scope="col" class="num">{{ 'inventory.adjustments.value' | translate }}</th>
                }
                @if (canDecide) {
                  <th scope="col" class="actions cell-nowrap">{{ 'inventory.adjustments.actions' | translate }}</th>
                }
              </tr>
            </thead>
            <tbody>
              @for (adjustment of $any(load()).items; track adjustment.id) {
                <tr data-testid="adjustment-row" [attr.data-number]="adjustment.number" [attr.data-status]="adjustment.status">
                  <th scope="row" class="mono cell-nowrap">
                    <a class="link" [routerLink]="['/inventario/ajustes', adjustment.id]" [state]="origin.from()">{{
                      adjustment.number
                    }}</a>
                  </th>
                  <td class="cell-nowrap">{{ date(adjustment.requestedOn) }}</td>
                  <td>
                    <span class="mono">{{ adjustment.branch.code }}</span> {{ adjustment.branch.name }}
                  </td>
                  <td data-testid="adjustment-reason">
                    {{ 'inventory.adjustmentReason.' + adjustment.reason | translate }}
                    @if (adjustment.supplier) {
                      <span class="sub text-secondary">{{ adjustment.supplier.name }}</span>
                    }
                    @if (adjustment.countReference) {
                      <span class="sub text-secondary mono">{{ adjustment.countReference }}</span>
                    }
                  </td>
                  <td class="num hide-xs">{{ formatCount(adjustment.lineCount) }}</td>
                  <td>
                    <bba-status-tag
                      data-testid="adjustment-status"
                      [tone]="tone(adjustment.status)"
                      [label]="'inventory.adjustmentStatus.' + adjustment.status | translate"
                    />
                    @if (adjustment.decidedBy) {
                      <span class="sub text-secondary" data-testid="decided">{{
                        'inventory.adjustments.decidedByAt'
                          | translate
                            : {
                                name: adjustment.decidedBy.name ?? ('inventory.adjustments.unknownUser' | translate),
                                at: adjustment.decidedAt ? instant(adjustment.decidedAt) : ''
                              }
                      }}</span>
                    }
                    @if (adjustment.status === 'RECHAZADO' && adjustment.rejectionReason) {
                      <span class="sub reason text-secondary" data-testid="rejection-reason">{{ adjustment.rejectionReason }}</span>
                    }
                  </td>
                  <td class="hide-xs" data-testid="requested-by">
                    {{ adjustment.requestedBy.name ?? ('inventory.adjustments.unknownUser' | translate) }}
                  </td>
                  @if (showValues()) {
                    <td class="num cell-nowrap" data-testid="adjustment-value">
                      @if (adjustment.valueIn) {
                        <span class="sub">{{ 'inventory.adjustments.valueIn' | translate: { value: money(adjustment.valueIn) } }}</span>
                      }
                      @if (adjustment.valueOut) {
                        <span class="sub">{{ 'inventory.adjustments.valueOut' | translate: { value: money(adjustment.valueOut) } }}</span>
                      }
                      @if (!adjustment.valueIn && !adjustment.valueOut) {
                        <span class="text-secondary">—</span>
                      }
                    </td>
                  }
                  @if (canDecide) {
                    <td class="actions">
                      @if (adjustment.status === 'PENDIENTE') {
                        <span class="row-actions">
                          <bba-button
                            variant="outlined"
                            size="sm"
                            icon="check"
                            data-testid="approve"
                            [label]="'inventory.adjustments.approve' | translate"
                            [disabled]="!!barred(adjustment) || (decisions.acting() !== null && decisions.acting() !== adjustment.id)"
                            [loading]="decisions.acting() === adjustment.id"
                            (clicked)="approve(adjustment)"
                          />
                          <bba-button
                            variant="outlined"
                            tone="warn"
                            size="sm"
                            icon="close"
                            data-testid="reject"
                            [label]="'inventory.adjustments.reject' | translate"
                            [disabled]="!!barred(adjustment) || decisions.acting() !== null"
                            (clicked)="reject(adjustment)"
                          />
                        </span>
                        @if (barred(adjustment)) {
                          <bba-reason data-testid="barred" text="inventory.adjustments.barred" />
                        }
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
  `,
  styles: `
    @use 'breakpoints' as bp;
    :host {
      display: flex;
      flex-direction: column;
      gap: var(--space-4);
    }
    .tiles-note {
      margin: 0;
    }
    .tiles {
      display: grid;
      grid-template-columns: repeat(4, minmax(0, 1fr));
      gap: var(--space-3);
      margin: 0;
      padding: 0;
      list-style: none;
      @include bp.down(sm) {
        grid-template-columns: repeat(2, minmax(0, 1fr));
      }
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
    .date {
      flex: 0 0 10rem;
      @include bp.down(xs) {
        flex: 1 1 8rem;
      }
    }
    .count {
      margin: 0;
    }
    .sub {
      display: block;
      font-size: var(--font-size-caption);
    }
    .reason {
      margin-top: var(--space-1);
      max-width: 16rem;
      overflow-wrap: anywhere;
    }
    // Stacked, so the column stays narrow enough for the row to fit the page at desktop widths.
    // The decision column keeps its width: "Aprobar"/"Rechazar" and the reason beside them were cut at 1280 (INVENTORY-04).
    .actions {
      min-inline-size: 11rem;
    }
    .row-actions {
      display: inline-flex;
      flex-direction: column;
      align-items: stretch;
      gap: var(--space-1);
    }
  `
})
export class AdjustmentsPage implements OnInit {
  readonly q = input<string | undefined>();
  readonly estado = input<string | undefined>();
  readonly direccion = input<string | undefined>();
  readonly sucursal = input<string | undefined>();
  readonly motivo = input<string | undefined>();
  readonly desde = input<string | undefined>();
  readonly hasta = input<string | undefined>();
  readonly orden = input<string | undefined>();
  readonly pagina = input<string | undefined>();

  private readonly api = inject(InvApi);
  private readonly translate = inject(TranslateService);
  private readonly router = inject(Router);
  protected readonly origin = inject(OriginNav);
  private readonly destroy = inject(DestroyRef);
  protected readonly decisions = inject(AdjustmentDecisions);
  protected readonly session = inject(SessionStore);

  protected readonly tiles = ADJUSTMENT_TILES;

  /** The third tile reads "Por aprobar" for who may approve and "En espera de aprobación" for who may only follow (INVENTORY-05). */
  protected tileLabel(key: AdjustmentTile): string {
    return key === 'autorizaciones' && !this.canDecide
      ? 'inventory.adjustments.tile.autorizacionesWaiting'
      : `inventory.adjustments.tile.${key}`;
  }
  protected readonly canDecide = this.session.can('stock_adjustment.approve');
  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly counts = signal<Partial<Record<AdjustmentTile, number>>>({});
  protected readonly branches = signal<BranchRef[]>([]);
  protected readonly branch = new FormControl<string | null>(null);
  protected readonly reason = new FormControl<string | null>(null);
  protected readonly status = new FormControl<string | null>(null);
  protected readonly from = new FormControl('', { nonNullable: true });
  protected readonly to = new FormControl('', { nonNullable: true });
  protected readonly reasonOptions: SelectOption[] = ADJUSTMENT_REASONS.map((value) => ({
    value,
    label: this.translate.instant(`inventory.adjustmentReason.${value}`) as string
  }));
  protected readonly statusOptions: SelectOption[] = ADJUSTMENT_STATUSES.map((value) => ({
    value,
    label: this.translate.instant(`inventory.adjustmentStatus.${value}`) as string
  }));
  protected readonly branchOptions = computed<SelectOption[]>(() =>
    this.branches().map((branch) => ({ value: branch.id, label: `${branch.code} ${branch.name}` }))
  );
  protected readonly formatCount = formatCount;
  private readonly me = computed(() => this.session.me()?.user.id ?? null);
  private generation = 0;

  protected readonly sort = computed(() => ((SORTS as readonly string[]).includes(this.orden() ?? '') ? this.orden()! : DEFAULT_SORT));
  protected readonly page = computed(() => Math.max(1, Number(this.pagina()) || 1));
  private readonly statusFilter = computed(() => oneOf<AdjustmentStatus>(ADJUSTMENT_STATUSES, this.estado()));
  private readonly directionFilter = computed(() => oneOf(ADJUSTMENT_DIRECTIONS, this.direccion()));
  private readonly reasonFilter = computed(() => oneOf<AdjustmentReason>(ADJUSTMENT_REASONS, this.motivo()));
  private readonly branchFilter = computed(() => (/^[0-9a-f-]{36}$/i.test(this.sucursal() ?? '') ? this.sucursal()! : null));
  private readonly fromFilter = computed(() => dateFilterOf(this.desde()));
  private readonly toFilter = computed(() => dateFilterOf(this.hasta()));
  protected readonly tile = computed(() => tileOf({ estado: this.statusFilter(), direccion: this.directionFilter() }));
  /** Filters beyond the tile's own: the history alone, or a tile pressed, is not a filtered list. */
  protected readonly filtered = computed(() => {
    const ownStatus = this.tile() === 'autorizaciones' ? null : this.statusFilter();
    return !!(this.q() || ownStatus || this.reasonFilter() || this.branchFilter() || this.fromFilter() || this.toFilter());
  });
  /** The value column only when some row carries a value the user may see (BR-INV-030). */
  protected readonly showValues = computed(() => {
    const load = this.load();
    return load.state === 'ready' && load.items.some((item) => !!item.valueIn || !!item.valueOut);
  });

  constructor() {
    effect(() => {
      this.q();
      this.statusFilter();
      this.directionFilter();
      this.reasonFilter();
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
    this.reason.setValue(this.reasonFilter(), { emitEvent: false });
    this.branch.setValue(this.branchFilter(), { emitEvent: false });
    this.from.setValue(this.fromFilter() ?? '', { emitEvent: false });
    this.to.setValue(this.toFilter() ?? '', { emitEvent: false });
    this.status.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => this.navigate({ estado: value, pagina: null }));
    this.reason.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => this.navigate({ motivo: value, pagina: null }));
    this.branch.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => this.navigate({ sucursal: value, pagina: null }));
    this.from.valueChanges.pipe(debounceTime(150), takeUntilDestroyed(this.destroy)).subscribe((value) => this.dateChanged('desde', value));
    this.to.valueChanges.pipe(debounceTime(150), takeUntilDestroyed(this.destroy)).subscribe((value) => this.dateChanged('hasta', value));
    void this.loadBranches();
    void this.loadCounts();
  }

  private dateChanged(name: 'desde' | 'hasta', value: string): void {
    if (value === '' || dateFilterOf(value)) this.navigate({ [name]: value === '' ? null : value, pagina: null });
  }

  protected tone(status: AdjustmentStatus) {
    return ADJUSTMENT_TONE[status] ?? 'neutral';
  }

  protected barred(adjustment: StockAdjustmentSummary): string | null {
    return adjustmentBarred(adjustment, this.me());
  }

  protected date(iso: string): string {
    return formatDate(iso);
  }

  protected instant(iso: string): string {
    return formatInstant(iso);
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  /** A tile sets its own filters and clears the other tile filter; the status select follows. */
  protected pickTile(tile: AdjustmentTile): void {
    const params = tileParams(tile);
    this.status.setValue(params.estado, { emitEvent: false });
    this.navigate({ estado: params.estado, direccion: params.direccion, pagina: null });
  }

  protected search(text: string): void {
    this.navigate({ q: text === '' ? null : text.slice(0, 50), pagina: null });
  }

  protected sortBy(sort: string): void {
    this.navigate({ orden: sort === DEFAULT_SORT ? null : sort, pagina: null });
  }

  protected goToPage(page: number): void {
    this.navigate({ pagina: page === 1 ? null : page });
  }

  /** Clears the filters beyond the tile: the tile pressed stays. */
  protected clearFilters(): void {
    const keep = tileParams(this.tile());
    this.status.setValue(keep.estado, { emitEvent: false });
    this.reason.setValue(null, { emitEvent: false });
    this.branch.setValue(null, { emitEvent: false });
    this.from.setValue('', { emitEvent: false });
    this.to.setValue('', { emitEvent: false });
    this.navigate({ q: null, estado: keep.estado, motivo: null, sucursal: null, desde: null, hasta: null, pagina: null });
  }

  protected create(): void {
    void this.router.navigate(['/inventario/ajustes/nuevo']);
  }

  /** UC-INV-033: the adjustment's lines are read first (the list has none), then the approval's dialog. */
  protected async approve(adjustment: StockAdjustmentSummary): Promise<void> {
    if (await this.decisions.approve(adjustment.id)) await this.refresh();
  }

  /** UC-INV-034: a required reason, then the request inside the confirmation. */
  protected async reject(adjustment: StockAdjustmentSummary): Promise<void> {
    await this.decisions.reject(adjustment);
    await this.refresh();
  }

  private async refresh(): Promise<void> {
    await Promise.all([this.reload(), this.loadCounts()]);
  }

  private navigate(params: Record<string, string | number | null>): void {
    void this.router.navigate([], { queryParams: params, queryParamsHandling: 'merge' });
  }

  /** The branch filter's choices from the stock answer (UC-INV-006); without `stock.read` the filter offers only "Todas". */
  private async loadBranches(): Promise<void> {
    if (!this.session.can('stock.read')) return;
    try {
      this.branches.set((await firstValueFrom(this.api.getStock({ query: { size: 1 } }))).branches);
    } catch {
      // The list still works without the filter's choices.
    }
  }

  /** Each tile's count is the `total` of the list with its own filter and one row (UC-INV-030, "Counts"). */
  private async loadCounts(): Promise<void> {
    await Promise.all(
      ADJUSTMENT_TILES.map(async (tile) => {
        try {
          const answer = await firstValueFrom(this.api.listStockAdjustments({ query: { ...tileQuery(tile), size: 1 } }));
          this.counts.update((counts) => ({ ...counts, [tile]: answer.page.total ?? 0 }));
        } catch {
          // The list shows its own error state; a tile without a count shows "…".
        }
      })
    );
  }

  protected async reload(): Promise<void> {
    const generation = ++this.generation;
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    const status = this.statusFilter();
    const direction = this.directionFilter();
    const reason = this.reasonFilter();
    const branch = this.branchFilter();
    const from = this.fromFilter();
    const to = this.toFilter();
    try {
      const answer = await firstValueFrom(
        this.api.listStockAdjustments({
          query: {
            ...(this.q() ? { q: this.q()!.slice(0, 50) } : {}),
            ...(status ? { status: [status] } : {}),
            ...(direction ? { direction } : {}),
            ...(reason ? { reason: [reason] } : {}),
            ...(branch ? { branchId: branch } : {}),
            ...(from ? { from } : {}),
            ...(to ? { to } : {}),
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
