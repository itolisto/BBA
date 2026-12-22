import { ChangeDetectionStrategy, Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { FormControl } from '@angular/forms';
import { MatIcon } from '@angular/material/icon';
import { MatMenu, MatMenuItem, MatMenuTrigger } from '@angular/material/menu';
import { MatButton } from '@angular/material/button';
import { MatDialog } from '@angular/material/dialog';
import { Router, RouterLink } from '@angular/router';
import type { MovementItem, MovementResponse, PayrollPeriodResponse } from '@bba/api';
import { PrlApi } from '@bba/api/prl';
import { ActionLock, type ApiError, OriginNav, type PageOrigin, SessionStore, errorKey, toApiError } from '@bba/core';
import {
  ButtonComponent,
  EmptyStateComponent,
  ErrorStateComponent,
  FiltersBarComponent,
  PageHeaderComponent,
  ReasonComponent,
  type SelectOption,
  SelectComponent,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  ToastService,
  dialogSize,
  formatDate
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { FREQUENCIES } from '../payroll-rules';
import { HireDialog, type HireDialogData } from './hire-dialog';
import { MovementActions } from './movement-actions';
import { MovementDetail, type MovementDetailData } from './movement-detail';
import { type MovementAction, type MovementKind, kindOfSlug, movementActions, movementTone } from './movements-rules';
import { SuspensionDialog, type SuspensionDialogData } from './suspension-dialog';
import { TerminationDialog, type TerminationDialogData } from './termination-dialog';
import { runFromTrigger } from '../run-from-trigger';

type Rows = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; items: MovementItem[]; hasNext: boolean };
type Periods = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; items: PayrollPeriodResponse[] };
type Result = MovementResponse | 'conflict' | undefined;

const SIZE = 50;

/**
 * "Altas", "Bajas" and "Suspensiones del IGSS" (`/nomina/personal/:kind`, V338 HR-1; UC-PRL-100..108, BR-PRL-071..074): the movements of
 * the kind in a fortnight, with the drafts (which belong to no fortnight yet), their status, and for their recorder "Corregir" and
 * "Retirar" (a draft: "Completar" and "Descartar") while the fortnight's run is a draft. A movement takes effect in the run at once and
 * is authorised when Gerencia approves it. The fortnight and the pay frequency are in the URL (`?periodo=&frecuencia=`); the newest
 * period is the default. `payroll.read` sees, `payroll.employee` records (the API decides all the same). HR-2's `control` route
 * will be declared before this one.
 */
