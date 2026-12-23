import { ChangeDetectionStrategy, Component, OnInit, computed, inject, input, signal } from '@angular/core';
import { MatDialog } from '@angular/material/dialog';
import { Router, RouterLink } from '@angular/router';
import type { PeriodResponse } from '@bba/api';
import { PerApi } from '@bba/api/per';
import { type ApiError, IdempotencyKey, OriginNav, SessionStore, errorKey, toApiError } from '@bba/core';
import {
  ButtonComponent,
  ConfirmDialogService,
  EmptyStateComponent,
  ErrorStateComponent,
  InfoTipComponent,
  PageHeaderComponent,
  ReasonComponent,
  SpinnerComponent,
  StatusTagComponent,
  ToastService,
  formatCount,
  formatDate,
  formatInstant,
  todayInGuatemala,
  TableComponent,
  dialogSize
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { PeriodChecksDialogComponent, type PeriodChecksDialogData } from './period-checks-dialog';
import { canDecide, lastOpenDay, reopenLastDay } from './period-checks';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; periods: PeriodResponse[] };

const MINIMUM_YEAR = 2000;
const MOTIVE_LENGTH = 500;

/**
 * The accounting periods of one fiscal year (UC-PER-001..006, UC-PER-009): the twelve months with their state (`FUTURE` "Por abrir",
 * open, closed, since slice 13a reopened until a day, closed by the system or with pending items, a reopening requested), and for
 * those who may, the actions: open the year, see a month's checks, close it through them, request its reopening with a reason, and
 * approve or reject another person's request. The year is in the URL (`?anio=2026`).
 */
