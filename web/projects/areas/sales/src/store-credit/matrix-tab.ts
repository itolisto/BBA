import { ChangeDetectionStrategy, Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { FormControl } from '@angular/forms';
import { MatIcon } from '@angular/material/icon';
import { Router, RouterLink } from '@angular/router';
import type { MatrixItem, MatrixListResponse, MatrixResponse } from '@bba/api';
import { CliApi } from '@bba/api/cli';
import { type ApiError, IdempotencyKey, SessionStore, errorKey, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  CardComponent,
  ConfirmDialogService,
  EmptyStateComponent,
  ErrorStateComponent,
  InfoTipComponent,
  KeyValueComponent,
  type KeyValueItem,
  MoneyInputComponent,
  FieldComponent,
  ReasonComponent,
  SpinnerComponent,
  StatusTagComponent,
  StepperComponent,
  type StepperStep,
  TableComponent,
  ToastService,
  formatInstant,
  formatMoney
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { type Observable, firstValueFrom } from 'rxjs';
import {
  MATRIX_TONE,
  MAX_RANGES,
  type MatrixStatus,
  REJECT_REASON_MAX,
  type RangeDraft,
  canStartVersion,
  defaultVersion,
  draftsOf,
  matrixActions,
  rangesProblem,
  requestRanges,
  sameDrafts,
  sinceOf
} from './store-credit-rules';

type ListLoad = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; answer: MatrixListResponse };
type DetailLoad =
  { state: 'none' } | { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; version: MatrixResponse };

/** One row of the grid: its ceiling in cents and its two counts as typed (`RangeDraft`'s fields, as controls). */
interface Row {
  readonly ceiling: FormControl<number | null>;
  readonly first: FormControl<string>;
  readonly second: FormControl<string>;
}

/** A row's refusal as said on it: a key of the area. */
interface RowProblem {
  readonly key: string;
  readonly params: Record<string, unknown>;
}

/**
 * "Matriz general de cuotas" (UC-CLI-026..033; V270's tab, L29184-29197): the versions of the company's instalment matrix and one
 * of them on screen with its ranges ("Desde" is the previous ceiling plus one cent), its approval rounds in a `bba-stepper` and the
 * actions its state allows. A preparer ("Nueva versión") starts a draft, its creator edits the ranges ("Agregar rango", "Quitar
 * último rango", "Guardar") and sends it ("Enviar a aprobación"); another holder of `store_credit_matrix.approve` approves or
 * rejects it with a reason, shown disabled with the reason to the person who submitted it (BR-APR-002). The matrix is provisional
 * until the labour reviewer answers (R-33). The version on screen is in the URL (`?version=`); every write sends the version read
 * as `If-Match`, and a `412` reloads and says so.
 */
@Component({
  selector: 'bba-store-credit-matrix-tab',
  imports: [
    RouterLink,
    BannerComponent,
    ButtonComponent,
    CardComponent,
    EmptyStateComponent,
    ErrorStateComponent,
    FieldComponent,
    InfoTipComponent,
    KeyValueComponent,
    ReasonComponent,
    MoneyInputComponent,
    SpinnerComponent,
    StatusTagComponent,
    StepperComponent,
    TableComponent,
    MatIcon,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './matrix-tab.html',
  styleUrl: './matrix-tab.scss'
})
export class MatrixTab {
  readonly version = input<string | undefined>();

  private readonly api = inject(CliApi);
  private readonly router = inject(Router);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  private readonly session = inject(SessionStore);
  /** One key per intention: a retry of "Nueva versión" after a timeout replays the same request, a success renews it. */
  private readonly createKey = new IdempotencyKey();

  protected readonly canPrepare = this.session.can('store_credit_matrix.prepare');
  protected readonly canApprove = this.session.can('store_credit_matrix.approve');
  private readonly me = computed(() => this.session.me()?.user.id ?? null);

  protected readonly list = signal<ListLoad>({ state: 'loading' });
  protected readonly detail = signal<DetailLoad>({ state: 'none' });
  protected readonly rows = signal<Row[]>([]);
  /** Bumped on every change of the grid, so the "Desde" column and the buttons follow the controls. */
  private readonly edits = signal(0);
  protected readonly saving = signal(false);
  protected readonly problems = signal<ReadonlyMap<number, RowProblem>>(new Map());
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);
  protected readonly conflict = signal(false);
  private listGeneration = 0;
  private detailGeneration = 0;
  protected readonly maxRanges = MAX_RANGES;

  protected readonly items = computed<MatrixItem[]>(() => {
    const list = this.list();
    return list.state === 'ready' ? list.answer.items : [];
  });
  protected readonly inForce = computed(() => {
    const list = this.list();
    return list.state === 'ready' ? (list.answer.inForce ?? null) : null;
  });
  protected readonly listReady = computed(() => this.list().state === 'ready');
  /** UC-CLI-027: "Nueva versión" for a preparer while the company has no version in the works. */
  protected readonly canStart = computed(() => this.listReady() && canStartVersion(this.items(), this.canPrepare));
  protected readonly selectedId = computed(() => defaultVersion(this.items(), this.version() ?? null)?.id ?? null);
  protected readonly stored = computed(() => {
    const detail = this.detail();
    return detail.state === 'ready' ? detail.version : null;
  });
  protected readonly actions = computed(() => {
    const v = this.stored();
    return v ? matrixActions(v, { me: this.me(), canPrepare: this.canPrepare, canApprove: this.canApprove }) : null;
  });
  protected readonly dirty = computed(() => {
    this.edits();
    const v = this.stored();
    return v ? !sameDrafts(this.drafts(), draftsOf(v)) : false;
  });
  /** The "Desde" column: the previous ceiling plus one cent, from what is typed. */
  protected readonly since = computed(() => {
    this.edits();
    const ceilings = this.rows().map((row) => row.ceiling.value);
    return ceilings.map((_, index) => sinceOf(ceilings, index));
  });
  protected readonly facts = computed<KeyValueItem[]>(() => {
    const v = this.stored();
    if (!v) return [];
    return [
      {
        label: this.t('matrix.basedOn'),
        value: v.basedOn ? this.t('matrix.versionNumber', { number: v.basedOn.number }) : this.t('matrix.noBasis')
      },
      {
        label: this.t('matrix.created'),
        value: this.t('matrix.createdBy', { name: v.createdBy.name ?? '—', at: formatInstant(v.createdAt) })
      },
      { label: this.t('matrix.approvedAt'), value: v.approvedAt ? formatInstant(v.approvedAt) : null },
      { label: this.t('matrix.supersededAt'), value: v.supersededAt ? formatInstant(v.supersededAt) : null },
      ...(v.status === 'DESCARTADA'
        ? [
            {
              label: this.t('matrix.discarded'),
              value: this.t('matrix.createdBy', {
                name: v.discardedBy?.name ?? '—',
                at: v.discardedAt ? formatInstant(v.discardedAt) : '—'
              })
            }
          ]
        : [])
    ];
  });
  protected readonly rounds = computed<StepperStep[]>(() =>
    (this.stored()?.rounds ?? []).map((round) => ({
      label: this.t('matrix.round', { number: round.number }),
      state: round.status === 'OPEN' ? 'current' : round.status === 'APPROVED' ? 'done' : 'rejected',
      detail: round.closedAt
        ? this.t(`matrix.roundStatus.${round.status}`, { at: formatInstant(round.closedAt) })
        : this.t('matrix.waiting'),
      note: round.reason ?? null
    }))
  );

  constructor() {
    effect(() => {
      const id = this.selectedId();
      untracked(() => void this.loadDetail(id));
    });
    void this.loadList();
  }

  protected tone(status: string) {
    return MATRIX_TONE[status as MatrixStatus] ?? 'neutral';
  }

  /** A status's label, or its raw code when it has none. */
  protected statusLabel(status: string): string {
    const text = this.t(`matrix.status.${status}`);
    return text === `sales.storeCredit.matrix.status.${status}` ? status : text;
  }

  protected money(cents: number | null | undefined): string {
    return cents === null || cents === undefined ? '—' : formatMoney(cents);
  }

  protected instant(iso: string | null | undefined): string {
    return iso ? formatInstant(iso) : '—';
  }

  /** A version's "Basada en" for the list. */
  protected basis(item: MatrixItem): string {
    return item.basedOn ? this.t('matrix.versionNumber', { number: item.basedOn.number }) : '—';
  }

  // ---- reading -----------------------------------------------------------------------------------------------------------

  protected async loadList(): Promise<void> {
    const generation = ++this.listGeneration;
    if (this.list().state !== 'ready') this.list.set({ state: 'loading' });
    try {
      const answer = await firstValueFrom(this.api.listStoreCreditMatrices());
      if (generation === this.listGeneration) this.list.set({ state: 'ready', answer });
    } catch (error) {
      if (generation === this.listGeneration) this.list.set({ state: 'error', error: toApiError(error) });
    }
  }

  protected async loadDetail(id: string | null): Promise<void> {
    const generation = ++this.detailGeneration;
    if (id === null) {
      this.detail.set({ state: 'none' });
      this.rows.set([]);
      return;
    }
    if (this.stored()?.id !== id) this.detail.set({ state: 'loading' });
    try {
      const version = await firstValueFrom(this.api.getStoreCreditMatrix({ path: { id } }));
      if (generation === this.detailGeneration) this.show(version);
    } catch (error) {
      if (generation === this.detailGeneration) this.detail.set({ state: 'error', error: toApiError(error) });
    }
  }

  /** What is stored now: the list and the version on screen are read again. */
  protected async reloadAll(): Promise<void> {
    await this.loadList();
    await this.loadDetail(this.selectedId());
  }

  /** Shows a version as stored: the grid is rebuilt from its ranges and the user's unsaved changes are gone. */
  private show(version: MatrixResponse): void {
    this.detail.set({ state: 'ready', version });
    this.rows.set(draftsOf(version).map((draft) => this.row(draft)));
    this.problems.set(new Map());
    this.failure.set(null);
    this.edits.update((n) => n + 1);
  }

  private row(draft: RangeDraft): Row {
    const row: Row = {
      ceiling: new FormControl<number | null>(draft.ceiling),
      first: new FormControl(draft.first, { nonNullable: true }),
      second: new FormControl(draft.second, { nonNullable: true })
    };
    row.ceiling.valueChanges.subscribe(() => this.changed());
    row.first.valueChanges.subscribe(() => this.changed());
    row.second.valueChanges.subscribe(() => this.changed());
    return row;
  }

  private drafts(): RangeDraft[] {
    return this.rows().map((row) => ({ ceiling: row.ceiling.value, first: row.first.value, second: row.second.value }));
  }

  private changed(): void {
    this.conflict.set(false);
    this.failure.set(null);
    if (this.problems().size > 0) this.problems.set(new Map());
    this.edits.update((n) => n + 1);
  }

  // ---- the grid ----------------------------------------------------------------------------------------------------------

  /** "Agregar rango": an empty row after the last (V270 L29197). */
  protected addRange(): void {
    if (this.rows().length >= MAX_RANGES) return;
    this.rows.update((rows) => [...rows, this.row({ ceiling: null, first: '', second: '' })]);
    this.changed();
  }

  /** "Quitar último rango": a set keeps at least one row (UC-CLI-028 E3). */
  protected removeLast(): void {
    if (this.rows().length <= 1) return;
    this.rows.update((rows) => rows.slice(0, -1));
    this.changed();
  }

  /** "Guardar" (UC-CLI-028): the whole grid; the version on screen goes as `If-Match`. */
  protected async save(): Promise<void> {
    const v = this.stored();
    if (!v || this.saving() || !this.dirty()) return;
    const problem = rangesProblem(this.drafts());
    if (problem) {
      this.markProblem(problem.row, problem.reason);
      return;
    }
    this.failure.set(null);
    this.saving.set(true);
    try {
      const saved = await firstValueFrom(
        this.api.replaceStoreCreditMatrixRanges(
          { path: { id: v.id }, header: { 'If-Match': `"${v.version}"` } },
          { ranges: requestRanges(this.drafts()) }
        )
      );
      this.show(saved);
      this.toast.success('sales.storeCredit.matrix.done.saved');
      void this.loadList();
    } catch (error) {
      await this.refused(toApiError(error));
    } finally {
      this.saving.set(false);
    }
  }

  private markProblem(row: number, reason: string): void {
    const key = `sales.storeCredit.matrix.problem.${reason}`;
    if (row > 0) {
      this.problems.set(new Map([[row, { key, params: { row } }]]));
      this.failure.set({ key: 'sales.storeCredit.matrix.problem.marked', params: { row } });
    } else {
      this.failure.set({ key, params: {} });
    }
  }

  /** A refused save: a stale version reloads what is stored and says so; a ranges refusal marks its row. */
  private async refused(failure: ApiError): Promise<void> {
    if (failure.code === 'VERSION_CONFLICT') {
      await this.reloadAll();
      this.conflict.set(true);
      return;
    }
    if (failure.code === 'CLI_MATRIX_RANGES_INVALID') {
      const row = Number(failure.params['row']);
      this.markProblem(Number.isInteger(row) ? row : 0, String(failure.params['reason'] ?? 'CEILING'));
      return;
    }
    this.failure.set({ key: errorKey(failure.code), params: failure.params });
    // The version is not what the page believed (a status or an owner changed): show what is stored.
    if (failure.code === 'CLI_MATRIX_STATUS_INVALID' || failure.code === 'CLI_MATRIX_NOT_DRAFT_CREATOR') await this.reloadAll();
  }

  // ---- the actions -------------------------------------------------------------------------------------------------------

  /** UC-CLI-027: a draft from the version in force, or V270's example when there is none. */
  protected newVersion(): Promise<void> {
    return this.run(
      {
        title: 'sales.storeCredit.matrix.confirm.create.title',
        message: this.inForce() ? 'sales.storeCredit.matrix.confirm.create.copy' : 'sales.storeCredit.matrix.confirm.create.example',
        params: { number: this.inForce()?.number ?? '' },
        confirmLabel: 'sales.storeCredit.matrix.confirm.create.confirm',
        icon: 'add',
        action: () => this.api.createStoreCreditMatrix({ header: { 'Idempotency-Key': this.createKey.current() } })
      },
      'sales.storeCredit.matrix.done.created',
      (created) => {
        this.createKey.renew();
        this.openVersion(created.id);
      }
    );
  }

  /** UC-CLI-029: the saved draft goes to approval; its ranges are then fixed until a decision. */
  protected submit(v: MatrixResponse): Promise<void> {
    return this.run(
      {
        title: 'sales.storeCredit.matrix.confirm.submit.title',
        message: 'sales.storeCredit.matrix.confirm.submit.message',
        params: { number: v.number },
        confirmLabel: 'sales.storeCredit.matrix.confirm.submit.confirm',
        icon: 'send',
        action: () => this.api.submitStoreCreditMatrix({ path: { id: v.id }, header: { 'If-Match': `"${v.version}"` } })
      },
      'sales.storeCredit.matrix.done.submitted'
    );
  }

  /** UC-CLI-030: the version becomes the one in force and replaces the previous; the sales already issued keep theirs. */
  protected approve(v: MatrixResponse): Promise<void> {
    const replaced = this.inForce();
    return this.run(
      {
        title: 'sales.storeCredit.matrix.confirm.approve.title',
        message: replaced ? 'sales.storeCredit.matrix.confirm.approve.replaces' : 'sales.storeCredit.matrix.confirm.approve.message',
        params: { number: v.number, replaced: replaced?.number ?? '' },
        confirmLabel: 'sales.storeCredit.matrix.confirm.approve.confirm',
        icon: 'verified',
        action: () => this.api.approveStoreCreditMatrix({ path: { id: v.id }, header: { 'If-Match': `"${v.version}"` } })
      },
      'sales.storeCredit.matrix.done.approved'
    );
  }

  /** UC-CLI-033: back to its creator as a draft, with the reason (5 to 500 characters, the API checks them). */
  protected reject(v: MatrixResponse): Promise<void> {
    return this.run(
      {
        title: 'sales.storeCredit.matrix.confirm.reject.title',
        message: 'sales.storeCredit.matrix.confirm.reject.message',
        params: { number: v.number },
        tone: 'warn',
        confirmLabel: 'sales.storeCredit.matrix.confirm.reject.confirm',
        icon: 'cancel',
        reason: { label: 'sales.storeCredit.matrix.confirm.reject.reason', maxLength: REJECT_REASON_MAX },
        action: (reason) =>
          this.api.rejectStoreCreditMatrix({ path: { id: v.id }, header: { 'If-Match': `"${v.version}"` } }, { reason: reason.trim() })
      },
      'sales.storeCredit.matrix.done.rejected'
    );
  }

  /** UC-CLI-032: the draft is kept as discarded and the company is free to start another version. */
  protected discard(v: MatrixResponse): Promise<void> {
    return this.run(
      {
        title: 'sales.storeCredit.matrix.confirm.discard.title',
        message: 'sales.storeCredit.matrix.confirm.discard.message',
        params: { number: v.number },
        tone: 'warn',
        confirmLabel: 'sales.storeCredit.matrix.confirm.discard.confirm',
        cancelLabel: 'sales.storeCredit.matrix.confirm.discard.keep',
        icon: 'block',
        action: () => this.api.discardStoreCreditMatrix({ path: { id: v.id }, header: { 'If-Match': `"${v.version}"` } })
      },
      'sales.storeCredit.matrix.done.discarded'
    );
  }

  /**
   * Confirms and runs an action: a refusal is said in the dialog (the API's code, translated); afterwards the tab shows what is
   * stored now. A `CLI_MATRIX_OPEN` opens the version in the works the refusal names; a `412` says the page was stale.
   */
  private async run(
    options: Omit<Parameters<ConfirmDialogService['confirm']>[0], 'action'> & {
      action: (reason: string) => Observable<MatrixResponse>;
    },
    done: string,
    onSaved?: (version: MatrixResponse) => void
  ): Promise<void> {
    const outcome: { saved: MatrixResponse | null; failure: ApiError | null } = { saved: null, failure: null };
    const confirmed = await firstValueFrom(
      this.confirm.confirm({
        ...options,
        action: async (reason) => {
          try {
            outcome.saved = await firstValueFrom(options.action(reason));
          } catch (error) {
            outcome.failure = toApiError(error);
            throw error;
          }
        },
        refresh: () => this.loadList()
      })
    );
    if (confirmed && outcome.saved) {
      this.toast.success(done, { number: outcome.saved.number });
      this.show(outcome.saved);
      onSaved?.(outcome.saved);
      return;
    }
    await this.loadList();
    const failed = outcome.failure;
    if (failed?.code === 'CLI_MATRIX_OPEN' && typeof failed.params['matrixId'] === 'string') {
      this.openVersion(failed.params['matrixId'] as string);
      return;
    }
    await this.loadDetail(this.selectedId());
    if (failed?.code === 'VERSION_CONFLICT') this.conflict.set(true);
  }

  private openVersion(id: string): void {
    void this.router.navigate([], { queryParams: { version: id }, queryParamsHandling: 'merge' });
  }

  private t(key: string, params?: Record<string, unknown>): string {
    return this.translate.instant(`sales.storeCredit.${key}`, params) as string;
  }
}
