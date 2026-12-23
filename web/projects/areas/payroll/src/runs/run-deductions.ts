import { ChangeDetectionStrategy, Component, computed, effect, inject, input, signal } from '@angular/core';
import { MatDialog } from '@angular/material/dialog';
import type {
  PayrollRunResponse,
  RunDeductionResponse,
  RunEmployeeResponse,
  RunIsrEntryResponse,
  RunSalaryAdvanceEmployee
} from '@bba/api';
import { PrlApi } from '@bba/api/prl';
import { ActionLock, type ApiError, SessionStore, runFromTrigger, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  CardComponent,
  ErrorStateComponent,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  ToastService,
  dialogSize,
  formatMoney
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { DeductionDialog, type DeductionDialogData } from './deduction-dialog';
import { type AdvanceSummary, amountOf, canEditDeductions, showsDeductions, summarize } from './deduction-rules';
import { IsrDialog, type IsrDialogData } from './isr-dialog';

interface Ready {
  readonly state: 'ready';
  readonly advances: ReadonlyMap<string, RunSalaryAdvanceEmployee>;
  /** What the run stores, by labour file (UC-PRL-127): the dialogs start from it, so a save never replaces what the person did not see. */
  readonly deductions: ReadonlyMap<string, RunDeductionResponse>;
  readonly isr: ReadonlyMap<string, RunIsrEntryResponse>;
}

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | Ready;

const NO_ADVANCES: AdvanceSummary = { discounted: 0, deferred: 0, undecided: 0, claimed: 0 };

/**
 * "Descuentos del mes" of the month's closing run (UC-PRL-088, UC-PRL-089, UC-PRL-090; T-PRL-RUN RUN-4, BR-PRL-058..061): for each
 * employee the judicial withholding, the loan's instalment, the association fee and the ISR the run holds now, and what stands of the
 * salary advances open for the month. While the run is a draft the preparer opens "Descuentos" (the judicial amount, the loan and fee
 * overrides, the decision on each advance) or "ISR del mes" (the operator's amount) of an employee; the run is recomputed afterwards, since
 * a change saved after the computation holds the submission back. The figures are the run's lines as last computed; the dialogs start from
 * the rows the run stores (UC-PRL-127), since a save replaces the employee's whole row.
 */
@Component({
  selector: 'bba-run-deductions-panel',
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
      <bba-card [heading]="'payroll.runs.deductions.title' | translate">
        <div class="stack" data-testid="run-deductions">
          @let state = load();
          @switch (state.state) {
            @case ('loading') {
              <bba-spinner [label]="'payroll.runs.deductions.loading' | translate" />
            }
            @case ('error') {
              <bba-error-state [error]="state.error" (retry)="reload()" />
            }
            @case ('ready') {
              @if (editing()) {
                <p class="text-secondary">{{ 'payroll.runs.deductions.intro' | translate }}</p>
                @if (undecided(state.advances) > 0) {
                  <bba-banner tone="warning" data-testid="advances-undecided" [attr.data-count]="undecided(state.advances)">{{
                    'payroll.runs.deductions.undecidedBanner' | translate: { count: undecided(state.advances) }
                  }}</bba-banner>
                }
              } @else {
                <bba-banner tone="info" data-testid="deductions-readonly">{{ 'payroll.runs.deductions.readonly' | translate }}</bba-banner>
              }
              @if (run().employees.length === 0) {
                <p class="text-secondary" data-testid="deductions-empty">{{ 'payroll.runs.deductions.empty' | translate }}</p>
              } @else {
                <bba-table data-testid="deductions-table" [label]="'payroll.runs.deductions.title' | translate">
                  <thead>
                    <tr>
                      <th scope="col">{{ 'payroll.fields.employeeCode' | translate }}</th>
                      <th scope="col" class="num">{{ 'payroll.runs.concept.RETENCION_JUDICIAL' | translate }}</th>
                      <th scope="col" class="num hide-sm">{{ 'payroll.runs.concept.PRESTAMO_ABONO' | translate }}</th>
                      <th scope="col" class="num hide-sm">{{ 'payroll.runs.concept.CUOTA_ASOCIACION' | translate }}</th>
                      <th scope="col" class="num">{{ 'payroll.runs.concept.ISR' | translate }}</th>
                      <th scope="col">{{ 'payroll.runs.deductions.advances' | translate }}</th>
                      <th scope="col">
                        <span class="visually-hidden">{{ 'payroll.runs.entries.actions' | translate }}</span>
                      </th>
                    </tr>
                  </thead>
                  <tbody>
                    @for (employee of run().employees; track employee.fileId) {
                      @let advances = summaryOf(state.advances, employee);
                      <tr data-testid="deduction-row" [attr.data-code]="employee.employeeCode">
                        <th scope="row">
                          <span class="mono code">{{ employee.employeeCode }}</span>
                          <span class="text-secondary name">{{ employee.name }}</span>
                        </th>
                        <td class="num" data-testid="deduction-judicial-cell">{{ cell(employee, 'RETENCION_JUDICIAL') }}</td>
                        <td class="num hide-sm" data-testid="deduction-loan-cell">{{ cell(employee, 'PRESTAMO_ABONO') }}</td>
                        <td class="num hide-sm" data-testid="deduction-fee-cell">{{ cell(employee, 'CUOTA_ASOCIACION') }}</td>
                        <td class="num" data-testid="deduction-isr-cell">{{ cell(employee, 'ISR') }}</td>
                        <td data-testid="deduction-advances-cell">
                          @if (advances.undecided > 0) {
                            <bba-status-tag
                              tone="warning"
                              data-testid="advance-undecided"
                              [label]="'payroll.runs.deductions.undecided' | translate: { count: advances.undecided }"
                            />
                          }
                          @if (advances.discounted > 0) {
                            <span data-testid="advance-discounted">{{
                              'payroll.runs.deductions.discounted' | translate: { count: advances.discounted }
                            }}</span>
                          }
                          @if (advances.deferred > 0) {
                            <span data-testid="advance-deferred">{{
                              'payroll.runs.deductions.deferred' | translate: { count: advances.deferred }
                            }}</span>
                          }
                          @if (advances.claimed > 0) {
                            <span class="text-secondary" data-testid="advance-claimed-other">{{
                              'payroll.runs.deductions.claimed' | translate: { count: advances.claimed }
                            }}</span>
                          }
                          @if (advances.undecided + advances.discounted + advances.deferred + advances.claimed === 0) {
                            <span class="text-secondary">—</span>
                          }
                        </td>
                        <td class="cell-nowrap">
                          @if (editing()) {
                            <bba-button
                              data-testid="deduction-edit"
                              variant="text"
                              icon="edit"
                              [label]="'payroll.runs.deductions.edit' | translate"
                              [disabled]="dialogLock.running()"
                              (clicked)="edit(employee, state)"
                            />
                            <bba-button
                              data-testid="isr-edit"
                              variant="text"
                              icon="receipt_long"
                              [label]="'payroll.runs.isr.edit' | translate"
                              [disabled]="dialogLock.running()"
                              (clicked)="editIsr(employee, state)"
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
export class RunDeductionsPanel {
  readonly run = input.required<PayrollRunResponse>();
  /** The page's read of the run, awaited after a save (GEN-10). */
  readonly reloadRun = input.required<() => Promise<unknown>>();

  private readonly api = inject(PrlApi);
  private readonly dialog = inject(MatDialog);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  private readonly session = inject(SessionStore);
  /** From the press of a button that opens a dialog until the page is read again (GEN-10). */
  protected readonly dialogLock = new ActionLock();

  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly shown = computed(() => showsDeductions(this.run()));
  protected readonly editing = computed(() => canEditDeductions(this.run(), this.session.can('payroll.prepare')));

  private readonly version = computed(() => this.run().version);
  constructor() {
    // Read again whenever the run moves (a recomputation, a submission, a return).
    effect(() => {
      this.version();
      if (this.shown()) void this.reload();
    });
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  /** A concept's amount as the run holds it now; a dash with none. */
  protected cell(employee: RunEmployeeResponse, concept: string): string {
    const cents = amountOf(employee, concept);
    return cents === 0 ? '—' : this.money(cents);
  }

  protected summaryOf(advances: ReadonlyMap<string, RunSalaryAdvanceEmployee>, employee: RunEmployeeResponse): AdvanceSummary {
    const own = advances.get(employee.fileId);
    return own ? summarize(own.advances) : NO_ADVANCES;
  }

  protected undecided(advances: ReadonlyMap<string, RunSalaryAdvanceEmployee>): number {
    let count = 0;
    for (const employee of advances.values()) count += summarize(employee.advances).undecided;
    return count;
  }

  protected async reload(): Promise<void> {
    const run = this.run();
    try {
      // The rows first: an advance read after them can only be newer, and a save with the older row version is then refused (GEN-11).
      const stored = await firstValueFrom(this.api.listRunDeductions({ path: { id: run.id } }));
      const advances = await firstValueFrom(this.api.listRunSalaryAdvances({ path: { id: run.id } }));
      this.load.set({
        state: 'ready',
        advances: new Map(advances.items.map((item) => [item.employeeId, item])),
        deductions: new Map(stored.deductions.map((row) => [row.employeeId, row])),
        isr: new Map(stored.isrEntries.map((entry) => [entry.employeeId, entry]))
      });
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  protected async edit(employee: RunEmployeeResponse, state: Ready): Promise<void> {
    await runFromTrigger(this.dialogLock, async () => {
      const run = this.run();
      const data: DeductionDialogData = {
        runId: run.id,
        runVersion: run.version,
        code: employee.employeeCode,
        employeeId: employee.fileId,
        saved: state.deductions.get(employee.fileId) ?? null,
        advances: state.advances.get(employee.fileId)?.advances ?? []
      };
      const saved: RunDeductionResponse | undefined = await firstValueFrom(
        this.dialog.open(DeductionDialog, { ...dialogSize('md'), data }).afterClosed()
      );
      if (!saved) return;
      this.toast.success(this.translate.instant('payroll.runs.deductions.saved'));
      await Promise.all([this.reload(), this.reloadRun()()]);
    });
  }

  protected async editIsr(employee: RunEmployeeResponse, state: Ready): Promise<void> {
    await runFromTrigger(this.dialogLock, async () => {
      const run = this.run();
      const data: IsrDialogData = {
        runId: run.id,
        runVersion: run.version,
        code: employee.employeeCode,
        employeeId: employee.fileId,
        isrNow: amountOf(employee, 'ISR'),
        saved: state.isr.get(employee.fileId) ?? null
      };
      const saved: RunIsrEntryResponse | undefined = await firstValueFrom(
        this.dialog.open(IsrDialog, { ...dialogSize('md'), data }).afterClosed()
      );
      if (!saved) return;
      this.toast.success(this.translate.instant('payroll.runs.isr.saved'));
      await Promise.all([this.reload(), this.reloadRun()()]);
    });
  }
}
