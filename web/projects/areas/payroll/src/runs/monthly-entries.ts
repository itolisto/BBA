import { ChangeDetectionStrategy, Component, computed, effect, inject, input, signal } from '@angular/core';
import { MatDialog } from '@angular/material/dialog';
import type { MonthlyEntryRow, PayrollRunResponse } from '@bba/api';
import { PrlApi } from '@bba/api/prl';
import { ActionLock, SessionStore, type ApiError, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  CardComponent,
  ConfirmDialogService,
  ErrorStateComponent,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  ToastService,
  dialogSize,
  formatMoney,
  quantityText
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { MonthlyEntryDialog, type MonthlyEntryDialogData } from './monthly-entry-dialog';
import { canEditEntries, entryTone, showsEntries } from './monthly-entry-rules';
import { runFromTrigger } from '../run-from-trigger';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; rows: readonly MonthlyEntryRow[] };

/**
 * "Novedades del mes" of the month's closing run (UC-PRL-086, UC-PRL-095, UC-PRL-087; T-PRL-RUN RUN-3, BR-PRL-057): the fixed-salary
 * files the period closes, each with its standing extra bonus and productivity and the month's entry that replaces them (overtime hours,
 * bonus, productivity). While the run is a draft the preparer saves or discards entries; the run is recomputed afterwards, since an entry
 * saved after the computation holds the submission back. Once the run is sent the entries are frozen with it and shown read-only.
 */
