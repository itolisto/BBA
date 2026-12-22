import { ChangeDetectionStrategy, Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { MatIcon } from '@angular/material/icon';
import { Router } from '@angular/router';
import type { BudgetDimensionRef, BudgetLineAmounts, BudgetVersionResponse } from '@bba/api';
import { CoaApi } from '@bba/api/coa';
import { DimApi } from '@bba/api/dim';
import { RepApi } from '@bba/api/rep';
import { type ApiError, OriginNav, SessionStore, errorKey, toApiError } from '@bba/core';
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
  SwitchComponent,
  ReasonComponent,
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
  BUDGET_TONE,
  type BudgetGroup,
  GROUPS,
  type GridLine,
  type LineProblem,
  MAX_LINES,
  MONTHS,
  REJECT_REASON_LENGTH,
  budgetable,
  cellKey,
  groupOf,
  groupOfLine,
  lineProblem,
  lockedMonths,
  requestLines,
  sectionTotals,
  spread,
  sum
} from './budget-rules';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; version: BudgetVersionResponse };

/** One line of the grid, a cell (BR-REP-014): its account and dimensions, the controls of its annual amount and months, and the original's amounts (BR-REP-017). */
interface Row {
  /** `cellKey`: the account and its two optional dimensions. */
  readonly key: string;
  readonly accountId: string;
  readonly code: string;
  readonly name: string;
  /** Null is "Sin asignar". */
  readonly costCenter: BudgetDimensionRef | null;
  readonly businessLine: BudgetDimensionRef | null;
  readonly group: BudgetGroup;
  /** The account's own direction as the server answers it; null for a line added on screen until the save answers (UC-REP-011 A3). */
  readonly creditSide: boolean | null;
  readonly annual: FormControl<number | null>;
  readonly months: readonly FormControl<number | null>[];
  readonly original: BudgetLineAmounts | null;
}

/** A line's problem as said on its row: a key of the area and its params, the amounts already formatted. */
interface RowProblem {
  readonly key: string;
  readonly params: Record<string, unknown>;
}

const PAGE = 200;

/** The goal's bound, in cents (UC-REP-013, BR-REP-037). */
const MAX_GOAL = 3_000_000_000_000;

const dimensionOption = (value: BudgetDimensionRef): SelectOption => ({ value: value.id, label: `${value.code} · ${value.name}` });

/** The grid's order inside a group (the server's): account code, then cost centre, then business line, "Sin asignar" last. */
function compareRows(a: Row, b: Row): number {
  const empty = (x: BudgetDimensionRef | null, y: BudgetDimensionRef | null) =>
    x === null || y === null ? Number(x === null) - Number(y === null) : x.code.localeCompare(y.code);
  return a.code.localeCompare(b.code) || empty(a.costCenter, b.costCenter) || empty(a.businessLine, b.businessLine);
}
const MONTH_NUMBERS = Array.from({ length: MONTHS }, (_, index) => index + 1);

/**
 * A budget version's page (UC-REP-011): its header (year, number, status, the version it copies and why, who and when), the grid of
 * its lines (cells: account × cost centre × business line, "Sin asignar" when empty, BR-REP-014) by section of the income statement
 * (BR-FIN-004) or balance family with the annual amount, the twelve months, each section's totals and the
 * original's annual amount beside it when the version is not the original (BR-REP-017), its approval rounds (`bba-stepper`), CSV and
 * print. Its creator with `budget.prepare` edits a draft's grid and saves it whole (UC-REP-013): "Agregar cuenta" offers the active
 * budgetable posting accounts (BR-REP-014) with an optional cost centre and business line, "Repartir en partes iguales" spreads a line's annual amount (December
 * the rest), and a modification keeps the months whose period is closed (BR-REP-018). A line whose months do not add up to its annual
 * amount is marked and nothing is sent. "Enviar a aprobación" (UC-REP-014) and "Descartar" (UC-REP-023, also for `budget.approve`);
 * "Aprobar" and "Rechazar" with a reason (UC-REP-015, UC-REP-024) for `budget.approve`, shown disabled with the reason to the person
 * who submitted it (BR-APR-002).
 */
