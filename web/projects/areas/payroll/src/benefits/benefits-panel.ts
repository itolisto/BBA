import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { MatDialog } from '@angular/material/dialog';
import type { LabourFileResponse } from '@bba/api';
import { ActionLock, type ApiError, SessionStore, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  CardComponent,
  DateInputComponent,
  EmptyStateComponent,
  ErrorStateComponent,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  ToastService,
  dialogSize,
  formatDate,
  formatInstant,
  formatMoney,
  formatQuantity,
  todayInGuatemala
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { ApplicationDialog, type ApplicationDialogData } from './application-dialog';
import { BenefitActions } from './benefit-actions';
import { BenefitApi } from './benefits-api';
import type { BenefitApplication, BenefitOpening, BenefitsResponse } from './benefits-models';
import {
  APPLICATION_TONE,
  OPENING_TONE,
  type RowAction,
  applicationActions,
  applicationsByUrgency,
  cycleLabel,
  openingActions
} from './benefits-rules';
import { OpeningDialog, type OpeningDialogData } from './opening-dialog';
import { PayApplicationDialog, type PayApplicationDialogData } from './pay-application-dialog';
import { BenefitRowActions } from './row-actions';
import { runFromTrigger } from '../run-from-trigger';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; data: BenefitsResponse };

/**
 * The file's tab "Prestaciones" (UC-PRL-060, BR-PRL-048..050; T-PRL P4): the account of the aguinaldo, Bono 14, vacation and severance
 * by cycle at a date (what was opened, accrued, paid, applied in cash, reserved by authorised applications, the balance and what an
 * application may still ask for), the opening balances and the cash applications of the file. Who holds `payroll.employee` records
 * an opening (UC-PRL-061) and requests an application (UC-PRL-067; vacation has none; severance may be asked for at any time, capped
 * at the accrued balance, T-PRL D-2). Who holds `payroll_change.approve` approves or rejects them, except the person who recorded or
 * requested the paper, whose buttons stay disabled with the reason (BR-PRL-048, BR-PRL-050); Treasury pays an authorised application
 * (UC-PRL-071) and a holder of `payroll.void` other than the payer voids a payment (UC-PRL-072). After each step the accounts and
 * the page's file (its pending counts) are read again.
 */
