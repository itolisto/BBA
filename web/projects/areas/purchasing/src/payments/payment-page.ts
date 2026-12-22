import { ChangeDetectionStrategy, Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { MatDialog } from '@angular/material/dialog';
import { Router, RouterLink } from '@angular/router';
import type { SupplierPaymentResponse } from '@bba/api';
import { PayApi } from '@bba/api/pay';
import { type ApiError, OriginNav, SessionStore, toApiError, ActionLock } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  CardComponent,
  ConfirmDialogService,
  dialogSize,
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
import { type Observable, firstValueFrom } from 'rxjs';
import { WITHHOLDING_TONE, type WithholdingStatus } from '../isr-rules';
import {
  ELECTRONIC_METHODS,
  LATE_REFERENCE_METHODS,
  PAYMENT_REASON_LENGTH,
  PAYMENT_TONE,
  type PaymentActionState,
  paymentActionsOf,
  paymentTimeline
} from '../payment-rules';
import { BankReferenceDialog, type BankReferenceDialogData } from './bank-reference-dialog';
import { runFromTrigger } from '../run-from-trigger';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; payment: SupplierPaymentResponse };

/** Refusals of an approval whose advice the dialog cannot hold: said on the page once the dialog is closed (UC-PAY-009 E4, E8). */
const ADVISED = ['PAY_SUPPLIER_NOT_ACTIVE', 'PAY_BANK_NOT_VERIFIED', 'JRN_PERIOD_CLOSED', 'JRN_PERIOD_MISSING'];

/**
 * A supplier payment's page (UC-PAY-007): the header facts (supplier, bank account and the ledger account it credits, method,
 * reference, date, notes, total), the payee's bank details while it is pending (only answered to who prepares or approves payments),
 * the invoices it pays with each one's balance now, its approval (`bba-stepper`: prepared, then approved or rejected), its entry and
 * reversal, and a rejection's or a void's reason. "Aprobar" and "Rechazar" (UC-PAY-009, UC-PAY-011) on a pending payment for who
 * holds `payment.approve`, disabled for its preparer (BR-APR-002); "Anular pago" (UC-PAY-010) on a posted one for who holds
 * `payment.void`; "Completar referencia bancaria" or "Cambiar referencia" (UC-PAY-025, slice 14b) on a posted ACH or electronic one
 * for who holds `payment_reference.update`, its reference and the bank's lot in a dialog. Every action sends the version on screen as
 * `If-Match`; a refusal is said in the confirmation (with its figures
 * formatted), the advice a closed period or a supplier back in approval needs is said on the page after it, and the page then shows
 * what is stored now.
 */
