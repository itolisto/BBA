import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, effect, inject, input, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import type { ResultsByDimensionResponse } from '@bba/api';
import { RepApi } from '@bba/api/rep';
import {
  BarChartComponent,
  type BarChartRow,
  CardComponent,
  ErrorStateComponent,
  type SelectOption,
  SelectComponent,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  formatMoney
} from '@bba/ui';
import { TranslatePipe } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { Loader } from '../shared/loader';
import { MonthsFilterComponent } from '../shared/months-filter';
import { MonthsPage } from '../shared/months-page';
import { monthsText } from '../shared/range-text';
import { type CsvRequest, ReportHeaderComponent } from '../shared/report-header';
import { DEFAULT_KIND, RESULT_KINDS, type ResultKind, resultKind } from './result-kind';
import { shareText, totalShareText } from '../shared/share';

/**
 * "Resultado por dimensión" (UC-REP-002): for a kind of dimension and a range of months of one year, each value's income, its share
 * of the income, cost, expenses, financial items and result, then "Sin asignar" (the lines with no value of the kind) and the
 * "Gran total", which is the income statement's for the range. Preliminary, as the income statement. The kind and the range are in
 * the URL (`?tipo=business-lines&anio=2026&de=1&a=11`); the menu's "Resultado por región" and "Resultado por línea de negocio"
 * open it with their kind. The title names the kind chosen.
 */
@Component({
  selector: 'bba-results-by-dimension-page',
  imports: [
    ReportHeaderComponent,
    MonthsFilterComponent,
    SelectComponent,
    CardComponent,
    BarChartComponent,
    TableComponent,
    StatusTagComponent,
    SpinnerComponent,
    ErrorStateComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './results-by-dimension-page.html',
  styleUrl: './results-by-dimension-page.scss'
})
export class ResultsByDimensionPage extends MonthsPage implements OnInit {
  readonly tipo = input<string | undefined>();

  private readonly api = inject(RepApi);
  private readonly destroy = inject(DestroyRef);

  protected readonly loader = new Loader<ResultsByDimensionResponse>();
  protected readonly report = computed(() => this.loader.data);
  protected readonly kind = computed<ResultKind>(() => resultKind(this.tipo()));
  protected readonly kindControl = new FormControl<string | null>(DEFAULT_KIND);
  protected readonly kinds: SelectOption[] = RESULT_KINDS.map((kind) => ({
    value: kind,
    label: this.translate.instant(`reporting.resultsByDimension.kinds.${kind}`) as string
  }));
  protected readonly rangeText = computed(() => monthsText(this.translate, this.range()));
  protected readonly csv = computed<CsvRequest>(() => ({
    path: 'results-by-dimension',
    query: { kind: this.kind(), from: this.from(), to: this.to() }
  }));
  /**
   * "Resultado por {tipo}" drawn (UseCase-REP.md, "Web of slice 11b"): one diverging bar per row of the table, "Sin asignar"
   * included, by its result, from the highest to the lowest (ties in the table's order), a profit right and a loss left.
   */
  protected readonly chart = computed(() => {
    const t = (key: string, params?: object) => this.translate.instant(key, params) as string;
    const title = t(`reporting.resultsByDimension.title.${this.kind()}`);
    const rows: BarChartRow[] = (this.report()?.rows ?? []).map((row) => ({
      label: row.value?.name ?? t('reporting.resultsByDimension.unassigned'),
      value: row.result
    }));
    return {
      rows,
      heading: title,
      name: t('reporting.resultsByDimension.chartName', { title, range: this.rangeText() }),
      headings: [t(`reporting.resultsByDimension.column.${this.kind()}`), t('reporting.resultsByDimension.result')]
    };
  });
  protected readonly formatMoney = formatMoney;
  protected readonly shareText = shareText;
  protected readonly totalShareText = totalShareText;

  constructor() {
    super();
    effect(() => this.kindControl.setValue(this.kind(), { emitEvent: false }));
    effect(() => {
      this.csv();
      untracked(() => void this.reload());
    });
  }

  ngOnInit(): void {
    this.kindControl.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => this.navigate({ tipo: value }));
  }

  protected reload(): Promise<void> {
    const query = { kind: this.kind(), from: this.from(), to: this.to() };
    return this.loader.run(() => firstValueFrom(this.api.getResultsByDimension({ query })));
  }
}
