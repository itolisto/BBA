import { ChangeDetectionStrategy, Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { Router, RouterLink } from '@angular/router';
import type { EmployeePaymentResponse } from '@bba/api';
import { PayApi } from '@bba/api/pay';
import { type ApiError, SessionStore, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  CardComponent,
  ConfirmDialogService,
  ErrorStateComponent,
  type KeyValueItem,
  KeyValueComponent,
  PageHeaderComponent,
  SpinnerComponent,
  StatusTagComponent,
  type StatusTone,
  ToastService,
  formatDate,
  formatMoney
} from '@bba/ui';
import { reconciledVoidLink } from '@bba/widgets';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { ADVISED_REFUSALS, type ActionOptions, confirmAndRun, shapedParams } from '../doc-actions';

/** The refusals' cents, those of a petty-cash fund's (`available`) included (BR-PAY-048). */
const FUND_MONEY = ['total', 'amount', 'balance', 'open', 'available'];
import { PAYMENT_REASON_LENGTH, PAYMENT_TONE } from '../payment-rules';
import { employeePaymentActionsOf } from './expense-rules';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; payment: EmployeePaymentResponse };

/**
 * An employee payment's page (UC-PAY-061): the advance it pays, the bank account, method and reference, and its entry. "Aprobar"
 * and "Rechazar" (UC-PAY-062, UC-PAY-063) on a pending payment for who holds `payment.approve`, "Anular" (UC-PAY-064) on a posted
 * one for who holds `payment.void`. The answer names neither its preparer nor its approver, so no action is disabled here: whoever
 * prepared or approved it is refused by the API (`APR_SEGREGATION_OF_DUTIES`, `JRN_VOID_BY_AUTHOR`) and the dialog says so.
 */