@Component({
  selector: 'bba-payment-page',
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
    TranslatePipe,
    ReasonComponent
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'purchasing.paymentPage.loading' | translate" />
      }
      @case ('error') {
        <bba-page-header [back]="backTo" [title]="'purchasing.payments.title' | translate" />
        <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
      }
      @default {
        @if (payment(); as p) {
          <bba-page-header
            [back]="backTo"
            [title]="p.number"
            [subtitle]="'purchasing.paymentPage.subtitle' | translate: { supplier: p.supplier.legalName, date: date(p.paymentDate) }"
          >
            <div meta>
              <bba-status-tag data-testid="payment-status" [tone]="tone()" [label]="statusLabel(p.status)" />
            </div>
          </bba-page-header>

          @if (advice(); as advised) {
            <bba-banner tone="warning" data-testid="refusal-advice">{{ advised.key | translate: advised.params }}</bba-banner>
          }
          @if (p.status === 'RECHAZADO') {
            <bba-banner tone="danger" data-testid="rejection">{{
              'purchasing.paymentPage.rejected'
                | translate: { reason: p.round.rejectionReason ?? '', name: p.decidedBy?.name ?? '', date: instant(p.decidedAt ?? '') }
            }}</bba-banner>
          }
          @if (p.status === 'ANULADO') {
            <bba-banner tone="info" data-testid="voided-note">{{
              'purchasing.paymentPage.voided'
                | translate
                  : {
                      date: instant(p.voidedAt ?? ''),
                      name: p.voidedBy?.name ?? '',
                      reason: p.voidReason ?? '',
                      reversal: p.reversal?.number ?? ''
                    }
            }}</bba-banner>
          }
          @if (p.status === 'CONTABILIZADO' && !p.reference && lateReference(p)) {
            <bba-banner tone="warning" data-testid="no-reference">{{ 'purchasing.paymentPage.noReference' | translate }}</bba-banner>
          }
          @if (unverified()) {
            <bba-banner tone="warning" data-testid="unverified-note">{{ 'purchasing.paymentPage.unverified' | translate }}</bba-banner>
          }

          @if (anyAction()) {
            <div class="actions" data-testid="payment-actions">
              @if (actions().approve.show) {
                <bba-button
                  variant="filled"
                  icon="check_circle"
                  data-testid="approve"
                  [label]="'purchasing.paymentPage.approve' | translate"
                  [disabled]="acting.running() || barred(actions().approve)"
                  (clicked)="approve(p)"
                />
              }
              @if (actions().reject.show) {
                <bba-button
                  variant="outlined"
                  tone="warn"
                  icon="cancel"
                  data-testid="reject"
                  [label]="'purchasing.paymentPage.reject' | translate"
                  [disabled]="acting.running() || barred(actions().reject)"
                  (clicked)="reject(p)"
                />
              }
              @if (actions().void.show) {
                <bba-button
                  variant="outlined"
                  tone="warn"
                  icon="block"
                  data-testid="void-payment"
                  [label]="'purchasing.paymentPage.void' | translate"
                  [disabled]="acting.running() || barred(actions().void)"
                  (clicked)="voidPayment(p)"
                />
              }
              @if (actions().reference.show) {
                <bba-button
                  variant="outlined"
                  icon="edit"
                  data-testid="complete-reference"
                  [label]="
                    (p.reference ? 'purchasing.paymentPage.changeReference' : 'purchasing.paymentPage.completeReference') | translate
                  "
                  [disabled]="acting.running()"
                  (clicked)="completeReference(p)"
                />
              }
            </div>
            @if (barredNote(); as key) {
              <bba-reason data-testid="barred" [text]="key" />
            }
          }

          <div class="sections">
            <bba-card [heading]="'purchasing.paymentPage.data' | translate">
              <bba-key-value data-testid="payment-data" [items]="data()" />
              @if (canSupplier) {
                <p class="partner-link no-print">
                  <a
                    class="link"
                    data-testid="supplier-page-link"
                    [routerLink]="['/socios/proveedores', p.supplier.id]"
                    [state]="origin.from()"
                    >{{ 'purchasing.links.supplier' | translate }}</a
                  >
                </p>
              }
            </bba-card>
            <div class="column">
              <bba-card [heading]="'purchasing.paymentPage.approval' | translate">
                <bba-stepper data-testid="timeline" [label]="'purchasing.paymentPage.timeline' | translate" [steps]="timeline()" />
              </bba-card>
              <bba-card [heading]="'purchasing.paymentPage.accounting' | translate">
                <dl class="facts">
                  <div>
                    <dt class="text-caption">{{ 'purchasing.payment.entry' | translate }}</dt>
                    <dd>
                      @if (p.entry; as entry) {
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
                        <span class="text-secondary"> · {{ entryStatusLabel(entry.status) }}</span>
                      } @else {
                        <span class="text-secondary" data-testid="no-entry">{{ 'purchasing.paymentPage.noEntry' | translate }}</span>
                      }
                    </dd>
                  </div>
                  @if (p.reversal; as reversal) {
                    <div>
                      <dt class="text-caption">{{ 'purchasing.paymentPage.reversal' | translate }}</dt>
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
                          <span class="mono" data-testid="reversal-number">{{ reversal.number }}</span>
                        }
                      </dd>
                    </div>
                  }
                  <div>
                    <dt class="text-caption">
                      {{ (advancesOf(p) > 0 ? 'purchasing.paymentForm.appliedInvoices' : 'purchasing.payment.total') | translate }}
                    </dt>
                    <dd class="amount" data-testid="payment-total">Q {{ money(p.total) }}</dd>
                  </div>
                  @if (advancesOf(p) > 0) {
                    <!-- Slice 14c-1: the advances it pays go to the bank beside the invoices (BR-PAY-045). -->
                    <div>
                      <dt class="text-caption">{{ 'purchasing.paymentForm.advancesTotal' | translate }}</dt>
                      <dd class="amount" data-testid="payment-advances">Q {{ money(advancesOf(p)) }}</dd>
                    </div>
                  }
                  @if (adjustmentsOf(p) !== 0) {
                    <!-- Slice 14b-5 (BR-PAY-043): the adjustment debits less the credits move the bank amount. -->
                    <div>
                      <dt class="text-caption">{{ 'purchasing.paymentForm.adjustmentsNet' | translate }}</dt>
                      <dd class="amount" data-testid="payment-adjustments-total">Q {{ money(adjustmentsOf(p)) }}</dd>
                    </div>
                  }
                  @if (offsetsOf(p) > 0) {
                    <!-- Slice 14d-2 (BR-PAY-052): the offsets lower what the bank pays. -->
                    <div>
                      <dt class="text-caption">{{ 'purchasing.paymentForm.notes.offsets' | translate }}</dt>
                      <dd class="amount" data-testid="payment-offsets">Q {{ money(offsetsOf(p)) }}</dd>
                    </div>
                  }
                  @if (p.isrTotal > 0) {
                    <div>
                      <dt class="text-caption">{{ 'purchasing.paymentPage.isrWithheld' | translate }}</dt>
                      <dd class="amount" data-testid="payment-isr">Q {{ money(p.isrTotal) }}</dd>
                    </div>
                  }
                  @if (p.isrTotal > 0 || advancesOf(p) > 0 || adjustmentsOf(p) !== 0 || offsetsOf(p) > 0) {
                    <div>
                      <dt class="text-caption">{{ 'purchasing.paymentPage.net' | translate }}</dt>
                      <dd class="amount" data-testid="payment-net">Q {{ money(p.bankAmount) }}</dd>
                    </div>
                  }
                </dl>
              </bba-card>
            </div>
          </div>

          @if (p.payee; as payee) {
            <bba-card data-testid="payee" [heading]="'purchasing.paymentPage.payee' | translate">
              <div class="payee">
                <bba-status-tag
                  data-testid="payee-verified"
                  [tone]="payee.bankVerified ? 'success' : 'warning'"
                  [label]="(payee.bankVerified ? 'purchasing.bank.verified' : 'purchasing.bank.unverified') | translate"
                />
                <bba-key-value [items]="payeeItems()" />
              </div>
            </bba-card>
          }

          <bba-card
            [heading]="(advancesOf(p) > 0 ? 'purchasing.paymentPage.linesWithAdvances' : 'purchasing.paymentPage.lines') | translate"
          >
            <bba-table
              data-testid="payment-lines"
              [label]="(advancesOf(p) > 0 ? 'purchasing.paymentPage.linesWithAdvances' : 'purchasing.paymentPage.lines') | translate"
            >
              <thead>
                <tr>
                  <th scope="col">{{ 'purchasing.paymentLine.invoice' | translate }}</th>
                  <th scope="col" class="hide-xs">{{ 'purchasing.invoice.date' | translate }}</th>
                  <th scope="col" class="hide-xs">{{ 'purchasing.invoice.dueDate' | translate }}</th>
                  <th scope="col" class="num hide-xs">{{ 'purchasing.invoice.total' | translate }}</th>
                  <th scope="col" class="num">{{ 'purchasing.paymentLine.balance' | translate }}</th>
                  <th scope="col" class="num">{{ 'purchasing.paymentLine.amount' | translate }}</th>
                  @if (p.isrTotal > 0) {
                    <th scope="col" class="num">{{ 'purchasing.paymentLine.isrSuggested' | translate }}</th>
                    <th scope="col" class="num">{{ 'purchasing.paymentLine.isr' | translate }}</th>
                    <th scope="col">{{ 'purchasing.paymentLine.withholding' | translate }}</th>
                  }
                </tr>
              </thead>
              <tbody>
                @for (line of p.lines ?? []; track line.lineNo) {
                  <tr
                    [attr.data-line]="line.lineNo"
                    [attr.data-invoice]="line.invoice?.number"
                    [attr.data-advance]="line.advance?.number"
                    [attr.data-adjustment]="line.adjustment ? line.lineNo : null"
                  >
                    @if (line.invoice; as invoice) {
                      <th scope="row" class="invoice">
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
                        <span class="caption text-secondary mono">{{ invoice.dteSeries }}-{{ invoice.dteNumber }}</span>
                        @if (invoice.status === 'ANULADA') {
                          <bba-status-tag tone="neutral" [label]="'purchasing.invoiceStatus.ANULADA' | translate" />
                        }
                      </th>
                      <td class="cell-nowrap hide-xs">{{ date(invoice.invoiceDate) }}</td>
                      <td class="cell-nowrap hide-xs">{{ date(invoice.dueDate) }}</td>
                      <td class="num cell-nowrap hide-xs">{{ money(invoice.total) }}</td>
                      <td class="num cell-nowrap" data-testid="line-balance">{{ money(invoice.balance) }}</td>
                    } @else if (line.advance; as advance) {
                      <!-- Slice 14c-1: an ANTICIPO line pays an advance whole; it has no due date and no balance of its own here. -->
                      <th scope="row" class="invoice">
                        @if (canAdvances) {
                          <a
                            class="mono link"
                            data-testid="advance-number"
                            [routerLink]="['/compras/anticipos', advance.id]"
                            [state]="origin.from()"
                            >{{ 'purchasing.paymentLine.advance' | translate: { number: advance.number } }}</a
                          >
                        } @else {
                          <span class="mono" data-testid="advance-number">{{
                            'purchasing.paymentLine.advance' | translate: { number: advance.number }
                          }}</span>
                        }
                        <span class="caption text-secondary">{{ advance.purpose }}</span>
                      </th>
                      <td class="cell-nowrap hide-xs">{{ date(advance.advanceDate) }}</td>
                      <td class="cell-nowrap hide-xs">—</td>
                      <td class="num cell-nowrap hide-xs">{{ money(advance.amount) }}</td>
                      <td class="num cell-nowrap" data-testid="line-balance">—</td>
                    } @else if (line.adjustment; as adjustment) {
                      <!-- Slice 14b-5 (BR-PAY-043): an AJUSTE line is a treasury debit or credit on an account the preparer named. -->
                      <th scope="row" class="invoice">
                        <span class="mono" data-testid="adjustment-account"
                          >{{ adjustment.account.code }} {{ adjustment.account.name }}</span
                        >
                        <span class="caption text-secondary" data-testid="adjustment-description">{{ adjustment.description }}</span>
                      </th>
                      <td class="cell-nowrap hide-xs" colspan="2">{{ 'purchasing.paymentForm.side.' + adjustment.side | translate }}</td>
                      <td class="num cell-nowrap hide-xs">—</td>
                      <td class="num cell-nowrap" data-testid="line-balance">—</td>
                    } @else if (line.note; as note) {
                      <!-- Slice 14d-2 (BR-PAY-051, BR-PAY-052): a REGULARIZACION line pays an ABONO note; a COMPENSACION line offsets a debit balance. -->
                      <th scope="row" class="invoice">
                        @if (note.type === 'REGULARISATION' && canInvoices) {
                          <a
                            class="mono link"
                            data-testid="note-number"
                            [routerLink]="['/compras/regularizaciones', note.id]"
                            [state]="origin.from()"
                            >{{ note.number }}</a
                          >
                        } @else if (note.type === 'CREDIT_NOTE' && canInvoices) {
                          <a
                            class="mono link"
                            data-testid="note-number"
                            [routerLink]="['/compras/notas-de-credito', note.id]"
                            [state]="origin.from()"
                            >{{ note.number }}</a
                          >
                        } @else {
                          <span class="mono" data-testid="note-number">{{ note.number }}</span>
                        }
                        <span class="caption text-secondary" data-testid="note-kind">{{
                          'purchasing.paymentLine.note.' + line.kind | translate
                        }}</span>
                      </th>
                      <td class="cell-nowrap hide-xs">{{ date(note.noteDate) }}</td>
                      <td class="cell-nowrap hide-xs">—</td>
                      <td class="num cell-nowrap hide-xs">{{ money(note.amount) }}</td>
                      <td class="num cell-nowrap" data-testid="line-balance">—</td>
                    }
                    <td class="num cell-nowrap" data-testid="line-amount">{{ money(line.amount) }}</td>
                    @if (p.isrTotal > 0) {
                      <td class="num cell-nowrap" data-testid="line-isr-suggested">{{ money(line.isrSuggested) }}</td>
                      <td class="num isr-cell" data-testid="line-isr">
                        <span class="cell-nowrap">{{ money(line.isrAmount) }}</span>
                        @if (line.isrAdjusted) {
                          <bba-status-tag
                            data-testid="line-adjusted"
                            tone="warning"
                            [label]="'purchasing.paymentLine.adjusted' | translate"
                          />
                          <span class="caption text-secondary" data-testid="line-isr-reason">{{ line.isrReason }}</span>
                        }
                      </td>
                      <td data-testid="line-withholding">
                        @if (line.withholding; as withholding) {
                          <bba-status-tag
                            [tone]="withholdingTone(withholding.status)"
                            [label]="'purchasing.withholdingStatus.' + withholding.status | translate"
                          />
                          <span class="caption text-secondary">{{
                            'purchasing.paymentLine.dueOn' | translate: { date: date(withholding.dueDate) }
                          }}</span>
                        } @else if (line.isrAmount > 0) {
                          <span class="text-secondary">{{ 'purchasing.paymentLine.afterApproval' | translate }}</span>
                        } @else {
                          <span class="text-secondary">—</span>
                        }
                      </td>
                    }
                  </tr>
                }
              </tbody>
              <tfoot>
                <tr class="totals">
                  <th scope="row" colspan="2" class="total-label">
                    {{ (p.isrTotal > 0 ? 'purchasing.paymentPage.applied' : 'purchasing.payment.total') | translate }}
                  </th>
                  <td class="hide-xs" colspan="3"></td>
                  <td class="num cell-nowrap" data-testid="lines-total">Q {{ money(p.total + advancesOf(p)) }}</td>
                  @if (p.isrTotal > 0) {
                    <td></td>
                    <td class="num cell-nowrap" data-testid="lines-isr">Q {{ money(p.isrTotal) }}</td>
                    <td class="cell-nowrap" data-testid="lines-net">
                      {{ 'purchasing.paymentPage.netOf' | translate: { net: money(p.bankAmount) } }}
                    </td>
                  }
                </tr>
              </tfoot>
            </bba-table>
          </bba-card>

          <p class="text-secondary text-caption trail" data-testid="trail">
            {{ 'purchasing.paymentPage.trail' | translate: { name: p.preparedBy.name ?? '', created: instant(p.createdAt) } }}
          </p>
        }
      }
    }
  `,
  styles: `
    @use 'breakpoints' as bp;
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
    .payee {
      display: flex;
      flex-direction: column;
      align-items: flex-start;
      gap: var(--space-3);
    }
    .payee bba-key-value {
      align-self: stretch;
    }
    .invoice {
      font-weight: var(--font-weight-regular);
      white-space: nowrap;
    }
    /* The reason of an adjusted ISR wraps in a narrow column of its own, so it never pushes the withheld amount off the card. */
    .isr-cell {
      min-width: 9rem;
    }
    .isr-cell .caption {
      max-width: 14rem;
      margin-inline-start: auto;
      white-space: normal;
      text-align: end;
    }
    .invoice bba-status-tag {
      margin-top: var(--space-1);
    }
    .caption {
      display: block;
      font-size: var(--font-size-caption);
    }
    .totals th,
    .totals td {
      font-weight: var(--font-weight-semibold);
      background: var(--bg-sunken);
    }
    /* On a phone the hidden columns leave the label and the amount: the label spans what is left. */
    .total-label {
      text-align: left;
    }
  `
})
export class PaymentPage {
  readonly id = input.required<string>();

  private readonly api = inject(PayApi);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  protected readonly origin = inject(OriginNav);
  /** UX-2: back to the page this one was opened from, else the list (read once: the page may rewrite its own query). */
  protected readonly backTo = this.origin.back({
    url: '/compras/pagos',
    label: this.translate.instant('purchasing.payments.title') as string
  });
  private readonly router = inject(Router);
  private readonly session = inject(SessionStore);
  protected readonly canSupplier = this.session.can('supplier.read');
  private readonly dialog = inject(MatDialog);

  protected readonly canJournal = this.session.can('journal.read');
  protected readonly canInvoices = this.session.can('supplier_invoice.read');
  protected readonly canAdvances = this.session.can('advance.read');
  /** A write behind a dialog runs until the page shows what is stored: meanwhile every write of the page waits (GEN-10). */
  protected readonly acting = new ActionLock();
  protected readonly load = signal<Load>({ state: 'loading' });
  /** The advice of the last refused approval (UC-PAY-009 E4, E8), said once under the header. */
  protected readonly advice = signal<{ key: string; params: Record<string, unknown> } | null>(null);
  protected readonly payment = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.payment : null;
  });
  protected readonly tone = computed(() => {
    const p = this.payment();
    return p ? (PAYMENT_TONE[p.status] ?? 'neutral') : 'neutral';
  });
  private readonly me = computed(() => this.session.me()?.user.id ?? null);
  protected readonly actions = computed(() => paymentActionsOf(this.payment()!, this.me(), (permission) => this.session.can(permission)));
  protected readonly anyAction = computed(() => Object.values(this.actions()).some((action) => action.show));
  /** The reason the preparer is barred, said once under the actions: deciding (BR-APR-002) or voiding (BR-APR-007). */
  protected readonly barredNote = computed(() => {
    const a = this.actions();
    if ([a.approve, a.reject].some((action) => action.show && action.barred !== null)) return 'purchasing.paymentPage.barred';
    return a.void.show && a.void.barred !== null ? 'purchasing.paymentPage.voidBarred' : null;
  });
  /** UC-PAY-007 A2: a pending electronic payment whose supplier's bank details are not verified will be refused. */
  protected readonly unverified = computed(() => {
    const p = this.payment();
    return !!p && p.status === 'PENDIENTE_APROBACION' && !!p.payee && !p.payee.bankVerified && ELECTRONIC_METHODS.includes(p.method);
  });

  protected readonly data = computed<KeyValueItem[]>(() => {
    const p = this.payment()!;
    const bank = p.bankAccount;
    return [
      { label: this.t('payment.supplier'), value: `${p.supplier.code} ${p.supplier.legalName} · NIT ${p.supplier.nit}` },
      {
        label: this.t('payment.bankAccount'),
        value: `${bank.name} · ${bank.bankName} ${bank.accountNumber}${bank.active ? '' : ` (${this.t('page.inactive').toLowerCase()})`}`
      },
      { label: this.t('payment.ledgerAccount'), value: `${p.bankLedgerAccount.code} ${p.bankLedgerAccount.name}` },
      { label: this.t('payment.method'), value: this.methodLabel(p.method) },
      { label: this.t(p.method === 'CHEQUE' ? 'payment.chequeNumber' : 'payment.reference'), value: p.reference ?? null, mono: true },
      ...(this.lateReference(p)
        ? [
            { label: this.t('paymentPage.lot'), value: p.bankLot ?? null, mono: true },
            {
              label: this.t('paymentPage.referenceSet'),
              value: p.referenceSetAt
                ? this.t('paymentPage.referenceBy', { name: p.referenceSetBy?.name ?? '', when: formatInstant(p.referenceSetAt) })
                : null
            }
          ]
        : []),
      { label: this.t('payment.date'), value: formatDate(p.paymentDate) },
      { label: this.t('order.currency'), value: p.currency },
      { label: this.t('order.notes'), value: p.notes ?? null }
    ];
  });

  protected readonly payeeItems = computed<KeyValueItem[]>(() => {
    const payee = this.payment()!.payee!;
    return [
      { label: this.t('payee.beneficiary'), value: payee.beneficiary },
      { label: this.t('payee.bank'), value: payee.bankName ?? null },
      { label: this.t('payee.accountType'), value: this.label(`bankAccountType.${payee.bankAccountType}`, payee.bankAccountType) },
      { label: this.t('payee.accountNumber'), value: payee.bankAccountNumber ?? null, mono: true },
      { label: this.t('payee.method'), value: this.methodLabel(payee.paymentMethod) }
    ];
  });

  protected readonly timeline = computed<StepperStep[]>(() =>
    paymentTimeline(this.payment()!, {
      prepared: this.t('paymentPage.stagePrepared'),
      approval: this.t('paymentPage.stageApproval'),
      by: (name, when) => this.t('page.stepBy', { name: name ?? this.t('page.unknownUser'), when: when ? formatInstant(when) : '' }),
      waiting: this.t('paymentPage.waiting')
    })
  );

  constructor() {
    effect(() => {
      this.id();
      untracked(() => void this.reload());
    });
  }

  /** UC-PAY-008 A6: an ACH or electronic payment, whose reference and lot the bank may give after posting. */
  protected lateReference(p: SupplierPaymentResponse): boolean {
    return LATE_REFERENCE_METHODS.includes(p.method);
  }

  /** UC-PAY-025: the reference and the lot in a dialog; the page then shows the payment as stored. */
  protected completeReference(p: SupplierPaymentResponse): Promise<void> {
    return runFromTrigger(this.acting, async () => {
      const ref = this.dialog.open<BankReferenceDialog, BankReferenceDialogData, SupplierPaymentResponse | 'reload'>(BankReferenceDialog, {
        ...dialogSize('md'),
        data: { payment: p }
      });
      const result = await firstValueFrom(ref.afterClosed());
      if (result && result !== 'reload') {
        this.toast.success('purchasing.bankReference.done', { reference: result.reference ?? '' });
        this.load.set({ state: 'ready', payment: result });
      } else if (result === 'reload') {
        await this.reload();
      }
    });
  }

  protected barred(action: PaymentActionState): boolean {
    return action.show && action.barred !== null;
  }

  protected statusLabel(status: string): string {
    return this.label(`paymentStatus.${status}`, status);
  }

  protected withholdingTone(status: WithholdingStatus) {
    return WITHHOLDING_TONE[status] ?? 'neutral';
  }

  protected entryStatusLabel(status: string): string {
    return this.label(`entryStatus.${status}`, status);
  }

  private methodLabel(method: string): string {
    return this.label(`method.${method}`, method);
  }

  protected date(iso: string): string {
    return formatDate(iso);
  }

  protected instant(iso: string): string {
    return iso ? formatInstant(iso) : '';
  }

  /** Slice 14c-1: what the payment's ANTICIPO lines pay, outside `total` (the invoices' part, BR-PAY-045). */
  protected advancesOf(p: SupplierPaymentResponse): number {
    return (p.lines ?? []).filter((line) => !!line.advance).reduce((sum, line) => sum + line.amount, 0);
  }

  /** Slice 14d-2 (BR-PAY-052): what the payment's `COMPENSACION` lines offset, taken off what the bank pays. */
  protected offsetsOf(p: SupplierPaymentResponse): number {
    return (p.lines ?? []).filter((line) => line.kind === 'COMPENSACION').reduce((sum, line) => sum + line.amount, 0);
  }

  /** BR-PAY-043: the adjustment debits less the credits, what they add to the bank amount. */
  protected adjustmentsOf(p: SupplierPaymentResponse): number {
    return (p.lines ?? [])
      .filter((line) => !!line.adjustment)
      .reduce((sum, line) => sum + (line.adjustment!.side === 'DEBITO' ? line.amount : -line.amount), 0);
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  protected async reload(): Promise<void> {
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      this.load.set({ state: 'ready', payment: await firstValueFrom(this.api.getSupplierPayment({ path: { id: this.id() } })) });
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  /** UC-PAY-009: the confirmation names who is paid, from where and how, and says the payment posts now. */
  protected approve(p: SupplierPaymentResponse): Promise<void> {
    const payee = p.payee;
    return this.run(
      {
        title: 'purchasing.paymentPage.confirm.approve.title',
        message: this.approveMessage(payee),
        warning: 'purchasing.paymentPage.confirm.approve.warning',
        params: {
          ...this.params(p),
          beneficiary: payee?.beneficiary ?? '',
          payeeBank: payee?.bankName ?? '',
          payeeAccount: payee?.bankAccountNumber ?? ''
        },
        confirmLabel: 'purchasing.paymentPage.confirm.approve.confirm',
        icon: 'check_circle',
        action: () => this.api.approveSupplierPayment({ path: { id: p.id }, header: { 'If-Match': `"${p.version}"` } })
      },
      (saved) => ({ key: 'purchasing.paymentPage.done.approved', params: { number: saved.number, entry: saved.entry?.number ?? '' } })
    );
  }

  /** The confirmation's text: the payee's bank and account only when the payment has them (a cheque has neither). */
  private approveMessage(payee: SupplierPaymentResponse['payee']): string {
    const base = 'purchasing.paymentPage.confirm.approve.';
    if (!payee) return `${base}message`;
    if (payee.bankName && payee.bankAccountNumber) return `${base}messagePayee`;
    if (payee.bankAccountNumber) return `${base}messagePayeeAccount`;
    return payee.bankName ? `${base}messagePayeeBank` : `${base}messagePayeeNoBank`;
  }

  /** UC-PAY-011: a required reason; what the payment held is free again. */
  protected reject(p: SupplierPaymentResponse): Promise<void> {
    return this.run(
      {
        title: 'purchasing.paymentPage.confirm.reject.title',
        message: 'purchasing.paymentPage.confirm.reject.message',
        params: this.params(p),
        tone: 'warn',
        confirmLabel: 'purchasing.paymentPage.confirm.reject.confirm',
        icon: 'cancel',
        reason: { label: 'purchasing.paymentPage.confirm.reject.reason', maxLength: PAYMENT_REASON_LENGTH },
        action: (reason) =>
          this.api.rejectSupplierPayment({ path: { id: p.id }, header: { 'If-Match': `"${p.version}"` } }, { reason: reason.trim() })
      },
      () => ({ key: 'purchasing.paymentPage.done.rejected', params: {} })
    );
  }

  /** UC-PAY-010: the entry is reversed and the invoices' balances restored; the payment stays as annulled. */
  protected voidPayment(p: SupplierPaymentResponse): Promise<void> {
    return this.run(
      {
        title: 'purchasing.paymentPage.confirm.void.title',
        message: 'purchasing.paymentPage.confirm.void.message',
        warning: 'purchasing.paymentPage.confirm.void.warning',
        params: { ...this.params(p), entry: p.entry?.number ?? '' },
        tone: 'warn',
        confirmLabel: 'purchasing.paymentPage.confirm.void.confirm',
        icon: 'block',
        reason: { label: 'purchasing.paymentPage.confirm.void.reason', maxLength: PAYMENT_REASON_LENGTH },
        // 10a (BR-TRE-013): a void refused because its entry is reconciled in a closed month links to that month's reconciliation.
        errorLink: reconciledVoidLink(this.session.can('bank.read')),
        action: (reason) =>
          this.api.voidSupplierPayment({ path: { id: p.id }, header: { 'If-Match': `"${p.version}"` } }, { reason: reason.trim() })
      },
      () => ({ key: 'purchasing.paymentPage.done.voided', params: {} })
    );
  }

  /**
   * Confirms and runs an action: the confirmation runs the request and says a refusal inline, its figures formatted; afterwards the
   * page says the advice a refusal needs and shows what is stored now (after a `412` or a `409` it is the payment someone else changed).
   */
  private async run(
    options: Omit<Parameters<ConfirmDialogService['confirm']>[0], 'action' | 'errorParams'> & {
      action: (reason: string) => Observable<SupplierPaymentResponse>;
    },
    done: (saved: SupplierPaymentResponse) => { key: string; params: Record<string, unknown> }
  ): Promise<void> {
    const answer: { saved: SupplierPaymentResponse | null; refused: ApiError | null } = { saved: null, refused: null };
    this.advice.set(null);
    const confirmed = await firstValueFrom(
      this.confirm.confirm({
        ...options,
        refresh: () => this.reload(),
        errorParams: (error) => this.refusalParams(error),
        action: async (reason) => {
          try {
            answer.saved = await firstValueFrom(options.action(reason));
            answer.refused = null;
          } catch (error) {
            answer.refused = toApiError(error);
            throw error;
          }
        }
      })
    );
    if (confirmed && answer.saved) {
      const text = done(answer.saved);
      this.toast.success(text.key, text.params);
      this.load.set({ state: 'ready', payment: answer.saved });
      return;
    }
    if (answer.refused && ADVISED.includes(answer.refused.code)) {
      this.advice.set({ key: `purchasing.paymentPage.advice.${answer.refused.code}`, params: this.refusalParams(answer.refused) });
    }
    await this.reload();
  }

  /** A refusal's params as its text shows them: statuses and methods in words, cents as money. */
  private refusalParams(error: ApiError): Record<string, unknown> {
    const params = { ...error.params } as Record<string, unknown>;
    if (typeof params['status'] === 'string') {
      const status = params['status'];
      params['status'] =
        error.code === 'PAY_SUPPLIER_NOT_ACTIVE' ? this.label(`supplierStatus.${status}`, status) : this.statusLabel(status);
    }
    if (typeof params['method'] === 'string') params['method'] = this.methodLabel(params['method']);
    for (const name of ['balance', 'pending', 'amount', 'total']) {
      if (typeof params[name] === 'number') params[name] = formatMoney(params[name] as number);
    }
    if (error.code === 'JRN_PERIOD_CLOSED' && typeof params['month'] === 'number') {
      params['period'] = `${String(params['month']).padStart(2, '0')}/${String(params['year'] ?? '')}`;
    }
    return params;
  }

  private params(p: SupplierPaymentResponse): Record<string, unknown> {
    return {
      number: p.number,
      supplier: p.supplier.legalName,
      total: formatMoney(p.total),
      bank: p.bankAccount.name,
      method: this.methodLabel(p.method),
      reference: p.reference ?? '',
      date: formatDate(p.paymentDate)
    };
  }

  /** A label of the area, or the raw code when it has none. */
  private label(key: string, raw: string): string {
    const full = `purchasing.${key}`;
    const text = this.translate.instant(full) as string;
    return text === full ? raw : text;
  }

  private t(key: string, params?: Record<string, unknown>): string {
    return this.translate.instant(`purchasing.${key}`, params) as string;
  }
}
