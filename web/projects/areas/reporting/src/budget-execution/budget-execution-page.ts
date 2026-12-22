import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { NgTemplateOutlet } from '@angular/common';
import { RouterLink } from '@angular/router';
import type { BudgetExecutionGroup, BudgetExecutionResponse, BudgetExecutionRow } from '@bba/api';
import { DimApi } from '@bba/api/dim';
import { RepApi } from '@bba/api/rep';
import { SessionStore, OriginNav } from '@bba/core';
import {
  ButtonComponent,
  ErrorStateComponent,
  KpiTileComponent,
  SelectComponent,
  type SelectOption,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  TabsComponent,
  type TabLink,
  formatInstant,
  formatMoney,
  InfoTipComponent
} from '@bba/ui';
import { TranslatePipe } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { Loader } from '../shared/loader';
import { MonthsFilterComponent } from '../shared/months-filter';
import { MonthsPage } from '../shared/months-page';
import { monthsText } from '../shared/range-text';
import { type CsvRequest, ReportHeaderComponent } from '../shared/report-header';
import { variationText } from '../shared/share';
import {
  GROUPS,
  NONE,
  STATES,
  STATE_TONES,
  VIEWS,
  type BudgetState,
  type ExecutionView,
  executionQuery,
  runsOf,
  viewOf,
  viewParam
} from './execution';

const PAGE_SIZE = 200;
const ROUTE = '/reportes/ejecucion-y-alertas';

/**
 * "Ejecución y alertas" (UC-REP-016, BR-REP-028): for a range of whole months of one year (`?anio=2026&de=1&a=11`) the year's budget
 * in force against the books, in four tabs kept in the address (`?vista=`): the groups, the cells (account x cost centre x business
 * line, "Sin asignar" when empty), the alerts by month and the year before beside it. A strip above the tabs adds up the cells on
 * the debit side and counts them by state; the filters (centre, line, group, and an account chosen from a row) apply to every tab.
 * The state is a status tag in words, never the colour alone. Preliminary, as the income statement; CSV and print.
 */
