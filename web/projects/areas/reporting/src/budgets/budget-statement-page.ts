import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { Router } from '@angular/router';
import type { BudgetIncomeStatementResponse, BudgetVersionListResponse } from '@bba/api';
import { CoaApi } from '@bba/api/coa';
import { DimApi } from '@bba/api/dim';
import { RepApi } from '@bba/api/rep';
import { type ApiError, OriginNav, SessionStore, toApiError } from '@bba/core';
import {
  BannerComponent,
  CardComponent,
  ErrorStateComponent,
  FiltersBarComponent,
  type SelectOption,
  SelectComponent,
  SpinnerComponent,
  formatAmount,
  formatMoney,
  todayInGuatemala,
  StatusTagComponent
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { Lookups, loadLookups } from './budget-lookups';
import { yearChoices } from './budget-rules';
import { extraSalesOf, goalOutcome, marginText, rowClass, showsOriginal } from './budget-statement-rules';
import { ReportHeaderComponent } from '../shared/report-header';

/** The sections where more than the budget is against the company: discounts, costs and expenses (BR-FIN-004). */
const COST_SECTIONS: ReadonlySet<string> = new Set(['SALES_DISCOUNTS', 'COST_OF_SALES', 'OPERATING_EXPENSES', 'FINANCIAL_EXPENSES']);

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; statement: BudgetIncomeStatementResponse };

/**
 * "Estado de resultados" of the budget (UC-REP-046, V270 N-29), the year's version in force or the one chosen (a draft too) as
 * BR-FIN-004's sections beside the Real, the Original (BR-REP-017) and the difference Real - Presupuesto, with "Meta anual de utilidad":
 * the goal, the projected result before tax, the surplus or shortfall and the extra sales the shortfall asks for (BR-REP-037). The
 * year, the version and the two dimensions are in the URL. For whoever holds `budget.read` and `report.read`; preliminary like the
 * income statement.
 */