@Component({
  selector: 'bba-employee-payment-page',
  imports: [
    RouterLink,
    PageHeaderComponent,
    ButtonComponent,
    CardComponent,
    KeyValueComponent,
    BannerComponent,
    StatusTagComponent,
    SpinnerComponent,
    ErrorStateComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'purchasing.employeePaymentPage.loading' | translate" />
      }
      @case ('error') {
        <bba-page-header [title]="'purchasing.employeePaymentPage.title' | translate">
          <div actions>
            <bba-button variant="text" icon="arrow_back" [label]="'purchasing.employeePaymentPage.back' | translate" (clicked)="back()" />
          </div>
        </bba-page-header>
        <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
      }
      @default {
        @if (payment(); as p) {
          <bba-page-header
            [title]="p.number"
            [subtitle]="'purchasing.employeePaymentPage.subtitle' | translate: { employee: p.employee.name }"
          >
            <div meta>
              <bba-status-tag data-testid="employee-payment-status" [tone]="tone()" [label]="statusLabel(p.status)" />
            </div>
            <div actions>
              <bba-button variant="text" icon="arrow_back" [label]="'purchasing.employeePaymentPage.back' | translate" (clicked)="back()" />
            </div>
          </bba-page-header>

          @if (advice(); as advised) {
            <bba-banner tone="warning" data-testid="refusal-advice">{{ advised.key | translate: advised.params }}</bba-banner>
          }

          @if (anyAction()) {
            <div class="actions" data-testid="employee-payment-actions">
              @if (actions().approve.show) {
                <bba-button
                  variant="filled"
                  icon="check_circle"
                  data-testid="approve"
                  [label]="'purchasing.employeePaymentPage.approve' | translate"
                  [disabled]="barred(actions().approve)"
                  (clicked)="approve(p)"
                />
              }
              @if (actions().reject.show) {
                <bba-button
                  variant="outlined"
                  tone="warn"
                  icon="cancel"
                  data-testid="reject"
                  [label]="'purchasing.employeePaymentPage.reject' | translate"
                  [disabled]="barred(actions().reject)"
                  (clicked)="reject(p)"
                />
              }
              @if (actions().void.show) {
                <bba-button
                  variant="outlined"
                  tone="warn"
                  icon="block"
                  data-testid="void-employee-payment"
                  [label]="'purchasing.employeePaymentPage.void' | translate"
                  [disabled]="barred(actions().void)"
                  (clicked)="voidPayment(p)"
                />
              }
            </div>
            @if (barredNote(); as key) {
              <p class="text-secondary" data-testid="barred">{{ key | translate }}</p>
            }
          }

          <div class="sections">
            <bba-card [heading]="'purchasing.employeePaymentPage.data' | translate">
              <bba-key-value data-testid="employee-payment-data" [items]="data()" />
            </bba-card>
            <bba-card [heading]="'purchasing.employeePaymentPage.accounting' | translate">
              <dl class="facts">
                <div>
                  <dt class="text-caption">{{ 'purchasing.employeePayment.entry' | translate }}</dt>
                  <dd>
                    @if (p.entry; as entry) {
                      @if (canJournal) {
                        <a class="mono link" data-testid="entry-link" [routerLink]="['/contabilidad/partidas', entry.id]">{{
                          entry.number
                        }}</a>
                      } @else {
                        <span class="mono" data-testid="entry-number">{{ entry.number }}</span>
                      }
                    } @else {
                      <span class="text-secondary" data-testid="no-entry">{{ 'purchasing.employeePaymentPage.noEntry' | translate }}</span>
                    }
                  </dd>
                </div>
                <div>
                  <dt class="text-caption">{{ 'purchasing.employeePayment.bankAmount' | translate }}</dt>
                  <dd class="amount" data-testid="employee-payment-amount">Q {{ money(p.bankAmount) }}</dd>
                </div>
              </dl>
            </bba-card>
          </div>
        }
      }
    }
  `,
  styles: `
    :host {
      display: flex;
      flex-direction: column;
      gap: var(--space-4);
    }
    .actions {
      display: flex;
      flex-wrap: wrap;
      gap: var(--space-2);
    }
    .sections {
      display: grid;
      grid-template-columns: repeat(auto-fill, minmax(min(26rem, 100%), 1fr));
      gap: var(--space-4);
    }
    .facts {
      display: grid;
      grid-template-columns: repeat(auto-fill, minmax(10rem, 1fr));
      gap: var(--space-3) var(--space-4);
      margin: 0;
    }
    dd {
      margin: 0;
    }
    .amount {
      font-variant-numeric: tabular-nums;
      font-weight: var(--font-weight-semibold);
    }
    .link {
      color: var(--text-primary);
      font-weight: var(--font-weight-semibold);
    }
  `
})
export class EmployeePaymentPage {
  readonly id = input.required<string>();

  private readonly api = inject(PayApi);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  private readonly router = inject(Router);
  private readonly session = inject(SessionStore);

  protected readonly canJournal = this.session.can('journal.read');
  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly advice = signal<{ key: string; params: Record<string, unknown> } | null>(null);
  protected readonly payment = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.payment : null;
  });
  protected readonly tone = computed<StatusTone>(() => {
    const p = this.payment();
    return p ? (PAYMENT_TONE[p.status] ?? 'neutral') : 'neutral';
  });
  private readonly me = computed(() => this.session.me()?.user.id ?? null);
  protected readonly actions = computed(() =>
    employeePaymentActionsOf(this.payment() ?? { status: 'RECHAZADO', preparedBy: { id: '', name: null } }, this.me(), (code) =>
      this.session.can(code)
    )
  );
  protected readonly anyAction = computed(() => {
    const a = this.actions();
    return a.approve.show || a.reject.show || a.void.show;
  });
  protected readonly barredNote = computed(() => {
    const a = this.actions();
    if ([a.approve, a.reject].some((action) => action.show && action.barred)) return 'purchasing.employeePaymentPage.barred';
    return a.void.show && a.void.barred ? 'purchasing.employeePaymentPage.voidBarred' : null;
  });
  protected readonly data = computed<KeyValueItem[]>(() => {
    const p = this.payment()!;
    return [
      { label: this.t('employeePayment.employee'), value: `${p.employee.code} ${p.employee.name}` },
      {
        label: this.t('employeePayment.advances'),
        value: p.advances.map((advance) => `${advance.number} (Q ${formatMoney(advance.amount)})`).join(', ') || null
      },
      {
        label: this.t('employeePayment.funds'),
        value: p.funds.map((fund) => `${fund.name} (Q ${formatMoney(fund.amount)})`).join(', ') || null
      },
      { label: this.t('employeePayment.preparedBy'), value: p.preparedBy.name ?? null },
      { label: this.t('employeePayment.decidedBy'), value: p.decidedBy?.name ?? null },
      { label: this.t('employeePayment.method'), value: this.t(`method.${p.method}`) },
      { label: this.t('employeePayment.reference'), value: p.reference ?? this.t('employeePaymentPage.noReference') },
      { label: this.t('employeePayment.date'), value: formatDate(p.paymentDate) }
    ];
  });

  constructor() {
    effect(() => {
      this.id();
      untracked(() => void this.reload());
    });
  }

  protected statusLabel(status: string): string {
    const full = `purchasing.paymentStatus.${status}`;
    const text = this.translate.instant(full) as string;
    return text === full ? status : text;
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  protected barred(action: { show: boolean; barred?: boolean }): boolean {
    return action.show && !!action.barred;
  }

  protected back(): void {
    void this.router.navigate(['/compras/pagos-empleados']);
  }

  protected async reload(): Promise<void> {
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      this.load.set({ state: 'ready', payment: await firstValueFrom(this.api.getEmployeePayment({ path: { id: this.id() } })) });
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  /** UC-PAY-062: posts the payment's entry; the preparer cannot approve it. */
  protected approve(p: EmployeePaymentResponse): Promise<void> {
    return this.run(
      {
        title: 'purchasing.employeePaymentPage.confirm.approve.title',
        message: 'purchasing.employeePaymentPage.confirm.approve.message',
        warning: 'purchasing.employeePaymentPage.confirm.approve.warning',
        params: this.params(p),
        confirmLabel: 'purchasing.employeePaymentPage.confirm.approve.confirm',
        icon: 'check_circle',
        action: () => this.api.approveEmployeePayment({ path: { id: p.id }, header: { 'If-Match': `"${p.version}"` } })
      },
      (saved) => ({ key: 'purchasing.employeePaymentPage.done.approved', params: { number: saved.number } })
    );
  }

  /** UC-PAY-063: a required reason; the advance goes back to waiting for payment. */
  protected reject(p: EmployeePaymentResponse): Promise<void> {
    return this.run(
      {
        title: 'purchasing.employeePaymentPage.confirm.reject.title',
        message: 'purchasing.employeePaymentPage.confirm.reject.message',
        params: this.params(p),
        tone: 'warn',
        confirmLabel: 'purchasing.employeePaymentPage.confirm.reject.confirm',
        icon: 'cancel',
        reason: { label: 'purchasing.employeePaymentPage.confirm.reject.reason', maxLength: PAYMENT_REASON_LENGTH },
        action: (reason) =>
          this.api.rejectEmployeePayment({ path: { id: p.id }, header: { 'If-Match': `"${p.version}"` } }, {
            reason: reason.trim()
          } as never)
      },
      () => ({ key: 'purchasing.employeePaymentPage.done.rejected', params: {} })
    );
  }

  /** UC-PAY-064: the entry is reversed; whoever prepared the payment cannot void it. */
  protected voidPayment(p: EmployeePaymentResponse): Promise<void> {
    return this.run(
      {
        title: 'purchasing.employeePaymentPage.confirm.void.title',
        message: 'purchasing.employeePaymentPage.confirm.void.message',
        warning: 'purchasing.employeePaymentPage.confirm.void.warning',
        params: { ...this.params(p), entry: p.entry?.number ?? '' },
        tone: 'warn',
        confirmLabel: 'purchasing.employeePaymentPage.confirm.void.confirm',
        icon: 'block',
        reason: { label: 'purchasing.employeePaymentPage.confirm.void.reason', maxLength: PAYMENT_REASON_LENGTH },
        errorLink: reconciledVoidLink(this.session.can('bank.read')),
        action: (reason) =>
          this.api.voidEmployeePayment({ path: { id: p.id }, header: { 'If-Match': `"${p.version}"` } }, { reason: reason.trim() } as never)
      },
      () => ({ key: 'purchasing.employeePaymentPage.done.voided', params: {} })
    );
  }

  private async run(
    options: ActionOptions<EmployeePaymentResponse>,
    done: (saved: EmployeePaymentResponse) => { key: string; params: Record<string, unknown> }
  ): Promise<void> {
    this.advice.set(null);
    const answer = await confirmAndRun(this.confirm, options, (error) => shapedParams(error, FUND_MONEY));
    if (answer.saved) {
      const text = done(answer.saved);
      this.toast.success(text.key, text.params);
      this.load.set({ state: 'ready', payment: answer.saved });
    } else if (answer.refused && ADVISED_REFUSALS.includes(answer.refused.code)) {
      this.advice.set({
        key: `purchasing.employeePaymentPage.advice.${answer.refused.code}`,
        params: shapedParams(answer.refused, FUND_MONEY)
      });
    }
    await this.reload();
  }

  private params(p: EmployeePaymentResponse): Record<string, unknown> {
    return { number: p.number, amount: formatMoney(p.bankAmount), employee: p.employee.name, date: formatDate(p.paymentDate) };
  }

  private t(key: string): string {
    return this.translate.instant(`purchasing.${key}`) as string;
  }
}
