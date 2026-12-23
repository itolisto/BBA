import { ChangeDetectionStrategy, Component, OnInit, computed, inject, input, signal } from '@angular/core';
import { Router, RouterLink } from '@angular/router';
import type { YearCloseResponse, YearClosePreview } from '@bba/api';
import { PerApi } from '@bba/api/per';
import { type ApiError, IdempotencyKey, SessionStore, toApiError } from '@bba/core';
import {
  ButtonComponent,
  ConfirmDialogService,
  EmptyStateComponent,
  ErrorStateComponent,
  KpiTileComponent,
  PageHeaderComponent,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  ToastService,
  formatCount,
  formatInstant,
  formatMoney,
  todayInGuatemala
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { statusTone } from './year-close-rules';

type Load =
  | { state: 'loading' }
  | { state: 'error'; error: ApiError }
  | { state: 'ready'; items: YearCloseResponse[]; preview: YearClosePreview | null };

const MINIMUM_YEAR = 2000;
const MOTIVE_LENGTH = 500;

/**
 * "Cierre del ejercicio" (UC-PER-010..012, UC-JRN-005..007; `/contabilidad/cierre-del-ejercicio?anio=`): a year's closing entry. It
 * shows the preview (what the entry would post, with the fingerprint a request keeps) while no closing is live, and each closing of
 * the year with its state, its entries and the actions its state allows: another holder approves or rejects a pending request; a
 * third holder voids a posted one. The default year is the previous one (the year just ended).
 */
@Component({
  selector: 'bba-year-close-page',
  imports: [
    PageHeaderComponent,
    ButtonComponent,
    EmptyStateComponent,
    ErrorStateComponent,
    KpiTileComponent,
    SpinnerComponent,
    StatusTagComponent,
    TableComponent,
    RouterLink,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './year-close-page.html',
  styleUrl: './year-close-page.scss'
})
export class YearClosePage implements OnInit {
  /** The year, bound from the query string; the year before the current one in Guatemala when absent. */
  readonly anio = input<string | undefined>();

  private readonly api = inject(PerApi);
  private readonly router = inject(Router);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  protected readonly session = inject(SessionStore);

  protected readonly load = signal<Load>({ state: 'loading' });
  private readonly requestKey = new IdempotencyKey();
  private generation = 0;

  protected readonly year = computed(() => {
    const parsed = Number(this.anio());
    return Number.isInteger(parsed) && parsed >= MINIMUM_YEAR ? parsed : Number(todayInGuatemala().slice(0, 4)) - 1;
  });
  protected readonly canPost = computed(() => this.session.can('year_close.post'));

  protected formatMoney = formatMoney;
  protected formatCount = formatCount;
  protected formatInstant = formatInstant;
  protected tone = statusTone;

  ngOnInit(): void {
    void this.reload();
  }

  protected async reload(): Promise<void> {
    const generation = ++this.generation;
    this.load.set({ state: 'loading' });
    try {
      const answer = await firstValueFrom(this.api.listYearCloses({ query: { year: this.year() } }));
      if (generation === this.generation) this.load.set({ state: 'ready', items: answer.items, preview: answer.preview ?? null });
    } catch (error) {
      if (generation === this.generation) this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  protected goTo(year: number): void {
    void this.router.navigate([], { queryParams: { anio: year }, queryParamsHandling: 'merge' }).then(() => this.reload());
  }

  /** Whether the signed-in person may decide [close]: a holder who did not ask for it (BR-APR-002). */
  protected decides(close: YearCloseResponse): boolean {
    return close.status === 'PENDIENTE' && this.canPost() && close.requestedBy !== this.session.me()?.user.id;
  }

  /** Whether the person may void [close]: neither its requester nor its approver (BR-APR-007). */
  protected voids(close: YearCloseResponse): boolean {
    const me = this.session.me()?.user.id;
    return close.status === 'CONTABILIZADO' && this.canPost() && close.requestedBy !== me && close.decidedBy !== me;
  }

  protected request(): void {
    this.requestKey.renew();
    const state = this.load();
    const preview = state.state === 'ready' ? state.preview : null;
    this.confirm
      .confirm({
        title: 'ledger.yearClose.requestTitle',
        message: 'ledger.yearClose.requestMessage',
        // The confirmation restates what will be posted: the result and the lines of the closing entry (LED-07).
        params: {
          year: this.year(),
          lines: preview ? formatCount(preview.lineCount) : '',
          net: preview ? `Q ${formatMoney(Math.abs(preview.net))}` : '',
          kind: this.translate.instant(preview && preview.net < 0 ? 'ledger.yearClose.loss' : 'ledger.yearClose.profit') as string
        },
        confirmLabel: 'ledger.yearClose.request',
        icon: 'event',
        action: () =>
          firstValueFrom(this.api.requestYearClose({ header: { 'Idempotency-Key': this.requestKey.current() } }, { year: this.year() })),
        refresh: () => this.reload()
      })
      .subscribe((done) => this.afterChange(done, 'ledger.yearClose.requested'));
  }

  protected approve(close: YearCloseResponse): void {
    this.confirm
      .confirm({
        title: 'ledger.yearClose.approveTitle',
        message: 'ledger.yearClose.approveMessage',
        warning: 'ledger.yearClose.approveWarning',
        params: { year: close.fiscalYear },
        tone: 'warn',
        confirmLabel: 'ledger.yearClose.approve',
        icon: 'task_alt',
        action: () => firstValueFrom(this.api.approveYearClose({ path: { id: close.id }, header: { 'If-Match': `"${close.version}"` } })),
        refresh: () => this.reload()
      })
      .subscribe((done) => this.afterChange(done, 'ledger.yearClose.approved'));
  }

  protected reject(close: YearCloseResponse): void {
    this.confirm
      .confirm({
        title: 'ledger.yearClose.rejectTitle',
        message: 'ledger.yearClose.rejectMessage',
        params: { year: close.fiscalYear },
        tone: 'warn',
        confirmLabel: 'ledger.yearClose.reject',
        icon: 'block',
        reason: { label: 'ledger.yearClose.motive', maxLength: MOTIVE_LENGTH },
        action: (reason) =>
          firstValueFrom(this.api.rejectYearClose({ path: { id: close.id }, header: { 'If-Match': `"${close.version}"` } }, { reason })),
        refresh: () => this.reload()
      })
      .subscribe((done) => this.afterChange(done, 'ledger.yearClose.rejected'));
  }

  protected voidClose(close: YearCloseResponse): void {
    this.confirm
      .confirm({
        title: 'ledger.yearClose.voidTitle',
        message: 'ledger.yearClose.voidMessage',
        params: { year: close.fiscalYear },
        tone: 'warn',
        confirmLabel: 'ledger.yearClose.void',
        icon: 'undo',
        reason: { label: 'ledger.yearClose.motive', maxLength: MOTIVE_LENGTH },
        action: (reason) =>
          firstValueFrom(this.api.voidYearClose({ path: { id: close.id }, header: { 'If-Match': `"${close.version}"` } }, { reason })),
        refresh: () => this.reload()
      })
      .subscribe((done) => this.afterChange(done, 'ledger.yearClose.voided'));
  }

  private afterChange(done: boolean, notice: string): void {
    // A confirmed action has already read the year again; a refusal or a cancel reads it here.
    if (done) this.toast.success(notice, { year: this.year() });
    else void this.reload();
  }
}
