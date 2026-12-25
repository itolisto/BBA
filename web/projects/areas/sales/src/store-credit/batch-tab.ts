import { NgTemplateOutlet } from '@angular/common';
import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { MatDialog } from '@angular/material/dialog';
import { Router, RouterLink } from '@angular/router';
import type {
  StoreCreditBatchHold,
  StoreCreditBatchListResponse,
  StoreCreditBatchPreviewResponse,
  StoreCreditBatchResponse
} from '@bba/api';
import { SalApi } from '@bba/api/sal';
import {
  ActionLock,
  type ApiError,
  FileDownload,
  IdempotencyKey,
  OriginNav,
  SessionStore,
  errorKey,
  runFromTrigger,
  toApiError
} from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  CardComponent,
  ConfirmDialogService,
  EmptyStateComponent,
  ErrorStateComponent,
  FileUploadComponent,
  InfoTipComponent,
  KpiTileComponent,
  ReasonComponent,
  type SelectOption,
  SelectComponent,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  ToastService,
  XlsxError,
  XmlError,
  dialogSize,
  formatDate,
  formatInstant,
  formatMoney,
  readXlsx,
  todayInGuatemala
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { ApplyDialog, type ApplyDialogResult } from './apply-dialog';
import {
  BATCH_STATUSES,
  BATCH_TONE,
  CLOSE_AT_ZERO,
  HOLD_REASONS,
  RETURN_SHEET,
  type ReturnLine,
  type ReturnProblem,
  type ReturnRead,
  applyState,
  batchStatusesOf,
  checkReturn,
  readReturnSheet,
  reconcileKindsOf,
  refusalParams,
  returnBody,
  returnLines,
  returnTotal,
  shownStatusOf
} from './batch-rules';
import { ReconcileDialog, type ReconcileDialogResult } from './reconcile-dialog';
import { isPlanMonth, monthOfDate, monthText, planMonths } from './store-credit-rules';

type Load<T> = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; answer: T };

/** A returned workbook read in the browser and waiting to be sent: its rows, its problems and the shortfall per associate. */
interface PendingReturn {
  readonly name: string;
  readonly read: ReturnRead;
  readonly problems: readonly ReturnProblem[];
  readonly lines: readonly ReturnLine[];
  readonly total: number;
}

const XLSX = 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet';
const HISTORY_SIZE = 50;

/**
 * "Condensado para RR. HH." (UC-SAL-050..057, BR-SAL-047, BR-SAL-048; V270 build, slice A2; V270's `PlanillaBBA`): what falls due in a
 * month from every associate's plans, the invoices held out of it with "Conciliar", the batch emitted for RR.HH. as a workbook, its
 * returned file read in the browser (never uploaded) and applied as one receipt per associate (or closed without deductions) by someone other than who emitted it,
 * and the history of the batches. The month and the history's status are in the URL (`?mes=&estado=`). The server decides every
 * permission and every check; the page hides or disables what the user cannot do.
 */
