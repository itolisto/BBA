import { ChangeDetectionStrategy, Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { Router, RouterLink } from '@angular/router';
import type { ExpenseReportResponse } from '@bba/api';
import { PayApi } from '@bba/api/pay';
import { type ApiError, OriginNav, SessionStore, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  CardComponent,
  ConfirmDialogService,
  ErrorStateComponent,
  formatDate,
  formatInstant,
  formatMoney,
  KeyValueComponent,
  type KeyValueItem,
  PageHeaderComponent,
  ReasonComponent,
  SpinnerComponent,
  StatusTagComponent,
  StepperComponent,
  type StepperStep,
  TableComponent,
  ToastService
} from '@bba/ui';
import { reconciledVoidLink } from '@bba/widgets';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { BudgetHintComponent, type HintInput, budgetHints } from '@bba/widgets';
import { firstValueFrom } from 'rxjs';
import { ADVISED_REFUSALS, type ActionOptions, confirmAndRun, shapedParams } from '../doc-actions';

/** The refusals' cents, those of a petty-cash fund's (`available`) included (BR-PAY-048). */
const FUND_MONEY = ['total', 'amount', 'balance', 'open', 'available'];
import { paymentTimeline } from '../payment-rules';
import { EXPENSE_REASON_LENGTH, EXPENSE_REPORT_TONE, balanceLeft, expenseReportActionsOf } from './expense-rules';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; report: ExpenseReportResponse };

/**
 * An expense report's page (UC-PAY-042): the advance it settles, its receipts by account and dimension, the invoices that apply the
 * advance and what was refunded, its approval (`bba-stepper`), its entry and reversal. "Aprobar" and "Rechazar" (UC-PAY-044,
 * UC-PAY-045) on a pending report for who holds `expense_report.approve`, disabled for who submitted it (BR-APR-002); "Anular"
 * (UC-PAY-046) on a posted one for who holds `expense_report.void`, disabled for its submitter (BR-APR-007). The approval needs the
 * advance's balance to equal the receipts (BR-PAY-047): the page says what is left and the API refuses otherwise.
 */
