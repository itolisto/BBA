import { ChangeDetectionStrategy, Component, computed, inject } from '@angular/core';
import { RouterLink } from '@angular/router';
import type { BalanceCheckSection, ControlsResponse } from '@bba/api';
import { SessionStore, OriginNav } from '@bba/core';
import {
  BannerComponent,
  CardComponent,
  ErrorStateComponent,
  SpinnerComponent,
  type StatusTone,
  StatusTagComponent,
  TableComponent,
  formatCount,
  formatDate,
  formatInstant
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { DashboardsApi } from '../dashboards/dashboards-api';
import { plural } from '../dashboards/figures';
import {
  type ScreenLink,
  approvalLinkFor,
  olderBatchesLink,
  openStatementsLink,
  pendingLink,
  periodsLink,
  windowBatchesLink
} from '../dashboards/links';
import { Loader } from '../shared/loader';
import { ReportHeaderComponent } from '../shared/report-header';

/** One line of "Documentos en espera": its text, its count, a detail under it and the list it opens. */
interface WaitingRow {
  readonly key: string;
  readonly label: string;
  readonly count: number;
  readonly detail: string | null;
  /** Null when the person cannot open the list: the count shows with no link (`approvalLinkFor`). */
  readonly link: ScreenLink | null;
  /** A second link under the detail: the batches imported before the received DTEs' window. */
  readonly extra?: { readonly label: string; readonly link: ScreenLink };
}

/**
 * "Centro de control" (UC-REP-006), at today for the current year: the periods with their state and what holds each close, the last
 * run of the weekly balance check, and the documents that wait for an outside party or a second person, each count with its list.
 * Each section only for the holder of its permission (BR-REP-008): a section the API sends as null is not shown. Prints through the
 * reports' print layout, with no CSV.
 */
@Component({
  selector: 'bba-controls-page',
  imports: [
    ReportHeaderComponent,
    CardComponent,
    TableComponent,
    StatusTagComponent,
    BannerComponent,
    SpinnerComponent,
    ErrorStateComponent,
    RouterLink,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './controls-page.html',
  styleUrl: './controls-page.scss'
})
export class ControlsPage {
  protected readonly origin = inject(OriginNav);
  private readonly api = inject(DashboardsApi);
  private readonly translate = inject(TranslateService);
  private readonly store = inject(SessionStore);

  protected readonly loader = new Loader<ControlsResponse>();
  protected readonly report = computed(() => this.loader.data);
  /** The lead (REP-08): what the page is for, with the cut date; the printed heading keeps the date alone. */
  protected readonly lead = computed(() => {
    const report = this.report();
    return report ? (this.translate.instant('reporting.controls.lead', { date: formatDate(report.today) }) as string) : null;
  });
  protected readonly subtitle = computed(() => {
    const report = this.report();
    return report ? (this.translate.instant('reporting.controls.subtitle', { date: formatDate(report.today) }) as string) : null;
  });
  protected readonly waiting = computed<WaitingRow[]>(() => {
    const report = this.report();
    return report ? this.waitingRows(report) : [];
  });
  protected readonly plural = plural;
  protected readonly periodsLink = periodsLink;
  protected readonly date = formatDate;
  protected readonly instant = formatInstant;
  /** The last day an approved reopening keeps a month open: the day before `reopenUntil`, the start of the 8th day (BR-PER-009). */
  protected lastDay(reopenUntil: string): string {
    return formatInstant(new Date(Date.parse(reopenUntil) - 1).toISOString()).slice(0, 10);
  }

  constructor() {
    void this.reload();
  }

  protected reload(): Promise<void> {
    return this.loader.run(() => firstValueFrom(this.api.controls()));
  }

  protected count(value: number): string {
    return formatCount(value);
  }

  protected monthName(month: number): string {
    return this.translate.instant(`reporting.month.${month}`) as string;
  }

  /** The tone of the last run (components.md, "Weekly balance check"); never ran is neutral. */
  protected checkTone(check: BalanceCheckSection | null | undefined): StatusTone {
    if (!check) return 'neutral';
    return check.status === 'OK' ? 'success' : 'danger';
  }

  protected checkLabel(check: Pick<BalanceCheckSection, 'status' | 'differences'> | null | undefined): string {
    if (!check) return this.translate.instant('reporting.controls.checkStatus.never') as string;
    if (check.status === 'DIFFERENCES') {
      const differences = check.differences ?? 0;
      return this.translate.instant('reporting.controls.checkStatus.DIFFERENCES.' + plural(differences), {
        count: formatCount(differences)
      }) as string;
    }
    return this.translate.instant(`reporting.controls.checkStatus.${check.status}`) as string;
  }

  /**
   * Under a FAILED run, the last run that completed (BR-REP-010): "Última verificación completa: {fecha y hora}, {resultado}", so
   * known differences stay shown until a completed run replaces them; or that none ever completed.
   */
  protected lastCompletedText(check: BalanceCheckSection): string {
    const completed = check.lastCompleted;
    if (!completed) return this.translate.instant('reporting.controls.noneCompleted') as string;
    return this.translate.instant('reporting.controls.lastCompleted', {
      time: formatInstant(completed.ranAt),
      result: this.checkLabel(completed)
    }) as string;
  }

  private waitingRows(report: ControlsResponse): WaitingRow[] {
    const t = (key: string, params?: object) => this.translate.instant(key, params) as string;
    const rows: WaitingRow[] = [];
    const sales = report.sales;
    if (sales) {
      rows.push({
        key: 'felPending',
        label: t('reporting.controls.felPending'),
        count: sales.felPending,
        detail: sales.felPendingOldest ? t('reporting.controls.oldest', { date: formatDate(sales.felPendingOldest) }) : null,
        link: pendingLink({ kind: 'SALE_FEL_PENDING', since: null })
      });
      rows.push({
        key: 'felRejected',
        label: t('reporting.controls.felRejected'),
        count: sales.felRejected,
        detail: t('reporting.controls.since', { date: formatDate(sales.since) }),
        link: pendingLink({ kind: 'SALE_FEL_REJECTED', since: sales.since })
      });
      rows.push({
        key: 'voidPending',
        label: t('reporting.controls.voidPending'),
        count: sales.voidPending,
        detail: null,
        link: pendingLink({ kind: 'SALE_VOID_PENDING', since: null })
      });
    }
    const cash = report.cashReviews;
    if (cash) {
      rows.push({
        key: 'cashReviews',
        label: t('reporting.controls.cashReviews'),
        count: cash.count,
        detail: cash.oldest ? t('reporting.controls.oldest', { date: formatDate(cash.oldest) }) : null,
        link: pendingLink({ kind: 'CASH_CLOSE_REVIEW', since: null })
      });
    }
    const statements = report.bankStatements;
    if (statements) {
      rows.push({
        key: 'bankStatements',
        label: t('reporting.controls.bankStatements'),
        count: statements.open,
        detail:
          statements.openBefore > 0
            ? t('reporting.controls.openBefore.' + plural(statements.openBefore), { count: formatCount(statements.openBefore) })
            : null,
        link: openStatementsLink()
      });
    }
    const dte = report.dteBatches;
    if (dte) {
      rows.push({
        key: 'dteAlerts',
        label: t('reporting.controls.dteAlerts'),
        count: dte.alerts,
        detail:
          dte.alerts > 0
            ? t('reporting.controls.dteBatches.' + plural(dte.batches), { count: formatCount(dte.batches), date: formatDate(dte.since) })
            : null,
        link: windowBatchesLink(dte.since),
        extra: { label: t('reporting.controls.olderBatches', { date: formatDate(dte.since) }), link: olderBatchesLink(dte.since) }
      });
    }
    for (const round of report.approvalRounds) {
      rows.push({
        key: `approvals-${round.subject}`,
        label: t(`reporting.controls.approvals.${round.subject}`),
        count: round.open,
        detail: round.oldestOpenedAt
          ? t('reporting.controls.openedSince', { date: formatInstant(round.oldestOpenedAt).slice(0, 10) })
          : null,
        link: approvalLinkFor(round.subject, (code) => this.store.can(code))
      });
    }
    return rows;
  }
}
