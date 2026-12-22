import { DOCUMENT, NgTemplateOutlet } from '@angular/common';
import { ChangeDetectionStrategy, Component, computed, effect, inject, input, output, signal, untracked } from '@angular/core';
import { MatDialog } from '@angular/material/dialog';
import { RouterLink } from '@angular/router';
import type { CashDepositCorrectionResponse, CashSessionDeposit, CashSessionResponse } from '@bba/api';
import { PosApi } from '@bba/api/pos';
import { ActionLock, type ApiError, OriginNav, SessionStore, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  CardComponent,
  ConfirmDialogService,
  EmptyStateComponent,
  ErrorStateComponent,
  InfoTipComponent,
  KpiTileComponent,
  PageHeaderComponent,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  ToastService,
  dialogSize,
  formatDate,
  formatInstant,
  formatMoney
} from '@bba/ui';
import { reconciledVoidLink, reconciledVoidParams } from '@bba/widgets';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import {
  CASH_DEPOSIT_TONE,
  CASH_SESSION_TONE,
  CORRECTION_REASON_LENGTH,
  CORRECTION_TONE,
  DEPOSIT_VOID_REASON_LENGTH,
  DIFFERENCE_TONE,
  differenceKind,
  reviewBar,
  voidedDocuments,
  depositsAfterClose,
  correctionBar,
  correctionOffered,
  correctionVoidBar,
  oneLine
} from '../cash-rules';
import { FEL_TONE } from '../sale-rules';
import { CloseSessionDialog, type CloseDialogData, type CloseDialogResult } from './close-session-dialog';
import { CorrectionDialog, type CorrectionDialogData, type CorrectionDialogResult } from './correction-dialog';
import { DepositDialog, type DepositDialogData, type DepositDialogResult, period } from './deposit-dialog';
import { ReviewCloseDialog, type ReviewDialogData, type ReviewDialogResult } from './review-dialog';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; session: CashSessionResponse };

/**
 * A cash session (UC-POS-002) as "Caja" and the session's page show it: the header (number, status, branch, cashier, opening, and the
 * close's time and who), the figures (float, cash sales, cash receipts, deposits, expected cash; the card sales apart, not part of the
 * cash), once closed the count, the difference ("Cuadra", "Faltante de Q…", "Sobrante de Q…"), the notes and the entry; then the sales,
 * the cash receipts (for `receipt.read`) and the deposits with their entries. For the session's own cashier while it is open:
 * "Registrar depósito" (UC-POS-004) and "Cerrar caja / arqueo" (UC-POS-005), the latter disabled while a counted sale waits for the
 * certifier. "Anular depósito" (UC-POS-006) on each live deposit of an open session for who holds `cash.read` and `cash.operate`,
 * shown disabled with the reason to its author (BR-APR-007). The API decides; the page only follows the status, the caller and
 * `pendingCertification`. 10a-2: each deposit shows what it still credits its own bank account ("Acreditado en su cuenta") and its
 * corrections (UC-POS-002); on a closed session's live deposit, "Corregir depósito" (UC-POS-010) for who reads every session and
 * operates cash, shown disabled with the reason to the session's cashier; on each live correction "Anular corrección" (UC-POS-011),
 * disabled with the reason for its author and the session's cashier.
 */
