import { ChangeDetectionStrategy, Component, computed, effect, inject, untracked } from '@angular/core';
import type { IncomeStatementResponse } from '@bba/api';
import { FinApi } from '@bba/api/fin';
import { ErrorStateComponent, SpinnerComponent, TableComponent, formatMoney } from '@bba/ui';
import { TranslatePipe } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { Loader } from '../shared/loader';
import { MonthsFilterComponent } from '../shared/months-filter';
import { MonthsPage } from '../shared/months-page';
import { monthsText } from '../shared/range-text';
import { type CsvRequest, ReportHeaderComponent } from '../shared/report-header';

/** The sections the API computes from the others: they read as subtotals, the last one as the result. */
const COMPUTED = new Set(['NET_SALES', 'GROSS_PROFIT', 'OPERATING_RESULT']);
const RESULT = 'RESULT_BEFORE_TAX';

/**
 * The income statement (UC-FIN-004) of a range of months: each section of BR-FIN-004 with its accounts as detail, down to the
 * result before ISR. Preliminary until the accountant reviews the composition. The range is in the URL (`?anio=2026&de=1&a=11`).
 */
@Component({
  selector: 'bba-income-statement-page',
  imports: [ReportHeaderComponent, MonthsFilterComponent, TableComponent, SpinnerComponent, ErrorStateComponent, TranslatePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './income-statement-page.html',
  styleUrl: './income-statement-page.scss'
})
export class IncomeStatementPage extends MonthsPage {
  private readonly api = inject(FinApi);

  protected readonly loader = new Loader<IncomeStatementResponse>();
  protected readonly report = computed(() => {
    const load = this.loader.load();
    return load.state === 'ready' ? load.data : null;
  });
  protected readonly rangeText = computed(() => monthsText(this.translate, this.range()));
  protected readonly csv = computed<CsvRequest>(() => ({ path: 'income-statement', query: { from: this.from(), to: this.to() } }));
  protected formatMoney = formatMoney;

  constructor() {
    super();
    effect(() => {
      this.csv();
      untracked(() => void this.reload());
    });
  }

  protected reload(): Promise<void> {
    const query = { from: this.from(), to: this.to() };
    return this.loader.run(() => firstValueFrom(this.api.getIncomeStatement({ query })));
  }

  protected rowClass(key: string): string {
    return key === RESULT ? 'result' : COMPUTED.has(key) ? 'computed' : 'section';
  }
}
