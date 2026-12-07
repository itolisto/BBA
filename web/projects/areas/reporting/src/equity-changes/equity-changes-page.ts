import { ChangeDetectionStrategy, Component, computed, effect, inject, untracked } from '@angular/core';
import type { EquityChangesResponse } from '@bba/api';
import { FinApi } from '@bba/api/fin';
import { ErrorStateComponent, SpinnerComponent, TableComponent, formatMoney } from '@bba/ui';
import { TranslatePipe } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { Loader } from '../shared/loader';
import { MonthsFilterComponent } from '../shared/months-filter';
import { MonthsPage } from '../shared/months-page';
import { monthsText } from '../shared/range-text';
import { type CsvRequest, ReportHeaderComponent } from '../shared/report-header';

/**
 * The statement of changes in equity (UC-FIN-006) of a range of months: opening equity, the direct movements of the equity
 * accounts, the result of the range and closing equity. Preliminary. The range is in the URL (`?anio=2026&de=1&a=11`).
 */
@Component({
  selector: 'bba-equity-changes-page',
  imports: [ReportHeaderComponent, MonthsFilterComponent, TableComponent, SpinnerComponent, ErrorStateComponent, TranslatePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './equity-changes-page.html',
  styleUrl: './equity-changes-page.scss'
})
export class EquityChangesPage extends MonthsPage {
  private readonly api = inject(FinApi);

  protected readonly loader = new Loader<EquityChangesResponse>();
  protected readonly report = computed(() => {
    const load = this.loader.load();
    return load.state === 'ready' ? load.data : null;
  });
  protected readonly movements = computed(() => (this.report()?.movements ?? []).reduce((sum, row) => sum + row.amount, 0));
  protected readonly rangeText = computed(() => monthsText(this.translate, this.range()));
  protected readonly csv = computed<CsvRequest>(() => ({ path: 'equity-changes', query: { from: this.from(), to: this.to() } }));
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
    return this.loader.run(() => firstValueFrom(this.api.getEquityChanges({ query })));
  }
}
