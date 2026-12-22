import { ChangeDetectionStrategy, Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { MatDialog } from '@angular/material/dialog';
import { Router, RouterLink } from '@angular/router';
import type { AdvanceRefundResponse, AdvanceResponse } from '@bba/api';
import { PayApi } from '@bba/api/pay';
import { type ApiError, OriginNav, SessionStore, toApiError, ActionLock } from '@bba/core';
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
  TableComponent,
  ToastService,
  dialogSize,
  formatDate,
  formatInstant,
  formatMoney
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { ADVANCE_REASON_LENGTH, ADVANCE_TONE, REFUND_TONE, advanceActionsOf, advanceShownOf, oneLine } from '../advance-rules';
import { PAYMENT_TONE } from '../payment-rules';
import { RefundDialog, type RefundDialogData } from './refund-dialog';
import { runFromTrigger } from '../run-from-trigger';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; advance: AdvanceResponse };

/**
 * An advance's page (UC-PAY-028; slice 14c-1 stage d): its data, its figures (amount, applied, refunded, balance, ISR to recover),
 * the payments that pay it, the invoices that apply it and its refunds. While `PENDIENTE_PAGO`: "Pagar anticipo" (the payment form
 * with its supplier, UC-PAY-008 A7) and "Cancelar anticipo" with a reason (UC-PAY-040); once paid with a balance: "Registrar
 * reintegro" (UC-PAY-033). The API decides each again; a refusal is said in the confirmation and the page reads the advance again.
 */
