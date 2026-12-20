import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import type { AdvanceLedgerResponse } from '@bba/api';
import { PrlApi } from '@bba/api/prl';
import { type ApiError, toApiError } from '@bba/core';
import {
  EmptyStateComponent,
  ErrorStateComponent,
  FiltersBarComponent,
  type SelectOption,
  SelectComponent,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  formatMoney,
  todayInGuatemala
} from '@bba/ui';
import { TranslatePipe } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { monthChoices, monthLabel } from '../contributions/contributions-rules';
import { RECONCILIATION_TONE, isLedgerMonth, reconciliationState } from './reports-rules';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; ledger: AdvanceLedgerResponse };

/**
 * "Libro de anticipos" (UC-PRL-084, BR-PRL-056; RUN-2): for a month, each employee's balance carried in, the advance paid, what the
 * settlement took and the balance carried out, and each asset account the advances use with payroll's balance beside what the entries
 * of those payments hold ("Libro mayor"), tagged "Conciliada" or "Diferencia". A read: nothing is changed and there is no download.
 */
@Component({
  selector: 'bba-advances-report',
  imports: [
    EmptyStateComponent,
    ErrorStateComponent,
    FiltersBarComponent,
    SelectComponent,
    SpinnerComponent,
    StatusTagComponent,
    TableComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-filters-bar>
      <bba-select
        data-testid="advances-month"
        [label]="'payroll.reports.month' | translate"
        [control]="monthControl"
        [options]="monthOptions"
      />
    </bba-filters-bar>

    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'payroll.reports.loading' | translate" />
      }
      @case ('error') {
        <bba-error-state [error]="$any(load()).error" (retry)="fetch()" />
      }
      @default {
        @let ledger = $any(load()).ledger;
        @if (ledger.employees.length === 0 && ledger.accounts.length === 0) {
          <bba-empty-state
            icon="account_balance"
            data-testid="advances-empty"
            [title]="'payroll.reports.emptyTitle' | translate"
            [body]="'payroll.reports.advances.emptyBody' | translate"
          />
        } @else {
          <bba-table data-testid="advances-employees" [label]="'payroll.reports.advances.employees' | translate">
            <thead>
              <tr>
                <th scope="col">{{ 'payroll.reports.advances.code' | translate }}</th>
                <th scope="col">{{ 'payroll.reports.advances.name' | translate }}</th>
                <th scope="col" class="num">{{ 'payroll.reports.advances.carriedIn' | translate }}</th>
                <th scope="col" class="num">{{ 'payroll.reports.advances.advanced' | translate }}</th>
                <th scope="col" class="num">{{ 'payroll.reports.advances.applied' | translate }}</th>
                <th scope="col" class="num">{{ 'payroll.reports.advances.carriedOut' | translate }}</th>
              </tr>
            </thead>
            <tbody>
              @for (row of ledger.employees; track row.employeeId) {
                <tr data-testid="advance-row" [attr.data-code]="row.employeeCode">
                  <td class="mono">{{ row.employeeCode }}</td>
                  <td>{{ row.name ?? '—' }}</td>
                  <td class="num">{{ money(row.carriedIn) }}</td>
                  <td class="num" data-testid="advance-advanced">{{ money(row.advanced) }}</td>
                  <td class="num" data-testid="advance-applied">{{ money(row.applied) }}</td>
                  <td class="num" data-testid="advance-carried-out">{{ money(row.carriedOut) }}</td>
                </tr>
              }
            </tbody>
          </bba-table>

          <bba-table data-testid="advances-accounts" [label]="'payroll.reports.advances.accounts' | translate">
            <thead>
              <tr>
                <th scope="col">{{ 'payroll.reports.advances.account' | translate }}</th>
                <th scope="col" class="num hide-sm">{{ 'payroll.reports.advances.accountAdvanced' | translate }}</th>
                <th scope="col" class="num hide-sm">{{ 'payroll.reports.advances.accountApplied' | translate }}</th>
                <th scope="col" class="num">{{ 'payroll.reports.advances.payroll' | translate }}</th>
                <th scope="col" class="num">{{ 'payroll.reports.advances.books' | translate }}</th>
                <th scope="col">{{ 'payroll.reports.advances.status' | translate }}</th>
              </tr>
            </thead>
            <tbody>
              @for (account of ledger.accounts; track account.accountId) {
                <tr data-testid="advance-account" [attr.data-code]="account.accountCode ?? ''" [attr.data-reconciled]="account.reconciled">
                  <td>
                    <span class="mono">{{ account.accountCode ?? '—' }}</span> {{ account.accountName }}
                  </td>
                  <td class="num hide-sm">{{ money(account.advanced) }}</td>
                  <td class="num hide-sm">{{ money(account.applied) }}</td>
                  <td class="num" data-testid="advance-payroll">{{ money(account.balance) }}</td>
                  <td class="num" data-testid="advance-books">{{ money(account.books) }}</td>
                  <td class="cell-nowrap">
                    <bba-status-tag
                      data-testid="advance-reconciliation"
                      [tone]="tone(account.reconciled)"
                      [label]="'payroll.reports.advances.state.' + state(account.reconciled) | translate"
                    />
                  </td>
                </tr>
              }
            </tbody>
          </bba-table>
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
export class AdvancesReportComponent implements OnInit {
  private readonly api = inject(PrlApi);
  private readonly destroy = inject(DestroyRef);

  protected readonly load = signal<Load>({ state: 'loading' });
  private readonly today = todayInGuatemala();
  /** The current month of the app's clock: an advance is paid in the month it is for. */
  protected readonly monthControl = new FormControl<string | null>(this.today.slice(0, 7));
  protected readonly monthOptions: SelectOption[] = monthChoices(this.today).map((month) => ({ value: month, label: monthLabel(month) }));

  ngOnInit(): void {
    this.monthControl.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe(() => void this.fetch());
    void this.fetch();
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  protected state(reconciled: boolean): string {
    return reconciliationState(reconciled);
  }

  protected tone(reconciled: boolean) {
    return RECONCILIATION_TONE[reconciliationState(reconciled)];
  }

  protected async fetch(): Promise<void> {
    const month = this.monthControl.value;
    if (!isLedgerMonth(month)) return;
    this.load.set({ state: 'loading' });
    try {
      this.load.set({ state: 'ready', ledger: await firstValueFrom(this.api.getPayrollAdvanceLedger({ query: { month } })) });
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    }
  }
}
