import { NgTemplateOutlet } from '@angular/common';
import { ChangeDetectionStrategy, Component, computed, effect, inject, input, untracked } from '@angular/core';
import type { IncomeStatementResponse } from '@bba/api';
import { FinApi } from '@bba/api/fin';
import { BannerComponent, ErrorStateComponent, SpinnerComponent, TableComponent, formatMoney } from '@bba/ui';
import { TranslatePipe } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { type Comparison, comparisonFits, comparisonParam, incomeComparison } from '../shared/compare';
import { CompareFilterComponent } from '../shared/compare-filter';
import { type DimensionParams, DimensionFilterComponent, dimensionQuery } from '../shared/dimension-filter';
import { Loader } from '../shared/loader';
import { type MonthRange, yearMonth } from '../shared/months';
import { MonthsFilterComponent } from '../shared/months-filter';
import { MonthsPage } from '../shared/months-page';
import { monthsText } from '../shared/range-text';
import { type CsvRequest, ReportHeaderComponent } from '../shared/report-header';
import { figureOrDash, variationText } from '../shared/share';
import { looseRows, rowsOfGroup } from '../shared/statement-groups';

/** The sections the API computes from the others: they read as subtotals, the last one as the result. */
const COMPUTED = new Set(['NET_SALES', 'GROSS_PROFIT', 'OPERATING_RESULT']);
const RESULT = 'RESULT_BEFORE_TAX';

/**
 * The income statement (UC-FIN-004) of a range of months: each section of BR-FIN-004 with its accounts as detail, down to the
 * result before ISR, beside a comparative (BR-FIN-010: the same months a year earlier unless the person chose another period or none).
 * Preliminary until the accountant reviews the composition. The range and the comparison are in the URL
 * (`?anio=2026&de=1&a=11&comparar=2026-01:2026-02`, `comparar=no` without one).
 */
@Component({
  selector: 'bba-income-statement-page',
  imports: [
    NgTemplateOutlet,
    ReportHeaderComponent,
    MonthsFilterComponent,
    CompareFilterComponent,
    DimensionFilterComponent,
    TableComponent,
    BannerComponent,
    SpinnerComponent,
    ErrorStateComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './income-statement-page.html',
  styleUrl: './income-statement-page.scss'
})
export class IncomeStatementPage extends MonthsPage {
  readonly comparar = input<string | undefined>();
  /** The dimension filters of BR-FIN-016, in the URL (`?region=&sucursal=&centro=&linea=`). */
  readonly region = input<string | undefined>();
  readonly sucursal = input<string | undefined>();
  readonly centro = input<string | undefined>();
  readonly linea = input<string | undefined>();

  private readonly api = inject(FinApi);

  protected readonly loader = new Loader<IncomeStatementResponse>();
  protected readonly report = computed(() => {
    const load = this.loader.load();
    return load.state === 'ready' ? load.data : null;
  });
  protected readonly rangeText = computed(() => monthsText(this.translate, this.range()));
  protected readonly comparison = computed(() => incomeComparison(this.comparar(), this.range()));
  /** A comparative that does not end before the statement starts is not asked for; the screen says why. */
  protected readonly comparisonFits = computed(() => {
    const range = this.comparison().range;
    return range === null || comparisonFits(range, this.range(), false);
  });
  /** Where "Otro período" starts: the months of this year before the range, or the same months a year earlier from January. */
  protected readonly otherStart = computed<MonthRange>(() => {
    const current = this.range();
    return current.from > 1 ? { year: current.year, from: 1, to: current.from - 1 } : { ...current, year: current.year - 1 };
  });
  protected readonly dimensions = computed<DimensionParams>(() => ({
    region: this.region() ?? null,
    sucursal: this.sucursal() ?? null,
    centro: this.centro() ?? null,
    linea: this.linea() ?? null
  }));
  private readonly query = computed(() => {
    const range = this.comparison().range;
    const base = { from: this.from(), to: this.to(), ...dimensionQuery(this.dimensions()) };
    return range && this.comparisonFits()
      ? { ...base, compareFrom: yearMonth(range.year, range.from), compareTo: yearMonth(range.year, range.to) }
      : base;
  });
  protected readonly csv = computed<CsvRequest>(() => ({ path: 'income-statement', query: this.query() }));
  protected readonly compareText = computed(() => {
    const other = this.report()?.comparative;
    if (!other) return '';
    const [from, to] = [other.from, other.to];
    return monthsText(this.translate, { year: Number(from.slice(0, 4)), from: Number(from.slice(5, 7)), to: Number(to.slice(5, 7)) });
  });
  protected formatMoney = formatMoney;
  protected readonly rowsOfGroup = rowsOfGroup;
  protected readonly looseRows = looseRows;
  protected figure = figureOrDash;
  protected variation = variationText;

  constructor() {
    super();
    effect(() => {
      this.csv();
      untracked(() => void this.reload());
    });
  }

  protected reload(): Promise<void> {
    const query = this.query();
    return this.loader.run(() => firstValueFrom(this.api.getIncomeStatement({ query })));
  }

  protected setComparison(comparison: Comparison): void {
    this.navigate({ comparar: comparisonParam(comparison.choice, comparison.range, false) });
  }

  protected setDimensions(params: DimensionParams): void {
    this.navigate({ ...params });
  }

  protected rowClass(key: string): string {
    return key === RESULT ? 'result' : COMPUTED.has(key) ? 'computed' : 'section';
  }
}