@Component({
  selector: 'bba-expense-report-page',
  imports: [
    RouterLink,
    PageHeaderComponent,
    ButtonComponent,
    CardComponent,
    KeyValueComponent,
    BannerComponent,
    StatusTagComponent,
    StepperComponent,
    TableComponent,
    SpinnerComponent,
    ErrorStateComponent,
    BudgetHintComponent,
    TranslatePipe,
    ReasonComponent
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'purchasing.expenseReportPage.loading' | translate" />
      }
      @case ('error') {
        <bba-page-header [back]="backTo" [title]="'purchasing.expenseReports.title' | translate" />
        <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
      }
      @default {
        @if (report(); as r) {
          <bba-page-header
            [back]="backTo"
            [title]="r.number"
            [subtitle]="
              r.advance
                ? ('purchasing.expenseReportPage.subtitle' | translate: { employee: r.advance.employee.name, advance: r.advance.number })
                : ('purchasing.expenseReportPage.subtitleFund' | translate: { fund: r.fund?.name ?? '' })
            "
          >
            <div meta>
              <bba-status-tag data-testid="expense-report-status" [tone]="tone()" [label]="statusLabel(r.status)" />
            </div>
          </bba-page-header>

          @if (advice(); as advised) {
            <bba-banner tone="warning" data-testid="refusal-advice">{{ advised.key | translate: advised.params }}</bba-banner>
          }
          @if (r.status === 'PENDIENTE_APROBACION' && left() !== 0) {
            <bba-banner tone="warning" data-testid="balance-open">{{
              (left() > 0 ? 'purchasing.expenseReportPage.balanceOpen' : 'purchasing.expenseReportPage.balanceAbove')
                | translate: { amount: money(absLeft()) }
            }}</bba-banner>
          }
          @if (r.status === 'RECHAZADO') {
            <bba-banner tone="danger" data-testid="rejection">{{
              'purchasing.expenseReportPage.rejected'
                | translate: { reason: r.round.rejectionReason ?? '', date: instant(r.decidedAt ?? '') }
            }}</bba-banner>
          }
          @if (r.status === 'ANULADO') {
            <bba-banner tone="info" data-testid="voided-report">{{
              'purchasing.expenseReportPage.voided'
                | translate: { date: instant(r.voidedAt ?? ''), name: r.voidedBy?.name ?? '', reason: r.voidReason ?? '' }
            }}</bba-banner>
          }

          @if (anyAction()) {
            <div class="actions" data-testid="expense-report-actions">
              @if (actions().approve.show) {
                <bba-button
                  variant="filled"
                  icon="check_circle"
                  data-testid="approve"
                  [label]="'purchasing.expenseReportPage.approve' | translate"
                  [disabled]="barred(actions().approve)"
                  (clicked)="approve(r)"
                />
              }
              @if (actions().reject.show) {
                <bba-button
                  variant="outlined"
                  tone="warn"
                  icon="cancel"
                  data-testid="reject"
                  [label]="'purchasing.expenseReportPage.reject' | translate"
                  [disabled]="barred(actions().reject)"
                  (clicked)="reject(r)"
                />
              }
              @if (actions().void.show) {
                <bba-button
                  variant="outlined"
                  tone="warn"
                  icon="block"
                  data-testid="void-expense-report"
                  [label]="'purchasing.expenseReportPage.void' | translate"
                  [disabled]="barred(actions().void)"
                  (clicked)="voidReport(r)"
                />
              }
            </div>
            @if (barredNote(); as key) {
              <bba-reason data-testid="barred" [text]="key" />
            }
          }

          <div class="sections">
            <bba-card [heading]="'purchasing.expenseReportPage.data' | translate">
              <bba-key-value data-testid="expense-report-data" [items]="data()" />
            </bba-card>
            <div class="column">
              <bba-card [heading]="'purchasing.expenseReportPage.approval' | translate">
                <bba-stepper data-testid="timeline" [label]="'purchasing.expenseReportPage.timeline' | translate" [steps]="timeline()" />
              </bba-card>
              <bba-card [heading]="'purchasing.expenseReportPage.accounting' | translate">
                <dl class="facts">
                  <div>
                    <dt class="text-caption">{{ 'purchasing.expenseReport.entry' | translate }}</dt>
                    <dd>
                      @if (r.entry; as entry) {
                        @if (canJournal) {
                          <a
                            class="mono link"
                            data-testid="entry-link"
                            [routerLink]="['/contabilidad/partidas', entry.id]"
                            [state]="origin.from()"
                            >{{ entry.number }}</a
                          >
                        } @else {
                          <span class="mono" data-testid="entry-number">{{ entry.number }}</span>
                        }
                      } @else {
                        <span class="text-secondary" data-testid="no-entry">{{ 'purchasing.expenseReportPage.noEntry' | translate }}</span>
                      }
                    </dd>
                  </div>
                  @if (r.reversal; as reversal) {
                    <div>
                      <dt class="text-caption">{{ 'purchasing.expenseReportPage.reversal' | translate }}</dt>
                      <dd>
                        @if (canJournal) {
                          <a
                            class="mono link"
                            data-testid="reversal-link"
                            [routerLink]="['/contabilidad/partidas', reversal.id]"
                            [state]="origin.from()"
                            >{{ reversal.number }}</a
                          >
                        } @else {
                          <span class="mono">{{ reversal.number }}</span>
                        }
                      </dd>
                    </div>
                  }
                  <div>
                    <dt class="text-caption">{{ 'purchasing.expenseReport.total' | translate }}</dt>
                    <dd class="amount" data-testid="expense-report-total">Q {{ money(r.total) }}</dd>
                  </div>
                  @if (r.advance; as advance) {
                    <div>
                      <dt class="text-caption">{{ 'purchasing.expenseReport.advanceBalance' | translate }}</dt>
                      <dd class="amount" data-testid="advance-balance">Q {{ money(advance.balance) }}</dd>
                    </div>
                  } @else if (r.fund; as fund) {
                    <div>
                      <dt class="text-caption">{{ 'purchasing.expenseReport.fundBalance' | translate }}</dt>
                      <dd class="amount" data-testid="fund-balance">Q {{ money(fund.balance) }}</dd>
                    </div>
                  }
                  <div>
                    <dt class="text-caption">{{ 'purchasing.expenseReport.refunded' | translate }}</dt>
                    <dd class="amount" data-testid="expense-report-refunded">Q {{ money(r.refunded) }}</dd>
                  </div>
                </dl>
              </bba-card>
            </div>
          </div>

          <bba-card [heading]="'purchasing.expenseReportPage.receipts' | translate">
            <bba-table data-testid="expense-report-lines" [label]="'purchasing.expenseReportPage.receipts' | translate">
              <thead>
                <tr>
                  <th scope="col">{{ 'purchasing.expenseReport.lineNo' | translate }}</th>
                  <th scope="col">{{ 'purchasing.expenseReport.description' | translate }}</th>
                  <th scope="col" class="hide-xs">{{ 'purchasing.expenseReport.document' | translate }}</th>
                  <th scope="col" class="hide-xs">{{ 'purchasing.expenseReport.account' | translate }}</th>
                  <th scope="col" class="hide-xs">{{ 'purchasing.expenseReport.branch' | translate }}</th>
                  <th scope="col" class="num">{{ 'purchasing.expenseReport.amount' | translate }}</th>
                </tr>
              </thead>
              <tbody>
                @for (line of r.lines; track line.lineNo; let i = $index) {
                  <tr>
                    <td class="cell-nowrap">{{ line.lineNo }}</td>
                    <td>
                      {{ line.description }}
                      @if (line.voucher; as voucher) {
                        <span class="text-secondary" data-testid="line-voucher">
                          · {{ 'purchasing.expenseReportPage.voucherNo' | translate: { n: voucher.voucherNo } }}</span
                        >
                      }
                      @if (line.issuerName) {
                        <span class="text-secondary"> · {{ line.issuerName }}</span>
                      }
                      <bba-budget-hint [hint]="hints().get(i)" />
                    </td>
                    <td class="cell-nowrap hide-xs">{{ line.documentRef }} · {{ date(line.documentDate) }}</td>
                    <td class="mono hide-xs">{{ line.account.code }}</td>
                    <td class="hide-xs">{{ line.branch.name }}</td>
                    <td class="num cell-nowrap">{{ money(line.amount) }}</td>
                  </tr>
                }
              </tbody>
            </bba-table>
          </bba-card>

          @if (r.invoices.length > 0) {
            <bba-card [heading]="'purchasing.expenseReportPage.invoices' | translate">
              <bba-table data-testid="expense-report-invoices" [label]="'purchasing.expenseReportPage.invoices' | translate">
                <thead>
                  <tr>
                    <th scope="col">{{ 'purchasing.expenseReport.invoice' | translate }}</th>
                    <th scope="col" class="hide-xs">{{ 'purchasing.expenseReport.invoiceDate' | translate }}</th>
                    <th scope="col" class="num">{{ 'purchasing.expenseReport.applied' | translate }}</th>
                  </tr>
                </thead>
                <tbody>
                  @for (invoice of r.invoices; track invoice.id) {
                    <tr>
                      <th scope="row" class="cell-nowrap">
                        <a class="mono link" [routerLink]="['/compras/facturas', invoice.id]" [state]="origin.from()">{{
                          invoice.number
                        }}</a>
                      </th>
                      <td class="hide-xs">{{ date(invoice.invoiceDate) }}</td>
                      <td class="num cell-nowrap">{{ money(invoice.applied) }}</td>
                    </tr>
                  }
                </tbody>
              </bba-table>
            </bba-card>
          }

          <p class="text-secondary text-caption trail" data-testid="trail">
            {{ 'purchasing.expenseReportPage.trail' | translate: { name: r.submittedBy.name ?? '', created: instant(r.createdAt) } }}
          </p>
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
    .barred,
    .trail {
      margin: 0;
    }
    .sections {
      display: grid;
      grid-template-columns: repeat(auto-fill, minmax(min(26rem, 100%), 1fr));
      gap: var(--space-4);
    }
    .column {
      display: flex;
      flex-direction: column;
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
  `
})
export class ExpenseReportPage {
  readonly id = input.required<string>();

  private readonly api = inject(PayApi);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  protected readonly origin = inject(OriginNav);
  /** UX-2: back to the page this one was opened from, else the list (read once: the page may rewrite its own query). */
  protected readonly backTo = this.origin.back({
    url: '/compras/liquidaciones',
    label: this.translate.instant('purchasing.expenseReports.title') as string
  });
  private readonly router = inject(Router);
  private readonly session = inject(SessionStore);

  protected readonly canJournal = this.session.can('journal.read');
  protected readonly load = signal<Load>({ state: 'loading' });
  /** The advice of the last refused approval, said once under the header. */
  protected readonly advice = signal<{ key: string; params: Record<string, unknown> } | null>(null);
  protected readonly report = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.report : null;
  });
  /**
   * BR-REP-034 (UC-PAY-042 A1): while it waits for its approval, each line's own cell (its account and dimensions, as they will
   * post) and amount in the report date's month, with the report's own reservations left out.
   */
  private readonly hintInput = computed<HintInput | null>(() => {
    const r = this.report();
    if (!r || r.status !== 'PENDIENTE_APROBACION') return null;
    return {
      date: r.reportDate,
      document: { type: 'EXPENSE_REPORT', id: r.id },
      lines: r.lines.map((line) => ({
        amount: line.amount,
        cell: { accountId: line.account.id, costCenterId: line.costCenter?.id ?? null, businessLineId: line.businessLine?.id ?? null }
      }))
    };
  });
  protected readonly hints = budgetHints(() => this.hintInput());
  protected readonly tone = computed(() => {
    const r = this.report();
    return r ? (EXPENSE_REPORT_TONE[r.status] ?? 'neutral') : 'neutral';
  });
  private readonly me = computed(() => this.session.me()?.user.id ?? null);
  protected readonly actions = computed(() => expenseReportActionsOf(this.report()!, this.me(), (code) => this.session.can(code)));
  protected readonly anyAction = computed(() => {
    const a = this.actions();
    return a.approve.show || a.reject.show || a.void.show;
  });
  /** What the receipts leave of the advance's balance while the report waits (BR-PAY-047). */
  protected readonly left = computed(() => {
    const r = this.report();
    return r?.advance ? balanceLeft(r.advance.balance, [{ amount: r.total }]) : 0;
  });
  protected readonly absLeft = computed(() => Math.abs(this.left()));
  protected readonly barredNote = computed(() => {
    const a = this.actions();
    if ([a.approve, a.reject].some((action) => action.show && action.barred)) return 'purchasing.expenseReportPage.barred';
    return a.void.show && a.void.barred ? 'purchasing.expenseReportPage.voidBarred' : null;
  });

  protected readonly data = computed<KeyValueItem[]>(() => {
    const r = this.report()!;
    // A petty-cash fund's report (BR-PAY-048) names its fund and no advance.
    const subject: KeyValueItem[] = r.advance
      ? [
          { label: this.t('expenseReport.employee'), value: `${r.advance.employee.code} ${r.advance.employee.name}` },
          { label: this.t('expenseReport.advance'), value: r.advance.number, mono: true },
          { label: this.t('expenseReport.advanceAmount'), value: `Q ${formatMoney(r.advance.amount)}` }
        ]
      : [
          { label: this.t('expenseReport.fund'), value: r.fund?.name ?? null },
          { label: this.t('expenseReport.fundAmount'), value: r.fund ? `Q ${formatMoney(r.fund.amount)}` : null }
        ];
    return [
      ...subject,
      { label: this.t('expenseReport.date'), value: formatDate(r.reportDate) },
      { label: this.t('expenseReport.submittedBy'), value: r.submittedBy.name ?? null }
    ];
  });

  protected readonly timeline = computed<StepperStep[]>(() => {
    const r = this.report()!;
    return paymentTimeline(
      {
        status: r.status === 'PENDIENTE_APROBACION' ? 'PENDIENTE_APROBACION' : 'CONTABILIZADO',
        round: r.round,
        preparedBy: r.submittedBy,
        createdAt: r.createdAt,
        decidedBy: r.decidedBy,
        decidedAt: r.decidedAt
      },
      {
        prepared: this.t('expenseReportPage.stageSubmitted'),
        approval: this.t('expenseReportPage.stageApproval'),
        by: (name, when) => this.t('page.stepBy', { name: name ?? this.t('page.unknownUser'), when: when ? formatInstant(when) : '' }),
        waiting: this.t('expenseReportPage.waiting')
      }
    );
  });

  constructor() {
    effect(() => {
      this.id();
      untracked(() => void this.reload());
    });
  }

  protected barred(action: { show: boolean; barred?: boolean }): boolean {
    return action.show && !!action.barred;
  }

  protected statusLabel(status: string): string {
    const full = `purchasing.expenseReportStatus.${status}`;
    const text = this.translate.instant(full) as string;
    return text === full ? status : text;
  }

  protected instant(iso: string): string {
    return iso ? formatInstant(iso) : '';
  }

  protected date(iso: string): string {
    return formatDate(iso);
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  protected async reload(): Promise<void> {
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      this.load.set({ state: 'ready', report: await firstValueFrom(this.api.getExpenseReport({ path: { id: this.id() } })) });
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  /** UC-PAY-044: posts the report's entry and settles the advance. */
  protected approve(r: ExpenseReportResponse): Promise<void> {
    return this.run(
      {
        title: 'purchasing.expenseReportPage.confirm.approve.title',
        message: 'purchasing.expenseReportPage.confirm.approve.message',
        warning: 'purchasing.expenseReportPage.confirm.approve.warning',
        params: this.params(r),
        confirmLabel: 'purchasing.expenseReportPage.confirm.approve.confirm',
        icon: 'check_circle',
        action: () => this.api.approveExpenseReport({ path: { id: r.id }, header: { 'If-Match': `"${r.version}"` } })
      },
      (saved) => ({ key: 'purchasing.expenseReportPage.done.approved', params: { number: saved.number, entry: saved.entry?.number ?? '' } })
    );
  }

  /** UC-PAY-045: a required reason; nothing is posted. */
  protected reject(r: ExpenseReportResponse): Promise<void> {
    return this.run(
      {
        title: 'purchasing.expenseReportPage.confirm.reject.title',
        message: 'purchasing.expenseReportPage.confirm.reject.message',
        params: this.params(r),
        tone: 'warn',
        confirmLabel: 'purchasing.expenseReportPage.confirm.reject.confirm',
        icon: 'cancel',
        reason: { label: 'purchasing.expenseReportPage.confirm.reject.reason', maxLength: EXPENSE_REASON_LENGTH },
        action: (reason) =>
          this.api.rejectExpenseReport({ path: { id: r.id }, header: { 'If-Match': `"${r.version}"` } }, { reason: reason.trim() })
      },
      () => ({ key: 'purchasing.expenseReportPage.done.rejected', params: {} })
    );
  }

  /** UC-PAY-046: the entry is reversed and the advance opens again. */
  protected voidReport(r: ExpenseReportResponse): Promise<void> {
    return this.run(
      {
        title: 'purchasing.expenseReportPage.confirm.void.title',
        message: 'purchasing.expenseReportPage.confirm.void.message',
        warning: 'purchasing.expenseReportPage.confirm.void.warning',
        params: { ...this.params(r), entry: r.entry?.number ?? '' },
        tone: 'warn',
        confirmLabel: 'purchasing.expenseReportPage.confirm.void.confirm',
        icon: 'block',
        reason: { label: 'purchasing.expenseReportPage.confirm.void.reason', maxLength: EXPENSE_REASON_LENGTH },
        errorLink: reconciledVoidLink(this.session.can('bank.read')),
        action: (reason) =>
          this.api.voidExpenseReport({ path: { id: r.id }, header: { 'If-Match': `"${r.version}"` } }, { reason: reason.trim() })
      },
      () => ({ key: 'purchasing.expenseReportPage.done.voided', params: {} })
    );
  }

  private async run(
    options: Omit<ActionOptions<ExpenseReportResponse>, 'refresh'>,
    done: (saved: ExpenseReportResponse) => { key: string; params: Record<string, unknown> }
  ): Promise<void> {
    this.advice.set(null);
    const answer = await confirmAndRun(this.confirm, { ...options, refresh: () => this.reload() }, (error) =>
      shapedParams(error, FUND_MONEY)
    );
    if (answer.saved) {
      const text = done(answer.saved);
      this.toast.success(text.key, text.params);
      this.load.set({ state: 'ready', report: answer.saved });
      return;
    }
    if (answer.refused && ADVISED_REFUSALS.includes(answer.refused.code)) {
      this.advice.set({
        key: `purchasing.expenseReportPage.advice.${answer.refused.code}`,
        params: shapedParams(answer.refused, FUND_MONEY)
      });
    }
    await this.reload();
  }

  private params(r: ExpenseReportResponse): Record<string, unknown> {
    return {
      number: r.number,
      total: formatMoney(r.total),
      employee: r.advance?.employee.name ?? r.fund?.name ?? '',
      advance: r.advance?.number ?? r.fund?.name ?? '',
      date: formatDate(r.reportDate)
    };
  }

  private t(key: string, params?: Record<string, unknown>): string {
    return this.translate.instant(`purchasing.${key}`, params) as string;
  }
}
