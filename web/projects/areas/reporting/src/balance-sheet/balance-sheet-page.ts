import { ChangeDetectionStrategy, Component, computed, effect, inject, input, untracked } from '@angular/core';
import { Router } from '@angular/router';
import { type BalanceSheetResponse, FinApi, type StatementSection } from '@bba/api';
import { BannerComponent, ErrorStateComponent, SpinnerComponent, TableComponent, formatMoney, todayInGuatemala } from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { Loader } from '../shared/loader';
import { type MonthRange, monthRange, yearMonth } from '../shared/months';
import { MonthsFilterComponent } from '../shared/months-filter';
import { asOfText } from '../shared/range-text';
import { type CsvRequest, ReportHeaderComponent } from '../shared/report-header';

const ASSETS = new Set(['CURRENT_ASSETS', 'NON_CURRENT_ASSETS']);

/**
 * The balance sheet (UC-FIN-005) at the end of a month: assets on one side, liabilities and equity on the other, with the result of
 * the year to date and of the years before as equity lines (BR-FIN-007), and a warning when the two sides differ. Preliminary. The
 * month is in the URL (`?anio=2026&mes=11`).
 */
@Component({
  selector: 'bba-balance-sheet-page',
  imports: [
    ReportHeaderComponent,
    MonthsFilterComponent,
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
export class BalanceSheetPage {
  readonly anio = input<string | undefined>();
  readonly mes = input<string | undefined>();

  private readonly api = inject(FinApi);
  private readonly router = inject(Router);
  private readonly translate = inject(TranslateService);

  protected readonly range = computed<MonthRange>(() => monthRange(this.anio(), undefined, this.mes(), todayInGuatemala()), {
    equal: (one, other) => one.year === other.year && one.to === other.to
  });
  protected readonly asOf = computed(() => yearMonth(this.range().year, this.range().to));
  protected readonly loader = new Loader<BalanceSheetResponse>();
  protected readonly report = computed(() => {
    const load = this.loader.load();
    return load.state === 'ready' ? load.data : null;
  });
  protected readonly assets = computed<StatementSection[]>(() => (this.report()?.groups ?? []).filter((group) => ASSETS.has(group.key)));
  protected readonly others = computed<StatementSection[]>(() => (this.report()?.groups ?? []).filter((group) => !ASSETS.has(group.key)));
  protected readonly rangeText = computed(() => asOfText(this.translate, this.range()));
  protected readonly csv = computed<CsvRequest>(() => ({ path: 'balance-sheet', query: { asOf: this.asOf() } }));
  protected formatMoney = formatMoney;

  constructor() {
    effect(() => {
      this.asOf();
      untracked(() => void this.reload());
    });
  }

  protected reload(): Promise<void> {
    const query = { asOf: this.asOf() };
    return this.loader.run(() => firstValueFrom(this.api.getBalanceSheet({ query })));
  }

  protected setRange(range: MonthRange): void {
    void this.router.navigate([], { queryParams: { anio: range.year, mes: range.to }, queryParamsHandling: 'merge' });
  }
}
