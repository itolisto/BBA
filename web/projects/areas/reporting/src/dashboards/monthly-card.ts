import { ChangeDetectionStrategy, Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import type { MonthlyResultsResponse } from '@bba/api';
import { type ApiError, toApiError } from '@bba/core';
import { CardComponent, ColumnChartComponent, ErrorStateComponent, SpinnerComponent, StatusTagComponent, formatDate } from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { DashboardsApi } from './dashboards-api';
import { cutOf, monthAxisLabel, monthLabel, monthlySeries } from './monthly';

const MONTHS = [1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12];

/**
 * The card "Ventas y resultado por mes" (UC-REP-007 drawn on "Inicio", UC-REP-003, and on "Junta directiva", UC-REP-005): a column of
 * net sales per month and a line of the result on one axis, with "Ver tabla" (UseCase-REP.md, "Web of slice 11b"); since slice 18d, for
 * a holder of `budget.read` with a version in force, the budgeted net sales as an outlined column and the budgeted result as a dashed
 * line ("Web of slice 18d"). Its own request,
 * loading and error states, so it never holds up the rest of the page; a refetch keeps the previous drawing until the answer comes.
 * The tag "Preliminar" in its head while the answer is preliminary (BR-FIN-004 Draft), as "Resultado del año" carries it; it prints.
 * The page shows it only to a holder of `report.read`, so nobody else asks for it.
 */
@Component({
  selector: 'bba-monthly-card',
  imports: [CardComponent, ColumnChartComponent, ErrorStateComponent, SpinnerComponent, StatusTagComponent, TranslatePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-card data-testid="monthly" [heading]="heading" [attr.aria-busy]="loading()">
      @if (answer()?.preliminary) {
        <bba-status-tag meta tone="warning" data-testid="monthly-preliminary" [label]="'reporting.common.preliminary' | translate" />
      }
      @if (error(); as error) {
        <bba-error-state [compact]="true" [error]="error" (retry)="reload()" />
      } @else if (answer(); as a) {
        <bba-column-chart
          [categories]="categories()"
          [axisLabels]="axisLabels()"
          [series]="series()"
          [accessibleName]="name()"
          [caption]="caption()"
          [tableHeadings]="tableHeadings()"
          [totalRow]="true"
          [emptyTitle]="'reporting.monthly.empty' | translate: { year: a.year }"
        />
      } @else {
        <bba-spinner [compact]="true" [label]="'reporting.monthly.loading' | translate" />
      }
    </bba-card>
  `,
  styles: `
    :host {
      display: block;
      min-width: 0;
    }
    /* The card's head is a column: the tag keeps its own width, as in the reports' header. */
    bba-status-tag {
      align-self: flex-start;
    }
    /* On paper the card stays whole on one sheet, as the board's other cards. */
    @media print {
      :host {
        break-inside: avoid;
      }
    }
  `
})
export class MonthlyCardComponent {
  /** The date the months stop at; null for the server's today (no `asOf`, UC-REP-007 step 2). */
  readonly asOf = input.required<string | null>();

  private readonly api = inject(DashboardsApi);
  private readonly translate = inject(TranslateService);
  private generation = 0;

  protected readonly answer = signal<MonthlyResultsResponse | null>(null);
  protected readonly error = signal<ApiError | null>(null);
  protected readonly loading = signal(true);

  protected readonly heading = this.t('reporting.monthly.heading');
  private readonly names = {
    netSales: this.t('reporting.figures.netSales'),
    result: this.t('reporting.figures.result'),
    budgetNetSales: this.t('reporting.monthly.budgetNetSales'),
    budgetResult: this.t('reporting.monthly.budgetResult')
  };
  private readonly labels = {
    short: MONTHS.map((month) => this.t(`reporting.monthShort.${month}`)),
    cut: (month: string, day: number) => this.translate.instant('reporting.monthly.cutMonth', { month, day }) as string
  };

  protected readonly categories = computed(() => (this.answer()?.months ?? []).map((month) => monthLabel(month, this.labels)));
  protected readonly axisLabels = computed(() => (this.answer()?.months ?? []).map((month) => monthAxisLabel(month, this.labels)));
  /** The actual's two series and, when the answer carries the budget (`budget.read` and a version in force, slice 18d), the plan's two. */
  protected readonly series = computed(() => monthlySeries(this.answer()?.months ?? [], this.names));
  /** "Ver tabla": Mes, then one column per series in the legend's order (the budget's beside the figure it plans). */
  protected readonly tableHeadings = computed(() => [this.t('reporting.monthly.month'), ...this.series().map((s) => s.label)]);
  /** The cut, and when the last month is cut, what its asterisk means ("Del 01/01/2026 al 01/12/2026 · *dic: hasta el 1"). */
  protected readonly caption = computed(() => {
    const answer = this.answer();
    if (!answer) return '';
    const totals = answer.totals;
    const dates = this.translate.instant('reporting.common.dates', { from: formatDate(totals.from), to: formatDate(totals.to) }) as string;
    const cut = cutOf(answer.months, this.labels);
    return cut ? `${dates} · ${this.translate.instant('reporting.monthly.cutNote', cut) as string}` : dates;
  });
  /** The SVG's and the table's name: the heading and the cut ("Ventas y resultado por mes, del 01/01/2026 al 17/11/2026"). */
  protected readonly name = computed(() => {
    const totals = this.answer()?.totals;
    return totals
      ? (this.translate.instant('reporting.monthly.name', { from: formatDate(totals.from), to: formatDate(totals.to) }) as string)
      : this.heading;
  });

  constructor() {
    effect(() => {
      this.asOf();
      untracked(() => void this.reload());
    });
  }

  protected async reload(): Promise<void> {
    const generation = ++this.generation;
    const asOf = this.asOf();
    this.loading.set(true);
    this.error.set(null);
    try {
      const answer = await firstValueFrom(this.api.monthly(asOf));
      if (generation === this.generation) this.answer.set(answer);
    } catch (error) {
      if (generation === this.generation) this.error.set(toApiError(error));
    } finally {
      if (generation === this.generation) this.loading.set(false);
    }
  }

  private t(key: string): string {
    return this.translate.instant(key) as string;
  }
}
