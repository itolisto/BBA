import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import type { BudgetVersionListResponse, BudgetVersionResponse } from '@bba/api';
import { RepApi } from '@bba/api/rep';
import { type ApiError, IdempotencyKey, SessionStore, errorKey, toApiError, OriginNav } from '@bba/core';
import {
  ReasonComponent,
  ButtonComponent,
  ConfirmDialogService,
  EmptyStateComponent,
  ErrorStateComponent,
  FiltersBarComponent,
  PageHeaderComponent,
  type SelectOption,
  SelectComponent,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  ToastService,
  formatCount,
  formatInstant,
  todayInGuatemala,
  InfoTipComponent
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import {
  BUDGET_STATUSES,
  BUDGET_TONE,
  type BudgetStatus,
  REASON_LENGTH,
  inTheWorks,
  workableYear,
  yearChoices,
  yearOf
} from './budget-rules';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; answer: BudgetVersionListResponse };

/**
 * "Presupuestos" (UC-REP-010): a fiscal year's budget versions, newest first, with the version in force and the original (BR-REP-017),
 * the year and a status in the URL (`?anio=2027&estado=EN_APROBACION`). With a status and no year (the link of "Por atender",
 * UC-REP-004) it opens the current year, or the next one when only the next has a version in that state. "Nuevo presupuesto" (no
 * version in force) or "Modificar presupuesto" (one in force, with a reason) for `budget.prepare`, while the year is the current or
 * the next one and has no version in the works (UC-REP-012, BR-REP-015). A row opens its version (UC-REP-011).
 */