@Component({
  selector: 'bba-movements-page',
  imports: [
    RouterLink,
    MatIcon,
    MatButton,
    MatMenu,
    MatMenuItem,
    MatMenuTrigger,
    ButtonComponent,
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
    @if (kindOf(); as kind) {
      <bba-page-header
        [title]="'payroll.movements.' + kind + '.title' | translate"
        [subtitle]="'payroll.movements.' + kind + '.subtitle' | translate"
        [back]="backTarget"
      >
        <div actions>
          @if (canRecord()) {
            <bba-button
              variant="filled"
              icon="add"
              data-testid="record-movement"
              [label]="'payroll.movements.' + kind + '.record' | translate"
              [disabled]="dialogLock.running()"
              (clicked)="record(kind)"
            />
          }
        </div>
      </bba-page-header>

      @if (!canRecord()) {
        <bba-reason data-testid="read-only" text="payroll.movements.readOnly" />
      }

      <bba-filters-bar [active]="!!frecuencia()" (clear)="setFrequency(null)">
        <bba-select
          class="period"
          data-testid="movement-period"
          [label]="'payroll.movements.period' | translate"
          [control]="periodControl"
          [options]="periodOptions()"
          [emptyLabel]="'payroll.movements.noPeriod' | translate"
        />
        <bba-select
          data-testid="movement-frequency"
          [label]="'payroll.fields.frequency' | translate"
          [control]="frequencyControl"
          [options]="frequencyOptions"
          [emptyLabel]="'payroll.movements.allFrequencies' | translate"
        />
      </bba-filters-bar>

      @switch (rows().state) {
        @case ('loading') {
          <bba-spinner [label]="'payroll.movements.loading' | translate" />
        }
        @case ('error') {
          <bba-error-state [error]="$any(rows()).error" (retry)="reload()" />
        }
        @default {
          @let items = all();
          @if (items.length === 0) {
            <bba-empty-state
              icon="groups"
              data-testid="movements-empty"
              variant="default"
              [title]="'payroll.movements.' + kind + '.emptyTitle' | translate"
              [body]="'payroll.movements.' + kind + '.emptyBody' | translate"
              (clearFilters)="setFrequency(null)"
            />
          } @else {
            <bba-table
              data-testid="movements"
              [label]="'payroll.movements.' + kind + '.title' | translate"
              [paged]="true"
              [page]="page()"
              [hasNext]="hasNext()"
              (pageChange)="goToPage($event)"
            >
              <thead>
                <tr>
                  <th scope="col">{{ 'payroll.movements.columns.number' | translate }}</th>
                  <th scope="col">{{ 'payroll.movements.columns.employee' | translate }}</th>
                  <th scope="col" class="hide-sm">{{ 'payroll.movements.columns.dates' | translate }}</th>
                  <th scope="col" class="hide-sm">{{ 'payroll.movements.columns.reference' | translate }}</th>
                  <th scope="col">{{ 'payroll.movements.columns.status' | translate }}</th>
                  <th scope="col" class="actions-col">
                    <span class="visually-hidden">{{ 'payroll.movements.columns.actions' | translate }}</span>
                  </th>
                </tr>
              </thead>
              <tbody>
                @for (m of items; track m.id) {
                  <tr
                    data-testid="movement-row"
                    [attr.data-number]="m.number"
                    [attr.data-status]="m.status"
                    [attr.data-code]="m.employeeCode"
                  >
                    <th scope="row" class="cell-nowrap">
                      <a class="link mono" href="#" data-testid="movement-open" (click)="$event.preventDefault(); open(m)">{{
                        m.number
                      }}</a>
                      @if (m.status === 'BORRADOR') {
                        <span class="text-caption">{{ 'payroll.movements.draftMark' | translate }}</span>
                      }
                    </th>
                    <td>
                      @if (m.employeeCode) {
                        @if (pendingCode(m.employeeCode)) {
                          <span class="text-secondary code" data-testid="movement-code-pending">{{
                            'payroll.movements.codeOnApproval' | translate
                          }}</span>
                        } @else {
                          <span class="mono code">{{ m.employeeCode }}</span>
                        }
                        <span class="text-secondary">{{ nameOf(m.employeeId) }}</span>
                      } @else {
                        <span class="text-secondary">{{ 'payroll.movements.noEmployee' | translate }}</span>
                      }
                    </td>
                    <td class="hide-sm cell-nowrap">{{ dates(m) }}</td>
                    <td class="hide-sm">{{ m.reference ?? '—' }}</td>
                    <td class="cell-nowrap">
                      <bba-status-tag
                        data-testid="movement-status"
                        [tone]="tone(m.status)"
                        [label]="'payroll.movements.status.' + m.status | translate"
                      />
                    </td>
                    <td class="actions-col">
                      <div class="row-actions">
                        @let actions = actionsOf(m);
                        @for (action of actions; track action) {
                          @if (action === 'complete' || action === 'correct') {
                            <bba-button
                              size="sm"
                              [variant]="action === 'correct' ? 'text' : 'outlined'"
                              [attr.data-testid]="'movement-' + action"
                              [label]="'payroll.movements.actions.' + action | translate"
                              [loading]="busy() === m.id"
                              [disabled]="busy() !== null || dialogLock.running()"
                              (clicked)="act(m, action)"
                            />
                          }
                        }
                        @if (actions.includes('withdraw') || actions.includes('discard')) {
                          <button
                            type="button"
                            matButton="text"
                            data-testid="movement-more"
                            [matMenuTriggerFor]="rowMenu"
                            [disabled]="busy() !== null || dialogLock.running()"
                            [attr.aria-label]="'payroll.movements.moreActions' | translate: { number: m.number }"
                          >
                            {{ 'payroll.movements.more' | translate }}
                            <mat-icon iconPositionEnd aria-hidden="true">expand_more</mat-icon>
                          </button>
                          <mat-menu #rowMenu="matMenu">
                            @for (action of actions; track action) {
                              @if (action === 'withdraw' || action === 'discard') {
                                <button
                                  type="button"
                                  mat-menu-item
                                  class="danger"
                                  [attr.data-testid]="'movement-' + action"
                                  (click)="act(m, action)"
                                >
                                  <mat-icon aria-hidden="true">{{ action === 'withdraw' ? 'undo' : 'delete' }}</mat-icon>
                                  <span>{{ 'payroll.movements.actions.' + action | translate }}</span>
                                </button>
                              }
                            }
                          </mat-menu>
                        }
                      </div>
                    </td>
                  </tr>
                }
              </tbody>
            </bba-table>
          }
        }
      }
    } @else {
      <bba-empty-state
        icon="search_off"
        data-testid="movements-not-found"
        [title]="'payroll.movements.notFoundTitle' | translate"
        [body]="'payroll.movements.notFoundBody' | translate"
      />
      <a class="link" routerLink="/nomina/expedientes">{{ 'payroll.movements.notFoundBack' | translate }}</a>
    }
  `,
  styles: `
    @use 'breakpoints' as bp;
    :host {
      display: flex;
      flex-direction: column;
      gap: var(--space-4);
    }
    .row-actions {
      display: flex;
      flex-wrap: wrap;
      justify-content: flex-end;
      gap: var(--space-2);
    }
    .actions-col {
      text-align: end;
    }
    .danger,
    .danger mat-icon {
      color: var(--danger);
    }
    .code {
      display: block;
    }
    .period {
      flex: 1 1 22rem;
    }
    .text-caption {
      display: block;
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
export class MovementsPage {
  /** The route's `:kind` (`altas`, `bajas`, `suspensiones`), bound from the route; anything else is not found. */
  readonly kind = input<string | undefined>();
  readonly periodo = input<string | undefined>();
  readonly frecuencia = input<string | undefined>();

  protected readonly session = inject(SessionStore);
  protected readonly origin = inject(OriginNav);
  private readonly api = inject(PrlApi);
  private readonly router = inject(Router);
  private readonly dialog = inject(MatDialog);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  private readonly actions = inject(MovementActions);
  /** From the press of a button that opens a dialog until the page is read again (GEN-10). */
  protected readonly dialogLock = new ActionLock();

  protected readonly kindOf = computed<MovementKind | null>(() => kindOfSlug(this.kind()));
  protected readonly canRecord = computed(() => this.session.can('payroll.employee'));
  protected readonly periods = signal<Periods>({ state: 'loading' });
  protected readonly rows = signal<Rows>({ state: 'loading' });
  protected readonly drafts = signal<MovementItem[]>([]);
  protected readonly page = signal(1);
  protected readonly busy = signal<string | null>(null);
  protected readonly names = signal<ReadonlyMap<string, string>>(new Map());
  protected readonly periodControl = new FormControl<string | null>(null);
  protected readonly frequencyControl = new FormControl<string | null>(null);
  protected readonly frequencyOptions: SelectOption[] = FREQUENCIES.map((value) => ({
    value,
    label: this.translate.instant(`payroll.frequency.${value}`) as string
  }));
  protected readonly periodOptions = computed<SelectOption[]>(() => {
    const periods = this.periods();
    return periods.state === 'ready' ? periods.items.map((period) => ({ value: period.id, label: this.periodLabel(period) })) : [];
  });
  /** The period shown: the URL's when it exists, else the newest. */
  private readonly selected = computed<string | null>(() => {
    const periods = this.periods();
    if (periods.state !== 'ready' || periods.items.length === 0) return null;
    return periods.items.some((period) => period.id === this.periodo()) ? (this.periodo() as string) : periods.items[0].id;
  });
  protected readonly hasNext = computed(() => {
    const rows = this.rows();
    return rows.state === 'ready' && rows.hasNext;
  });
  /** The drafts (no fortnight yet) first, then the fortnight's movements. */
  protected readonly all = computed<MovementItem[]>(() => {
    const rows = this.rows();
    return rows.state === 'ready' ? [...this.drafts(), ...rows.items.filter((item) => item.status !== 'BORRADOR')] : [];
  });

  constructor() {
    this.periodControl.valueChanges.subscribe((id) => void this.setQuery({ periodo: id || null }));
    this.frequencyControl.valueChanges.subscribe((value) => void this.setQuery({ frecuencia: value || null }));
    void this.loadPeriods();
    effect(() => {
      const kind = this.kindOf();
      const period = this.selected();
      const frequency = this.frecuencia() ?? null;
      untracked(() => {
        this.periodControl.setValue(period, { emitEvent: false });
        this.frequencyControl.setValue(frequency, { emitEvent: false });
        this.page.set(1);
        if (kind && this.periods().state !== 'loading') void this.load();
      });
    });
  }

  /** "Volver a Control de personal" only when the list was opened from it (PAY-10); a menu entry has no back otherwise. */
  protected readonly backTarget = ((): PageOrigin | null => {
    const target = this.origin.back({ url: '/nomina/personal/control', label: this.translate.instant('payroll.control.title') as string });
    return target.fromOrigin ? target : null;
  })();

  protected tone = movementTone;

  /** A pending hire has no employee code yet: its slot holds the file's number (GAP-PAY-03). */
  protected pendingCode(code: string): boolean {
    return code.startsWith('EXP-');
  }

  protected actionsOf(movement: MovementItem): readonly MovementAction[] {
    return movementActions(movement, { userId: this.session.me()?.user?.id, can: (code) => this.session.can(code) });
  }

  protected nameOf(employeeId: string | null | undefined): string {
    return (employeeId && this.names().get(employeeId)) || '';
  }

  protected dates(m: MovementItem): string {
    if (!m.effectiveFrom) return '—';
    return m.effectiveTo ? `${formatDate(m.effectiveFrom)} - ${formatDate(m.effectiveTo)}` : formatDate(m.effectiveFrom);
  }

  protected periodLabel(period: PayrollPeriodResponse): string {
    const [year, month] = period.month.split('-');
    return this.translate.instant('payroll.movements.periodLabel', {
      kind: this.translate.instant(`payroll.attendance.kind.${period.kind}`),
      month: this.translate.instant(`payroll.attendance.month.${Number(month)}`),
      year
    }) as string;
  }

  private async setQuery(params: Record<string, string | null>): Promise<void> {
    await this.router.navigate([], { queryParams: params, queryParamsHandling: 'merge', replaceUrl: true });
  }

  protected setFrequency(value: string | null): void {
    this.frequencyControl.setValue(value);
  }

  protected goToPage(page: number): void {
    this.page.set(page);
    void this.load();
  }

  protected reload(): Promise<void> {
    return this.periods().state === 'ready' ? this.load() : this.loadPeriods();
  }

  private async loadPeriods(): Promise<void> {
    this.periods.set({ state: 'loading' });
    try {
      const answer = await firstValueFrom(this.api.listPayrollPeriods({ query: { size: 200 } }));
      this.periods.set({ state: 'ready', items: answer.items });
    } catch (error) {
      this.periods.set({ state: 'error', error: toApiError(error) });
      this.rows.set({ state: 'error', error: toApiError(error) });
    }
  }

  /** The kind's movements of the fortnight, and its drafts (no fortnight: a draft saves no dates). */
  private async load(): Promise<void> {
    const kind = this.kindOf();
    if (!kind) return;
    const period = this.selected();
    const frequency = (this.frecuencia() ?? null) as MovementItem['frequency'];
    this.rows.set({ state: 'loading' });
    try {
      const [fortnight, drafts] = await Promise.all([
        period
          ? firstValueFrom(
              this.api.listMovements({
                query: {
                  periodId: period,
                  kind: [kind],
                  ...(frequency ? { frequency: [frequency] } : {}),
                  sort: '-createdAt',
                  page: this.page(),
                  size: SIZE
                }
              })
            )
          : Promise.resolve({ items: [] as MovementItem[], page: { hasNext: false } }),
        firstValueFrom(this.api.listMovements({ query: { kind: [kind], status: ['BORRADOR'], sort: '-createdAt', size: SIZE } }))
      ]);
      this.drafts.set(drafts.items);
      this.rows.set({ state: 'ready', items: fortnight.items, hasNext: fortnight.page.hasNext });
      void this.loadNames([...drafts.items, ...fortnight.items]);
    } catch (error) {
      this.rows.set({ state: 'error', error: toApiError(error) });
    }
  }

  /** The list carries the employee's code only: the names are read from the files, once each (a gap the API could close). */
  private async loadNames(items: readonly MovementItem[]): Promise<void> {
    const known = this.names();
    const missing = [...new Set(items.map((item) => item.employeeId).filter((id): id is string => !!id && !known.has(id)))];
    if (missing.length === 0) return;
    const files = await Promise.allSettled(missing.map((id) => firstValueFrom(this.api.getLabourFile({ path: { id } }))));
    const next = new Map(known);
    files.forEach((file, index) => {
      if (file.status === 'fulfilled') next.set(missing[index], file.value.employee.name);
    });
    this.names.set(next);
  }

  protected open(m: MovementItem): void {
    this.dialog.open<MovementDetail, MovementDetailData>(MovementDetail, {
      ...dialogSize('lg'),
      data: { id: m.id, employeeName: this.nameOf(m.employeeId) || null }
    });
  }

  protected async record(kind: MovementKind): Promise<void> {
    await this.edit(kind, null, null);
  }

  protected async act(m: MovementItem, action: MovementAction): Promise<void> {
    if (this.busy()) return;
    if (action === 'withdraw' || action === 'discard') {
      const refresh = () => this.reload();
      await (action === 'withdraw' ? this.actions.withdraw(m, refresh) : this.actions.discard(m, refresh));
      return;
    }
    this.busy.set(m.id);
    try {
      // A movement's values are read now (a draft's typed ones, an Alta's from its file), with the version the save will send.
      const movement = await firstValueFrom(this.api.getMovement({ path: { id: m.id } }));
      this.busy.set(null);
      await this.edit(m.kind, movement, this.nameOf(m.employeeId) || null);
    } catch (error) {
      this.toast.error(errorKey(toApiError(error).code));
    } finally {
      this.busy.set(null);
    }
  }

  private async edit(kind: MovementKind, movement: MovementResponse | null, employeeName: string | null): Promise<void> {
    await runFromTrigger(this.dialogLock, async () => {
      const base = { ...dialogSize(kind === 'ALTA' ? 'xl' : 'md'), disableClose: kind === 'ALTA', autoFocus: 'first-tabbable' as const };
      const result: Result =
        kind === 'ALTA'
          ? await firstValueFrom(
              this.dialog.open<HireDialog, HireDialogData, Result>(HireDialog, { ...base, data: { movement } }).afterClosed()
            )
          : kind === 'BAJA'
            ? await firstValueFrom(
                this.dialog
                  .open<TerminationDialog, TerminationDialogData, Result>(TerminationDialog, { ...base, data: { movement, employeeName } })
                  .afterClosed()
              )
            : await firstValueFrom(
                this.dialog
                  .open<SuspensionDialog, SuspensionDialogData, Result>(SuspensionDialog, { ...base, data: { movement, employeeName } })
                  .afterClosed()
              );
      if (!result) return;
      if (result === 'conflict') {
        this.toast.error('payroll.movements.conflict');
        await this.reload();
        return;
      }
      this.toast.success(
        result.status === 'BORRADOR'
          ? 'payroll.movements.done.draftSaved'
          : movement?.status === 'REGISTRADA'
            ? 'payroll.movements.done.corrected'
            : 'payroll.movements.done.registered',
        { number: result.number }
      );
      // A registered movement belongs to the fortnight its date falls in: show that one.
      if (result.periodId && result.periodId !== this.selected()) await this.setQuery({ periodo: result.periodId });
      else await this.reload();
    });
  }
}
