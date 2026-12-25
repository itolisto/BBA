import { ChangeDetectionStrategy, Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { RouterLink } from '@angular/router';
import type { CustomerRefundResponse } from '@bba/api';
import { SalApi } from '@bba/api/sal';
import { type ApiError, OriginNav, SessionStore, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  CardComponent,
  ConfirmDialogService,
  ErrorStateComponent,
  type KeyValueItem,
  KeyValueComponent,
  PageHeaderComponent,
  PrintHeaderComponent,
  ReasonComponent,
  SpinnerComponent,
  StatusTagComponent,
  ToastService,
  formatDate,
  formatInstant,
  formatMoney
} from '@bba/ui';
import { reconciledVoidLink } from '@bba/widgets';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { REFUND_REASON_LENGTH, REFUND_TONE, refundOffers } from '../refund-rules';
import { approvalAdvice, refundRefusalParams } from './refund-errors';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; refund: CustomerRefundResponse };

/**
 * A refund's page (UC-SAL-061; `/ventas/reembolsos/:id`): the sale it pays back, the amount, date, cheque or transfer, the bank
 * account, the account it debits, its approval round and its entry. Actions, each only for the permission and the state it applies to
 * (the server decides): "Aprobar" (UC-SAL-064) and "Rechazar" with a reason (UC-SAL-065) for `customer_refund.approve`, approving
 * disabled with the reason for the preparer and for who confirmed a cheque it counts; "Retirar" (UC-SAL-066), the preparer's;
 * "Anular reembolso" with a reason (UC-SAL-067) for `customer_refund.void`, disabled for the preparer and the approver. Each sends
 * the version on screen as `If-Match`. "Imprimir" prints the voucher with its signature lines.
 */