@Component({
  selector: 'bba-store-credit-batch-tab',
  imports: [
    NgTemplateOutlet,
    RouterLink,
    BannerComponent,
    ButtonComponent,
    CardComponent,
    EmptyStateComponent,
    ErrorStateComponent,
    FileUploadComponent,
    InfoTipComponent,
    KpiTileComponent,
    ReasonComponent,
    SelectComponent,
    SpinnerComponent,
    StatusTagComponent,
    TableComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './batch-tab.html',
  styleUrl: './batch-tab.scss'
})
export class BatchTab implements OnInit {
  readonly mes = input<string | undefined>();
  readonly estado = input<string | undefined>();

  private readonly api = inject(SalApi);
  private readonly files = inject(FileDownload);
  private readonly router = inject(Router);
  private readonly dialog = inject(MatDialog);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly toast = inject(ToastService);
  private readonly session = inject(SessionStore);
  protected readonly origin = inject(OriginNav);
  private readonly translate = inject(TranslateService);
  private readonly destroy = inject(DestroyRef);

  /** "Aplicar pago" and "Conciliar", from the press until the batch is read again (GEN-10). */
  protected readonly dialogLock = new ActionLock();
  /** One key per emission: a retry after a timeout replays the same request, a success renews it. */
  private readonly emitKey = new IdempotencyKey();

  protected readonly tone = BATCH_TONE;
  protected readonly shown = shownStatusOf;
  protected readonly canPrepare = this.session.can('store_credit.prepare');
  private readonly canPost = this.session.can('store_credit.post');
  protected readonly canOpenReceipt = this.session.can('receipt.read');
  private readonly userId = computed(() => this.session.me()?.user.id ?? null);

  /** The Guatemala day (not the browser's zone): the default month is the one the server also takes. */
  private readonly today = todayInGuatemala();
  protected readonly monthOfToday = monthOfDate(this.today);
  protected readonly preview = signal<Load<StoreCreditBatchPreviewResponse>>({ state: 'loading' });
  protected readonly detail = signal<StoreCreditBatchResponse | null>(null);
  protected readonly detailError = signal<ApiError | null>(null);
  protected readonly history = signal<Load<StoreCreditBatchListResponse>>({ state: 'loading' });
  protected readonly pending = signal<PendingReturn | null>(null);
  protected readonly returnFailure = signal<{ key: string; params: Record<string, unknown> } | null>(null);
  protected readonly fileFailure = signal<string | null>(null);
  protected readonly sending = signal(false);
  protected readonly emitting = signal(false);
  protected readonly downloading = signal(false);
  protected readonly conflict = signal(false);
  private previewGeneration = 0;
  private historyGeneration = 0;

  protected readonly answer = computed(() => {
    const load = this.preview();
    return load.state === 'ready' ? load.answer : null;
  });
  protected readonly previewError = computed(() => {
    const load = this.preview();
    return load.state === 'error' ? load.error : null;
  });
  protected readonly historyItems = computed(() => {
    const load = this.history();
    return load.state === 'ready' ? load.answer.items : [];
  });
  protected readonly historyError = computed(() => {
    const load = this.history();
    return load.state === 'error' ? load.error : null;
  });
  protected readonly month = computed(() => (isPlanMonth(this.mes()) ? this.mes()! : monthOfDate(this.today)));
  protected readonly monthLabel = computed(() => monthText(this.month()));
  protected readonly monthOptions = computed<SelectOption[]>(() =>
    planMonths(this.today, this.month()).map((value) => ({ value, label: monthText(value) }))
  );
  protected readonly monthControl = new FormControl<string | null>(monthOfDate(this.today));
  protected readonly statusOptions: SelectOption[] = BATCH_STATUSES.map((status) => ({
    value: status,
    label: this.label(`sales.storeCredit.batchStatus.${status}`, status)
  }));
  protected readonly statusControl = new FormControl<string | null>(null);
  protected readonly statuses = computed(() => batchStatusesOf(this.estado()));
  protected readonly arrears = computed(() => this.answer()?.associates.reduce((sum, associate) => sum + associate.arrears, 0) ?? 0);
  protected readonly holdReasons = HOLD_REASONS;
  protected readonly apply = computed(() => {
    const batch = this.detail();
    return batch ? applyState(batch, { userId: this.userId(), canPost: this.canPost }) : 'hidden';
  });
  protected readonly returnedLines = computed<ReturnLine[]>(() => {
    const batch = this.detail();
    if (!batch || batch.returnTotal === null || batch.returnTotal === undefined) return [];
    return batch.associates.map((associate) => ({
      sap: associate.employeeCode ?? associate.customerCode,
      customerCode: associate.customerCode,
      legalName: associate.legalName,
      sentGroceries: associate.sentGroceries,
      sentSouvenirs: associate.sentSouvenirs,
      returnedGroceries: associate.returnedGroceries ?? 0,
      returnedSouvenirs: associate.returnedSouvenirs ?? 0,
      shortfall: associate.shortfall ?? 0
    }));
  });

  constructor() {
    effect(() => {
      this.month();
      untracked(() => void this.reloadPreview());
    });
    effect(() => {
      this.statuses();
      untracked(() => void this.reloadHistory());
    });
    effect(() => {
      this.monthControl.setValue(this.month(), { emitEvent: false });
      this.statusControl.setValue(this.statuses().length === 1 ? this.statuses()[0] : null, { emitEvent: false });
    });
  }

  ngOnInit(): void {
    this.monthControl.valueChanges
      .pipe(takeUntilDestroyed(this.destroy))
      .subscribe((value) => this.navigate({ mes: value && value !== monthOfDate(this.today) ? value : null }));
    this.statusControl.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => this.navigate({ estado: value }));
  }

  // ---- texts ---------------------------------------------------------------------------------------------------------------------

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  protected date(iso: string): string {
    return formatDate(iso);
  }

  protected instant(iso: string): string {
    return formatInstant(iso);
  }

  protected monthShown(month: string): string {
    return monthText(month);
  }

  protected statusLabel(status: string): string {
    return this.label(`sales.storeCredit.batchStatus.${status}`, status);
  }

  protected reasonLabel(reason: string): string {
    return this.label(`sales.storeCredit.holdReason.${reason}`, reason);
  }

  protected partLabel(part: string): string {
    return this.label(`sales.storeCredit.holdPart.${part}`, part);
  }

  protected canReconcile(hold: StoreCreditBatchHold): boolean {
    return this.canPrepare && reconcileKindsOf(hold).length > 0;
  }

  /** A problem of the returned file in words: the server's own reasons and the file's, with the row, the associate and the group. */
  protected problemText(problem: ReturnProblem): string {
    return this.translate.instant(`sales.storeCredit.batch.problem.${problem.reason}`, {
      row: problem.row,
      sap: problem.sap,
      group: problem.group ? this.label(`sales.storeCredit.group.${problem.group}`, problem.group) : '',
      sent: problem.sent === undefined ? '' : `Q ${formatMoney(problem.sent)}`
    }) as string;
  }

  /** A translated label, or the raw code when it has none (an unknown enum value shows its code). */
  private label(key: string, code: string): string {
    const text = this.translate.instant(key) as string;
    return text === key ? code : text;
  }

  // ---- loading -------------------------------------------------------------------------------------------------------------------

  protected async reloadPreview(): Promise<void> {
    const generation = ++this.previewGeneration;
    if (this.preview().state !== 'ready') this.preview.set({ state: 'loading' });
    this.pending.set(null);
    this.returnFailure.set(null);
    this.fileFailure.set(null);
    try {
      const answer = await firstValueFrom(this.api.previewStoreCreditBatch({ query: { month: this.month() } }));
      if (generation !== this.previewGeneration) return;
      this.preview.set({ state: 'ready', answer });
      await this.loadDetail(answer.batch?.id ?? null, generation);
    } catch (error) {
      if (generation === this.previewGeneration) this.preview.set({ state: 'error', error: toApiError(error) });
    }
  }

  /** The batch of the month with its version, who emitted it and its return (the preview only names it). */
  private async loadDetail(id: string | null, generation: number): Promise<void> {
    if (id === null) {
      this.detail.set(null);
      this.detailError.set(null);
      return;
    }
    try {
      const batch = await firstValueFrom(this.api.getStoreCreditBatch({ path: { id } }));
      if (generation === this.previewGeneration) {
        this.detail.set(batch);
        this.detailError.set(null);
      }
    } catch (error) {
      if (generation === this.previewGeneration) {
        this.detail.set(null);
        this.detailError.set(toApiError(error));
      }
    }
  }

  protected async reloadHistory(): Promise<void> {
    const generation = ++this.historyGeneration;
    if (this.history().state !== 'ready') this.history.set({ state: 'loading' });
    try {
      const statuses = this.statuses();
      const answer = await firstValueFrom(
        this.api.listStoreCreditBatches({ query: { size: HISTORY_SIZE, ...(statuses.length > 0 ? { status: statuses } : {}) } })
      );
      if (generation === this.historyGeneration) this.history.set({ state: 'ready', answer });
    } catch (error) {
      if (generation === this.historyGeneration) this.history.set({ state: 'error', error: toApiError(error) });
    }
  }

  private async reloadAll(): Promise<void> {
    await Promise.all([this.reloadPreview(), this.reloadHistory()]);
  }

  protected openMonth(month: string): void {
    this.navigate({ mes: month === monthOfDate(this.today) ? null : month });
  }

  protected clearStatus(): void {
    this.navigate({ estado: null });
  }

  private navigate(params: Record<string, string | null>): void {
    void this.router.navigate([], { queryParams: params, queryParamsHandling: 'merge' });
  }

  // ---- UC-SAL-053, UC-SAL-054: emit the batch and download its workbook ------------------------------------------------------------

  /**
   * Emits the month's batch (one `Idempotency-Key` per intention) and then downloads its workbook. A download that fails after the
   * emission never emits again: the batch exists, and "Descargar planilla emitida" brings the file back.
   */
  protected async emit(): Promise<void> {
    if (this.emitting()) return;
    const month = this.month();
    const outcome: { saved: StoreCreditBatchResponse | null } = { saved: null };
    this.emitting.set(true);
    try {
      const confirmed = await firstValueFrom(
        this.confirm.confirm({
          title: 'sales.storeCredit.batch.emit.title',
          message: 'sales.storeCredit.batch.emit.message',
          warning: 'sales.storeCredit.batch.emit.warning',
          params: { month: monthText(month) },
          confirmLabel: 'sales.storeCredit.batch.emit.confirm',
          icon: 'description',
          errorParams: (error) => refusalParams(error.params),
          action: async () => {
            outcome.saved = await firstValueFrom(
              this.api.emitStoreCreditBatch({ header: { 'Idempotency-Key': this.emitKey.current() } }, { month })
            );
          },
          refresh: () => this.reloadAll()
        })
      );
      if (!confirmed || !outcome.saved) return;
      this.emitKey.renew();
      this.toast.success('sales.storeCredit.batch.done.emitted', { month: monthText(month), total: formatMoney(outcome.saved.total) });
      await this.download(outcome.saved);
    } finally {
      this.emitting.set(false);
    }
  }

  /** UC-SAL-054: the workbook of the batch, rebuilt by the server from its immutable lines. */
  protected async download(batch: Pick<StoreCreditBatchResponse, 'id' | 'month'>): Promise<void> {
    if (this.downloading()) return;
    this.downloading.set(true);
    try {
      await this.files.get(`/api/v1/store-credit-batches/${batch.id}/file`, {}, XLSX, `planilla-descuentos-${batch.month}.xlsx`);
    } catch (error) {
      this.toast.error(errorKey(toApiError(error).code));
    } finally {
      this.downloading.set(false);
    }
  }

  // ---- UC-SAL-055: RR.HH.'s return, read in the browser ----------------------------------------------------------------------------

  /** Reads the returned workbook (its sheet PLANILLA) and checks it against the open batch; nothing is sent yet. */
  protected async pickReturn(file: File): Promise<void> {
    const batch = this.detail();
    this.returnFailure.set(null);
    this.fileFailure.set(null);
    this.pending.set(null);
    if (!batch) return;
    try {
      const sheet = await readXlsx(new Uint8Array(await file.arrayBuffer()), undefined, RETURN_SHEET);
      const read = readReturnSheet(sheet);
      this.pending.set({
        name: file.name,
        read,
        problems: checkReturn(read, batch),
        lines: returnLines(batch.associates, read.rows),
        total: returnTotal(read.rows)
      });
    } catch (error) {
      const problem = error instanceof XlsxError ? error.problem : error instanceof XmlError ? 'NOT_XLSX' : 'NOT_XLSX';
      this.fileFailure.set(`sales.storeCredit.batch.xlsxProblem.${problem}`);
    }
  }

  protected discardReturn(): void {
    this.pending.set(null);
    this.returnFailure.set(null);
    this.fileFailure.set(null);
  }

  /** Sends the rows as cents with the batch's version; the answer replaces the local copy, a `412` reloads and keeps the choice. */
  protected async sendReturn(): Promise<void> {
    const batch = this.detail();
    const pending = this.pending();
    if (!batch || !pending || pending.problems.length > 0 || this.sending()) return;
    this.sending.set(true);
    this.returnFailure.set(null);
    try {
      const saved = await firstValueFrom(
        this.api.loadStoreCreditReturn({ path: { id: batch.id }, header: { 'If-Match': `"${batch.version}"` } }, returnBody(pending.read))
      );
      this.detail.set(saved);
      this.pending.set(null);
      // A return of zeros is kept as no return: say what can be done with it.
      if (saved.returnTotal === null || saved.returnTotal === undefined) {
        this.toast.success('sales.storeCredit.batch.done.returnLoadedZero');
      } else {
        this.toast.success('sales.storeCredit.batch.done.returnLoaded', { total: formatMoney(saved.returnTotal) });
      }
      await this.reloadHistory();
    } catch (error) {
      const failure = toApiError(error);
      if (failure.code === 'SAL_STORE_CREDIT_RETURN_INVALID') {
        const reason = String(failure.params['reason'] ?? '');
        this.returnFailure.set({
          key: `sales.storeCredit.batch.problem.${reason}`,
          params: {
            row: failure.params['row'],
            sap: failure.params['sap'],
            group: this.label(`sales.storeCredit.group.${String(failure.params['group'] ?? '')}`, String(failure.params['group'] ?? '')),
            sent: typeof failure.params['sent'] === 'number' ? `Q ${formatMoney(failure.params['sent'])}` : ''
          }
        });
      } else {
        this.returnFailure.set({ key: errorKey(failure.code), params: refusalParams(failure.params) });
      }
      if (failure.code === 'VERSION_CONFLICT') {
        this.conflict.set(true);
        await this.reloadPreview();
      }
    } finally {
      this.sending.set(false);
    }
  }

  // ---- UC-SAL-056: apply the return -----------------------------------------------------------------------------------------------

  protected async openApply(): Promise<void> {
    const batch = this.detail();
    if (!batch || this.apply() !== 'enabled') return;
    await runFromTrigger(this.dialogLock, async () => {
      const result = await firstValueFrom(
        this.dialog
          .open<ApplyDialog, { batch: StoreCreditBatchResponse }, ApplyDialogResult>(ApplyDialog, {
            ...dialogSize('md', { look: 'navy' }),
            data: { batch }
          })
          .afterClosed()
      );
      if (!result) return;
      if ('reload' in result) {
        this.conflict.set(true);
      } else {
        this.detail.set(result.saved);
        this.toast.success('sales.storeCredit.batch.done.applied', {
          count: result.saved.receipts.length,
          total: formatMoney(result.saved.received ?? 0)
        });
      }
      await this.reloadAll();
    });
  }

  /** UC-SAL-056 A6: RR.HH. deducted nothing. Irreversible, so confirmed; nothing is collected and everything stays due. */
  protected async closeAtZero(): Promise<void> {
    const batch = this.detail();
    if (!batch || this.apply() !== 'no-return') return;
    // One key for the dialog: a retry after a timeout replays the same request.
    const key = new IdempotencyKey();
    const outcome = { changed: false };
    await runFromTrigger(this.dialogLock, async () => {
      const closed = await firstValueFrom(
        this.confirm.confirm({
          title: 'sales.storeCredit.batch.closeZero.title',
          message: 'sales.storeCredit.batch.closeZero.message',
          warning: 'sales.storeCredit.batch.closeZero.warning',
          params: { month: monthText(batch.month), total: formatMoney(batch.total) },
          tone: 'warn',
          confirmLabel: 'sales.storeCredit.batch.closeZero.confirm',
          icon: 'block',
          errorParams: (error) => refusalParams(error.params),
          action: async () => {
            try {
              await firstValueFrom(
                this.api.applyStoreCreditReturn(
                  { path: { id: batch.id }, header: { 'If-Match': `"${batch.version}"`, 'Idempotency-Key': key.current() } },
                  CLOSE_AT_ZERO
                )
              );
            } catch (error) {
              const code = toApiError(error).code;
              outcome.changed = code === 'VERSION_CONFLICT' || code === 'SAL_STORE_CREDIT_STATUS_INVALID';
              throw error;
            }
          },
          refresh: () => this.reloadAll()
        })
      );
      if (closed) {
        this.toast.success('sales.storeCredit.batch.done.closedZero', { month: monthText(batch.month) });
      } else if (outcome.changed) {
        // The batch or its return changed while the dialog was open: the page shows what is stored now.
        this.conflict.set(true);
        await this.reloadAll();
      }
    });
  }

  // ---- UC-SAL-057: reconcile a held invoice ---------------------------------------------------------------------------------------

  protected async openReconcile(hold: StoreCreditBatchHold): Promise<void> {
    if (!this.canReconcile(hold)) return;
    await runFromTrigger(this.dialogLock, async () => {
      const result = await firstValueFrom(
        this.dialog
          .open<ReconcileDialog, { hold: StoreCreditBatchHold }, ReconcileDialogResult>(ReconcileDialog, {
            ...dialogSize('md', { look: 'navy' }),
            data: { hold }
          })
          .afterClosed()
      );
      if (!result) return;
      if ('reload' in result) this.conflict.set(true);
      else this.toast.success('sales.storeCredit.batch.done.reconciled', { sale: result.saved.saleNumber });
      await this.reloadPreview();
    });
  }
}