@Component({
  selector: 'bba-budget-execution-page',
  imports: [
    InfoTipComponent,
    ReportHeaderComponent,
    MonthsFilterComponent,
    SelectComponent,
    TabsComponent,
    KpiTileComponent,
    TableComponent,
    StatusTagComponent,
    ButtonComponent,
    SpinnerComponent,
    ErrorStateComponent,
    RouterLink,
    NgTemplateOutlet,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './budget-execution-page.html',
  styleUrl: './budget-execution-page.scss'
})
export class BudgetExecutionPage extends MonthsPage implements OnInit {
  protected readonly origin = inject(OriginNav);
  readonly vista = input<string | undefined>();
  readonly centro = input<string | undefined>();
  readonly linea = input<string | undefined>();
  readonly grupo = input<string | undefined>();
  readonly cuenta = input<string | undefined>();

  private readonly api = inject(RepApi);
  private readonly dim = inject(DimApi);
  private readonly session = inject(SessionStore);
  private readonly destroy = inject(DestroyRef);

  protected readonly loader = new Loader<BudgetExecutionResponse>();
  protected readonly report = computed(() => this.loader.data);
  protected readonly view = computed<ExecutionView>(() => viewOf(this.vista()));
  protected readonly rangeText = computed(() => monthsText(this.translate, this.range()));
  protected readonly query = computed(() =>
    executionQuery(this.range().year, this.range().from, this.range().to, this.view(), {
      centro: this.centro(),
      linea: this.linea(),
      grupo: this.grupo(),
      cuenta: this.cuenta()
    })
  );
  protected readonly csv = computed<CsvRequest>(() => ({ path: 'budget-execution', query: this.query() }));
  protected readonly tabs = computed<TabLink[]>(() =>
    VIEWS.map((view) => ({
      id: view.param,
      label: this.translate.instant(`reporting.budgetExecution.tab.${view.key}`) as string,
      route: ROUTE,
      queryParams: { vista: view.param },
      active: view.key === this.view()
    }))
  );
  /** The cells in runs of their group, for the cells and the year before. */
  protected readonly runs = computed(() => runsOf(this.report()?.rows ?? []));
  /** The account a row chose (`?cuenta=`), named from the rows when they carry it. */
  protected readonly account = computed(() => this.report()?.rows.find((row) => row.account.id === this.cuenta())?.account ?? null);
  protected readonly filtered = computed(() => !!(this.centro() || this.linea() || this.grupo() || this.cuenta()));

  protected readonly centerControl = new FormControl<string | null>(null);
  protected readonly lineControl = new FormControl<string | null>(null);
  protected readonly groupControl = new FormControl<string | null>(null);
  protected readonly centers = signal<readonly SelectOption[]>([]);
  protected readonly lines = signal<readonly SelectOption[]>([]);
  protected readonly canFilterDimensions = this.session.can('dimension.read');
  protected readonly groupOptions = computed<SelectOption[]>(() =>
    GROUPS.map((group) => ({ value: group, label: this.translate.instant(`reporting.budgetSection.${group}`) as string }))
  );
  protected readonly states = STATES;

  protected readonly formatMoney = formatMoney;
  protected readonly variationText = variationText;

  constructor() {
    super();
    effect(() => {
      this.query();
      untracked(() => void this.reload());
    });
    effect(() => {
      this.centerControl.setValue(this.centro() ?? null, { emitEvent: false });
      this.lineControl.setValue(this.linea() ?? null, { emitEvent: false });
      this.groupControl.setValue(this.grupo() ?? null, { emitEvent: false });
    });
  }

  ngOnInit(): void {
    const changed = (param: string, control: FormControl<string | null>) =>
      control.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => this.navigate({ [param]: value }));
    changed('centro', this.centerControl);
    changed('linea', this.lineControl);
    changed('grupo', this.groupControl);
    if (this.canFilterDimensions) void this.loadDimensions();
  }

  protected reload(): Promise<void> {
    return this.loader.run(() => firstValueFrom(this.api.getBudgetExecution({ query: this.query() })));
  }

  /** Every cost centre and business line, inactive ones too (a cell may have spent in one that is inactive now); "Sin asignar" first. */
  private async loadDimensions(): Promise<void> {
    const unassigned: SelectOption = { value: NONE, label: this.translate.instant('reporting.budgetExecution.unassigned') as string };
    const [centers, lines] = await Promise.all([this.values('cost-centers'), this.values('business-lines')]);
    this.centers.set([unassigned, ...centers]);
    this.lines.set([unassigned, ...lines]);
    this.centerControl.setValue(this.centro() ?? null, { emitEvent: false });
    this.lineControl.setValue(this.linea() ?? null, { emitEvent: false });
  }

  private async values(kind: 'cost-centers' | 'business-lines'): Promise<SelectOption[]> {
    try {
      const options: SelectOption[] = [];
      for (let page = 1; ; page++) {
        const answer = await firstValueFrom(this.dim.listDimensionValues({ path: { kind }, query: { page, size: PAGE_SIZE } }));
        options.push(...answer.items.map((item) => ({ value: item.id, label: `${item.code} · ${item.name}` })));
        if (!answer.page.hasNext) return options;
      }
    } catch {
      return [];
    }
  }

  protected clearAccount(): void {
    this.navigate({ cuenta: null });
  }

  protected clearFilters(): void {
    this.navigate({ centro: null, linea: null, grupo: null, cuenta: null });
  }

  protected stateTone(state: BudgetState | null | undefined) {
    return state ? STATE_TONES[state] : 'neutral';
  }

  protected viewKey(): string {
    return viewParam(this.view());
  }

  /** The day a version was approved, in Guatemala ("02/03/2026"), from the instant the API sends; "—" with none. */
  protected approvedOn(instant: string | null | undefined): string {
    return instant ? formatInstant(instant).slice(0, 10) : '—';
  }

  /** A month's name ("Enero"). */
  protected monthName(month: number | null | undefined): string {
    return month ? (this.translate.instant(`reporting.month.${month}`) as string) : '';
  }

  /** A cost centre or business line as "01 · Nombre", or "Sin asignar" when the cell has none (BR-DIM-002). */
  protected dimensionText(value: { code: string; name: string } | null | undefined): string {
    return value ? `${value.code} · ${value.name}` : (this.translate.instant('reporting.budgetExecution.unassigned') as string);
  }

  protected rowName(row: BudgetExecutionRow): string {
    return `${row.account.code} ${row.account.name}`;
  }

  protected countOf(report: BudgetExecutionResponse, state: BudgetState): number {
    return report.metrics.states[state] ?? 0;
  }

  protected groupName(group: BudgetExecutionGroup | string): string {
    return this.translate.instant(`reporting.budgetSection.${typeof group === 'string' ? group : group.key}`) as string;
  }
}
