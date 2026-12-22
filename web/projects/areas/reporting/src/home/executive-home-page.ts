import { ChangeDetectionStrategy, Component, computed, effect, inject, input, untracked } from '@angular/core';
import { RouterLink } from '@angular/router';
import type { DashboardResponse, Figure } from '@bba/api';
import { RepApi } from '@bba/api/rep';
import { SessionStore, OriginNav } from '@bba/core';
import {
  ErrorStateComponent,
  KpiTileComponent,
  SpinnerComponent,
  StatusTagComponent,
  formatDate,
  todayInGuatemala,
  InfoTipComponent
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { BoardFilterComponent } from '../dashboards/board-filter';
import { monthlyAsOfOf, periodOf, periodQuery, periodUrl } from '../dashboards/board-period';
import { BusinessLineTableComponent } from '../dashboards/business-line-table';
import { levelOf, levelTone, marginText, moneyText } from '../dashboards/figures';
import { boardsLinks, controlCentreLink, incomeStatementLink, payablesLink, receivablesLink } from '../dashboards/links';
import { MonthlyCardComponent } from '../dashboards/monthly-card';
import { Loader } from '../shared/loader';
import { ReportHeaderComponent } from '../shared/report-header';

/** One tile of the home page: its label, its formatted value and, for a margin, its level. */
interface Tile {
  readonly key: string;
  readonly label: string;
  readonly value: string;
  readonly level?: ReturnType<typeof levelOf>;
}

/**
 * "Inicio ejecutivo" (UC-REP-003), the first tab of the boards' frame: for a year or one month (`?anio=`, `?mes=`, BR-REP-024, the
 * same filter as the other four boards) the range's results with their margins, the receivables and the payables at its end, the
 * table by business line, the card "Ventas y resultado por mes" and the links to the other boards. Liquidity, cash and the stock's
 * value are the boards' (UC-REP-008, UC-REP-009), no longer here. A part the API did not send is not shown (BR-REP-008). Prints
 * landscape through the frame's "Imprimir / PDF": the legal name and NIT heading the paper; the filter and the links stay off it.
 */
@Component({
  selector: 'bba-executive-home-page',
  imports: [
    InfoTipComponent,
    ReportHeaderComponent,
    BoardFilterComponent,
    BusinessLineTableComponent,
    KpiTileComponent,
    StatusTagComponent,
    SpinnerComponent,
    ErrorStateComponent,
    MonthlyCardComponent,
    RouterLink,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  // Every board prints landscape (BR-REP-024, V231 L28645-28653), its tables at 8 pt (shared/_dashboard.scss).
  host: { class: 'print-landscape' },
  templateUrl: './executive-home-page.html',
  styleUrl: './executive-home-page.scss'
})
export class ExecutiveHomePage {
  protected readonly origin = inject(OriginNav);
  readonly anio = input<string | undefined>();
  readonly mes = input<string | undefined>();

  private readonly api = inject(RepApi);
  private readonly store = inject(SessionStore);
  private readonly translate = inject(TranslateService);

  protected readonly today = todayInGuatemala();
  protected readonly period = computed(() => periodOf(this.anio(), this.mes(), this.today));
  protected readonly loader = new Loader<DashboardResponse>();
  protected readonly answer = computed(() => this.loader.data);
  /** Whether any part came back: with none, the board says the profile reads none of its figures (UC-REP-003 A1). */
  protected readonly anyPart = computed(() => {
    const a = this.answer();
    return !!a && [a.results, a.receivables, a.payables, a.byLine].some((part) => !!part);
  });
  /** "Algunas cifras solo se muestran a la fecha de hoy.": a part shown at today is hidden at the period's end (BR-REP-008). */
  protected readonly todayOnly = computed(() => this.answer()?.todayOnly ?? false);
  protected readonly canPayablesAging = computed(() => this.store.permissions().has('payment.read'));
  /** `report.read`: the card by month, the links to the other boards and to the control centre ("Ver también"). */
  protected readonly canReport = computed(() => this.store.permissions().has('report.read'));
  protected readonly range = computed(() => {
    const answer = this.answer();
    return answer
      ? (this.translate.instant('reporting.common.dates', { from: formatDate(answer.from), to: formatDate(answer.to) }) as string)
      : '';
  });
  /** The monthly card's date: the period's end, none at today so the server decides today (UC-REP-007 step 2). */
  protected readonly monthlyAsOf = computed(() => monthlyAsOfOf(this.period(), this.today));
  protected readonly boards = computed(() => boardsLinks(periodUrl(this.period())));
  protected readonly incomeStatement = computed(() => {
    const answer = this.answer();
    const period = this.period();
    return answer ? incomeStatementLink(period.year, period.month, answer.to) : null;
  });

  protected readonly resultTiles = computed<Tile[]>(() => {
    const results = this.answer()?.results;
    if (!results) return [];
    return [
      this.money('netSales', results.netSales),
      this.money('costOfSales', results.costOfSales),
      this.money('operatingExpenses', results.operatingExpenses),
      this.money('result', results.result),
      this.figure('grossMargin', results.grossMarginBp, marginText),
      this.figure('netMargin', results.netMarginBp, marginText)
    ];
  });

  protected readonly levelTone = levelTone;
  protected readonly moneyText = moneyText;
  protected readonly receivablesLink = receivablesLink;
  protected readonly payablesLink = payablesLink;
  protected readonly controlCentreLink = controlCentreLink();
  protected readonly date = formatDate;

  constructor() {
    effect(() => {
      this.period();
      untracked(() => void this.reload());
    });
  }

  protected reload(): Promise<void> {
    const query = periodQuery(this.period());
    return this.loader.run(() => firstValueFrom(this.api.getDashboard({ query })));
  }

  private money(key: string, cents: number): Tile {
    return { key, label: this.translate.instant(`reporting.figures.${key}`) as string, value: moneyText(cents) };
  }

  private figure(key: string, figure: Figure, text: (basisPoints: number | null | undefined) => string): Tile {
    return { key, label: this.translate.instant(`reporting.figures.${key}`) as string, value: text(figure.value), level: levelOf(figure) };
  }
}