@Component({
  selector: 'bba-budget-version-page',
  imports: [
    SwitchComponent,
    ReasonComponent,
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
  templateUrl: './budget-version-page.html',
  styleUrl: './budget-version-page.scss'
})
export class BudgetVersionPage {
  readonly id = input.required<string>();

  private readonly api = inject(RepApi);
  private readonly coa = inject(CoaApi);
  private readonly dim = inject(DimApi);
  private readonly router = inject(Router);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  private readonly origin = inject(OriginNav);
  /** "Volver a Presupuestos" (UX-2): the page the person came from, or the year's list on a direct link. */
  protected readonly backOrigin = this.origin.back({
    url: '/reportes/presupuestos',
    label: this.translate.instant('reporting.budgets.title') as string
  });
  protected readonly session = inject(SessionStore);

  protected readonly months = MONTH_NUMBERS;
  protected readonly canPrepare = this.session.can('budget.prepare');
  protected readonly canApprove = this.session.can('budget.approve');
  /** UC-REP-046 needs `budget.read` (this page's) and `report.read`: the statement's link shows only with both. */
  protected readonly canStatement = this.session.can('budget.read') && this.session.can('report.read');
  /** The year's goal for the result before tax (BR-REP-037): set with the draft's lines, shown on any version. */
  protected readonly goalControl = new FormControl<number | null>(null);
  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly rows = signal<Row[]>([]);
  /** Bumped on every change of the grid, so the totals and the save button follow the controls. */
  private readonly edits = signal(0);
  protected readonly dirty = signal(false);
  protected readonly saving = signal(false);
  protected readonly problems = signal<ReadonlyMap<string, RowProblem>>(new Map());
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);
  protected readonly conflict = signal(false);
  /** The accounts "Agregar cuenta" may offer (BR-REP-014), read when the grid is editable. */
  private readonly accounts = signal<ComboOption[] | null>(null);
  protected readonly addControl = new FormControl<string | null>(null);
  /** The new line's optional dimensions: empty is "Sin asignar" (BR-REP-014). */
  protected readonly addCenter = new FormControl<string | null>(null);
  protected readonly addLine = new FormControl<string | null>(null);
  private readonly dimensions = signal<{ centers: BudgetDimensionRef[]; lines: BudgetDimensionRef[] }>({ centers: [], lines: [] });
  protected readonly centerOptions = computed<SelectOption[]>(() => this.dimensions().centers.map((value) => dimensionOption(value)));
  protected readonly lineOptions = computed<SelectOption[]>(() => this.dimensions().lines.map((value) => dimensionOption(value)));
  private generation = 0;
  /**
   * The version this one was copied from, read once for the comparison (UX-11, UX-64: two reads, no endpoint change). Null while it
   * loads, when the version is not a modification, or when it cannot be read.
   */
  protected readonly baseline = signal<{ number: number; lines: ReadonlyMap<string, BudgetLineAmounts> } | null>(null);
  /** "Solo cambios": on by default for a version waiting for its approval, where the approver decides on what changed. */
  protected readonly onlyChanges = new FormControl(true, { nonNullable: true });
  protected readonly onlyChangesOn = toSignal(this.onlyChanges.valueChanges, { initialValue: true });

  protected readonly version = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.version : null;
  });
  private readonly me = computed(() => this.session.me()?.user.id ?? null);
  /** UC-REP-013: only a draft's creator, with `budget.prepare`, changes its lines (BR-REP-016). */
  protected readonly editable = computed(() => {
    const v = this.version();
    return v !== null && v.status === 'BORRADOR' && this.canPrepare && v.createdBy.id === this.me();
  });
  /** The comparison shows on a version nobody edits now (the author edits the grid itself) that has a version to compare with. */
  protected readonly comparing = computed(() => !this.editable() && this.baseline() !== null);
  protected readonly modification = computed(() => !!this.version()?.basedOn);
  protected readonly locked = computed(() => {
    const v = this.version();
    return v ? lockedMonths(v.closedMonths, !!v.basedOn) : new Set<number>();
  });
  /** The original's column, when this version is not the original (BR-REP-017). */
  protected readonly showOriginal = computed(() => {
    const v = this.version();
    return !!v?.original && v.original.id !== v.id;
  });
  protected readonly openRound = computed(() => this.version()?.rounds.find((round) => round.status === 'OPEN') ?? null);
  /** BR-APR-002: whoever submitted the version cannot decide it; the buttons show disabled, with the reason in words. */
  protected readonly submittedByMe = computed(() => {
    const round = this.openRound();
    return round !== null && round.submittedBy === this.me();
  });
  protected readonly canDiscard = computed(() => {
    const v = this.version();
    return v?.status === 'BORRADOR' && (this.editable() || this.canApprove);
  });
  protected readonly sections = computed(() => {
    this.edits();
    const rows = this.rows();
    return GROUPS.map((section) => {
      const lines = rows.filter((row) => row.group === section).sort(compareRows);
      return {
        section,
        lines,
        totals: sectionTotals(
          section,
          lines.map((row) => ({ ...this.gridLine(row), creditSide: row.creditSide }))
        )
      };
    }).filter((group) => group.lines.length > 0);
  });
  /** An account may have several cells, so every account is offered; a cell already in the grid is refused when added. */
  protected readonly addOptions = computed(() => this.accounts() ?? []);
  protected readonly accountsLoaded = computed(() => this.accounts() !== null);

  protected readonly facts = computed<KeyValueItem[]>(() => {
    const v = this.version()!;
    const closed = v.basedOn ? v.closedMonths.map((month) => this.t(`monthShort.${month}`)).join(', ') : '';
    return [
      { label: this.t('budgets.year'), value: String(v.year) },
      { label: this.t('budgets.version'), value: String(v.number) },
      { label: this.t('budgets.basedOn'), value: v.basedOn ? this.t('budgets.versionNumber', { number: v.basedOn.number }) : null },
      { label: this.t('budgets.reason'), value: v.reason ?? null },
      {
        label: this.t('budgetPage.created'),
        value: this.t('budgetPage.createdBy', { name: v.createdBy.name ?? '—', at: formatInstant(v.createdAt) })
      },
      { label: this.t('budgetPage.approvedAt'), value: v.approvedAt ? formatInstant(v.approvedAt) : null },
      {
        label: this.t('budgets.original'),
        value: v.original ? this.t('budgets.versionNumber', { number: v.original.number }) : this.t('budgetPage.noOriginal')
      },
      ...(v.basedOn ? [{ label: this.t('budgetPage.closedMonths'), value: closed || this.t('budgetPage.noClosedMonths') }] : [])
    ];
  });

  protected readonly rounds = computed<StepperStep[]>(() =>
    (this.version()?.rounds ?? []).map((round) => ({
      label: this.t('budgetPage.round', { number: round.number }),
      state: round.status === 'OPEN' ? 'current' : round.status === 'APPROVED' ? 'done' : 'rejected',
      detail: round.closedAt
        ? this.t(`budgetPage.roundStatus.${round.status}`, { at: formatInstant(round.closedAt) })
        : this.t('budgetPage.waiting'),
      note: round.reason ?? null
    }))
  );

  protected readonly csv = computed(() => {
    const v = this.version();
    return v ? { path: `/api/v1/budget-versions/${v.id}`, query: {}, fileName: `presupuesto-${v.year}-v${v.number}` } : null;
  });

  constructor() {
    this.goalControl.valueChanges.subscribe(() => {
      this.dirty.set(true);
      this.conflict.set(false);
      this.failure.set(null);
    });
    effect(() => {
      this.id();
      untracked(() => void this.reload());
    });
  }

  protected tone() {
    const v = this.version();
    return v ? (BUDGET_TONE[v.status] ?? 'neutral') : 'neutral';
  }

  protected money(cents: number | null | undefined): string {
    return cents === null || cents === undefined ? '' : formatMoney(cents);
  }

  protected value(control: FormControl<number | null>): string {
    this.edits();
    return this.money(control.value);
  }

  /** UC-REP-046: this version's budgeted income statement. */
  protected openStatement(v: BudgetVersionResponse): void {
    void this.router.navigate(['/reportes/presupuesto-estado-de-resultados'], { queryParams: { anio: v.year, version: v.id } });
  }

  /** What a line held in the version it was copied from: null for a line that is new here. */
  protected before(row: Row): BudgetLineAmounts | null {
    return this.baseline()?.lines.get(row.key) ?? null;
  }

  /** Whether a line differs from the version it was copied from (a new line does). */
  protected lineChanged(row: Row): boolean {
    this.edits();
    const before = this.before(row);
    if (!before) return true;
    return (row.annual.value ?? 0) !== before.annual || MONTH_NUMBERS.some((month) => this.monthChanged(row, month));
  }

  protected monthChanged(row: Row, month: number): boolean {
    const before = this.before(row);
    return !!before && (row.months[month - 1].value ?? 0) !== (before.months[month - 1] ?? 0);
  }

  protected monthBefore(row: Row, month: number): string {
    return this.money(this.before(row)?.months[month - 1] ?? 0);
  }

  /** This line's annual amount less the compared version's; a new line is its whole amount. */
  protected annualDifference(row: Row): string {
    this.edits();
    const before = this.before(row);
    return this.money((row.annual.value ?? 0) - (before?.annual ?? 0));
  }

  /** The lines of [lines] to list: only the changed ones while "Solo cambios" is on and there is something to compare with. */
  protected visible(lines: readonly Row[]): readonly Row[] {
    return this.comparing() && this.onlyChangesOn() ? lines.filter((row) => this.lineChanged(row)) : lines;
  }

  /** Reads the version [version] was copied from, to compare with (UX-64). A refusal leaves the page without the comparison. */
  private async loadBaseline(version: BudgetVersionResponse): Promise<void> {
    this.baseline.set(null);
    if (!version.basedOn) return;
    const id = version.basedOn.id;
    const number = version.basedOn.number;
    const generation = this.generation;
    try {
      const base = await firstValueFrom(this.api.getBudgetVersion({ path: { id } }));
      if (generation !== this.generation) return;
      this.baseline.set({
        number,
        lines: new Map(
          base.lines.map((line) => [cellKey(line.account.id, line.costCenter?.id ?? null, line.businessLine?.id ?? null), line] as const)
        )
      });
    } catch {
      // Without the comparison the page is the page it was.
    }
  }

  protected back(): void {
    const v = this.version();
    void this.router.navigate(['/reportes/presupuestos'], v ? { queryParams: { anio: v.year } } : {});
  }

  protected async reload(): Promise<void> {
    const generation = ++this.generation;
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      const version = await firstValueFrom(this.api.getBudgetVersion({ path: { id: this.id() } }));
      if (generation === this.generation) this.show(version);
    } catch (error) {
      if (generation === this.generation) this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  /** Shows a version as stored: the grid is rebuilt from its lines and the user's unsaved changes are gone. */
  private show(version: BudgetVersionResponse): void {
    this.load.set({ state: 'ready', version });
    this.rows.set(
      version.lines.map((line) =>
        this.row(
          line.account.id,
          line.account.code,
          line.account.name,
          line.costCenter ?? null,
          line.businessLine ?? null,
          groupOfLine(line.account),
          line.account.creditSide,
          line.annual,
          line.months,
          line.original ?? null
        )
      )
    );
    this.goalControl.setValue(version.goal ?? null, { emitEvent: false });
    this.onlyChanges.setValue(version.status === 'EN_APROBACION', { emitEvent: true });
    void this.loadBaseline(version);
    this.problems.set(new Map());
    this.dirty.set(false);
    this.edits.update((n) => n + 1);
    if (this.editable() && this.accounts() === null) void this.loadAccounts();
    if (this.editable()) void this.loadDimensions();
  }

  private row(
    accountId: string,
    code: string,
    name: string,
    costCenter: BudgetDimensionRef | null,
    businessLine: BudgetDimensionRef | null,
    group: BudgetGroup,
    creditSide: boolean | null,
    annual: number | null,
    months: readonly (number | null)[],
    original: BudgetLineAmounts | null
  ): Row {
    const locked = this.locked();
    const row: Row = {
      key: cellKey(accountId, costCenter?.id ?? null, businessLine?.id ?? null),
      accountId,
      code,
      name,
      costCenter,
      businessLine,
      group,
      creditSide,
      annual: new FormControl<number | null>(annual),
      months: MONTH_NUMBERS.map((month) => new FormControl<number | null>(months[month - 1] ?? null)),
      original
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

  /** The months a line keeps in a modification (BR-REP-018): its amounts in the closed months. */
  private kept(row: Row): Map<number, number> {
    return new Map([...this.locked()].map((month) => [month, row.months[month - 1].value ?? 0]));
  }

  /** Whether a line carries an amount in a closed month of a modification, so it cannot be removed (BR-REP-018). */
  protected keepsClosedMonths(row: Row): boolean {
    return [...this.kept(row).values()].some((amount) => amount !== 0);
  }

  /** "Repartir en partes iguales" (BR-REP-014): the annual amount in twelve parts, December the rest; closed months kept. */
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

  /**
   * "Agregar cuenta": a new line (cell) on the account chosen and the optional cost centre and business line, empty; its months start
   * at 0 in a modification's closed months. A cell already in the grid is refused (BR-REP-014).
   */
  protected addAccount(): void {
    const id = this.addControl.value;
    const option = this.addOptions().find((candidate) => candidate.value === id);
    if (!option || this.rows().length >= MAX_LINES) return;
    const code = option.code ?? '';
    const center = this.dimensions().centers.find((value) => value.id === this.addCenter.value) ?? null;
    const line = this.dimensions().lines.find((value) => value.id === this.addLine.value) ?? null;
    const key = cellKey(option.value, center?.id ?? null, line?.id ?? null);
    if (this.rows().some((row) => row.key === key)) {
      this.failure.set({ key: errorKey('REP_BUDGET_CELL_DUPLICATE'), params: {} });
      return;
    }
    this.failure.set(null);
    const months = MONTH_NUMBERS.map((month) => (this.locked().has(month) ? 0 : null));
    this.rows.update((rows) => [
      ...rows,
      this.row(option.value, code, option.label, center, line, groupOf(code), null, null, months, null)
    ]);
    this.addControl.setValue(null);
    this.addCenter.setValue(null);
    this.addLine.setValue(null);
    this.dirty.set(true);
    this.edits.update((n) => n + 1);
  }

  private mark(key: string, problem: RowProblem): void {
    this.problems.set(new Map(this.problems()).set(key, problem));
  }

  private problemOf(problem: LineProblem): RowProblem {
    return problem.kind === 'MONTHS_MISMATCH'
      ? {
          key: 'reporting.budgetPage.problem.MONTHS_MISMATCH',
          params: { annual: formatMoney(problem.annual), sum: formatMoney(problem.sum) }
        }
      : { key: 'reporting.budgetPage.problem.ANNUAL_REQUIRED', params: {} };
  }

  /** "Guardar" (UC-REP-013): the whole grid, once no line is marked; the version on screen goes as `If-Match`. */
  protected async save(): Promise<void> {
    const v = this.version();
    if (!v || this.saving() || !this.dirty()) return;
    // A line with its annual amount and no open month typed gets its equal parts on screen first, so the grid shows what is saved;
    // in a modification its closed months stay as they are (BR-REP-018).
    for (const row of this.rows()) {
      const open = row.months.filter((_, index) => !this.locked().has(index + 1));
      if (row.annual.value !== null && open.every((control) => control.value === null)) {
        const months = spread(row.annual.value!, this.kept(row));
        months?.forEach((amount, index) => {
          if (!this.locked().has(index + 1)) row.months[index].setValue(amount);
        });
      }
    }
    const problems = new Map<string, RowProblem>();
    for (const row of this.rows()) {
      const problem = lineProblem(this.gridLine(row));
      if (problem) problems.set(row.key, this.problemOf(problem));
    }
    this.problems.set(problems);
    if (problems.size > 0) {
      this.failure.set({ key: `reporting.budgetPage.marked.${plural(problems.size)}`, params: { count: problems.size } });
      return;
    }
    const goal = this.goalControl.value;
    if (goal !== null && Math.abs(goal) > MAX_GOAL) {
      this.failure.set({ key: 'reporting.budgetPage.goalRange', params: { max: formatMoney(MAX_GOAL) } });
      return;
    }
    this.failure.set(null);
    this.saving.set(true);
    const lines = requestLines(this.rows().map((row) => this.gridLine(row)));
    try {
      const saved = await firstValueFrom(
        this.api.replaceBudgetLines({ path: { id: v.id }, header: { 'If-Match': `"${v.version}"` } }, { lines, goal })
      );
      this.show(saved);
      this.toast.success('reporting.budgetPage.saved');
    } catch (error) {
      await this.refused(toApiError(error));
    } finally {
      this.saving.set(false);
    }
  }

  /** A refused save: a stale version reloads what is stored and says so; a refusal naming an account marks its line. */
  private async refused(failure: ApiError): Promise<void> {
    if (failure.code === 'VERSION_CONFLICT') {
      await this.reload();
      this.conflict.set(true);
      return;
    }
    const params: Record<string, unknown> = { ...failure.params };
    for (const amount of ['annual', 'sum'] as const) {
      if (typeof params[amount] === 'number') params[amount] = formatMoney(params[amount] as number);
    }
    if (typeof params['month'] === 'number') params['month'] = this.t(`month.${params['month']}`);
    const accountId = typeof params['accountId'] === 'string' ? (params['accountId'] as string) : null;
    if (accountId) {
      // The cell the server names, or the first line of the account it names (a refusal of an account alone).
      const named = cellKey(
        accountId,
        (params['costCenterId'] as string | undefined) ?? null,
        (params['businessLineId'] as string | undefined) ?? null
      );
      const row =
        this.rows().find((candidate) => candidate.key === named) ?? this.rows().find((candidate) => candidate.accountId === accountId);
      if (row) this.mark(row.key, { key: errorKey(failure.code), params });
    }
    this.failure.set({ key: errorKey(failure.code), params });
  }

  /** UC-REP-014: the saved draft goes to approval; its lines are then fixed until a decision. */
  protected submit(v: BudgetVersionResponse): Promise<void> {
    return this.run(
      {
        title: 'reporting.budgetPage.confirm.submit.title',
        message: 'reporting.budgetPage.confirm.submit.message',
        params: this.params(v),
        confirmLabel: 'reporting.budgetPage.confirm.submit.confirm',
        icon: 'send',
        action: () => this.api.submitBudgetVersion({ path: { id: v.id }, header: { 'If-Match': `"${v.version}"` } })
      },
      'reporting.budgetPage.done.submitted'
    );
  }

  /** UC-REP-015: the version becomes the year's version in force and replaces the one it copied. */
  protected approve(v: BudgetVersionResponse): Promise<void> {
    return this.run(
      {
        title: 'reporting.budgetPage.confirm.approve.title',
        message: v.basedOn ? 'reporting.budgetPage.confirm.approve.replaces' : 'reporting.budgetPage.confirm.approve.message',
        params: { ...this.params(v), basedOn: v.basedOn?.number ?? '' },
        confirmLabel: 'reporting.budgetPage.confirm.approve.confirm',
        icon: 'verified',
        action: () => this.api.approveBudgetVersion({ path: { id: v.id }, header: { 'If-Match': `"${v.version}"` } })
      },
      'reporting.budgetPage.done.approved'
    );
  }

  /** UC-REP-024: back to its creator as a draft, with the reason. */
  protected reject(v: BudgetVersionResponse): Promise<void> {
    return this.run(
      {
        title: 'reporting.budgetPage.confirm.reject.title',
        message: 'reporting.budgetPage.confirm.reject.message',
        params: this.params(v),
        tone: 'warn',
        warning: 'reporting.budgetPage.confirm.reject.hint',
        confirmLabel: 'reporting.budgetPage.confirm.reject.confirm',
        icon: 'cancel',
        reason: { label: 'reporting.budgetPage.confirm.reject.reason', maxLength: REJECT_REASON_LENGTH },
        action: (reason) =>
          this.api.rejectBudgetVersion({ path: { id: v.id }, header: { 'If-Match': `"${v.version}"` } }, { reason: reason.trim() })
      },
      'reporting.budgetPage.done.rejected'
    );
  }

  /** UC-REP-023: the draft is set aside for good and the year is free for another version. */
  protected discard(v: BudgetVersionResponse): Promise<void> {
    return this.run(
      {
        title: 'reporting.budgetPage.confirm.discard.title',
        message: 'reporting.budgetPage.confirm.discard.message',
        params: this.params(v),
        tone: 'warn',
        confirmLabel: 'reporting.budgetPage.confirm.discard.confirm',
        cancelLabel: 'reporting.budgetPage.confirm.discard.keep',
        icon: 'block',
        action: () => this.api.discardBudgetVersion({ path: { id: v.id }, header: { 'If-Match': `"${v.version}"` } })
      },
      'reporting.budgetPage.done.discarded'
    );
  }

  /** Confirms and runs an action: a refusal is said in the dialog; afterwards the page shows what is stored now. */
  private async run(
    options: Omit<Parameters<ConfirmDialogService['confirm']>[0], 'action'> & {
      action: (reason: string) => Observable<BudgetVersionResponse>;
    },
    done: string
  ): Promise<void> {
    const answer: { saved: BudgetVersionResponse | null } = { saved: null };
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

  private params(v: BudgetVersionResponse): Record<string, unknown> {
    return { year: v.year, number: v.number };
  }

  /** The active cost centres and business lines a new line may name; without `dimension.read` the pickers stay empty ("Sin asignar"). */
  private async loadDimensions(): Promise<void> {
    if (!this.session.can('dimension.read') || this.dimensions().centers.length + this.dimensions().lines.length > 0) return;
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

  /** The accounts a new line may name (BR-REP-014): read page by page, then filtered; without `account.read` the picker is empty. */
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
