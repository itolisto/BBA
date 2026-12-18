import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import type { LoanResponse } from '@bba/api';
import { PrlApi } from '@bba/api/prl';
import { type ApiError, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  EmptyStateComponent,
  ErrorStateComponent,
  FiltersBarComponent,
  type SelectOption,
  SelectComponent,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  formatInstant,
  formatMoney
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { LOAN_STATUSES, LOAN_TONE, type LoanStatus } from '../changes/changes-rules';
import { LOAN_SORTS } from './reports-rules';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready' };

const PAGE_SIZE = 50;

/**
 * "Préstamos" (UC-PRL-055, BR-PRL-046; T-PRL P3, N-43): every employee's loans, newest first, with the principal, the instalment, the
 * balance payroll carries and what the runs have recovered, narrowed by status and read by page ("Cargar más"). The endpoint offers no
 * CSV, so there is no download. A loan's disbursement is outside payroll: this is payroll's balance, not the ledger's.
 */
@Component({
  selector: 'bba-loans-report',
  imports: [
    BannerComponent,
    ButtonComponent,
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
        data-testid="loans-report-status"
        [label]="'payroll.reports.columns.status' | translate"
        [control]="statusControl"
        [options]="statusOptions"
        [emptyLabel]="'payroll.reports.anyStatus' | translate"
      />
      <bba-select
        data-testid="loans-report-sort"
        [label]="'payroll.reports.loans.sort' | translate"
        [control]="sortControl"
        [options]="sortOptions"
      />
    </bba-filters-bar>

    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'payroll.reports.loading' | translate" />
      }
      @case ('error') {
        <bba-error-state [error]="$any(load()).error" (retry)="fetch(true)" />
      }
      @default {
        @if (items().length === 0) {
          <bba-empty-state
            icon="account_balance"
            data-testid="loans-report-empty"
            [title]="'payroll.reports.emptyTitle' | translate"
            [body]="'payroll.reports.loans.emptyBody' | translate"
          />
        } @else {
          <bba-table data-testid="loans-report" [label]="'payroll.reports.kind.LOANS' | translate">
            <thead>
              <tr>
                <th scope="col">{{ 'payroll.reports.columns.employee' | translate }}</th>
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
              @for (loan of items(); track loan.id) {
                <tr data-testid="loan-report-row" [attr.data-code]="loan.employee.code" [attr.data-status]="loan.status">
                  <td class="mono">{{ loan.employee.code }}</td>
                  <td class="num">{{ money(loan.principal) }}</td>
                  <td class="num">{{ money(loan.instalment) }}</td>
                  <td class="num" data-testid="loan-report-balance">{{ money(loan.balance) }}</td>
                  <td class="num hide-sm">{{ money(loan.recovered) }}</td>
                  <td class="cell-nowrap">
                    <bba-status-tag [tone]="tone(loan.status)" [label]="'payroll.loans.status.' + loan.status | translate" />
                  </td>
                  <td class="hide-sm">{{ loan.authorisation }}</td>
                  <td class="hide-sm cell-nowrap">{{ instant(loan.createdAt) }}</td>
                </tr>
              }
            </tbody>
          </bba-table>
          @if (hasNext()) {
            <div>
              <bba-button
                variant="outlined"
                data-testid="loans-report-more"
                [label]="'payroll.reports.events.more' | translate"
                [loading]="loadingMore()"
                (clicked)="fetch(false)"
              />
            </div>
          }
        }
        <bba-banner tone="info">{{ 'payroll.loans.note' | translate }}</bba-banner>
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
export class LoansReportComponent implements OnInit {
  private readonly api = inject(PrlApi);
  private readonly translate = inject(TranslateService);
  private readonly destroy = inject(DestroyRef);

  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly items = signal<LoanResponse[]>([]);
  protected readonly hasNext = signal(false);
  protected readonly loadingMore = signal(false);
  private page = 1;

  protected readonly statusControl = new FormControl<string | null>(null);
  protected readonly sortControl = new FormControl<string>(LOAN_SORTS[0], { nonNullable: true });
  protected readonly statusOptions: SelectOption[] = LOAN_STATUSES.map((value) => ({
    value,
    label: this.translate.instant(`payroll.loans.status.${value}`) as string
  }));
  protected readonly sortOptions: SelectOption[] = LOAN_SORTS.map((value) => ({
    value,
    label: this.translate.instant(`payroll.reports.loans.sorts.${value}`) as string
  }));

  ngOnInit(): void {
    for (const control of [this.statusControl, this.sortControl]) {
      control.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe(() => void this.fetch(true));
    }
    void this.fetch(true);
  }

  protected tone(status: string) {
    return LOAN_TONE[status as LoanStatus];
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  protected instant(iso: string): string {
    return formatInstant(iso);
  }

  protected async fetch(fresh: boolean): Promise<void> {
    if (fresh) {
      this.load.set({ state: 'loading' });
      this.page = 1;
    } else {
      this.loadingMore.set(true);
    }
    try {
      const status = this.statusControl.value;
      const answer = await firstValueFrom(
        this.api.listPayrollLoans({
          query: { ...(status ? { status: [status as LoanStatus] } : {}), sort: this.sortControl.value, page: this.page, size: PAGE_SIZE }
        })
      );
      this.items.set(fresh ? answer.items : [...this.items(), ...answer.items]);
      this.hasNext.set(answer.page.hasNext);
      this.page += 1;
      this.load.set({ state: 'ready' });
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    } finally {
      this.loadingMore.set(false);
    }
  }
}
