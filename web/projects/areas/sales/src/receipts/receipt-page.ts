import { ChangeDetectionStrategy, Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { MatDialog } from '@angular/material/dialog';
import { Router, RouterLink } from '@angular/router';
import type { ReceiptResponse } from '@bba/api';
import { SalApi } from '@bba/api/sal';
import { ActionLock, type ApiError, OriginNav, SessionStore, runFromTrigger, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  CardComponent,
  ConfirmDialogService,
  ErrorStateComponent,
  type KeyValueItem,
  KeyValueComponent,
  PageHeaderComponent,
  ReasonComponent,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  ToastService,
  formatDate,
  formatInstant,
  dialogSize,
  formatMoney
} from '@bba/ui';
import { reconciledVoidLink } from '@bba/widgets';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import {
  RECEIPT_REASON_LENGTH,
  RECEIPT_TONE,
  RETURN_TONE,
  type ReturnStatus,
  chequeActionOf,
  isBankForm,
  isStopped,
  returnOffered,
  returnVoidBarred
} from '../receipt-rules';
import { FeeDialog, type FeeDialogData, type FeeDialogResult } from '../notes/fee-dialog';
import { ReturnDialog, type ReturnDialogData, type ReturnDialogResult } from './return-dialog';
import { ConfirmChequeDialog, type ConfirmChequeDialogData, type ConfirmChequeDialogResult } from './confirm-cheque-dialog';
import { FEL_TONE } from '../sale-rules';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; receipt: ReceiptResponse };

/**
 * A receipt's page (UC-SAL-008): the header facts (customer, date, form, where the money went: Caja, or the bank account with the
 * ledger account it debits, or "Banco" for both when the API names no account to a session without `bank.read`; the reference, the amount,
 * notes), the sales it collected with each one's balance now (links for who holds `sale.read`), its entry and reversal (links for
 * `journal.read`), and a void's reason, who and when. "Anular cobro" (UC-SAL-010) on a posted receipt for who holds `receipt.void`:
 * a confirmation with a required reason that sends the version on screen as `If-Match`; a refusal is said in the dialog, a closed
 * period also on the page after it, and the page then shows what is stored now. Its recorder sees it disabled with the reason
 * (BR-APR-007). 10a-2: "Registrar cheque devuelto" (UC-SAL-011) on a posted cheque receipt for `receipt.return`; a `DEVUELTO`
 * receipt shows its live return (date, reason, entry, who, its reconciliation's month, the statement line for `bank.read`), the
 * history of its returns, "Anular devolución" (UC-SAL-012) for `receipt.void` (disabled for the return's author), "Anular cobro"
 * disabled with "El cheque fue devuelto: anule primero la devolución." and, for `customer.block`, a link to stop the customer.
 * V344 T-REF part 5a: a cheque's "Fondos del cheque" (sin confirmar, or the day the bank released them with who confirmed), and on a
 * posted one, for `receipt.confirm_cheque` with `bank.read`, "Confirmar fondos del cheque" (UC-SAL-068) or "Quitar confirmación"
 * (UC-SAL-069).
 */
