import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { MatDialog } from '@angular/material/dialog';
import { Router, RouterLink } from '@angular/router';
import type { SupplierResponse } from '@bba/api';
import { SupApi } from '@bba/api/sup';
import { type ApiError, OriginNav, SessionStore, toApiError } from '@bba/core';
import {
  ReasonComponent,
  ButtonComponent,
  EmptyStateComponent,
  ErrorStateComponent,
  FiltersBarComponent,
  KpiTileComponent,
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
import { SupplierDialog, type SupplierDialogData } from './supplier-dialog';
import { ORIGINS, STATUSES, STATUS_TONE, type SupplierOrigin, type SupplierStatus } from './supplier-rules';

type Load =
  | { state: 'loading' }
  | { state: 'error'; error: ApiError }
  | { state: 'ready'; items: SupplierResponse[]; hasNext: boolean; total: number; payables: number | null };

/** The five tiles: a key, the statuses it counts (none: every supplier). */
const TILES: readonly { key: string; statuses: readonly SupplierStatus[] }[] = [
  { key: 'all', statuses: [] },
  { key: 'ACTIVO', statuses: ['ACTIVO'] },
  { key: 'PENDIENTE_VALIDACION', statuses: ['PENDIENTE_VALIDACION'] },
  { key: 'PENDIENTE_APROBACION', statuses: ['PENDIENTE_APROBACION'] },
  { key: 'STOPPED', statuses: ['INACTIVO', 'BLOQUEADO'] }
];

const SIZE = 50;
const SORTS = ['code', '-code', 'legalName', '-legalName'] as const;

/**
 * "Proveedores" (UC-SUP-001): the tiles count by status and filter the list when pressed; search by code, names, NIT or products;
 * a status filter and, since slice T-SUP, the origin ("Locales", "Del exterior", `?origen=EXTERIOR`; UC-SUP-001 A4); code order by
 * default, sortable by name. All in the URL (`?q=&estado=ACTIVO&orden=legalName&pagina=2`; the
 * "stopped" tile is `estado=STOPPED`). "Nuevo proveedor" for who may request one (UC-SUP-003); a row opens the supplier. "Saldo CxP"
 * (the company's payables as a tile, each supplier's as a column) shows only when the API answers it: it decides who may see it
 * (UC-SUP-001 A3).
 */
@Component({
  selector: 'bba-suppliers-page',
  imports: [
    ReasonComponent,
    RouterLink,
    PageHeaderComponent,
    ButtonComponent,
    FiltersBarComponent,
    SearchComponent,
    SelectComponent,
    KpiTileComponent,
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
    <bba-page-header [title]="'partners.list.title' | translate" [subtitle]="'partners.list.subtitle' | translate">
      <div actions>
        <bba-button
          variant="outlined"
          icon="fact_check"
          data-testid="open-approvals"
          [label]="'partners.list.approvals' | translate"
          (clicked)="openApprovals()"
        />
        @if (session.can('supplier.create')) {
          <bba-button
            variant="filled"
            icon="add"
            data-testid="new-supplier"
            [label]="'partners.list.new' | translate"
            (clicked)="create()"
          />
        }
      </div>
    </bba-page-header>

    <ul class="tiles" data-testid="supplier-tiles" [attr.aria-label]="'partners.list.tiles' | translate">
      @for (tile of tiles; track tile.key) {
        <li>
          <bba-kpi-tile
            [attr.data-tile]="tile.key"
            [label]="'partners.list.tile.' + tile.key | translate"
            [value]="counts()[tile.key] === undefined ? '…' : formatCount(counts()[tile.key]!)"
            [pressed]="statusFilter() === tile.key || (tile.key === 'all' && statusFilter() === null)"
            (toggled)="pickTile(tile.key)"
          />
        </li>
      }
      @if (payablesTotal() !== null) {
        <li class="wide">
          <bba-kpi-tile
            data-tile="payables"
            data-testid="payables-tile"
            [label]="'partners.list.tile.payables' | translate"
            [value]="'Q ' + formatMoney(payablesTotal()!)"
          />
        </li>
      }
    </ul>

    <bba-filters-bar [active]="filtered()" (clear)="clearFilters()">
      <bba-search class="search" [label]="'partners.list.search' | translate" [value]="q() ?? ''" (valueChange)="search($event)" />
      <bba-select
        class="status"
        [label]="'partners.list.status' | translate"
        [control]="status"
        [options]="statusOptions"
        [emptyLabel]="'partners.list.allStatuses' | translate"
      />
      <bba-select
        class="status"
        data-testid="origin-filter"
        [label]="'partners.list.origin' | translate"
        [control]="origin"
        [options]="originOptions"
        [emptyLabel]="'partners.list.allOrigins' | translate"
      />
    </bba-filters-bar>

    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'partners.list.loading' | translate" />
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
              icon="local_shipping"
              [title]="'partners.list.emptyTitle' | translate"
              [body]="'partners.list.emptyBody' | translate"
            />
          }
        } @else {
          <p class="text-secondary count" data-testid="supplier-count">
            {{
              (filtered() ? 'partners.list.countFiltered' : 'partners.list.count') | translate: { count: formatCount($any(load()).total) }
            }}
          </p>
          <bba-table
            data-testid="suppliers"
            [label]="'partners.list.title' | translate"
            [sort]="sort()"
            [paged]="true"
            [page]="page()"
            [hasNext]="$any(load()).hasNext"
            (sortChange)="sortBy($event)"
            (pageChange)="goToPage($event)"
          >
            <thead>
              <tr>
                <th bba-sort-header="code" [label]="'partners.list.code' | translate"></th>
                <th bba-sort-header="legalName" [label]="'partners.list.supplier' | translate"></th>
                <th scope="col">{{ 'partners.list.nit' | translate }}</th>
                <th scope="col" class="products">{{ 'partners.list.products' | translate }}</th>
                @if (showBalances()) {
                  <th scope="col" class="num">{{ 'partners.list.payables' | translate }}</th>
                }
                <th scope="col">{{ 'partners.list.status' | translate }}</th>
              </tr>
            </thead>
            <tbody>
              @for (supplier of $any(load()).items; track supplier.id) {
                <tr [attr.data-code]="supplier.code">
                  <td class="mono">{{ supplier.code }}</td>
                  <th scope="row">
                    <a
                      class="link name"
                      data-testid="supplier-link"
                      [routerLink]="['/socios/proveedores', supplier.id]"
                      [state]="nav.from()"
                      >{{ supplier.legalName }}</a
                    >
                    @if (supplier.tradeName) {
                      <span class="trade text-secondary">{{ supplier.tradeName }}</span>
                    }
                  </th>
                  <td class="mono">{{ supplier.nit ?? supplier.country + ' ' + supplier.foreignTaxId }}</td>
                  <td class="products">{{ supplier.products ?? '—' }}</td>
                  @if (showBalances()) {
                    <td class="num cell-nowrap" data-testid="supplier-payables">
                      {{ supplier.payablesBalance == null ? '—' : formatMoney(supplier.payablesBalance) }}
                    </td>
                  }
                  <td>
                    <bba-status-tag
                      data-testid="supplier-status"
                      [tone]="tone(supplier.status)"
                      [label]="'partners.status.' + supplier.status | translate"
                    />
                    @if (supplier.barred; as bar) {
                      <bba-reason class="barred" data-testid="barred" [text]="'partners.barred.' + bar.role" />
                    }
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
    .tiles {
      display: grid;
      /* Three tiles a row beside the menu, all six from xl, two on a phone with the money figure across both, so it keeps to one line. */
      grid-template-columns: repeat(3, minmax(0, 1fr));
      gap: var(--space-3);
      margin: 0;
      padding: 0;
      list-style: none;
      @include bp.up(xl) {
        grid-template-columns: repeat(6, minmax(0, 1fr));
      }
      @include bp.down(xs) {
        grid-template-columns: repeat(2, minmax(0, 1fr));
      }
    }
    .wide {
      @include bp.down(xs) {
        grid-column: 1 / -1;
      }
    }
    .search {
      flex: 1 1 16rem;
    }
    .status {
      flex: 0 0 14rem;
      @include bp.down(xs) {
        flex: 1 1 100%;
      }
    }
    .name,
    .trade {
      display: block;
    }
    .name {
      font-weight: var(--font-weight-semibold);
    }
    .trade {
      font-weight: var(--font-weight-regular);
      font-size: var(--font-size-caption);
    }
    .products {
      @include bp.down(sm) {
        display: none;
      }
    }
    .count {
      margin: 0;
    }
  `
})
export class SuppliersPage implements OnInit {
  readonly q = input<string | undefined>();
  readonly estado = input<string | undefined>();
  readonly origen = input<string | undefined>();
  readonly orden = input<string | undefined>();
  readonly pagina = input<string | undefined>();

  private readonly api = inject(SupApi);
  private readonly dialog = inject(MatDialog);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  private readonly router = inject(Router);
  protected readonly nav = inject(OriginNav);
  private readonly destroy = inject(DestroyRef);
  protected readonly session = inject(SessionStore);

  protected readonly tiles = TILES;
  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly counts = signal<Record<string, number | undefined>>({});
  protected readonly status = new FormControl<string | null>(null);
  protected readonly statusOptions: SelectOption[] = STATUSES.map((value) => ({
    value,
    label: this.translate.instant(`partners.status.${value}`) as string
  }));
  protected readonly origin = new FormControl<string | null>(null);
  protected readonly originOptions: SelectOption[] = ORIGINS.map((value) => ({
    value,
    label: this.translate.instant(`partners.list.origins.${value}`) as string
  }));
  protected readonly formatCount = formatCount;
  protected readonly formatMoney = formatMoney;
  /** The company's payables (UC-SUP-001 A3): null while unknown or when the API does not show them to this user. */
  protected readonly payablesTotal = signal<number | null>(null);
  protected readonly showBalances = computed(() => {
    const load = this.load();
    return load.state === 'ready' && load.payables !== null;
  });
  private generation = 0;

  protected readonly sort = computed(() => ((SORTS as readonly string[]).includes(this.orden() ?? '') ? this.orden()! : 'code'));
  protected readonly page = computed(() => Math.max(1, Number(this.pagina()) || 1));
  protected readonly statusFilter = computed(() => {
    const value = this.estado() ?? '';
    return (STATUSES as readonly string[]).includes(value) || value === 'STOPPED' ? value : null;
  });
  protected readonly originFilter = computed(() => {
    const value = this.origen() ?? '';
    return (ORIGINS as readonly string[]).includes(value) ? (value as SupplierOrigin) : null;
  });
  protected readonly filtered = computed(() => !!(this.q() || this.statusFilter() || this.originFilter()));

  constructor() {
    effect(() => {
      this.q();
      this.statusFilter();
      this.originFilter();
      this.sort();
      this.page();
      untracked(() => void this.reload());
    });
  }

  ngOnInit(): void {
    this.status.setValue(this.statusFilter() === 'STOPPED' ? null : this.statusFilter(), { emitEvent: false });
    this.status.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => this.navigate({ estado: value, pagina: null }));
    this.origin.setValue(this.originFilter(), { emitEvent: false });
    this.origin.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => this.navigate({ origen: value, pagina: null }));
    void this.loadCounts();
  }

  protected tone(status: SupplierStatus) {
    return STATUS_TONE[status];
  }

  protected pickTile(key: string): void {
    const estado = key === 'all' || this.statusFilter() === key ? null : key;
    this.status.setValue(estado === 'STOPPED' ? null : estado, { emitEvent: false });
    this.navigate({ estado, pagina: null });
  }

  protected search(text: string): void {
    this.navigate({ q: text === '' ? null : text, pagina: null });
  }

  protected sortBy(sort: string): void {
    this.navigate({ orden: sort === 'code' ? null : sort, pagina: null });
  }

  protected goToPage(page: number): void {
    this.navigate({ pagina: page === 1 ? null : page });
  }

  protected clearFilters(): void {
    this.status.setValue(null, { emitEvent: false });
    this.origin.setValue(null, { emitEvent: false });
    this.navigate({ q: null, estado: null, origen: null, pagina: null });
  }

  protected openApprovals(): void {
    void this.router.navigate(['/socios/proveedores/aprobaciones']);
  }

  /** UC-SUP-003: the new supplier opens on its page. */
  protected async create(): Promise<void> {
    const data: SupplierDialogData = { supplier: null };
    const saved = await firstValueFrom(
      this.dialog
        .open<SupplierDialog, SupplierDialogData, SupplierResponse>(SupplierDialog, {
          ...dialogSize('lg'),
          data,
          autoFocus: 'first-tabbable'
        })
        .afterClosed()
    );
    if (!saved) return;
    this.toast.success('partners.dialog.created');
    void this.nav.open(`/socios/proveedores/${saved.id}`);
  }

  private navigate(params: Record<string, string | number | null>): void {
    void this.router.navigate([], { queryParams: params, queryParamsHandling: 'merge' });
  }

  private statusesOf(key: string | null): SupplierStatus[] {
    if (key === null) return [];
    return [...(TILES.find((tile) => tile.key === key)?.statuses ?? [key as SupplierStatus])];
  }

  /** Each tile is the `total` of the list with its statuses and one row (UC-SUP-001, "Counts"). */
  private async loadCounts(): Promise<void> {
    await Promise.all(
      TILES.map(async (tile) => {
        try {
          const answer = await firstValueFrom(
            this.api.listSuppliers({ query: { ...(tile.statuses.length ? { status: [...tile.statuses] } : {}), size: 1 } })
          );
          this.counts.update((counts) => ({ ...counts, [tile.key]: answer.page.total ?? 0 }));
          // Every answer carries the company's total, whatever its filter: the first tile's is enough.
          if (tile.key === 'all') this.payablesTotal.set(answer.payablesTotal ?? null);
        } catch {
          // The list shows its own error state; a tile without a count shows "…".
        }
      })
    );
  }

  protected async reload(): Promise<void> {
    const generation = ++this.generation;
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    const statuses = this.statusesOf(this.statusFilter());
    try {
      const answer = await firstValueFrom(
        this.api.listSuppliers({
          query: {
            ...(this.q() ? { q: this.q() } : {}),
            ...(statuses.length ? { status: statuses } : {}),
            ...(this.originFilter() ? { origin: this.originFilter()! } : {}),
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
          total: answer.page.total ?? answer.items.length,
          payables: answer.payablesTotal ?? null
        });
    } catch (error) {
      if (generation === this.generation) this.load.set({ state: 'error', error: toApiError(error) });
    }
  }
}
