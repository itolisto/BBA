import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import type { DteBatchResponse } from '@bba/api';
import { IntApi } from '@bba/api/int';
import { type ApiError, OriginNav, SessionStore, toApiError } from '@bba/core';
import {
  ButtonComponent,
  DateInputComponent,
  EmptyStateComponent,
  ErrorStateComponent,
  FiltersBarComponent,
  InfoTipComponent,
  PageHeaderComponent,
  SearchComponent,
  SortHeaderComponent,
  SpinnerComponent,
  TableComponent,
  formatCount,
  formatDate,
  formatInstant,
  formatMoney
} from '@bba/ui';
import { TranslatePipe } from '@ngx-translate/core';
import { debounceTime, firstValueFrom } from 'rxjs';
import { DEFAULT_BATCH_SORT, PAGE_SIZE, batchListQuery, batchSortOf, dateOf, pageOf, pendingOf, searchOf } from '../dte-rules';

type Load =
  | { state: 'loading' }
  | { state: 'error'; error: ApiError }
  | { state: 'ready'; items: DteBatchResponse[]; hasNext: boolean; total: number };

/**
 * "DTE recibidos (SAT)" (UC-INT-001, `/integraciones/dte-recibidos`): the company's imports of SAT's file, the newest first, with
 * the import's date, the file, the DTEs' period, the rows, how many are recorded, discarded and pending, the total and who imported
 * it; filters by the import's dates and the file's name, the sort and the page in the URL (`?desde=&hasta=&q=&orden=&pagina=`). A
 * row opens the batch (UC-INT-003); "Importar archivo de SAT" for a holder of `dte_import.create`.
 */