@Component({
  selector: 'bba-monthly-entries-panel',
  imports: [
    BannerComponent,
    ButtonComponent,
    CardComponent,
    ErrorStateComponent,
    SpinnerComponent,
    StatusTagComponent,
    TableComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (shown()) {
      <bba-card [heading]="'payroll.runs.entries.title' | translate">
        <div class="stack" data-testid="monthly-entries">
          @let state = load();
          @switch (state.state) {
            @case ('loading') {
              <bba-spinner [label]="'payroll.runs.entries.loading' | translate" />
            }
            @case ('error') {
              <bba-error-state [error]="state.error" (retry)="reload()" />
            }
            @case ('ready') {
              @if (editing()) {
                <p class="text-secondary">{{ 'payroll.runs.entries.intro' | translate }}</p>
              } @else {
                <bba-banner tone="info" data-testid="entries-readonly">{{ 'payroll.runs.entries.readonly' | translate }}</bba-banner>
              }
              @if (state.rows.length === 0) {
                <p class="text-secondary" data-testid="entries-empty">{{ 'payroll.runs.entries.empty' | translate }}</p>
              } @else {
                <bba-table data-testid="entries-table" [label]="'payroll.runs.entries.title' | translate">
                  <thead>
                    <tr>
                      <th scope="col">{{ 'payroll.fields.employeeCode' | translate }}</th>
                      <th scope="col" class="num">{{ 'payroll.runs.entries.hours' | translate }}</th>
                      <th scope="col" class="num">{{ 'payroll.runs.entries.bonus' | translate }}</th>
                      <th scope="col" class="num hide-sm">{{ 'payroll.runs.entries.productivity' | translate }}</th>
                      <th scope="col">{{ 'payroll.runs.entries.status' | translate }}</th>
                      <th scope="col">
                        <span class="visually-hidden">{{ 'payroll.runs.entries.actions' | translate }}</span>
                      </th>
                    </tr>
                  </thead>
                  <tbody>
                    @for (row of state.rows; track row.employeeId) {
                      <tr data-testid="entry-row" [attr.data-code]="row.code" [attr.data-status]="row.entry?.status ?? 'NONE'">
                        <th scope="row">
                          <span class="mono code">{{ row.code }}</span>
                          <span class="text-secondary name">{{ row.name }}</span>
                        </th>
                        @if (row.entry; as entry) {
                          <td class="num" data-testid="entry-hours-cell">{{ hours(entry.overtimeHours) }}</td>
                          <td class="num" data-testid="entry-bonus-cell">{{ money(entry.extraBonus) }}</td>
                          <td class="num hide-sm" data-testid="entry-productivity-cell">{{ money(entry.productivity) }}</td>
                          <td>
                            <bba-status-tag
                              [tone]="tone(entry.status)"
                              [label]="'payroll.runs.entries.statuses.' + entry.status | translate"
                            />
                          </td>
                        } @else {
                          <td class="num text-secondary">{{ hours(0) }}</td>
                          <td class="num text-secondary" data-testid="entry-bonus-cell">{{ money(row.standing.extraBonus) }}</td>
                          <td class="num text-secondary hide-sm" data-testid="entry-productivity-cell">
                            {{ money(row.standing.productivity) }}
                          </td>
                          <td class="text-secondary">{{ 'payroll.runs.entries.standing' | translate }}</td>
                        }
                        <td class="cell-nowrap">
                          @if (editing() && (!row.entry || row.entry.status === 'BORRADOR')) {
                            <bba-button
                              data-testid="entry-edit"
                              variant="text"
                              icon="edit"
                              [label]="'payroll.runs.entries.edit' | translate"
                              [disabled]="dialogLock.running()"
                              (clicked)="edit(row)"
                            />
                          }
                          @if (editing() && row.entry && row.entry.status === 'BORRADOR') {
                            <bba-button
                              data-testid="entry-discard"
                              variant="text"
                              icon="close"
                              [label]="'payroll.runs.entries.discard' | translate"
                              [disabled]="dialogLock.running()"
                              (clicked)="discard(row)"
                            />
                          }
                        </td>
                      </tr>
                    }
                  </tbody>
                </bba-table>
              }
            }
          }
        </div>
      </bba-card>
    }
  `,
  styles: `
    @use 'breakpoints' as bp;

    .stack {
      display: grid;
      gap: var(--space-3);
    }
    .code {
      display: block;
    }
    .name {
      display: block;
    }
    .num {
      text-align: end;
      font-variant-numeric: tabular-nums;
    }
    .hide-sm {
      @include bp.down(sm) {
        display: none;
      }
    }
  `
})
export class MonthlyEntriesPanel {
  readonly run = input.required<PayrollRunResponse>();
  /** The page's read of the run, after an entry was saved or discarded (its computation may now be stale). */
  readonly reloadRun = input.required<() => Promise<unknown>>();

  private readonly api = inject(PrlApi);
  private readonly dialog = inject(MatDialog);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  private readonly session = inject(SessionStore);
  /** From the press of a button that opens a dialog until the page is read again (GEN-10). */
  protected readonly dialogLock = new ActionLock();

  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly shown = computed(() => showsEntries(this.run()));
  protected readonly editing = computed(() => canEditEntries(this.run(), this.session.can('payroll.prepare')));

  private readonly version = computed(() => this.run().version);

  constructor() {
    // Read again whenever the run moves (a recomputation, a submission freezing the entries, a return thawing them).
    effect(() => {
      this.version();
      if (this.shown()) void this.reload();
    });
  }

  protected tone(status: string) {
    return entryTone(status);
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  protected hours(thousandths: number): string {
    return quantityText(thousandths);
  }

  protected async reload(): Promise<void> {
    const periodId = this.run().periodId;
    try {
      const answer = await firstValueFrom(this.api.listMonthlyEntries({ path: { id: periodId } }));
      this.load.set({ state: 'ready', rows: answer.items });
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  protected async edit(row: MonthlyEntryRow): Promise<void> {
    await runFromTrigger(this.dialogLock, async () => {
      const data: MonthlyEntryDialogData = { periodId: this.run().periodId, row };
      const done: unknown = await firstValueFrom(this.dialog.open(MonthlyEntryDialog, { ...dialogSize('md'), data }).afterClosed());
      if (!done) return;
      this.toast.success(this.translate.instant('payroll.runs.entries.saved'));
      await this.refresh();
    });
  }

  protected discard(row: MonthlyEntryRow): void {
    const entry = row.entry;
    if (!entry) return;
    this.confirm
      .confirm({
        title: 'payroll.runs.entries.discardTitle',
        message: 'payroll.runs.entries.discardMessage',
        params: { code: row.code },
        tone: 'warn',
        confirmLabel: 'payroll.runs.entries.discard',
        icon: 'close',
        refresh: this.refresh,
        action: () => this.api.discardMonthlyEntry({ path: { id: entry.id }, header: { 'If-Match': `"${entry.version}"` } })
      })
      .subscribe((done) => {
        if (!done) return;
        this.toast.success(this.translate.instant('payroll.runs.entries.discarded'));
      });
  }

  /** The entries and the run, both read again. */
  private readonly refresh = (): Promise<unknown> => Promise.all([this.reload(), this.reloadRun()()]);
}
