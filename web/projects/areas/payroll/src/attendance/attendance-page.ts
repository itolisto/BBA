import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { MatDialog } from '@angular/material/dialog';
import { ActivatedRoute, Router } from '@angular/router';
import type { AttendanceRowItem, PayrollPeriodAttendanceResponse, PayrollPeriodResponse } from '@bba/api';
import { PrlApi } from '@bba/api/prl';
import { ActionLock, type ApiError, SessionStore, toApiError } from '@bba/core';
import {
  ButtonComponent,
  CardComponent,
  ConfirmDialogService,
  EmptyStateComponent,
  ErrorStateComponent,
  PageHeaderComponent,
  type SelectOption,
  SelectComponent,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  ToastService,
  dialogSize,
  formatDate,
  formatInstant,
  quantityText
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { NOVELTY_STATUS_TONE, type NoveltyStatus, markOf, noveltyUnit, periodDays } from './attendance-rules';
import { CorrectDialog, type CorrectDialogData } from './correct-dialog';
import { ImportDialog, type ImportDialogData } from './import-dialog';
import { NoveltiesDialog, type NoveltiesDialogData } from './novelties-dialog';
import { OpenPeriodDialog } from './open-period-dialog';
import { runFromTrigger } from '../run-from-trigger';

type Load =
  | { state: 'loading' }
  | { state: 'error'; error: ApiError }
  | { state: 'empty' }
  | { state: 'ready'; periods: PayrollPeriodResponse[]; attendance: PayrollPeriodAttendanceResponse };

interface MatrixLine {
  fileId: string;
  code: string;
  name: string | null;
  cells: { day: string; marks: string; holiday: boolean; rest: boolean }[];
}

/**
 * "Asistencia y novedades" (UC-PRL-010..016, UC-PRL-047; slice 20c; V231's "Asistencia integrada", `btAttendancePanel`): the
 * company's pay periods, newest first, one chosen (`?periodo=`); its attendance as a matrix of guards by day (T a shift, R a relief,
 * A an absence; holidays and rest days marked), the rows with "Corregir", each employee's totals and novedades. Human resources
 * (`payroll.attendance`) open a period, import the attendance app's file, correct a row and record novedades while it is not
 * validated; the operations head (`payroll.validate`) validates it when none of it was theirs, and reopens it with a reason. Beside the
 * novedades it shows each employee's days of approved staff documents (`documentDays`, N-40: a suspension, an unpaid absence) that the run
 * adds to the absences. No salary is shown here (BR-PRL-019).
 */
@Component({
  selector: 'bba-attendance-page',
  imports: [
    PageHeaderComponent,
    ButtonComponent,
    CardComponent,
    SelectComponent,
    TableComponent,
    SpinnerComponent,
    ErrorStateComponent,
    EmptyStateComponent,
    StatusTagComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-page-header [title]="'payroll.attendance.title' | translate" [subtitle]="'payroll.attendance.subtitle' | translate">
      <div actions>
        @if (session.can('payroll.attendance')) {
          <bba-button
            variant="outlined"
            icon="calendar_add_on"
            data-testid="open-period"
            [label]="'payroll.attendance.openPeriod' | translate"
            [disabled]="dialogLock.running()"
            (clicked)="openPeriod()"
          />
        }
      </div>
    </bba-page-header>

    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'payroll.attendance.loading' | translate" />
      }
      @case ('error') {
        <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
      }
      @case ('empty') {
        <bba-empty-state
          icon="event"
          [title]="'payroll.attendance.emptyTitle' | translate"
          [body]="'payroll.attendance.emptyBody' | translate"
        />
      }
      @default {
        @let ready = $any(load());
        @let period = ready.attendance.period;
        <div class="bar">
          <bba-select
            class="period"
            data-testid="period-select"
            [label]="'payroll.attendance.period' | translate"
            [control]="periodControl"
            [options]="periodOptions()"
          />
          <div class="actions">
            @if (session.can('payroll.attendance') && period.noveltyStatus !== 'VALIDADO') {
              <bba-button
                variant="outlined"
                icon="upload"
                data-testid="import-attendance"
                [label]="'payroll.attendance.import' | translate"
                [disabled]="dialogLock.running()"
                (clicked)="importFile(period)"
              />
              <bba-button
                variant="outlined"
                icon="work_history"
                data-testid="record-novelties"
                [label]="'payroll.attendance.novelties' | translate"
                [disabled]="dialogLock.running()"
                (clicked)="novelties(period, null)"
              />
            }
            @if (session.can('payroll.validate') && period.noveltyStatus !== 'VALIDADO') {
              <bba-button
                variant="filled"
                icon="task_alt"
                data-testid="validate-period"
                [disabled]="period.contributed || dialogLock.running()"
                [label]="'payroll.attendance.validate' | translate"
                (clicked)="validate(period)"
              />
            }
            @if (session.can('payroll.validate') && period.noveltyStatus === 'VALIDADO') {
              <bba-button
                variant="outlined"
                icon="lock_open"
                data-testid="reopen-period"
                [label]="'payroll.attendance.reopen' | translate"
                [disabled]="dialogLock.running()"
                (clicked)="reopen(period)"
              />
            }
          </div>
        </div>

        <bba-card data-testid="period-summary">
          <div class="summary">
            <bba-status-tag
              data-testid="period-status"
              [tone]="tone(period.noveltyStatus)"
              [label]="'payroll.attendance.status.' + period.noveltyStatus | translate"
            />
            <span>{{ 'payroll.attendance.range' | translate: { from: date(period.startDate), to: date(period.endDate) } }}</span>
            @if (period.validatedAt) {
              <span class="text-secondary" data-testid="period-validated">
                {{
                  'payroll.attendance.validatedBy' | translate: { name: period.validatedByName ?? '—', at: dateTime(period.validatedAt) }
                }}
              </span>
            }
            @if (period.noveltyStatus === 'REABIERTO') {
              <span class="text-secondary" data-testid="period-reopened">
                {{ 'payroll.attendance.reopenedBy' | translate: { name: period.reopenedByName ?? '—', reason: period.reopenReason } }}
              </span>
            }
            @if (session.can('payroll.validate') && period.contributed && period.noveltyStatus !== 'VALIDADO') {
              <span class="text-secondary" data-testid="period-contributed">{{ 'payroll.attendance.contributed' | translate }}</span>
            }
          </div>
        </bba-card>

        <section class="section">
          <h2 class="heading">{{ 'payroll.attendance.matrix' | translate }}</h2>
          @if (matrix().length === 0) {
            <p class="text-secondary" data-testid="matrix-empty">{{ 'payroll.attendance.noRows' | translate }}</p>
          } @else {
            <p class="text-secondary legend" data-testid="matrix-legend">
              {{ 'payroll.attendance.legend' | translate }}
              <span class="swatch holiday" aria-hidden="true"></span>{{ 'payroll.attendance.holiday' | translate }}
              <span class="swatch rest" aria-hidden="true"></span>{{ 'payroll.attendance.restDay' | translate }}
            </p>
            <div class="scroll" data-testid="matrix-scroll">
              <bba-table data-testid="attendance-matrix" [label]="'payroll.attendance.matrix' | translate">
                <thead>
                  <tr>
                    <th scope="col">{{ 'payroll.fields.employeeCode' | translate }}</th>
                    @for (day of days(); track day) {
                      <th scope="col" class="day" [class.holiday]="dayKind(day) === 'holiday'" [class.rest]="dayKind(day) === 'rest'">
                        {{ day.slice(8) }}
                      </th>
                    }
                  </tr>
                </thead>
                <tbody>
                  @for (line of matrix(); track line.fileId) {
                    <tr data-testid="matrix-row" [attr.data-code]="line.code">
                      <th scope="row" class="cell-nowrap">
                        <span class="mono code">{{ line.code }}</span>
                        <span class="text-secondary name">{{ line.name }}</span>
                      </th>
                      @for (cell of line.cells; track cell.day) {
                        <td class="day mono" [class.holiday]="cell.holiday" [class.rest]="cell.rest" [attr.data-day]="cell.day">
                          {{ cell.marks }}
                        </td>
                      }
                    </tr>
                  }
                </tbody>
              </bba-table>
            </div>
          }
        </section>

        @if (ready.attendance.rows.length > 0) {
          <section class="section">
            <h2 class="heading">{{ 'payroll.attendance.rows' | translate }}</h2>
            <bba-table data-testid="attendance-rows" [label]="'payroll.attendance.rows' | translate">
              <thead>
                <tr>
                  <th scope="col">{{ 'payroll.fields.employeeCode' | translate }}</th>
                  <th scope="col">{{ 'payroll.attendance.date' | translate }}</th>
                  <th scope="col">{{ 'payroll.attendance.post' | translate }}</th>
                  <th scope="col">{{ 'payroll.attendance.kindColumn' | translate }}</th>
                  <th scope="col" class="num">{{ 'payroll.attendance.hours' | translate }}</th>
                  <th scope="col" class="hide-sm">{{ 'payroll.attendance.reason' | translate }}</th>
                  <th scope="col">
                    <span class="visually-hidden">{{ 'payroll.attendance.actions' | translate }}</span>
                  </th>
                </tr>
              </thead>
              <tbody>
                @for (row of ready.attendance.rows; track row.id) {
                  <tr data-testid="attendance-row" [attr.data-code]="row.employeeCode" [attr.data-day]="row.date">
                    <td class="mono cell-nowrap">{{ row.employeeCode }}</td>
                    <td class="cell-nowrap">
                      {{ date(row.date) }}
                      @if (row.holiday) {
                        <span class="text-secondary">· {{ 'payroll.attendance.holiday' | translate }}</span>
                      }
                    </td>
                    <td>
                      <span class="mono">{{ row.contractReference }}-{{ row.lineNumber }}</span>
                      @if (row.postDescription) {
                        <span class="text-secondary item">{{ row.postDescription }}</span>
                      }
                    </td>
                    <td>{{ 'payroll.attendance.mark.' + mark(row) | translate }}</td>
                    <td class="num">{{ hours(row.hours) }}</td>
                    <td class="hide-sm">{{ row.correctedReason }}</td>
                    <td class="cell-nowrap">
                      @if (session.can('payroll.attendance') && period.noveltyStatus !== 'VALIDADO') {
                        <bba-button
                          variant="text"
                          icon="edit"
                          data-testid="correct-row"
                          [label]="'payroll.attendance.correct' | translate"
                          [disabled]="dialogLock.running()"
                          (clicked)="correct(period, row)"
                        />
                      }
                    </td>
                  </tr>
                }
              </tbody>
            </bba-table>
          </section>

          <section class="section">
            <h2 class="heading">{{ 'payroll.attendance.totals' | translate }}</h2>
            <bba-table data-testid="attendance-totals" [label]="'payroll.attendance.totals' | translate">
              <thead>
                <tr>
                  <th scope="col">{{ 'payroll.fields.employeeCode' | translate }}</th>
                  <th scope="col" class="num">{{ 'payroll.attendance.shiftHours' | translate }}</th>
                  <th scope="col" class="num">{{ 'payroll.attendance.reliefHours' | translate }}</th>
                  <th scope="col" class="num">{{ 'payroll.attendance.absences' | translate }}</th>
                  <th scope="col" class="num">{{ 'payroll.attendance.holidayHours' | translate }}</th>
                </tr>
              </thead>
              <tbody>
                @for (total of ready.attendance.totals; track total.fileId) {
                  <tr data-testid="total-row" [attr.data-code]="total.employeeCode">
                    <th scope="row">
                      <span class="mono code">{{ total.employeeCode }}</span>
                      <span class="text-secondary name">{{ total.employeeName }}</span>
                    </th>
                    <td class="num">{{ hours(total.shiftHours) }}</td>
                    <td class="num">{{ hours(total.reliefHours) }}</td>
                    <td class="num">{{ total.absences }}</td>
                    <td class="num">{{ hours(total.holidayHours) }}</td>
                  </tr>
                }
              </tbody>
            </bba-table>
          </section>
        }

        <section class="section">
          <h2 class="heading">{{ 'payroll.attendance.noveltiesTitle' | translate }}</h2>
          @if (ready.attendance.novelties.length === 0) {
            <p class="text-secondary" data-testid="novelties-empty">{{ 'payroll.attendance.noNovelties' | translate }}</p>
          } @else {
            <bba-table data-testid="novelties" [label]="'payroll.attendance.noveltiesTitle' | translate">
              <thead>
                <tr>
                  <th scope="col">{{ 'payroll.fields.employeeCode' | translate }}</th>
                  <th scope="col">{{ 'payroll.attendance.noveltyItems' | translate }}</th>
                  <th scope="col">
                    <span class="visually-hidden">{{ 'payroll.attendance.actions' | translate }}</span>
                  </th>
                </tr>
              </thead>
              <tbody>
                @for (employee of ready.attendance.novelties; track employee.fileId) {
                  <tr data-testid="novelty-row" [attr.data-code]="employee.employeeCode">
                    <th scope="row">
                      <span class="mono code">{{ employee.employeeCode }}</span>
                      <span class="text-secondary name">{{ employee.employeeName }}</span>
                    </th>
                    <td>
                      @for (item of employee.items; track item.kind) {
                        <span class="item" data-testid="novelty-item">
                          {{ 'payroll.attendance.noveltyKind.' + item.kind | translate }}:
                          {{ 'payroll.attendance.unit.' + unit(item.kind) | translate: { value: hours(item.quantity) } }}
                        </span>
                      }
                    </td>
                    <td class="cell-nowrap">
                      @if (session.can('payroll.attendance') && period.noveltyStatus !== 'VALIDADO') {
                        <bba-button
                          variant="text"
                          icon="edit"
                          data-testid="edit-novelties"
                          [label]="'payroll.attendance.editNovelties' | translate"
                          [disabled]="dialogLock.running()"
                          (clicked)="novelties(period, employee.fileId)"
                        />
                      }
                    </td>
                  </tr>
                }
              </tbody>
            </bba-table>
          }
        </section>

        <section class="section" data-testid="document-days-section">
          <h2 class="heading">{{ 'payroll.attendance.documentsTitle' | translate }}</h2>
          <p class="text-secondary legend">{{ 'payroll.attendance.documentsNote' | translate }}</p>
          @if (period.documentDays.length === 0) {
            <p class="text-secondary" data-testid="document-days-empty">{{ 'payroll.attendance.noDocuments' | translate }}</p>
          } @else {
            <bba-table data-testid="document-days" [label]="'payroll.attendance.documentsTitle' | translate">
              <thead>
                <tr>
                  <th scope="col">{{ 'payroll.fields.employeeCode' | translate }}</th>
                  <th scope="col" class="num">{{ 'payroll.attendance.documentDays' | translate }}</th>
                  <th scope="col" class="num hide-sm">{{ 'payroll.attendance.documentCount' | translate }}</th>
                </tr>
              </thead>
              <tbody>
                @for (item of period.documentDays; track item.employeeId) {
                  <tr data-testid="document-days-row" [attr.data-code]="item.employeeCode">
                    <th scope="row" class="mono code">{{ item.employeeCode }}</th>
                    <td class="num" data-testid="document-days-value">
                      {{ 'payroll.attendance.unit.days' | translate: { value: hours(item.days) } }}
                    </td>
                    <td class="num hide-sm">{{ item.documents.length }}</td>
                  </tr>
                }
              </tbody>
            </bba-table>
          }
        </section>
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
    .bar {
      display: flex;
      flex-wrap: wrap;
      gap: var(--space-3);
      align-items: center;
      justify-content: space-between;
    }
    .period {
      flex: 0 1 22rem;
      @include bp.down(xs) {
        flex: 1 1 100%;
      }
    }
    .actions {
      display: flex;
      flex-wrap: wrap;
      gap: var(--space-2);
    }
    .summary {
      display: flex;
      flex-wrap: wrap;
      gap: var(--space-3);
      align-items: center;
    }
    .section {
      display: flex;
      flex-direction: column;
      gap: var(--space-2);
    }
    .heading {
      margin: 0;
      font-size: var(--font-size-subheading);
    }
    .legend {
      margin: 0;
    }
    /* A shadow at the edge that still has columns behind it, so the scroll is seen at 768. */
    .scroll {
      overflow-x: auto;
      background:
        linear-gradient(to right, var(--bg-surface) 30%, transparent) left center / var(--space-6) 100% no-repeat local,
        linear-gradient(to left, var(--bg-surface) 30%, transparent) right center / var(--space-6) 100% no-repeat local,
        linear-gradient(to right, var(--border-strong), transparent) left center / var(--space-2) 100% no-repeat scroll,
        linear-gradient(to left, var(--border-strong), transparent) right center / var(--space-2) 100% no-repeat scroll;
    }
    .day {
      text-align: center;
      min-width: calc(var(--space-8) - var(--space-1));
      padding-inline: var(--space-1);
    }
    .holiday {
      background: var(--warning-bg);
    }
    .rest {
      background: var(--bg-selected);
    }
    .swatch {
      display: inline-block;
      inline-size: var(--space-3);
      block-size: var(--space-3);
      margin-inline: var(--space-2) var(--space-1);
      border: 1px solid var(--border-strong);
      vertical-align: middle;
    }
    .code {
      color: var(--text-primary);
      font-weight: var(--font-weight-semibold);
    }
    .name {
      display: block;
    }
    .num {
      text-align: end;
      font-variant-numeric: tabular-nums;
    }
    .item {
      display: block;
    }
    .hide-sm {
      @include bp.down(sm) {
        display: none;
      }
    }
  `
})
export class AttendancePage implements OnInit {
  protected readonly session = inject(SessionStore);
  private readonly api = inject(PrlApi);
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);
  private readonly dialog = inject(MatDialog);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  private readonly destroyRef = inject(DestroyRef);
  /** From the press of a button that opens a dialog until the page is read again (GEN-10). */
  protected readonly dialogLock = new ActionLock();

  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly periodControl = new FormControl<string | null>(null);

  protected readonly periodOptions = computed<SelectOption[]>(() => {
    const load = this.load();
    if (load.state !== 'ready') return [];
    return load.periods.map((period) => ({ value: period.id, label: this.periodLabel(period) }));
  });

  protected readonly days = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? periodDays(load.attendance.period.startDate, load.attendance.period.endDate) : [];
  });

  /** One line per employee with rows, in the rows' order (by code); each day's marks joined. */
  protected readonly matrix = computed<MatrixLine[]>(() => {
    const load = this.load();
    if (load.state !== 'ready') return [];
    const days = this.days();
    const lines = new Map<string, MatrixLine>();
    for (const row of load.attendance.rows) {
      let line = lines.get(row.fileId);
      if (!line) {
        line = {
          fileId: row.fileId,
          code: row.employeeCode,
          name: row.employeeName ?? null,
          cells: days.map((day) => ({ day, marks: '', holiday: false, rest: false }))
        };
        lines.set(row.fileId, line);
      }
      const cell = line.cells.find((candidate) => candidate.day === row.date);
      if (!cell) continue;
      cell.marks = cell.marks ? `${cell.marks} ${markOf(row)}` : markOf(row);
      cell.holiday ||= row.holiday;
      cell.rest ||= row.restDay;
    }
    return [...lines.values()];
  });

  ngOnInit(): void {
    this.route.queryParamMap.pipe(takeUntilDestroyed(this.destroyRef)).subscribe((params) => void this.fetch(params.get('periodo')));
    this.periodControl.valueChanges.pipe(takeUntilDestroyed(this.destroyRef)).subscribe((id) => {
      if (id && id !== this.route.snapshot.queryParamMap.get('periodo')) {
        void this.router.navigate([], { queryParams: { periodo: id }, queryParamsHandling: 'merge' });
      }
    });
  }

  protected reload(): Promise<void> {
    return this.fetch(this.route.snapshot.queryParamMap.get('periodo'));
  }

  private async fetch(chosen: string | null): Promise<void> {
    this.load.set({ state: 'loading' });
    try {
      const list = await firstValueFrom(this.api.listPayrollPeriods({ query: { size: 200 } }));
      if (list.items.length === 0) {
        this.load.set({ state: 'empty' });
        return;
      }
      const id = list.items.some((period) => period.id === chosen) ? (chosen as string) : list.items[0].id;
      const attendance = await firstValueFrom(this.api.getPayrollAttendance({ path: { id } }));
      this.periodControl.setValue(id, { emitEvent: false });
      this.load.set({ state: 'ready', periods: list.items, attendance });
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  protected async openPeriod(): Promise<void> {
    await runFromTrigger(this.dialogLock, async () => {
      const period: PayrollPeriodResponse | undefined = await firstValueFrom(
        this.dialog.open(OpenPeriodDialog, { ...dialogSize('sm') }).afterClosed()
      );
      if (!period) return;
      this.toast.success(this.translate.instant('payroll.attendance.opened'));
      await this.router.navigate([], { queryParams: { periodo: period.id }, queryParamsHandling: 'merge' });
      await this.reload();
    });
  }

  protected async importFile(period: PayrollPeriodResponse): Promise<void> {
    await runFromTrigger(this.dialogLock, async () => {
      const data: ImportDialogData = { period };
      const done: unknown = await firstValueFrom(this.dialog.open(ImportDialog, { ...dialogSize('md'), data }).afterClosed());
      if (!done) return;
      this.toast.success(this.translate.instant('payroll.attendance.imported'));
      await this.reload();
    });
  }

  protected async correct(period: PayrollPeriodResponse, row: AttendanceRowItem): Promise<void> {
    await runFromTrigger(this.dialogLock, async () => {
      const data: CorrectDialogData = { period, row };
      const done: unknown = await firstValueFrom(this.dialog.open(CorrectDialog, { ...dialogSize('sm'), data }).afterClosed());
      if (!done) return;
      this.toast.success(this.translate.instant('payroll.attendance.corrected'));
      await this.reload();
    });
  }

  protected async novelties(period: PayrollPeriodResponse, fileId: string | null): Promise<void> {
    await runFromTrigger(this.dialogLock, async () => {
      const load = this.load();
      if (load.state !== 'ready') return;
      const data: NoveltiesDialogData = { period, fileId, current: load.attendance.novelties };
      const done: unknown = await firstValueFrom(this.dialog.open(NoveltiesDialog, { ...dialogSize('md'), data }).afterClosed());
      if (!done) return;
      this.toast.success(this.translate.instant('payroll.attendance.noveltiesSaved'));
      await this.reload();
    });
  }

  protected validate(period: PayrollPeriodResponse): void {
    this.confirm
      .confirm({
        title: 'payroll.attendance.validateTitle',
        message: 'payroll.attendance.validateMessage',
        warning: 'payroll.attendance.validateWarning',
        params: { period: this.periodLabel(period) },
        confirmLabel: 'payroll.attendance.validateConfirm',
        icon: 'task_alt',
        refresh: () => this.reload(),
        action: () => this.api.validatePayrollPeriod({ path: { id: period.id }, header: { 'If-Match': `"${period.version}"` } })
      })
      .subscribe((done) => {
        if (!done) return;
        this.toast.success(this.translate.instant('payroll.attendance.validated'));
      });
  }

  protected reopen(period: PayrollPeriodResponse): void {
    this.confirm
      .confirm({
        title: 'payroll.attendance.reopenTitle',
        message: 'payroll.attendance.reopenMessage',
        params: { period: this.periodLabel(period) },
        tone: 'warn',
        confirmLabel: 'payroll.attendance.reopenConfirm',
        icon: 'lock_open',
        reason: { label: 'payroll.attendance.reopenReason', maxLength: 200, singleLine: true },
        refresh: () => this.reload(),
        action: (reason) =>
          this.api.reopenPayrollPeriod(
            { path: { id: period.id }, header: { 'If-Match': `"${period.version}"` } },
            { reason: reason.trim() }
          )
      })
      .subscribe((done) => {
        if (!done) return;
        this.toast.success(this.translate.instant('payroll.attendance.reopened'));
      });
  }

  protected periodLabel(period: PayrollPeriodResponse): string {
    const [year, month] = period.month.split('-');
    const monthName = this.translate.instant(`payroll.attendance.month.${Number(month)}`);
    return this.translate.instant('payroll.attendance.periodLabel', {
      kind: this.translate.instant(`payroll.attendance.kind.${period.kind}`),
      month: monthName,
      year
    });
  }

  /** The kind of a day's column: a holiday or a rest day of any guard, for the header and the legend. */
  protected dayKind(day: string): 'holiday' | 'rest' | null {
    const cells = this.matrix().map((line) => line.cells.find((cell) => cell.day === day));
    if (cells.some((cell) => cell?.holiday)) return 'holiday';
    return cells.some((cell) => cell?.rest) ? 'rest' : null;
  }

  protected tone(status: string) {
    return NOVELTY_STATUS_TONE[status as NoveltyStatus];
  }

  protected mark(row: AttendanceRowItem): string {
    return markOf(row);
  }

  protected unit(kind: string): string {
    return noveltyUnit(kind as Parameters<typeof noveltyUnit>[0]);
  }

  protected hours(thousandths: number): string {
    return quantityText(thousandths);
  }

  protected date(iso: string): string {
    return formatDate(iso);
  }

  protected dateTime(iso: string): string {
    return formatInstant(iso);
  }
}
