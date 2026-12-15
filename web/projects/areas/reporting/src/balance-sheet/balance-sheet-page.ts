import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, effect, inject, input, untracked } from '@angular/core';
import { NgTemplateOutlet } from '@angular/common';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { Router } from '@angular/router';
import type { BalanceSheetResponse, Compared, StatementSection } from '@bba/api';
import { FinApi } from '@bba/api/fin';
import {
  BannerComponent,
  ErrorStateComponent,
  SelectComponent,
  SpinnerComponent,
  TableComponent,
  formatMoney,
  todayInGuatemala
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { type Comparison, comparisonFits, comparisonParam, sheetComparison } from '../shared/compare';
import { CompareFilterComponent } from '../shared/compare-filter';
import { type DimensionParams, DimensionFilterComponent, dimensionQuery } from '../shared/dimension-filter';
import { DEFAULT_LEVEL, levelOf, levelOptions } from '../shared/levels';
import { Loader } from '../shared/loader';
import { type MonthRange, monthRange, yearMonth } from '../shared/months';
import { MonthsFilterComponent } from '../shared/months-filter';
import { asOfText } from '../shared/range-text';
import { type CsvRequest, ReportHeaderComponent } from '../shared/report-header';
import { figureOrDash, variationText } from '../shared/share';

const ASSETS = new Set(['CURRENT_ASSETS', 'NON_CURRENT_ASSETS']);

/** The computed lines of the balance sheet that carry a comparison of their own (BR-FIN-010). */
type SheetLine = 'yearResult' | 'priorYearsResult' | 'totalAssets' | 'totalLiabilitiesAndEquity';

/**
 * The balance sheet (UC-FIN-005) at the end of a month: assets on one side, liabilities and equity on the other, with the result of
 * the year to date and of the years before as equity lines (BR-FIN-007), and a warning when the two sides differ. Preliminary. The
 * detail rows are the accounts of the chosen level. Beside it a comparative (BR-FIN-010): the December before its year unless the
 * person chose another month or none. The month, the level and the comparison are in the URL
 * (`?anio=2026&mes=11&nivel=4&comparar=2026-06`, `comparar=no` without one). The four dimension filters (BR-FIN-016) are in the URL
 * too (`?region=&sucursal=&centro=&linea=`): the sheet and its comparative then hold the lines that carry them, and the warning of
 * a difference gives way to a notice, since a part of the books need not balance.
 */
@Component({
  selector: 'bba-balance-sheet-page',
  imports: [
    NgTemplateOutlet,
    ReportHeaderComponent,
    MonthsFilterComponent,
    CompareFilterComponent,
    DimensionFilterComponent,
    SelectComponent,
    TableComponent,
    BannerComponent,
    SpinnerComponent,
    ErrorStateComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './balance-sheet-page.html',
  styleUrl: './balance-sheet-page.scss'
})
export class BalanceSheetPage implements OnInit {
  readonly anio = input<string | undefined>();
  readonly mes = input<string | undefined>();
  readonly nivel = input<string | undefined>();
  readonly comparar = input<string | undefined>();
  /** The dimension filters of BR-FIN-016. */
  readonly region = input<string | undefined>();
  readonly sucursal = input<string | undefined>();
  readonly centro = input<string | undefined>();
  readonly linea = input<string | undefined>();

  private readonly api = inject(FinApi);
  private readonly router = inject(Router);
  private readonly translate = inject(TranslateService);
  private readonly destroy = inject(DestroyRef);

  protected readonly range = computed<MonthRange>(() => monthRange(this.anio(), undefined, this.mes(), todayInGuatemala()), {
    equal: (one, other) => one.year === other.year && one.to === other.to
  });
  protected readonly asOf = computed(() => yearMonth(this.range().year, this.range().to));
  protected readonly level = computed(() => levelOf(this.nivel()));
  protected readonly levelControl = new FormControl<string | null>(String(DEFAULT_LEVEL));
  protected readonly levels = levelOptions(this.translate);
  protected readonly comparison = computed(() => sheetComparison(this.comparar(), this.range()));
  /** A comparative month that is not before the balance sheet's is not asked for; the screen says why. */
  protected readonly comparisonFits = computed(() => {
    const range = this.comparison().range;
    return range === null || comparisonFits(range, this.range(), true);
  });
  /** Where "Otro mes" starts: the month before. */
  protected readonly otherStart = computed<MonthRange>(() => {
    const current = this.range();
    return current.to > 1 ? { year: current.year, from: 1, to: current.to - 1 } : { year: current.year - 1, from: 1, to: 12 };
  });
  protected readonly dimensions = computed<DimensionParams>(() => ({
    region: this.region() ?? null,
    sucursal: this.sucursal() ?? null,
    centro: this.centro() ?? null,
    linea: this.linea() ?? null
  }));
  private readonly query = computed(() => {
    const range = this.comparison().range;
    const base = { asOf: this.asOf(), level: this.level(), ...dimensionQuery(this.dimensions()) };
    return range && this.comparisonFits() ? { ...base, compareAsOf: yearMonth(range.year, range.to) } : base;
  });
  protected readonly loader = new Loader<BalanceSheetResponse>();
  protected readonly report = computed(() => {
    const load = this.loader.load();
    return load.state === 'ready' ? load.data : null;
  });
  protected readonly assets = computed<StatementSection[]>(() => (this.report()?.groups ?? []).filter((group) => ASSETS.has(group.key)));
  protected readonly others = computed<StatementSection[]>(() => (this.report()?.groups ?? []).filter((group) => !ASSETS.has(group.key)));
  protected readonly rangeText = computed(() => asOfText(this.translate, this.range()));
  protected readonly compareText = computed(() => {
    const asOf = this.report()?.comparative?.asOf;
    return asOf ? asOfText(this.translate, { year: Number(asOf.slice(0, 4)), from: 1, to: Number(asOf.slice(5, 7)) }) : '';
  });
  protected readonly csv = computed<CsvRequest>(() => ({ path: 'balance-sheet', query: this.query() }));
  protected formatMoney = formatMoney;
  protected figure = figureOrDash;
  protected variation = variationText;

  constructor() {
    effect(() => {
      this.csv();
      untracked(() => void this.reload());
    });
    effect(() => this.levelControl.setValue(String(this.level()), { emitEvent: false }));
  }

  ngOnInit(): void {
    this.levelControl.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => {
      this.navigate({ nivel: Number(value) === DEFAULT_LEVEL ? null : value });
    });
  }

  protected reload(): Promise<void> {
    const query = this.query();
    return this.loader.run(() => firstValueFrom(this.api.getBalanceSheet({ query })));
  }

  protected setRange(range: MonthRange): void {
    this.navigate({ anio: range.year, mes: range.to });
  }

  protected setDimensions(params: DimensionParams): void {
    this.navigate({ ...params });
  }

  protected setComparison(comparison: Comparison): void {
    this.navigate({ comparar: comparisonParam(comparison.choice, comparison.range, true) });
  }

  /** The comparison of a computed line, or none without a comparative. */
  protected line(report: BalanceSheetResponse, key: SheetLine): Compared | undefined {
    return report.comparative?.[key];
  }

  private navigate(queryParams: Record<string, string | number | null>): void {
    void this.router.navigate([], { queryParams, queryParamsHandling: 'merge' });
  }
}
