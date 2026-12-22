import { ChangeDetectionStrategy, Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { MatDialog } from '@angular/material/dialog';
import { RouterLink } from '@angular/router';
import type { AssociationLoanPaymentRow, AssociationLoanResponse, AssociationRemainingPlanResponse } from '@bba/api';
import { AsoApi } from '@bba/api/aso';
import { ActionLock, OriginNav, SessionStore } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  CardComponent,
  ConfirmDialogService,
  type KeyValueItem,
  KeyValueComponent,
  ReasonComponent,
  StatusTagComponent,
  TableComponent,
  ToastService,
  dialogSize,
  formatDate,
  formatMoney
} from '@bba/ui';
import { reconciledVoidLink } from '@bba/widgets';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import {
  EXCEPTION_CREATE,
  EXCEPTION_TONE,
  type ExceptionStatus,
  PAYMENT_CREATE,
  PAYMENT_TONE,
  PAYMENT_VOID,
  PAYMENT_VOID_REASON_MAX,
  collectionBlock,
  lastManualPayment,
  loanStatusIs,
  mayDecideExceptions,
  paymentVersion,
  voidBlock
} from './collections-rules';
import { ExceptionActions } from './exception-actions';
import { ExceptionRequestDialog, type ExceptionRequestData } from './exception-dialogs';
import { PaymentDialog, type PaymentDialogData } from './payment-dialog';
import { runFromTrigger } from '../run-from-trigger';

/**
 * A loan's collections on its page (UC-ASO-043, 069..073, 077, 078): the standing (what it owes now), the payments with the
 * void of the newest manual one, the instalment exceptions with their decision and revocation, and the live plan: the instalments
 * still to come with the owed ones marked. "Registrar pago" and "Solicitar excepción" are offered only to a live loan outside
 * an open lot with no exception open, and each says why when it is not (BR-ASO-022, BR-ASO-028); the server decides everything
 * else and its refusal is shown. After any change it asks the page to read the loan again.
 */
