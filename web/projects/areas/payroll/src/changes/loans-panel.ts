import { ChangeDetectionStrategy, Component, effect, inject, input, signal, untracked } from '@angular/core';
import type { LabourFileResponse, LoanResponse } from '@bba/api';
import { PrlApi } from '@bba/api/prl';
import { type ApiError, toApiError } from '@bba/core';
import {
  BannerComponent,
  CardComponent,
  EmptyStateComponent,
  ErrorStateComponent,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  formatInstant,
  formatMoney
} from '@bba/ui';
import { TranslatePipe } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { LOAN_TONE, type LoanStatus } from './changes-rules';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; loans: LoanResponse[] };

/**
 * The file's tab "Préstamos" (UC-PRL-055, BR-PRL-046): the employee's loans with their principal, instalment, balance and what the runs
 * have recovered, newest first. A loan is made by an approved `PRESTAMO` change (the tab "Cambios de pago"); its disbursement is outside
 * payroll, so this is payroll's balance, and the balance moves only when a run that closes a month recovers an instalment.
 */
@Component({
  selector: 'bba-loans-panel',
  imports: [
    BannerComponent,
    CardComponent,
    EmptyStateComponent,
    ErrorStateComponent,
    SpinnerComponent,
    StatusTagComponent,
    TableComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-card [heading]="'payroll.loans.title' | translate">
      @switch (load().state) {
        @case ('loading') {
          <bba-spinner [label]="'payroll.loans.loading' | translate" />
        }
        @case ('error') {
          <bba-error-state [error]="$any(load()).error" (retry)="fetch()" />
        }
        @default {
          @if (loans().length === 0) {
            <bba-empty-state
              icon="account_balance"
              data-testid="loans-none"
              [title]="'payroll.loans.noneTitle' | translate"
              [body]="'payroll.loans.noneBody' | translate"
            />
          } @else {
            <bba-table data-testid="loans" [label]="'payroll.loans.title' | translate">
              <thead>
                <tr>
                  <th scope="col" class="num">{{ 'payroll.loans.columns.principal' | translate }}</th>
                  <th scope="col" class="num">{{ 'payroll.loans.columns.instalment' | translate }}</th>
                  <th scope="col" class="num">{{ 'payroll.loans.columns.balance' | translate }}</th>
                  <th scope="col" class="num hide-sm">{{ 'payroll.loans.columns.recovered' | translate }}</th>
                  <th scope="col">{{ 'payroll.loans.columns.status' | translate }}</th>
                  <th scope="col" class="hide-sm">{{ 'payroll.loans.columns.authorisation' | translate }}</th>
                  <th scope="col" class="hide-sm">{{ 'payroll.loans.columns.since' | translate }}</th>
                </tr>
              </thead>
              <tbody>
                @for (loan of loans(); track loan.id) {
                  <tr data-testid="loan-row" [attr.data-status]="loan.status">
                    <td class="num" data-testid="loan-principal">{{ money(loan.principal) }}</td>
                    <td class="num" data-testid="loan-instalment">{{ money(loan.instalment) }}</td>
                    <td class="num" data-testid="loan-balance">{{ money(loan.balance) }}</td>
                    <td class="num hide-sm" data-testid="loan-recovered">{{ money(loan.recovered) }}</td>
                    <td class="cell-nowrap">
                      <bba-status-tag [tone]="tone(loan.status)" [label]="'payroll.loans.status.' + loan.status | translate" />
                    </td>
                    <td class="hide-sm">{{ loan.authorisation }}</td>
                    <td class="hide-sm cell-nowrap">{{ date(loan.createdAt) }}</td>
                  </tr>
                }
              </tbody>
            </bba-table>
          }
        }
      }
      <bba-banner tone="info" class="note">{{ 'payroll.loans.note' | translate }}</bba-banner>
    </bba-card>
  `,
  styles: `
    @use 'breakpoints' as bp;
    :host {
      display: block;
    }
    .note {
      display: block;
      margin-top: var(--space-3);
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
export class LoansPanel {
  readonly file = input.required<LabourFileResponse>();

  private readonly api = inject(PrlApi);
  protected readonly load = signal<Load>({ state: 'loading' });

  constructor() {
    effect(() => {
      this.file();
      untracked(() => void this.fetch());
    });
  }

  protected loans(): LoanResponse[] {
    const load = this.load();
    return load.state === 'ready' ? load.loans : [];
  }

  protected tone(status: string) {
    return LOAN_TONE[status as LoanStatus];
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  protected date(iso: string): string {
    return formatInstant(iso);
  }

  protected async fetch(): Promise<void> {
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      const page = await firstValueFrom(this.api.listPayrollLoans({ query: { employeeId: this.file().id, size: 100 } }));
      this.load.set({ state: 'ready', loans: page.items });
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    }
  }
}
