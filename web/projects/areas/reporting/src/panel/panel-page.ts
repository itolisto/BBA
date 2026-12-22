import { ChangeDetectionStrategy, Component, computed, effect, inject, input, untracked } from '@angular/core';
import { RouterLink } from '@angular/router';
import type { PanelMonth, PanelResponse } from '@bba/api';
import { RepApi } from '@bba/api/rep';
import { SessionStore, OriginNav } from '@bba/core';
import {
  CardComponent,
  ColumnChartComponent,
  type ColumnChartSeries,
  ErrorStateComponent,
  KpiTileComponent,
  SpinnerComponent,
  TableComponent,
  formatDate,
  formatMoney,
  todayInGuatemala,
  InfoTipComponent
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { BoardFilterComponent } from '../dashboards/board-filter';
import { periodOf, periodQuery } from '../dashboards/board-period';
import { BusinessLineTableComponent } from '../dashboards/business-line-table';
import { moneyText, plural } from '../dashboards/figures';
import { Loader } from '../shared/loader';
import { ReportHeaderComponent } from '../shared/report-header';

/**
 * "Panel de control" (UC-REP-008), the second tab of the boards' frame: for a year or one month (`?anio=`, `?mes=`, BR-REP-024) the
 * tiles "Ventas netas" (with "{n} facturas emitidas"), "Cuentas por cobrar a clientes", "Inventario valorizado" and "Caja y bancos",
 * "Actividad por línea de negocio", "Evolución de la operación" and "Control operativo". A part the API did not send is not shown,
 * never as 0 (BR-REP-008); each count of "Control operativo" likewise. Prints landscape through the frame's "Imprimir / PDF".
 */
@Component({
  selector: 'bba-panel-page',
  imports: [
    InfoTipComponent,
    ReportHeaderComponent,
    BoardFilterComponent,
    BusinessLineTableComponent,
    ColumnChartComponent,
    KpiTileComponent,
    CardComponent,
    TableComponent,
    SpinnerComponent,
    ErrorStateComponent,
    RouterLink,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  // Every board prints landscape (BR-REP-024, V231 L28645-28653), its tables at 8 pt (shared/_dashboard.scss).
  host: { class: 'print-landscape' },
  templateUrl: './panel-page.html',
  styleUrl: './panel-page.scss'
})
export class PanelPage {
  protected readonly origin = inject(OriginNav);
  readonly anio = input<string | undefined>();
  readonly mes = input<string | undefined>();

  private readonly api = inject(RepApi);
  private readonly translate = inject(TranslateService);
  private readonly store = inject(SessionStore);
  protected readonly today = todayInGuatemala();

  protected readonly period = computed(() => periodOf(this.anio(), this.mes(), this.today));
  protected readonly loader = new Loader<PanelResponse>();
  protected readonly panel = computed(() => this.loader.data);
  protected readonly range = computed(() => {
    const panel = this.panel();
    return panel
      ? (this.translate.instant('reporting.common.dates', { from: formatDate(panel.from), to: formatDate(panel.to) }) as string)
      : '';
  });
  protected readonly canStock = computed(() => this.store.permissions().has('stock.read'));
  protected readonly canAudit = computed(() => this.store.can('audit.read'));
  protected readonly months = computed<readonly PanelMonth[]>(() => this.panel()?.months ?? []);
  protected readonly monthsTotal = computed(() => {
    const months = this.months();
    return {
      netSales: months.reduce((sum, month) => sum + month.netSales, 0),
      grossProfit: months.reduce((sum, month) => sum + month.grossProfit, 0),
      operatingResult: months.reduce((sum, month) => sum + month.operatingResult, 0)
    };
  });

  /** "Ventas y resultado por mes" from the answer's own months (no request of its own): a single month shows that month alone. */
  protected readonly chart = computed(() => {
    const months = this.months();
    const t = (key: string) => this.translate.instant(key) as string;
    const series: ColumnChartSeries[] = [
      {
        key: 'netSales',
        label: t('reporting.figures.netSales'),
        kind: 'column',
        color: 'chart-series-1',
        values: months.map((m) => m.netSales)
      },
      {
        key: 'operatingResult',
        label: t('reporting.figures.operatingResult'),
        kind: 'line',
        color: 'chart-series-2',
        values: months.map((m) => m.operatingResult)
      }
    ];
    const short = (month: string) => t(`reporting.monthShort.${Number(month.split('-')[1])}`);
    return {
      categories: months.map((m) => short(m.month)),
      series,
      headings: [t('reporting.panel.period'), ...series.map((s) => s.label)],
      name: this.translate.instant('reporting.panel.chartName', { range: this.range() }) as string
    };
  });

  protected readonly money = moneyText;
  protected readonly plain = formatMoney;
  protected readonly plural = plural;
  protected readonly date = formatDate;

  constructor() {
    effect(() => {
      this.period();
      untracked(() => void this.reload());
    });
  }

  protected reload(): Promise<void> {
    const query = periodQuery(this.period());
    return this.loader.run(() => firstValueFrom(this.api.getPanel({ query })));
  }

  /** "2026-03" as "Marzo de 2026" (the months of "Evolución de la operación"). */
  protected monthName(month: string): string {
    const [year, number] = month.split('-');
    return this.translate.instant('reporting.common.oneMonth', {
      month: this.translate.instant(`reporting.month.${Number(number)}`),
      year
    }) as string;
  }

  /** The audit log opened on the critical events of the range (UC-AUD-001's filters). */
  protected auditQuery(panel: PanelResponse): Record<string, string> {
    return { severidad: 'CRITICAL', desde: panel.from, hasta: panel.to };
  }
}
