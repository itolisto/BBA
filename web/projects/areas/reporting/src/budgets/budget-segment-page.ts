import { ChangeDetectionStrategy, Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { FormControl } from '@angular/forms';
import { MatIcon } from '@angular/material/icon';
import { Router } from '@angular/router';
import type { BudgetDimensionRef, BudgetLineAmounts, BudgetSegmentResponse, BudgetVersionResponse } from '@bba/api';
import { CoaApi } from '@bba/api/coa';
import { DimApi } from '@bba/api/dim';
import { RepApi } from '@bba/api/rep';
import { type ApiError, SessionStore, errorKey, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  CardComponent,
  type ComboOption,
  ComboboxComponent,
  ConfirmDialogService,
  ErrorStateComponent,
  KeyValueComponent,
  type KeyValueItem,
  MoneyInputComponent,
  type SelectOption,
  SelectComponent,
  SpinnerComponent,
  StatusTagComponent,
  StepperComponent,
  type StepperStep,
  ToastService,
  formatInstant,
  formatMoney
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { type Observable, firstValueFrom } from 'rxjs';
import { plural } from '../dashboards/figures';
import { ReportHeaderComponent } from '../shared/report-header';
import {
  BUDGET_FAMILIES,
  type GridLine,
  MAX_LINES,
  MONTHS,
  budgetable,
  cellKey,
  lineProblem,
  lockedMonths,
  requestLines,
  spread,
  sum
} from './budget-rules';
import { SEGMENT_REJECT_LENGTH, SEGMENT_TONE, cellText, refusalParams } from './budget-segment-rules';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; segment: BudgetSegmentResponse };

/** A cell of the segment on screen: what was in force when it was saved and the controls of what it sends. */
interface Row {
  readonly key: string;
  readonly accountId: string;
  readonly code: string;
  readonly name: string;
  readonly costCenter: BudgetDimensionRef | null;
  readonly businessLine: BudgetDimensionRef | null;
  readonly before: BudgetLineAmounts;
  readonly annual: FormControl<number | null>;
  readonly months: readonly FormControl<number | null>[];
}

const PAGE = 200;
const MONTH_NUMBERS = Array.from({ length: MONTHS }, (_, index) => index + 1);
const ZERO: BudgetLineAmounts = { annual: 0, months: Array.from({ length: MONTHS }, () => 0) };

const dimensionOption = (value: BudgetDimensionRef): SelectOption => ({ value: value.id, label: `${value.code} · ${value.name}` });

/**
 * A budget segment's page (UC-REP-033, UC-REP-035..039; V270 N-25): its header (year, number, kind, scope, the version it was made on,
 * who saved it), its cells with what was in force when each was saved, what it sends and the difference (BR-REP-030), and its
 * approval round. Whoever prepares segments edits a draft's cells and saves them whole (UC-REP-035: a manager only cells of the
 * business lines they manage), an editor sends it (UC-REP-036), and a holder of `budget.approve` who saved none of it approves it, which
 * merges it into a new version in force (UC-REP-037), or rejects it with a reason (UC-REP-038). The creator or an approver discards a
 * draft (UC-REP-039). The buttons of a person barred by BR-REP-031 are disabled and the reason is said in words.
 */
@Component({
  selector: 'bba-budget-segment-page',
  imports: [
    ReportHeaderComponent,
    ButtonComponent,
    BannerComponent,
    CardComponent,
    KeyValueComponent,
    ComboboxComponent,
    MoneyInputComponent,
    SelectComponent,
    StatusTagComponent,
    StepperComponent,
    SpinnerComponent,
    ErrorStateComponent,
    MatIcon,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './budget-segment-page.html',
  styleUrl: './budget-segment-page.scss'
})
export class BudgetSegmentPage {
  readonly id = input.required<string>();

  private readonly api = inject(RepApi);
  private readonly coa = inject(CoaApi);
  private readonly dim = inject(DimApi);
  private readonly router = inject(Router);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  protected readonly session = inject(SessionStore);

  protected readonly months = MONTH_NUMBERS;
  protected readonly plural = plural;
  protected readonly canPrepare = this.session.can('budget_segment.prepare') || this.session.can('budget.prepare');
  protected readonly canApprove = this.session.can('budget.approve');
  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly rows = signal<Row[]>([]);
  private readonly edits = signal(0);
  protected readonly dirty = signal(false);
  protected readonly saving = signal(false);
  protected readonly problems = signal<ReadonlyMap<string, { key: string; params: Record<string, unknown> }>>(new Map());
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);
  protected readonly conflict = signal(false);
  private readonly accounts = signal<ComboOption[] | null>(null);
  protected readonly addControl = new FormControl<string | null>(null);
  protected readonly addCenter = new FormControl<string | null>(null);
  protected readonly addLine = new FormControl<string | null>(null);
  private readonly dimensions = signal<{ centers: BudgetDimensionRef[]; lines: BudgetDimensionRef[] }>({ centers: [], lines: [] });
  protected readonly centerOptions = computed<SelectOption[]>(() => this.dimensions().centers.map((value) => dimensionOption(value)));
  protected readonly lineOptions = computed<SelectOption[]>(() => this.dimensions().lines.map((value) => dimensionOption(value)));
  /** The version in force's cells (by key), which an adjustment's new cell starts from. */
  private inForce = new Map<string, BudgetLineAmounts>();
  private inForceLoaded = false;
  private generation = 0;

  protected readonly segment = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.segment : null;
  });
  private readonly me = computed(() => this.session.me()?.user.id ?? null);
  protected readonly editable = computed(() => this.segment()?.status === 'BORRADOR' && this.canPrepare);
  protected readonly locked = computed(() => lockedMonths(this.segment()?.closedMonths ?? [], true));
  protected readonly openRound = computed(() => this.segment()?.rounds.find((round) => round.status === 'OPEN') ?? null);
  /** BR-REP-031: whoever saved any cell, or sent the segment, cannot decide it. */
  protected readonly barred = computed(() => {
    const s = this.segment();
    if (!s) return false;
    const me = this.me();
    return s.editors.some((editor) => editor.id === me) || this.openRound()?.submittedBy === me;
  });
  protected readonly isEditor = computed(() => this.segment()?.editors.some((editor) => editor.id === this.me()) ?? false);
  protected readonly canSend = computed(() => {
    const s = this.segment();
    // Whoever creates a segment is its first editor once they save; an empty draft cannot be sent (UC-REP-036 E3).
    return s?.status === 'BORRADOR' && this.canPrepare && s.lines.length > 0 && (this.isEditor() || s.createdBy.id === this.me());
  });
  protected readonly canDiscard = computed(() => {
    const s = this.segment();
    return s?.status === 'BORRADOR' && (s.createdBy.id === this.me() || this.canApprove);
  });
  protected readonly view = computed(() => {
    this.edits();
    return this.rows().map((row) => {
      const after = this.amountsOf(row);
      const changed = after.months.map((amount, index) => (amount === (row.before.months[index] ?? 0) ? null : index + 1));
      return { row, after, diff: after.annual - row.before.annual, changed: changed.filter((month): month is number => month !== null) };
    });
  });
  protected readonly addOptions = computed(() => this.accounts() ?? []);
  protected readonly accountsLoaded = computed(() => this.accounts() !== null);
  protected readonly unassigned = () => this.translate.instant('reporting.budgetPage.unassigned') as string;

  protected readonly facts = computed<KeyValueItem[]>(() => {
    const s = this.segment()!;
    const closed = s.closedMonths.map((month) => this.t(`monthShort.${month}`)).join(', ');
    return [
      { label: this.t('budgets.year'), value: String(s.year) },
      { label: this.t('segments.kind'), value: this.t(`segments.kindName.${s.kind}`) },
      { label: this.t('segments.scope'), value: s.scope },
      {
        label: this.t('segments.basedOn'),
        value: s.basedOn ? this.t('budgets.versionNumber', { number: s.basedOn.number }) : this.t('segments.noBase')
      },
      {
        label: this.t('budgetPage.created'),
        value: this.t('budgetPage.createdBy', { name: s.createdBy.name ?? '—', at: formatInstant(s.createdAt) })
      },
      { label: this.t('segments.editors'), value: s.editors.map((editor) => editor.name ?? '—').join(', ') || null },
      {
        label: this.t('segments.merged'),
        value: s.mergedVersion ? this.t('budgets.versionNumber', { number: s.mergedVersion.number }) : null
      },
      { label: this.t('budgetPage.closedMonths'), value: closed || this.t('budgetPage.noClosedMonths') }
    ];
  });

  protected readonly rounds = computed<StepperStep[]>(() =>
    (this.segment()?.rounds ?? []).map((round) => ({
      label: this.t('budgetPage.round', { number: round.number }),
      state: round.status === 'OPEN' ? 'current' : round.status === 'APPROVED' ? 'done' : 'rejected',
      detail: round.closedAt
        ? this.t(`budgetPage.roundStatus.${round.status}`, { at: formatInstant(round.closedAt) })
        : this.t('budgetPage.waiting'),
      note: round.reason ?? null
    }))
  );

  constructor() {
    effect(() => {
      this.id();
      untracked(() => void this.reload());
    });
  }

  protected tone() {
    const s = this.segment();
    return s ? (SEGMENT_TONE[s.status] ?? 'neutral') : 'neutral';
  }

  protected money(cents: number | null | undefined): string {
    return cents === null || cents === undefined ? '' : formatMoney(cents);
  }

  protected signed(cents: number): string {
    return cents > 0 ? `+${formatMoney(cents)}` : formatMoney(cents);
  }

  protected sign(cents: number): string {
    return cents > 0 ? 'up' : cents < 0 ? 'down' : 'none';
  }

  protected value(control: FormControl<number | null>): string {
    this.edits();
    return this.money(control.value);
  }

  protected back(): void {
    const s = this.segment();
    const mode =
      s && (s.status === 'EN_APROBACION' || (this.canApprove && !this.canPrepare))
        ? 'aprobacion-presupuestaria'
        : 'ampliaciones-presupuestarias';
    void this.router.navigate([`/reportes/${mode}`], s ? { queryParams: { anio: s.year } } : {});
  }

  protected async reload(): Promise<void> {
    const generation = ++this.generation;
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      const segment = await firstValueFrom(this.api.getBudgetSegment({ path: { id: this.id() } }));
      if (generation === this.generation) this.show(segment);
    } catch (error) {
      if (generation === this.generation) this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  private show(segment: BudgetSegmentResponse): void {
    this.load.set({ state: 'ready', segment });
    this.rows.set(
      segment.lines.map((line) =>
        this.row(
          line.account.id,
          line.account.code,
          line.account.name,
          line.costCenter ?? null,
          line.businessLine ?? null,
          line.before,
          line.after
        )
      )
    );
    this.problems.set(new Map());
    this.dirty.set(false);
    this.edits.update((n) => n + 1);
    if (this.editable()) {
      if (this.accounts() === null) void this.loadAccounts();
      void this.loadDimensions();
      if (segment.kind === 'AJUSTE') void this.loadInForce(segment.year);
    }
  }

  private row(
    accountId: string,
    code: string,
    name: string,
    costCenter: BudgetDimensionRef | null,
    businessLine: BudgetDimensionRef | null,
    before: BudgetLineAmounts,
    after: BudgetLineAmounts | null
  ): Row {
    const locked = this.locked();
    const row: Row = {
      key: cellKey(accountId, costCenter?.id ?? null, businessLine?.id ?? null),
      accountId,
      code,
      name,
      costCenter,
      businessLine,
      before,
      annual: new FormControl<number | null>(after?.annual ?? null),
      months: MONTH_NUMBERS.map((month) => new FormControl<number | null>(after?.months[month - 1] ?? null))
    };
    for (const month of MONTH_NUMBERS) if (locked.has(month)) row.months[month - 1].disable({ emitEvent: false });
    for (const control of [row.annual, ...row.months]) control.valueChanges.subscribe(() => this.changed(row));
    return row;
  }

  private changed(row: Row): void {
    this.dirty.set(true);
    this.conflict.set(false);
    if (this.problems().has(row.key)) {
      const next = new Map(this.problems());
      next.delete(row.key);
      this.problems.set(next);
    }
    this.edits.update((n) => n + 1);
  }

  private gridLine(row: Row): GridLine {
    return {
      accountId: row.accountId,
      costCenterId: row.costCenter?.id ?? null,
      businessLineId: row.businessLine?.id ?? null,
      annual: row.annual.value,
      months: row.months.map((control) => control.value)
    };
  }

  /** What the cell sends as the screen has it: the months typed (empty is 0), or the annual in twelve parts. */
  private amountsOf(row: Row): BudgetLineAmounts {
    const months = row.months.map((control) => control.value);
    if (months.every((month) => month === null)) {
      const annual = row.annual.value ?? 0;
      return { annual, months: spread(annual, this.kept(row)) ?? ZERO.months };
    }
    const typed = months.map((month) => month ?? 0);
    return { annual: row.annual.value ?? sum(typed), months: typed };
  }

  private kept(row: Row): Map<number, number> {
    return new Map([...this.locked()].map((month) => [month, row.months[month - 1].value ?? row.before.months[month - 1] ?? 0]));
  }

  protected spreadRow(row: Row): void {
    const annual = row.annual.value;
    if (annual === null) {
      this.mark(row.key, { key: 'reporting.budgetPage.problem.ANNUAL_REQUIRED', params: {} });
      return;
    }
    const months = spread(annual, this.kept(row));
    if (!months) {
      this.mark(row.key, {
        key: 'reporting.budgetPage.problem.CLOSED_EXCEED',
        params: { annual: formatMoney(annual), kept: formatMoney(sum([...this.kept(row).values()])) }
      });
      return;
    }
    months.forEach((amount, index) => {
      if (!this.locked().has(index + 1)) row.months[index].setValue(amount);
    });
  }

  protected removeRow(row: Row): void {
    this.rows.update((rows) => rows.filter((other) => other !== row));
    this.dirty.set(true);
    this.edits.update((n) => n + 1);
  }

  /** "Agregar celda": an adjustment starts from the amounts in force, an initial segment from nothing. */
  protected addCell(): void {
    const s = this.segment();
    const id = this.addControl.value;
    const option = this.addOptions().find((candidate) => candidate.value === id);
    if (!s || !option || this.rows().length >= MAX_LINES) return;
    const center = this.dimensions().centers.find((value) => value.id === this.addCenter.value) ?? null;
    const line = this.dimensions().lines.find((value) => value.id === this.addLine.value) ?? null;
    const key = cellKey(option.value, center?.id ?? null, line?.id ?? null);
    if (this.rows().some((row) => row.key === key)) {
      this.failure.set({ key: errorKey('REP_BUDGET_CELL_DUPLICATE'), params: {} });
      return;
    }
    this.failure.set(null);
    const base = s.kind === 'AJUSTE' ? (this.inForce.get(key) ?? null) : null;
    this.rows.update((rows) => [...rows, this.row(option.value, option.code ?? '', option.label, center, line, base ?? ZERO, base)]);
    this.addControl.setValue(null);
    this.addCenter.setValue(null);
    this.addLine.setValue(null);
    this.dirty.set(true);
    this.edits.update((n) => n + 1);
  }

  private mark(key: string, problem: { key: string; params: Record<string, unknown> }): void {
    this.problems.set(new Map(this.problems()).set(key, problem));
  }

  /** "Guardar" (UC-REP-035): the whole set of cells; the segment on screen goes as `If-Match`. */
  protected async save(): Promise<void> {
    const s = this.segment();
    if (!s || this.saving() || !this.dirty()) return;
    const problems = new Map<string, { key: string; params: Record<string, unknown> }>();
    for (const row of this.rows()) {
      const problem = lineProblem(this.gridLine(row));
      if (!problem) continue;
      problems.set(
        row.key,
        problem.kind === 'MONTHS_MISMATCH'
          ? {
              key: 'reporting.budgetPage.problem.MONTHS_MISMATCH',
              params: { annual: formatMoney(problem.annual), sum: formatMoney(problem.sum) }
            }
          : { key: 'reporting.budgetPage.problem.ANNUAL_REQUIRED', params: {} }
      );
    }
    this.problems.set(problems);
    if (problems.size > 0) {
      this.failure.set({ key: `reporting.budgetPage.marked.${plural(problems.size)}`, params: { count: problems.size } });
      return;
    }
    this.failure.set(null);
    this.saving.set(true);
    const lines = requestLines(this.rows().map((row) => this.gridLine(row)));
    try {
      const saved = await firstValueFrom(
        this.api.replaceBudgetSegmentLines({ path: { id: s.id }, header: { 'If-Match': `"${s.version}"` } }, { lines })
      );
      this.show(saved);
      this.toast.success('reporting.segments.saved');
    } catch (error) {
      await this.refused(toApiError(error));
    } finally {
      this.saving.set(false);
    }
  }

  private async refused(failure: ApiError): Promise<void> {
    if (failure.code === 'VERSION_CONFLICT') {
      await this.reload();
      this.conflict.set(true);
      return;
    }
    const params = this.paramsOf(failure);
    const accountId = typeof failure.params['accountId'] === 'string' ? (failure.params['accountId'] as string) : null;
    if (accountId) {
      const named = cellKey(
        accountId,
        (failure.params['costCenterId'] as string | undefined) ?? null,
        (failure.params['businessLineId'] as string | undefined) ?? null
      );
      const row =
        this.rows().find((candidate) => candidate.key === named) ?? this.rows().find((candidate) => candidate.accountId === accountId);
      if (row) this.mark(row.key, { key: errorKey(failure.code), params });
    }
    this.failure.set({ key: errorKey(failure.code), params });
  }

  /** The refusal's params as the text shows them: money, the month's name and the cell named (UC-REP-037 E4). */
  protected paramsOf = (failure: ApiError): Record<string, unknown> =>
    refusalParams(
      failure,
      (month) => this.translate.instant(`reporting.month.${month}`) as string,
      (accountId, costCenterId, businessLineId) => {
        const row = this.rows().find((candidate) => candidate.key === cellKey(accountId, costCenterId, businessLineId));
        const line = this.segment()?.lines.find(
          (candidate) =>
            candidate.account.id === accountId &&
            (candidate.costCenter?.id ?? null) === costCenterId &&
            (candidate.businessLine?.id ?? null) === businessLineId
        );
        if (row) return cellText(row, row.costCenter, row.businessLine, this.unassigned());
        return line ? cellText(line.account, line.costCenter, line.businessLine, this.unassigned()) : null;
      }
    );

  protected submit(s: BudgetSegmentResponse): Promise<void> {
    return this.run(
      {
        title: 'reporting.segments.confirm.submit.title',
        message: 'reporting.segments.confirm.submit.message',
        params: this.params(s),
        confirmLabel: 'reporting.segments.confirm.submit.confirm',
        icon: 'send',
        action: () => this.api.submitBudgetSegment({ path: { id: s.id }, header: { 'If-Match': `"${s.version}"` } })
      },
      'reporting.segments.done.submitted'
    );
  }

  protected approve(s: BudgetSegmentResponse): Promise<void> {
    return this.run(
      {
        title: 'reporting.segments.confirm.approve.title',
        message: 'reporting.segments.confirm.approve.message',
        params: this.params(s),
        confirmLabel: 'reporting.segments.confirm.approve.confirm',
        icon: 'verified',
        errorParams: this.paramsOf,
        action: () => this.api.approveBudgetSegment({ path: { id: s.id }, header: { 'If-Match': `"${s.version}"` } })
      },
      'reporting.segments.done.approved'
    );
  }

  protected reject(s: BudgetSegmentResponse): Promise<void> {
    return this.run(
      {
        title: 'reporting.segments.confirm.reject.title',
        message: 'reporting.segments.confirm.reject.message',
        params: this.params(s),
        tone: 'warn',
        warning: 'reporting.segments.confirm.reject.hint',
        confirmLabel: 'reporting.segments.confirm.reject.confirm',
        icon: 'cancel',
        reason: { label: 'reporting.segments.confirm.reject.reason', maxLength: SEGMENT_REJECT_LENGTH },
        action: (reason) =>
          this.api.rejectBudgetSegment({ path: { id: s.id }, header: { 'If-Match': `"${s.version}"` } }, { reason: reason.trim() })
      },
      'reporting.segments.done.rejected'
    );
  }

  protected discard(s: BudgetSegmentResponse): Promise<void> {
    return this.run(
      {
        title: 'reporting.segments.confirm.discard.title',
        message: 'reporting.segments.confirm.discard.message',
        params: this.params(s),
        tone: 'warn',
        confirmLabel: 'reporting.segments.confirm.discard.confirm',
        cancelLabel: 'reporting.segments.confirm.discard.keep',
        icon: 'block',
        action: () => this.api.discardBudgetSegment({ path: { id: s.id }, header: { 'If-Match': `"${s.version}"` } })
      },
      'reporting.segments.done.discarded'
    );
  }

  private async run(
    options: Omit<Parameters<ConfirmDialogService['confirm']>[0], 'action'> & {
      action: (reason: string) => Observable<BudgetSegmentResponse>;
    },
    done: string
  ): Promise<void> {
    const answer: { saved: BudgetSegmentResponse | null } = { saved: null };
    const confirmed = await firstValueFrom(
      this.confirm.confirm({
        ...options,
        action: async (reason) => {
          answer.saved = await firstValueFrom(options.action(reason));
        },
        refresh: () => this.reload()
      })
    );
    // After a success the confirmation has already read the page again.
    if (confirmed && answer.saved) this.toast.success(done, this.params(answer.saved));
    else await this.reload();
  }

  private params(s: BudgetSegmentResponse): Record<string, unknown> {
    return { year: s.year, number: s.number };
  }

  private async loadInForce(year: number): Promise<void> {
    if (this.inForceLoaded) return;
    this.inForceLoaded = true;
    try {
      const list = await firstValueFrom(this.api.listBudgetVersions({ query: { year } }));
      if (!list.inForce) return;
      const version: BudgetVersionResponse = await firstValueFrom(this.api.getBudgetVersion({ path: { id: list.inForce.id } }));
      this.inForce = new Map(
        version.lines.map((line) => [
          cellKey(line.account.id, line.costCenter?.id ?? null, line.businessLine?.id ?? null),
          { annual: line.annual, months: line.months }
        ])
      );
    } catch {
      this.inForce = new Map();
    }
  }

  private async loadDimensions(): Promise<void> {
    if (this.dimensions().centers.length + this.dimensions().lines.length > 0) return;
    if (!this.session.can('dimension.read')) {
      // A manager without `dimension.read` offers the business lines they manage (BR-REP-030); no cost centre ("Sin asignar").
      if (!this.session.can('budget.read')) return;
      try {
        const answer = await firstValueFrom(this.api.listBudgetLineManagers());
        const me = this.me();
        this.dimensions.set({
          centers: [],
          lines: answer.items.filter((item) => item.managers.some((manager) => manager.id === me)).map((item) => item.businessLine)
        });
      } catch {
        // The picker stays empty.
      }
      return;
    }
    const values = async (kind: 'cost-centers' | 'business-lines'): Promise<BudgetDimensionRef[]> => {
      try {
        const answer = await firstValueFrom(this.dim.listDimensionValues({ path: { kind }, query: { active: true, size: PAGE } }));
        return answer.items.map((item) => ({ id: item.id, code: item.code, name: item.name }));
      } catch {
        return [];
      }
    };
    const [centers, lines] = await Promise.all([values('cost-centers'), values('business-lines')]);
    this.dimensions.set({ centers, lines });
  }

  private async loadAccounts(): Promise<void> {
    if (!this.session.can('account.read')) {
      this.accounts.set([]);
      return;
    }
    try {
      const options: ComboOption[] = [];
      for (let page = 1; ; page++) {
        const answer = await firstValueFrom(this.coa.listAccounts({ query: { family: [...BUDGET_FAMILIES], page, size: PAGE } }));
        for (const account of answer.items) {
          if (budgetable(account)) options.push({ value: account.id, code: account.code, label: account.name });
        }
        if (!answer.page.hasNext) break;
      }
      this.accounts.set(options);
    } catch {
      this.accounts.set([]);
    }
  }

  private t(key: string, params?: Record<string, unknown>): string {
    return this.translate.instant(`reporting.${key}`, params) as string;
  }
}
