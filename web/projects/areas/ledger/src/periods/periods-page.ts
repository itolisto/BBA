import { ChangeDetectionStrategy, Component, OnInit, computed, inject, input, signal } from '@angular/core';
import { Router, RouterLink } from '@angular/router';
import type { PeriodResponse } from '@bba/api';
import { PerApi } from '@bba/api/per';
import { type ApiError, IdempotencyKey, SessionStore, errorKey, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  ConfirmDialogService,
  EmptyStateComponent,
  ErrorStateComponent,
  PageHeaderComponent,
  SpinnerComponent,
  StatusTagComponent,
  ToastService,
  formatCount,
  formatDate,
  formatInstant,
  todayInGuatemala,
  TableComponent
} from '@bba/ui';
import { TranslatePipe } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; periods: PeriodResponse[] };

const MINIMUM_YEAR = 2000;
const MOTIVE_LENGTH = 500;

/**
 * The accounting periods of one fiscal year (UC-PER-001..004): the twelve months with their state, and for those who may, the
 * actions to open the year, close a month and reopen it with a motive. The year is in the URL (`?anio=2026`).
 */
@Component({
  selector: 'bba-periods-page',
  imports: [
    TableComponent,
    PageHeaderComponent,
    ButtonComponent,
    SpinnerComponent,
    ErrorStateComponent,
    EmptyStateComponent,
    StatusTagComponent,
    BannerComponent,
    RouterLink,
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
  private readonly toast = inject(ToastService);
  protected readonly session = inject(SessionStore);

  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly opening = signal(false);
  protected readonly openingError = signal<string | null>(null);
  private readonly openKey = new IdempotencyKey();
  // One key per dialog: a retry of the same request is the same attempt (UC-PER-004, idempotent).
  private readonly reopenKey = new IdempotencyKey();
  private generation = 0;
  /**
   * UC-PER-003 E7 with `holder` `CASH_SESSION` (the 7d fix round): cash closes of the period wait for review; said under the header
   * after the dialog, with a link to them for who reads every session.
   */
  protected readonly held = signal<{ count: number } | null>(null);
  protected readonly canCash = this.session.can('cash.read');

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

  protected close(period: PeriodResponse): void {
    this.held.set(null);
    this.confirm
      .confirm({
        title: 'ledger.periods.closeTitle',
        message: 'ledger.periods.closeMessage',
        params: { period: this.periodName(period) },
        tone: 'warn',
        confirmLabel: 'ledger.periods.close',
        icon: 'lock',
        action: async () => {
          try {
            return await firstValueFrom(this.api.closePeriod({ path: { id: period.id } }));
          } catch (error) {
            const failure = toApiError(error);
            if (failure.code === 'PER_DOCUMENTS_PENDING' && failure.params['holder'] === 'CASH_SESSION') {
              this.held.set({ count: Number(failure.params['count'] ?? 0) });
            }
            throw error;
          }
        }
      })
      .subscribe((done) => this.afterChange(done, 'ledger.periods.closed', period));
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
          )
      })
      .subscribe((done) => this.afterChange(done, 'ledger.periods.reopenRequested', period));
  }

  /** After the dialog closes: on success a notice and a fresh list; on a refusal the dialog already showed the code, so reload to show the truth. */
  private afterChange(done: boolean, notice: string, period: PeriodResponse): void {
    if (done) this.toast.success(notice, { period: this.periodName(period) });
    // A refusal (stale version, already closed) leaves the dialog open with its code; closing it by cancel still re-reads, cheaply.
    void this.reload();
  }

  protected periodName(period: PeriodResponse): string {
    return `${period.year}-${String(period.month).padStart(2, '0')}`;
  }

  protected monthKey(month: number): string {
    return `ledger.month.${month}`;
  }
}