@Component({
  selector: 'bba-budgets-page',
  imports: [
    ReasonComponent,
    InfoTipComponent,
    RouterLink,
    PageHeaderComponent,
    ButtonComponent,
    FiltersBarComponent,
    SelectComponent,
    TableComponent,
    StatusTagComponent,
    SpinnerComponent,
    ErrorStateComponent,
    EmptyStateComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-page-header [title]="'reporting.budgets.title' | translate" [subtitle]="'reporting.budgets.subtitle' | translate">
      <div actions>
        @if (canStatement) {
          <!-- UC-REP-046: the year's budget as an income statement, with the annual goal. -->
          <bba-button
            variant="outlined"
            icon="request_quote"
            data-testid="open-statement"
            [label]="'reporting.budgets.statement' | translate"
            (clicked)="openStatement()"
          />
        }
        @if (canCreate()) {
          @if (inForce()) {
            <bba-button
              variant="filled"
              icon="edit"
              data-testid="modify-budget"
              [label]="'reporting.budgets.modify' | translate"
              [loading]="creating()"
              (clicked)="modify()"
            />
          } @else {
            <bba-button
              variant="filled"
              icon="add"
              data-testid="new-budget"
              [label]="'reporting.budgets.new' | translate"
              [loading]="creating()"
              (clicked)="create()"
            />
          }
        }
      </div>
    </bba-page-header>

    <bba-filters-bar [active]="statusFilter() !== null" (clear)="clearStatus()">
      <bba-select
        class="year"
        data-testid="year"
        [label]="'reporting.budgets.year' | translate"
        [control]="yearControl"
        [options]="years"
      />
      <bba-select
        class="status"
        data-testid="status-filter"
        [label]="'reporting.budgets.status' | translate"
        [control]="statusControl"
        [options]="statusOptions"
        [emptyLabel]="'reporting.budgets.allStatuses' | translate"
      />
    </bba-filters-bar>

    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'reporting.budgets.loading' | translate" />
      }
      @case ('error') {
        <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
      }
      @default {
        @if (answer(); as a) {
          <p class="text-secondary how" data-testid="budget-how">
            {{ 'reporting.budgets.tips.how' | translate }}
            <bba-info-tip text="reporting.budgets.tips.glossary" [topic]="'reporting.budgets.title' | translate" />
          </p>
          <dl class="summary" data-testid="budget-summary">
            @if (a.inForce; as inForce) {
              <div>
                <dt>{{ 'reporting.budgets.inForce' | translate }}</dt>
                <dd data-testid="in-force">
                  <a class="link" [state]="origin.from()" [routerLink]="['/reportes/presupuestos', inForce.id]">{{
                    'reporting.budgets.versionNumber' | translate: { number: inForce.number }
                  }}</a>
                </dd>
              </div>
              @if (a.original && a.original.id !== inForce.id) {
                <div>
                  <dt>{{ 'reporting.budgets.original' | translate }}</dt>
                  <dd data-testid="original">
                    <a class="link" [state]="origin.from()" [routerLink]="['/reportes/presupuestos', a.original.id]">{{
                      'reporting.budgets.versionNumber' | translate: { number: a.original.number }
                    }}</a>
                  </dd>
                </div>
              }
            } @else {
              <div>
                <dt>{{ 'reporting.budgets.inForce' | translate }}</dt>
                <dd data-testid="no-budget">{{ 'reporting.budgets.none' | translate: { year: a.year } }}</dd>
              </div>
            }
          </dl>

          @if (a.items.length === 0) {
            <bba-empty-state
              icon="savings"
              [title]="'reporting.budgets.emptyTitle' | translate: { year: a.year }"
              [body]="(canPrepare && workable() ? 'reporting.budgets.emptyBodyPrepare' : 'reporting.budgets.emptyBody') | translate"
            />
          } @else if (rows().length === 0) {
            <bba-empty-state variant="filtered" (clearFilters)="clearStatus()" />
          } @else {
            <bba-table
              [stickyFirstColumn]="true"
              data-testid="budget-versions"
              [label]="'reporting.budgets.tableLabel' | translate: { year: a.year }"
            >
              <thead>
                <tr>
                  <th scope="col">{{ 'reporting.budgets.version' | translate }}</th>
                  <th scope="col">{{ 'reporting.budgets.status' | translate }}</th>
                  <th scope="col" class="hide-xs">{{ 'reporting.budgets.basedOn' | translate }}</th>
                  <th scope="col" class="hide-xs">{{ 'reporting.budgets.reason' | translate }}</th>
                  <th scope="col" class="hide-xs">{{ 'reporting.budgets.createdBy' | translate }}</th>
                  <th scope="col">{{ 'reporting.budgets.createdAt' | translate }}</th>
                  <th scope="col" class="num">{{ 'reporting.budgets.lines' | translate }}</th>
                </tr>
              </thead>
              <tbody>
                @for (item of rows(); track item.id) {
                  <tr data-testid="budget-version" [attr.data-number]="item.number" [attr.data-status]="item.status">
                    <th scope="row" class="cell-nowrap">
                      <a class="link" [state]="origin.from()" [routerLink]="['/reportes/presupuestos', item.id]">{{
                        'reporting.budgets.versionNumber' | translate: { number: item.number }
                      }}</a>
                    </th>
                    <td>
                      <bba-status-tag [tone]="tone(item.status)" [label]="'reporting.budgetStatus.' + item.status | translate" />
                      @if (item.barred; as bar) {
                        <bba-reason class="barred" data-testid="barred" [text]="'reporting.barred.' + bar.role" />
                      }
                    </td>
                    <td class="hide-xs">
                      {{ item.basedOn ? ('reporting.budgets.versionNumber' | translate: { number: item.basedOn.number }) : '—' }}
                    </td>
                    <td class="hide-xs reason">{{ item.reason ?? '—' }}</td>
                    <td class="hide-xs">{{ item.createdBy.name ?? '—' }}</td>
                    <td class="cell-nowrap">{{ instant(item.createdAt) }}</td>
                    <td class="num">{{ count(item.lineCount) }}</td>
                  </tr>
                }
              </tbody>
            </bba-table>
          }
        }
      }
    }
  `,
  styles: `
    @use 'breakpoints' as bp;
    :host {
      display: flex;
      flex-direction: column;
      gap: var(--space-4);
    }
    .year {
      flex: 0 0 9rem;
    }
    .status {
      flex: 0 0 14rem;
      @include bp.down(xs) {
        flex: 1 1 100%;
      }
    }
    .summary {
      display: flex;
      flex-wrap: wrap;
      gap: var(--space-2) var(--space-5);
      margin: 0;
    }
    .summary div {
      display: flex;
      gap: var(--space-2);
      align-items: baseline;
    }
    .summary dt {
      color: var(--text-secondary);
      font-size: var(--font-size-caption);
    }
    .summary dd {
      margin: 0;
      font-weight: var(--font-weight-semibold);
    }
    .reason {
      overflow-wrap: anywhere;
    }
  `
})
export class BudgetsPage implements OnInit {
  protected readonly origin = inject(OriginNav);
  readonly anio = input<string | undefined>();
  readonly estado = input<string | undefined>();

  private readonly api = inject(RepApi);
  private readonly router = inject(Router);
  private readonly destroy = inject(DestroyRef);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  protected readonly session = inject(SessionStore);

  private readonly today = todayInGuatemala();
  protected readonly canPrepare = this.session.can('budget.prepare');
  /** UC-REP-046 needs `budget.read` (this page's) and `report.read`. */
  protected readonly canStatement = this.session.can('budget.read') && this.session.can('report.read');
  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly creating = signal(false);
  private readonly createKey = new IdempotencyKey();
  private generation = 0;

  protected readonly years: SelectOption[] = yearChoices(this.today).map((year) => ({ value: String(year), label: String(year) }));
  protected readonly yearControl = new FormControl<string | null>(null);
  protected readonly statusControl = new FormControl<string | null>(null);
  protected readonly statusOptions: SelectOption[] = BUDGET_STATUSES.map((value) => ({
    value,
    label: this.translate.instant(`reporting.budgetStatus.${value}`) as string
  }));

  protected readonly statusFilter = computed(() =>
    (BUDGET_STATUSES as readonly string[]).includes(this.estado() ?? '') ? (this.estado() as BudgetStatus) : null
  );
  protected readonly answer = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.answer : null;
  });
  protected readonly inForce = computed(() => this.answer()?.inForce ?? null);
  protected readonly rows = computed(() => {
    const status = this.statusFilter();
    return (this.answer()?.items ?? []).filter((item) => status === null || item.status === status);
  });
  protected readonly workable = computed(() => {
    const answer = this.answer();
    return answer !== null && workableYear(answer.year, this.today);
  });
  /** UC-REP-010 step 5: for `budget.prepare`, in the current or the next year, while no version is in the works (BR-REP-015). */
  protected readonly canCreate = computed(() => {
    const answer = this.answer();
    return this.canPrepare && answer !== null && this.workable() && !inTheWorks(answer.items);
  });

  constructor() {
    effect(() => {
      this.anio();
      this.statusFilter();
      untracked(() => void this.reload());
    });
  }

  ngOnInit(): void {
    this.statusControl.setValue(this.statusFilter(), { emitEvent: false });
    this.yearControl.setValue(this.anio() && /^\d{4}$/.test(this.anio()!) ? this.anio()! : String(yearOf(undefined, this.today)), {
      emitEvent: false
    });
    this.yearControl.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((year) => this.navigate({ anio: year }));
    this.statusControl.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((status) => this.navigate({ estado: status }));
  }

  protected tone(status: BudgetStatus) {
    return BUDGET_TONE[status] ?? 'neutral';
  }

  protected instant(iso: string): string {
    return formatInstant(iso);
  }

  protected count(value: number): string {
    return formatCount(value);
  }

  /** "Estado de resultados" (UC-REP-046): the year on screen, with its version in force. */
  protected openStatement(): void {
    const year = this.answer()?.year ?? yearOf(this.anio(), this.today);
    void this.router.navigate(['/reportes/presupuesto-estado-de-resultados'], { queryParams: { anio: year } });
  }

  protected clearStatus(): void {
    this.statusControl.setValue(null, { emitEvent: false });
    this.navigate({ estado: null });
  }

  private navigate(params: Record<string, string | null>): void {
    void this.router.navigate([], { queryParams: params, queryParamsHandling: 'merge' });
  }

  protected async reload(): Promise<void> {
    const generation = ++this.generation;
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    const asked = this.anio();
    const current = yearOf(undefined, this.today);
    try {
      let answer = await firstValueFrom(this.api.listBudgetVersions({ query: { year: yearOf(asked, this.today) } }));
      // UC-REP-004's link names a status and no year: the current year, or the next one when only the next has one in that state.
      const status = this.statusFilter();
      if (!/^\d{4}$/.test(asked ?? '') && status && !answer.items.some((item) => item.status === status)) {
        const next = await firstValueFrom(this.api.listBudgetVersions({ query: { year: current + 1 } }));
        if (next.items.some((item) => item.status === status)) answer = next;
      }
      if (generation !== this.generation) return;
      this.yearControl.setValue(String(answer.year), { emitEvent: false });
      this.load.set({ state: 'ready', answer });
    } catch (error) {
      if (generation === this.generation) this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  /** "Nuevo presupuesto" (UC-REP-012): the year's first version, empty; the version's page opens to fill it. */
  protected async create(): Promise<void> {
    const answer = this.answer();
    if (!answer || this.creating()) return;
    this.creating.set(true);
    try {
      const created = await firstValueFrom(
        this.api.createBudgetVersion({ header: { 'Idempotency-Key': this.createKey.current() } }, { year: answer.year })
      );
      this.createKey.renew();
      await this.opened(created);
    } catch (error) {
      const failure = toApiError(error);
      this.toast.error(errorKey(failure.code), failure.params);
      await this.reload();
    } finally {
      this.creating.set(false);
    }
  }

  /** "Modificar presupuesto" (UC-REP-012 A1): a copy of the version in force, with the reason for the change. */
  protected async modify(): Promise<void> {
    const answer = this.answer();
    const inForce = answer?.inForce;
    if (!answer || !inForce) return;
    const result: { created: BudgetVersionResponse | null } = { created: null };
    const done = await firstValueFrom(
      this.confirm.confirm({
        title: 'reporting.budgets.confirmModify.title',
        message: 'reporting.budgets.confirmModify.message',
        params: { year: answer.year, number: inForce.number },
        confirmLabel: 'reporting.budgets.confirmModify.confirm',
        icon: 'edit',
        reason: { label: 'reporting.budgets.confirmModify.reason', maxLength: REASON_LENGTH, singleLine: true },
        action: async (reason) => {
          result.created = await firstValueFrom(
            this.api.createBudgetVersion(
              { header: { 'Idempotency-Key': this.createKey.current() } },
              { year: answer.year, reason: reason.trim() }
            )
          );
          this.createKey.renew();
        },
        // The confirmation stays until the new version's page shows.
        refresh: () => this.opened(result.created!)
      })
    );
    if (!done) await this.reload();
  }

  private async opened(created: BudgetVersionResponse): Promise<void> {
    this.toast.success('reporting.budgets.created', { year: created.year, number: created.number });
    await this.router.navigate(['/reportes/presupuestos', created.id]);
  }
}
