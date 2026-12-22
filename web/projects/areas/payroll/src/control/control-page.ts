import { ChangeDetectionStrategy, Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { FormControl } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import type { LabourFileItem, PayrollPeriodResponse, PersonnelControlResponse } from '@bba/api';
import { AuthApi } from '@bba/api/auth';
import { DimApi } from '@bba/api/dim';
import { PrlApi } from '@bba/api/prl';
import { type ApiError, OriginNav, SessionStore, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  ButtonToggleGroupComponent,
  EmptyStateComponent,
  ErrorStateComponent,
  FiltersBarComponent,
  PageHeaderComponent,
  ReasonComponent,
  SelectComponent,
  type SelectOption,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  ToastService,
  formatDate,
  formatInstant,
  formatMoney
} from '@bba/ui';
import { loadDimensionOptions } from '@bba/widgets';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { KIND_SLUGS, type MovementKind } from '../movements/movements-rules';
import {
  CONTROL_KINDS,
  type Choice,
  type ControlFrequency,
  type ControlKind,
  INCLUDED_PAGE_SIZE,
  READINESS_TONE,
  answerOf,
  canDeclare,
  choiceOfDeclaration,
  confirmBlocker,
  controlFailure,
  declarationOf,
  draftCount,
  frequenciesOf,
  frequencyShown,
  isStale,
  knownKinds,
  movementsOfKind,
  payEndShown,
  readinessOf,
  standingTone
} from './control-rules';

type Periods = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; items: PayrollPeriodResponse[] };
type View = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; control: PersonnelControlResponse };
type Included = PersonnelControlResponse['roster']['included'][number];
type Excluded = PersonnelControlResponse['roster']['excluded'][number];

/** A refusal or notice the person must read, kept until the next action: the translation key and its params. */
interface Notice {
  readonly key: string;
  readonly params: Record<string, unknown>;
  /** The kinds a refusal names (`params.kinds`), translated; empty when it names none. */
  readonly kinds: string;
  readonly tone: 'danger' | 'warning';
}

const LINK_PAGE_SIZE = 200;
const MAX_FILE_PAGES = 25;

/**
 * "Control de personal" (`/nomina/personal/control`, V338 HR-2; UC-PRL-109..111, BR-PRL-075, BR-PRL-076): for a fortnight and a pay
 * frequency, the three declarations (Altas, Bajas, Suspensiones del IGSS) with their author and time, the staff the run would pay and
 * those it leaves out, what still blocks the confirmation, and "Confirmar personal e iniciar grabación". The fortnight and the frequency
 * are in the URL (`?periodo=&frecuencia=`; the newest period is the default). The control answers with the fingerprints a declaration
 * and the confirmation must carry back as `seen`: an answer that does not match (`PRL_CONTROL_CHANGED`) reloads the page and says so.
 * `payroll.read` sees, `payroll.employee` declares and confirms (the API decides all the same).
 */