@Component({
  selector: 'bba-budget-statement-page',
  imports: [
    StatusTagComponent,
    ReportHeaderComponent,
    FiltersBarComponent,
    SelectComponent,
    CardComponent,
    BannerComponent,
    SpinnerComponent,
    ErrorStateComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-report-header
      [title]="'reporting.budgetStatement.title' | translate"
      [subtitle]="'reporting.budgetStatement.subtitle' | translate"
      [preliminary]="true"
      [withCsv]="false"
      [back]="backOrigin"
    />

    <bba-filters-bar [active]="filtered()" (clear)="clearFilters()">
      <bba-select
        class="year"
        data-testid="year"
        [label]="'reporting.budgets.year' | translate"
        [control]="yearControl"
        [options]="years"
      />
      <bba-select
        class="version"
        data-testid="version"
        [label]="'reporting.budgetStatement.version' | translate"
        [control]="versionControl"
        [options]="versionOptions()"
        [emptyLabel]="'reporting.budgetStatement.inForce' | translate"
      />
      <bba-select
        class="dimension"
        data-testid="cost-center"
        [label]="'reporting.simulation.base.costCenter' | translate"
        [control]="costCenterControl"
        [options]="dimensionOptions('costCenters')"
        [emptyLabel]="'reporting.simulation.base.all' | translate"
      />
      <bba-select
        class="dimension"
        data-testid="business-line"
        [label]="'reporting.simulation.base.businessLine' | translate"
        [control]="businessLineControl"
        [options]="dimensionOptions('businessLines')"
        [emptyLabel]="'reporting.simulation.base.all' | translate"
      />
    </bba-filters-bar>

    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'reporting.common.loading' | translate" />
      }
      @case ('error') {
        <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
      }
      @default {
        @if (statement(); as s) {
          @if (!s.version) {
            <bba-banner tone="info" data-testid="no-budget">{{
              'reporting.budgetStatement.noBudget' | translate: { year: s.year }
            }}</bba-banner>
          } @else {
            <p class="summary" data-testid="statement-version">
              {{
                'reporting.budgetStatement.shown'
                  | translate
                    : { number: s.version.number, status: ('reporting.budgetStatus.' + s.version.status | translate), year: s.year }
              }}
              @if (s.originalNumber; as original) {
                {{ 'reporting.budgetStatement.original' | translate: { number: original } }}
              }
            </p>
          }

          <div class="table-wrap">
            <table class="data-table statement" data-testid="budget-statement">
              <caption class="sr-only">
                {{
                  'reporting.budgetStatement.title' | translate
                }}
              </caption>
              <thead>
                <tr>
                  <th scope="col">{{ 'reporting.common.concept' | translate }}</th>
                  <th scope="col" class="num">{{ 'reporting.budgetStatement.real' | translate }}</th>
                  @if (withOriginal()) {
                    <th scope="col" class="num">{{ 'reporting.budgetStatement.originalColumn' | translate }}</th>
                  }
                  @if (s.version) {
                    <th scope="col" class="num">{{ 'reporting.budgetStatement.budget' | translate }}</th>
                    <th scope="col" class="num">{{ 'reporting.budgetStatement.variation' | translate }}</th>
                  }
                </tr>
              </thead>
              <tbody>
                @for (section of s.sections; track section.key) {
                  <tr [class]="rowClass(section.key)" [attr.data-key]="section.key">
                    <th scope="row">{{ 'reporting.section.' + section.key | translate }}</th>
                    <td class="num amount" data-testid="section-real">{{ figure(section.real) }}</td>
                    @if (withOriginal()) {
                      <td class="num amount" data-testid="section-original">{{ figure(section.original) }}</td>
                    }
                    @if (s.version) {
                      <td class="num amount" data-testid="section-budget">{{ figure(section.budget) }}</td>
                      <td class="num amount" data-testid="section-variation">
                        {{ figure(section.variation) }}
                        @if (variance(section.key, section.variation); as result) {
                          <bba-status-tag
                            [tone]="result === 'FAVOURABLE' ? 'success' : 'danger'"
                            [label]="'reporting.budgetStatement.' + result | translate"
                          />
                        }
                      </td>
                    }
                  </tr>
                  @for (row of section.rows; track row.accountId) {
                    <tr class="detail" [attr.data-account]="accountCode(row.accountId)">
                      <th scope="row">
                        <span class="mono code">{{ accountCode(row.accountId) }}</span
                        >{{ accountName(row.accountId) }}
                      </th>
                      <td class="num amount">{{ figure(row.real) }}</td>
                      @if (withOriginal()) {
                        <td class="num amount">{{ figure(row.original) }}</td>
                      }
                      @if (s.version) {
                        <td class="num amount">{{ figure(row.budget) }}</td>
                        <td class="num amount">
                          {{ figure(row.variation) }}
                          @if (variance(section.key, row.variation); as result) {
                            <bba-status-tag
                              [tone]="result === 'FAVOURABLE' ? 'success' : 'danger'"
                              [label]="'reporting.budgetStatement.' + result | translate"
                            />
                          }
                        </td>
                      }
                    </tr>
                  }
                }
              </tbody>
            </table>
          </div>

          <bba-card [heading]="'reporting.budgetStatement.goal.heading' | translate">
            @if (s.goal; as goal) {
              <dl class="goal" data-testid="goal">
                <div>
                  <dt>{{ 'reporting.budgetStatement.goal.goal' | translate }}</dt>
                  <dd data-testid="goal-value">{{ money(goal.goal) }}</dd>
                </div>
                <div>
                  <dt>{{ 'reporting.budgetStatement.goal.projected' | translate }}</dt>
                  <dd data-testid="goal-projected">{{ money(goal.projected) }}</dd>
                </div>
                <div>
                  @switch (outcome(goal)) {
                    @case ('SHORTFALL') {
                      <dt>{{ 'reporting.budgetStatement.goal.shortfall' | translate }}</dt>
                      <dd data-testid="goal-shortfall">{{ money(-goal.difference) }}</dd>
                    }
                    @case ('SURPLUS') {
                      <dt>{{ 'reporting.budgetStatement.goal.surplus' | translate }}</dt>
                      <dd data-testid="goal-surplus">{{ money(goal.difference) }}</dd>
                    }
                    @default {
                      <dt>{{ 'reporting.budgetStatement.goal.met' | translate }}</dt>
                      <dd data-testid="goal-met">{{ money(0) }}</dd>
                    }
                  }
                </div>
                @if (extraSales(goal); as extra) {
                  <div>
                    <dt>{{ 'reporting.budgetStatement.goal.extraSales' | translate }}</dt>
                    <dd data-testid="goal-extra-sales">{{ money(extra) }}</dd>
                  </div>
                }
              </dl>
              @if (extraSales(goal) !== null) {
                <p class="text-secondary" data-testid="goal-extra-note">
                  {{ 'reporting.budgetStatement.goal.extraNote' | translate: { margin: margin(goal.grossMarginBp) } }}
                </p>
              } @else if (outcome(goal) === 'SHORTFALL') {
                <p class="text-secondary" data-testid="goal-no-margin">{{ 'reporting.budgetStatement.goal.noMargin' | translate }}</p>
              }
            } @else if (filtered()) {
              <p class="text-secondary" data-testid="goal-filtered">{{ 'reporting.budgetStatement.goal.filtered' | translate }}</p>
            } @else {
              <p class="text-secondary" data-testid="goal-none">{{ 'reporting.budgetStatement.goal.none' | translate }}</p>
            }
          </bba-card>
        }
      }
    }
  `,
  styleUrl: './budget-statement-page.scss'
})
export class BudgetStatementPage implements OnInit {
  readonly anio = input<string | undefined>();
  readonly version = input<string | undefined>();
  readonly centro = input<string | undefined>();
  readonly linea = input<string | undefined>();

  private readonly api = inject(RepApi);
  private readonly coa = inject(CoaApi);
  private readonly dim = inject(DimApi);
  private readonly router = inject(Router);
  private readonly destroy = inject(DestroyRef);
  private readonly translate = inject(TranslateService);
  private readonly origin = inject(OriginNav);
  /** "Volver a Presupuestos" (UX-2), or the plan's list on a direct link. */
  protected readonly backOrigin = this.origin.back({
    url: '/reportes/presupuestos',
    label: this.translate.instant('reporting.budgets.title') as string
  });
  protected readonly session = inject(SessionStore);

  private readonly today = todayInGuatemala();
  /**
   * Whether a variation (real less budget) is for or against the company: more income than budgeted is "A favor", more cost or
   * expense than budgeted is "En contra" (REP-16). Costs are positive in the statement (BR-FIN-004). Null when there is none.
   */
  protected variance(section: string, variation: number | null | undefined): 'FAVOURABLE' | 'UNFAVOURABLE' | null {
    if (!variation) return null;
    const cost = COST_SECTIONS.has(section);
    return variation > 0 !== cost ? 'FAVOURABLE' : 'UNFAVOURABLE';
  }

  protected readonly years: SelectOption[] = yearChoices(this.today).map((year) => ({ value: String(year), label: String(year) }));
  protected readonly yearControl = new FormControl<string | null>(null);
  protected readonly versionControl = new FormControl<string | null>(null);
  protected readonly costCenterControl = new FormControl<string | null>(null);
  protected readonly businessLineControl = new FormControl<string | null>(null);
  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly lookups = signal<Lookups>(Lookups.EMPTY);
  private readonly versions = signal<BudgetVersionListResponse | null>(null);
  private generation = 0;

  protected readonly year = computed(() => (/^\d{4}$/.test(this.anio() ?? '') ? Number(this.anio()) : Number(this.today.slice(0, 4))));
  protected readonly statement = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.statement : null;
  });
  protected readonly withOriginal = computed(() => showsOriginal(this.statement()?.sections ?? []));
  protected readonly filtered = computed(() => !!this.centro() || !!this.linea());
  protected readonly versionOptions = computed<SelectOption[]>(() =>
    (this.versions()?.items ?? [])
      .filter((item) => item.status !== 'DESCARTADA')
      .map((item) => ({
        value: item.id,
        label: this.translate.instant('reporting.budgetStatement.versionItem', {
          number: item.number,
          status: this.translate.instant(`reporting.budgetStatus.${item.status}`)
        }) as string
      }))
  );

  protected readonly rowClass = rowClass;

  constructor() {
    effect(() => {
      this.anio();
      this.version();
      this.centro();
      this.linea();
      untracked(() => void this.reload());
    });
    effect(() => {
      const year = this.year();
      untracked(() => void this.loadVersions(year));
    });
  }

  ngOnInit(): void {
    this.yearControl.setValue(String(this.year()), { emitEvent: false });
    this.versionControl.setValue(this.version() ?? null, { emitEvent: false });
    this.costCenterControl.setValue(this.centro() ?? null, { emitEvent: false });
    this.businessLineControl.setValue(this.linea() ?? null, { emitEvent: false });
    this.yearControl.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((year) => this.navigate({ anio: year, version: null }));
    this.versionControl.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((id) => this.navigate({ version: id }));
    this.costCenterControl.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((id) => this.navigate({ centro: id }));
    this.businessLineControl.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((id) => this.navigate({ linea: id }));
    void loadLookups(this.coa, this.dim, {
      accounts: this.session.can('account.read'),
      dimensions: this.session.can('dimension.read')
    }).then((lookups) => this.lookups.set(lookups));
  }

  private navigate(params: Record<string, string | null>): void {
    void this.router.navigate([], { queryParams: params, queryParamsHandling: 'merge' });
  }

  protected clearFilters(): void {
    this.costCenterControl.setValue(null, { emitEvent: false });
    this.businessLineControl.setValue(null, { emitEvent: false });
    this.navigate({ centro: null, linea: null });
  }

  protected dimensionOptions(kind: 'costCenters' | 'businessLines'): SelectOption[] {
    const values = kind === 'costCenters' ? this.lookups().costCenters : this.lookups().businessLines;
    return [
      { value: 'none', label: this.translate.instant('reporting.simulation.unassigned') as string },
      ...[...values.entries()]
        .sort((a, b) => a[1].code.localeCompare(b[1].code))
        .map(([id, value]) => ({ value: id, label: `${value.code} · ${value.name}` }))
    ];
  }

  /** The goal's figures with their currency (`Q 25,000.00`). */
  protected money(cents: number): string {
    return formatAmount(cents);
  }

  /** A figure of the statement, a dash when the API leaves it out (no original, no version). */
  protected figure(cents: number | null | undefined): string {
    return cents === null || cents === undefined ? '—' : formatMoney(cents);
  }

  protected accountCode(id: string): string {
    return this.lookups().accounts.get(id)?.code ?? id.slice(0, 8);
  }

  protected accountName(id: string): string {
    return this.lookups().accounts.get(id)?.name ?? '';
  }

  protected outcome = goalOutcome;
  protected extraSales = extraSalesOf;
  protected margin(bp: number | null | undefined): string {
    return marginText(bp) ?? '—';
  }

  private async loadVersions(year: number): Promise<void> {
    try {
      this.versions.set(await firstValueFrom(this.api.listBudgetVersions({ query: { year } })));
    } catch {
      this.versions.set(null);
    }
  }

  protected async reload(): Promise<void> {
    const generation = ++this.generation;
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    const version = this.version();
    const center = this.centro();
    const line = this.linea();
    try {
      const statement = await firstValueFrom(
        this.api.getBudgetIncomeStatement({
          query: {
            year: this.year(),
            ...(version ? { versionId: version } : {}),
            ...(center ? { costCenterId: center } : {}),
            ...(line ? { businessLineId: line } : {})
          }
        })
      );
      if (generation === this.generation) this.load.set({ state: 'ready', statement });
    } catch (error) {
      if (generation === this.generation) this.load.set({ state: 'error', error: toApiError(error) });
    }
  }
}
