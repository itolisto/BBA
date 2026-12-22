import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import type { DepreciationRunResponse, WaitingMonth } from '@bba/api';
import { AstApi } from '@bba/api/ast';
import { type ApiError, IdempotencyKey, OriginNav, SessionStore, toApiError } from '@bba/core';
import {
  ButtonComponent,
  CardComponent,
  ConfirmDialogService,
  EmptyStateComponent,
  ErrorStateComponent,
  FiltersBarComponent,
  InfoTipComponent,
  PageHeaderComponent,
  ReasonComponent,
  type SelectOption,
  SelectComponent,
  SortHeaderComponent,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  ToastService,
  formatCount,
  formatInstant,
  formatMoney,
  todayInGuatemala
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { LIMITS, type RunVoidState, pageOf, runVoidState, yearMonthText } from '../asset-rules';

type Load =
  | { state: 'loading' }
  | { state: 'error'; error: ApiError }
  | { state: 'ready'; items: DepreciationRunResponse[]; waiting: WaitingMonth[]; hasNext: boolean };

const SIZE = 50;
/** The years the filter offers: this one and the four before it (assets older than that were loaded with their depreciation). */
const YEARS_BACK = 5;

/**
 * "Depreciación" (UC-AST-007, UC-AST-008, UC-AST-009): "Meses por depreciar", the open months not after today with the assets
 * waiting for them, each with "Generar" for a holder of `depreciation.post`; and the runs, newest month first ("Mes", "Partida",
 * "Activos", "Total", "Estado", "Generada por"), with "Anular" for a holder of `depreciation.void` on a posted run, shown disabled
 * with the reason to its generator (BR-APR-007). Generating and voiding go through a confirmation that runs the request and shows
 * a refusal's code inline (an earlier month waiting, a later run, a closed month); neither is optimistic: the list is read again
 * after each. The year, the status, the sort (`?orden=month`, oldest first) and the page are in the URL.
 */
@Component({
  selector: 'bba-depreciation-page',
  imports: [
    PageHeaderComponent,
    ButtonComponent,
    CardComponent,
    FiltersBarComponent,
    InfoTipComponent,
    ReasonComponent,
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
    <bba-page-header [title]="'assets.depreciation.title' | translate" [subtitle]="'assets.depreciation.subtitle' | translate">
      <div actions class="actions">
        <bba-button
          variant="outlined"
          icon="domain"
          data-testid="to-register"
          [label]="'assets.location.toRegister' | translate"
          (clicked)="toRegister()"
        />
      </div>
    </bba-page-header>

    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'assets.depreciation.loading' | translate" />
      }
      @case ('error') {
        <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
      }
      @default {
        @if (ready(); as data) {
          <bba-card [heading]="'assets.depreciation.waiting' | translate" data-testid="waiting">
            <p class="text-secondary note">
              {{ 'assets.depreciation.waitingNote' | translate }}
              <bba-info-tip text="assets.depreciation.generateTip" [topic]="'assets.depreciation.waitingTopic' | translate" />
            </p>
            @if (data.waiting.length === 0) {
              <bba-empty-state
                data-testid="waiting-empty"
                icon="task_alt"
                [title]="'assets.depreciation.waitingEmpty' | translate"
                [body]="'assets.depreciation.waitingEmptyBody' | translate"
              />
            } @else {
              <bba-table [label]="'assets.depreciation.waiting' | translate">
                <thead>
                  <tr>
                    <th scope="col">{{ 'assets.depreciation.month' | translate }}</th>
                    <th scope="col" class="num">{{ 'assets.depreciation.assets' | translate }}</th>
                    @if (canPost) {
                      <th scope="col">
                        <span class="sr-only">{{ 'assets.depreciation.actions' | translate }}</span>
                      </th>
                    }
                  </tr>
                </thead>
                <tbody>
                  @for (month of data.waiting; track month.year * 100 + month.month; let first = $first) {
                    <tr data-testid="waiting-row" [attr.data-month]="monthKey(month.year, month.month)">
                      <th scope="row">{{ yearMonth(month.year, month.month) }}</th>
                      <td class="num">{{ count(month.assets) }}</td>
                      @if (canPost) {
                        <td class="cell-actions">
                          <!-- Only the oldest month can be generated (UC-AST-007, AST_EARLIER_MONTH_WAITING): the rest say so, not the server. -->
                          <bba-button
                            [variant]="first ? 'filled' : 'outlined'"
                            size="sm"
                            icon="event"
                            data-testid="generate"
                            [label]="'assets.depreciation.generate' | translate"
                            [disabled]="!first"
                            (clicked)="generate(month)"
                          />
                          @if (!first) {
                            <bba-reason
                              data-testid="generate-blocked"
                              text="assets.depreciation.generateAfter"
                              [params]="{ month: yearMonth(data.waiting[0].year, data.waiting[0].month) }"
                            />
                          }
                        </td>
                      }
                    </tr>
                  }
                </tbody>
              </bba-table>
            }
          </bba-card>

          <bba-card [heading]="'assets.depreciation.runs' | translate" data-testid="runs">
            <bba-filters-bar [active]="filtered()" (clear)="clearFilters()">
              <bba-select
                class="select"
                data-testid="year-filter"
                [label]="'assets.depreciation.year' | translate"
                [control]="yearControl"
                [options]="yearOptions"
              />
              <bba-select
                class="select"
                data-testid="run-status-filter"
                [label]="'assets.common.status' | translate"
                [control]="statusControl"
                [options]="statusOptions()"
              />
            </bba-filters-bar>
            @if (data.items.length === 0) {
              <bba-empty-state
                data-testid="runs-empty"
                icon="event"
                [variant]="filtered() ? 'filtered' : 'default'"
                [title]="(filtered() ? 'assets.depreciation.runsEmptyFiltered' : 'assets.depreciation.runsEmpty') | translate"
                [body]="filtered() ? null : ('assets.depreciation.runsEmptyBody' | translate)"
              />
            } @else {
              <bba-table
                data-testid="run-table"
                [label]="'assets.depreciation.runs' | translate"
                [sort]="sort()"
                [paged]="true"
                [page]="page()"
                [hasNext]="data.hasNext"
                (sortChange)="sortBy($event)"
                (pageChange)="goToPage($event)"
              >
                <thead>
                  <tr>
                    <th bba-sort-header="month" [label]="'assets.depreciation.month' | translate"></th>
                    <th scope="col">{{ 'assets.depreciation.entry' | translate }}</th>
                    <th scope="col" class="num hide-xs">{{ 'assets.depreciation.assets' | translate }}</th>
                    <th scope="col" class="num">{{ 'assets.depreciation.total' | translate }}</th>
                    <th scope="col">{{ 'assets.common.status' | translate }}</th>
                    <th scope="col" class="hide-xs">{{ 'assets.depreciation.createdBy' | translate }}</th>
                    @if (canVoid) {
                      <th scope="col">
                        <span class="sr-only">{{ 'assets.depreciation.actions' | translate }}</span>
                      </th>
                    }
                  </tr>
                </thead>
                <tbody>
                  @for (run of data.items; track run.id) {
                    <tr data-testid="run-row" [attr.data-month]="monthKey(run.year, run.month)" [attr.data-status]="run.status">
                      <th scope="row">{{ yearMonth(run.year, run.month) }}</th>
                      <td class="mono cell-nowrap">
                        @if (canReadJournal) {
                          <a
                            class="link"
                            [routerLink]="['/contabilidad/partidas', run.entry.id]"
                            [state]="origin.from()"
                            data-testid="run-entry"
                            >{{ run.entry.number }}</a
                          >
                        } @else {
                          <span data-testid="run-entry">{{ run.entry.number }}</span>
                        }
                        @if (run.entry.reversalNumber) {
                          <div class="sub">{{ 'assets.depreciation.reversal' | translate: { number: run.entry.reversalNumber } }}</div>
                        }
                      </td>
                      <td class="num hide-xs">{{ count(run.assetCount) }}</td>
                      <td class="num cell-nowrap" data-testid="run-total">{{ money(run.total) }}</td>
                      <td>
                        <bba-status-tag [tone]="run.status === 'CONTABILIZADA' ? 'success' : 'neutral'" [label]="statusLabel(run.status)" />
                        @if (run.voidReason) {
                          <div class="sub" data-testid="run-void-reason">{{ run.voidReason }}</div>
                        }
                      </td>
                      <td class="hide-xs">
                        {{ run.createdByName ?? '—' }}
                        <div class="sub">{{ instant(run.createdAt) }}</div>
                      </td>
                      @if (canVoid) {
                        <td class="cell-actions">
                          @switch (voidState(run)) {
                            @case ('hidden') {}
                            @case ('allowed') {
                              <bba-button
                                variant="outlined"
                                tone="warn"
                                size="sm"
                                icon="block"
                                data-testid="void-run"
                                [label]="'assets.depreciation.void' | translate"
                                (clicked)="voidRun(run)"
                              />
                            }
                            @default {
                              <bba-button
                                variant="outlined"
                                tone="warn"
                                size="sm"
                                icon="block"
                                data-testid="void-run"
                                [label]="'assets.depreciation.void' | translate"
                                [disabled]="true"
                              />
                              <bba-reason
                                data-testid="void-barred"
                                [text]="'assets.depreciation.voidOff.' + voidState(run)"
                                [params]="voidParams(run)"
                              />
                            }
                          }
                        </td>
                      }
                    </tr>
                  }
                </tbody>
              </bba-table>
            }
          </bba-card>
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
    .note {
      margin: 0 0 var(--space-2);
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
    .cell-actions {
      text-align: right;
    }
  `
})
export class DepreciationPage implements OnInit {
  readonly anio = input<string | undefined>();
  readonly estado = input<string | undefined>();
  readonly orden = input<string | undefined>();
  readonly pagina = input<string | undefined>();

  private readonly api = inject(AstApi);
  private readonly router = inject(Router);
  private readonly translate = inject(TranslateService);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly toast = inject(ToastService);
  private readonly destroy = inject(DestroyRef);
  private readonly session = inject(SessionStore);
  protected readonly origin = inject(OriginNav);
  protected readonly canPost = this.session.can('depreciation.post');
  protected readonly canVoid = this.session.can('depreciation.void');
  protected readonly canReadJournal = this.session.can('journal.read');
  /** One key per month the user means to generate, kept across a retry of the same month (UC-AST-007 E8). */
  private readonly keys = new Map<string, IdempotencyKey>();

  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly ready = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load : null;
  });
  private readonly thisYear = Number(todayInGuatemala().slice(0, 4));
  protected readonly yearOptions: SelectOption[] = [
    { value: 'todos', label: this.translate.instant('assets.depreciation.allYears') as string },
    ...Array.from({ length: YEARS_BACK }, (_, i) => ({ value: String(this.thisYear - i), label: String(this.thisYear - i) }))
  ];
  protected readonly statusOptions = computed<SelectOption[]>(() => [
    { value: 'todas', label: this.translate.instant('assets.depreciation.allStatuses') as string },
    { value: 'CONTABILIZADA', label: this.statusLabel('CONTABILIZADA') },
    { value: 'ANULADA', label: this.statusLabel('ANULADA') }
  ]);
  protected readonly yearControl = new FormControl<string | null>('todos');
  protected readonly statusControl = new FormControl<string | null>('todas');
  private generation = 0;

  protected readonly page = computed(() => pageOf(this.pagina()));
  protected readonly sort = computed(() => (this.orden() === 'month' ? 'month' : '-month'));
  private readonly year = computed(() => {
    const year = Number(this.anio());
    return Number.isInteger(year) && year >= 2000 && year <= 2999 ? year : null;
  });
  private readonly status = computed(() =>
    this.estado() === 'CONTABILIZADA' || this.estado() === 'ANULADA' ? (this.estado() as 'CONTABILIZADA' | 'ANULADA') : null
  );
  protected readonly filtered = computed(() => this.year() !== null || this.status() !== null);
  private readonly query = computed(() => ({
    page: this.page(),
    size: SIZE,
    ...(this.sort() === 'month' ? { sort: 'month' } : {}),
    ...(this.year() !== null ? { year: this.year()! } : {}),
    ...(this.status() ? { status: [this.status()!] } : {})
  }));

  constructor() {
    effect(() => {
      this.query();
      untracked(() => void this.reload());
    });
    effect(() => {
      this.yearControl.setValue(this.year() !== null ? String(this.year()) : 'todos', { emitEvent: false });
      this.statusControl.setValue(this.status() ?? 'todas', { emitEvent: false });
    });
  }

  ngOnInit(): void {
    this.yearControl.valueChanges
      .pipe(takeUntilDestroyed(this.destroy))
      .subscribe((value) => this.navigate({ anio: value === 'todos' ? null : value, pagina: null }));
    this.statusControl.valueChanges
      .pipe(takeUntilDestroyed(this.destroy))
      .subscribe((value) => this.navigate({ estado: value === 'todas' ? null : value, pagina: null }));
  }

  protected count(value: number): string {
    return formatCount(value);
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  protected instant(iso: string): string {
    return formatInstant(iso);
  }

  protected yearMonth(year: number, month: number): string {
    return yearMonthText(year, month);
  }

  protected monthKey(year: number, month: number): string {
    return `${year}-${String(month).padStart(2, '0')}`;
  }

  protected statusLabel(status: string): string {
    const key = `assets.runStatus.${status}`;
    const text = this.translate.instant(key) as string;
    return text === key ? status : text;
  }

  protected voidState(run: DepreciationRunResponse): RunVoidState {
    return runVoidState(run, this.canVoid, this.session.me()?.user.id ?? null);
  }

  /** The parameters of the reason beside a disabled "Anular": the month a later run blocks it from, the disposed asset's code. */
  protected voidParams(run: DepreciationRunResponse): Record<string, unknown> {
    return {
      month: run.blockingMonth ? yearMonthText(run.blockingMonth.year, run.blockingMonth.month) : '',
      code: run.disposedAsset ?? ''
    };
  }

  protected toRegister(): void {
    void this.router.navigate(['/activos-fijos/maestro']);
  }

  protected sortBy(sort: string): void {
    this.navigate({ orden: sort === 'month' ? 'month' : null, pagina: null });
  }

  protected goToPage(page: number): void {
    this.navigate({ pagina: page === 1 ? null : page });
  }

  protected clearFilters(): void {
    this.navigate({ anio: null, estado: null, pagina: null });
  }

  /** UC-AST-007: the month's run, confirmed first; a refusal (an earlier month waiting, a closed month) shows in the dialog. */
  protected generate(month: WaitingMonth): void {
    const id = this.monthKey(month.year, month.month);
    const key = this.keys.get(id) ?? new IdempotencyKey();
    this.keys.set(id, key);
    const label = this.yearMonth(month.year, month.month);
    this.confirm
      .confirm({
        title: 'assets.depreciation.generateTitle',
        message: 'assets.depreciation.generateMessage',
        params: { month: label, count: this.count(month.assets) },
        confirmLabel: 'assets.depreciation.generate',
        icon: 'event',
        errorParams: (error) => this.errorParams(error),
        refresh: () => this.reload(),
        action: () =>
          firstValueFrom(
            this.api.generateDepreciation({ header: { 'Idempotency-Key': key.current() } }, { year: month.year, month: month.month })
          ).then((run) => {
            this.keys.delete(id);
            this.toast.success('assets.depreciation.generated', { count: this.count(run.assetCount), total: this.money(run.total) });
            return run;
          })
      })
      .subscribe((done) => {
        if (!done) void this.reload();
      });
  }

  /** UC-AST-009: the run voided with a reason; its entry reversed and its month waiting again. */
  protected voidRun(run: DepreciationRunResponse): void {
    this.confirm
      .confirm({
        title: 'assets.depreciation.voidTitle',
        message: 'assets.depreciation.voidMessage',
        params: { month: this.yearMonth(run.year, run.month) },
        tone: 'warn',
        confirmLabel: 'assets.depreciation.void',
        icon: 'block',
        reason: { label: 'assets.depreciation.reason', maxLength: LIMITS.reason },
        errorParams: (error) => this.errorParams(error),
        refresh: () => this.reload(),
        action: (reason) =>
          firstValueFrom(this.api.voidDepreciationRun({ path: { id: run.id }, header: { 'If-Match': `"${run.version}"` } }, { reason }))
      })
      .subscribe((done) => {
        if (done) this.toast.success('assets.depreciation.voided');
        else void this.reload();
      });
  }

  /** A refusal's month params as the screen shows them: `MM/YYYY`. */
  private errorParams(error: ApiError): Record<string, unknown> {
    const year = Number(error.params['year']);
    const month = Number(error.params['month']);
    return Number.isInteger(year) && Number.isInteger(month) ? { ...error.params, month: this.yearMonth(year, month) } : error.params;
  }

  private navigate(params: Record<string, string | number | null>): void {
    void this.router.navigate([], { queryParams: params, queryParamsHandling: 'merge' });
  }

  protected async reload(): Promise<void> {
    const generation = ++this.generation;
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      const answer = await firstValueFrom(this.api.listDepreciationRuns({ query: this.query() }));
      if (generation === this.generation)
        this.load.set({ state: 'ready', items: answer.items, waiting: answer.waiting, hasNext: answer.page.hasNext });
    } catch (error) {
      if (generation === this.generation) this.load.set({ state: 'error', error: toApiError(error) });
    }
  }
}