@Component({
  selector: 'bba-periods-page',
  imports: [
    TableComponent,
    RouterLink,
    InfoTipComponent,
    ReasonComponent,
    PageHeaderComponent,
    ButtonComponent,
    SpinnerComponent,
    ErrorStateComponent,
    EmptyStateComponent,
    StatusTagComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './periods-page.html',
  styleUrl: './periods-page.scss'
})
export class PeriodsPage implements OnInit {
  /** The year, bound from the query string; the current year in Guatemala when absent. */
  readonly anio = input<string | undefined>();

  private readonly api = inject(PerApi);
  private readonly router = inject(Router);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly dialog = inject(MatDialog);
  private readonly translate = inject(TranslateService);
  protected readonly origin = inject(OriginNav);
  private readonly toast = inject(ToastService);
  protected readonly session = inject(SessionStore);

  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly opening = signal(false);
  protected readonly openingError = signal<string | null>(null);
  private readonly openKey = new IdempotencyKey();
  // One key per dialog: a retry of the same request is the same attempt (UC-PER-004, idempotent).
  private readonly reopenKey = new IdempotencyKey();
  private generation = 0;

  protected readonly year = computed(() => {
    const parsed = Number(this.anio());
    return Number.isInteger(parsed) && parsed >= MINIMUM_YEAR ? parsed : Number(todayInGuatemala().slice(0, 4));
  });
  protected readonly months = Array.from({ length: 12 }, (_, index) => index + 1);

  ngOnInit(): void {
    void this.reload();
  }

  /** Called by the router when `?anio` changes. */
  protected async reload(): Promise<void> {
    const generation = ++this.generation;
    this.load.set({ state: 'loading' });
    try {
      const answer = await firstValueFrom(this.api.listPeriods({ query: { year: this.year() } }));
      if (generation === this.generation) this.load.set({ state: 'ready', periods: answer.items });
    } catch (error) {
      if (generation === this.generation) this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  protected goTo(year: number): void {
    void this.router.navigate([], { queryParams: { anio: year }, queryParamsHandling: 'merge' }).then(() => this.reload());
  }

  protected formatCount = formatCount;
  protected formatDate = formatDate;
  protected formatInstant = formatInstant;

  protected async openYear(): Promise<void> {
    if (this.opening()) return;
    this.opening.set(true);
    this.openingError.set(null);
    try {
      const year = this.year();
      const answer = await firstValueFrom(this.api.openFiscalYear({ header: { 'Idempotency-Key': this.openKey.current() } }, { year }));
      this.openKey.renew();
      this.load.set({ state: 'ready', periods: answer.items });
      this.toast.success('ledger.periods.opened', { year });
    } catch (error) {
      const failure = toApiError(error);
      this.openingError.set(errorKey(failure.code));
      // The year exists already (another person opened it): show it.
      if (failure.code === 'PER_YEAR_EXISTS') await this.reload();
    } finally {
      this.opening.set(false);
    }
  }

  /**
   * The close (UC-PER-003) and "Verificaciones" (UC-PER-006) share one dialog: it lists the month's checks, each failing one with a
   * link to its list (since slice 13a, in place of the 7d banner of the cash closes in review), and in `close` mode closes the month.
   */
  protected close(period: PeriodResponse): void {
    this.openChecks(period, 'close');
  }

  protected showChecks(period: PeriodResponse): void {
    this.openChecks(period, 'view');
  }

  private openChecks(period: PeriodResponse, mode: PeriodChecksDialogData['mode']): void {
    this.dialog
      .open<PeriodChecksDialogComponent, PeriodChecksDialogData, boolean>(PeriodChecksDialogComponent, {
        ...dialogSize('md'),
        data: { period, mode }
      })
      .afterClosed()
      .subscribe((done) => {
        if (mode === 'close') this.afterChange(!!done, 'ledger.periods.closed', period);
      });
  }

  /** UC-PER-005: another holder of `period.reopen` approves the request; the month opens through its 7th day. */
  protected approve(period: PeriodResponse): void {
    const pending = period.pendingReopen;
    if (!pending) return;
    this.confirm
      .confirm({
        title: 'ledger.periods.approveTitle',
        message: 'ledger.periods.approveMessage',
        warning: 'ledger.periods.approveWarning',
        params: { period: this.periodName(period), reason: pending.reason, until: formatDate(reopenLastDay(todayInGuatemala())) },
        tone: 'warn',
        confirmLabel: 'ledger.periods.approve',
        icon: 'lock_open',
        action: () =>
          firstValueFrom(this.api.approvePeriodReopen({ path: { id: pending.id }, header: { 'If-Match': `"${pending.version}"` } })),
        refresh: () => this.reload()
      })
      .subscribe((done) => this.afterConfirmation(done, 'ledger.periods.approved', period));
  }

  /** UC-PER-009: another holder of `period.reopen` rejects the request with a reason; the month stays closed. */
  protected reject(period: PeriodResponse): void {
    const pending = period.pendingReopen;
    if (!pending) return;
    this.confirm
      .confirm({
        title: 'ledger.periods.rejectTitle',
        message: 'ledger.periods.rejectMessage',
        params: { period: this.periodName(period), reason: pending.reason },
        tone: 'warn',
        confirmLabel: 'ledger.periods.reject',
        icon: 'block',
        reason: { label: 'ledger.periods.motive', maxLength: MOTIVE_LENGTH },
        action: (reason) =>
          firstValueFrom(
            this.api.rejectPeriodReopen({ path: { id: pending.id }, header: { 'If-Match': `"${pending.version}"` } }, { reason })
          ),
        refresh: () => this.reload()
      })
      .subscribe((done) => this.afterConfirmation(done, 'ledger.periods.rejected', period));
  }

  /** Whether the signed-in person may decide [period]'s request: a holder of `period.reopen` who did not ask (BR-APR-002). */
  protected decides(period: PeriodResponse): boolean {
    return this.session.can('period.reopen') && canDecide(period, this.session.me()?.user.id);
  }

  protected openUntil(period: PeriodResponse): string | null {
    return period.reopenUntil ? formatDate(lastOpenDay(period.reopenUntil)) : null;
  }

  protected reopen(period: PeriodResponse): void {
    this.reopenKey.renew();
    this.confirm
      .confirm({
        title: 'ledger.periods.reopenTitle',
        message: 'ledger.periods.reopenMessage',
        params: { period: this.periodName(period) },
        tone: 'warn',
        confirmLabel: 'ledger.periods.reopen',
        icon: 'lock_open',
        reason: { label: 'ledger.periods.motive', maxLength: MOTIVE_LENGTH },
        action: (reason) =>
          firstValueFrom(
            this.api.requestPeriodReopen({ path: { id: period.id }, header: { 'Idempotency-Key': this.reopenKey.current() } }, { reason })
          ),
        refresh: () => this.reload()
      })
      .subscribe((done) => this.afterConfirmation(done, 'ledger.periods.reopenRequested', period));
  }

  /** After a confirmation: on success it has already read the list again; on a refusal or a cancel, read it here. */
  private afterConfirmation(done: boolean, notice: string, period: PeriodResponse): void {
    if (done) this.toast.success(notice, { period: this.periodName(period) });
    else void this.reload();
  }

  /** After the checks dialog closes: on success a notice and a fresh list; on a refusal the dialog already showed the code, so reload to show the truth. */
  private afterChange(done: boolean, notice: string, period: PeriodResponse): void {
    if (done) this.toast.success(notice, { period: this.periodName(period) });
    // A refusal (stale version, already closed) leaves the dialog open with its code; closing it by cancel still re-reads, cheaply.
    void this.reload();
  }

  /** The tone table of components.md: open success, closed neutral, `FUTURE` info. */
  protected stateTone(status: PeriodResponse['status']): 'success' | 'neutral' | 'info' {
    return status === 'OPEN' ? 'success' : status === 'FUTURE' ? 'info' : 'neutral';
  }

  /** "noviembre 2026": the month in words, in the titles and notices (GAP-LED-01). */
  protected periodName(period: PeriodResponse): string {
    return `${(this.translate.instant(this.monthKey(period.month)) as string).toLowerCase()} ${period.year}`;
  }

  /** Whether "Cerrar" is offered but would be refused: a blocking check still fails (BR-PER-008). */
  protected closeBlocked(period: PeriodResponse): boolean {
    return (period.checks?.blocking ?? 0) > 0;
  }

  protected monthKey(month: number): string {
    return `ledger.month.${month}`;
  }
}