@Component({
  selector: 'bba-dte-batches-page',
  imports: [
    RouterLink,
    PageHeaderComponent,
    ButtonComponent,
    FiltersBarComponent,
    InfoTipComponent,
    SearchComponent,
    DateInputComponent,
    TableComponent,
    SortHeaderComponent,
    SpinnerComponent,
    ErrorStateComponent,
    EmptyStateComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-page-header [title]="'integrations.batches.title' | translate" [subtitle]="'integrations.batches.subtitle' | translate">
      <div actions>
        @if (canImport) {
          <bba-button
            variant="filled"
            icon="upload"
            data-testid="import-sat"
            [label]="'integrations.batches.import' | translate"
            (clicked)="openImport()"
          />
        }
      </div>
    </bba-page-header>

    <bba-filters-bar [active]="filtered()" (clear)="clearFilters()">
      @for (key of [searchKey()]; track key) {
        <bba-search
          class="search"
          data-testid="batch-search"
          [label]="'integrations.batches.search' | translate"
          [value]="qFilter() ?? ''"
          (valueChange)="search($event)"
        />
      }
      <bba-date-input class="date" [label]="'integrations.batches.from' | translate" [control]="from" name="desde" />
      <bba-date-input class="date" [label]="'integrations.batches.to' | translate" [control]="to" name="hasta" />
    </bba-filters-bar>

    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'integrations.batches.loading' | translate" />
      }
      @case ('error') {
        <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
      }
      @default {
        @if ($any(load()).items.length === 0 && page() === 1) {
          @if (filtered()) {
            <bba-empty-state variant="filtered" (clearFilters)="clearFilters()" />
          } @else {
            <bba-empty-state
              icon="inbox"
              data-testid="batches-empty"
              [title]="'integrations.batches.emptyTitle' | translate"
              [body]="(canImport ? 'integrations.batches.emptyBody' : 'integrations.batches.emptyBodyReader') | translate"
            />
          }
        } @else {
          <p class="text-secondary count" data-testid="batch-count">
            {{
              ($any(load()).total === 1 ? 'integrations.batches.countOne' : 'integrations.batches.count')
                | translate: { count: count($any(load()).total) }
            }}
          </p>
          <bba-table
            data-testid="batches"
            [stickyFirstColumn]="true"
            [label]="'integrations.batches.title' | translate"
            [sort]="sort()"
            [paged]="true"
            [page]="page()"
            [hasNext]="$any(load()).hasNext"
            (sortChange)="sortBy($event)"
            (pageChange)="goToPage($event)"
          >
            <thead>
              <tr>
                <th bba-sort-header="importedAt" [label]="'integrations.batch.importedAt' | translate"></th>
                <th scope="col">{{ 'integrations.batch.file' | translate }}</th>
                <th class="hide-xs" bba-sort-header="dateFrom" [label]="'integrations.batch.period' | translate"></th>
                <th scope="col" class="num">{{ 'integrations.batch.rows' | translate }}</th>
                <th scope="col" class="num hide-sm">{{ 'integrations.batch.recorded' | translate }}</th>
                <th scope="col" class="num hide-sm">{{ 'integrations.batch.discarded' | translate }}</th>
                <th scope="col" class="num">
                  {{ 'integrations.batch.pending' | translate }}
                  <bba-info-tip text="integrations.batch.tip.pending" [topic]="'integrations.batch.pending' | translate" />
                </th>
                <th scope="col" class="num hide-xs">{{ 'integrations.batch.total' | translate }}</th>
                <th scope="col" class="hide-sm">{{ 'integrations.batch.importedBy' | translate }}</th>
              </tr>
            </thead>
            <tbody>
              @for (batch of $any(load()).items; track batch.id) {
                <tr [attr.data-id]="batch.id" data-testid="batch-row">
                  <td class="cell-nowrap">{{ dateTime(batch.createdAt) }}</td>
                  <th scope="row">
                    <a
                      class="link file"
                      data-testid="batch-link"
                      [routerLink]="['/integraciones/dte-recibidos', batch.id]"
                      [state]="origin.from()"
                      >{{ batch.fileName }}</a
                    >
                  </th>
                  <td class="cell-nowrap hide-xs" data-testid="batch-period">{{ period(batch) }}</td>
                  <td class="num" data-testid="batch-rows">{{ count(batch.rowCount) }}</td>
                  <td class="num hide-sm" data-testid="batch-recorded">{{ count(batch.recordedCount) }}</td>
                  <td class="num hide-sm">{{ count(batch.discardedCount) }}</td>
                  <td class="num" data-testid="batch-pending">{{ count(pending(batch)) }}</td>
                  <td class="num cell-nowrap hide-xs">{{ money(batch.total) }}</td>
                  <td class="hide-sm">{{ batch.importedBy.name ?? ('integrations.batch.unknownUser' | translate) }}</td>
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
    .date {
      flex: 0 0 10rem;
      @include bp.down(xs) {
        flex: 1 1 8rem;
      }
    }
    .count {
      margin: 0;
    }
    .file {
      overflow-wrap: anywhere;
    }
    .hide-sm {
      @include bp.down(sm) {
        display: none;
      }
    }
  `
})
export class BatchesPage implements OnInit {
  readonly desde = input<string | undefined>();
  readonly hasta = input<string | undefined>();
  readonly q = input<string | undefined>();
  readonly orden = input<string | undefined>();
  readonly pagina = input<string | undefined>();

  private readonly api = inject(IntApi);
  private readonly router = inject(Router);
  protected readonly origin = inject(OriginNav);
  private readonly destroy = inject(DestroyRef);
  private readonly session = inject(SessionStore);

  protected readonly canImport = this.session.can('dte_import.create');
  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly from = new FormControl('', { nonNullable: true });
  protected readonly to = new FormControl('', { nonNullable: true });
  protected readonly searchKey = signal(0);
  private generation = 0;

  protected readonly fromFilter = computed(() => dateOf(this.desde()));
  protected readonly toFilter = computed(() => dateOf(this.hasta()));
  protected readonly qFilter = computed(() => searchOf(this.q()));
  protected readonly sort = computed(() => batchSortOf(this.orden()));
  protected readonly page = computed(() => pageOf(this.pagina()));
  protected readonly filtered = computed(() => !!(this.fromFilter() || this.toFilter() || this.qFilter()));

  constructor() {
    effect(() => {
      this.fromFilter();
      this.toFilter();
      this.qFilter();
      this.sort();
      this.page();
      untracked(() => void this.reload());
    });
  }

  ngOnInit(): void {
    this.from.setValue(this.fromFilter() ?? '', { emitEvent: false });
    this.to.setValue(this.toFilter() ?? '', { emitEvent: false });
    this.from.valueChanges.pipe(debounceTime(150), takeUntilDestroyed(this.destroy)).subscribe((value) => this.dateChanged('desde', value));
    this.to.valueChanges.pipe(debounceTime(150), takeUntilDestroyed(this.destroy)).subscribe((value) => this.dateChanged('hasta', value));
  }

  protected count(value: number): string {
    return formatCount(value);
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  protected dateTime(iso: string): string {
    return formatInstant(iso);
  }

  protected period(batch: DteBatchResponse): string {
    if (!batch.dateFrom || !batch.dateTo) return '—';
    return batch.dateFrom === batch.dateTo ? formatDate(batch.dateFrom) : `${formatDate(batch.dateFrom)} – ${formatDate(batch.dateTo)}`;
  }

  protected pending(batch: DteBatchResponse): number {
    return pendingOf(batch);
  }

  protected search(text: string): void {
    this.navigate({ q: searchOf(text), pagina: null });
  }

  private dateChanged(name: 'desde' | 'hasta', value: string): void {
    if (value === '' || dateOf(value)) this.navigate({ [name]: value === '' ? null : value, pagina: null });
  }

  protected sortBy(sort: string): void {
    this.navigate({ orden: sort === DEFAULT_BATCH_SORT ? null : sort, pagina: null });
  }

  protected goToPage(page: number): void {
    this.navigate({ pagina: page === 1 ? null : page });
  }

  protected clearFilters(): void {
    this.from.setValue('', { emitEvent: false });
    this.to.setValue('', { emitEvent: false });
    this.searchKey.update((key) => key + 1);
    this.navigate({ desde: null, hasta: null, q: null, pagina: null });
  }

  protected openImport(): void {
    void this.router.navigate(['/integraciones/dte-recibidos/importar']);
  }

  private navigate(params: Record<string, string | number | null>): void {
    void this.router.navigate([], { queryParams: params, queryParamsHandling: 'merge' });
  }

  protected async reload(): Promise<void> {
    const generation = ++this.generation;
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      const query = batchListQuery(
        { desde: this.desde(), hasta: this.hasta(), q: this.q(), orden: this.orden(), pagina: this.pagina() },
        PAGE_SIZE
      );
      const answer = await firstValueFrom(this.api.listDteBatches({ query }));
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