@Component({
  selector: 'bba-loan-collections',
  imports: [
    RouterLink,
    BannerComponent,
    ButtonComponent,
    CardComponent,
    KeyValueComponent,
    ReasonComponent,
    StatusTagComponent,
    TableComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (shown()) {
      <bba-card class="wide" [heading]="'association.collections.title' | translate">
        <div class="body" data-testid="collections">
          @if (loan().standing) {
            <bba-key-value data-testid="standing" [items]="standing()" />
          }
          @if (loan().openLot; as lot) {
            <bba-banner tone="info" data-testid="open-lot">
              {{ 'association.collections.openLot' | translate: { number: lot.number } }}
              <a class="link" [routerLink]="['/asociacion/descuentos', lot.id]" [state]="origin.from()">{{
                'association.collections.openLotLink' | translate
              }}</a>
            </bba-banner>
          }

          <div class="actions">
            @if (session.can(paymentCode)) {
              <bba-button
                variant="filled"
                icon="payments"
                data-testid="record-payment"
                [label]="'association.collections.payment.open' | translate"
                [disabled]="block() !== null || dialogLock.running()"
                (clicked)="recordPayment()"
              />
            }
            @if (session.can(exceptionCode)) {
              <bba-button
                variant="outlined"
                icon="rule"
                data-testid="request-exception"
                [label]="'association.collections.exception.open' | translate"
                [disabled]="block() !== null || dialogLock.running()"
                (clicked)="requestException()"
              />
            }
            @if (block(); as why) {
              @if (session.can(paymentCode) || session.can(exceptionCode)) {
                <bba-reason data-testid="collections-blocked" [text]="'association.collections.blocked.' + why" />
              }
            }
          </div>

          @if (failure()) {
            <bba-banner tone="danger" data-testid="collections-error">{{ failure()! | translate }}</bba-banner>
          }

          @if (payments().length > 0) {
            <h3 class="sub">{{ 'association.collections.payments' | translate }}</h3>
            <bba-table data-testid="payments" [stickyFirstColumn]="true" [label]="'association.collections.payments' | translate">
              <thead>
                <tr>
                  <th scope="col">{{ 'association.lots.fields.payment' | translate }}</th>
                  <th scope="col">{{ 'association.collections.payment.kind' | translate }}</th>
                  <th scope="col" class="hide-sm">{{ 'association.collections.payment.paidOn' | translate }}</th>
                  <th scope="col" class="hide-sm">{{ 'association.collections.payment.reference' | translate }}</th>
                  <th scope="col" class="num">{{ 'association.lots.fields.amount' | translate }}</th>
                  <th scope="col" class="num hide-sm">{{ 'association.lots.fields.interest' | translate }}</th>
                  <th scope="col" class="num hide-sm">{{ 'association.lots.fields.capital' | translate }}</th>
                  <th scope="col">{{ 'association.lots.fields.status' | translate }}</th>
                  <th scope="col">{{ 'association.disbursements.fields.actions' | translate }}</th>
                </tr>
              </thead>
              <tbody>
                @for (payment of payments(); track payment.id) {
                  <tr [attr.data-payment]="payment.number" [attr.data-status]="payment.status" [attr.data-kind]="payment.kind">
                    <th scope="row" class="mono cell-nowrap">{{ payment.number }}</th>
                    <td>{{ 'association.collections.payment.kinds.' + payment.kind | translate }}</td>
                    <td class="hide-sm cell-nowrap">{{ day(payment.paidOn) }}</td>
                    <td class="hide-sm mono">{{ payment.reference }}</td>
                    <td class="num cell-nowrap" data-testid="payment-amount">Q {{ money(payment.amount) }}</td>
                    <td class="num cell-nowrap hide-sm">Q {{ money(payment.interest) }}</td>
                    <td class="num cell-nowrap hide-sm">Q {{ money(payment.capital) }}</td>
                    <td>
                      <bba-status-tag
                        [tone]="paymentTone(payment.status)"
                        [label]="'association.collections.paymentStatus.' + payment.status | translate"
                      />
                    </td>
                    <td>
                      @if (voidable()?.id === payment.id && session.can(voidCode)) {
                        <bba-button
                          variant="outlined"
                          icon="block"
                          data-testid="void-payment"
                          [label]="'association.collections.void.open' | translate"
                          [disabled]="voidWhy() !== null || dialogLock.running()"
                          (clicked)="voidPayment(payment)"
                        />
                        @if (voidWhy(); as why) {
                          <bba-reason data-testid="void-blocked" [text]="'association.collections.void.blocked.' + why" />
                        }
                      }
                    </td>
                  </tr>
                }
              </tbody>
            </bba-table>
          }

          @if (exceptions().length > 0) {
            <h3 class="sub">{{ 'association.collections.exceptions' | translate }}</h3>
            <bba-table data-testid="exceptions" [stickyFirstColumn]="true" [label]="'association.collections.exceptions' | translate">
              <thead>
                <tr>
                  <th scope="col">{{ 'association.collections.exception.number' | translate }}</th>
                  <th scope="col" class="num hide-sm">{{ 'association.lots.fields.instalment' | translate }}</th>
                  <th scope="col" class="hide-sm">{{ 'association.lots.fields.dueOn' | translate }}</th>
                  <th scope="col" class="num">{{ 'association.collections.exception.amountShort' | translate }}</th>
                  <th scope="col">{{ 'association.collections.exception.reason' | translate }}</th>
                  <th scope="col">{{ 'association.lots.fields.status' | translate }}</th>
                  <th scope="col">{{ 'association.disbursements.fields.actions' | translate }}</th>
                </tr>
              </thead>
              <tbody>
                @for (exception of exceptions(); track exception.id) {
                  <tr [attr.data-exception]="exception.number" [attr.data-status]="exception.status">
                    <th scope="row" class="mono cell-nowrap">{{ exception.number }}</th>
                    <td class="num hide-sm">{{ exception.instalment }}</td>
                    <td class="hide-sm cell-nowrap">{{ day(exception.dueOn) }}</td>
                    <td class="num cell-nowrap">Q {{ money(exception.amount) }} / Q {{ money(exception.planned) }}</td>
                    <td>{{ 'association.collections.exception.reasons.' + exception.reason | translate }}</td>
                    <td>
                      <bba-status-tag
                        data-testid="exception-status"
                        [tone]="exceptionTone(exception.status)"
                        [label]="'association.collections.exceptionStatus.' + exception.status | translate"
                      />
                    </td>
                    <td>
                      <div class="actions">
                        @if (exception.status === 'PENDIENTE' && mayDecide()) {
                          <bba-button
                            variant="filled"
                            icon="check"
                            data-testid="decide-exception"
                            [label]="'association.collections.decide.open' | translate"
                            [disabled]="dialogLock.running()"
                            (clicked)="decide(exception)"
                          />
                        }
                        @if (exception.status === 'AUTORIZADA' && mayDecide()) {
                          <bba-button
                            variant="outlined"
                            icon="block"
                            data-testid="revoke-exception"
                            [label]="'association.collections.revoke.open' | translate"
                            [disabled]="dialogLock.running()"
                            (clicked)="revoke(exception)"
                          />
                        }
                      </div>
                    </td>
                  </tr>
                }
              </tbody>
            </bba-table>
          }

          @if (plan(); as live) {
            <!-- The live plan repeats the plan above until a payment revises it (ASO-07): then only a line says so. -->
            @if (live.source === 'ORIGINAL') {
              <p class="text-secondary" data-testid="live-plan-source">
                {{ 'association.collections.planSource.ORIGINAL' | translate }}
              </p>
            } @else {
              <h3 class="sub">{{ 'association.collections.livePlan' | translate }}</h3>
              <p class="text-secondary" data-testid="live-plan-source">
                {{ 'association.collections.planSource.' + live.source | translate }}
              </p>
              <bba-table data-testid="live-plan" [stickyFirstColumn]="true" [label]="'association.collections.livePlan' | translate">
                <thead>
                  <tr>
                    <th scope="col" class="num">{{ 'association.simulator.plan.number' | translate }}</th>
                    <th scope="col">{{ 'association.simulator.plan.dueOn' | translate }}</th>
                    <th scope="col" class="num">{{ 'association.simulator.plan.payment' | translate }}</th>
                    <th scope="col" class="num hide-sm">{{ 'association.simulator.plan.interest' | translate }}</th>
                    <th scope="col" class="num hide-sm">{{ 'association.simulator.plan.capital' | translate }}</th>
                    <th scope="col" class="num">{{ 'association.simulator.plan.closing' | translate }}</th>
                    <th scope="col">{{ 'association.lots.fields.status' | translate }}</th>
                  </tr>
                </thead>
                <tbody>
                  @for (row of live.instalments; track row.number) {
                    <tr [attr.data-number]="row.number" [attr.data-state]="row.status">
                      <th scope="row" class="num">{{ row.number }}</th>
                      <td class="cell-nowrap">{{ day(row.dueOn) }}</td>
                      <td class="num cell-nowrap">Q {{ money(row.payment) }}</td>
                      <td class="num cell-nowrap hide-sm">Q {{ money(row.interest) }}</td>
                      <td class="num cell-nowrap hide-sm">Q {{ money(row.capital) }}</td>
                      <td class="num cell-nowrap">Q {{ money(row.closing) }}</td>
                      <td>
                        <bba-status-tag
                          [tone]="row.status === 'OWED' ? 'warning' : row.status === 'TAKEN' ? 'success' : 'neutral'"
                          [label]="'association.collections.instalment.' + row.status | translate"
                        />
                      </td>
                    </tr>
                  }
                </tbody>
              </bba-table>
            }
          }
        </div>
      </bba-card>
    }
  `,
  styles: `
    @use 'breakpoints' as bp;
    :host {
      display: contents;
    }
    .body {
      display: flex;
      flex-direction: column;
      gap: var(--space-4);
    }
    .actions {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: var(--space-2);
    }
    .sub {
      font-size: var(--font-size-body);
      font-weight: var(--font-weight-semibold);
    }
    .wide {
      grid-column: 1 / -1;
    }
    .num {
      text-align: right;
      font-variant-numeric: tabular-nums;
    }
    .hide-sm {
      @include bp.down(sm) {
        display: none;
      }
    }
  `
})
export class LoanCollections {
  /** The loan as the page read it (its live reads: `standing`, `payments`, `exceptions`, `openLot`). */
  readonly loan = input.required<AssociationLoanResponse>();
  /** The page's read of the loan, after a payment or an exception: the confirmations wait for it. */
  readonly reloadLoan = input.required<() => Promise<unknown>>();

  private readonly api = inject(AsoApi);
  private readonly dialog = inject(MatDialog);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  private readonly exceptionActions = inject(ExceptionActions);
  protected readonly session = inject(SessionStore);
  protected readonly origin = inject(OriginNav);
  protected readonly paymentCode = PAYMENT_CREATE;
  protected readonly exceptionCode = EXCEPTION_CREATE;
  protected readonly voidCode = PAYMENT_VOID;

  /** From the press of a button that opens a dialog until the loan is read again (GEN-10). */
  protected readonly dialogLock = new ActionLock();
  protected readonly plan = signal<AssociationRemainingPlanResponse | null>(null);
  protected readonly failure = signal<string | null>(null);

  /** The section is for loans that were paid out: a live or settled one, or one whose payments were all voided. */
  protected readonly shown = computed(() => {
    const loan = this.loan();
    return loanStatusIs(loan, 'VIGENTE', 'PAGADO') || (loan.payments ?? []).length > 0;
  });
  protected readonly payments = computed(() => this.loan().payments ?? []);
  protected readonly exceptions = computed(() => this.loan().exceptions ?? []);
  protected readonly block = computed(() => collectionBlock(this.loan()));
  protected readonly mayDecide = computed(() => mayDecideExceptions((code) => this.session.can(code)));
  protected readonly voidable = computed(() => lastManualPayment(this.loan().payments));
  protected readonly voidWhy = computed(() => {
    const payment = this.voidable();
    return payment ? voidBlock(payment, this.loan(), this.session.me()?.user.id ?? null) : null;
  });
  protected readonly standing = computed<KeyValueItem[]>(() => {
    const standing = this.loan().standing;
    if (!standing) return [];
    const t = (key: string) => this.translate.instant(`association.collections.standing.${key}`) as string;
    return [
      { label: t('balance'), value: `Q ${formatMoney(standing.balance)}` },
      { label: t('interestDue'), value: `Q ${formatMoney(standing.interestDue)}` },
      { label: t('arrears'), value: `Q ${formatMoney(standing.arrears)}` },
      { label: t('taken'), value: String(standing.instalmentsTaken) },
      { label: t('payments'), value: String(standing.paymentsApplied) }
    ];
  });

  constructor() {
    // The live plan follows the loan's version: any payment or exception changes it (UC-ASO-078).
    effect(() => {
      const loan = this.loan();
      untracked(() => void this.loadPlan(loan));
    });
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }
  protected day(iso: string): string {
    return formatDate(iso);
  }
  protected paymentTone(status: string): 'success' | 'neutral' {
    return PAYMENT_TONE[status as 'REGISTRADO' | 'ANULADO'] ?? 'neutral';
  }
  protected exceptionTone(status: string): 'warning' | 'success' | 'danger' | 'neutral' {
    return EXCEPTION_TONE[status as ExceptionStatus] ?? 'neutral';
  }

  private async loadPlan(loan: AssociationLoanResponse): Promise<void> {
    if (!loanStatusIs(loan, 'VIGENTE', 'PAGADO')) {
      this.plan.set(null);
      return;
    }
    try {
      this.plan.set(await firstValueFrom(this.api.getAssociationLoanRemainingPlan({ path: { id: loan.id } })));
    } catch {
      // The plan is a convenience on this page: a refusal (a reader without the loans' book never gets here) leaves it out.
      this.plan.set(null);
    }
  }

  protected async recordPayment(): Promise<void> {
    await runFromTrigger(this.dialogLock, async () => {
      const result = await firstValueFrom(
        this.dialog
          .open<PaymentDialog, PaymentDialogData, unknown>(PaymentDialog, {
            ...dialogSize('md'),
            data: { loan: this.loan(), plan: this.plan() },
            autoFocus: 'first-tabbable'
          })
          .afterClosed()
      );
      if (result) await this.reloadLoan()();
    });
  }

  protected async requestException(): Promise<void> {
    await runFromTrigger(this.dialogLock, async () => {
      const loan = this.loan();
      const result = await firstValueFrom(
        this.dialog
          .open<ExceptionRequestDialog, ExceptionRequestData, unknown>(ExceptionRequestDialog, {
            ...dialogSize('sm'),
            data: { loan, plan: this.plan() },
            autoFocus: 'first-tabbable'
          })
          .afterClosed()
      );
      if (result) {
        this.toast.success('association.collections.exception.asked');
        await this.reloadLoan()();
      }
    });
  }

  protected async decide(
    exception: AssociationLoanResponse['exceptions'] extends (infer E)[] | null | undefined ? E : never
  ): Promise<void> {
    await runFromTrigger(this.dialogLock, async () => {
      await this.exceptionActions.decide(exception, this.reloadLoan());
    });
  }

  protected async revoke(
    exception: AssociationLoanResponse['exceptions'] extends (infer E)[] | null | undefined ? E : never
  ): Promise<void> {
    await this.exceptionActions.revoke(exception, this.reloadLoan());
  }

  /** UC-ASO-070: the void by another person, with a reason; the newest manual payment only, while the loan is live. */
  protected voidPayment(payment: AssociationLoanPaymentRow): void {
    const version = paymentVersion(payment);
    this.confirm
      .confirm({
        title: 'association.collections.void.title',
        message: 'association.collections.void.message',
        warning: 'association.collections.void.warning',
        params: { number: payment.number },
        tone: 'warn',
        confirmLabel: 'association.collections.void.confirm',
        icon: 'block',
        reason: { label: 'association.collections.void.reason', maxLength: PAYMENT_VOID_REASON_MAX, singleLine: true },
        errorLink: reconciledVoidLink(this.session.can('bank.read')),
        refresh: this.reloadLoan(),
        action: (reason) =>
          firstValueFrom(
            this.api.voidAssociationPayment(
              // The payment's version when the loan's answer carries it; else the call goes without it and the server asks for it.
              { path: { id: payment.id }, header: { 'If-Match': version != null ? `"${version}"` : undefined } as { 'If-Match': string } },
              { reason }
            )
          )
      })
      .subscribe((done) => {
        if (done) this.toast.success('association.collections.void.done', { number: payment.number });
      });
  }
}
