import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import type { FelQueueRow } from '@bba/api';
import { IntApi } from '@bba/api/int';
import { type ApiError, OriginNav, toApiError } from '@bba/core';
import {
  EmptyStateComponent,
  ErrorStateComponent,
  FiltersBarComponent,
  InfoTipComponent,
  PageHeaderComponent,
  SelectComponent,
  type SelectOption,
  SortHeaderComponent,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  formatDate,
  formatInstant,
  formatMoney
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { DEFAULT_FEL_SORT, FEL_STATES, felQueueQuery, felStateOf, felTone } from './centre-rules';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; items: FelQueueRow[]; hasNext: boolean };

/**
 * "Cola FEL" (UC-INT-016, `/integraciones/cola-fel`, BR-INT-011): the sales waiting for the certifier, in cancellation or rejected in
 * the last 30 days, with the worker's attempts. Read only; the state, the sort and the page are in the URL (`?estado=&orden=&pagina=`).
 */
@Component({
  selector: 'bba-fel-queue-page',
  imports: [
    PageHeaderComponent,
    FiltersBarComponent,
    InfoTipComponent,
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
    <bba-page-header [title]="'integrations.queue.title' | translate" [subtitle]="'integrations.queue.subtitle' | translate" />
    <bba-filters-bar [active]="filtered()" (clear)="clearFilters()">
      <bba-select
        class="narrow"
        data-testid="queue-state-filter"
        [label]="'integrations.queue.state' | translate"
        [control]="state"
        [options]="stateOptions"
        [emptyLabel]="'integrations.queue.anyState' | translate"
      />
    </bba-filters-bar>
    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'integrations.queue.loading' | translate" />
      }
      @case ('error') {
        <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
      }
      @default {
        @if ($any(load()).items.length === 0 && query().page === 1) {
          @if (filtered()) {
            <bba-empty-state variant="filtered" (clearFilters)="clearFilters()" />
          } @else {
            <bba-empty-state
              icon="receipt_long"
              data-testid="queue-empty"
              [title]="'integrations.queue.emptyTitle' | translate"
              [body]="'integrations.queue.emptyBody' | translate"
            />
          }
        } @else {
          <bba-table
            data-testid="queue"
            [stickyFirstColumn]="true"
            [label]="'integrations.queue.title' | translate"
            [sort]="query().sort"
            [paged]="true"
            [page]="query().page"
            [hasNext]="$any(load()).hasNext"
            (sortChange)="sortBy($event)"
            (pageChange)="goToPage($event)"
          >
            <thead>
              <tr>
                <th scope="col">{{ 'integrations.queue.sale' | translate }}</th>
                <th bba-sort-header="date" [label]="'integrations.queue.date' | translate"></th>
                <th scope="col">{{ 'integrations.queue.state' | translate }}</th>
                <th scope="col">{{ 'integrations.queue.receiver' | translate }}</th>
                <th scope="col" class="num">{{ 'integrations.queue.total' | translate }}</th>
                <th bba-sort-header="attempts" [label]="'integrations.queue.attempts' | translate" class="num"></th>
                <th scope="col">{{ 'integrations.queue.lastError' | translate }}</th>
                <th scope="col">
                  {{ 'integrations.queue.next' | translate }}
                  <bba-info-tip text="integrations.queue.tip.next" [topic]="'integrations.queue.next' | translate" />
                </th>
                <th scope="col">{{ 'integrations.queue.since' | translate }}</th>
              </tr>
            </thead>
            <tbody>
              @for (row of $any(load()).items; track row.saleId) {
                <tr data-testid="queue-row" [attr.data-state]="row.state">
                  <th scope="row" class="cell-nowrap">
                    <a class="link mono" data-testid="queue-sale" [routerLink]="['/ventas', row.saleId]" [state]="origin.from()">{{
                      row.number
                    }}</a>
                  </th>
                  <td class="cell-nowrap">{{ date(row.saleDate) }}</td>
                  <td>
                    <bba-status-tag [tone]="tone(row.state)" [label]="'integrations.queue.states.' + row.state | translate" />
                    @if (row.rejectCode) {
                      <span class="caption text-secondary block mono">{{ row.rejectCode }}</span>
                    }
                  </td>
                  <td>{{ row.receiverName }}</td>
                  <td class="num mono">{{ money(row.total) }}</td>
                  <td class="num">{{ row.attempts ?? '—' }}</td>
                  <td>{{ row.lastError ? ('integrations.queue.errors.' + row.lastError | translate) : '—' }}</td>
                  <td class="cell-nowrap">{{ row.nextAttemptAt ? instant(row.nextAttemptAt) : '—' }}</td>
                  <td class="cell-nowrap">{{ instant(row.since) }}</td>
                </tr>
              }
            </tbody>
          </bba-table>
        }
      }
    }
  `,
  styles: `
    :host {
      display: flex;
      flex-direction: column;
      gap: var(--space-4);
    }
    .block {
      display: block;
    }
  `
})
export class FelQueuePage implements OnInit {
  readonly estado = input<string | undefined>();
  readonly orden = input<string | undefined>();
  readonly pagina = input<string | undefined>();

  private readonly api = inject(IntApi);
  private readonly router = inject(Router);
  protected readonly origin = inject(OriginNav);
  private readonly translate = inject(TranslateService);
  private readonly destroy = inject(DestroyRef);

  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly state = new FormControl<string | null>(null);
  protected readonly stateOptions: SelectOption[] = FEL_STATES.map((value) => ({
    value,
    label: this.translate.instant(`integrations.queue.states.${value}`) as string
  }));
  protected readonly query = computed(() => felQueueQuery({ estado: this.estado(), orden: this.orden(), pagina: this.pagina() }));
  protected readonly filtered = computed(() => !!this.query().state);
  private generation = 0;

  constructor() {
    effect(() => {
      this.query();
      untracked(() => void this.reload());
    });
  }

  ngOnInit(): void {
    this.state.setValue(felStateOf(this.estado()), { emitEvent: false });
    this.state.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => this.navigate({ estado: value, pagina: null }));
  }

  protected tone(state: string): 'warning' | 'danger' | 'info' {
    return felTone(state);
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

  protected sortBy(sort: string): void {
    this.navigate({ orden: sort === DEFAULT_FEL_SORT ? null : sort, pagina: null });
  }

  protected goToPage(page: number): void {
    this.navigate({ pagina: page === 1 ? null : page });
  }

  protected clearFilters(): void {
    this.state.setValue(null, { emitEvent: false });
    this.navigate({ estado: null, pagina: null });
  }

  private navigate(params: Record<string, string | number | null>): void {
    void this.router.navigate([], { queryParams: params, queryParamsHandling: 'merge' });
  }

  protected async reload(): Promise<void> {
    const generation = ++this.generation;
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      const answer = await firstValueFrom(this.api.listFelQueue({ query: this.query() }));
      if (generation === this.generation) this.load.set({ state: 'ready', items: answer.items, hasNext: answer.page.hasNext });
    } catch (error) {
      if (generation === this.generation) this.load.set({ state: 'error', error: toApiError(error) });
    }
  }
}
