import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { Router } from '@angular/router';
import type { BudgetBaseResponse, BudgetSegmentItem, BudgetSimulationResponse, JsonNode } from '@bba/api';
import { CoaApi } from '@bba/api/coa';
import { DimApi } from '@bba/api/dim';
import { RepApi } from '@bba/api/rep';
import { type ApiError, IdempotencyKey, SessionStore, errorKey, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  ButtonToggleGroupComponent,
  CardComponent,
  ConfirmDialogService,
  EmptyStateComponent,
  ErrorStateComponent,
  PageHeaderComponent,
  RadioGroupComponent,
  type RadioOption,
  type SelectOption,
  SelectComponent,
  SpinnerComponent,
  ToastService,
  formatAmount,
  formatCount,
  formatMoney,
  todayInGuatemala
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { Lookups, loadLookups } from './budget-lookups';
import { workableYear, yearChoices } from './budget-rules';
import { refusalParams } from './budget-segment-rules';
import { SimulationParamsComponent, type ParametersState } from './budget-simulation-params';
import {
  type BaseChoice,
  DEFAULT_FAMILIES,
  FAMILIES,
  NEUTRAL,
  type SimParameters,
  changeSign,
  distinctCells,
  periodMonth,
  resultEffect,
  simulationRecord,
  simulationRequest
} from './budget-simulation-rules';

type BaseLoad =
  { state: 'idle' } | { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; base: BudgetBaseResponse };

/** What a calculation answered and what it was computed from, so "Aplicar" saves exactly this (BR-REP-035). */
interface Calculated {
  readonly answer: BudgetSimulationResponse;
  readonly parameters: SimParameters;
  readonly choice: BaseChoice;
}

type Target = 'draft' | 'segment';

/**
 * "Simulación" (UC-REP-044, UC-REP-045, V270 N-24): the year's base is last year's actual by cell; the person tries a general
 * adjustment, group rates, an account's exceptions and final amounts on it and "Calcular" shows the twelve months of every cell,
 * storing nothing. "Aplicar" then saves the result as the lines of a whole draft (UC-REP-013, a new one when the person has none) or
 * of a segment draft (UC-REP-035), with the parameters as the record's `simulation` (BR-REP-035). Money is cents; percentages are
 * typed as percent and travel as basis points.
 */
@Component({
  selector: 'bba-budget-simulation-page',
  imports: [
    PageHeaderComponent,
    CardComponent,
    SelectComponent,
    ButtonComponent,
    ButtonToggleGroupComponent,
    RadioGroupComponent,
    BannerComponent,
    SpinnerComponent,
    ErrorStateComponent,
    EmptyStateComponent,
    SimulationParamsComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-page-header [title]="'reporting.simulation.title' | translate" [subtitle]="'reporting.simulation.subtitle' | translate" />

    <bba-card [heading]="'reporting.simulation.base.heading' | translate">
      <form class="filters" data-testid="base-form" (submit)="$event.preventDefault(); loadBase()">
        <bba-select
          class="year"
          data-testid="year"
          [label]="'reporting.budgets.year' | translate"
          [control]="yearControl"
          [options]="years"
        />
        <div class="families">
          <p class="legend">{{ 'reporting.simulation.base.families' | translate }}</p>
          <bba-button-toggle-group
            data-testid="families"
            [label]="'reporting.simulation.base.families' | translate"
            [options]="familyOptions"
            [(selected)]="families"
          />
        </div>
        <bba-select
          class="dimension"
          data-testid="cost-center"
          [label]="'reporting.simulation.base.costCenter' | translate"
          [control]="costCenterControl"
          [options]="costCenterOptions()"
          [emptyLabel]="'reporting.simulation.base.all' | translate"
        />
        <bba-select
          class="dimension"
          data-testid="business-line"
          [label]="'reporting.simulation.base.businessLine' | translate"
          [control]="businessLineControl"
          [options]="businessLineOptions()"
          [emptyLabel]="'reporting.simulation.base.all' | translate"
        />
        <bba-button
          type="submit"
          variant="filled"
          icon="download"
          data-testid="load-base"
          [label]="'reporting.simulation.base.load' | translate"
          [loading]="baseLoad().state === 'loading'"
          [disabled]="families().length === 0 || baseLoad().state === 'loading'"
        />
      </form>
    </bba-card>

    @switch (baseLoad().state) {
      @case ('idle') {
        <p class="text-secondary" data-testid="base-idle">{{ 'reporting.simulation.base.idle' | translate }}</p>
      }
      @case ('loading') {
        <bba-spinner [label]="'reporting.simulation.base.loading' | translate" />
      }
      @case ('error') {
        <bba-error-state [error]="$any(baseLoad()).error" (retry)="loadBase()" />
      }
      @default {
        @if (base(); as base) {
          @if (base.items.length === 0) {
            <bba-empty-state
              icon="trending_up"
              data-testid="base-empty"
              [title]="'reporting.simulation.base.emptyTitle' | translate: { year: base.baseYear }"
              [body]="'reporting.simulation.base.emptyBody' | translate"
            />
          } @else {
            <p class="summary" data-testid="base-summary">
              {{
                'reporting.simulation.base.summary'
                  | translate: { count: count(base.items.length), year: base.baseYear, annual: money(baseAnnual()) }
              }}
              {{ 'reporting.simulation.base.december.' + base.decemberBasis | translate }}
            </p>

            <bba-simulation-params
              [cells]="cells()"
              [lookups]="lookups()"
              [unassigned]="unassigned"
              (changed)="parametersChanged($event)"
            />

            <div class="actions">
              <bba-button
                variant="filled"
                icon="trending_up"
                data-testid="calculate"
                [label]="'reporting.simulation.calculate' | translate"
                [loading]="calculating()"
                [disabled]="calculating() || problem() !== null"
                (clicked)="calculate()"
              />
            </div>
            @if (failure(); as failed) {
              <bba-banner tone="danger" data-testid="simulation-error">{{ failed.key | translate: failed.params }}</bba-banner>
            }

            @if (calculated(); as result) {
              <bba-card [heading]="'reporting.simulation.result.heading' | translate">
                <p class="summary" data-testid="result-totals">
                  {{
                    'reporting.simulation.result.totals'
                      | translate
                        : {
                            base: money(result.answer.totals.base),
                            annual: money(result.answer.totals.annual),
                            change: signed(result.answer.totals.change)
                          }
                  }}
                </p>
                <bba-select
                  class="period"
                  data-testid="period"
                  [label]="'reporting.simulation.effect.period' | translate"
                  [control]="periodControl"
                  [options]="periodOptions"
                />
                @if (effect(); as effect) {
                  <p class="summary" data-testid="effect-figure">
                    {{
                      (month() === 0 ? 'reporting.simulation.effect.annual' : 'reporting.simulation.effect.month')
                        | translate: { month: monthName() }
                    }}:
                    <strong data-testid="effect-value" [attr.data-direction]="effect.direction">{{ signed(effect.variation) }}</strong>
                    ({{ 'reporting.simulation.effect.' + effect.direction | translate }})
                  </p>
                }
                <div class="table-wrap">
                  <table class="data-table grid" data-testid="simulation-result">
                    <caption class="sr-only">
                      {{
                        'reporting.simulation.result.heading' | translate
                      }}
                    </caption>
                    <thead>
                      <tr>
                        <th scope="col" class="col-cell">{{ 'reporting.simulation.cell' | translate }}</th>
                        <th scope="col" class="num">{{ 'reporting.simulation.result.base' | translate }}</th>
                        @for (month of months; track month) {
                          <th scope="col" class="num">{{ 'reporting.monthShort.' + month | translate }}</th>
                        }
                        <th scope="col" class="num">{{ 'reporting.simulation.result.annual' | translate }}</th>
                        <th scope="col" class="num">{{ 'reporting.simulation.result.change' | translate }}</th>
                      </tr>
                    </thead>
                    <tbody>
                      @for (item of result.answer.items; track $index) {
                        <tr
                          data-testid="simulation-row"
                          [attr.data-account]="accountCode(item.accountId)"
                          [attr.data-base]="item.base"
                          [attr.data-annual]="item.annual"
                          [attr.data-change]="item.change"
                        >
                          <th scope="row" class="col-cell">{{ cellText(item) }}</th>
                          <td class="num amount">{{ amount(item.base) }}</td>
                          @for (month of months; track month) {
                            <td class="num amount" [attr.data-month]="month">{{ amount(item.months[month - 1]) }}</td>
                          }
                          <td class="num amount" data-testid="row-annual">{{ amount(item.annual) }}</td>
                          <td class="num amount" [attr.data-sign]="sign(item.change)">{{ signed(item.change) }}</td>
                        </tr>
                      }
                    </tbody>
                    @if (effect(); as effect) {
                      <tfoot>
                        <tr data-testid="effect-row" [attr.data-direction]="effect.direction">
                          <th scope="row" class="col-cell">{{ 'reporting.simulation.effect.row' | translate }}</th>
                          <td [attr.colspan]="months.length + 3" class="effect">
                            <span data-testid="effect-current">
                              {{ 'reporting.simulation.effect.current' | translate }}: {{ money(effect.base) }}
                            </span>
                            <span data-testid="effect-projected">
                              {{ 'reporting.simulation.effect.projected' | translate }}: {{ money(effect.projected) }}
                            </span>
                            <span data-testid="effect-variation">
                              {{ 'reporting.simulation.effect.variation' | translate }}: {{ signed(effect.variation) }} ·
                              {{ 'reporting.simulation.effect.' + effect.direction | translate }}
                            </span>
                            @if (scoped()) {
                              <span class="legend" data-testid="effect-scope">{{ 'reporting.simulation.effect.scope' | translate }}</span>
                            }
                          </td>
                        </tr>
                      </tfoot>
                    }
                  </table>
                </div>
              </bba-card>

              <bba-card [heading]="'reporting.simulation.apply.heading' | translate">
                @if (targets().length === 0) {
                  <p class="text-secondary" data-testid="apply-none">{{ 'reporting.simulation.apply.none' | translate }}</p>
                } @else {
                  <p class="legend">{{ 'reporting.simulation.apply.hint' | translate }}</p>
                  <bba-radio-group
                    data-testid="apply-target"
                    [label]="'reporting.simulation.apply.target' | translate"
                    [control]="targetControl"
                    [options]="targets()"
                  />
                  @if (targetControl.value === 'segment') {
                    @if (segments().length === 0) {
                      <p class="text-secondary" data-testid="no-segments">
                        {{ 'reporting.simulation.apply.noSegments' | translate: { year: result.answer.year } }}
                      </p>
                    } @else {
                      <bba-select
                        class="segment"
                        data-testid="apply-segment"
                        [label]="'reporting.simulation.apply.segment' | translate"
                        [control]="segmentControl"
                        [options]="segmentOptions()"
                      />
                    }
                  }
                  @if (applyBlocked(); as blocked) {
                    <p class="problem" data-testid="apply-blocked">{{ 'reporting.simulation.apply.blocked.' + blocked | translate }}</p>
                  }
                  <div class="actions">
                    <bba-button
                      variant="filled"
                      icon="check"
                      data-testid="apply"
                      [label]="'reporting.simulation.apply.button' | translate"
                      [loading]="applying()"
                      [disabled]="!applicable()"
                      (clicked)="apply()"
                    />
                  </div>
                }
              </bba-card>
            }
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
    .filters {
      display: flex;
      flex-wrap: wrap;
      align-items: flex-start;
      gap: var(--space-3);
    }
    .year {
      flex: 0 0 9rem;
    }
    .dimension {
      flex: 1 1 13rem;
      max-width: 18rem;
      @include bp.down(xs) {
        flex: 1 1 100%;
        max-width: none;
      }
    }
    .families {
      flex: 1 1 18rem;
    }
    .legend {
      margin: 0 0 var(--space-2);
      color: var(--text-secondary);
      font-size: var(--font-size-caption);
    }
    .summary {
      margin: 0 0 var(--space-3);
    }
    .actions {
      display: flex;
      flex-wrap: wrap;
      gap: var(--space-2);
    }
    .segment {
      display: block;
      max-width: 24rem;
      margin-bottom: var(--space-3);
    }
    .problem {
      margin: 0 0 var(--space-3);
      color: var(--danger);
      font-size: var(--font-size-caption);
    }
    .grid {
      min-width: 76rem;
    }
    .period {
      display: block;
      max-width: 14rem;
      margin-bottom: var(--space-3);
    }
    .effect {
      display: flex;
      flex-wrap: wrap;
      gap: var(--space-2) var(--space-6);
    }
    .effect .legend {
      flex: 1 1 100%;
      margin: 0;
    }
    .grid .col-cell {
      width: 18rem;
      font-weight: var(--font-weight-regular);
      white-space: normal;
      overflow-wrap: anywhere;
    }
    .amount {
      font-variant-numeric: tabular-nums;
      white-space: nowrap;
    }
  `
})
export class BudgetSimulationPage implements OnInit {
  readonly anio = input<string | undefined>();
  /** `?mes=`: the month the effect on the result before tax is read for (BR-REP-038); none is the whole year. */
  readonly mes = input<string | undefined>();

  private readonly api = inject(RepApi);
  private readonly coa = inject(CoaApi);
  private readonly dim = inject(DimApi);
  private readonly router = inject(Router);
  private readonly destroy = inject(DestroyRef);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  protected readonly session = inject(SessionStore);

  private readonly today = todayInGuatemala();
  protected readonly months = Array.from({ length: 12 }, (_, index) => index + 1);
  protected readonly years: SelectOption[] = yearChoices(this.today).map((year) => ({ value: String(year), label: String(year) }));
  protected readonly familyOptions = FAMILIES.map((family) => ({
    value: family,
    label: this.translate.instant(`reporting.simulation.base.family.${family}`) as string
  }));
  protected readonly unassigned = this.translate.instant('reporting.simulation.unassigned') as string;

  private readonly canPrepare = this.session.can('budget.prepare');
  private readonly canSegments = this.session.can('budget.read') || this.session.can('budget_segment.prepare');

  protected readonly yearControl = new FormControl<string | null>(null);
  protected readonly periodControl = new FormControl<string | null>('0');
  protected readonly families = signal<readonly string[]>(DEFAULT_FAMILIES);
  protected readonly costCenterControl = new FormControl<string | null>(null);
  protected readonly businessLineControl = new FormControl<string | null>(null);
  protected readonly lookups = signal<Lookups>(Lookups.EMPTY);
  protected readonly baseLoad = signal<BaseLoad>({ state: 'idle' });
  protected readonly calculating = signal(false);
  protected readonly applying = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);
  protected readonly calculated = signal<Calculated | null>(null);
  protected readonly segments = signal<BudgetSegmentItem[]>([]);
  protected readonly targetControl = new FormControl<string | null>(null);
  protected readonly segmentControl = new FormControl<string | null>(null);
  private readonly parameters = signal<ParametersState>({ parameters: NEUTRAL, problem: null });
  private readonly createKey = new IdempotencyKey();
  private generation = 0;

  /** `?anio=`, else next year: its base is this year's actual (UC-REP-044). */
  protected readonly year = computed(() => (/^\d{4}$/.test(this.anio() ?? '') ? Number(this.anio()) : Number(this.today.slice(0, 4)) + 1));
  protected readonly base = computed(() => {
    const load = this.baseLoad();
    return load.state === 'ready' ? load.base : null;
  });
  protected readonly cells = computed(() => distinctCells(this.base()?.items ?? []));
  protected readonly baseAnnual = computed(() => (this.base()?.items ?? []).reduce((sum, item) => sum + item.annual, 0));
  protected readonly problem = computed(() => this.parameters().problem);

  /** BR-REP-038: "Todo el año" or one of the twelve months. */
  protected readonly periodOptions: SelectOption[] = [
    { value: '0', label: this.translate.instant('reporting.simulation.effect.wholeYear') as string },
    ...Array.from({ length: 12 }, (_, index) => ({
      value: String(index + 1),
      label: this.translate.instant(`reporting.month.${index + 1}`) as string
    }))
  ];
  /** The result is read for one cost centre or business line, not the whole company. */
  protected readonly scoped = computed(() => {
    const choice = this.calculated()?.choice;
    return !!(choice?.costCenterId || choice?.businessLineId);
  });
  protected readonly month = computed(() => periodMonth(this.mes()));
  protected readonly monthName = computed(() =>
    this.month() === 0 ? '' : (this.translate.instant(`reporting.month.${this.month()}`) as string)
  );
  /** The result before tax of the period chosen: the base year's actual, the projection, their variation and its direction. */
  protected readonly effect = computed(() => {
    const result = this.calculated()?.answer.resultBeforeTax;
    return result ? resultEffect(result, this.month()) : null;
  });

  protected readonly costCenterOptions = computed(() => this.dimensionOptions(this.lookups().costCenters));
  protected readonly businessLineOptions = computed(() => this.dimensionOptions(this.lookups().businessLines));

  /** The places a result may go: a whole draft for who prepares versions, a segment draft for who prepares segments (UC-REP-013, UC-REP-035). */
  protected readonly targets = computed<RadioOption[]>(() => {
    const options: RadioOption[] = [];
    if (this.canPrepare) {
      options.push({ value: 'draft', label: this.translate.instant('reporting.simulation.apply.draft') as string });
    }
    if (this.canSegments) {
      options.push({ value: 'segment', label: this.translate.instant('reporting.simulation.apply.segmentTarget') as string });
    }
    return options;
  });
  protected readonly segmentOptions = computed<SelectOption[]>(() =>
    this.segments().map((segment) => ({
      value: segment.id,
      label: this.translate.instant('reporting.simulation.apply.segmentItem', { number: segment.number, scope: segment.scope }) as string
    }))
  );

  private readonly targetValue = signal<string | null>(null);
  private readonly segmentValue = signal<string | null>(null);

  /** Why "Aplicar" is not offered for the target (a key of `reporting.simulation.apply.blocked`), or null. */
  protected readonly applyBlocked = computed<string | null>(() => {
    const result = this.calculated();
    if (!result) return null;
    if (this.targetValue() === 'draft' && !workableYear(result.answer.year, this.today)) return 'YEAR';
    return null;
  });
  protected readonly applicable = computed(() => {
    const result = this.calculated();
    if (!result || this.applying() || this.applyBlocked() !== null || result.answer.items.length === 0) return false;
    if (this.targetValue() === 'segment') return this.segmentValue() !== null;
    return this.targetValue() === 'draft';
  });

  constructor() {
    effect(() => {
      const year = this.year();
      untracked(() => this.yearControl.setValue(String(year), { emitEvent: false }));
    });
    effect(() => {
      const month = this.month();
      untracked(() => this.periodControl.setValue(String(month), { emitEvent: false }));
    });
  }

  ngOnInit(): void {
    this.yearControl.setValue(String(this.year()), { emitEvent: false });
    this.yearControl.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((year) => {
      this.baseLoad.set({ state: 'idle' });
      this.calculated.set(null);
      void this.router.navigate([], { queryParams: { anio: year }, queryParamsHandling: 'merge' });
    });
    this.periodControl.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((month) => {
      void this.router.navigate([], { queryParams: { mes: month && month !== '0' ? month : null }, queryParamsHandling: 'merge' });
    });
    this.targetControl.setValue(this.targets()[0]?.value ?? null, { emitEvent: false });
    this.targetValue.set(this.targetControl.value);
    this.targetControl.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((target) => {
      this.targetValue.set(target);
      if (target === 'segment') void this.loadSegments();
    });
    this.segmentControl.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => this.segmentValue.set(value));
    void loadLookups(this.coa, this.dim, {
      accounts: this.session.can('account.read'),
      dimensions: this.session.can('dimension.read')
    }).then((lookups) => this.lookups.set(lookups));
  }

  private dimensionOptions(values: ReadonlyMap<string, { code: string; name: string }>): SelectOption[] {
    const options = [...values.entries()]
      .sort((a, b) => a[1].code.localeCompare(b[1].code))
      .map(([id, value]) => ({ value: id, label: `${value.code} · ${value.name}` }));
    return [{ value: 'none', label: this.unassigned }, ...options];
  }

  /** A total with its currency (`Q 1,234.56`). */
  protected money(cents: number): string {
    return formatAmount(cents);
  }

  /** A month's figure inside the table, with no currency in each cell (`1,234.56`). */
  protected amount(cents: number): string {
    return formatMoney(cents);
  }

  protected count(value: number): string {
    return formatCount(value);
  }

  /** A change with its sign in the text (never colour alone). */
  protected signed(cents: number): string {
    return cents > 0 ? `+${formatAmount(cents)}` : formatAmount(cents);
  }

  protected sign(cents: number): string {
    return changeSign(cents);
  }

  protected accountCode(accountId: string): string {
    return this.lookups().accounts.get(accountId)?.code ?? accountId.slice(0, 8);
  }

  protected cellText(item: { accountId: string; costCenterId?: string | null; businessLineId?: string | null }): string {
    return this.lookups().cell(item.accountId, item.costCenterId, item.businessLineId, this.unassigned);
  }

  protected parametersChanged(state: ParametersState): void {
    this.parameters.set(state);
    this.calculated.set(null);
    this.failure.set(null);
  }

  /** "Cargar base" (UC-REP-044): last year's actual by cell for the families and the dimensions chosen. */
  protected async loadBase(): Promise<void> {
    const families = [...this.families()].sort();
    if (families.length === 0) return;
    const generation = ++this.generation;
    this.baseLoad.set({ state: 'loading' });
    this.calculated.set(null);
    this.failure.set(null);
    const center = this.costCenterControl.value;
    const line = this.businessLineControl.value;
    try {
      const base = await firstValueFrom(
        this.api.getBudgetBase({
          path: { year: Number(this.yearControl.value) },
          query: { families: families.join(','), ...(center ? { costCenterId: center } : {}), ...(line ? { businessLineId: line } : {}) }
        })
      );
      if (generation === this.generation) this.baseLoad.set({ state: 'ready', base });
    } catch (error) {
      if (generation === this.generation) this.baseLoad.set({ state: 'error', error: toApiError(error) });
    }
  }

  private choice(base: BudgetBaseResponse): BaseChoice {
    return {
      baseYear: base.baseYear,
      decemberBasis: base.decemberBasis,
      families: base.families,
      costCenterId: this.costCenterControl.value && this.costCenterControl.value !== 'none' ? this.costCenterControl.value : null,
      businessLineId: this.businessLineControl.value && this.businessLineControl.value !== 'none' ? this.businessLineControl.value : null
    };
  }

  /** "Calcular" (UC-REP-045): nothing is stored; the answer is shown beside the base's annual amounts. */
  protected async calculate(): Promise<void> {
    const base = this.base();
    const state = this.parameters();
    if (!base || state.problem !== null || this.calculating()) return;
    this.calculating.set(true);
    this.failure.set(null);
    try {
      const answer = await firstValueFrom(
        this.api.simulateBudget(simulationRequest(base.year, base.items, state.parameters, this.choice(base)))
      );
      this.calculated.set({ answer, parameters: state.parameters, choice: this.choice(base) });
      if (this.targetControl.value === 'segment') void this.loadSegments();
    } catch (error) {
      this.failure.set(this.refusal(toApiError(error)));
    } finally {
      this.calculating.set(false);
    }
  }

  /** The text of a refusal: REP_BUDGET_SIMULATION_INVALID names its reason, in words, with the cell and month it concerns. */
  private refusal(failed: ApiError): { key: string; params: Record<string, unknown> } {
    const params = refusalParams(
      failed,
      (month) => this.translate.instant(`reporting.month.${month}`) as string,
      (accountId, costCenterId, businessLineId) => this.lookups().cell(accountId, costCenterId, businessLineId, this.unassigned)
    );
    if (typeof params['index'] === 'number') params['number'] = (params['index'] as number) + 1;
    if (failed.code === 'REP_BUDGET_SIMULATION_INVALID' && typeof params['reason'] === 'string') {
      params['reason'] = this.translate.instant(`reporting.simulation.reason.${params['reason']}`, params) as string;
    }
    return { key: errorKey(failed.code), params };
  }

  private async loadSegments(): Promise<void> {
    const year = this.calculated()?.answer.year;
    if (!year) return;
    try {
      const answer = await firstValueFrom(this.api.listBudgetSegments({ query: { year, status: 'BORRADOR' } }));
      this.segments.set(answer.items.filter((item) => item.status === 'BORRADOR'));
      this.segmentControl.setValue(this.segments()[0]?.id ?? null);
    } catch {
      this.segments.set([]);
      this.segmentControl.setValue(null);
    }
  }

  /** The lines of the result as UC-REP-013 and UC-REP-035 take them: each cell with its twelve months. */
  private lines(result: Calculated) {
    return result.answer.items.map((item) => ({
      accountId: item.accountId,
      costCenterId: item.costCenterId ?? null,
      businessLineId: item.businessLineId ?? null,
      annual: item.annual,
      months: item.months
    }));
  }

  private record(result: Calculated): JsonNode {
    return simulationRecord(result.answer.year, result.choice, result.parameters) as unknown as JsonNode;
  }

  protected apply(): Promise<void> {
    return this.targetControl.value === 'segment' ? this.applyToSegment() : this.applyToDraft();
  }

  /**
   * "Aplicar a un borrador": the lines of the person's own draft of the year are replaced by the result; with none, a new version is
   * created first (a modification, with its reason, when the year already has a version in force, UC-REP-012). Whoever else has a
   * version in the works blocks it (BR-REP-015).
   */
  private async applyToDraft(): Promise<void> {
    const result = this.calculated();
    if (!result || this.applying()) return;
    this.applying.set(true);
    try {
      const year = result.answer.year;
      const list = await firstValueFrom(this.api.listBudgetVersions({ query: { year } }));
      const me = this.session.me()?.user.id ?? null;
      const mine = list.items.find((item) => item.status === 'BORRADOR' && item.createdBy.id === me) ?? null;
      const inTheWorks = list.items.some((item) => item.status === 'EN_APROBACION' || (item.status === 'BORRADOR' && item !== mine));
      if (inTheWorks) {
        this.failure.set({ key: errorKey('REP_BUDGET_VERSION_OPEN'), params: {} });
        return;
      }
      const modification = !mine && list.inForce ? list.inForce : null;
      const saved: { id: string | null } = { id: null };
      // A draft created by a first try whose lines then failed: "Confirmar" again replaces its lines instead of creating another,
      // which would be refused. Once the dialog closes, the next "Aplicar" finds that draft in the list.
      let target = mine ? { id: mine.id, version: mine.version } : null;
      await firstValueFrom(
        this.confirm.confirm({
          title: mine ? 'reporting.simulation.confirmDraft.titleReplace' : 'reporting.simulation.confirmDraft.titleNew',
          message: mine
            ? 'reporting.simulation.confirmDraft.messageReplace'
            : modification
              ? 'reporting.simulation.confirmDraft.messageModification'
              : 'reporting.simulation.confirmDraft.messageNew',
          params: { year, number: mine?.number ?? '', inForce: modification?.number ?? '', count: result.answer.items.length },
          confirmLabel: 'reporting.simulation.confirmDraft.confirm',
          icon: 'check',
          ...(modification ? { reason: { label: 'reporting.budgets.confirmModify.reason', maxLength: 200, singleLine: true } } : {}),
          errorParams: (error) => this.refusal(error).params,
          refresh: async () => {
            this.toast.success('reporting.simulation.done.draft', { year });
            await this.router.navigate(['/reportes/presupuestos', saved.id]);
          },
          action: async (reason) => {
            if (!target) {
              const created = await firstValueFrom(
                this.api.createBudgetVersion(
                  { header: { 'Idempotency-Key': this.createKey.current() } },
                  modification ? { year, reason: reason.trim() } : { year }
                )
              );
              this.createKey.renew();
              target = { id: created.id, version: created.version };
            }
            const replaced = await firstValueFrom(
              this.api.replaceBudgetLines(
                { path: { id: target.id }, header: { 'If-Match': `"${target.version}"` } },
                { lines: this.lines(result), simulation: this.record(result) }
              )
            );
            saved.id = replaced.id;
          }
        })
      );
    } catch (error) {
      this.failure.set(this.refusal(toApiError(error)));
    } finally {
      this.applying.set(false);
    }
  }

  /** "Aplicar a un segmento": the cells of the segment draft chosen are replaced by the result (UC-REP-035); the server refuses a cell outside its scope. */
  private async applyToSegment(): Promise<void> {
    const result = this.calculated();
    const segment = this.segments().find((item) => item.id === this.segmentControl.value);
    if (!result || !segment || this.applying()) return;
    this.applying.set(true);
    try {
      const saved: { id: string | null } = { id: null };
      await firstValueFrom(
        this.confirm.confirm({
          title: 'reporting.simulation.confirmSegment.title',
          message: 'reporting.simulation.confirmSegment.message',
          params: { number: segment.number, scope: segment.scope, count: result.answer.items.length },
          confirmLabel: 'reporting.simulation.confirmSegment.confirm',
          icon: 'check',
          errorParams: (error) => this.refusal(error).params,
          refresh: async () => {
            this.toast.success('reporting.simulation.done.segment', { number: segment.number });
            await this.router.navigate(['/reportes/segmentos-presupuestarios', saved.id]);
          },
          action: async () => {
            const replaced = await firstValueFrom(
              this.api.replaceBudgetSegmentLines(
                { path: { id: segment.id }, header: { 'If-Match': `"${segment.version}"` } },
                { lines: this.lines(result), simulation: this.record(result) }
              )
            );
            saved.id = replaced.id;
          }
        })
      );
    } catch (error) {
      this.failure.set(this.refusal(toApiError(error)));
    } finally {
      this.applying.set(false);
    }
  }
}