@Component({
  selector: 'bba-advance-page',
  imports: [
    RouterLink,
    PageHeaderComponent,
    ButtonComponent,
    CardComponent,
    KeyValueComponent,
    BannerComponent,
    StatusTagComponent,
    TableComponent,
    SpinnerComponent,
    ErrorStateComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'purchasing.advancePage.loading' | translate" />
      }
      @case ('error') {
        <bba-page-header [back]="backTo" [title]="'purchasing.advances.title' | translate" />
        <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
      }
      @default {
        @if (advance(); as a) {
          <bba-page-header
            [back]="backTo"
            [title]="a.number"
            [subtitle]="'purchasing.advancePage.subtitle' | translate: { supplier: a.supplier.legalName, date: date(a.advanceDate) }"
          >
            <div meta>
              <bba-status-tag data-testid="advance-status" [tone]="tone()" [label]="shownLabel(a)" />
            </div>
          </bba-page-header>

          @if (a.status === 'CANCELADO') {
            <bba-banner tone="info" data-testid="cancelled-note">{{
              'purchasing.advancePage.cancelled'
                | translate: { date: instant(a.cancelledAt ?? ''), name: a.cancelledBy?.name ?? '', reason: a.cancelReason ?? '' }
            }}</bba-banner>
          }
          @if (a.status === 'PENDIENTE_PAGO') {
            <bba-banner tone="info" data-testid="pending-note">{{ 'purchasing.advancePage.pending' | translate }}</bba-banner>
          }

          @if (actions().pay || actions().cancel || actions().refund) {
            <div class="actions" data-testid="advance-actions">
              @if (actions().pay) {
                <bba-button
                  variant="filled"
                  icon="paid"
                  data-testid="pay-advance"
                  [label]="'purchasing.advancePage.pay' | translate"
                  (clicked)="pay(a)"
                />
              }
              @if (actions().refund) {
                <bba-button
                  variant="filled"
                  icon="undo"
                  data-testid="refund-advance"
                  [label]="'purchasing.advancePage.refund' | translate"
                  [disabled]="acting.running()"
                  (clicked)="refund(a)"
                />
              }
              @if (actions().cancel) {
                <bba-button
                  variant="outlined"
                  tone="warn"
                  icon="cancel"
                  data-testid="cancel-advance"
                  [label]="'purchasing.advancePage.cancel' | translate"
                  [disabled]="acting.running()"
                  (clicked)="cancel(a)"
                />
              }
            </div>
          }

          <div class="sections">
            <bba-card [heading]="'purchasing.advancePage.data' | translate">
              <bba-key-value data-testid="advance-data" [items]="data()" />
              @if (canSupplier) {
                <p class="partner-link no-print">
                  <a
                    class="link"
                    data-testid="supplier-page-link"
                    [routerLink]="['/socios/proveedores', a.supplier.id]"
                    [state]="origin.from()"
                    >{{ 'purchasing.links.supplier' | translate }}</a
                  >
                </p>
              }
            </bba-card>
            <bba-card [heading]="'purchasing.advancePage.figures' | translate">
              <dl class="facts">
                <div>
                  <dt class="text-caption">{{ 'purchasing.advance.amount' | translate }}</dt>
                  <dd class="amount" data-testid="advance-amount">Q {{ money(a.amount) }}</dd>
                </div>
                <div>
                  <dt class="text-caption">{{ 'purchasing.advance.applied' | translate }}</dt>
                  <dd class="amount" data-testid="advance-applied">Q {{ money(a.applied) }}</dd>
                </div>
                <div>
                  <dt class="text-caption">{{ 'purchasing.advance.refunded' | translate }}</dt>
                  <dd class="amount" data-testid="advance-refunded">Q {{ money(a.refunded) }}</dd>
                </div>
                <div>
                  <dt class="text-caption">{{ 'purchasing.advance.balance' | translate }}</dt>
                  <dd class="amount" data-testid="advance-balance">Q {{ money(a.balance) }}</dd>
                </div>
                @if (a.isrToRecover > 0) {
                  <div>
                    <dt class="text-caption">{{ 'purchasing.advance.isrToRecover' | translate }}</dt>
                    <dd class="amount" data-testid="advance-isr">Q {{ money(a.isrToRecover) }}</dd>
                  </div>
                }
              </dl>
            </bba-card>
          </div>

          <bba-card [heading]="'purchasing.advancePage.payments' | translate">
            @if ((a.payments ?? []).length === 0) {
              <p class="text-secondary none" data-testid="no-payments">{{ 'purchasing.advancePage.noPayments' | translate }}</p>
            } @else {
              <bba-table data-testid="advance-payments" [label]="'purchasing.advancePage.payments' | translate">
                <thead>
                  <tr>
                    <th scope="col">{{ 'purchasing.payment.number' | translate }}</th>
                    <th scope="col" class="hide-xs">{{ 'purchasing.payment.date' | translate }}</th>
                    <th scope="col" class="num">{{ 'purchasing.paymentLine.amount' | translate }}</th>
                    <th scope="col">{{ 'purchasing.payment.status' | translate }}</th>
                  </tr>
                </thead>
                <tbody>
                  @for (payment of a.payments ?? []; track payment.id) {
                    <tr [attr.data-number]="payment.number">
                      <th scope="row" class="cell-nowrap">
                        @if (canPayments) {
                          <a
                            class="mono link"
                            data-testid="payment-link"
                            [routerLink]="['/compras/pagos', payment.id]"
                            [state]="origin.from()"
                            >{{ payment.number }}</a
                          >
                        } @else {
                          <span class="mono">{{ payment.number }}</span>
                        }
                      </th>
                      <td class="cell-nowrap hide-xs">{{ date(payment.paymentDate) }}</td>
                      <td class="num cell-nowrap">{{ money(payment.amount) }}</td>
                      <td>
                        <bba-status-tag
                          [tone]="paymentTone(payment.status)"
                          [label]="label('paymentStatus.' + payment.status, payment.status)"
                        />
                      </td>
                    </tr>
                  }
                </tbody>
              </bba-table>
            }
          </bba-card>

          <bba-card [heading]="'purchasing.advancePage.invoices' | translate">
            @if ((a.invoices ?? []).length === 0) {
              <p class="text-secondary none" data-testid="no-invoices">{{ 'purchasing.advancePage.noInvoices' | translate }}</p>
            } @else {
              <bba-table data-testid="advance-invoices" [label]="'purchasing.advancePage.invoices' | translate">
                <thead>
                  <tr>
                    <th scope="col">{{ 'purchasing.invoice.number' | translate }}</th>
                    <th scope="col" class="hide-xs">{{ 'purchasing.invoice.date' | translate }}</th>
                    <th scope="col" class="num hide-xs">{{ 'purchasing.invoice.total' | translate }}</th>
                    <th scope="col" class="num">{{ 'purchasing.advance.applied' | translate }}</th>
                    <th scope="col" class="num hide-xs">{{ 'purchasing.advance.isrToRecover' | translate }}</th>
                    <th scope="col">{{ 'purchasing.invoice.status' | translate }}</th>
                  </tr>
                </thead>
                <tbody>
                  @for (invoice of a.invoices ?? []; track invoice.id) {
                    <tr [attr.data-number]="invoice.number">
                      <th scope="row" class="cell-nowrap">
                        @if (canInvoices) {
                          <a
                            class="mono link"
                            data-testid="invoice-link"
                            [routerLink]="['/compras/facturas', invoice.id]"
                            [state]="origin.from()"
                            >{{ invoice.number }}</a
                          >
                        } @else {
                          <span class="mono">{{ invoice.number }}</span>
                        }
                      </th>
                      <td class="cell-nowrap hide-xs">{{ date(invoice.invoiceDate) }}</td>
                      <td class="num cell-nowrap hide-xs">{{ money(invoice.total) }}</td>
                      <td class="num cell-nowrap" data-testid="invoice-applied">{{ money(invoice.applied) }}</td>
                      <td class="num cell-nowrap hide-xs">{{ money(invoice.isr) }}</td>
                      <td>
                        <bba-status-tag
                          [tone]="
                            invoice.status === 'CONTABILIZADA'
                              ? 'success'
                              : invoice.status === 'PENDIENTE_AUTORIZACION'
                                ? 'warning'
                                : 'neutral'
                          "
                          [label]="label('invoiceStatus.' + invoice.status, invoice.status)"
                        />
                      </td>
                    </tr>
                  }
                </tbody>
              </bba-table>
            }
          </bba-card>

          <bba-card [heading]="'purchasing.advancePage.refunds' | translate">
            @if ((a.refunds ?? []).length === 0) {
              <p class="text-secondary none" data-testid="no-refunds">{{ 'purchasing.advancePage.noRefunds' | translate }}</p>
            } @else {
              <bba-table data-testid="advance-refunds" [label]="'purchasing.advancePage.refunds' | translate">
                <thead>
                  <tr>
                    <th scope="col">{{ 'purchasing.refund.number' | translate }}</th>
                    <th scope="col" class="hide-xs">{{ 'purchasing.refund.date' | translate }}</th>
                    <th scope="col" class="num">{{ 'purchasing.refund.amount' | translate }}</th>
                    <th scope="col">{{ 'purchasing.refund.status' | translate }}</th>
                  </tr>
                </thead>
                <tbody>
                  @for (refund of a.refunds ?? []; track refund.id) {
                    <tr [attr.data-number]="refund.number">
                      <th scope="row" class="cell-nowrap">
                        <a
                          class="mono link"
                          data-testid="refund-link"
                          [routerLink]="['/compras/anticipos/reintegros', refund.id]"
                          [state]="origin.from()"
                          >{{ refund.number }}</a
                        >
                      </th>
                      <td class="cell-nowrap hide-xs">{{ date(refund.refundDate) }}</td>
                      <td class="num cell-nowrap">{{ money(refund.amount) }}</td>
                      <td>
                        <bba-status-tag
                          [tone]="refundTone(refund.status)"
                          [label]="label('refundStatus.' + refund.status, refund.status)"
                        />
                      </td>
                    </tr>
                  }
                </tbody>
              </bba-table>
            }
          </bba-card>

          <p class="text-secondary text-caption trail" data-testid="trail">
            {{ 'purchasing.advancePage.trail' | translate: { name: a.recordedBy.name ?? '', created: instant(a.createdAt) } }}
          </p>
        }
      }
    }
  `,
  styles: `
    .partner-link {
      margin: var(--space-2) 0 0;
    }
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
    .trail,
    .none {
      margin: 0;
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
  `
})
export class AdvancePage {
  readonly id = input.required<string>();

  private readonly api = inject(PayApi);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  protected readonly origin = inject(OriginNav);
  /** UX-2: back to the page this one was opened from, else the list (read once: the page may rewrite its own query). */
  protected readonly backTo = this.origin.back({
    url: '/compras/anticipos',
    label: this.translate.instant('purchasing.advances.title') as string
  });
  private readonly router = inject(Router);
  private readonly session = inject(SessionStore);
  protected readonly canSupplier = this.session.can('supplier.read');
  private readonly dialog = inject(MatDialog);

  protected readonly canPayments = this.session.can('payment.read');
  protected readonly canInvoices = this.session.can('supplier_invoice.read');
  /** A write behind a dialog runs until the page shows what is stored: meanwhile every write of the page waits (GEN-10). */
  protected readonly acting = new ActionLock();
  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly advance = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.advance : null;
  });
  protected readonly tone = computed(() => {
    const a = this.advance();
    return a ? (ADVANCE_TONE[advanceShownOf(a)] ?? 'neutral') : 'neutral';
  });
  protected readonly actions = computed(() => advanceActionsOf(this.advance()!, (permission) => this.session.can(permission)));
  protected readonly data = computed<KeyValueItem[]>(() => {
    const a = this.advance()!;
    return [
      { label: this.t('advance.kind'), value: this.label(`advanceKind.${a.kind}`, a.kind) },
      {
        label: this.t('advance.supplier'),
        value: `${a.supplier.code} ${a.supplier.legalName}${a.supplier.nit ? ` · NIT ${a.supplier.nit}` : ''}`
      },
      { label: this.t('advance.branch'), value: `${a.branch.code} ${a.branch.name}` },
      { label: this.t('advance.date'), value: formatDate(a.advanceDate) },
      { label: this.t('advance.order'), value: a.purchaseOrder?.number ?? null, mono: true },
      { label: this.t('advance.purpose'), value: a.purpose },
      { label: this.t('advance.account'), value: a.account ? `${a.account.code} ${a.account.name}` : null },
      { label: this.t('order.currency'), value: a.currency }
    ];
  });

  constructor() {
    effect(() => {
      this.id();
      untracked(() => void this.reload());
    });
  }

  protected shownLabel(advance: AdvanceResponse): string {
    const shown = advanceShownOf(advance);
    return shown === 'LIQUIDADO' ? this.label('advance.paidSettled', shown) : this.label(`advanceStatus.${shown}`, shown);
  }

  protected paymentTone(status: string) {
    return PAYMENT_TONE[status as keyof typeof PAYMENT_TONE] ?? 'neutral';
  }

  protected refundTone(status: string) {
    return REFUND_TONE[status as keyof typeof REFUND_TONE] ?? 'neutral';
  }

  protected date(iso: string): string {
    return formatDate(iso);
  }

  protected instant(iso: string): string {
    return iso ? formatInstant(iso) : '';
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  /** UC-PAY-008 A7: the payment form with the advance's supplier, where its `ANTICIPO` line is offered. */
  protected pay(a: AdvanceResponse): void {
    void this.origin.open(
      this.router.createUrlTree(['/compras/pagos/nuevo'], { queryParams: { proveedor: a.supplier.id, anticipo: a.id } })
    );
  }

  /** UC-PAY-033: the refund's dialog; the page then shows the advance as stored and the toast names the refund. */
  protected refund(a: AdvanceResponse): Promise<void> {
    return runFromTrigger(this.acting, async () => {
      const ref = this.dialog.open<RefundDialog, RefundDialogData, AdvanceRefundResponse>(RefundDialog, {
        ...dialogSize('md'),
        data: { advance: a }
      });
      const saved = await firstValueFrom(ref.afterClosed());
      if (saved) this.toast.success('purchasing.refundDialog.done', { number: saved.number });
      await this.reload();
    });
  }

  /** UC-PAY-040: "Cancelar anticipo" with a reason, the advance's version as `If-Match`; a refusal stays in the dialog. */
  protected async cancel(a: AdvanceResponse): Promise<void> {
    let saved: AdvanceResponse | null = null;
    // write-lock-ignore: the action answers the advance and the page shows it in the same turn the dialog closes
    const confirmed = await firstValueFrom(
      this.confirm.confirm({
        title: 'purchasing.advancePage.confirm.cancel.title',
        message: 'purchasing.advancePage.confirm.cancel.message',
        warning: 'purchasing.advancePage.confirm.cancel.warning',
        params: { number: a.number, supplier: a.supplier.legalName, amount: formatMoney(a.amount) },
        tone: 'warn',
        confirmLabel: 'purchasing.advancePage.confirm.cancel.confirm',
        icon: 'cancel',
        reason: { label: 'purchasing.advancePage.confirm.cancel.reason', maxLength: ADVANCE_REASON_LENGTH, singleLine: true },
        action: async (reason) => {
          saved = await firstValueFrom(
            this.api.cancelAdvance({ path: { id: a.id }, header: { 'If-Match': `"${a.version}"` } }, { reason: oneLine(reason) })
          );
        }
      })
    );
    if (confirmed && saved) {
      this.toast.success('purchasing.advancePage.done.cancelled', { number: a.number });
      this.load.set({ state: 'ready', advance: saved });
      return;
    }
    await this.reload();
  }

  protected async reload(): Promise<void> {
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      this.load.set({ state: 'ready', advance: await firstValueFrom(this.api.getAdvance({ path: { id: this.id() } })) });
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  /** A label of the area, or the raw code when it has none. */
  protected label(key: string, raw: string): string {
    const full = `purchasing.${key}`;
    const text = this.translate.instant(full) as string;
    return text === full ? raw : text;
  }

  private t(key: string): string {
    return this.translate.instant(`purchasing.${key}`) as string;
  }
}
