import { ChangeDetectionStrategy, Component, computed, effect, inject, input, untracked } from '@angular/core';
import { RouterLink } from '@angular/router';
import type { BoardResults, Figure, ManagementResponse } from '@bba/api';
import { RepApi } from '@bba/api/rep';
import { SessionStore, OriginNav } from '@bba/core';
import {
  ErrorStateComponent,
  KpiTileComponent,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  formatDate,
  todayInGuatemala,
  InfoTipComponent
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { BoardFilterComponent } from '../dashboards/board-filter';
import { periodOf, periodQuery, periodUrl } from '../dashboards/board-period';
import { BusinessLineTableComponent } from '../dashboards/business-line-table';
import { levelOf, levelTone, marginText, moneyText, ratioText } from '../dashboards/figures';
import { Loader } from '../shared/loader';
import { ReportHeaderComponent } from '../shared/report-header';

/** One figure of "Resultados del período": its label, its value, and its level with the interpretation of that level (BR-REP-013). */
interface ResultRow {
  readonly key: string;
  readonly label: string;
  readonly value: string;
  readonly level: ReturnType<typeof levelOf>;
  /** The translation key of the interpretation: `reporting.management.reading.<figure>.<level>`; null without a level. */
  readonly reading: string | null;
  readonly negative: boolean;
}

/** A figure's interpretation key (BR-REP-013): one sentence per figure and level, the level from the server, never derived here. */
export function readingKey(figure: string, level: ReturnType<typeof levelOf>): string | null {
  return level ? `reporting.management.reading.${figure}.${level.toLowerCase()}` : null;
}

/**
 * "Gerencia" (UC-REP-009), the fourth tab of the boards' frame: for a year or one month (`?anio=`, `?mes=`, BR-REP-024) the tiles
 * "Liquidez corriente" and "Prueba ácida" with their level and what that level means, "Caja y bancos" and "Resultado antes de
 * impuestos", the table by business line, "Situación financiera al corte" and "Resultados del período", each figure with a level
 * carrying its interpretation (R-17 a). A part the API did not send is not shown. Prints landscape.
 */
@Component({
  selector: 'bba-management-page',
  imports: [
    InfoTipComponent,
    ReportHeaderComponent,
    BoardFilterComponent,
    BusinessLineTableComponent,
    KpiTileComponent,
    TableComponent,
    StatusTagComponent,
    SpinnerComponent,
    ErrorStateComponent,
    RouterLink,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  // Every board prints landscape (BR-REP-024, V231 L28645-28653), its tables at 8 pt (shared/_dashboard.scss).
  host: { class: 'print-landscape' },
  templateUrl: './management-page.html',
  styleUrl: './management-page.scss'
})
export class ManagementPage {
  protected readonly origin = inject(OriginNav);
  readonly anio = input<string | undefined>();
  readonly mes = input<string | undefined>();

  private readonly api = inject(RepApi);
  private readonly translate = inject(TranslateService);
  private readonly store = inject(SessionStore);
  protected readonly today = todayInGuatemala();

  protected readonly period = computed(() => periodOf(this.anio(), this.mes(), this.today));
  protected readonly loader = new Loader<ManagementResponse>();
  protected readonly answer = computed(() => this.loader.data);
  protected readonly range = computed(() => {
    const a = this.answer();
    return a ? (this.translate.instant('reporting.common.dates', { from: formatDate(a.from), to: formatDate(a.to) }) as string) : '';
  });
  protected readonly canAging = computed(() => this.store.permissions().has('payment.read'));
  protected readonly resultRows = computed<ResultRow[]>(() => {
    const results = this.answer()?.results;
    return results ? this.rowsOf(results) : [];
  });
  /** UC-FIN-004 over the range's months, and UC-FIN-005 at the close of the range's last month. */
  protected readonly incomeStatement = computed(() => {
    const a = this.answer();
    const month = a ? Number(a.to.slice(5, 7)) : 1;
    const period = this.period();
    return { anio: String(period.year), de: String(period.month ?? 1), a: String(period.month ?? month) };
  });
  protected readonly balanceSheet = computed(() => {
    const a = this.answer();
    return { anio: String(this.period().year), mes: String(a ? Number(a.to.slice(5, 7)) : 1) };
  });
  protected readonly boardPeriod = computed(() => periodUrl(this.period()));

  protected readonly money = moneyText;
  protected readonly ratio = ratioText;
  protected readonly margin = marginText;
  protected readonly levelTone = levelTone;
  protected readonly levelOf = levelOf;
  protected readonly readingKey = readingKey;
  protected readonly date = formatDate;

  constructor() {
    effect(() => {
      this.period();
      untracked(() => void this.reload());
    });
  }

  protected reload(): Promise<void> {
    const query = periodQuery(this.period());
    return this.loader.run(() => firstValueFrom(this.api.getManagement({ query })));
  }

  private rowsOf(results: BoardResults): ResultRow[] {
    const t = (key: string) => this.translate.instant(`reporting.figures.${key}`) as string;
    const money = (key: string, cents: number): ResultRow => ({
      key,
      label: t(key),
      value: moneyText(cents),
      level: null,
      reading: null,
      negative: cents < 0
    });
    const margin = (key: string, figure: Figure, withReading: boolean): ResultRow => {
      const level = levelOf(figure);
      return {
        key,
        label: t(key),
        value: marginText(figure.value),
        level,
        reading: withReading ? readingKey(key, level) : null,
        negative: false
      };
    };
    return [
      money('netSales', results.netSales),
      money('grossProfit', results.grossProfit),
      margin('grossMargin', results.grossMarginBp, true),
      money('operatingResult', results.operatingResult),
      margin('operatingMargin', results.operatingMarginBp, false),
      money('resultBeforeTax', results.result),
      margin('netMargin', results.netMarginBp, true)
    ];
  }
}
