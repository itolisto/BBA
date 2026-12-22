import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { MatDialog } from '@angular/material/dialog';
import { Router } from '@angular/router';
import type { ExchangeRateResponse } from '@bba/api';
import { IntApi } from '@bba/api/int';
import { ActionLock, type ApiError, SessionStore, toApiError } from '@bba/core';
import {
  ButtonComponent,
  DateInputComponent,
  EmptyStateComponent,
  ErrorStateComponent,
  FiltersBarComponent,
  InfoTipComponent,
  KpiTileComponent,
  PageHeaderComponent,
  SelectComponent,
  type SelectOption,
  SortHeaderComponent,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  ConfirmDialogService,
  ToastService,
  dialogSize,
  formatDate,
  formatInstant
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { debounceTime, firstValueFrom } from 'rxjs';
import { BANGUAT_PAGE, DEFAULT_RATE_SORT, RATE_SOURCES, VOID_REASON_LENGTH, dateOf, formatRate, rateListQuery, sourceOf } from './fx-rules';
import { RateDialog } from './rate-dialog';
import { runFromTrigger } from '../run-from-trigger';

type Load =
  { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; items: ExchangeRateResponse[]; hasNext: boolean };

/**
 * "Tipo de cambio · Banguat" (UC-INT-009, `/contabilidad/tipos-de-cambio`; V231 `tipoCambioBanguat`): the company's exchange rates
 * of the US dollar, the newest date first, with the latest one in a tile; filtered by date and source, the sort and the page in the
 * URL (`?desde=&hasta=&fuente=&orden=&pagina=`). Any signed-in user reads them; "Registrar tipo de cambio" (UC-INT-010) for a
 * holder of `exchange_rate.create`. Banguat's web service is slice 16e: rates are typed with their source.
 */
@Component({
  selector: 'bba-fx-rates-page',
  imports: [
    PageHeaderComponent,
    ButtonComponent,
    DateInputComponent,
    FiltersBarComponent,
    InfoTipComponent,
    KpiTileComponent,
    SelectComponent,
    TableComponent,
    SortHeaderComponent,
    SpinnerComponent,
    StatusTagComponent,
    ErrorStateComponent,
    EmptyStateComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-page-header [title]="'ledger.fx.title' | translate" [subtitle]="'ledger.fx.subtitle' | translate">
      <div actions class="actions">
        <a class="link" [href]="banguat" target="_blank" rel="noopener noreferrer">{{ 'ledger.fx.official' | translate }}</a>
        @if (canRecord) {
          <bba-button
            variant="filled"
            icon="add"
            data-testid="rate-record"
            [label]="'ledger.fx.record' | translate"
            [disabled]="acting.running()"
            (clicked)="record()"
          />
        }
      </div>
    </bba-page-header>

    <div class="tiles">
      @switch (latest().state) {
        @case ('loading') {
          <bba-spinner [label]="'ledger.fx.loading' | translate" />
        }
        @case ('error') {
          <bba-error-state [error]="$any(latest()).error" (retry)="loadLatest()" />
        }
        @default {
          @if ($any(latest()).rate; as rate) {
            <bba-kpi-tile
              data-testid="rate-latest"
              [label]="'ledger.fx.latest' | translate"
              [value]="'Q ' + shownRate(rate.rate)"
              [caption]="('ledger.fx.latestCaption' | translate: { date: date(rate.rateDate) }) + ' · ' + sourceLabel(rate.source)"
            />
          } @else {
            <bba-kpi-tile
              data-testid="rate-latest"
              [label]="'ledger.fx.latest' | translate"
              value="—"
              [caption]="'ledger.fx.none' | translate"
            />
          }
        }
      }
    </div>

    @if (hasRates()) {
      <bba-filters-bar [active]="filtered()" (clear)="clearFilters()">
        <bba-date-input class="date" data-testid="rate-from" [label]="'ledger.fx.from' | translate" [control]="from" name="desde" />
        <bba-date-input class="date" data-testid="rate-to" [label]="'ledger.fx.to' | translate" [control]="to" name="hasta" />
        <bba-select
          class="narrow"
          data-testid="rate-source-filter"
          [label]="'ledger.fx.source' | translate"
          [control]="source"
          [options]="sourceOptions"
          [emptyLabel]="'ledger.fx.anySource' | translate"
        />
      </bba-filters-bar>
    }

    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'ledger.fx.loading' | translate" />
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
              icon="payments"
              data-testid="rate-empty"
              [title]="'ledger.fx.emptyTitle' | translate"
              [body]="(canRecord ? 'ledger.fx.emptyBodyRecord' : 'ledger.fx.emptyBody') | translate"
            />
          }
        } @else {
          <bba-table
            data-testid="rates"
            [label]="'ledger.fx.title' | translate"
            [sort]="query().sort"
            [paged]="true"
            [page]="query().page"
            [hasNext]="$any(load()).hasNext"
            (sortChange)="sortBy($event)"
            (pageChange)="goToPage($event)"
          >
            <thead>
              <tr>
                <th bba-sort-header="rateDate" [label]="'ledger.fx.date' | translate"></th>
                <th scope="col" class="num">{{ 'ledger.fx.perDollar' | translate }}</th>
                <th scope="col">{{ 'ledger.fx.source' | translate }}</th>
                <th scope="col">{{ 'ledger.fx.note' | translate }}</th>
                <th scope="col">{{ 'ledger.fx.recordedBy' | translate }}</th>
                <th scope="col">{{ 'ledger.fx.status' | translate }}</th>
                @if (canRecord) {
                  <th scope="col">
                    <span class="sr-only">{{ 'ledger.fx.voidAction' | translate }}</span>
                    <bba-info-tip text="ledger.fx.tips.void" [topic]="'ledger.fx.voidAction' | translate" />
                  </th>
                }
              </tr>
            </thead>
            <tbody>
              @for (rate of $any(load()).items; track rate.id) {
                <tr data-testid="rate-row" [attr.data-date]="rate.rateDate">
                  <th scope="row" class="cell-nowrap date-cell">{{ date(rate.rateDate) }}</th>
                  <td class="num mono" data-testid="rate-value-cell">{{ shownRate(rate.rate) }}</td>
                  <td>
                    <bba-status-tag [tone]="rate.source === 'BANGUAT' ? 'info' : 'neutral'" [label]="sourceLabel(rate.source)" />
                  </td>
                  <td class="note">{{ rate.sourceNote ?? '—' }}</td>
                  <td class="cell-nowrap">
                    {{ rate.createdByName ?? ('ledger.fx.unknownUser' | translate) }}
                    <span class="caption text-secondary block">{{ instant(rate.createdAt) }}</span>
                  </td>
                  <td data-testid="rate-status">
                    <bba-status-tag [tone]="rate.status === 'ACTIVE' ? 'success' : 'neutral'" [label]="statusLabel(rate.status)" />
                    @if (rate.status === 'VOIDED') {
                      <span class="caption text-secondary block">
                        {{ 'ledger.fx.voidedBy' | translate: { name: rate.voidedByName ?? ('ledger.fx.unknownUser' | translate) } }}
                        · {{ rate.voidReason }}
                      </span>
                    }
                  </td>
                  @if (canRecord) {
                    <td class="cell-nowrap">
                      @if (rate.status === 'ACTIVE') {
                        <bba-button
                          variant="text"
                          icon="block"
                          data-testid="rate-void"
                          [label]="'ledger.fx.voidAction' | translate"
                          [disabled]="acting.running()"
                          (clicked)="voidRate(rate)"
                        />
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
    :host {
      display: flex;
      flex-direction: column;
      gap: var(--space-4);
    }
    .actions {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: var(--space-4);
    }
    .tiles {
      display: grid;
      grid-template-columns: repeat(auto-fill, minmax(min(15rem, 100%), 1fr));
      gap: var(--space-4);
    }
    .date-cell {
      font-weight: var(--font-weight-regular);
    }
    .note {
      overflow-wrap: anywhere;
    }
    .block {
      display: block;
    }
  `
})
export class FxRatesPage implements OnInit {
  readonly desde = input<string | undefined>();
  readonly hasta = input<string | undefined>();
  readonly fuente = input<string | undefined>();
  readonly orden = input<string | undefined>();
  readonly pagina = input<string | undefined>();

  private readonly api = inject(IntApi);
  private readonly router = inject(Router);
  private readonly dialog = inject(MatDialog);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  private readonly destroy = inject(DestroyRef);
  private readonly session = inject(SessionStore);
  private readonly confirm = inject(ConfirmDialogService);

  protected readonly canRecord = this.session.can('exchange_rate.create');
  protected readonly banguat = BANGUAT_PAGE;
  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly latest = signal<
    { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; rate: ExchangeRateResponse | null }
  >({ state: 'loading' });
  protected readonly from = new FormControl('', { nonNullable: true });
  protected readonly to = new FormControl('', { nonNullable: true });
  protected readonly source = new FormControl<string | null>(null);
  protected readonly sourceOptions: SelectOption[] = RATE_SOURCES.map((value) => ({ value, label: this.sourceLabel(value) }));
  protected readonly query = computed(() =>
    rateListQuery({ desde: this.desde(), hasta: this.hasta(), fuente: this.fuente(), orden: this.orden(), pagina: this.pagina() })
  );
  /** The filters wait for a first rate: above an empty list they filter nothing (LED-11). */
  protected readonly hasRates = computed(() => {
    const latest = this.latest();
    const loaded = this.load();
    return this.filtered() || (latest.state === 'ready' && !!latest.rate) || (loaded.state === 'ready' && loaded.items.length > 0);
  });
  protected readonly filtered = computed(() => !!(this.query().from || this.query().to || this.query().source));
  protected readonly acting = new ActionLock();
  private generation = 0;

  constructor() {
    effect(() => {
      this.query();
      untracked(() => void this.reload());
    });
  }

  ngOnInit(): void {
    this.from.setValue(dateOf(this.desde()) ?? '', { emitEvent: false });
    this.to.setValue(dateOf(this.hasta()) ?? '', { emitEvent: false });
    this.source.setValue(sourceOf(this.fuente()), { emitEvent: false });
    this.from.valueChanges.pipe(debounceTime(150), takeUntilDestroyed(this.destroy)).subscribe((value) => this.dateChanged('desde', value));
    this.to.valueChanges.pipe(debounceTime(150), takeUntilDestroyed(this.destroy)).subscribe((value) => this.dateChanged('hasta', value));
    this.source.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => this.navigate({ fuente: value, pagina: null }));
    void this.loadLatest();
  }

  protected shownRate(rate: string): string {
    return formatRate(rate);
  }

  protected date(iso: string): string {
    return formatDate(iso);
  }

  protected instant(iso: string): string {
    return formatInstant(iso);
  }

  /** A source's label, or its raw code when it has none. */
  protected sourceLabel(source: string): string {
    const key = `ledger.fx.sources.${source}`;
    const text = this.translate.instant(key) as string;
    return text === key ? source : text;
  }

  protected statusLabel(status: string): string {
    const key = `ledger.fx.statuses.${status}`;
    const text = this.translate.instant(key) as string;
    return text === key ? status : text;
  }

  /** UC-INT-018: "Anular" with a reason of one line; the version on screen is the `If-Match`; a refusal is said in the dialog. */
  protected async voidRate(rate: ExchangeRateResponse): Promise<void> {
    const done = await firstValueFrom(
      this.confirm.confirm({
        title: 'ledger.fx.void.title',
        message: 'ledger.fx.void.message',
        warning: 'ledger.fx.void.warning',
        params: { date: formatDate(rate.rateDate), rate: formatRate(rate.rate) },
        tone: 'warn',
        confirmLabel: 'ledger.fx.void.confirm',
        icon: 'block',
        reason: { label: 'ledger.fx.void.reason', maxLength: VOID_REASON_LENGTH, singleLine: true },
        action: (reason) =>
          firstValueFrom(this.api.voidExchangeRate({ path: { id: rate.id }, header: { 'If-Match': `"${rate.version}"` } }, { reason })),
        refresh: () => this.readRates()
      })
    );
    if (done) this.toast.success('ledger.fx.void.toast', { date: formatDate(rate.rateDate) });
    else await this.readRates();
  }

  /** The list and the newest rate's tile, again. */
  private async readRates(): Promise<void> {
    await Promise.all([this.reload(), this.loadLatest()]);
  }

  /** A date reaches the URL only when it is complete and real, or when the box is emptied. */
  private dateChanged(name: 'desde' | 'hasta', value: string): void {
    if (value === '' || dateOf(value)) this.navigate({ [name]: value === '' ? null : value, pagina: null });
  }

  protected sortBy(sort: string): void {
    this.navigate({ orden: sort === DEFAULT_RATE_SORT ? null : sort, pagina: null });
  }

  protected goToPage(page: number): void {
    this.navigate({ pagina: page === 1 ? null : page });
  }

  protected clearFilters(): void {
    this.from.setValue('', { emitEvent: false });
    this.to.setValue('', { emitEvent: false });
    this.source.setValue(null, { emitEvent: false });
    this.navigate({ desde: null, hasta: null, fuente: null, pagina: null });
  }

  /** UC-INT-010: the list and the tile read again once a rate is stored. */
  protected record(): Promise<void> {
    return runFromTrigger(this.acting, async () => {
      const created = await firstValueFrom(
        this.dialog.open<RateDialog, void, ExchangeRateResponse | undefined>(RateDialog, { ...dialogSize('md') }).afterClosed()
      );
      if (!created) return;
      this.toast.success('ledger.fx.recorded');
      await Promise.all([this.reload(), this.loadLatest()]);
    });
  }

  private navigate(params: Record<string, string | number | null>): void {
    void this.router.navigate([], { queryParams: params, queryParamsHandling: 'merge' });
  }

  /** The newest rate of any source and date, whatever the filters. */
  protected async loadLatest(): Promise<void> {
    if (this.latest().state !== 'ready') this.latest.set({ state: 'loading' });
    try {
      // Voided rates are listed too: the tile shows the newest rate still in force.
      const answer = await firstValueFrom(this.api.listExchangeRates({ query: { size: 20 } }));
      this.latest.set({ state: 'ready', rate: answer.items.find((item) => item.status === 'ACTIVE') ?? null });
    } catch (error) {
      this.latest.set({ state: 'error', error: toApiError(error) });
    }
  }

  protected async reload(): Promise<void> {
    const generation = ++this.generation;
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      const answer = await firstValueFrom(this.api.listExchangeRates({ query: this.query() }));
      if (generation === this.generation) this.load.set({ state: 'ready', items: answer.items, hasNext: answer.page.hasNext });
    } catch (error) {
      if (generation === this.generation) this.load.set({ state: 'error', error: toApiError(error) });
    }
  }
}
