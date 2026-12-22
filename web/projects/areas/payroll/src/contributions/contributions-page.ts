import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { MatDialog } from '@angular/material/dialog';
import type { ContributionDueItem, ContributionPaymentItem, ContributionPaymentResponse } from '@bba/api';
import { PrlApi } from '@bba/api/prl';
import { ActionLock, type ApiError, SessionStore, toApiError } from '@bba/core';
import {
  ButtonComponent,
  ConfirmDialogService,
  EmptyStateComponent,
  ErrorStateComponent,
  FiltersBarComponent,
  PageHeaderComponent,
  type SelectOption,
  SelectComponent,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  ToastService,
  dialogSize,
  formatDate,
  formatMoney,
  todayInGuatemala
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import {
  CONTRIBUTION_STATUS_TONE,
  type ContributionKind,
  type ContributionStatus,
  isPaid,
  monthChoices,
  monthLabel,
  previousMonth
} from './contributions-rules';
import { PayContributionDialog } from './pay-dialog';
import { runFromTrigger } from '../run-from-trigger';

type Load =
  | { state: 'loading' }
  | { state: 'error'; error: ApiError }
  | { state: 'ready'; due: ContributionDueItem[]; payments: ContributionPaymentItem[] };

/**
 * "Pagos de cuotas" (UC-PRL-030..032, UC-PRL-043; slice 20g): for a month, what its approved runs owe of the IGSS (with INTECAP) and of
 * the IRTRA, what a live payment covers and what is left, and the month's payments. "Pagar" is for who holds `payroll.pay`; a payment
 * is voided by another holder of `payroll.void` (BR-APR-007). The month is in the URL (`?mes=YYYY-MM`).
 */
@Component({
  selector: 'bba-contributions-page',
  imports: [
    PageHeaderComponent,
    ButtonComponent,
    FiltersBarComponent,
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
    <bba-page-header [title]="'payroll.contributions.title' | translate" [subtitle]="'payroll.contributions.subtitle' | translate" />

    <bba-filters-bar>
      <bba-select
        data-testid="filter-month"
        [label]="'payroll.contributions.month' | translate"
        [control]="monthControl"
        [options]="monthOptions"
      />
    </bba-filters-bar>

    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'payroll.contributions.loading' | translate" />
      }
      @case ('error') {
        <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
      }
      @default {
        @let due = $any(load()).due;
        @let payments = $any(load()).payments;
        <h2 class="text-section">{{ 'payroll.contributions.dueTitle' | translate }}</h2>
        @if (nothingOwed(due)) {
          <p class="text-secondary" data-testid="due-none">{{ 'payroll.contributions.nothingOwed' | translate }}</p>
        }
        <bba-table data-testid="due" [label]="'payroll.contributions.dueTitle' | translate">
          <thead>
            <tr>
              <th scope="col">{{ 'payroll.contributions.columns.kind' | translate }}</th>
              <th scope="col" class="hide-sm">{{ 'payroll.contributions.columns.dueDate' | translate }}</th>
              <th scope="col" class="num">{{ 'payroll.contributions.columns.owed' | translate }}</th>
              <th scope="col" class="num">{{ 'payroll.contributions.columns.paid' | translate }}</th>
              <th scope="col" class="num">{{ 'payroll.contributions.columns.left' | translate }}</th>
              <th scope="col">
                <span class="visually-hidden">{{ 'payroll.contributions.columns.actions' | translate }}</span>
              </th>
            </tr>
          </thead>
          <tbody>
            @for (item of due; track item.kind) {
              <tr data-testid="due-row" [attr.data-kind]="item.kind">
                <td>{{ 'payroll.contributions.kind.' + item.kind | translate }}</td>
                <td class="cell-nowrap hide-sm">{{ date(item.dueDate) }}</td>
                <td class="num">{{ money(item.owed) }}</td>
                <td class="num">{{ money(item.paid) }}</td>
                <td class="num">{{ money(item.left) }}</td>
                <td class="cell-nowrap">
                  @if (item.paymentNumber) {
                    <span class="mono">{{ item.paymentNumber }}</span>
                  } @else if (item.left > 0 && session.can('payroll.pay')) {
                    <bba-button
                      variant="filled"
                      icon="payments"
                      data-testid="pay-contribution"
                      [label]="'payroll.contributions.payAction' | translate"
                      [disabled]="dialogLock.running()"
                      (clicked)="pay(item)"
                    />
                  }
                </td>
              </tr>
            }
          </tbody>
        </bba-table>

        <h2 class="text-section">{{ 'payroll.contributions.paymentsTitle' | translate }}</h2>
        @if (payments.length === 0) {
          <bba-empty-state
            icon="payments"
            [title]="'payroll.contributions.emptyTitle' | translate"
            [body]="'payroll.contributions.emptyBody' | translate"
          />
        } @else {
          <bba-table data-testid="payments" [label]="'payroll.contributions.paymentsTitle' | translate">
            <thead>
              <tr>
                <th scope="col">{{ 'payroll.contributions.columns.number' | translate }}</th>
                <th scope="col">{{ 'payroll.contributions.columns.kind' | translate }}</th>
                <th scope="col">{{ 'payroll.contributions.columns.status' | translate }}</th>
                <th scope="col" class="hide-sm">{{ 'payroll.contributions.columns.paymentDate' | translate }}</th>
                <th scope="col" class="hide-sm">{{ 'payroll.contributions.columns.bank' | translate }}</th>
                <th scope="col" class="num">{{ 'payroll.contributions.columns.amount' | translate }}</th>
                <th scope="col">
                  <span class="visually-hidden">{{ 'payroll.contributions.columns.actions' | translate }}</span>
                </th>
              </tr>
            </thead>
            <tbody>
              @for (payment of payments; track payment.id) {
                <tr data-testid="payment-row" [attr.data-number]="payment.number">
                  <td class="cell-nowrap mono">{{ payment.number }}</td>
                  <td>{{ 'payroll.contributions.kind.' + payment.kind | translate }}</td>
                  <td class="cell-nowrap">
                    <bba-status-tag [tone]="tone(payment.status)" [label]="'payroll.contributions.status.' + payment.status | translate" />
                  </td>
                  <td class="cell-nowrap hide-sm">{{ date(payment.paymentDate) }}</td>
                  <td class="hide-sm">{{ payment.bankAccountName }}</td>
                  <td class="num">{{ money(payment.amount) }}</td>
                  <td class="cell-nowrap">
                    @if (paid(payment.status) && session.can('payroll.void')) {
                      <bba-button
                        variant="text"
                        icon="undo"
                        data-testid="void-contribution"
                        [label]="'payroll.contributions.void.action' | translate"
                        [disabled]="dialogLock.running()"
                        (clicked)="voidPayment(payment)"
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
export class ContributionsPage implements OnInit {
  protected readonly session = inject(SessionStore);
  private readonly api = inject(PrlApi);
  private readonly dialog = inject(MatDialog);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  private readonly destroyRef = inject(DestroyRef);
  /** From the press of a button that opens a dialog until the page is read again (GEN-10). */
  protected readonly dialogLock = new ActionLock();

  protected readonly load = signal<Load>({ state: 'loading' });
  private readonly months = monthChoices(todayInGuatemala());
  protected readonly monthControl = new FormControl<string | null>(previousMonth(todayInGuatemala()));
  protected readonly monthOptions: SelectOption[] = this.months.map((month) => ({ value: month, label: monthLabel(month) }));

  ngOnInit(): void {
    this.monthControl.valueChanges.pipe(takeUntilDestroyed(this.destroyRef)).subscribe(() => void this.fetch());
    void this.fetch();
  }

  protected reload(): void {
    void this.fetch();
  }

  private async fetch(): Promise<void> {
    const month = this.monthControl.value;
    if (!month) return;
    this.load.set({ state: 'loading' });
    try {
      const [due, payments] = await Promise.all([
        firstValueFrom(this.api.getPayrollContributionsDue({ query: { month } })),
        firstValueFrom(this.api.listPayrollContributions({ query: { month, size: 50 } }))
      ]);
      this.load.set({ state: 'ready', due: due.items, payments: payments.items });
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  /** UC-PRL-030: one entry EG pays what the month's approved runs owe of the kind. */
  protected async pay(item: ContributionDueItem): Promise<void> {
    await runFromTrigger(this.dialogLock, async () => {
      const payment: ContributionPaymentResponse | undefined = await firstValueFrom(
        this.dialog
          .open(PayContributionDialog, {
            ...dialogSize('md'),
            data: { kind: item.kind as ContributionKind, month: this.monthControl.value, left: item.left }
          })
          .afterClosed()
      );
      if (!payment) return;
      this.toast.success(this.translate.instant('payroll.contributions.paidToast', { number: payment.number }));
      await this.fetch();
    });
  }

  /** UC-PRL-032: another person voids it; its entry is reversed. */
  protected voidPayment(payment: ContributionPaymentItem): void {
    this.confirm
      .confirm({
        title: 'payroll.contributions.void.title',
        message: 'payroll.contributions.void.message',
        params: { number: payment.number },
        tone: 'warn',
        confirmLabel: 'payroll.contributions.void.confirm',
        icon: 'undo',
        reason: { label: 'payroll.contributions.void.reason', maxLength: 500, singleLine: true },
        refresh: () => this.fetch(),
        action: (reason) =>
          this.api.voidPayrollContribution(
            { path: { id: payment.id }, header: { 'If-Match': `"${payment.version}"` } },
            { reason: reason.trim() }
          )
      })
      .subscribe((done) => {
        if (!done) return;
        this.toast.success(this.translate.instant('payroll.contributions.voidedToast'));
      });
  }

  protected tone(status: string) {
    return CONTRIBUTION_STATUS_TONE[status as ContributionStatus];
  }

  protected paid(status: string): boolean {
    return isPaid(status);
  }

  protected date(iso: string): string {
    return formatDate(iso);
  }

  protected nothingOwed(due: readonly { owed: number; paid: number }[]): boolean {
    return due.every((item) => item.owed === 0 && item.paid === 0);
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }
}