@Component({
  selector: 'bba-benefits-panel',
  imports: [
    BannerComponent,
    BenefitRowActions,
    ButtonComponent,
    CardComponent,
    DateInputComponent,
    EmptyStateComponent,
    ErrorStateComponent,
    SpinnerComponent,
    StatusTagComponent,
    TableComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div class="toolbar">
      <bba-date-input
        data-testid="benefits-date"
        name="benefitsDate"
        [label]="'payroll.benefits.asOf' | translate"
        [control]="dateControl"
        [max]="maxDate"
      />
      @if (session.can('payroll.employee')) {
        <div class="actions">
          <bba-button
            variant="outlined"
            icon="add"
            data-testid="record-opening"
            [label]="'payroll.benefits.recordOpening' | translate"
            [disabled]="dialogLock.running()"
            (clicked)="recordOpening()"
          />
          <bba-button
            variant="filled"
            icon="payments"
            data-testid="request-application"
            [label]="'payroll.benefits.requestApplication' | translate"
            [disabled]="dialogLock.running()"
            (clicked)="requestApplication()"
          />
        </div>
      }
    </div>

    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'payroll.benefits.loading' | translate" />
      }
      @case ('error') {
        <bba-error-state [error]="$any(load()).error" (retry)="fetch()" />
      }
      @default {
        @if (data(); as d) {
          <bba-card [heading]="'payroll.benefits.accounts' | translate">
            @if (d.accounts.length === 0) {
              <bba-empty-state
                icon="savings"
                data-testid="accounts-none"
                [title]="'payroll.benefits.accountsNoneTitle' | translate"
                [body]="'payroll.benefits.accountsNoneBody' | translate"
              />
            } @else {
              <bba-table data-testid="benefit-accounts" [label]="'payroll.benefits.accounts' | translate">
                <thead>
                  <tr>
                    <th scope="col">{{ 'payroll.benefits.columns.benefit' | translate }}</th>
                    <th scope="col">{{ 'payroll.benefits.columns.cycle' | translate }}</th>
                    <th scope="col" class="num hide-sm">{{ 'payroll.benefits.columns.opening' | translate }}</th>
                    <th scope="col" class="num hide-sm">{{ 'payroll.benefits.columns.accrued' | translate }}</th>
                    <th scope="col" class="num hide-sm">{{ 'payroll.benefits.columns.paid' | translate }}</th>
                    <th scope="col" class="num hide-sm">{{ 'payroll.benefits.columns.applied' | translate }}</th>
                    <th scope="col" class="num hide-sm">{{ 'payroll.benefits.columns.authorised' | translate }}</th>
                    <th scope="col" class="num">{{ 'payroll.benefits.columns.balance' | translate }}</th>
                    <th scope="col" class="num">{{ 'payroll.benefits.columns.available' | translate }}</th>
                  </tr>
                </thead>
                <tbody>
                  @for (account of d.accounts; track account.benefit + account.cycleStart) {
                    <tr data-testid="account-row" [attr.data-benefit]="account.benefit" [attr.data-cycle]="account.cycleStart">
                      <td>
                        {{ 'payroll.benefits.kind.' + account.benefit | translate }}
                        @if (account.days; as days) {
                          <span class="text-secondary" data-testid="account-days">
                            ·
                            {{
                              'payroll.benefits.days'
                                | translate
                                  : {
                                      earned: qty(days.earned),
                                      taken: qty(days.taken),
                                      balance: qty(days.balance)
                                    }
                            }}
                          </span>
                        }
                      </td>
                      <td class="cell-nowrap">{{ cycle(account.cycleStart, account.cycleEnd ?? null) }}</td>
                      <td class="num hide-sm">{{ money(account.opening) }}</td>
                      <td class="num hide-sm">{{ money(account.accrued) }}</td>
                      <td class="num hide-sm">{{ money(account.paid) }}</td>
                      <td class="num hide-sm" data-testid="account-applied">{{ money(account.applied) }}</td>
                      <td class="num hide-sm">{{ money(account.authorised) }}</td>
                      <td class="num" data-testid="account-balance">{{ money(account.balance) }}</td>
                      <td class="num" data-testid="account-available">{{ money(account.available) }}</td>
                    </tr>
                  }
                </tbody>
              </bba-table>
              <p class="text-secondary note">{{ 'payroll.benefits.accountsNote' | translate }}</p>
            }
          </bba-card>

          <bba-card [heading]="'payroll.benefits.openings' | translate">
            @if (d.openings.length === 0) {
              <bba-empty-state icon="inventory_2" data-testid="openings-none" [title]="'payroll.benefits.openingsNone' | translate" />
            } @else {
              <bba-table data-testid="benefit-openings" [label]="'payroll.benefits.openings' | translate">
                <thead>
                  <tr>
                    <th scope="col">{{ 'payroll.benefits.columns.benefit' | translate }}</th>
                    <th scope="col">{{ 'payroll.benefits.columns.cycleStart' | translate }}</th>
                    <th scope="col" class="num">{{ 'payroll.benefits.columns.amount' | translate }}</th>
                    <th scope="col" class="hide-sm">{{ 'payroll.benefits.columns.reference' | translate }}</th>
                    <th scope="col">{{ 'payroll.benefits.columns.status' | translate }}</th>
                    <th scope="col">{{ 'payroll.benefits.columns.actions' | translate }}</th>
                  </tr>
                </thead>
                <tbody>
                  @for (opening of d.openings; track opening.id) {
                    <tr data-testid="opening-row" [attr.data-benefit]="opening.benefit" [attr.data-status]="opening.status">
                      <td>{{ 'payroll.benefits.kind.' + opening.benefit | translate }}</td>
                      <td class="cell-nowrap">{{ date(opening.cycleStart) }}</td>
                      <td class="num">
                        {{ money(opening.amount) }}
                        @if (opening.days !== null) {
                          <span class="text-secondary"> · {{ qty(opening.days!) }}</span>
                        }
                      </td>
                      <td class="hide-sm">{{ opening.reference }}</td>
                      <td class="cell-nowrap">
                        <bba-status-tag
                          [tone]="openingTone(opening.status)"
                          [label]="'payroll.benefits.openingStatus.' + opening.status | translate"
                        />
                        @if (opening.status === 'RECHAZADO') {
                          <span class="text-secondary" data-testid="opening-reason"> · {{ opening.rejectReason ?? '—' }}</span>
                        } @else if (opening.resolvedAt) {
                          <span class="text-secondary"> · {{ instant(opening.resolvedAt) }}</span>
                        }
                      </td>
                      <td>
                        <bba-benefit-row-actions
                          kind="opening"
                          [actions]="openingSteps(opening)"
                          [busy]="dialogLock.running()"
                          (act)="onOpening(opening, $event)"
                        />
                      </td>
                    </tr>
                  }
                </tbody>
              </bba-table>
            }
          </bba-card>

          <bba-card [heading]="'payroll.benefits.applications' | translate">
            @if (applications().length === 0) {
              <bba-empty-state icon="payments" data-testid="applications-none" [title]="'payroll.benefits.applicationsNone' | translate" />
            } @else {
              <bba-table data-testid="benefit-applications" [label]="'payroll.benefits.applications' | translate">
                <thead>
                  <tr>
                    <th scope="col">{{ 'payroll.benefits.columns.benefit' | translate }}</th>
                    <th scope="col">{{ 'payroll.benefits.columns.date' | translate }}</th>
                    <th scope="col" class="num">{{ 'payroll.benefits.columns.amount' | translate }}</th>
                    <th scope="col">{{ 'payroll.benefits.columns.status' | translate }}</th>
                    <th scope="col" class="hide-sm">{{ 'payroll.benefits.columns.detail' | translate }}</th>
                    <th scope="col">{{ 'payroll.benefits.columns.actions' | translate }}</th>
                  </tr>
                </thead>
                <tbody>
                  @for (application of applications(); track application.id) {
                    <tr data-testid="application-row" [attr.data-benefit]="application.benefit" [attr.data-status]="application.status">
                      <td>{{ 'payroll.benefits.kind.' + application.benefit | translate }}</td>
                      <td class="cell-nowrap">{{ date(application.date) }}</td>
                      <td class="num" data-testid="application-amount">{{ money(application.amount) }}</td>
                      <td class="cell-nowrap">
                        <bba-status-tag
                          [tone]="applicationTone(application.status)"
                          [label]="'payroll.benefits.applicationStatus.' + application.status | translate"
                        />
                      </td>
                      <td class="hide-sm" data-testid="application-detail">{{ detail(application) }}</td>
                      <td>
                        <bba-benefit-row-actions
                          kind="application"
                          [actions]="applicationSteps(application)"
                          [busy]="dialogLock.running()"
                          (act)="onApplication(application, $event)"
                        />
                      </td>
                    </tr>
                  }
                </tbody>
              </bba-table>
            }
          </bba-card>

          @if (hasPending()) {
            <bba-banner tone="info" data-testid="benefits-pending">{{ 'payroll.benefits.pendingNote' | translate }}</bba-banner>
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
    .toolbar {
      display: flex;
      flex-wrap: wrap;
      align-items: flex-end;
      justify-content: space-between;
      gap: var(--space-3);
    }
    .actions {
      display: flex;
      flex-wrap: wrap;
      gap: var(--space-2);
    }
    .note {
      margin: var(--space-3) 0 0;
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
export class BenefitsPanel implements OnInit {
  readonly file = input.required<LabourFileResponse>();
  /** The page's read of the file, after a step: its tab shows the counts of what waits. */
  readonly reloadFile = input.required<() => Promise<unknown>>();

  private readonly api = inject(BenefitApi);
  private readonly actions = inject(BenefitActions);
  private readonly dialog = inject(MatDialog);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  private readonly destroy = inject(DestroyRef);
  protected readonly session = inject(SessionStore);
  /** From the press of a button that opens a dialog until the page is read again (GEN-10). */
  protected readonly dialogLock = new ActionLock();

  protected readonly maxDate = '2099-12-31';
  protected readonly dateControl = new FormControl(todayInGuatemala(), { nonNullable: true });
  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly data = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.data : null;
  });
  protected readonly applications = computed(() => applicationsByUrgency(this.data()?.applications ?? []));
  protected readonly hasPending = computed(() => (this.data()?.openings ?? []).some((opening) => opening.status === 'PENDIENTE'));
  private readonly userId = computed(() => this.session.me()?.user?.id);

  constructor() {
    effect(() => {
      this.file();
      untracked(() => void this.fetch());
    });
  }

  ngOnInit(): void {
    this.dateControl.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe(() => void this.fetch());
  }

  protected openingTone(status: string) {
    return OPENING_TONE[status as keyof typeof OPENING_TONE];
  }

  protected applicationTone(status: string) {
    return APPLICATION_TONE[status as keyof typeof APPLICATION_TONE];
  }

  protected openingSteps(opening: BenefitOpening): RowAction[] {
    return openingActions(opening, this.userId(), this.session);
  }

  protected applicationSteps(application: BenefitApplication): RowAction[] {
    return applicationActions(application, this.userId(), this.session);
  }

  protected date(iso: string): string {
    return formatDate(iso);
  }

  protected instant(iso: string): string {
    return formatInstant(iso);
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  protected qty(thousandths: number): string {
    return formatQuantity(thousandths);
  }

  protected cycle(start: string, end: string | null): string {
    return cycleLabel(start, end, this.translate.instant('payroll.benefits.cycleOpen') as string);
  }

  /** What each state adds to the row: the reason of a refusal or a void, the voucher of a payment. */
  protected detail(application: BenefitApplication): string {
    switch (application.status) {
      case 'RECHAZADA':
        return application.rejectReason ?? '—';
      case 'ANULADA':
        return application.voidReason ?? '—';
      case 'PAGADA':
        return application.payment
          ? `${this.translate.instant(`payroll.paymentMethods.${application.payment.method}`)} ${application.payment.reference} · ${formatDate(application.payment.date)}`
          : '—';
      default:
        return application.reference;
    }
  }

  protected async fetch(): Promise<void> {
    const date = this.dateControl.value;
    if (!/^\d{4}-\d{2}-\d{2}$/.test(date)) return;
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      this.load.set({ state: 'ready', data: await firstValueFrom(this.api.accounts(this.file().id, date)) });
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  /** UC-PRL-061. */
  protected async recordOpening(): Promise<void> {
    await runFromTrigger(this.dialogLock, async () => {
      const opening = await firstValueFrom(
        this.dialog
          .open<OpeningDialog, OpeningDialogData, BenefitOpening>(OpeningDialog, {
            ...dialogSize('md'),
            data: { file: this.file() },
            autoFocus: 'first-tabbable'
          })
          .afterClosed()
      );
      if (opening) {
        this.toast.success('payroll.benefits.done.openingRecorded');
        await this.refresh();
      }
    });
  }

  /** UC-PRL-067. */
  protected async requestApplication(): Promise<void> {
    await runFromTrigger(this.dialogLock, async () => {
      const application = await firstValueFrom(
        this.dialog
          .open<ApplicationDialog, ApplicationDialogData, BenefitApplication>(ApplicationDialog, {
            ...dialogSize('md'),
            data: { file: this.file() },
            autoFocus: 'first-tabbable'
          })
          .afterClosed()
      );
      if (application) {
        this.toast.success('payroll.benefits.done.applicationRequested');
        await this.refresh();
      }
    });
  }

  protected async onOpening(opening: BenefitOpening, step: RowAction['action']): Promise<void> {
    if (step === 'approve') await this.actions.approveOpening(opening, this.refresh);
    else await this.actions.rejectOpening(opening, this.refresh);
  }

  protected async onApplication(application: BenefitApplication, step: RowAction['action']): Promise<void> {
    await runFromTrigger(this.dialogLock, async () => {
      if (step === 'approve') await this.actions.approveApplication(application, this.refresh);
      else if (step === 'reject') await this.actions.rejectApplication(application, this.refresh);
      else if (step === 'void') await this.actions.voidApplication(application, this.refresh);
      else if (await this.pay(application)) await this.refresh();
    });
  }

  /** UC-PRL-071: for who holds `payroll.pay` and is neither who requested nor who approved the application. */
  private async pay(application: BenefitApplication): Promise<boolean> {
    const paid = await firstValueFrom(
      this.dialog
        .open<PayApplicationDialog, PayApplicationDialogData, BenefitApplication>(PayApplicationDialog, {
          ...dialogSize('md'),
          data: { application },
          autoFocus: 'first-tabbable'
        })
        .afterClosed()
    );
    if (paid) this.toast.success('payroll.benefits.done.paid');
    return !!paid;
  }

  private readonly refresh = (): Promise<unknown> => Promise.all([this.fetch(), this.reloadFile()()]);
}
