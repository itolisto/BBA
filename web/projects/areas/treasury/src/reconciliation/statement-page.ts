import { ChangeDetectionStrategy, Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { MatDialog } from '@angular/material/dialog';
import { Router, RouterLink } from '@angular/router';
import type {
  BankMatchResponse,
  BankMovementResponse,
  BankStatementResponse,
  BookItemResponse,
  CardSettlementResponse,
  StatementLineResponse,
  SuggestionResponse
} from '@bba/api';
import { TreApi } from '@bba/api/tre';
import { ActionLock, type ApiError, OriginNav, type PageOrigin, SessionStore, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  CardComponent,
  CheckboxComponent,
  ConfirmDialogService,
  EmptyStateComponent,
  ErrorStateComponent,
  InfoTipComponent,
  KpiTileComponent,
  PageHeaderComponent,
  ReasonComponent,
  SearchComponent,
  SpinnerComponent,
  StatusTagComponent,
  type TabLink,
  TableComponent,
  TabsComponent,
  ToastService,
  dialogSize,
  formatCount,
  formatDate,
  formatInstant,
  formatMoney,
  todayInGuatemala
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import {
  LINE_TONE,
  LIVE_MATCH_VERSION,
  type MatchGroup,
  REASON_LENGTH,
  STATEMENT_TONE,
  closeFigures,
  type StatementView,
  isCarried,
  itemKey,
  lineDateWindow,
  suggestionReason,
  matchGroups,
  matchPairing,
  reconciliationError,
  reconciliationParams,
  oneChain,
  selectionOf,
  viewOf
} from '../reconciliation-rules';
import { MovementDialog, type MovementDialogData } from '../movements/movement-dialog';
import { SettlementDialog, type SettlementDialogData } from '../settlements/settlement-dialog';
import { ConfirmDepositDialog, type ConfirmDepositDialogData, type ConfirmDepositResult } from '../deposits/confirm-deposit-dialog';
import { CloseDialog, type CloseDialogData } from './close-dialog';
import { LineCorrectionDialog, type LineCorrectionDialogData, type LineCorrectionResult } from './line-correction-dialog';
import { LineRefundDialog, type LineRefundDialogData, type LineRefundResult } from './line-refund-dialog';
import { LineReturnDialog, type LineReturnDialogData, type LineReturnResult } from './line-return-dialog';
import { areaLabel, periodShort, periodText } from './shared';
import { RecordKeys } from '../record-keys';
import { runFromTrigger } from '../run-from-trigger';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; statement: BankStatementResponse };
type Page<T> =
  | { state: 'loading' }
  | { state: 'error'; error: ApiError }
  | { state: 'ready'; items: T[]; page: number; hasNext: boolean; total: number | null };
type Suggestions =
  { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; items: SuggestionResponse[]; truncated: boolean };

/** The largest page the lists answer; a statement's pending lines and items are listed 200 at a time. */
const SIZE = 200;

/**
 * A month's statement and its reconciliation, "Conciliación {cuenta} · {mes}" (UC-TRE-019): the header's figures (opening balance,
 * the month's lines, the final balance they give, the bank's last running balance and its difference, the book balance and what is
 * outstanding on each side), then three views in the query string (`?vista=`):
 *
 * - "Pendientes": the bank's pending lines, the carried ones of earlier months first (UC-TRE-020), beside the unmatched book items
 *   (UC-TRE-021); lines and items picked with a checkbox, the bar under them showing both totals and their difference, and
 *   "Conciliar" (UC-TRE-011) only when one side has one and the totals agree to the cent; "Sugerencias" (UC-TRE-022) proposes pairs
 *   to confirm; on a line, "Registrar movimiento" (UC-TRE-012) and, above zero, "Registrar liquidación de tarjetas" (UC-TRE-015);
 *   since 10a-2, above zero "Corregir depósito de caja" (UC-POS-010 A1, for `cash.read` and `cash.operate` too) and below zero
 *   "Registrar cheque devuelto" (UC-SAL-011 A1, for `receipt.read` and `receipt.return` too), each matched with its line at once;
 *   and two or more book items with no line, adding up to zero, "Conciliar sin línea del banco" (UC-TRE-011 A5);
 *   "Descartar líneas" for the lines picked (UC-TRE-025). A search filters both lists (`?q=`).
 * - "Conciliadas": the live matches, each line beside its items, "Desconciliar" (UC-TRE-023) while the month is open.
 * - "Descartadas": the discarded lines with their reason.
 *
 * And the month's actions: "Importar más líneas" (UC-TRE-009), "Cerrar conciliación" (UC-TRE-013), "Reabrir conciliación" for who
 * holds `bank.approve` (UC-TRE-024, disabled for its closer), "Descartar estado de cuenta" (UC-TRE-025 A1), "Estado de
 * conciliación" (UC-TRE-014). Every write sends the statement's version on screen as `If-Match` itself (a match, a movement or a
 * settlement raise it but answer another resource, so the interceptor's version would be stale), the removal of a match sends the
 * match's (1 while live); after each one the page reads the statement again.
 */
@Component({
  selector: 'bba-statement-page',
  imports: [
    RouterLink,
    PageHeaderComponent,
    ButtonComponent,
    CardComponent,
    CheckboxComponent,
    BannerComponent,
    InfoTipComponent,
    KpiTileComponent,
    ReasonComponent,
    SearchComponent,
    TabsComponent,
    TableComponent,
    StatusTagComponent,
    SpinnerComponent,
    ErrorStateComponent,
    EmptyStateComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './statement-page.html',
  styleUrl: './statement-page.scss'
})
export class StatementPage {
  readonly id = input.required<string>();
  readonly vista = input<string | undefined>();
  readonly q = input<string | undefined>();

  private readonly api = inject(TreApi);
  private readonly dialog = inject(MatDialog);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  private readonly router = inject(Router);
  private readonly session = inject(SessionStore);
  protected readonly origin = inject(OriginNav);
  /** The page the person came from, read once when the page is built (UX-2). */
  private readonly cameFrom = this.origin.back({
    url: '/tesoreria/conciliacion',
    label: this.translate.instant('treasury.statements.title') as string
  });

  protected readonly canReconcile = this.session.can('bank.reconcile');
  protected readonly canRecord = this.session.can('bank_movement.create') && this.canReconcile;
  protected readonly canApprove = this.session.can('bank.approve');
  protected readonly canJournal = this.session.can('journal.read');
  /** UC-POS-010 A1 (10a-2): a closed session's deposit corrected from a line above zero. */
  protected readonly canCorrect = this.canReconcile && this.session.can('cash.read') && this.session.can('cash.operate');
  /** UC-SAL-011 A1 (10a-2): a cheque's return recorded from the bank's debit line. */
  protected readonly canReturn = this.canReconcile && this.session.can('receipt.read') && this.session.can('receipt.return');
  /** UC-PAY-033 A1 (slice 14c-1 stage d): an advance's refund recorded from a line above zero, through purchasing's endpoint. */
  protected readonly canRefund = this.canReconcile && this.session.can('advance.read') && this.session.can('advance_refund.create');
  /** Slice 14e (UC-POS-021 A2): a deposit in transit confirmed from a credit line; the list of deposits needs bank.reconcile too. */
  protected readonly canConfirmDeposit = this.canReconcile;

  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly lines = signal<Page<StatementLineResponse>>({ state: 'loading' });
  protected readonly items = signal<Page<BookItemResponse>>({ state: 'loading' });
  protected readonly suggestions = signal<Suggestions | null>(null);
  protected readonly reasonOf = suggestionReason;
  protected readonly selectedLines = signal<ReadonlyMap<string, StatementLineResponse>>(new Map());
  protected readonly selectedItems = signal<ReadonlyMap<string, BookItemResponse>>(new Map());
  protected readonly matching = signal(false);
  protected readonly confirming = signal<string | null>(null);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);
  protected readonly acting = new ActionLock();
  private generation = 0;
  private readonly matchKeys = new RecordKeys();

  protected readonly view = computed<StatementView>(() => viewOf(this.vista()));
  protected readonly query = computed(() => (this.q() ?? '').trim().slice(0, 50));
  protected readonly statement = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.statement : null;
  });
  protected readonly open = computed(() => this.statement()?.status === 'ABIERTO');
  /** "Volver a <where the person came from>"; on a direct link the month list, filtered by this statement's account. */
  protected readonly back = computed<PageOrigin>(() => {
    if (this.cameFrom.fromOrigin) return this.cameFrom;
    const account = this.statement()?.bankAccount.id;
    return { url: account ? `/tesoreria/conciliacion?cuenta=${account}` : '/tesoreria/conciliacion', label: this.cameFrom.label };
  });
  /** How the month's books and the bank's balance reconcile (the close dialog's bridge, on the page: TREASURY-08). */
  protected readonly bridge = computed(() => {
    const s = this.statement();
    return s ? closeFigures(s, this.bankBalance(s)) : null;
  });
  /** BR-TRE-011: a match, a movement or a settlement from a line only while the month is open and the one before is closed. */
  protected readonly matchable = computed(() => this.statement()?.status === 'ABIERTO' && !!this.statement()?.canMatch);
  /** E3 of UC-TRE-011: the month before is still open, so nothing is matched here until it closes. */
  protected readonly previousOpen = computed(() => {
    const s = this.statement();
    return s && s.status === 'ABIERTO' && !s.canMatch && s.previous?.status === 'ABIERTO' ? s.previous : null;
  });
  protected readonly closedByMe = computed(() => {
    const me = this.session.me()?.user.id ?? null;
    return me !== null && this.statement()?.closedBy === me;
  });
  /** UC-TRE-025 E4: the opening line is not discarded alone (it goes with the whole statement, or is replaced by a new opening). */
  protected readonly openingPicked = computed(() => [...this.selectedLines().values()].some((line) => line.kind === 'SALDO_INICIAL'));
  protected readonly selection = computed(() =>
    selectionOf(
      [...this.selectedLines().values()].map((line) => line.amount),
      [...this.selectedItems().values()].map((item) => item.amount),
      // A5: outside one document chain, only for bank.approve (the server decides again, 403).
      { oneChain: oneChain([...this.selectedItems().values()]), approver: this.session.can('bank.approve') }
    )
  );
  protected readonly groups = computed<MatchGroup[]>(() => {
    const lines = this.lines();
    const items = this.items();
    return matchGroups(lines.state === 'ready' ? lines.items : [], items.state === 'ready' ? items.items : []);
  });
  protected readonly tabs = computed<TabLink[]>(() => {
    const route = `/tesoreria/conciliacion/${this.id()}`;
    const view = this.view();
    return [
      { id: 'pendientes', label: this.t('statementPage.tabs.pending'), route, queryParams: { vista: null }, active: view === 'pendientes' },
      {
        id: 'conciliadas',
        label: this.t('statementPage.tabs.matched'),
        route,
        queryParams: { vista: 'conciliadas' },
        active: view === 'conciliadas'
      },
      {
        id: 'descartadas',
        label: this.t('statementPage.tabs.discarded'),
        route,
        queryParams: { vista: 'descartadas' },
        active: view === 'descartadas'
      }
    ];
  });

  constructor() {
    effect(() => {
      this.id();
      untracked(() => {
        this.clearSelection();
        this.suggestions.set(null);
        void this.reload();
      });
    });
    effect(() => {
      this.view();
      this.query();
      untracked(() => {
        if (!this.statement()) return;
        // Another view's rows never show under this one's heading while it loads.
        this.lines.set({ state: 'loading' });
        this.items.set({ state: 'loading' });
        void this.loadView();
      });
    });
  }

  /** The search of both lists, in the URL (`?q=`); `bba-search` waits 300 ms after the last key. */
  protected searchChanged(value: string): void {
    void this.router.navigate([], { queryParams: { q: value.trim() || null }, queryParamsHandling: 'merge' });
  }

  protected title(s: BankStatementResponse): string {
    return this.translate.instant('treasury.statementPage.title', {
      account: s.bankAccount.name,
      period: periodText(this.translate, s)
    }) as string;
  }

  protected period(p: { year: number; month: number }): string {
    return periodText(this.translate, p);
  }

  protected short(p: { year: number; month: number }): string {
    return periodShort(this.translate, p);
  }

  protected statusTone(s: BankStatementResponse) {
    return STATEMENT_TONE[s.status] ?? 'neutral';
  }

  protected lineTone(line: StatementLineResponse) {
    return LINE_TONE[line.status] ?? 'neutral';
  }

  protected label(key: string, raw: string): string {
    return areaLabel(this.translate, key, raw);
  }

  protected money(cents: number | null | undefined): string {
    return cents === null || cents === undefined ? '—' : formatMoney(cents);
  }

  protected count(value: number): string {
    return formatCount(value);
  }

  protected date(iso: string): string {
    return formatDate(iso);
  }

  protected instant(iso: string | null | undefined): string {
    return iso ? formatInstant(iso) : '—';
  }

  /** The final balance: the closing one once closed, else the opening plus the lines (unknown while the opening is). */
  protected finalBalance(s: BankStatementResponse): number | null {
    if (s.status === 'CERRADO') return s.closingBalance ?? null;
    return s.openingBalance === null || s.openingBalance === undefined ? null : s.openingBalance + s.linesTotal;
  }

  /** The bank's balance to reconcile with: the closing one once closed, else the last running balance of its lines. */
  protected bankBalance(s: BankStatementResponse): number | null {
    return (s.status === 'CERRADO' ? s.closingBalance : s.lastBalance) ?? null;
  }

  /** "1 línea, 0 pendientes": the plural by its count (the app has no ICU plurals). */
  protected linesCaption(s: BankStatementResponse): string {
    const lines = this.t(s.lineCount === 1 ? 'statement.linesOne' : 'statement.linesMany');
    const pending = this.t(s.unmatchedCount === 1 ? 'statement.pendingOne' : 'statement.pendingMany');
    return `${formatCount(s.lineCount)} ${lines}, ${formatCount(s.unmatchedCount)} ${pending}`;
  }

  protected carried(line: StatementLineResponse): boolean {
    return isCarried(line, this.id());
  }

  protected key(item: BookItemResponse): string {
    return itemKey(item);
  }

  /** A book item's document in words ("Pago a proveedor"), or "Partida manual" when it has none (UC-TRE-021). */
  protected documentLabel(item: BookItemResponse): string {
    return item.document ? this.label(`documentType.${item.document.type}`, item.document.type) : this.t('statementPage.manualEntry');
  }

  protected lineChecked(line: StatementLineResponse): boolean {
    return this.selectedLines().has(line.id);
  }

  protected itemChecked(item: BookItemResponse): boolean {
    return this.selectedItems().has(itemKey(item));
  }

  protected toggleLine(line: StatementLineResponse, on: boolean): void {
    const next = new Map(this.selectedLines());
    if (on) next.set(line.id, line);
    else next.delete(line.id);
    this.selectedLines.set(next);
    this.failure.set(null);
  }

  protected toggleItem(item: BookItemResponse, on: boolean): void {
    const next = new Map(this.selectedItems());
    if (on) next.set(itemKey(item), item);
    else next.delete(itemKey(item));
    this.selectedItems.set(next);
    this.failure.set(null);
  }

  protected clearSelection(): void {
    this.selectedLines.set(new Map());
    this.selectedItems.set(new Map());
    this.failure.set(null);
  }

  protected reportQuery(s: BankStatementResponse): Record<string, string> {
    return { cuenta: s.bankAccount.id, anio: String(s.year), mes: String(s.month) };
  }

  protected importMore(s: BankStatementResponse): void {
    void this.router.navigate(['/tesoreria/conciliacion/importar'], { queryParams: this.reportQuery(s) });
  }

  protected goToPage(kind: 'lines' | 'items', page: number): void {
    void (kind === 'lines' ? this.loadLines(page) : this.loadItems(page));
  }

  // --- reads ---------------------------------------------------------------------------------------------------------------

  protected async reload(): Promise<void> {
    const generation = ++this.generation;
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      const statement = await firstValueFrom(this.api.getBankStatement({ path: { id: this.id() } }));
      if (generation !== this.generation) return;
      this.load.set({ state: 'ready', statement });
      await this.loadView();
    } catch (error) {
      if (generation === this.generation) this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  /** The lists of the view on screen, from their first page. */
  private async loadView(): Promise<void> {
    await Promise.all([this.loadLines(1), this.view() === 'descartadas' ? Promise.resolve() : this.loadItems(1)]);
  }

  private async loadLines(page: number): Promise<void> {
    const view = this.view();
    const q = this.query();
    if (this.lines().state !== 'ready') this.lines.set({ state: 'loading' });
    try {
      const status = view === 'pendientes' ? 'PENDIENTE' : view === 'conciliadas' ? 'CONCILIADA' : 'DESCARTADA';
      const read = (number: number) =>
        firstValueFrom(
          this.api.listBankStatementLines({
            path: { id: this.id() },
            query: { status: [status], ...(view === 'pendientes' ? { carried: true } : {}), ...(q ? { q } : {}), page: number, size: SIZE }
          })
        );
      const answer = await read(page);
      // "Conciliadas" pairs each match's lines with its items: every page is read, so no match shows half of itself.
      const items = [...answer.items];
      for (let next = page + 1, more = answer.page.hasNext; view === 'conciliadas' && more; next++) {
        const further = await read(next);
        items.push(...further.items);
        more = further.page.hasNext;
      }
      if (view !== this.view() || q !== this.query()) return;
      const whole = view === 'conciliadas';
      this.lines.set({ state: 'ready', items, page, hasNext: whole ? false : answer.page.hasNext, total: answer.page.total ?? null });
    } catch (error) {
      this.lines.set({ state: 'error', error: toApiError(error) });
    }
  }

  private async loadItems(page: number): Promise<void> {
    const view = this.view();
    const q = this.query();
    if (this.items().state !== 'ready') this.items.set({ state: 'loading' });
    try {
      const read = (number: number) =>
        firstValueFrom(
          this.api.listBankStatementBookItems({
            path: { id: this.id() },
            query: { ...(view === 'conciliadas' ? { matched: true } : {}), ...(q ? { q } : {}), page: number, size: SIZE }
          })
        );
      const answer = await read(page);
      const items = [...answer.items];
      for (let next = page + 1, more = answer.page.hasNext; view === 'conciliadas' && more; next++) {
        const further = await read(next);
        items.push(...further.items);
        more = further.page.hasNext;
      }
      if (view !== this.view() || q !== this.query()) return;
      this.items.set({ state: 'ready', items, page, hasNext: view === 'conciliadas' ? false : answer.page.hasNext, total: null });
    } catch (error) {
      this.items.set({ state: 'error', error: toApiError(error) });
    }
  }

  protected retryLists(): void {
    void this.loadView();
  }

  /** UC-TRE-022: the pairs to confirm; nothing is written until one is. */
  protected async suggest(): Promise<void> {
    this.suggestions.set({ state: 'loading' });
    try {
      const answer = await firstValueFrom(this.api.suggestBankMatches({ path: { id: this.id() } }));
      this.suggestions.set({ state: 'ready', items: answer.items, truncated: answer.truncated });
    } catch (error) {
      this.suggestions.set({ state: 'error', error: toApiError(error) });
    }
  }

  protected closeSuggestions(): void {
    this.suggestions.set(null);
  }

  // --- writes ----------------------------------------------------------------------------------------------------------------

  /** UC-TRE-011: the lines and items picked. */
  protected async match(): Promise<void> {
    if (this.matching() || this.selection().problem !== null) return;
    this.matching.set(true);
    this.failure.set(null);
    try {
      await this.createMatch(
        [...this.selectedLines().keys()],
        [...this.selectedItems().values()].map((item) => ({ entryId: item.entryId, lineNo: item.lineNo }))
      );
      this.toast.success(this.selection().itemsAlone ? 'treasury.statementPage.matchedItemsAlone' : 'treasury.statementPage.matched', {
        count: this.selection().lineCount + this.selection().itemCount
      });
      this.clearSelection();
      this.suggestions.set(null);
    } catch (error) {
      this.failure.set(reconciliationError(toApiError(error)));
    } finally {
      await this.reload();
      this.matching.set(false);
    }
  }

  /** One key per pairing of lines and items: a retry of the same pairing sends it again, whatever failed (GEN-10). */
  private async createMatch(lineIds: string[], items: { entryId: string; lineNo: number }[]): Promise<BankMatchResponse> {
    const pairing = matchPairing(lineIds, items);
    const match = await firstValueFrom(
      // write-lock-ignore: called only by match, confirmSuggestion and confirmAll, each locked until the page has read again
      this.api.createBankMatch({ path: { id: this.id() }, header: { 'Idempotency-Key': this.matchKeys.of(pairing) } }, { lineIds, items })
    );
    this.matchKeys.forget(pairing);
    return match;
  }

  /** UC-TRE-022 step 5: one pair confirmed through UC-TRE-011. */
  protected async confirmSuggestion(suggestion: SuggestionResponse): Promise<void> {
    if (this.confirming()) return;
    this.confirming.set(suggestion.line.id);
    this.failure.set(null);
    try {
      await this.createMatch([suggestion.line.id], [{ entryId: suggestion.item.entryId, lineNo: suggestion.item.lineNo }]);
      this.toast.success('treasury.statementPage.suggestionConfirmed');
      this.removeSuggestion(suggestion);
    } catch (error) {
      this.failure.set(reconciliationError(toApiError(error)));
    } finally {
      await this.reload();
      this.confirming.set(null);
    }
  }

  /** "Confirmar todas": one request per pair, in order; a refused pair stays listed with the refusal said. */
  protected async confirmAll(): Promise<void> {
    const current = this.suggestions();
    if (this.confirming() || current?.state !== 'ready') return;
    this.confirming.set('all');
    this.failure.set(null);
    let done = 0;
    for (const suggestion of current.items) {
      try {
        await this.createMatch([suggestion.line.id], [{ entryId: suggestion.item.entryId, lineNo: suggestion.item.lineNo }]);
        this.removeSuggestion(suggestion);
        done++;
      } catch (error) {
        this.failure.set(reconciliationError(toApiError(error)));
      }
    }
    if (done > 0) this.toast.success('treasury.statementPage.suggestionsConfirmed', { count: done });
    await this.reload();
    this.confirming.set(null);
  }

  private removeSuggestion(suggestion: SuggestionResponse): void {
    const current = this.suggestions();
    if (current?.state === 'ready') {
      this.suggestions.set({ ...current, items: current.items.filter((item) => item.line.id !== suggestion.line.id) });
    }
  }

  /** UC-TRE-012: the movement dialog with the line's account, amount and reference fixed; matched in the same request. */
  protected recordMovement(s: BankStatementResponse, line: StatementLineResponse): Promise<void> {
    return runFromTrigger(this.acting, async () => {
      const saved = await firstValueFrom(
        this.dialog
          .open<MovementDialog, MovementDialogData, BankMovementResponse>(MovementDialog, {
            ...dialogSize('md'),
            data: {
              bankAccountId: s.bankAccount.id,
              line: {
                statementId: s.id,
                lineId: line.id,
                amount: line.amount,
                lineDate: line.date,
                reference: line.reference ?? '',
                description: line.description ?? '',
                bankAccountName: `${s.bankAccount.name} · ${s.bankAccount.bankName}`,
                ...lineDateWindow(line, s, todayInGuatemala())
              }
            },
            autoFocus: 'first-tabbable'
          })
          .afterClosed()
      );
      if (saved) {
        this.toast.success('treasury.statementPage.movementRecorded', { number: saved.entry.number });
        this.toggleLine(line, false);
      }
      await this.reload();
    });
  }

  /** UC-TRE-015: a card processor's payout from its pending line above zero; its page opens once recorded. */
  protected recordSettlement(s: BankStatementResponse, line: StatementLineResponse): Promise<void> {
    return runFromTrigger(this.acting, async () => {
      const saved = await firstValueFrom(
        this.dialog
          .open<SettlementDialog, SettlementDialogData, CardSettlementResponse>(SettlementDialog, {
            ...dialogSize('md'),
            data: {
              bankAccountId: s.bankAccount.id,
              bankAccountName: `${s.bankAccount.name} · ${s.bankAccount.bankName}`,
              lineId: line.id,
              lineDate: line.date,
              net: line.amount,
              reference: line.reference ?? '',
              description: line.description ?? '',
              ...lineDateWindow(line, s, todayInGuatemala())
            },
            autoFocus: 'first-tabbable'
          })
          .afterClosed()
      );
      if (saved) {
        this.toast.success('treasury.settlementDialog.recorded', { number: saved.entry.number });
        await this.router.navigate(['/tesoreria/liquidaciones', saved.id]);
        return;
      }
      await this.reload();
    });
  }

  /** The data a dialog recording a document from [line] needs: the line, its account and its window (BR-TRE-015). */
  private lineData(s: BankStatementResponse, line: StatementLineResponse) {
    return {
      bankAccountName: `${s.bankAccount.name} · ${s.bankAccount.bankName}`,
      lineId: line.id,
      lineDate: line.date,
      lineAmount: line.amount,
      reference: line.reference ?? '',
      description: line.description ?? '',
      ...lineDateWindow(line, s, todayInGuatemala())
    };
  }

  /** UC-POS-010 A1: a closed session's deposit corrected from a line above zero, matched with it at once. */
  protected correctDeposit(s: BankStatementResponse, line: StatementLineResponse): Promise<void> {
    return runFromTrigger(this.acting, async () => {
      const saved = await firstValueFrom(
        this.dialog
          .open<LineCorrectionDialog, LineCorrectionDialogData, LineCorrectionResult>(LineCorrectionDialog, {
            ...dialogSize('md'),
            data: { statementBankAccountId: s.bankAccount.id, ...this.lineData(s, line) },
            autoFocus: 'first-tabbable'
          })
          .afterClosed()
      );
      if (saved) {
        this.toast.success('treasury.statementPage.correctionRecorded', { slip: saved.slip, entry: saved.entry });
        this.toggleLine(line, false);
      }
      await this.reload();
    });
  }

  /** UC-PAY-033 A1: a supplier's refund of an advance recorded from the bank's credit line, matched with it at once. */
  protected recordRefund(s: BankStatementResponse, line: StatementLineResponse): Promise<void> {
    return runFromTrigger(this.acting, async () => {
      const saved = await firstValueFrom(
        this.dialog
          .open<LineRefundDialog, LineRefundDialogData, LineRefundResult>(LineRefundDialog, {
            ...dialogSize('md'),
            data: { bankAccountId: s.bankAccount.id, ...this.lineData(s, line) },
            autoFocus: 'first-tabbable'
          })
          .afterClosed()
      );
      if (saved) {
        this.toast.success('treasury.statementPage.refundRecorded', { number: saved.number, entry: saved.entry });
        this.toggleLine(line, false);
      }
      await this.reload();
    });
  }

  /** UC-POS-021 A2: a deposit in transit confirmed from a credit line, matched with it at once. */
  protected confirmDeposit(s: BankStatementResponse, line: StatementLineResponse): Promise<void> {
    return runFromTrigger(this.acting, async () => {
      const saved = await firstValueFrom(
        this.dialog
          .open<ConfirmDepositDialog, ConfirmDepositDialogData, ConfirmDepositResult>(ConfirmDepositDialog, {
            ...dialogSize('md'),
            data: { mode: 'fromLine', line: { bankAccountId: s.bankAccount.id, ...this.lineData(s, line) } },
            autoFocus: 'first-tabbable'
          })
          .afterClosed()
      );
      if (saved) {
        this.toast.success('treasury.deposits.confirmed', { slip: saved.slip, entry: saved.entry });
        this.toggleLine(line, false);
      }
      await this.reload();
    });
  }

  /** UC-SAL-011 A1: a cheque's return recorded from the bank's debit line, matched with it at once. */
  protected returnCheque(s: BankStatementResponse, line: StatementLineResponse): Promise<void> {
    return runFromTrigger(this.acting, async () => {
      const saved = await firstValueFrom(
        this.dialog
          .open<LineReturnDialog, LineReturnDialogData, LineReturnResult>(LineReturnDialog, {
            ...dialogSize('md'),
            data: { bankAccountId: s.bankAccount.id, ...this.lineData(s, line) },
            autoFocus: 'first-tabbable'
          })
          .afterClosed()
      );
      if (saved) {
        this.toast.success('treasury.statementPage.returnRecorded', { number: saved.number, entry: saved.entry });
        this.toggleLine(line, false);
      }
      await this.reload();
    });
  }

  /** UC-TRE-025: the pending lines picked, with a reason; the opening line is never offered (E4). */
  protected async discardSelected(s: BankStatementResponse): Promise<void> {
    const lines = [...this.selectedLines().values()];
    if (lines.length === 0) return;
    const total = lines.reduce((sum, line) => sum + line.amount, 0);
    const done = await firstValueFrom(
      this.confirm.confirm({
        title: 'treasury.statementPage.discard.title',
        message: 'treasury.statementPage.discard.message',
        warning: 'treasury.statementPage.discard.warning',
        params: { count: lines.length, total: formatMoney(total) },
        tone: 'warn',
        confirmLabel: 'treasury.statementPage.discard.confirm',
        icon: 'playlist_remove',
        reason: { label: 'treasury.statementPage.reason', maxLength: REASON_LENGTH },
        errorParams: (error) => reconciliationParams(error),
        action: (reason) =>
          firstValueFrom(
            this.api.discardBankStatementLines(
              { path: { id: s.id }, header: { 'If-Match': `"${s.version}"` } },
              { lineIds: lines.map((line) => line.id), reason: reason.trim() }
            )
          ),
        refresh: () => {
          this.clearSelection();
          return this.reload();
        }
      })
    );
    if (done) this.toast.success('treasury.statementPage.discard.done', { count: lines.length });
    else await this.reload();
  }

  /** UC-TRE-025 A1: every pending line; the statement goes too when nothing is left and it is the account's latest. */
  protected async discardAll(s: BankStatementResponse): Promise<void> {
    const done = await firstValueFrom(
      this.confirm.confirm({
        title: 'treasury.statementPage.discardAll.title',
        message: 'treasury.statementPage.discardAll.message',
        warning: 'treasury.statementPage.discardAll.warning',
        params: { period: periodText(this.translate, s), account: s.bankAccount.name },
        tone: 'warn',
        confirmLabel: 'treasury.statementPage.discardAll.confirm',
        icon: 'playlist_remove',
        reason: { label: 'treasury.statementPage.reason', maxLength: REASON_LENGTH },
        errorParams: (error) => reconciliationParams(error),
        action: (reason) =>
          firstValueFrom(
            this.api.discardBankStatementLines(
              { path: { id: s.id }, header: { 'If-Match': `"${s.version}"` } },
              { all: true, reason: reason.trim() }
            )
          ),
        refresh: () => {
          this.clearSelection();
          return this.reload();
        }
      })
    );
    if (done) this.toast.success('treasury.statementPage.discardAll.done');
    else await this.reload();
  }

  /** UC-TRE-023: the match's version is its own (1 while live), not the statement's the generated client would tag. */
  protected async removeMatch(group: MatchGroup): Promise<void> {
    const done = await firstValueFrom(
      this.confirm.confirm({
        title: 'treasury.statementPage.unmatch.title',
        message: 'treasury.statementPage.unmatch.message',
        warning: 'treasury.statementPage.unmatch.warning',
        params: { lines: group.lines.length, items: group.items.length, total: formatMoney(group.total) },
        tone: 'warn',
        confirmLabel: 'treasury.statementPage.unmatch.confirm',
        icon: 'link_off',
        reason: { label: 'treasury.statementPage.reason', maxLength: REASON_LENGTH },
        errorParams: (error) => reconciliationParams(error),
        action: (reason) =>
          firstValueFrom(
            this.api.removeBankMatch(
              { path: { id: group.statementId, matchId: group.matchId }, header: { 'If-Match': `"${LIVE_MATCH_VERSION}"` } },
              { reason: reason.trim() }
            )
          ),
        refresh: () => this.reload()
      })
    );
    if (done) {
      this.toast.success('treasury.statementPage.unmatch.done');
      // The pairing may be matched again: that is a new request, never the replay of one whose answer was lost.
      this.matchKeys.clear();
    } else await this.reload();
  }

  /** UC-TRE-013: the dialog reads the figures again on a 412 and keeps the typed balance. */
  protected close(s: BankStatementResponse): Promise<void> {
    return runFromTrigger(this.acting, async () => {
      const closed = await firstValueFrom(
        this.dialog
          .open<CloseDialog, CloseDialogData, BankStatementResponse>(CloseDialog, {
            ...dialogSize('md'),
            data: { statement: s, periodLabel: periodText(this.translate, s) },
            autoFocus: 'first-tabbable'
          })
          .afterClosed()
      );
      if (closed) {
        this.toast.success('treasury.closeDialog.closed', { period: periodText(this.translate, s) });
        this.clearSelection();
      }
      await this.reload();
    });
  }

  /** UC-TRE-024: by a holder of `bank.approve` who did not close it; the figures of the close stay in the history. */
  protected async reopen(s: BankStatementResponse): Promise<void> {
    const done = await firstValueFrom(
      this.confirm.confirm({
        title: 'treasury.statementPage.reopen.title',
        message: 'treasury.statementPage.reopen.message',
        warning: 'treasury.statementPage.reopen.warning',
        params: { period: periodText(this.translate, s), account: s.bankAccount.name },
        tone: 'warn',
        confirmLabel: 'treasury.statementPage.reopen.confirm',
        icon: 'lock_open',
        reason: { label: 'treasury.statementPage.reason', maxLength: REASON_LENGTH },
        errorParams: (error) => reconciliationParams(error),
        action: (reason) =>
          firstValueFrom(
            this.api.reopenBankStatement({ path: { id: s.id }, header: { 'If-Match': `"${s.version}"` } }, { reason: reason.trim() })
          ),
        refresh: () => this.reload()
      })
    );
    if (done) this.toast.success('treasury.statementPage.reopen.done', { period: periodText(this.translate, s) });
    else await this.reload();
  }

  private t(key: string): string {
    return this.translate.instant(`treasury.${key}`) as string;
  }
}