@Component({
  selector: 'bba-receipt-page',
  imports: [
    RouterLink,
    PageHeaderComponent,
    ReasonComponent,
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
  host: { class: 'navy-workspace' },
  template: `
    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'sales.receiptPage.loading' | translate" />
      }
      @case ('error') {
        <bba-page-header [title]="'sales.receipts.title' | translate" [back]="backTarget" />
        <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
      }
      @default {
        @if (receipt(); as r) {
          <bba-page-header
            [title]="r.number"
            [subtitle]="'sales.receiptPage.subtitle' | translate: { customer: r.customer.legalName, date: date(r.receiptDate) }"
            [back]="backTarget"
          >
            <div meta>
              <bba-status-tag data-testid="receipt-status" [tone]="tone()" [label]="label('receiptStatus.' + r.status, r.status)" />
            </div>
            <div actions class="header-actions">
              @if (chequeAction(r) === 'confirm') {
                <bba-button
                  variant="filled"
                  icon="task_alt"
                  data-testid="confirm-cheque"
                  [label]="'sales.receiptPage.confirmCheque' | translate"
                  [disabled]="dialogLock.running()"
                  (clicked)="confirmCheque(r)"
                />
              }
              @if (chequeAction(r) === 'unconfirm') {
                <bba-button
                  variant="outlined"
                  icon="undo"
                  data-testid="unconfirm-cheque"
                  [label]="'sales.receiptPage.unconfirmCheque' | translate"
                  [disabled]="dialogLock.running()"
                  (clicked)="unconfirmCheque(r)"
                />
              }
              @if (returnOffered(r)) {
                <bba-button
                  variant="outlined"
                  icon="undo"
                  data-testid="return-receipt"
                  [label]="'sales.receiptPage.returnAction' | translate"
                  [disabled]="dialogLock.running()"
                  (clicked)="openReturn(r, 'record')"
                />
              }
              @if (feeOffered(r)) {
                <bba-button
                  variant="outlined"
                  icon="request_quote"
                  data-testid="charge-fee"
                  [label]="'sales.receiptPage.feeAction' | translate"
                  [disabled]="dialogLock.running()"
                  (clicked)="openFee(r)"
                />
              }
              @if (canVoid && r.status === 'DEVUELTO' && r.return) {
                <bba-button
                  variant="outlined"
                  tone="warn"
                  icon="block"
                  data-testid="void-return"
                  [label]="'sales.receiptPage.returnVoidAction' | translate"
                  [disabled]="returnVoidBarred() || dialogLock.running()"
                  (clicked)="openReturn(r, 'void')"
                />
              }
              @if (canVoid && (r.status === 'CONTABILIZADO' || r.status === 'DEVUELTO')) {
                <bba-button
                  variant="outlined"
                  tone="warn"
                  icon="block"
                  data-testid="void-receipt"
                  [label]="'sales.receiptPage.void' | translate"
                  [disabled]="recordedByMe() || r.status === 'DEVUELTO' || dialogLock.running()"
                  (clicked)="voidReceipt(r)"
                />
              }
            </div>
          </bba-page-header>
          @if (canVoid && r.status === 'DEVUELTO' && r.return && returnVoidBarred()) {
            <div class="barred" data-testid="void-return-barred">
              <bba-reason text="sales.receiptPage.returnVoidBarred" />
            </div>
          }
          @if (canVoid && r.status === 'DEVUELTO') {
            <div class="barred" data-testid="void-barred"><bba-reason text="sales.receiptPage.voidReturned" /></div>
          } @else if (canVoid && r.status === 'CONTABILIZADO' && recordedByMe()) {
            <div class="barred" data-testid="void-barred"><bba-reason text="sales.receiptPage.voidBarred" /></div>
          }

          @if (advice(); as advised) {
            <bba-banner tone="warning" data-testid="refusal-advice">{{ advised.key | translate: advised.params }}</bba-banner>
          }
          @if (r.status === 'ANULADO') {
            <bba-banner tone="info" data-testid="voided-note">{{
              'sales.receiptPage.voided'
                | translate
                  : {
                      date: instant(r.voidedAt),
                      name: r.voidedBy?.name ?? '—',
                      reason: r.voidReason ?? '',
                      reversal: r.reversal?.number ?? '—'
                    }
            }}</bba-banner>
          }

          @if (r.status === 'DEVUELTO' && r.return; as live) {
            <bba-banner tone="warning" data-testid="returned-note">
              {{
                (coversVoided(r) ? 'sales.receiptPage.returnedVoidedSale' : 'sales.receiptPage.returned')
                  | translate
                    : {
                        date: date(live.returnDate),
                        entry: live.entry.number,
                        name: live.recordedBy.name ?? '—',
                        reason: live.reason
                      }
              }}
              <span class="banner-extra">{{ returnReconciliation(live.reconciliation) }}</span>
              @if (canBlock) {
                <a
                  action
                  class="link"
                  data-testid="block-customer"
                  [routerLink]="['/socios/clientes', r.customer.id]"
                  [state]="origin.from()"
                  >{{
                    (customerStopped() ? 'sales.receiptPage.customerStopped' : 'sales.receiptPage.blockCustomer')
                      | translate: { status: customerStopped() ? label('customerStatusLower.' + r.customer.status, r.customer.status) : '' }
                  }}</a
                >
              }
            </bba-banner>
          }

          <div class="sections">
            <bba-card [heading]="'sales.receiptPage.data' | translate">
              <bba-key-value data-testid="receipt-data" [items]="data()" />
              @if (canCustomers) {
                <a
                  class="link customer-link"
                  data-testid="customer-link"
                  [routerLink]="['/socios/clientes', r.customer.id]"
                  [state]="origin.from()"
                  >{{ 'sales.receiptPage.openCustomer' | translate: { code: r.customer.code } }}</a
                >
              }
              @if (r.cashSession && canSession()) {
                <a
                  class="link customer-link"
                  data-testid="session-link"
                  [routerLink]="['/ventas/caja', r.cashSession.id]"
                  [state]="origin.from()"
                  >{{ 'sales.receiptPage.openSession' | translate: { number: r.cashSession.number } }}</a
                >
              }
            </bba-card>
            <bba-card [heading]="'sales.receiptPage.accounting' | translate">
              <dl class="facts">
                <div>
                  <dt class="text-caption">{{ 'sales.receipt.entry' | translate }}</dt>
                  <dd>
                    @if (canJournal) {
                      <a
                        class="mono link"
                        data-testid="entry-link"
                        [routerLink]="['/contabilidad/partidas', r.entry.id]"
                        [state]="origin.from()"
                        >{{ r.entry.number }}</a
                      >
                    } @else {
                      <span class="mono" data-testid="entry-number">{{ r.entry.number }}</span>
                    }
                    <span class="text-secondary"> · {{ label('entryStatus.' + r.entry.status, r.entry.status) }}</span>
                  </dd>
                </div>
                @if (r.reversal; as reversal) {
                  <div>
                    <dt class="text-caption">{{ 'sales.receipt.reversal' | translate }}</dt>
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
                  <dt class="text-caption">{{ 'sales.receipt.amount' | translate }}</dt>
                  <dd class="amount" data-testid="receipt-amount">Q {{ money(r.amount) }}</dd>
                </div>
                @if (r.vatWithheld > 0) {
                  <div>
                    <dt class="text-caption">{{ 'sales.receipt.vatWithheld' | translate }}</dt>
                    <dd data-testid="receipt-vat-withheld">Q {{ money(r.vatWithheld) }}</dd>
                  </div>
                }
              </dl>
            </bba-card>
          </div>

          <bba-card [heading]="'sales.receiptPage.applications' | translate">
            <bba-table data-testid="receipt-applications" [label]="'sales.receiptPage.applications' | translate">
              <thead>
                <tr>
                  <th scope="col">{{ 'sales.receiptPage.invoice' | translate }}</th>
                  <th scope="col" class="hide-xs">{{ 'sales.receiptPage.saleDate' | translate }}</th>
                  <th scope="col" class="hide-xs">{{ 'sales.receiptPage.dueDate' | translate }}</th>
                  <th scope="col" class="num hide-xs">{{ 'sales.receiptPage.saleTotal' | translate }}</th>
                  <th scope="col" class="num">{{ 'sales.receiptPage.saleBalance' | translate }}</th>
                  <th scope="col" class="num">{{ 'sales.receipt.applied' | translate }}</th>
                </tr>
              </thead>
              <tbody>
                @for (application of r.applications ?? []; track application.lineNo) {
                  <tr [attr.data-line]="application.lineNo" [attr.data-sale]="application.sale.number">
                    <th scope="row" class="invoice">
                      @if (canSales) {
                        <a
                          class="mono link"
                          data-testid="sale-link"
                          [routerLink]="['/ventas', application.sale.id]"
                          [state]="origin.from()"
                          >{{ application.sale.number }}</a
                        >
                      } @else {
                        <span class="mono">{{ application.sale.number }}</span>
                      }
                      @if (application.sale.dteSeries && application.sale.dteNumber) {
                        <span class="caption text-secondary mono">{{ application.sale.dteSeries }}-{{ application.sale.dteNumber }}</span>
                      }
                      @if (application.sale.felStatus !== 'CERTIFICADO') {
                        <bba-status-tag
                          [tone]="felTone(application.sale.felStatus)"
                          [label]="label('felStatus.' + application.sale.felStatus, application.sale.felStatus)"
                        />
                      }
                    </th>
                    <td class="cell-nowrap hide-xs">{{ date(application.sale.saleDate) }}</td>
                    <td class="cell-nowrap hide-xs">{{ date(application.sale.dueDate) }}</td>
                    <td class="num cell-nowrap hide-xs">{{ money(application.sale.total) }}</td>
                    <td class="num cell-nowrap" data-testid="line-balance">{{ money(application.sale.balance) }}</td>
                    <td class="num cell-nowrap" data-testid="line-amount">
                      {{ money(application.amount) }}
                      @if (application.vatWithheld; as withheld) {
                        <span class="caption text-secondary withheld" data-testid="line-vat-withheld">{{
                          'sales.receiptPage.lineWithheld'
                            | translate
                              : {
                                  amount: money(withheld.amount),
                                  certificate: withheld.certificateNumber,
                                  date: date(withheld.certificateDate)
                                }
                        }}</span>
                      }
                    </td>
                  </tr>
                }
              </tbody>
              <tfoot>
                <tr class="totals">
                  <th scope="row" colspan="2" class="total-label">{{ 'sales.receiptPage.total' | translate }}</th>
                  <td class="hide-xs" colspan="3"></td>
                  <td class="num cell-nowrap" data-testid="applications-total">Q {{ money(r.amount + r.vatWithheld) }}</td>
                </tr>
              </tfoot>
            </bba-table>
          </bba-card>

          @if ((r.returns ?? []).length > 0) {
            <bba-card [heading]="'sales.receiptPage.returns' | translate">
              <bba-table data-testid="receipt-returns" [label]="'sales.receiptPage.returns' | translate">
                <thead>
                  <tr>
                    <th scope="col">{{ 'sales.return.date' | translate }}</th>
                    <th scope="col">{{ 'sales.receipt.status' | translate }}</th>
                    <th scope="col" class="hide-xs">{{ 'sales.return.entry' | translate }}</th>
                    <th scope="col">{{ 'sales.return.detail' | translate }}</th>
                  </tr>
                </thead>
                <tbody>
                  @for (item of r.returns ?? []; track item.id) {
                    <tr data-testid="return-row" [attr.data-status]="item.status">
                      <td class="cell-nowrap">{{ date(item.returnDate) }}</td>
                      <td>
                        <bba-status-tag
                          data-testid="return-status"
                          [tone]="returnTone(item.status)"
                          [label]="label('returnStatus.' + item.status, item.status)"
                        />
                      </td>
                      <td class="cell-nowrap hide-xs">
                        <span class="entries">
                          @if (canJournal) {
                            <a
                              class="mono link"
                              data-testid="return-entry"
                              [routerLink]="['/contabilidad/partidas', item.entry.id]"
                              [state]="origin.from()"
                              >{{ item.entry.number }}</a
                            >
                          } @else {
                            <span class="mono" data-testid="return-entry">{{ item.entry.number }}</span>
                          }
                          @if (item.reversal; as reversal) {
                            @if (canJournal) {
                              <a
                                class="mono link caption"
                                data-testid="return-reversal"
                                [routerLink]="['/contabilidad/partidas', reversal.id]"
                                >{{ reversal.number }}</a
                              >
                            } @else {
                              <span class="mono caption" data-testid="return-reversal">{{ reversal.number }}</span>
                            }
                          }
                        </span>
                      </td>
                      <td>
                        {{ 'sales.receiptPage.returnDetail' | translate: { reason: item.reason, name: item.recordedBy.name ?? '—' } }}
                        @if (item.status === 'ANULADA') {
                          <span class="caption text-secondary" data-testid="return-voided">{{
                            'sales.receiptPage.returnVoided'
                              | translate: { name: item.voidedBy?.name ?? '—', when: instant(item.voidedAt), reason: item.voidReason ?? '' }
                          }}</span>
                        } @else {
                          <span class="caption text-secondary">{{ returnReconciliation(item.reconciliation) }}</span>
                        }
                        @if (canBank && item.statementLine; as line) {
                          <a
                            class="link caption"
                            data-testid="return-line"
                            [routerLink]="['/tesoreria/conciliacion', line.statementId]"
                            [state]="origin.from()"
                            >{{
                              'sales.receiptPage.returnLine'
                                | translate: { month: ('ui.monthsShort.' + line.month | translate), year: line.year }
                            }}</a
                          >
                        }
                        <!-- On a phone the entry goes under the detail. -->
                        <span class="caption text-secondary mono show-xs"
                          >{{ item.entry.number }}{{ item.reversal ? ' · ' + item.reversal.number : '' }}</span
                        >
                      </td>
                    </tr>
                  }
                </tbody>
              </bba-table>
            </bba-card>
          }

          <p class="text-secondary text-caption trail" data-testid="trail">
            {{ 'sales.receiptPage.trail' | translate: { name: r.recordedBy.name ?? '—', created: instant(r.createdAt) } }}
          </p>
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
    .header-actions {
      display: flex;
      flex-wrap: wrap;
      gap: var(--space-2);
    }
    .sections {
      display: grid;
      grid-template-columns: repeat(auto-fill, minmax(min(24rem, 100%), 1fr));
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
    .withheld {
      display: block;
      white-space: normal;
    }
    .customer-link {
      display: inline-block;
      margin-top: var(--space-3);
    }
    .invoice {
      font-weight: var(--font-weight-regular);
    }
    .invoice bba-status-tag {
      display: inline-block;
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
    .trail,
    .barred {
      margin: 0;
    }
    .banner-extra {
      display: block;
      margin-top: var(--space-1);
    }
    .entries {
      display: flex;
      flex-direction: column;
      gap: var(--space-1);
    }
    .show-xs {
      display: none;
      @include bp.down(xs) {
        display: block;
      }
    }
  `
})
export class ReceiptPage {
  readonly id = input.required<string>();

  private readonly api = inject(SalApi);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  private readonly router = inject(Router);
  private readonly session = inject(SessionStore);
  protected readonly origin = inject(OriginNav);
  /** UX-2: back to the page that opened this receipt (the list, a customer's statement, a sale), else to the receipts. Read once. */
  protected readonly backTarget = this.origin.back({
    url: '/ventas/cobros',
    label: this.translate.instant('sales.receipts.title') as string
  });

  protected readonly canVoid = this.session.can('receipt.void');
  protected readonly canJournal = this.session.can('journal.read');
  protected readonly canSales = this.session.can('sale.read');
  protected readonly canCustomers = this.session.can('customer.read');
  private readonly canReturn = this.session.can('receipt.return');
  private readonly canFee = this.session.can('customer_note.create') && this.session.can('bank.read');
  protected readonly canBlock = this.session.can('customer.block');
  protected readonly canBank = this.session.can('bank.read');
  private readonly canConfirmCheque = this.session.can('receipt.confirm_cheque') && this.session.can('bank.read');
  private readonly dialog = inject(MatDialog);
  protected readonly load = signal<Load>({ state: 'loading' });
  /** The advice of the last refused void (UC-SAL-010 E4), said once under the header. */
  protected readonly advice = signal<{ key: string; params: Record<string, unknown> } | null>(null);
  protected readonly receipt = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.receipt : null;
  });
  /** BR-APR-007 (UC-SAL-010 E9): whoever recorded the receipt cannot void it; the button shows disabled with the reason. */
  protected readonly recordedByMe = computed(() => {
    const me = this.session.me()?.user.id ?? null;
    return me !== null && this.receipt()?.createdBy === me;
  });
  /** UC-SAL-012 E6 (BR-APR-007): whoever recorded the live return sees "Anular devolución" disabled with the reason. */
  protected readonly returnVoidBarred = computed(() => {
    const r = this.receipt();
    return !!r && returnVoidBarred(r, this.session.me()?.user.id ?? null);
  });
  protected readonly customerStopped = computed(() => isStopped(this.receipt()?.customer.status ?? ''));
  /** 7d: the session's page opens for `cash.read`, or for its own cashier (the receipt's recorder) with `cash.operate`. */
  protected readonly canSession = computed(
    () => this.session.can('cash.read') || (this.session.can('cash.operate') && this.recordedByMe())
  );
  protected readonly tone = computed(() => {
    const r = this.receipt();
    return r ? (RECEIPT_TONE[r.status] ?? 'neutral') : 'neutral';
  });

  protected readonly data = computed<KeyValueItem[]>(() => {
    const r = this.receipt()!;
    const bank = r.bankAccount;
    return [
      { label: this.t('receipt.customer'), value: `${r.customer.code} ${r.customer.legalName} · NIT ${r.customer.nit}` },
      { label: this.t('receipt.date'), value: formatDate(r.receiptDate) },
      { label: this.t('receipt.form'), value: this.label(`receiptForm.${r.form}`, r.form) },
      {
        label: this.t('receipt.account'),
        // Without bank.read the API names no account (2026-11-25): the form says it went to a bank, not which.
        value: !isBankForm(r.form)
          ? this.t('receipt.cash')
          : bank
            ? `${bank.name} · ${bank.bankName} ${bank.accountNumber}${bank.active ? '' : ` (${this.t('page.inactive')})`}`
            : this.t('receipt.bank')
      },
      {
        label: this.t('receipt.ledgerAccount'),
        // M1 (security review 2026-11-25): without bank.read the API names no bank's ledger account either: "Banco".
        value: r.debitAccount ? `${r.debitAccount.code} ${r.debitAccount.name}` : this.t('receipt.bank'),
        mono: false
      },
      // 7d (UC-SAL-008, TC-POS-002-07): the cash session that counts a cash receipt, and its branch.
      ...(r.cashSession
        ? [
            {
              label: this.t('receipt.cashSession'),
              value: `${r.cashSession.number} · ${r.cashSession.branch.code} ${r.cashSession.branch.name}`
            }
          ]
        : []),
      { label: this.t('receipt.reference'), value: r.reference ?? null, mono: true },
      ...this.chequeFunds(r),
      { label: this.t('receipt.currency'), value: r.currency },
      { label: this.t('receipt.notes'), value: r.notes ?? null }
    ];
  });

  /** The header's dialogs (return, its void, fee), from the press until the receipt or the next screen shows (GEN-10). */
  protected readonly dialogLock = new ActionLock();

  constructor() {
    effect(() => {
      this.id();
      untracked(() => void this.reload());
    });
  }

  /** BR-SAL-053: a cheque's funds; a voided or returned one shows only what was confirmed, as history. */
  private chequeFunds(r: ReceiptResponse): KeyValueItem[] {
    const confirmation = r.chequeConfirmation;
    if (r.form !== 'CHEQUE' || (!confirmation && r.status !== 'CONTABILIZADO')) return [];
    const value = confirmation
      ? this.t('receiptPage.fundsReleased', {
          date: formatDate(confirmation.fundsReleasedOn),
          name: confirmation.confirmedBy.name ?? '—',
          when: formatInstant(confirmation.confirmedAt)
        })
      : this.t('receiptPage.fundsUnconfirmed');
    return [{ label: this.t('receipt.funds'), value }];
  }

  protected chequeAction(r: ReceiptResponse) {
    return chequeActionOf(r, this.canConfirmCheque);
  }

  /** UC-SAL-068: the dialog answers the receipt confirmed, or asks the page to read it again. */
  protected async confirmCheque(r: ReceiptResponse): Promise<void> {
    await runFromTrigger(this.dialogLock, async () => {
      this.advice.set(null);
      const result = await firstValueFrom(
        this.dialog
          .open<ConfirmChequeDialog, ConfirmChequeDialogData, ConfirmChequeDialogResult>(ConfirmChequeDialog, {
            ...dialogSize('sm', { look: 'navy' }),
            data: { receipt: r }
          })
          .afterClosed()
      );
      if (!result) return;
      if ('saved' in result) {
        this.toast.success('sales.chequeFunds.done', { number: result.saved.number });
        this.load.set({ state: 'ready', receipt: result.saved });
        return;
      }
      this.advice.set({ key: 'sales.chequeFunds.changed', params: {} });
      await this.reload();
    });
  }

  /** UC-SAL-069: the cheque counts as unconfirmed again. */
  protected async unconfirmCheque(r: ReceiptResponse): Promise<void> {
    const answer: { saved: ReceiptResponse | null } = { saved: null };
    this.advice.set(null);
    const done = await firstValueFrom(
      this.confirm.confirm({
        title: 'sales.chequeFunds.remove.title',
        message: 'sales.chequeFunds.remove.message',
        params: { number: r.number },
        tone: 'warn',
        confirmLabel: 'sales.chequeFunds.remove.confirm',
        icon: 'undo',
        errorParams: (error) => this.refusalParams(error),
        action: async () => {
          answer.saved = await firstValueFrom(
            this.api.unconfirmReceiptCheque({ path: { id: r.id }, header: { 'If-Match': `"${r.version}"` } })
          );
        },
        refresh: () => this.reload()
      })
    );
    if (done && answer.saved) this.toast.success('sales.chequeFunds.remove.done', { number: answer.saved.number });
    // After a 412 or a 409 the receipt changed elsewhere: the page shows what is stored now.
    if (!done) await this.reload();
  }

  protected returnOffered(r: ReceiptResponse): boolean {
    return returnOffered(r, this.canReturn);
  }

  /** UC-SAL-029 A1: the fee of a returned cheque, for a holder of `customer_note.create` and `bank.read`, on a receipt with a live return and a bank account. */
  protected feeOffered(r: ReceiptResponse): boolean {
    return this.canFee && r.status === 'DEVUELTO' && !!r.return && !!r.bankAccount;
  }

  /** "Cargar comisión al cliente": the dialog requests the cargo; its page opens when it is requested. */
  protected async openFee(r: ReceiptResponse): Promise<void> {
    await runFromTrigger(this.dialogLock, async () => {
      const saved = await firstValueFrom(
        this.dialog
          .open<FeeDialog, FeeDialogData, FeeDialogResult>(FeeDialog, { ...dialogSize('md', { look: 'navy' }), data: { receipt: r } })
          .afterClosed()
      );
      if (!saved) return;
      this.toast.success('sales.fee.done', { number: saved.number });
      await this.router.navigate(['/ventas/notas-de-cargo-y-abono', saved.id], { state: this.origin.from() });
    });
  }

  protected returnTone(status: ReturnStatus) {
    return RETURN_TONE[status] ?? 'neutral';
  }

  /** A return's reconciliation: "Conciliada en {mes}" (the month open or closed), or still outstanding in the bank reconciliation. */
  protected returnReconciliation(reconciliation: { year: number; month: number; statementStatus: string } | null | undefined): string {
    if (!reconciliation) return this.t('receiptPage.returnUnreconciled');
    const period = `${this.translate.instant(`ui.monthsShort.${reconciliation.month}`) as string} ${reconciliation.year}`;
    return this.t(`receiptPage.returnReconciled.${reconciliation.statementStatus}`, { period });
  }

  /** UC-SAL-011 (record) and UC-SAL-012 (void): the dialog answers the receipt in its new state, or asks the page to read it again. */
  protected async openReturn(r: ReceiptResponse, mode: 'record' | 'void'): Promise<void> {
    await runFromTrigger(this.dialogLock, async () => {
      this.advice.set(null);
      const result = await firstValueFrom(
        this.dialog
          .open<ReturnDialog, ReturnDialogData, ReturnDialogResult>(ReturnDialog, {
            ...dialogSize('md', { look: 'navy' }),
            data: { mode, receipt: r }
          })
          .afterClosed()
      );
      if (!result) return;
      if ('saved' in result) {
        const saved = result.saved;
        if (mode === 'record') {
          // A voided sale among them does not necessarily owe again (BR-SAL-050), so the notice does not say it.
          const voided = this.coversVoided(saved);
          this.toast.success(voided ? 'sales.return.doneVoidedSale' : 'sales.return.done', {
            number: saved.number,
            entry: saved.return?.entry.number ?? '—'
          });
        } else {
          this.toast.success('sales.returnVoid.done', { number: saved.number });
        }
        this.load.set({ state: 'ready', receipt: saved });
        return;
      }
      // A 412 or a change of state elsewhere: the page shows what is stored now and asks to review it (web/CLAUDE.md).
      this.advice.set({ key: 'sales.receiptPage.returnChanged', params: {} });
      await this.reload();
    });
  }

  protected felTone(status: keyof typeof FEL_TONE) {
    return FEL_TONE[status] ?? 'neutral';
  }

  protected date(iso: string): string {
    return formatDate(iso);
  }

  protected instant(iso: string | null | undefined): string {
    return iso ? formatInstant(iso) : '';
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  protected async reload(): Promise<void> {
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      this.load.set({ state: 'ready', receipt: await firstValueFrom(this.api.getReceipt({ path: { id: this.id() } })) });
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  /** A voided sale among those it applies to: it does not simply owe again once the receipt is gone (BR-SAL-050). */
  protected coversVoided(r: ReceiptResponse): boolean {
    return (r.applications ?? []).some((application) => application.sale?.status === 'ANULADA');
  }

  /**
   * UC-SAL-010: the entry is reversed and the sales' balances restored; the receipt stays as annulled. A customer stopped since will
   * show a balance again (A3), which the confirmation says.
   */
  protected async voidReceipt(r: ReceiptResponse): Promise<void> {
    const stopped = r.customer.status === 'INACTIVO' || r.customer.status === 'BLOQUEADO';
    // A voided sale's balance does not follow its receipts as a live one's does (BR-SAL-050), so the text says so.
    const voided = this.coversVoided(r);
    const answer: { saved: ReceiptResponse | null; refused: ApiError | null } = { saved: null, refused: null };
    this.advice.set(null);
    const done = await firstValueFrom(
      this.confirm.confirm({
        title: 'sales.receiptPage.confirm.title',
        // UC-SAL-010 A3 keeps its own text for a stopped customer, voided sales or not.
        message: stopped
          ? 'sales.receiptPage.confirm.messageStopped'
          : voided
            ? 'sales.receiptPage.confirm.messageVoidedSale'
            : 'sales.receiptPage.confirm.message',
        warning: 'sales.receiptPage.confirm.warning',
        params: {
          number: r.number,
          entry: r.entry.number,
          customer: r.customer.legalName,
          amount: formatMoney(r.amount),
          status: stopped ? this.label(`customerStatusLower.${r.customer.status}`, r.customer.status) : ''
        },
        tone: 'warn',
        confirmLabel: 'sales.receiptPage.confirm.confirm',
        icon: 'block',
        reason: { label: 'sales.receiptPage.confirm.reason', maxLength: RECEIPT_REASON_LENGTH },
        // 10a (BR-TRE-013): a void refused because its entry is reconciled in a closed month links to that month's reconciliation.
        errorLink: reconciledVoidLink(this.session.can('bank.read')),
        errorParams: (error) => this.refusalParams(error),
        action: async (reason) => {
          try {
            answer.saved = await firstValueFrom(
              this.api.voidReceipt({ path: { id: r.id }, header: { 'If-Match': `"${r.version}"` } }, { reason: reason.trim() })
            );
            answer.refused = null;
          } catch (error) {
            answer.refused = toApiError(error);
            throw error;
          }
        },
        refresh: () => this.reload()
      })
    );
    if (done && answer.saved) {
      this.toast.success('sales.receiptPage.voidedToast', { number: answer.saved.number });
    } else if (answer.refused?.code === 'JRN_PERIOD_CLOSED') {
      this.advice.set({ key: 'sales.receiptPage.periodClosed', params: this.refusalParams(answer.refused) });
    }
    // After a 412 or a 409 the receipt changed elsewhere: the page shows what is stored now.
    if (!done) await this.reload();
  }

  /** A refusal's params as its text shows them: a status in words, a period as MM/YYYY, the refunds that hold it (BR-SAL-052). */
  private refusalParams(error: ApiError): Record<string, unknown> {
    const params = { ...error.params } as Record<string, unknown>;
    if (typeof params['status'] === 'string') params['status'] = this.label(`receiptStatus.${params['status']}`, params['status']);
    if (Array.isArray(params['refunds'])) params['refunds'] = (params['refunds'] as unknown[]).join(', ');
    if (typeof params['month'] === 'number') {
      params['period'] = `${String(params['month']).padStart(2, '0')}/${String(params['year'] ?? '')}`;
    }
    return params;
  }

  /** A label of the area, or the raw code when it has none. */
  protected label(key: string, raw: string): string {
    const full = `sales.${key}`;
    const text = this.translate.instant(full) as string;
    return text === full ? raw : text;
  }

  private t(key: string, params?: Record<string, unknown>): string {
    return this.translate.instant(`sales.${key}`, params) as string;
  }
}