@Component({
  selector: 'bba-cash-session-view',
  imports: [
    NgTemplateOutlet,
    RouterLink,
    PageHeaderComponent,
    ButtonComponent,
    CardComponent,
    BannerComponent,
    KpiTileComponent,
    StatusTagComponent,
    TableComponent,
    SpinnerComponent,
    ErrorStateComponent,
    EmptyStateComponent,
    InfoTipComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './cash-session-view.html',
  styleUrl: './cash-session-view.scss'
})
export class CashSessionView {
  readonly sessionId = input.required<string>();
  /** `page`: the session's own page, with its `h1` and the way back; `desk`: inside "Caja", under its `h1`. */
  readonly mode = input<'page' | 'desk'>('page');
  /** The session as last read or written: "Caja" follows it (a close ends the cashier's open session). */
  readonly changed = output<CashSessionResponse>();

  private readonly api = inject(PosApi);
  private readonly document = inject(DOCUMENT);
  private readonly dialog = inject(MatDialog);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  private readonly store = inject(SessionStore);
  protected readonly origin = inject(OriginNav);

  protected readonly canJournal = this.store.can('journal.read');
  protected readonly canSales = this.store.can('sale.read');
  protected readonly canReceipts = this.store.can('receipt.read');
  /** UC-POS-002 (10a-2): a correction's other bank account and statement line are bank detail (`bank.read`). */
  protected readonly canBank = this.store.can('bank.read');
  /** UC-POS-006: who reads every session and operates cash may void another person's deposit. */
  protected readonly canSupervise = this.store.can('cash.read') && this.store.can('cash.operate');
  /** The not-found state's way out: the list for who reads every session, "Caja" for a cashier. */
  protected readonly notFoundRoute = this.store.can('cash.read') ? '/ventas/caja/sesiones' : '/ventas/caja';
  protected readonly notFoundLabel = this.store.can('cash.read') ? 'sales.cash.notFound.listLink' : 'sales.cash.notFound.link';
  protected readonly load = signal<Load>({ state: 'loading' });
  /** One review dialog at a time, from the press to its answer on screen. */
  private readonly reviewAskLock = new ActionLock();
  /** "Revisar" while the page waits (the limit's read, the reload): released before the dialog opens. */
  protected readonly reviewLock = new ActionLock();
  /** The advice of the last refused void (a closed period), said once under the header. */
  protected readonly advice = signal<{ key: string; params: Record<string, unknown> } | null>(null);

  protected readonly session = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.session : null;
  });
  private readonly me = computed(() => this.store.me()?.user.id ?? null);
  /** BR-POS-001: only the session's cashier deposits from it and closes it, while it is open. */
  protected readonly mine = computed(() => {
    const s = this.session();
    return !!s && s.cashier.id === this.me();
  });
  protected readonly canOperate = computed(() => this.mine() && this.session()?.status === 'ABIERTA' && this.store.can('cash.operate'));
  /** UC-POS-004 A3: a closed session's cash still in the safe ("Por depositar"), deposited by its cashier or a supervisor. */
  protected readonly canDepositClosed = computed(() => {
    const s = this.session();
    return !!s && depositsAfterClose(s, this.me(), this.canSupervise, this.store.can('cash.operate'));
  });
  /**
   * UC-POS-005 A5 (BR-POS-008): a supervisor closes another person's open session whose cashier can no longer close it (the API says
   * so in `cashierOrphaned`, for `cash.read`).
   */
  protected readonly supervisorClose = computed(() => {
    const s = this.session();
    return !!s && !this.mine() && this.canSupervise && s.status === 'ABIERTA' && s.cashierOrphaned === true;
  });
  /** UC-POS-007: a close in review, reviewed by who reads every session and operates cash, never its cashier nor who counted. */
  protected readonly inReview = computed(() => this.session()?.status === 'EN_REVISION');
  protected readonly reviewBarred = computed(() => {
    const s = this.session();
    return s ? reviewBar(s, this.me()) : null;
  });
  /** Shown to who may review, and disabled with the reason to its cashier and to who counted it (BR-POS-007), as a deposit's void. */
  protected readonly reviewOffered = computed(() => this.inReview() && (this.canSupervise || this.reviewBarred() !== null));
  protected readonly voided = computed(() => {
    const s = this.session();
    return s ? voidedDocuments(s) : { whileOpen: 0, afterClose: 0 };
  });
  protected readonly difference = computed(() => {
    const s = this.session();
    if (!s || s.difference === null || s.difference === undefined) return null;
    const kind = differenceKind(s.difference);
    return { tone: DIFFERENCE_TONE[kind], label: this.differenceText(s.difference) };
  });

  /** The cost centre, business line and project the close's entry named, as "code name". */
  protected readonly closeDimensions = computed(() => {
    const s = this.session();
    return [s?.closeCostCenter, s?.closeBusinessLine, s?.closeProject]
      .filter((value) => !!value)
      .map((value) => `${value!.code} ${value!.name}`)
      .join(' · ');
  });

  constructor() {
    effect(() => {
      this.sessionId();
      untracked(() => void this.reload());
    });
  }

  protected async reload(): Promise<void> {
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      this.show(await firstValueFrom(this.api.getCashSession({ path: { id: this.sessionId() } })));
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  private show(session: CashSessionResponse): void {
    this.load.set({ state: 'ready', session });
    this.changed.emit(session);
  }

  protected sessionTone(status: CashSessionResponse['status']) {
    return CASH_SESSION_TONE[status] ?? 'neutral';
  }

  /**
   * A deposit's state (UC-POS-002, 10a): "Anulado", else "Conciliado en {mes}" once its bank line is matched (success when that
   * month's reconciliation is closed, info while it is open), else "Pendiente de conciliación".
   */
  protected depositTone(deposit: CashSessionDeposit) {
    if (deposit.status === 'PENDIENTE_CONCILIACION' && deposit.reconciliation) {
      return deposit.reconciliation.statementStatus === 'CERRADO' ? 'success' : 'info';
    }
    return CASH_DEPOSIT_TONE[deposit.status] ?? 'neutral';
  }

  protected depositLabel(deposit: CashSessionDeposit): string {
    const reconciliation = deposit.reconciliation;
    if (deposit.status === 'PENDIENTE_CONCILIACION' && reconciliation) {
      const period = this.translate.instant('sales.cash.reconciledPeriod', {
        month: this.translate.instant(`ui.monthsShort.${reconciliation.month}`),
        year: reconciliation.year
      }) as string;
      return this.translate.instant(`sales.cash.reconciled.${reconciliation.statementStatus}`, { period }) as string;
    }
    return this.label('cash.depositStatus.' + deposit.status, deposit.status);
  }

  protected felTone(status: keyof typeof FEL_TONE) {
    return FEL_TONE[status] ?? 'neutral';
  }

  protected money(cents: number | null | undefined): string {
    return cents === null || cents === undefined ? '—' : formatMoney(cents);
  }

  protected date(iso: string | null | undefined): string {
    return iso ? formatDate(iso) : '—';
  }

  protected instant(iso: string | null | undefined): string {
    return iso ? formatInstant(iso) : '—';
  }

  /** "Hora" of a document: the time of its instant in Guatemala. */
  protected time(iso: string): string {
    return formatInstant(iso).split(' ')[1] ?? '';
  }

  protected differenceText(difference: number): string {
    return this.translate.instant(`sales.cash.differenceKind.${differenceKind(difference)}`, {
      amount: formatMoney(Math.abs(difference))
    }) as string;
  }

  /** A label of the area, or the raw code when it has none. */
  protected label(key: string, raw: string): string {
    const full = `sales.${key}`;
    const text = this.translate.instant(full) as string;
    return text === full ? raw : text;
  }

  /** BR-APR-007: the author of a deposit sees "Anular depósito" disabled with the reason; a supervisor may void another's. */
  protected depositAuthor(deposit: CashSessionDeposit): boolean {
    return deposit.createdBy === this.me();
  }

  protected voidOffered(session: CashSessionResponse, deposit: CashSessionDeposit): boolean {
    return (
      (session.status === 'ABIERTA' || (session.status === 'CERRADA' && deposit.afterClose)) &&
      (deposit.status === 'PENDIENTE_CONCILIACION' || deposit.status === 'EN_TRANSITO') &&
      (this.canSupervise || this.depositAuthor(deposit))
    );
  }

  /** "Volver a <origin>" (UX-2): Depósitos en tránsito, Caja, the counter, a sale; read once, when the page is built. */
  protected readonly backTarget = this.origin.back(
    this.store.can('cash.read') || !this.store.can('cash.operate')
      ? { url: '/ventas/caja/sesiones', label: this.translate.instant('sales.cash.sessions.title') as string }
      : { url: '/ventas/caja', label: this.translate.instant('sales.cash.desk.title') as string }
  );

  /** "En tránsito desde hoy" / "desde hace 1 día" / "desde hace N días" (GAP-SALES-01). */
  protected transitAgeKey(days: number): string {
    return days <= 0 ? 'sales.cash.inTransitToday' : days === 1 ? 'sales.cash.inTransitOne' : 'sales.cash.inTransitAge';
  }

  protected async deposit(session: CashSessionResponse): Promise<void> {
    const result = await firstValueFrom(
      this.dialog
        .open<DepositDialog, DepositDialogData, DepositDialogResult>(DepositDialog, { ...dialogSize('md'), data: { session } })
        .afterClosed()
    );
    if (!result) return;
    if ('saved' in result) {
      const saved = result.saved;
      const recorded = saved.cashDeposits?.[saved.cashDeposits.length - 1];
      this.toast.success('sales.cash.deposit.done', {
        amount: formatMoney(recorded?.amount ?? 0),
        entry: recorded?.entry.number ?? '—'
      });
      this.show(saved);
      return;
    }
    await this.reload();
  }

  protected async close(session: CashSessionResponse): Promise<void> {
    const result = await firstValueFrom(
      this.dialog
        .open<CloseSessionDialog, CloseDialogData, CloseDialogResult>(CloseSessionDialog, {
          ...dialogSize('md'),
          data: { session, supervisor: !this.mine() }
        })
        .afterClosed()
    );
    if (!result) return;
    if ('saved' in result) {
      const saved = result.saved;
      const difference = saved.difference ?? 0;
      if (saved.status === 'EN_REVISION') {
        // A6: above the company's limit nothing posted; a second person reviews it (UC-POS-007).
        this.toast.success('sales.cash.close.doneReview', {
          number: saved.number,
          amount: formatMoney(Math.abs(difference)),
          limit: formatMoney(result.limit)
        });
      } else if (difference === 0) {
        this.toast.success('sales.cash.close.doneBalanced', { number: saved.number });
      } else {
        this.toast.success(difference < 0 ? 'sales.cash.close.doneShortage' : 'sales.cash.close.doneOverage', {
          number: saved.number,
          amount: formatMoney(Math.abs(difference)),
          entry: saved.closeEntry?.number ?? '—'
        });
      }
      this.show(saved);
      return;
    }
    await this.reload();
  }

  /** UC-POS-007: confirm (the difference posts on the count's date) or reject (the session opens again to be counted anew). */
  protected async review(session: CashSessionResponse): Promise<void> {
    await this.reviewAskLock.run(() => this.openReview(session));
  }

  private async openReview(session: CashSessionResponse): Promise<void> {
    // Kept now: a button that locks loses the focus, and "Cancelar" gives it back.
    const trigger = this.document.activeElement as HTMLElement | null;
    const limit = (await this.reviewLock.run(() => this.differenceLimit())) ?? 0;
    const result = await firstValueFrom(
      this.dialog
        .open<ReviewCloseDialog, ReviewDialogData, ReviewDialogResult>(ReviewCloseDialog, {
          ...dialogSize('md'),
          data: { session, limit },
          restoreFocus: trigger ?? true
        })
        .afterClosed()
    );
    if (!result) return;
    if ('saved' in result) {
      const saved = result.saved;
      if (saved.status === 'CERRADA') {
        this.toast.success('sales.cash.review.doneConfirmed', { number: saved.number, entry: saved.closeEntry?.number ?? '—' });
      } else {
        this.toast.success('sales.cash.review.doneRejected', { number: saved.number });
      }
      this.show(saved);
      return;
    }
    await this.reviewLock.run(() => this.reload());
  }

  private async differenceLimit(): Promise<number> {
    try {
      return (await firstValueFrom(this.api.getCashSettings())).differenceLimit;
    } catch {
      // The dialog shows the count; the limit it was above is only for reference.
      return 0;
    }
  }

  /**
   * UC-POS-010: "Corregir depósito" on a closed session's live deposit; shown disabled to the session's cashier and to whoever
   * recorded the deposit (E5).
   */
  protected correctionOffered(session: CashSessionResponse, deposit: CashSessionDeposit): boolean {
    return correctionOffered(session, deposit, this.me(), this.canSupervise);
  }

  /** UC-POS-010 E5: why the caller may not correct [deposit], or null. */
  protected correctionBar(session: CashSessionResponse, deposit: CashSessionDeposit): 'CASHIER' | 'DEPOSIT_AUTHOR' | null {
    return correctionBar(session, deposit, this.me());
  }

  /** UC-POS-011 E4, E5: the author of a correction and the session's cashier see "Anular corrección" disabled with the reason. */
  protected correctionVoidBar(session: CashSessionResponse, correction: CashDepositCorrectionResponse): 'AUTHOR' | 'CASHIER' | null {
    return correctionVoidBar(session, correction, this.me());
  }

  protected correctionTone(correction: CashDepositCorrectionResponse) {
    return CORRECTION_TONE[correction.status] ?? 'neutral';
  }

  /** A correction's reconciliation month ("Conciliada en nov. 2026"), or "Pendiente de conciliación" while its line is unmatched. */
  protected correctionReconciliation(correction: CashDepositCorrectionResponse): string {
    const reconciliation = correction.reconciliation;
    if (!reconciliation) return this.translate.instant('sales.cash.correction.unreconciled') as string;
    const period = this.translate.instant('sales.cash.reconciledPeriod', {
      month: this.translate.instant(`ui.monthsShort.${reconciliation.month}`),
      year: reconciliation.year
    }) as string;
    return this.translate.instant(`sales.cash.correction.reconciled.${reconciliation.statementStatus}`, { period }) as string;
  }

  protected async correct(session: CashSessionResponse, deposit: CashSessionDeposit): Promise<void> {
    this.advice.set(null);
    const result = await firstValueFrom(
      this.dialog
        .open<CorrectionDialog, CorrectionDialogData, CorrectionDialogResult>(CorrectionDialog, {
          ...dialogSize('md'),
          data: { session, deposit },
          autoFocus: 'first-tabbable'
        })
        .afterClosed()
    );
    if (!result) return;
    if ('saved' in result) {
      const saved = result.saved;
      const after = saved.cashDeposits?.find((item) => item.id === deposit.id);
      const created = after?.corrections?.[0];
      this.toast.success('sales.cash.correct.done', {
        entry: created?.entry.number ?? '—',
        credited: formatMoney(after?.credited ?? deposit.credited)
      });
      this.show(saved);
      return;
    }
    // E6, E7: the session or the deposit changed elsewhere; the page shows what is stored now and says so.
    this.advice.set({ key: 'sales.cash.correct.changed', params: {} });
    await this.reload();
  }

  /**
   * UC-POS-011: the correction's entry is reversed and the deposit credits its account again by it; the correction stays listed as
   * voided with its reversal. The correction's own version is sent (the generated client tags the session's id).
   */
  protected async voidCorrection(
    session: CashSessionResponse,
    deposit: CashSessionDeposit,
    correction: CashDepositCorrectionResponse
  ): Promise<void> {
    const answer: { saved: CashSessionResponse | null; refused: ApiError | null } = { saved: null, refused: null };
    this.advice.set(null);
    // write-lock-ignore: the request answers the saved session, shown as the dialog closes; there is no read to wait for
    const done = await firstValueFrom(
      this.confirm.confirm({
        title: 'sales.cash.voidCorrection.title',
        message: 'sales.cash.voidCorrection.message',
        warning: 'sales.cash.voidCorrection.warning',
        params: {
          kind: this.label('cash.correctionKind.' + correction.kind, correction.kind),
          amount: formatMoney(correction.amount),
          entry: correction.entry.number,
          slip: deposit.slipReference
        },
        tone: 'warn',
        confirmLabel: 'sales.cash.voidCorrection.confirm',
        icon: 'block',
        reason: { label: 'sales.cash.voidCorrection.reason', maxLength: CORRECTION_REASON_LENGTH, singleLine: true },
        errorParams: (error) => {
          const params = { ...error.params } as Record<string, unknown>;
          if (typeof params['month'] === 'number') params['period'] = period(params);
          if (typeof params['available'] === 'number') params['available'] = formatMoney(params['available']);
          if (typeof params['amount'] === 'number') params['amount'] = formatMoney(params['amount']);
          return error.code === 'TRE_ENTRY_RECONCILED' ? reconciledVoidParams(error) : params;
        },
        // E8: a correction matched in a closed bank reconciliation links to that month for who reads it.
        errorLink: reconciledVoidLink(this.canBank),
        action: async (reason) => {
          try {
            answer.saved = await firstValueFrom(
              this.api.voidCashDepositCorrection(
                {
                  path: { id: session.id, depositId: deposit.id, correctionId: correction.id },
                  header: { 'If-Match': `"${correction.version}"` }
                },
                { reason: oneLine(reason) }
              )
            );
            answer.refused = null;
          } catch (error) {
            answer.refused = toApiError(error);
            throw error;
          }
        }
      })
    );
    if (done && answer.saved) {
      const after = answer.saved.cashDeposits?.find((item) => item.id === deposit.id);
      this.toast.success('sales.cash.voidCorrection.done', { credited: formatMoney(after?.credited ?? deposit.credited) });
      this.show(answer.saved);
      return;
    }
    if (answer.refused?.code === 'JRN_PERIOD_CLOSED') {
      this.advice.set({ key: 'sales.cash.voidCorrection.periodClosed', params: { period: period(answer.refused.params) } });
    }
    // After a 412 or a 409 the correction changed elsewhere: the page shows what is stored now.
    if (answer.refused) await this.reload();
  }

  /** UC-POS-006: the deposit's entry is reversed and its amount returns to the expected cash; the deposit stays listed as voided. */
  protected async voidDeposit(session: CashSessionResponse, deposit: CashSessionDeposit): Promise<void> {
    const answer: { saved: CashSessionResponse | null; refused: ApiError | null } = { saved: null, refused: null };
    this.advice.set(null);
    // write-lock-ignore: the request answers the saved session, shown as the dialog closes; there is no read to wait for
    const done = await firstValueFrom(
      this.confirm.confirm({
        title: 'sales.cash.voidDeposit.title',
        message: 'sales.cash.voidDeposit.message',
        warning: 'sales.cash.voidDeposit.warning',
        params: {
          amount: formatMoney(deposit.amount),
          slip: deposit.slipReference,
          account: deposit.bankAccount
            ? `${deposit.bankAccount.name} · ${deposit.bankAccount.bankName}`
            : (this.translate.instant('sales.cash.voidDeposit.accountFallback') as string),
          entry: deposit.entry.number,
          number: session.number
        },
        tone: 'warn',
        confirmLabel: 'sales.cash.voidDeposit.confirm',
        icon: 'block',
        reason: { label: 'sales.cash.voidDeposit.reason', maxLength: DEPOSIT_VOID_REASON_LENGTH },
        errorParams: (error) => {
          const params = { ...error.params } as Record<string, unknown>;
          if (typeof params['month'] === 'number') params['period'] = period(params);
          return error.code === 'TRE_ENTRY_RECONCILED' ? reconciledVoidParams(error) : params;
        },
        // 10a (UC-POS-006 E10): a deposit matched in a closed bank reconciliation links to that month for who reads it.
        errorLink: reconciledVoidLink(this.store.can('bank.read')),
        action: async (reason) => {
          try {
            // The deposit's own version (UC-POS-006 E7): the generated client names the session's id, so it is sent here.
            answer.saved = await firstValueFrom(
              this.api.voidCashDeposit(
                { path: { id: session.id, depositId: deposit.id }, header: { 'If-Match': `"${deposit.version}"` } },
                { reason: reason.trim() }
              )
            );
            answer.refused = null;
          } catch (error) {
            answer.refused = toApiError(error);
            throw error;
          }
        }
      })
    );
    if (done && answer.saved) {
      this.toast.success('sales.cash.voidDeposit.done', {
        amount: formatMoney(deposit.amount),
        expected: formatMoney(answer.saved.expectedCash)
      });
      this.show(answer.saved);
      return;
    }
    if (answer.refused?.code === 'JRN_PERIOD_CLOSED') {
      this.advice.set({ key: 'sales.cash.voidDeposit.periodClosed', params: { period: period(answer.refused.params) } });
    }
    // After a 412 or a 409 the session changed elsewhere: the page shows what is stored now.
    if (answer.refused) await this.reload();
  }
}
