import { ChangeDetectionStrategy, Component, computed, inject, input, signal } from '@angular/core';
import type { PayrollRunResponse, RunEmployeeResponse } from '@bba/api';
import { PrlApi } from '@bba/api/prl';
import { SessionStore, errorKey, toApiError } from '@bba/core';
import { BannerComponent, ButtonComponent, CardComponent, StatusTagComponent, TableComponent, ToastService, formatInstant } from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { employeesText } from '../changes/changes-rules';
import { CARD_TONE, canOperate, cardState, hasCards, pendingCards } from './operator-rules';

/**
 * "Fichas" (UC-PRL-091, BR-PRL-062; RUN-5): for the ordinary run of a closing period, each employee's card, the preparer's record that
 * they read the figures the run computed for that person. A card is saved with the run's version (`If-Match`), changes no figure and
 * not the run's version, and goes stale when a recomputation or a monthly entry moves that employee's figures: the preparer saves it
 * again. Once the run has left its draft the cards are shown as they were frozen. The submission's check of them is not here.
 */
@Component({
  selector: 'bba-operator-cards-panel',
  imports: [BannerComponent, ButtonComponent, CardComponent, StatusTagComponent, TableComponent, TranslatePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (shown()) {
      <bba-card [heading]="'payroll.operator.cards.title' | translate">
        <div class="stack" data-testid="operator-cards">
          @if (editing()) {
            <p class="text-secondary">{{ 'payroll.operator.cards.intro' | translate }}</p>
          } @else {
            <bba-banner tone="info" data-testid="cards-readonly">{{ 'payroll.operator.cards.readonly' | translate }}</bba-banner>
          }
          @if (run().employees.length === 0) {
            <p class="text-secondary" data-testid="cards-empty">{{ 'payroll.operator.cards.empty' | translate }}</p>
          } @else {
            <div class="summary">
              <span data-testid="cards-summary" [attr.data-pending]="pending().length">{{
                'payroll.operator.cards.summary' | translate: { pending: pending().length, total: run().employees.length }
              }}</span>
              @if (editing() && pending().length > 0) {
                <bba-button
                  variant="outlined"
                  icon="fact_check"
                  data-testid="save-all-cards"
                  [loading]="busy()"
                  [label]="'payroll.operator.cards.saveAll' | translate"
                  (clicked)="saveAll()"
                />
              }
            </div>
            <bba-table data-testid="cards-table" [label]="'payroll.operator.cards.title' | translate">
              <thead>
                <tr>
                  <th scope="col">{{ 'payroll.fields.employeeCode' | translate }}</th>
                  <th scope="col">{{ 'payroll.operator.cards.state' | translate }}</th>
                  <th scope="col" class="hide-sm">{{ 'payroll.operator.cards.savedBy' | translate }}</th>
                  <th scope="col">
                    <span class="visually-hidden">{{ 'payroll.attendance.actions' | translate }}</span>
                  </th>
                </tr>
              </thead>
              <tbody>
                @for (employee of run().employees; track employee.fileId) {
                  <tr data-testid="card-row" [attr.data-code]="employee.employeeCode" [attr.data-state]="state(employee)">
                    <th scope="row">
                      <span class="mono code">{{ employee.employeeCode }}</span>
                      <span class="text-secondary name">{{ employee.name }}</span>
                    </th>
                    <td class="cell-nowrap">
                      <bba-status-tag
                        data-testid="card-state"
                        [tone]="tone(employee)"
                        [label]="'payroll.operator.cards.states.' + state(employee) | translate"
                      />
                    </td>
                    <td class="hide-sm" data-testid="card-saver">
                      @if (employee.card; as card) {
                        {{ card.savedByName ?? '—' }}
                        <span class="text-secondary name">{{ instant(card.savedAt) }}</span>
                      } @else {
                        —
                      }
                    </td>
                    <td class="cell-nowrap">
                      @if (editing()) {
                        <bba-button
                          variant="text"
                          icon="task_alt"
                          data-testid="save-card"
                          [disabled]="busy()"
                          [label]="
                            (state(employee) === 'STALE' ? 'payroll.operator.cards.saveAgain' : 'payroll.operator.cards.save') | translate
                          "
                          (clicked)="save(employee)"
                        />
                      }
                    </td>
                  </tr>
                }
              </tbody>
            </bba-table>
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
    .summary {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      justify-content: space-between;
      gap: var(--space-2);
    }
    .code {
      display: block;
    }
    .name {
      display: block;
    }
    .hide-sm {
      @include bp.down(sm) {
        display: none;
      }
    }
  `
})
export class OperatorCardsPanel {
  readonly run = input.required<PayrollRunResponse>();
  /** The page's read of the run, after a save, saved or refused (a stale version): the buttons wait for it. */
  readonly reloadRun = input.required<() => Promise<unknown>>();

  private readonly api = inject(PrlApi);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  private readonly session = inject(SessionStore);

  protected readonly busy = signal(false);
  protected readonly shown = computed(() => hasCards(this.run()));
  protected readonly editing = computed(() => canOperate(this.run(), this.session.can('payroll.prepare')));
  protected readonly pending = computed(() => pendingCards(this.run().employees));

  protected state(employee: RunEmployeeResponse) {
    return cardState(employee.card);
  }

  protected tone(employee: RunEmployeeResponse) {
    return CARD_TONE[this.state(employee)];
  }

  protected instant(iso: string): string {
    return formatInstant(iso);
  }

  /** UC-PRL-091: one employee's card; the run's version is the one read, and the answer leaves it where it was. */
  protected async save(employee: RunEmployeeResponse): Promise<void> {
    if (this.busy()) return;
    this.busy.set(true);
    try {
      if (await this.write(employee))
        this.toast.success(this.translate.instant('payroll.operator.cards.saved', { code: employee.employeeCode }));
    } finally {
      await this.reloadRun()();
      this.busy.set(false);
    }
  }

  /** Every card still to save, one after the other; the first refusal stops the rest and is shown. */
  protected async saveAll(): Promise<void> {
    if (this.busy()) return;
    this.busy.set(true);
    try {
      let saved = 0;
      for (const employee of this.pending()) {
        if (!(await this.write(employee))) return;
        saved++;
      }
      if (saved > 0) this.toast.success(this.translate.instant('payroll.operator.cards.savedAll', { count: saved }));
    } finally {
      await this.reloadRun()();
      this.busy.set(false);
    }
  }

  private async write(employee: RunEmployeeResponse): Promise<boolean> {
    const run = this.run();
    try {
      // write-lock-ignore: called only by save() and saveAll(), which hold `busy` until the run is read again
      await firstValueFrom(
        this.api.savePayrollRunCard(
          { path: { id: run.id, employeeId: employee.fileId }, header: { 'If-Match': `"${run.version}"` } },
          { checked: true }
        )
      );
      return true;
    } catch (error) {
      const failure = toApiError(error);
      this.toast.error(errorKey(failure.code), { ...failure.params, employees: employeesText(failure.params['employees']) });
      return false;
    }
  }
}
