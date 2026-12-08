import { ChangeDetectionStrategy, Component, computed, effect, inject, signal, untracked } from '@angular/core';
import { NgTemplateOutlet } from '@angular/common';
import { RouterLink } from '@angular/router';
import type { BudgetExecutionFigure, BudgetExecutionResponse, BudgetExecutionRow } from '@bba/api';
import { RepApi } from '@bba/api/rep';
import {
  ButtonComponent,
  ErrorStateComponent,
  SpinnerComponent,
  StatusTagComponent,
  type StatusTone,
  TableComponent,
  formatInstant,
  formatMoney
} from '@bba/ui';
import { TranslatePipe } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { Loader } from '../shared/loader';
import { MonthsFilterComponent } from '../shared/months-filter';
import { MonthsPage } from '../shared/months-page';
import { monthsText } from '../shared/range-text';
import { type CsvRequest, ReportHeaderComponent } from '../shared/report-header';
import { variationText } from '../shared/share';
import { judgementOf, rowKey } from './execution';

/**
 * "Presupuesto y ejecución" (UC-REP-016): for a range of whole months of one year (`?anio=2026&de=1&a=11`), the year's budget in
 * force against the books, by section of the income statement (BR-FIN-004) and account, with the original beside it when it
 * differs (BR-REP-017), each section's total and the result. A row opens its months, from the same answer. The variation's judgement
 * is a status tag in words ("A favor", "En contra"), never the colour alone. Preliminary, as the income statement; CSV and print.
 */
@Component({
  selector: 'bba-budget-execution-page',
  imports: [
    ReportHeaderComponent,
    MonthsFilterComponent,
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
export class BudgetExecutionPage extends MonthsPage {
  private readonly api = inject(RepApi);

  protected readonly loader = new Loader<BudgetExecutionResponse>();
  protected readonly report = computed(() => this.loader.data);
  protected readonly rangeText = computed(() => monthsText(this.translate, this.range()));
  protected readonly query = computed(() => ({ year: this.range().year, fromMonth: this.range().from, toMonth: this.range().to }));
  protected readonly csv = computed<CsvRequest>(() => ({ path: 'budget-execution', query: this.query() }));
  /** The original's column only when the version in force is not the original (BR-REP-017). */
  protected readonly withOriginal = computed(() => !!this.report()?.original);
  protected readonly columns = computed(() => (this.withOriginal() ? 7 : 6));
  /** The rows whose months are open, by `rowKey`; cleared when another range is read. */
  protected readonly open = signal<ReadonlySet<string>>(new Set());

  protected readonly formatMoney = formatMoney;
  protected readonly variationText = variationText;
  protected readonly rowKey = rowKey;

  constructor() {
    super();
    effect(() => {
      this.query();
      untracked(() => void this.reload());
    });
  }

  protected reload(): Promise<void> {
    this.open.set(new Set());
    return this.loader.run(() => firstValueFrom(this.api.getBudgetExecution({ query: this.query() })));
  }

  protected toggle(key: string): void {
    this.open.update((open) => {
      const next = new Set(open);
      if (!next.delete(key)) next.add(key);
      return next;
    });
  }

  /** A figure's judgement as words and a tone, or null when it is not judged ("Sin presupuesto", no approved version). */
  protected judgement(figure: BudgetExecutionFigure): { tone: StatusTone; key: string } | null {
    return judgementOf(figure.favourable);
  }

  /** The day a version was approved, in Guatemala ("02/03/2026"), from the instant the API sends; "—" with none. */
  protected approvedOn(instant: string | null | undefined): string {
    return instant ? formatInstant(instant).slice(0, 10) : '—';
  }

  /** A month's name ("Enero") from `YYYY-MM`. */
  protected monthName(month: string): string {
    return this.translate.instant(`reporting.month.${Number(month.slice(5, 7))}`) as string;
  }

  protected rowName(row: BudgetExecutionRow): string {
    return row.account
      ? `${row.account.code} ${row.account.name}`
      : (this.translate.instant('reporting.budgetExecution.unbudgeted') as string);
  }
}