@Component({
  selector: 'bba-control-page',
  imports: [
    RouterLink,
    BannerComponent,
    ButtonComponent,
    ButtonToggleGroupComponent,
    EmptyStateComponent,
    ErrorStateComponent,
    FiltersBarComponent,
    PageHeaderComponent,
    ReasonComponent,
    SelectComponent,
    SpinnerComponent,
    StatusTagComponent,
    TableComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-page-header [title]="'payroll.control.title' | translate" [subtitle]="'payroll.control.subtitle' | translate" />

    @if (!canEdit()) {
      <p class="text-secondary" data-testid="read-only">{{ 'payroll.control.readOnly' | translate }}</p>
    }

    <bba-filters-bar [active]="false">
      <bba-select
        data-testid="control-period"
        [label]="'payroll.movements.period' | translate"
        [control]="periodControl"
        [options]="periodOptions()"
        [emptyLabel]="'payroll.movements.noPeriod' | translate"
      />
      <bba-select
        data-testid="control-frequency"
        [label]="'payroll.fields.frequency' | translate"
        [control]="frequencyControl"
        [options]="frequencyOptions()"
      />
    </bba-filters-bar>

    @if (periods().state === 'ready' && selected() === null) {
      <bba-empty-state
        icon="event"
        data-testid="control-no-period"
        [title]="'payroll.control.noPeriodTitle' | translate"
        [body]="'payroll.control.noPeriodBody' | translate"
      />
    } @else {
      @switch (view().state) {
        @case ('loading') {
          <bba-spinner [label]="'payroll.control.loading' | translate" />
        }
        @case ('error') {
          <bba-error-state [error]="$any(view()).error" (retry)="reload()" />
        }
        @default {
          @if (control(); as c) {
            <p class="text-secondary" data-testid="control-window">
              {{ 'payroll.control.window' | translate: { from: date(c.windowFrom), to: date(c.windowTo), cutoff: date(c.cutoff) } }}
            </p>

            @if (notice(); as n) {
              <bba-banner [tone]="n.tone" data-testid="control-notice"
                >{{ n.key | translate: n.params }}
                @if (n.kinds) {
                  {{ 'payroll.control.kindsList' | translate: { kinds: n.kinds } }}
                }
              </bba-banner>
            }

            @if (readiness(); as r) {
              <bba-banner [tone]="readinessTone()" data-testid="control-readiness" [attr.data-state]="r">
                @if (r === 'OPEN') {
                  {{ blockerText() }}
                } @else if (c.confirmation; as confirmation) {
                  {{
                    'payroll.control.readiness.' + r
                      | translate: { name: author(confirmation.confirmedBy), at: instant(confirmation.confirmedAt) }
                  }}
                } @else {
                  {{ 'payroll.control.readiness.' + r | translate }}
                }
              </bba-banner>
            }

            <section class="block" aria-labelledby="declarations-title">
              <h2 id="declarations-title" class="text-section section-title">
                {{ 'payroll.control.declarations' | translate }}
                <span class="text-secondary" data-testid="control-current">
                  {{ 'payroll.control.currentOf' | translate: { n: currentCount() } }}
                </span>
              </h2>
              <bba-table data-testid="control-declarations" [label]="'payroll.control.declarations' | translate">
                <thead>
                  <tr>
                    <th scope="col">{{ 'payroll.control.columns.kind' | translate }}</th>
                    <th scope="col">{{ 'payroll.control.columns.result' | translate }}</th>
                    <th scope="col" class="num">{{ 'payroll.control.columns.movements' | translate }}</th>
                    <th scope="col" class="hide-sm">{{ 'payroll.control.columns.author' | translate }}</th>
                    <th scope="col" class="hide-sm">{{ 'payroll.control.columns.at' | translate }}</th>
                    <th scope="col">
                      @if (canEdit()) {
                        {{ 'payroll.control.columns.answer' | translate }}
                      } @else {
                        <span class="visually-hidden">{{ 'payroll.control.columns.answer' | translate }}</span>
                      }
                    </th>
                  </tr>
                </thead>
                <tbody>
                  @for (row of rows(); track row.kind) {
                    <tr
                      data-testid="control-row"
                      [attr.data-kind]="row.kind"
                      [attr.data-standing]="row.standing"
                      [attr.data-answer]="row.answer === null ? '' : row.answer ? 'yes' : 'no'"
                    >
                      <th scope="row">
                        {{ 'payroll.movements.' + row.kind + '.title' | translate }}
                      </th>
                      <td class="cell-nowrap">
                        <bba-status-tag
                          data-testid="control-standing"
                          [tone]="tone(row.standing)"
                          [label]="standingLabel(row.standing, row.answer)"
                        />
                        @if (row.standing === 'STALE') {
                          <span class="text-caption">{{ 'payroll.control.staleHint' | translate }}</span>
                        }
                      </td>
                      <td class="num" data-testid="control-count" [attr.data-count]="row.count">
                        <a
                          class="link"
                          [routerLink]="['/nomina/personal', slug(row.kind)]"
                          [queryParams]="movementsQuery()"
                          [state]="origin.from()"
                          [attr.aria-label]="'payroll.control.openKind' | translate: { kind: kindLabel(row.kind), n: row.count }"
                          >{{ row.count }}</a
                        >
                        @if (row.drafts > 0) {
                          <span class="text-caption" data-testid="control-drafts">
                            {{ 'payroll.control.drafts' | translate: { n: row.drafts } }}
                          </span>
                        }
                      </td>
                      <td class="hide-sm" data-testid="control-author">{{ row.declaredBy ? author(row.declaredBy) : '—' }}</td>
                      <td class="hide-sm cell-nowrap" data-testid="control-at">{{ row.declaredAt ? instant(row.declaredAt) : '—' }}</td>
                      <td>
                        @if (canEdit()) {
                          <div class="answer">
                            <bba-button-toggle-group
                              [attr.data-testid]="'answer-' + row.kind"
                              [label]="'payroll.control.answerFor' | translate: { kind: kindLabel(row.kind) }"
                              [multiple]="false"
                              [options]="answerOptions"
                              [selected]="selectedOf(row.kind)"
                              (selectedChange)="choose(row.kind, $event)"
                            />
                            <bba-button
                              size="sm"
                              variant="filled"
                              [attr.data-testid]="'declare-' + row.kind"
                              [label]="'payroll.control.declare' | translate"
                              [loading]="busy() === row.kind"
                              [disabled]="busy() !== null || !declarable(row.kind)"
                              (clicked)="declare(row.kind)"
                            />
                            <bba-reason [attr.data-testid]="'declare-reason-' + row.kind" [text]="declareReason(row.kind)" />
                          </div>
                        }
                      </td>
                    </tr>
                  }
                </tbody>
              </bba-table>
            </section>

            @if (pendingTotal() > 0) {
              <section class="block" aria-labelledby="pending-title" data-testid="control-pending">
                <h2 id="pending-title" class="text-section section-title">{{ 'payroll.control.pending' | translate }}</h2>
                <p class="text-secondary">{{ 'payroll.control.pendingHint' | translate }}</p>
                <ul class="plain">
                  @for (row of rows(); track row.kind) {
                    @if (row.drafts > 0) {
                      <li data-testid="pending-draft" [attr.data-kind]="row.kind">
                        <a
                          class="link"
                          [routerLink]="['/nomina/personal', slug(row.kind)]"
                          [queryParams]="movementsQuery()"
                          [state]="origin.from()"
                          >{{ 'payroll.control.draftsOf' | translate: { n: row.drafts, kind: kindLabel(row.kind) } }}</a
                        >
                      </li>
                    }
                  }
                  @for (change of c.pendingChanges; track change.id) {
                    <li data-testid="pending-change" [attr.data-number]="change.number">
                      <a class="link" routerLink="/nomina/cambios" [state]="origin.from()">{{
                        'payroll.control.pendingChange'
                          | translate: { number: change.number, code: change.employeeCode, scope: scopeLabel(change.scope) }
                      }}</a>
                    </li>
                  }
                </ul>
              </section>
            }

            <section class="block" aria-labelledby="included-title">
              <h2 id="included-title" class="text-section section-title">
                {{ 'payroll.control.included' | translate }}
                <span class="text-secondary" data-testid="included-count">
                  {{ 'payroll.control.employees' | translate: { n: c.roster.included.length } }}
                </span>
              </h2>
              @if (c.roster.included.length === 0) {
                <bba-empty-state
                  icon="groups"
                  data-testid="included-empty"
                  [title]="'payroll.control.includedEmptyTitle' | translate"
                  [body]="'payroll.control.includedEmptyBody' | translate"
                />
              } @else {
                @if (files().state === 'error') {
                  <bba-banner tone="warning" data-testid="files-error">{{ 'payroll.control.filesError' | translate }}</bba-banner>
                }
                <bba-table
                  data-testid="control-included"
                  [label]="'payroll.control.included' | translate"
                  [paged]="true"
                  [page]="includedPage()"
                  [hasNext]="includedPage() * pageSize < c.roster.included.length"
                  (pageChange)="goToIncluded($event)"
                >
                  <thead>
                    <tr>
                      <th scope="col">{{ 'payroll.control.columns.code' | translate }}</th>
                      <th scope="col">{{ 'payroll.control.columns.given' | translate }}</th>
                      <th scope="col">{{ 'payroll.control.columns.surnames' | translate }}</th>
                      <th scope="col" class="hide-sm">{{ 'payroll.fields.costCentre' | translate }}</th>
                      <th scope="col" class="num">{{ 'payroll.control.columns.salary' | translate }}</th>
                    </tr>
                  </thead>
                  <tbody>
                    @for (row of visibleIncluded(); track row.employeeId) {
                      <tr data-testid="included-row" [attr.data-code]="row.employeeCode">
                        <th scope="row" class="cell-nowrap">
                          <span class="mono">{{ row.employeeCode }}</span>
                          @if (row.projectedTerminationDate) {
                            <span class="text-caption" data-testid="included-baja">
                              {{ 'payroll.control.bajaOn' | translate: { date: date(row.projectedTerminationDate) } }}
                            </span>
                          }
                          @if (payEndShown(row)) {
                            <span class="text-caption" data-testid="included-payend">
                              {{ 'payroll.control.payEndOn' | translate: { date: date(row.payEndDate ?? '') } }}
                            </span>
                          }
                        </th>
                        <td>{{ given(row.employeeId) }}</td>
                        <td>{{ surnames(row.employeeId) }}</td>
                        <td class="hide-sm">{{ centre(row.employeeId) }}</td>
                        <td class="num">{{ salary(row.employeeId) }}</td>
                      </tr>
                    }
                  </tbody>
                </bba-table>
                <p class="text-secondary" data-testid="included-total">
                  {{ 'payroll.control.salaryTotal' | translate: { amount: salaryTotal() } }}
                </p>
              }
            </section>

            @if (c.roster.excluded.length > 0) {
              <details class="block" data-testid="control-excluded">
                <summary>{{ 'payroll.control.excluded' | translate: { n: c.roster.excluded.length } }}</summary>
                <bba-table [label]="'payroll.control.excluded' | translate: { n: c.roster.excluded.length }">
                  <thead>
                    <tr>
                      <th scope="col">{{ 'payroll.control.columns.code' | translate }}</th>
                      <th scope="col">{{ 'payroll.control.columns.employee' | translate }}</th>
                      <th scope="col">{{ 'payroll.control.columns.reason' | translate }}</th>
                    </tr>
                  </thead>
                  <tbody>
                    @for (row of c.roster.excluded; track row.employeeId) {
                      <tr data-testid="excluded-row" [attr.data-code]="row.employeeCode" [attr.data-reason]="row.reason">
                        <th scope="row" class="cell-nowrap mono">{{ row.employeeCode }}</th>
                        <td>{{ fullName(row.employeeId) }}</td>
                        <td>{{ reasonLabel(row) }}</td>
                      </tr>
                    }
                  </tbody>
                </bba-table>
              </details>
            }

            @if (canEdit()) {
              <footer class="confirm">
                <bba-button
                  variant="filled"
                  icon="fact_check"
                  data-testid="confirm-control"
                  [label]="'payroll.control.confirm' | translate"
                  [loading]="busy() === 'confirm'"
                  [disabled]="busy() !== null || blocker() !== null"
                  (clicked)="confirmRoster()"
                />
                @if (blocker() !== null) {
                  <p class="text-secondary" role="status" data-testid="confirm-reason">{{ blockerText() }}</p>
                }
              </footer>
            }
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
    .block {
      display: flex;
      flex-direction: column;
      gap: var(--space-2);
    }
    .section-title span {
      margin-inline-start: var(--space-2);
    }
    .answer {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: var(--space-2);
    }
    .confirm {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: var(--space-3);
    }
    .confirm p {
      margin: 0;
    }
    .plain {
      margin: 0;
      padding-inline-start: var(--space-4);
    }
    .text-caption {
      display: block;
    }
    summary {
      cursor: pointer;
      font-weight: 600;
      padding-block: var(--space-2);
    }
    .hide-sm {
      @include bp.down(sm) {
        display: none;
      }
    }
    .visually-hidden {
      position: absolute;
      width: 1px;
      height: 1px;
      overflow: hidden;
      clip-path: inset(50%);
    }
  `
})
export class ControlPage {
  readonly periodo = input<string | undefined>();
  readonly frecuencia = input<string | undefined>();

  private readonly session = inject(SessionStore);
  protected readonly origin = inject(OriginNav);
  private readonly api = inject(PrlApi);
  private readonly auth = inject(AuthApi);
  private readonly dim = inject(DimApi);
  private readonly router = inject(Router);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);

  protected readonly pageSize = INCLUDED_PAGE_SIZE;
  protected readonly canEdit = computed(() => this.session.can('payroll.employee'));
  protected readonly periods = signal<Periods>({ state: 'loading' });
  protected readonly view = signal<View>({ state: 'loading' });
  protected readonly busy = signal<string | null>(null);
  protected readonly notice = signal<Notice | null>(null);
  protected readonly choices = signal<Readonly<Record<ControlKind, Choice>>>({ ALTA: null, BAJA: null, SUSPENSION: null });
  protected readonly includedPage = signal(1);
  protected readonly files = signal<{ state: 'loading' | 'error' | 'ready'; byId: ReadonlyMap<string, LabourFileItem> }>({
    state: 'loading',
    byId: new Map()
  });
  /** The cost centre of each included file, read file by file for the page shown (the list does not carry it). */
  private readonly centres = signal<ReadonlyMap<string, string>>(new Map());
  private readonly centreNames = signal<ReadonlyMap<string, string>>(new Map());
  private readonly authors = signal<ReadonlyMap<string, string>>(new Map());
  private filesFrequency: string | null = null;
  private token = 0;

  protected readonly periodControl = new FormControl<string | null>(null);
  protected readonly frequencyControl = new FormControl<string | null>(null);
  protected readonly answerOptions = [
    { value: 'yes', label: this.translate.instant('payroll.movements.yes') as string },
    { value: 'no', label: this.translate.instant('payroll.movements.no') as string }
  ];

  protected readonly periodOptions = computed<SelectOption[]>(() => {
    const periods = this.periods();
    return periods.state === 'ready' ? periods.items.map((period) => ({ value: period.id, label: this.periodLabel(period) })) : [];
  });
  /** The period shown: the URL's when it exists, else the newest. */
  protected readonly selected = computed<string | null>(() => {
    const periods = this.periods();
    if (periods.state !== 'ready' || periods.items.length === 0) return null;
    return periods.items.some((period) => period.id === this.periodo()) ? (this.periodo() as string) : periods.items[0].id;
  });
  private readonly periodKind = computed<string | null>(() => {
    const periods = this.periods();
    return periods.state === 'ready' ? (periods.items.find((period) => period.id === this.selected())?.kind ?? null) : null;
  });
  protected readonly shownFrequency = computed<ControlFrequency | null>(() => frequencyShown(this.periodKind(), this.frecuencia()));
  protected readonly frequencyOptions = computed<SelectOption[]>(() =>
    frequenciesOf(this.periodKind()).map((value) => ({ value, label: this.translate.instant(`payroll.frequency.${value}`) as string }))
  );

  protected readonly control = computed<PersonnelControlResponse | null>(() => {
    const view = this.view();
    return view.state === 'ready' ? view.control : null;
  });
  protected readonly rows = computed(() => {
    const control = this.control();
    if (!control) return [];
    return CONTROL_KINDS.map((kind) => {
      const declaration = declarationOf(control, kind);
      return {
        kind,
        standing: declaration?.standing ?? 'NONE',
        answer: declaration?.answer ?? null,
        declaredBy: declaration?.declaredBy ?? null,
        declaredAt: declaration?.declaredAt ?? null,
        drafts: declaration?.drafts ?? 0,
        count: movementsOfKind(control, kind).length
      };
    });
  });
  protected readonly currentCount = computed(() => this.rows().filter((row) => row.standing === 'CURRENT').length);
  protected readonly pendingTotal = computed(() => {
    const control = this.control();
    return control ? draftCount(control) + control.pendingChanges.length : 0;
  });
  protected readonly readiness = computed(() => {
    const control = this.control();
    return control ? readinessOf(control) : null;
  });
  protected readonly readinessTone = computed(() => {
    const readiness = this.readiness();
    return readiness ? READINESS_TONE[readiness] : 'info';
  });
  protected readonly blocker = computed(() => {
    const control = this.control();
    return control ? confirmBlocker(control) : null;
  });
  protected readonly blockerText = computed(() => {
    const blocker = this.blocker();
    if (!blocker) return '';
    const text = this.translate.instant(blocker.key) as string;
    return blocker.kinds.length > 0
      ? `${text} ${this.translate.instant('payroll.control.kindsList', { kinds: this.kindsText(blocker.kinds) }) as string}`
      : text;
  });
  /** The included staff by file code (the API lists them by id), the page of them on view. */
  private readonly sortedIncluded = computed<Included[]>(() =>
    [...(this.control()?.roster.included ?? [])].sort((a, b) => a.employeeCode.localeCompare(b.employeeCode))
  );
  protected readonly visibleIncluded = computed<Included[]>(() => {
    const start = (this.includedPage() - 1) * INCLUDED_PAGE_SIZE;
    return this.sortedIncluded().slice(start, start + INCLUDED_PAGE_SIZE);
  });
  protected readonly salaryTotal = computed(() => {
    const included = this.control()?.roster.included ?? [];
    const files = this.files().byId;
    return formatMoney(included.reduce((sum, row) => sum + (files.get(row.employeeId)?.salaryInForce ?? 0), 0));
  });

  constructor() {
    this.periodControl.valueChanges.subscribe((id) => void this.setQuery({ periodo: id || null }));
    this.frequencyControl.valueChanges.subscribe((value) => void this.setQuery({ frecuencia: value || null }));
    void this.loadPeriods();
    effect(() => {
      const period = this.selected();
      const frequency = this.shownFrequency();
      untracked(() => {
        this.periodControl.setValue(period, { emitEvent: false });
        this.frequencyControl.setValue(frequency, { emitEvent: false });
        this.includedPage.set(1);
        this.notice.set(null);
        if (period && frequency) void this.load(false);
      });
    });
    // The cost centres of the rows on view are read when the page or the roster changes.
    effect(() => {
      const ids = this.visibleIncluded().map((row) => row.employeeId);
      untracked(() => void this.loadCentres(ids));
    });
  }

  protected date = formatDate;
  protected payEndShown = payEndShown;
  protected instant = (iso: string): string => formatInstant(iso);
  protected tone = standingTone;
  protected slug(kind: ControlKind): string {
    return Object.entries(KIND_SLUGS).find(([, value]) => value === (kind as MovementKind))?.[0] ?? '';
  }

  protected movementsQuery(): Record<string, string> {
    const period = this.selected();
    const frequency = this.shownFrequency();
    return { ...(period ? { periodo: period } : {}), ...(frequency ? { frecuencia: frequency } : {}) };
  }

  protected kindLabel(kind: string): string {
    return this.translate.instant(`payroll.movements.kind.${kind}`) as string;
  }

  private kindsText(kinds: readonly string[]): string {
    return knownKinds(kinds)
      .map((kind) => this.kindLabel(kind))
      .join(', ');
  }

  protected scopeLabel(scope: string): string {
    const key = `payroll.fileChange.scope.${scope}`;
    const text = this.translate.instant(key) as string;
    return text === key ? scope : text;
  }

  protected standingLabel(standing: string, answer: boolean | null): string {
    if (standing === 'NONE') return this.translate.instant('payroll.control.standing.NONE') as string;
    const key = `payroll.control.standing.${standing}.${answer ? 'yes' : 'no'}`;
    return this.translate.instant(key) as string;
  }

  protected reasonLabel(row: Excluded): string {
    const key = `payroll.control.reason.${row.reason}`;
    const text = this.translate.instant(key) as string;
    return text === key ? row.reason : text;
  }

  protected periodLabel(period: PayrollPeriodResponse): string {
    const [year, month] = period.month.split('-');
    return this.translate.instant('payroll.movements.periodLabel', {
      kind: this.translate.instant(`payroll.attendance.kind.${period.kind}`),
      month: this.translate.instant(`payroll.attendance.month.${Number(month)}`),
      year
    }) as string;
  }

  /** The name of a person who declared or confirmed: the user's own, or a user the profile may read; otherwise "another person". */
  protected author(userId: string): string {
    const me = this.session.me()?.user;
    if (me?.id === userId) return me.name;
    return this.authors().get(userId) ?? (this.translate.instant('payroll.control.otherAuthor') as string);
  }

  // ---- The staff, read from the files (the control carries codes and ids only) -------------------------------------------

  protected given(id: string): string {
    const file = this.files().byId.get(id);
    return file ? (file.givenNames ?? file.employee.name) : '—';
  }

  protected surnames(id: string): string {
    return this.files().byId.get(id)?.surnames || '—';
  }

  protected fullName(id: string): string {
    const file = this.files().byId.get(id);
    return file ? [file.givenNames ?? file.employee.name, file.surnames].filter(Boolean).join(' ') : '—';
  }

  protected centre(id: string): string {
    return this.centres().get(id) ?? '—';
  }

  protected salary(id: string): string {
    const cents = this.files().byId.get(id)?.salaryInForce;
    return cents === null || cents === undefined ? '—' : formatMoney(cents);
  }

  // ---- Choosing and declaring -------------------------------------------------------------------------------------------

  protected selectedOf(kind: ControlKind): string[] {
    const choice = this.choices()[kind];
    return choice ? [choice] : [];
  }

  protected choose(kind: ControlKind, selected: readonly string[]): void {
    const choice: Choice = selected[0] === 'yes' || selected[0] === 'no' ? selected[0] : null;
    this.choices.update((choices) => ({ ...choices, [kind]: choice }));
  }

  /** Why "Declarar" is off: no Sí or No chosen yet, or the answer stands (UX-1, PAY-11). */
  protected declareReason(kind: ControlKind): string | null {
    if (this.busy() !== null || this.declarable(kind)) return null;
    return this.choices()[kind] === null || this.choices()[kind] === undefined ? 'payroll.control.declareReason' : null;
  }

  protected declarable(kind: ControlKind): boolean {
    const control = this.control();
    const declaration = control ? declarationOf(control, kind) : undefined;
    return !!declaration && canDeclare(declaration, this.choices()[kind]);
  }

  protected async declare(kind: ControlKind): Promise<void> {
    const control = this.control();
    const period = this.selected();
    const frequency = this.shownFrequency();
    const declaration = control ? declarationOf(control, kind) : undefined;
    const answer = answerOf(this.choices()[kind]);
    if (!control || !period || !frequency || !declaration || answer === null || this.busy()) return;
    this.busy.set(kind);
    this.notice.set(null);
    try {
      // `seen` is the fingerprint of the kind's movements as this page read them: the API refuses it when they changed since.
      const next = await firstValueFrom(
        this.api.declarePersonnelControl({ path: { id: period, kind } }, { frequency, answer, seen: declaration.seen })
      );
      this.show(next, kind);
      this.toast.success('payroll.control.declared', { kind: this.kindLabel(kind) });
    } catch (error) {
      await this.refuse(toApiError(error));
    } finally {
      this.busy.set(null);
    }
  }

  protected async confirmRoster(): Promise<void> {
    const control = this.control();
    const period = this.selected();
    const frequency = this.shownFrequency();
    if (!control || !period || !frequency || this.busy()) return;
    this.busy.set('confirm');
    this.notice.set(null);
    try {
      // `seen` is the roster fingerprint this page read: a roster that changed since is refused (`PRL_CONTROL_CHANGED`).
      const next = await firstValueFrom(
        this.api.confirmPersonnelControl({ path: { id: period } }, { frequency, seen: control.rosterFingerprint })
      );
      this.show(next);
      this.toast.success('payroll.control.confirmed');
    } catch (error) {
      await this.refuse(toApiError(error));
    } finally {
      this.busy.set(null);
    }
  }

  /** A refusal is read on the page, then the control is read again: what the person acted on may have changed. */
  private async refuse(error: ApiError): Promise<void> {
    const failure = controlFailure(error.code, error.params);
    const kinds = knownKinds(error.params['kinds']);
    const [named] = knownKinds(error.params['kind']);
    const params = named ? { ...failure.params, kind: this.kindLabel(named) } : { ...failure.params };
    await this.load(true);
    this.notice.set({
      key: failure.key,
      params,
      kinds: this.kindsText(kinds),
      tone: isStale(error.code) || error.code === 'PRL_PERSONNEL_NOT_CONFIRMED' ? 'warning' : 'danger'
    });
  }

  // ---- Loading ------------------------------------------------------------------------------------------------------------

  protected reload(): void {
    void (this.periods().state === 'ready' ? this.load(false) : this.loadPeriods());
  }

  /** Shows [control]; a kind named in [only] is the one a declaration changed, so the picks on the other rows stay as the person made them. */
  private show(control: PersonnelControlResponse, only?: ControlKind): void {
    this.view.set({ state: 'ready', control });
    const declaration = (kind: ControlKind) => declarationOf(control, kind);
    this.choices.update(
      (current) =>
        Object.fromEntries(
          CONTROL_KINDS.map((kind) => {
            const next = declaration(kind);
            return [kind, only && kind !== only ? current[kind] : next ? choiceOfDeclaration(next) : null];
          })
        ) as Record<ControlKind, Choice>
    );
    void this.loadFiles(control);
    void this.loadAuthors(control);
  }

  private async setQuery(params: Record<string, string | null>): Promise<void> {
    await this.router.navigate([], { queryParams: params, queryParamsHandling: 'merge', replaceUrl: true });
  }

  private async loadPeriods(): Promise<void> {
    this.periods.set({ state: 'loading' });
    try {
      const answer = await firstValueFrom(this.api.listPayrollPeriods({ query: { size: 200 } }));
      this.periods.set({ state: 'ready', items: answer.items });
    } catch (error) {
      this.periods.set({ state: 'error', error: toApiError(error) });
      this.view.set({ state: 'error', error: toApiError(error) });
    }
  }

  /** The control of the fortnight; [quiet] keeps what is on screen while it is read again (after a refusal). */
  private async load(quiet: boolean): Promise<void> {
    const period = this.selected();
    const frequency = this.shownFrequency();
    if (!period || !frequency) return;
    const mine = ++this.token;
    if (!quiet) this.view.set({ state: 'loading' });
    try {
      const control = await firstValueFrom(this.api.getPersonnelControl({ path: { id: period }, query: { frequency } }));
      if (mine === this.token) this.show(control);
    } catch (error) {
      if (mine === this.token) this.view.set({ state: 'error', error: toApiError(error) });
    }
  }

  /** The labour files of the frequency, once, again only when the roster names one not read yet (an Alta recorded since). */
  private async loadFiles(control: PersonnelControlResponse): Promise<void> {
    const frequency = control.frequency;
    const ids = [...control.roster.included, ...control.roster.excluded].map((row) => row.employeeId);
    const known = this.files().byId;
    if (this.filesFrequency === frequency && ids.every((id) => known.has(id))) return;
    const sameFrequency = this.filesFrequency === frequency;
    this.filesFrequency = frequency;
    this.files.set({ state: 'loading', byId: sameFrequency ? known : new Map() });
    try {
      const byId = new Map<string, LabourFileItem>();
      for (let page = 1; page <= MAX_FILE_PAGES; page++) {
        const answer = await firstValueFrom(this.api.listLabourFiles({ query: { frequency: [frequency], page, size: LINK_PAGE_SIZE } }));
        answer.items.forEach((file) => byId.set(file.id, file));
        if (!answer.page.hasNext) break;
      }
      this.files.set({ state: 'ready', byId });
    } catch {
      this.filesFrequency = null;
      this.files.update((files) => ({ ...files, state: 'error' }));
    }
  }

  /** The cost centre of each file on view: the files' own page names its dimension id; the dimension's name comes from the catalogue. */
  private async loadCentres(ids: readonly string[]): Promise<void> {
    const missing = ids.filter((id) => !this.centres().has(id));
    if (missing.length === 0) return;
    if (this.centreNames().size === 0) {
      try {
        const options = await loadDimensionOptions(this.dim);
        this.centreNames.set(
          new Map(options['cost-centers'].map((option) => [String(option.value), `${option.code ?? ''} ${option.label}`.trim()]))
        );
      } catch {
        // A profile that cannot read the dimensions sees "—": the control does not depend on the name.
      }
    }
    const files = await Promise.allSettled(missing.map((id) => firstValueFrom(this.api.getLabourFile({ path: { id } }))));
    const next = new Map(this.centres());
    files.forEach((file, index) => {
      const costCentreId = file.status === 'fulfilled' ? file.value.costCentreId : null;
      next.set(missing[index], (costCentreId && this.centreNames().get(costCentreId)) || '—');
    });
    this.centres.set(next);
  }

  /** Who declared or confirmed: the control carries user ids; a profile that reads users resolves the rest by name. */
  private async loadAuthors(control: PersonnelControlResponse): Promise<void> {
    const me = this.session.me()?.user?.id;
    const ids = [
      ...new Set(
        [...control.declarations.map((item) => item.declaredBy), control.confirmation?.confirmedBy].filter(
          (id): id is string => !!id && id !== me && !this.authors().has(id)
        )
      )
    ];
    if (ids.length === 0 || !this.session.can('user.read')) return;
    try {
      const next = new Map(this.authors());
      for (let page = 1; page <= MAX_FILE_PAGES; page++) {
        const answer = await firstValueFrom(this.auth.listUsers({ query: { page, size: LINK_PAGE_SIZE } }));
        answer.items.forEach((user) => next.set(user.id, user.name));
        if (!answer.page.hasNext || ids.every((id) => next.has(id))) break;
      }
      this.authors.set(next);
    } catch {
      // The author shows as "another person".
    }
  }

  protected goToIncluded(page: number): void {
    this.includedPage.set(page);
  }
}