@Component({
  selector: 'bba-refund-page',
  host: { class: 'navy-workspace' },
  imports: [
    RouterLink,
    PageHeaderComponent,
    PrintHeaderComponent,
    ReasonComponent,
    ButtonComponent,
    BannerComponent,
    CardComponent,
    KeyValueComponent,
    StatusTagComponent,
    SpinnerComponent,
    ErrorStateComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (refund(); as r) {
      <bba-print-header
        [title]="'sales.customerRefund.pageTitle' | translate: { number: r.number }"
        [subtitle]="r.customer.legalName"
        [printTitle]="'sales.customerRefund.printTitle' | translate: { number: r.number }"
        [cut]="'sales.customerRefund.printCut' | translate: { date: date(r.refundDate), status: statusLabel(r.status) }"
        [back]="back"
      >
        <div meta class="tags">
          <bba-status-tag data-testid="refund-status" [tone]="tone()" [label]="statusLabel(r.status)" />
        </div>
        <ng-container actions>
          @if (offers()?.decide) {
            <bba-button
              variant="filled"
              icon="check_circle"
              data-testid="approve-refund"
              [label]="'sales.customerRefund.approve' | translate"
              [disabled]="!!offers()?.approveBarred || acting()"
              (clicked)="approve(r)"
            />
          }
          @if (offers()?.withdraw) {
            <bba-button
              variant="outlined"
              icon="undo"
              data-testid="withdraw-refund"
              [label]="'sales.customerRefund.withdraw' | translate"
              [disabled]="acting()"
              (clicked)="withdraw(r)"
            />
          }
          @if (offers()?.decide) {
            <bba-button
              variant="outlined"
              tone="warn"
              icon="cancel"
              data-testid="reject-refund"
              [label]="'sales.customerRefund.reject' | translate"
              [disabled]="!!offers()?.rejectBarred || acting()"
              (clicked)="reject(r)"
            />
          }
          @if (offers()?.void) {
            <bba-button
              variant="outlined"
              tone="warn"
              icon="block"
              data-testid="void-refund"
              [label]="'sales.customerRefund.void' | translate"
              [disabled]="!!offers()?.voidBarred || acting()"
              (clicked)="voidRefund(r)"
            />
          }
        </ng-container>
      </bba-print-header>
    } @else {
      <bba-page-header [title]="'sales.customerRefund.pageTitleLoading' | translate" [back]="back" />
    }

    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'sales.customerRefund.loading' | translate" />
      }
      @case ('error') {
        <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
      }
      @default {
        @if (refund(); as r) {
          @if (offers()?.approveBarred; as role) {
            <!-- BR-APR-002, BR-SAL-053: said in words beside the disabled action. -->
            <bba-reason class="no-print" data-testid="approve-barred" [text]="'sales.barred.' + role" />
          }
          @if (offers()?.voidBarred) {
            <!-- BR-APR-007 -->
            <bba-reason class="no-print" data-testid="void-barred" text="sales.customerRefund.voidBarred" />
          }
          @switch (r.status) {
            @case ('PENDIENTE') {
              <bba-banner class="no-print" tone="info" data-testid="pending-refund">{{
                'sales.customerRefund.pendingNote' | translate
              }}</bba-banner>
            }
            @case ('RECHAZADO') {
              <bba-banner tone="danger" data-testid="rejected-refund">{{
                'sales.customerRefund.rejectedNote'
                  | translate: { by: r.round.decidedBy?.name ?? '', at: instant(r.round.decidedAt), reason: r.round.reason ?? '' }
              }}</bba-banner>
            }
            @case ('RETIRADO') {
              <bba-banner tone="info" data-testid="withdrawn-refund">{{
                'sales.customerRefund.withdrawnNote' | translate: { at: instant(r.updatedAt) }
              }}</bba-banner>
            }
            @case ('ANULADO') {
              <bba-banner tone="info" data-testid="voided-refund">{{
                'sales.customerRefund.voidedNote'
                  | translate: { by: r.voidedBy?.name ?? '', at: instant(r.voidedAt), reason: r.voidReason ?? '' }
              }}</bba-banner>
            }
          }

          @if (advice(); as advised) {
            <bba-banner class="no-print" tone="warning" data-testid="refusal-advice">{{
              advised.key | translate: advised.params
            }}</bba-banner>
          }

          <div class="grid">
            <bba-card [heading]="'sales.customerRefund.data' | translate" data-testid="refund-data">
              <bba-key-value [items]="dataItems()" />
              <p class="links no-print">
                @if (canSales) {
                  <a class="link" data-testid="sale-link" [routerLink]="['/ventas', r.sale.id]" [state]="origin.from()">{{
                    'sales.customerRefund.openSale' | translate: { number: r.sale.number }
                  }}</a>
                }
              </p>
            </bba-card>
            <bba-card [heading]="'sales.customerRefund.round' | translate" data-testid="refund-round">
              <bba-key-value [items]="roundItems()" />
            </bba-card>
          </div>

          <bba-card [heading]="'sales.customerRefund.accounting' | translate" data-testid="refund-accounting">
            <dl class="facts">
              <div>
                <dt class="text-caption">{{ 'sales.customerRefund.payableAccount' | translate }}</dt>
                <dd>
                  <span class="mono">{{ r.payableAccount.code }}</span> {{ r.payableAccount.name }}
                </dd>
              </div>
              <div>
                <dt class="text-caption">{{ 'sales.customerRefund.entry' | translate }}</dt>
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
                    <span class="text-secondary" data-testid="no-entry">{{ 'sales.customerRefund.noEntry' | translate }}</span>
                  }
                </dd>
              </div>
              @if (r.reversal; as reversal) {
                <div>
                  <dt class="text-caption">{{ 'sales.customerRefund.reversal' | translate }}</dt>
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
            </dl>
          </bba-card>

          <div class="print-only signatures">
            <p>{{ 'sales.customerRefund.signPrepared' | translate }}</p>
            <p>{{ 'sales.customerRefund.signApproved' | translate }}</p>
            <p>{{ 'sales.customerRefund.signReceived' | translate }}</p>
          </div>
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
    .tags {
      display: flex;
      flex-wrap: wrap;
      gap: var(--space-2);
    }
    .grid {
      display: grid;
      grid-template-columns: repeat(2, minmax(0, 1fr));
      gap: var(--space-4);
      @include bp.down(sm) {
        grid-template-columns: minmax(0, 1fr);
      }
    }
    .links {
      margin: var(--space-3) 0 0;
    }
    .links:empty {
      display: none;
    }
    .facts {
      display: grid;
      grid-template-columns: repeat(auto-fill, minmax(15rem, 1fr));
      gap: var(--space-3) var(--space-4);
      margin: 0;
    }
    dd {
      margin: 0;
    }
    .signatures {
      grid-template-columns: repeat(3, 1fr);
      gap: var(--space-4);
      margin-top: var(--space-8);
      text-align: center;
    }
    .signatures p {
      margin: 0;
      padding-top: var(--space-2);
      border-top: 1px solid var(--text-primary);
    }
    @media print {
      .signatures {
        display: grid;
      }
    }
  `
})
export class RefundPage {
  readonly id = input.required<string>();

  private readonly api = inject(SalApi);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  private readonly session = inject(SessionStore);
  protected readonly origin = inject(OriginNav);

  /** The page the refund was opened from (UX-2), else the list of refunds. */
  protected readonly back = this.origin.back({
    url: '/ventas/reembolsos',
    label: this.translate.instant('sales.customerRefunds.title') as string
  });
  protected readonly canJournal = this.session.can('journal.read');
  protected readonly canSales = this.session.can('sale.read');
  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly acting = signal(false);
  /** The advice of a refused approval, said under the header. */
  protected readonly advice = signal<{ key: string; params: Record<string, unknown> } | null>(null);

  protected readonly refund = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.refund : null;
  });
  protected readonly tone = computed(() => {
    const r = this.refund();
    return r ? (REFUND_TONE[r.status] ?? 'neutral') : 'neutral';
  });
  protected readonly offers = computed(() => {
    const r = this.refund();
    return r
      ? refundOffers(r, {
          me: this.session.me()?.user.id ?? null,
          canPrepare: this.session.can('customer_refund.prepare'),
          canApprove: this.session.can('customer_refund.approve'),
          canVoid: this.session.can('customer_refund.void')
        })
      : null;
  });

  protected readonly dataItems = computed<KeyValueItem[]>(() => {
    const r = this.refund()!;
    return [
      { label: this.t('customerRefund.customer'), value: `${r.customer.code} ${r.customer.legalName}` },
      { label: this.t('customerRefund.nit'), value: r.customer.nit, mono: true },
      { label: this.t('customerRefund.sale'), value: `${r.sale.number} · ${formatDate(r.sale.saleDate)}`, mono: true },
      { label: this.t('customerRefund.saleTotal'), value: `Q ${formatMoney(r.sale.total)}` },
      { label: this.t('customerRefund.saleBalance'), value: `Q ${formatMoney(r.sale.balance)}` },
      { label: this.t('customerRefund.amount'), value: `Q ${formatMoney(r.amount)}` },
      { label: this.t('customerRefund.date'), value: formatDate(r.refundDate) },
      { label: this.t('customerRefund.method'), value: this.label(`customerRefundMethod.${r.method}`, r.method) },
      ...(r.bankAccount ? [{ label: this.t('customerRefund.account'), value: `${r.bankAccount.name} · ${r.bankAccount.bankName}` }] : []),
      {
        label: this.t(r.method === 'CHEQUE' ? 'customerRefund.chequeNumber' : 'customerRefund.transferReference'),
        value: r.reference,
        mono: true
      },
      { label: this.t('customerRefund.payee'), value: r.payeeName }
    ];
  });

  protected readonly roundItems = computed<KeyValueItem[]>(() => {
    const r = this.refund()!;
    return [
      { label: this.t('customerRefund.requestedBy'), value: r.round.requestedBy.name ?? null },
      { label: this.t('customerRefund.requestedAt'), value: formatInstant(r.createdAt) },
      ...(r.round.decidedBy
        ? [
            { label: this.t('customerRefund.decidedBy'), value: r.round.decidedBy.name ?? null },
            { label: this.t('customerRefund.decidedAt'), value: r.round.decidedAt ? formatInstant(r.round.decidedAt) : null }
          ]
        : [])
    ];
  });

  constructor() {
    effect(() => {
      this.id();
      untracked(() => void this.reload());
    });
  }

  protected date(iso: string): string {
    return formatDate(iso);
  }

  protected instant(iso: string | null | undefined): string {
    return iso ? formatInstant(iso) : '';
  }

  protected statusLabel(status: string): string {
    return this.label(`customerRefundStatus.${status}`, status);
  }

  protected async reload(): Promise<void> {
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      const refund = await firstValueFrom(this.api.getCustomerRefund({ path: { id: this.id() } }));
      this.load.set({ state: 'ready', refund });
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  /** UC-SAL-064: the refund posts its entry, payable to bank. */
  protected async approve(r: CustomerRefundResponse): Promise<void> {
    await this.decide(r, {
      title: 'sales.customerRefund.confirmApprove.title',
      message: 'sales.customerRefund.confirmApprove.message',
      warning: 'sales.customerRefund.confirmApprove.warning',
      confirmLabel: 'sales.customerRefund.confirmApprove.confirm',
      icon: 'check_circle',
      done: 'sales.customerRefund.done.approved',
      run: () => firstValueFrom(this.api.approveCustomerRefund({ path: { id: r.id }, header: { 'If-Match': `"${r.version}"` } }))
    });
  }

  /** UC-SAL-065: a reason of 1 to 500 characters. */
  protected async reject(r: CustomerRefundResponse): Promise<void> {
    await this.decide(r, {
      title: 'sales.customerRefund.confirmReject.title',
      message: 'sales.customerRefund.confirmReject.message',
      confirmLabel: 'sales.customerRefund.confirmReject.confirm',
      icon: 'cancel',
      tone: 'warn',
      reason: { label: 'sales.customerRefund.confirmReject.reason', maxLength: REFUND_REASON_LENGTH },
      done: 'sales.customerRefund.done.rejected',
      run: (reason) =>
        firstValueFrom(
          this.api.rejectCustomerRefund({ path: { id: r.id }, header: { 'If-Match': `"${r.version}"` } }, { reason: reason.trim() })
        )
    });
  }

  /** UC-SAL-066: the preparer takes back a refund nobody has decided. */
  protected async withdraw(r: CustomerRefundResponse): Promise<void> {
    await this.decide(r, {
      title: 'sales.customerRefund.confirmWithdraw.title',
      message: 'sales.customerRefund.confirmWithdraw.message',
      confirmLabel: 'sales.customerRefund.confirmWithdraw.confirm',
      icon: 'undo',
      done: 'sales.customerRefund.done.withdrawn',
      run: () => firstValueFrom(this.api.withdrawCustomerRefund({ path: { id: r.id }, header: { 'If-Match': `"${r.version}"` } }))
    });
  }

  /** UC-SAL-067: the entry is reversed; a transfer's reference is freed, a cheque's number stays taken. */
  protected async voidRefund(r: CustomerRefundResponse): Promise<void> {
    await this.decide(r, {
      title: 'sales.customerRefund.confirmVoid.title',
      message: 'sales.customerRefund.confirmVoid.message',
      warning: r.method === 'CHEQUE' ? 'sales.customerRefund.confirmVoid.warningCheque' : 'sales.customerRefund.confirmVoid.warning',
      confirmLabel: 'sales.customerRefund.confirmVoid.confirm',
      icon: 'block',
      tone: 'warn',
      reason: { label: 'sales.customerRefund.confirmVoid.reason', maxLength: REFUND_REASON_LENGTH },
      done: 'sales.customerRefund.done.voided',
      // BR-TRE-013: a void refused because its entry is reconciled links to that month's reconciliation.
      errorLink: reconciledVoidLink(this.session.can('bank.read')),
      run: (reason) =>
        firstValueFrom(
          this.api.voidCustomerRefund({ path: { id: r.id }, header: { 'If-Match': `"${r.version}"` } }, { reason: reason.trim() })
        )
    });
  }

  /** One confirmation, its request inside, a toast on success, then the page reads what is stored now (also after a refusal). */
  private async decide(
    r: CustomerRefundResponse,
    options: {
      title: string;
      message: string;
      warning?: string;
      confirmLabel: string;
      icon: string;
      tone?: 'default' | 'warn';
      reason?: { label: string; maxLength: number };
      done: string;
      errorLink?: ReturnType<typeof reconciledVoidLink>;
      run: (reason: string) => Promise<unknown>;
    }
  ): Promise<void> {
    this.acting.set(true);
    this.advice.set(null);
    let done = false;
    try {
      done = await firstValueFrom(
        this.confirm.confirm({
          title: options.title,
          message: options.message,
          ...(options.warning ? { warning: options.warning } : {}),
          params: { number: r.number, amount: formatMoney(r.amount), customer: r.customer.legalName },
          ...(options.tone ? { tone: options.tone } : {}),
          confirmLabel: options.confirmLabel,
          icon: options.icon,
          ...(options.reason ? { reason: options.reason } : {}),
          ...(options.errorLink ? { errorLink: options.errorLink } : {}),
          errorParams: (error: ApiError) => refundRefusalParams(error, (key, raw) => this.label(key, raw)),
          action: async (reason: string) => {
            try {
              await options.run(reason);
            } catch (error) {
              this.advice.set(approvalAdvice(toApiError(error)));
              throw error;
            }
          },
          refresh: () => this.reload()
        })
      );
    } finally {
      this.acting.set(false);
    }
    if (done) this.toast.success(options.done, { number: r.number });
    else await this.reload();
  }

  /** A label of the area, or the raw code when it has none. */
  private label(key: string, raw: string): string {
    const full = `sales.${key}`;
    const text = this.translate.instant(full) as string;
    return text === full ? raw : text;
  }

  private t(key: string): string {
    return this.translate.instant(`sales.${key}`) as string;
  }
}
