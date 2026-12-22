import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl, Validators } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import type { BudgetSegmentListResponse, BudgetVersionListResponse } from '@bba/api';
import { RepApi } from '@bba/api/rep';
import { type ApiError, IdempotencyKey, SessionStore, errorKey, toApiError, OriginNav } from '@bba/core';
import {
  ButtonComponent,
  CardComponent,
  EmptyStateComponent,
  ErrorStateComponent,
  FieldComponent,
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
  ReasonComponent
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { workableYear, yearChoices, yearOf } from './budget-rules';
import {
  SCOPE_LENGTH,
  SEGMENT_KINDS,
  SEGMENT_STATUSES,
  SEGMENT_TONE,
  type SegmentKind,
  type SegmentStatus,
  segmentRoute
} from './budget-segment-rules';

type Load =
  | { state: 'loading' }
  | { state: 'error'; error: ApiError }
  | { state: 'ready'; segments: BudgetSegmentListResponse; versions: BudgetVersionListResponse | null };

/**
 * The year's budget segments (UC-REP-032): "Aprobación" (`mode` `approval`, V270's approval slot: the segments and the whole versions
 * waiting for a decision, the segments in approval first) and "Ampliaciones o disminuciones" (`mode` `revisions`: the year's segments
 * and "Nuevo segmento" for who prepares one, UC-REP-034). The year and a status are in the URL (`?anio=2027&estado=EN_APROBACION`);
 * a row opens the segment (UC-REP-033). A person sees the segments they created, saved or manage; a holder of `budget.read` sees all
 * (BR-REP-030).
 */
@Component({
  selector: 'bba-budget-segments-page',
  imports: [
    ReasonComponent,
    RouterLink,
    PageHeaderComponent,
    FiltersBarComponent,
    SelectComponent,
    CardComponent,
    FieldComponent,
    ButtonComponent,
    TableComponent,
    StatusTagComponent,
    SpinnerComponent,
    ErrorStateComponent,
    EmptyStateComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-page-header
      [title]="'reporting.segments.title.' + mode() | translate"
      [subtitle]="'reporting.segments.subtitle.' + mode() | translate"
    />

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

    @if (mode() === 'revisions' && canPrepare && workable()) {
      <bba-card [heading]="'reporting.segments.new.heading' | translate">
        <form class="new" (submit)="$event.preventDefault(); create()">
          <bba-select
            class="kind"
            data-testid="segment-kind"
            [label]="'reporting.segments.kind' | translate"
            [control]="kindControl"
            [options]="kindOptions"
            [hint]="'reporting.segments.kindHint.' + (kindControl.value ?? 'AJUSTE') | translate"
          />
          <bba-field
            class="scope"
            data-testid="segment-scope"
            [label]="'reporting.segments.scope' | translate"
            [hint]="'reporting.segments.scopeHint' | translate"
            [control]="scopeControl"
            [maxLength]="scopeLength"
          />
          <bba-button
            type="submit"
            variant="filled"
            icon="add"
            data-testid="new-segment"
            [label]="'reporting.segments.new.button' | translate"
            [loading]="creating()"
            [disabled]="scopeControl.invalid || creating()"
          />
        </form>
        <bba-reason [text]="scopeControl.invalid ? 'reporting.segments.needScope' : null" />
        @if (failure(); as failed) {
          <div class="form-error" role="alert" data-testid="form-error">{{ failed.key | translate: failed.params }}</div>
        }
      </bba-card>
    }

    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'reporting.segments.loading' | translate" />
      }
      @case ('error') {
        <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
      }
      @default {
        @if (mode() === 'approval' && versionsInApproval().length > 0) {
          <!-- REP-13: what waits for a decision comes first, whatever its kind: the complete versions, then the segments. -->
          <bba-card [heading]="('reporting.segments.versionsInApproval' | translate) + ' (' + versionsInApproval().length + ')'">
            <ul class="versions" data-testid="versions-in-approval">
              @for (version of versionsInApproval(); track version.id) {
                <li>
                  <a class="link" [state]="origin.from()" [routerLink]="['/reportes/presupuestos', version.id]">{{
                    'reporting.budgets.versionNumber' | translate: { number: version.number }
                  }}</a>
                  <span class="text-secondary">{{ version.reason ?? '' }}</span>
                </li>
              }
            </ul>
          </bba-card>
        }
        @if (segments(); as all) {
          @if (all.items.length === 0 && mode() === 'approval') {
            @if (versionsInApproval().length === 0) {
              <bba-empty-state
                icon="task_alt"
                data-testid="nothing-waits"
                [title]="'reporting.segments.nothingWaitsTitle' | translate: { year: all.year }"
                [body]="'reporting.segments.nothingWaitsBody' | translate"
              />
            }
          } @else if (all.items.length === 0) {
            <bba-empty-state
              icon="account_tree"
              [title]="'reporting.segments.emptyTitle' | translate: { year: all.year }"
              [body]="'reporting.segments.emptyBody.' + mode() | translate"
            />
          } @else if (rows().length === 0) {
            <bba-empty-state variant="filtered" (clearFilters)="clearStatus()" />
          } @else {
            <bba-table
              [stickyFirstColumn]="true"
              data-testid="budget-segments"
              [label]="'reporting.segments.tableLabel' | translate: { year: all.year }"
            >
              <thead>
                <tr>
                  <th scope="col">{{ 'reporting.segments.number' | translate }}</th>
                  <th scope="col">{{ 'reporting.segments.kind' | translate }}</th>
                  <th scope="col">{{ 'reporting.budgets.status' | translate }}</th>
                  <th scope="col" class="scope-col">{{ 'reporting.segments.scope' | translate }}</th>
                  <th scope="col" class="hide-xs">{{ 'reporting.budgets.createdBy' | translate }}</th>
                  <th scope="col">{{ 'reporting.budgets.createdAt' | translate }}</th>
                  <th scope="col" class="num">{{ 'reporting.segments.cells' | translate }}</th>
                </tr>
              </thead>
              <tbody>
                @for (item of rows(); track item.id) {
                  <tr data-testid="budget-segment" [attr.data-number]="item.number" [attr.data-status]="item.status">
                    <th scope="row" class="cell-nowrap">
                      <a class="link" [state]="origin.from()" [routerLink]="route(item.id)">{{
                        'reporting.segments.segmentNumber' | translate: { number: item.number }
                      }}</a>
                    </th>
                    <td>{{ 'reporting.segments.kindName.' + item.kind | translate }}</td>
                    <td><bba-status-tag [tone]="tone(item.status)" [label]="'reporting.segments.status.' + item.status | translate" /></td>
                    <td class="scope-col">{{ item.scope }}</td>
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
    .new {
      display: flex;
      flex-wrap: wrap;
      align-items: flex-start;
      gap: var(--space-3);
    }
    .kind {
      flex: 0 0 22rem;
    }
    .scope {
      flex: 1 1 24rem;
    }
    .scope-col {
      overflow-wrap: anywhere;
    }
    .versions {
      margin: 0;
      padding: 0;
      list-style: none;
      display: flex;
      flex-direction: column;
      gap: var(--space-2);
    }
    .versions li {
      display: flex;
      gap: var(--space-3);
      align-items: baseline;
    }
  `
})
export class BudgetSegmentsPage implements OnInit {
  protected readonly origin = inject(OriginNav);
  /** From the route's data: which of the two screens this is. */
  readonly mode = input<'approval' | 'revisions'>('revisions');
  readonly anio = input<string | undefined>();
  readonly estado = input<string | undefined>();

  private readonly api = inject(RepApi);
  private readonly router = inject(Router);
  private readonly destroy = inject(DestroyRef);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  protected readonly session = inject(SessionStore);

  private readonly today = todayInGuatemala();
  protected readonly canPrepare = this.session.can('budget_segment.prepare') || this.session.can('budget.prepare');
  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly creating = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);
  private readonly createKey = new IdempotencyKey();
  private generation = 0;
  protected readonly scopeLength = SCOPE_LENGTH;

  protected readonly years: SelectOption[] = yearChoices(this.today).map((year) => ({ value: String(year), label: String(year) }));
  protected readonly yearControl = new FormControl<string | null>(null);
  protected readonly statusControl = new FormControl<string | null>(null);
  protected readonly statusOptions: SelectOption[] = SEGMENT_STATUSES.map((value) => ({
    value,
    label: this.translate.instant(`reporting.segments.status.${value}`) as string
  }));
  protected readonly kindOptions: SelectOption[] = SEGMENT_KINDS.map((value) => ({
    value,
    label: this.translate.instant(`reporting.segments.kindName.${value}`) as string
  }));
  protected readonly kindControl = new FormControl<SegmentKind | null>('AJUSTE');
  protected readonly scopeControl = new FormControl('', {
    nonNullable: true,
    validators: [Validators.required, Validators.maxLength(SCOPE_LENGTH), Validators.pattern(/\S/)]
  });

  /**
   * The status shown: the one in the URL; with none at all, "Aprobación" opens on the segments waiting for a decision; `TODOS`
   * (what clearing the filter writes there) shows every status.
   */
  protected readonly statusFilter = computed(() => {
    const asked = this.estado();
    if ((SEGMENT_STATUSES as readonly string[]).includes(asked ?? '')) return asked as SegmentStatus;
    return asked === undefined && this.mode() === 'approval' ? ('EN_APROBACION' as SegmentStatus) : null;
  });
  protected readonly segments = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.segments : null;
  });
  protected readonly versionsInApproval = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? (load.versions?.items ?? []).filter((item) => item.status === 'EN_APROBACION') : [];
  });
  protected readonly rows = computed(() => {
    const status = this.statusFilter();
    return (this.segments()?.items ?? []).filter((item) => status === null || item.status === status);
  });
  protected readonly workable = computed(() => {
    const answer = this.segments();
    return answer !== null && workableYear(answer.year, this.today);
  });

  constructor() {
    effect(() => {
      this.anio();
      this.mode();
      untracked(() => void this.reload());
    });
  }

  ngOnInit(): void {
    this.statusControl.setValue(this.statusFilter(), { emitEvent: false });
    this.yearControl.setValue(this.anio() && /^\d{4}$/.test(this.anio()!) ? this.anio()! : String(yearOf(undefined, this.today)), {
      emitEvent: false
    });
    this.yearControl.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((year) => this.navigate({ anio: year }));
    this.statusControl.valueChanges
      .pipe(takeUntilDestroyed(this.destroy))
      .subscribe((status) => this.navigate({ estado: status ?? this.noStatus() }));
  }

  protected tone(status: SegmentStatus) {
    return SEGMENT_TONE[status] ?? 'neutral';
  }

  protected route(id: string): string[] {
    return segmentRoute(id);
  }

  protected instant(iso: string): string {
    return formatInstant(iso);
  }

  protected count(value: number): string {
    return formatCount(value);
  }

  protected clearStatus(): void {
    this.statusControl.setValue(null, { emitEvent: false });
    this.navigate({ estado: this.noStatus() });
  }

  /** What the URL says for "every status": nothing, except in "Aprobación", where nothing means the open ones. */
  private noStatus(): string | null {
    return this.mode() === 'approval' ? 'TODOS' : null;
  }

  private navigate(params: Record<string, string | null>): void {
    void this.router.navigate([], { queryParams: params, queryParamsHandling: 'merge' });
  }

  protected async reload(): Promise<void> {
    const generation = ++this.generation;
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    let year = yearOf(this.anio(), this.today);
    try {
      let segments = await firstValueFrom(this.api.listBudgetSegments({ query: { year } }));
      // The link of "Por atender" (UC-REP-004) names no year, and a segment may wait in any year the budget works in: with a status
      // asked and none in the current year, the nearest year that has one (the next ones first, then the earlier).
      // Only when the URL names the status (the tray link): a plain open of "Aprobación" stays in the current year.
      const status = this.statusFilter();
      const named = (SEGMENT_STATUSES as readonly string[]).includes(this.estado() ?? '');
      if (!/^\d{4}$/.test(this.anio() ?? '') && named && status && !segments.items.some((item) => item.status === status)) {
        const current = year;
        for (const next of [1, 2, 3, 4, 5, -1, -2, -3].map((delta) => current + delta)) {
          const other = await firstValueFrom(this.api.listBudgetSegments({ query: { year: next } }));
          if (other.items.some((item) => item.status === status)) {
            segments = other;
            year = next;
            break;
          }
        }
      }
      this.yearControl.setValue(String(year), { emitEvent: false });
      // The whole versions waiting for a decision are those of "Aprobación"; a reader of the budget sees them.
      const versions =
        this.mode() === 'approval' && this.session.can('budget.read')
          ? await firstValueFrom(this.api.listBudgetVersions({ query: { year } }))
          : null;
      if (generation !== this.generation) return;
      this.load.set({ state: 'ready', segments, versions });
    } catch (error) {
      if (generation === this.generation) this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  /** "Nuevo segmento" (UC-REP-034): created empty in the year; its page opens to name the cells. */
  protected async create(): Promise<void> {
    const answer = this.segments();
    const kind = this.kindControl.value;
    if (!answer || !kind || this.creating() || this.scopeControl.invalid) return;
    this.creating.set(true);
    this.failure.set(null);
    try {
      const created = await firstValueFrom(
        this.api.createBudgetSegment(
          { header: { 'Idempotency-Key': this.createKey.current() } },
          { year: answer.year, kind, scope: this.scopeControl.value.trim() }
        )
      );
      this.createKey.renew();
      this.toast.success('reporting.segments.created', { number: created.number, year: created.year });
      // Stays locked until the segment's page shows.
      await this.router.navigate(segmentRoute(created.id));
    } catch (error) {
      const failed = toApiError(error);
      this.failure.set({ key: errorKey(failed.code), params: failed.params });
    } finally {
      this.creating.set(false);
    }
  }
}
