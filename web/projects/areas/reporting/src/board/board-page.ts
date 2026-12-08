import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, effect, inject, input, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { Router } from '@angular/router';
import type { BoardBudget, BoardKpis, BoardResponse, BoardYear, Figure } from '@bba/api';
import { RepApi } from '@bba/api/rep';
import {
  BarChartComponent,
  type BarChartRow,
  CardComponent,
  ColumnChartComponent,
  ErrorStateComponent,
  type KeyValueItem,
  KeyValueComponent,
  type SelectOption,
  SelectComponent,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  formatDate,
  formatMoney,
  todayInGuatemala
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { levelOf, levelTone, marginText, moneyText, ratioText } from '../dashboards/figures';
import { MonthlyCardComponent } from '../dashboards/monthly-card';
import { boardMonthlyAsOf, yearsSeries } from '../dashboards/monthly';
import { boardYearOf, boardYears } from '../dashboards/params';
import { Loader } from '../shared/loader';
import { monthsText } from '../shared/range-text';
import { ReportHeaderComponent } from '../shared/report-header';
import { shareText, totalShareText } from '../shared/share';

/**
 * "Junta directiva" (UC-REP-005): for a fiscal year (`?anio=`, the current one by default) the cards of the years the company has
 * opened from 2026 up to it, oldest first; the income by region (net sales and other income, UC-REP-002's figures over the year's
 * whole months) with the grand total; and the key figures at the year's end, or today for the current year, with their levels.
 * Preliminary, as the statements; prints through the reports' print layout. No CSV.
 */
@Component({
  selector: 'bba-board-page',
  imports: [
    ReportHeaderComponent,
    SelectComponent,
    CardComponent,
    BarChartComponent,
    ColumnChartComponent,
    MonthlyCardComponent,
    KeyValueComponent,
    TableComponent,
    StatusTagComponent,
    SpinnerComponent,
    ErrorStateComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './board-page.html',
  styleUrl: './board-page.scss'
})
export class BoardPage implements OnInit {
  readonly anio = input<string | undefined>();

  private readonly api = inject(RepApi);
  private readonly translate = inject(TranslateService);
  private readonly router = inject(Router);
  private readonly destroy = inject(DestroyRef);
  private readonly currentYear = Number(todayInGuatemala().slice(0, 4));

  protected readonly year = computed(() => boardYearOf(this.anio(), this.currentYear));
  protected readonly yearControl = new FormControl<string | null>(null);
  protected readonly years: SelectOption[] = boardYears(this.currentYear).map((year) => ({ value: String(year), label: String(year) }));
  protected readonly loader = new Loader<BoardResponse>();
  protected readonly report = computed(() => this.loader.data);
  protected readonly title = computed(() => this.translate.instant('reporting.board.title', { year: this.year() }) as string);
  /** The monthly card's date: December 31 of a past year, none for the current one (UC-REP-005, "Web of slice 11b"). */
  protected readonly monthlyAsOf = computed(() => boardMonthlyAsOf(this.year(), this.currentYear));
  /** "Comparación de años" drawn: per year its net sales and its result, grouped, on one axis (the board's `years`). */
  protected readonly yearsChart = computed(() => {
    const report = this.report();
    const years = report?.years ?? [];
    const t = (key: string) => this.translate.instant(key) as string;
    const headings = [t('reporting.board.yearColumn'), t('reporting.figures.netSales'), t('reporting.figures.result')];
    return {
      categories: years.map((year) => String(year.year)),
      series: yearsSeries(years, { netSales: headings[1], result: headings[2] }),
      headings,
      name: this.translate.instant('reporting.board.yearsChartName', { date: report ? formatDate(report.asOf) : '' }) as string
    };
  });
  protected readonly asOfText = computed(() => {
    const report = this.report();
    return report ? (this.translate.instant('reporting.board.asOf', { date: formatDate(report.asOf) }) as string) : '';
  });
  /** The regions' months ("Enero a noviembre de 2026"): the table's heading and the chart's caption. */
  private readonly regionsRange = computed(() => {
    const regions = this.report()?.regions;
    if (!regions) return '';
    const [fromYear, fromMonth] = regions.from.split('-').map(Number);
    const toMonth = Number(regions.to.split('-')[1]);
    return monthsText(this.translate, { year: fromYear, from: fromMonth, to: toMonth });
  });
  /** The range inside a sentence (the section's heading, the chart's "Sin ingresos en enero a …"): its first letter lowercased. */
  private readonly regionsRangeInText = computed(() => {
    const range = this.regionsRange();
    return range.charAt(0).toLowerCase() + range.slice(1);
  });
  protected readonly regionsHeading = computed(() => {
    const range = this.regionsRangeInText();
    return range ? (this.translate.instant('reporting.board.regions', { range }) as string) : '';
  });
  /**
   * "Ingresos por región" drawn (UseCase-REP.md, "Web of slice 11b"): one bar per row of the table, "Sin asignar" included, by its
   * income, the largest first, in one colour (the regions are not ordered), its share at the bar's end. No bars when the total income
   * is 0: the chart's empty state.
   */
  protected readonly regionsChart = computed(() => {
    const regions = this.report()?.regions;
    const range = this.regionsRange();
    const t = (key: string) => this.translate.instant(key) as string;
    const rows: BarChartRow[] =
      regions && regions.totals.income !== 0
        ? regions.rows.map((row) => ({
            label: row.value?.name ?? t('reporting.board.unassigned'),
            value: row.income,
            note: shareText(row.incomeShareBp)
          }))
        : [];
    return {
      rows,
      caption: range,
      name: this.translate.instant('reporting.board.regionsChartName', { range }) as string,
      headings: [t('reporting.board.region'), t('reporting.board.income'), t('reporting.board.share')],
      empty: this.translate.instant('reporting.board.regionsChartEmpty', { range: this.regionsRangeInText() }) as string
    };
  });

  protected readonly formatMoney = formatMoney;
  protected readonly shareText = shareText;
  protected readonly totalShareText = totalShareText;
  protected readonly date = formatDate;

  constructor() {
    effect(() => this.yearControl.setValue(String(this.year()), { emitEvent: false }));
    effect(() => {
      this.year();
      untracked(() => void this.reload());
    });
  }

  ngOnInit(): void {
    // The year read is always in the URL (`?anio=`), so the board a person sees can be shared and reloaded as it is.
    if (this.anio() !== String(this.year())) {
      void this.router.navigate([], { queryParams: { anio: this.year() }, queryParamsHandling: 'merge', replaceUrl: true });
    }
    this.yearControl.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => {
      void this.router.navigate([], { queryParams: { anio: value }, queryParamsHandling: 'merge' });
    });
  }

  protected reload(): Promise<void> {
    const year = this.year();
    return this.loader.run(() => firstValueFrom(this.api.getBoard({ query: { year } })));
  }

  /** A year's card: net sales, the result and the net margin with its level. */
  protected yearFacts(year: BoardYear): KeyValueItem[] {
    return [
      this.fact('netSales', moneyText(year.netSales)),
      this.fact('result', moneyText(year.result)),
      this.figureFact('netMargin', year.netMarginBp, marginText)
    ];
  }

  protected resultFacts(kpis: BoardKpis): KeyValueItem[] {
    const results = kpis.results;
    return [
      this.figureFact('grossMargin', results.grossMarginBp, marginText),
      this.figureFact('netMargin', results.netMarginBp, marginText),
      this.fact('netSales', moneyText(results.netSales)),
      this.fact('costOfSales', moneyText(results.costOfSales)),
      this.fact('operatingExpenses', moneyText(results.operatingExpenses)),
      this.fact('result', moneyText(results.result))
    ];
  }

  protected liquidityFacts(kpis: BoardKpis): KeyValueItem[] {
    const liquidity = kpis.liquidity;
    return [
      this.figureFact('currentRatio', liquidity.currentRatio, ratioText),
      this.figureFact('quickRatio', liquidity.quickRatio, ratioText),
      this.fact('currentAssets', moneyText(liquidity.currentAssets)),
      this.fact('inventories', moneyText(liquidity.inventories)),
      this.fact('currentLiabilities', moneyText(liquidity.currentLiabilities))
    ];
  }

  /**
   * The tile "Presupuesto de ventas netas" (UC-REP-005 `budget`, BR-REP-021): the year's budgeted net sales, the execution (the actual
   * over the annual amount), the variation to `asOf`'s month (the budget through that month whole against the actual to the date)
   * with its judgement in words and tone (at or above the budget favourable), and the original when the version in force is another.
   */
  protected budgetFacts(budget: BoardBudget, asOf: string): KeyValueItem[] {
    const t = (key: string, params?: object) => this.translate.instant(`reporting.board.budget.${key}`, params) as string;
    const month = (this.translate.instant(`reporting.month.${Number(asOf.slice(5, 7))}`) as string).toLocaleLowerCase('es-GT');
    const variation = budget.variation ?? 0;
    const favourable = variation >= 0;
    return [
      { label: t('annual'), value: moneyText(budget.annual ?? 0) },
      { label: t('execution'), value: marginText(budget.executionBp) },
      this.actualFact(budget),
      { label: t('toDate', { month }), value: moneyText(budget.toDate ?? 0) },
      {
        label: t('variation', { month }),
        value: moneyText(variation),
        tag: {
          tone: favourable ? 'success' : 'danger',
          label: t(favourable ? 'favourable' : 'unfavourable'),
          testId: 'budget-judgement'
        }
      },
      ...(budget.original !== null && budget.original !== undefined ? [{ label: t('original'), value: moneyText(budget.original) }] : [])
    ];
  }

  /** The year's actual net sales, the year card's (net sales on both sides, decision 2 of the 18d list). */
  protected actualFact(budget: BoardBudget): KeyValueItem {
    return { label: this.translate.instant('reporting.board.budget.actual') as string, value: moneyText(budget.actual) };
  }

  private fact(key: string, value: string): KeyValueItem {
    return { label: this.translate.instant(`reporting.figures.${key}`) as string, value };
  }

  private figureFact(key: string, figure: Figure, text: (basisPoints: number | null | undefined) => string): KeyValueItem {
    const level = levelOf(figure);
    const tone = levelTone(level);
    return {
      ...this.fact(key, text(figure.value)),
      ...(tone
        ? { tag: { tone, label: this.translate.instant(`reporting.figures.level.${level}`) as string, testId: `level-${key}` } }
        : {})
    };
  }
}
