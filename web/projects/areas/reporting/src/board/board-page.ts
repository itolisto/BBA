import { ChangeDetectionStrategy, Component, computed, effect, inject, input, untracked } from '@angular/core';
import type { BoardBudget, BoardResponse, BoardYear } from '@bba/api';
import { RepApi } from '@bba/api/rep';
import {
  BarChartComponent,
  type BarChartRow,
  CardComponent,
  ColumnChartComponent,
  ErrorStateComponent,
  type KeyValueItem,
  KeyValueComponent,
  KpiTileComponent,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  formatDate,
  formatMoney,
  todayInGuatemala
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { BoardFilterComponent } from '../dashboards/board-filter';
import { monthlyAsOfOf, periodOf, periodQuery } from '../dashboards/board-period';
import { BusinessLineTableComponent } from '../dashboards/business-line-table';
import { marginText, moneyText } from '../dashboards/figures';
import { MonthlyCardComponent } from '../dashboards/monthly-card';
import { yearsSeries } from '../dashboards/monthly';
import { Loader } from '../shared/loader';
import { monthsText } from '../shared/range-text';
import { ReportHeaderComponent } from '../shared/report-header';
import { partBp, shareText } from '../shared/share';

/**
 * "Junta directiva" (UC-REP-005), the third tab of the boards' frame: for a year or one month (`?anio=`, `?mes=`, BR-REP-024) the
 * cards "Ventas netas", "Resultado operativo" and "Margen operativo" and, for `budget.read`, "Presupuesto de ventas netas" beside
 * them (V231's place, user 2026-12-09); "Desempeño por línea de negocio"; "Comparación de años" over the same window of each opened
 * year; "Ventas y resultado por mes"; and the net sales by region with the grand total. Preliminary, as the statements; prints
 * landscape through the frame's "Imprimir / PDF". No CSV.
 */
@Component({
  selector: 'bba-board-page',
  imports: [
    ReportHeaderComponent,
    BoardFilterComponent,
    BusinessLineTableComponent,
    CardComponent,
    BarChartComponent,
    ColumnChartComponent,
    MonthlyCardComponent,
    KeyValueComponent,
    KpiTileComponent,
    TableComponent,
    StatusTagComponent,
    SpinnerComponent,
    ErrorStateComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  // Every board prints landscape (BR-REP-024, V231 L28645-28653), its tables at 8 pt (shared/_dashboard.scss).
  host: { class: 'print-landscape' },
  templateUrl: './board-page.html',
  styleUrl: './board-page.scss'
})
export class BoardPage {
  readonly anio = input<string | undefined>();
  readonly mes = input<string | undefined>();

  private readonly api = inject(RepApi);
  private readonly translate = inject(TranslateService);
  private readonly today = todayInGuatemala();

  protected readonly period = computed(() => periodOf(this.anio(), this.mes(), this.today));
  protected readonly loader = new Loader<BoardResponse>();
  protected readonly report = computed(() => this.loader.data);
  /** The monthly card's date: the period's end, none at today so the server decides today (UC-REP-007 step 2). */
  protected readonly monthlyAsOf = computed(() => monthlyAsOfOf(this.period(), this.today));
  protected readonly range = computed(() => {
    const report = this.report();
    return report
      ? (this.translate.instant('reporting.common.dates', { from: formatDate(report.from), to: formatDate(report.to) }) as string)
      : '';
  });
  /** "Comparación de años" drawn: per year its net sales and its operating result, grouped, on one axis (the board's `years`). */
  protected readonly yearsChart = computed(() => {
    const years = this.report()?.years ?? [];
    const t = (key: string) => this.translate.instant(key) as string;
    const headings = [t('reporting.board.yearColumn'), t('reporting.figures.netSales'), t('reporting.figures.operatingResult')];
    return {
      categories: years.map((year) => String(year.year)),
      series: yearsSeries(years, { netSales: headings[1], operatingResult: headings[2] }),
      headings,
      name: this.translate.instant('reporting.board.yearsChartName', { range: this.range() }) as string
    };
  });
  /** The regions' months ("Enero a noviembre de 2026"): the table's heading and the chart's caption. */
  private readonly regionsRange = computed(() => {
    const regions = this.report()?.regions;
    if (!regions) return '';
    const [fromYear, fromMonth] = regions.from.split('-').map(Number);
    const toMonth = Number(regions.to.split('-')[1]);
    return monthsText(this.translate, { year: fromYear, from: fromMonth, to: toMonth });
  });
  /** The range inside a sentence (the section's heading, the chart's "Sin ventas en enero a …"): its first letter lowercased. */
  private readonly regionsRangeInText = computed(() => {
    const range = this.regionsRange();
    return range.charAt(0).toLowerCase() + range.slice(1);
  });
  protected readonly regionsHeading = computed(() => {
    const range = this.regionsRangeInText();
    return range ? (this.translate.instant('reporting.board.regions', { range }) as string) : '';
  });
  /**
   * "Ventas netas por región" drawn: one bar per row of the table, "Sin asignar" included, by its net sales, the largest first, in
   * one colour (the regions are not ordered), its share at the bar's end. No bars when the total is 0 or below: the empty state.
   */
  protected readonly regionsChart = computed(() => {
    const regions = this.report()?.regions;
    const range = this.regionsRange();
    const t = (key: string) => this.translate.instant(key) as string;
    const total = regions?.totals.netSales ?? 0;
    const rows: BarChartRow[] =
      regions && total > 0
        ? regions.rows.map((row) => ({
            label: row.value?.name ?? t('reporting.board.unassigned'),
            value: row.netSales,
            note: shareText(partBp(row.netSales, total))
          }))
        : [];
    return {
      rows,
      caption: range,
      name: this.translate.instant('reporting.board.regionsChartName', { range }) as string,
      headings: [t('reporting.board.region'), t('reporting.figures.netSales'), t('reporting.board.share')],
      empty: this.translate.instant('reporting.board.regionsChartEmpty', { range: this.regionsRangeInText() }) as string
    };
  });

  protected readonly formatMoney = formatMoney;
  protected readonly money = moneyText;
  protected readonly shareText = shareText;
  protected readonly partBp = partBp;
  protected readonly marginText = marginText;
  protected readonly date = formatDate;

  constructor() {
    effect(() => {
      this.period();
      untracked(() => void this.reload());
    });
  }

  protected reload(): Promise<void> {
    const query = periodQuery(this.period());
    return this.loader.run(() => firstValueFrom(this.api.getBoard({ query })));
  }

  /** A year's card: net sales, the operating result and the operating margin (no level, BR-REP-007). */
  protected yearFacts(year: BoardYear): KeyValueItem[] {
    return [
      this.fact('netSales', moneyText(year.netSales)),
      this.fact('operatingResult', moneyText(year.operatingResult)),
      this.fact('operatingMargin', marginText(year.operatingMarginBp.value))
    ];
  }

  /**
   * The tile "Presupuesto de ventas netas" (UC-REP-005 `budget`, BR-REP-021): for the whole year the year's budgeted net sales, the
   * execution (the actual over the annual amount), the budget through the period's last month whole and the variation to it, with its
   * judgement in words and tone (at or above the budget favourable); with a month chosen, that month's budget alone against that
   * month's net sales (user 2026-12-09), so the month row appears once. The original when the version in force is another.
   */
  protected budgetFacts(budget: BoardBudget, to: string, monthChosen: boolean): KeyValueItem[] {
    const t = (key: string, params?: object) => this.translate.instant(`reporting.board.budget.${key}`, params) as string;
    const month = (this.translate.instant(`reporting.month.${Number(to.slice(5, 7))}`) as string).toLocaleLowerCase('es-GT');
    const variation = budget.variation ?? 0;
    const favourable = variation >= 0;
    const variationItem: KeyValueItem = {
      label: monthChosen ? t('variationMonth') : t('variation', { month }),
      value: moneyText(variation),
      tag: {
        tone: favourable ? 'success' : 'danger',
        label: t(favourable ? 'favourable' : 'unfavourable'),
        testId: 'budget-judgement'
      }
    };
    return [
      { label: monthChosen ? t('month') : t('annual'), value: moneyText(budget.annual ?? 0) },
      { label: t('execution'), value: marginText(budget.executionBp) },
      { label: t('actual'), value: moneyText(budget.actual) },
      ...(monthChosen ? [] : [{ label: t('toDate', { month }), value: moneyText(budget.toDate ?? 0) }]),
      variationItem,
      ...(budget.original !== null && budget.original !== undefined ? [{ label: t('original'), value: moneyText(budget.original) }] : [])
    ];
  }

  /** Without an approved version the tile shows only the actual (BR-REP-021 A3). */
  protected actualFact(budget: BoardBudget): KeyValueItem {
    return { label: this.translate.instant('reporting.board.budget.actual') as string, value: moneyText(budget.actual) };
  }

  private fact(key: string, value: string): KeyValueItem {
    return { label: this.translate.instant(`reporting.figures.${key}`) as string, value };
  }
}
