import { ChangeDetectionStrategy, Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { Router, RouterLink } from '@angular/router';
import type { BudgetCellView, SupplierInvoiceResponse } from '@bba/api';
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
  formatQuantity,
  KeyValueComponent,
  type KeyValueItem,
  PageHeaderComponent,
  ReasonComponent,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  ToastService
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { BudgetHintComponent, type HintInput, budgetHints, cellLabel, cellOf } from '@bba/widgets';
import { firstValueFrom } from 'rxjs';
import { INVOICE_TONE, VOID_REASON_LENGTH } from '../invoice-rules';
import { packQuantity } from '../order-rules';
import { PAYMENT_TONE, type PaymentStatus, invoiceVoidable, isPaid } from '../payment-rules';
import { InvoiceDifferences } from './invoice-differences';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; invoice: SupplierInvoiceResponse };

/**
 * A supplier invoice's page (UC-PAY-002): the header facts (the supplier with the NIT and name the invoice copied at recording, the
 * DTE's type with "Tipo inferido" when the migration of slice 11a-1 inferred it, the DTE, dates, branch and the other dimensions, IVA credit), the
 * lines with their amount, base and IVA, the totals, the balance and due date, its entry (a link for who holds `journal.read`) and
 * the order it bills (a link for who holds `purchase_order.read`); once voided, the reason, who and when, and the reversal.
 * For who holds `payment.read` (the API answers `payments`), the section "Pagos" with each payment applied to it, a link to its page,
 * and "En pagos pendientes" while a pending payment holds part of it (6c-2); "Pagada" beside the status once the balance is 0.
 * "Anular factura" (UC-PAY-004) for who holds `supplier_invoice.void` while it is `CONTABILIZADA`, nothing is paid on it and no
 * payment is pending (E4, E12; a note says why otherwise): a confirmation with a required
 * reason that sends the version on screen as `If-Match`; a refusal (`PAY_STOCK_MOVED`, a closed period, a `412`) is said in the
 * confirmation with its details, and the page then shows what is stored now.
 * Since slice 12c stage 5, a waiting invoice (PENDIENTE_AUTORIZACION, DIFERENCIA_RECHAZADA) shows "Diferencias con la orden"
 * (`bba-invoice-differences`, UC-PAY-012..015) and a discarded one the reason, who and when.
 */
@Component({
  selector: 'bba-invoice-page',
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
    InvoiceDifferences,
    BudgetHintComponent,
    TranslatePipe,
    ReasonComponent
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'purchasing.invoicePage.loading' | translate" />
      }
      @case ('error') {
        <bba-page-header [back]="backTo" [title]="'purchasing.invoices.title' | translate" />
        <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
      }
      @default {
        @if (invoice(); as i) {
          <bba-page-header
            [back]="backTo"
            [title]="i.number"
            [subtitle]="'purchasing.invoicePage.subtitle' | translate: { dte: i.dteSeries + '-' + i.dteNumber, supplier: i.supplierName }"
          >
            <div meta class="tags">
              <bba-status-tag data-testid="invoice-status" [tone]="tone()" [label]="statusLabel(i.status)" />
              @if (paid()) {
                <bba-status-tag data-testid="invoice-paid" tone="info" [label]="'purchasing.invoice.paid' | translate" />
              }
              @if (i.isr; as isr) {
                <bba-status-tag
                  data-testid="invoice-isr"
                  tone="accent"
                  [label]="'purchasing.invoicePage.isrTag' | translate: { base: money(isr.base) }"
                />
              }
            </div>
            <div actions class="header-actions">
              @if (canPost && i.status === 'CONTABILIZADA') {
                <!-- Slice 14d-1 (UC-PAY-050): a credit note on a posted invoice, the form opens with its lines. -->
                <bba-button
                  variant="outlined"
                  icon="undo"
                  data-testid="record-credit-note"
                  [label]="'purchasing.invoicePage.creditNote' | translate"
                  (clicked)="creditNote(i)"
                />
              }
              @if (canVoid && voidable()) {
                <bba-button
                  variant="outlined"
                  tone="warn"
                  icon="block"
                  data-testid="void-invoice"
                  [label]="'purchasing.invoicePage.void' | translate"
                  [disabled]="recordedByMe()"
                  (clicked)="voidInvoice(i)"
                />
              }
            </div>
          </bba-page-header>

          @if (canVoid && voidable() && recordedByMe()) {
            <!-- UC-PAY-004 E13 (BR-APR-007): whoever recorded the invoice cannot void it. -->
            <bba-reason data-testid="void-barred" [text]="'purchasing.invoicePage.voidBarred'" />
          }
          @if (canVoid && i.status === 'CONTABILIZADA' && !voidable()) {
            <bba-reason data-testid="void-blocked" text="purchasing.invoicePage.voidBlocked" />
          }

          @if (i.status === 'ANULADA') {
            <bba-banner tone="info" data-testid="voided-note">{{
              'purchasing.invoicePage.voided'
                | translate: { date: instant(i.voidedAt ?? ''), name: i.voidedBy?.name ?? '', reason: i.voidReason ?? '' }
            }}</bba-banner>
          }
          @if (i.status === 'DESCARTADA') {
            <bba-banner tone="info" data-testid="discarded-note">{{
              'purchasing.invoicePage.discarded'
                | translate: { date: instant(i.discardedAt ?? ''), name: i.discardedBy?.name ?? '', reason: i.discardReason ?? '' }
            }}</bba-banner>
          }
          @if (i.support; as support) {
            <!-- BR-PAY-041 (slice 14b stage 2): a non-FEL document's support and its review by another person (UC-PAY-037). -->
            <bba-card data-testid="invoice-support" [heading]="'purchasing.invoicePage.support.title' | translate">
              <div class="support">
                @if (support.download; as link) {
                  <a class="link" data-testid="support-link" target="_blank" rel="noopener" [href]="link.url">{{
                    'purchasing.invoicePage.support.see' | translate: { size: kilobytes(support.size) }
                  }}</a>
                }
                @if (support.reviewedBy; as reviewer) {
                  <bba-status-tag
                    data-testid="support-reviewed"
                    tone="success"
                    [label]="
                      'purchasing.invoicePage.support.reviewed'
                        | translate: { name: reviewer.name ?? '', date: instant(support.reviewedAt ?? '') }
                    "
                  />
                } @else {
                  <bba-status-tag
                    data-testid="support-pending"
                    tone="warning"
                    [label]="'purchasing.invoicePage.support.pending' | translate"
                  />
                  @if (canReview(i)) {
                    <bba-button
                      variant="outlined"
                      icon="fact_check"
                      data-testid="review-support"
                      [label]="'purchasing.invoicePage.support.review' | translate"
                      [disabled]="recordedByMe()"
                      (clicked)="reviewSupport(i)"
                    />
                  }
                }
              </div>
              @if (!support.reviewedBy && canReview(i) && recordedByMe()) {
                <!-- UC-PAY-037 E5 (BR-APR-002): the recorder cannot review its own invoice's support. -->
                <bba-reason data-testid="review-barred" [text]="'purchasing.invoicePage.support.barred'" />
              }
            </bba-card>
          }
          @if (i.status === 'PENDIENTE_AUTORIZACION' || i.status === 'DIFERENCIA_RECHAZADA') {
            <!-- UC-PAY-012..015 (slice 12c stage 5): its differences with its order and the actions on them. -->
            <bba-invoice-differences [invoice]="i" (changed)="changed($event)" />
          }

          <div class="sections">
            <bba-card [heading]="'purchasing.invoicePage.data' | translate">
              <bba-key-value data-testid="invoice-data" [items]="data()" />
              @if (canSupplier) {
                <p class="partner-link no-print">
                  <a
                    class="link"
                    data-testid="supplier-page-link"
                    [routerLink]="['/socios/proveedores', i.supplier.id]"
                    [state]="origin.from()"
                    >{{ 'purchasing.links.supplier' | translate }}</a
                  >
                </p>
              }
            </bba-card>
            <bba-card [heading]="'purchasing.invoicePage.accounting' | translate">
              <dl class="facts">
                @if (i.entry; as entry) {
                  <div>
                    <dt class="text-caption">{{ 'purchasing.invoice.entry' | translate }}</dt>
                    <dd>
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
                    </dd>
                  </div>
                }
                @if (i.reversal; as reversal) {
                  <div>
                    <dt class="text-caption">{{ 'purchasing.invoicePage.reversal' | translate }}</dt>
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
                  <dt class="text-caption">{{ 'purchasing.invoice.order' | translate }}</dt>
                  <dd>
                    @if (i.purchaseOrder; as order) {
                      @if (canOrders) {
                        <a
                          class="mono link"
                          data-testid="order-link"
                          [routerLink]="['/compras/ordenes', order.id]"
                          [state]="origin.from()"
                          >{{ order.number }}</a
                        >
                      } @else {
                        <span class="mono" data-testid="order-number">{{ order.number }}</span>
                      }
                    } @else {
                      <span data-testid="order-number">{{ 'purchasing.invoice.direct' | translate }}</span>
                    }
                  </dd>
                </div>
                @if (i.importFileId; as importFileId) {
                  <!-- Slice 16c (UC-PAY-003 as revised): the import file the document belongs to. -->
                  <div>
                    <dt class="text-caption">{{ 'purchasing.invoice.importFile' | translate }}</dt>
                    <dd data-testid="invoice-import-file">
                      @if (canImports) {
                        <a
                          class="link"
                          data-testid="import-file-link"
                          [routerLink]="['/compras/importaciones', importFileId]"
                          [state]="origin.from()"
                          >{{ 'purchasing.invoicePage.openImportFile' | translate }}</a
                        >
                      } @else {
                        {{ 'purchasing.invoicePage.inImportFile' | translate }}
                      }
                    </dd>
                  </div>
                }
                <div>
                  <dt class="text-caption">{{ 'purchasing.invoice.dueDate' | translate }}</dt>
                  <dd data-testid="due-date">{{ date(i.dueDate) }}</dd>
                </div>
                <div>
                  <dt class="text-caption">{{ 'purchasing.invoice.total' | translate }}</dt>
                  <dd class="amount">Q {{ money(i.total) }}</dd>
                </div>
                <div>
                  <dt class="text-caption">{{ 'purchasing.invoice.balance' | translate }}</dt>
                  <dd class="amount" data-testid="invoice-balance">Q {{ money(i.balance) }}</dd>
                </div>
                @if (i.advance; as advance) {
                  <!-- Slice 14c-1 (BR-PAY-032): the advance the invoice applies, the part it pays and the ISR withheld at it. -->
                  <div>
                    <dt class="text-caption">{{ 'purchasing.invoice.advance' | translate }}</dt>
                    <dd data-testid="invoice-advance">
                      @if (canAdvances) {
                        <a
                          class="mono link"
                          data-testid="advance-link"
                          [routerLink]="['/compras/anticipos', advance.id]"
                          [state]="origin.from()"
                          >{{ advance.number }}</a
                        >
                      } @else {
                        <span class="mono">{{ advance.number }}</span>
                      }
                      <span class="amount cell-nowrap"> · Q {{ money(advance.applied) }}</span>
                      @if (advance.isr > 0) {
                        <span class="caption text-secondary">{{
                          'purchasing.invoicePage.advanceIsr' | translate: { isr: money(advance.isr) }
                        }}</span>
                      }
                    </dd>
                  </div>
                } @else if (i.independentOfAdvance) {
                  <div>
                    <dt class="text-caption">{{ 'purchasing.invoice.advance' | translate }}</dt>
                    <dd data-testid="invoice-advance">{{ 'purchasing.invoicePage.independent' | translate }}</dd>
                  </div>
                }
                @if (i.pendingPayments > 0) {
                  <div>
                    <dt class="text-caption">{{ 'purchasing.invoice.pendingPayments' | translate }}</dt>
                    <dd class="amount" data-testid="invoice-pending">Q {{ money(i.pendingPayments) }}</dd>
                  </div>
                }
              </dl>
            </bba-card>
          </div>

          <bba-card [heading]="'purchasing.invoicePage.lines' | translate">
            <bba-table data-testid="invoice-lines" [label]="'purchasing.invoicePage.lines' | translate">
              <thead>
                <tr>
                  <th scope="col" class="num">{{ 'purchasing.line.no' | translate }}</th>
                  <th scope="col">{{ 'purchasing.line.kind' | translate }}</th>
                  <th scope="col" class="item">{{ 'purchasing.line.item' | translate }}</th>
                  <th scope="col" class="num">{{ 'purchasing.line.quantity' | translate }}</th>
                  <th scope="col" class="num">{{ 'purchasing.line.unitPrice' | translate }}</th>
                  <th scope="col" class="num">{{ 'purchasing.line.amount' | translate }}</th>
                  <th scope="col" class="num">{{ 'purchasing.invoiceLine.base' | translate }}</th>
                  <th scope="col" class="num">{{ 'purchasing.invoiceLine.vat' | translate }}</th>
                </tr>
              </thead>
              <tbody>
                @for (line of i.lines ?? []; track line.lineNo) {
                  <tr [attr.data-line]="line.lineNo">
                    <td class="num">{{ line.lineNo }}</td>
                    <td class="cell-nowrap">{{ kindLabel(line.kind) }}</td>
                    <th scope="row" class="item">
                      @if (line.product; as product) {
                        <span class="mono">{{ product.code }}</span> {{ product.name }}
                      }
                      @if (line.description) {
                        <span class="description" [class.text-secondary]="!!line.product">{{ line.description }}</span>
                      }
                      @if (line.account; as account) {
                        <span class="description text-secondary text-caption" data-testid="line-account"
                          >{{ 'purchasing.invoiceLine.account' | translate }}: <span class="mono">{{ account.code }}</span>
                          {{ account.name }}</span
                        >
                      }
                      @if (line.rubro; as rubro) {
                        <span class="description text-secondary text-caption" data-testid="line-rubro">{{ rubroLabel(rubro) }}</span>
                      }
                      @if (line.orderLineNo) {
                        <span class="description text-secondary text-caption">{{
                          'purchasing.invoiceLine.orderLine' | translate: { line: line.orderLineNo }
                        }}</span>
                      }
                      <span class="description text-secondary text-caption" data-testid="line-cell">
                        {{ 'purchasing.line.cell' | translate }}: {{ cellText(line.cell) }}
                      </span>
                      <bba-budget-hint [hint]="hints().get(line.lineNo - 1)" />
                    </th>
                    <td class="num cell-nowrap" data-testid="line-quantity">{{ lineQuantity(line) }}</td>
                    <td class="num cell-nowrap">{{ money(line.unitPrice) }}</td>
                    <td class="num cell-nowrap" data-testid="line-amount">
                      {{ money(line.amount) }}
                      @if (line.currency === 'USD') {
                        <span class="description text-secondary text-caption" data-testid="line-foreign">{{
                          'purchasing.invoiceLine.foreign' | translate: { amount: usd(line.amountForeign), rate: line.rate }
                        }}</span>
                      }
                    </td>
                    <td class="num cell-nowrap" data-testid="line-base">{{ money(line.base) }}</td>
                    <td class="num cell-nowrap" data-testid="line-vat">{{ money(line.vat) }}</td>
                  </tr>
                }
              </tbody>
              <tfoot>
                <tr class="totals">
                  <th scope="row" colspan="5">{{ 'purchasing.invoicePage.totals' | translate }}</th>
                  <td class="num cell-nowrap" data-testid="invoice-total">Q {{ money(i.total - i.idp) }}</td>
                  <td class="num cell-nowrap" data-testid="invoice-base">Q {{ money(i.base) }}</td>
                  <td class="num cell-nowrap" data-testid="invoice-vat">Q {{ money(i.vat) }}</td>
                </tr>
                <!-- Slice 17-rest stage 5 (BR-TAX-030): the IDP outside the lines, and the invoice's total with it. -->
                @if (i.idp > 0) {
                  <tr class="totals">
                    <th scope="row" colspan="5">{{ 'purchasing.invoicePage.idp' | translate }}</th>
                    <td class="num cell-nowrap" data-testid="invoice-idp">Q {{ money(i.idp) }}</td>
                    <td colspan="2"></td>
                  </tr>
                  <tr class="totals">
                    <th scope="row" colspan="5">{{ 'purchasing.invoicePage.invoiceTotal' | translate }}</th>
                    <td class="num cell-nowrap" data-testid="invoice-total-idp">Q {{ money(i.total) }}</td>
                    <td colspan="2"></td>
                  </tr>
                }
              </tfoot>
            </bba-table>
          </bba-card>

          @if (i.payments; as payments) {
            <bba-card data-testid="invoice-payments" [heading]="'purchasing.invoicePage.payments' | translate">
              @if (payments.length === 0) {
                <p class="text-secondary note" data-testid="no-payments">{{ 'purchasing.invoicePage.noPayments' | translate }}</p>
              } @else {
                <bba-table [label]="'purchasing.invoicePage.payments' | translate">
                  <thead>
                    <tr>
                      <th scope="col" class="hide-xs">{{ 'purchasing.payment.date' | translate }}</th>
                      <th scope="col">{{ 'purchasing.payment.number' | translate }}</th>
                      <th scope="col" class="hide-xs">{{ 'purchasing.payment.method' | translate }}</th>
                      <th scope="col" class="hide-xs">{{ 'purchasing.payment.reference' | translate }}</th>
                      <th scope="col" class="num">{{ 'purchasing.paymentLine.amount' | translate }}</th>
                      <th scope="col">{{ 'purchasing.payment.status' | translate }}</th>
                    </tr>
                  </thead>
                  <tbody>
                    @for (payment of payments; track payment.id) {
                      <tr [attr.data-number]="payment.number">
                        <td class="cell-nowrap hide-xs">{{ date(payment.paymentDate) }}</td>
                        <th scope="row" class="cell-nowrap">
                          <a
                            class="mono link"
                            data-testid="payment-link"
                            [routerLink]="['/compras/pagos', payment.id]"
                            [state]="origin.from()"
                            >{{ payment.number }}</a
                          >
                        </th>
                        <td class="hide-xs">{{ label('method.' + payment.method, payment.method) }}</td>
                        <td class="mono hide-xs">{{ payment.reference }}</td>
                        <td class="num cell-nowrap" data-testid="payment-amount">{{ money(payment.amount) }}</td>
                        <td>
                          <bba-status-tag
                            data-testid="payment-status"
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
          }

          <p class="text-secondary text-caption trail" data-testid="trail">
            {{ 'purchasing.invoicePage.trail' | translate: { name: i.recordedBy.name ?? '', created: instant(i.createdAt) } }}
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
    .header-actions {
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
    .item {
      min-width: 14rem;
    }
    tbody .item {
      font-weight: var(--font-weight-regular);
    }
    .description {
      display: block;
    }
    .totals th,
    .totals td {
      font-weight: var(--font-weight-semibold);
      background: var(--bg-sunken);
    }
    .trail,
    .note {
      margin: 0;
    }
    .tags {
      display: flex;
      flex-wrap: wrap;
      gap: var(--space-1);
    }
    .support {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: var(--space-3);
    }
  `
})
export class InvoicePage {
  readonly id = input.required<string>();

  private readonly api = inject(PayApi);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  protected readonly origin = inject(OriginNav);
  /** UX-2: back to the page this one was opened from, else the list (read once: the page may rewrite its own query). */
  protected readonly backTo = this.origin.back({
    url: '/compras/facturas',
    label: this.translate.instant('purchasing.invoices.title') as string
  });
  private readonly router = inject(Router);
  private readonly session = inject(SessionStore);
  protected readonly canSupplier = this.session.can('supplier.read');

  protected readonly canVoid = this.session.can('supplier_invoice.void');
  protected readonly canJournal = this.session.can('journal.read');
  protected readonly canOrders = this.session.can('purchase_order.read');
  protected readonly canAdvances = this.session.can('advance.read');
  protected readonly canImports = this.session.can('import_file.read');
  protected readonly canPost = this.session.can('supplier_invoice.post');
  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly invoice = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.invoice : null;
  });
  /**
   * BR-REP-034 (UC-PAY-002 A2): a waiting invoice asks the budget hint for each line's own cell (BR-PUR-027), its base, the invoice
   * date's month and the invoice's own reservations left out; a posted one is in the Real already, so it shows none.
   */
  private readonly hintInput = computed<HintInput | null>(() => {
    const i = this.invoice();
    if (!i || (i.status !== 'PENDIENTE_AUTORIZACION' && i.status !== 'DIFERENCIA_RECHAZADA')) return null;
    return {
      date: i.invoiceDate,
      document: { type: 'SUPPLIER_INVOICE', id: i.id },
      lines: (i.lines ?? []).map((line) => ({ amount: line.base, cell: cellOf(line.cell) }))
    };
  });
  protected readonly hints = budgetHints(() => this.hintInput());
  protected cellText(cell: BudgetCellView): string {
    return cellLabel(cell, this.t('cell.unassigned'));
  }
  protected readonly tone = computed(() => {
    const i = this.invoice();
    return i ? (INVOICE_TONE[i.status] ?? 'neutral') : 'neutral';
  });
  protected readonly paid = computed(() => {
    const i = this.invoice();
    return !!i && isPaid(i);
  });
  /** UC-PAY-004 E4, E12: "Anular factura" only while nothing is paid on it and no payment is pending. */
  /** BR-APR-007 (UC-PAY-004 E13): whoever recorded the invoice cannot void it; the button shows disabled with the reason. */
  protected readonly recordedByMe = computed(() => {
    const me = this.session.me()?.user.id ?? null;
    return me !== null && this.invoice()?.createdBy === me;
  });
  protected readonly voidable = computed(() => {
    const i = this.invoice();
    return !!i && invoiceVoidable(i);
  });

  protected readonly data = computed<KeyValueItem[]>(() => {
    const i = this.invoice()!;
    const ref = (value: { code: string; name: string; active: boolean } | null | undefined) =>
      value ? `${value.code} ${value.name}${value.active ? '' : ` (${this.t('page.inactive').toLowerCase()})`}` : null;
    return [
      // Slice 11a-1 (D3): the supplier's NIT and name as the invoice copied them at recording, not the supplier's now.
      { label: this.t('invoice.supplier'), value: `${i.supplier.code} ${i.supplierName} · NIT ${i.supplierNit}` },
      {
        label: this.t('invoice.dteType'),
        value: `${this.label(`dteType.${i.dteType}`, i.dteType)} (${i.dteType})`,
        // Slice 11a-1 (D1): a type the migration inferred, not read from the DTE.
        ...(i.dteTypeInferred
          ? { tag: { tone: 'warning' as const, label: this.t('invoice.dteTypeInferred'), testId: 'dte-type-inferred' } }
          : {})
      },
      { label: this.t('invoice.dte'), value: `${i.dteSeries}-${i.dteNumber}`, mono: true },
      { label: this.t('invoice.authorization'), value: i.dteAuthorization ?? null, mono: true },
      { label: this.t('invoice.date'), value: formatDate(i.invoiceDate) },
      { label: this.t('invoice.stockDate'), value: i.stockDate ? formatDate(i.stockDate) : null },
      { label: this.t('invoice.branch'), value: ref(i.branch) },
      { label: this.t('invoice.costCenter'), value: ref(i.costCenter) },
      { label: this.t('invoice.businessLine'), value: ref(i.businessLine) },
      { label: this.t('invoice.project'), value: ref(i.project) },
      {
        label: this.t('invoice.vatCredit'),
        value: i.vatCredit ? this.t('invoicePage.vatYes', { rate: formatQuantity(i.vatRate * 10) }) : this.t('invoicePage.vatNo')
      },
      { label: this.t('order.currency'), value: i.currency },
      { label: this.t('order.notes'), value: i.notes ?? null }
    ];
  });

  constructor() {
    effect(() => {
      this.id();
      untracked(() => void this.reload());
    });
  }

  protected statusLabel(status: string): string {
    return this.label(`invoiceStatus.${status}`, status);
  }

  protected paymentTone(status: PaymentStatus) {
    return PAYMENT_TONE[status] ?? 'neutral';
  }

  protected entryStatusLabel(status: string): string {
    return this.label(`entryStatus.${status}`, status);
  }

  protected rubroLabel(rubro: string): string {
    return this.label(`rubro.${rubro}`, rubro);
  }

  /** A US dollar amount in cents, as "US$ 1,234.56". */
  protected usd(cents: number | null | undefined): string {
    return `US$ ${formatMoney(cents ?? 0)}`;
  }

  protected kindLabel(kind: string): string {
    return this.label(`kind.${kind}`, kind);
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

  protected quantity(thousandths: number): string {
    return formatQuantity(thousandths);
  }

  /** BR-PUR-008: the line's quantity in its presentation, with the base units it gives. */
  protected lineQuantity(line: {
    readonly quantity: number;
    readonly baseQuantity: number;
    readonly presentation: string;
    readonly factor: number;
    readonly product?: { readonly unit: string } | null;
  }): string {
    return packQuantity(line, line.product?.unit ?? '', (key, params) => this.translate.instant(key, params) as string);
  }

  /** UC-PAY-050: the credit note's form, for this invoice. */
  protected creditNote(invoice: { id: string }): void {
    void this.origin.open(this.router.createUrlTree(['/compras/notas-de-credito/nueva'], { queryParams: { factura: invoice.id } }));
  }

  /** A waiting invoice's action answered it, or was refused: show what it answered, then what is stored now. */
  protected async changed(saved: SupplierInvoiceResponse | null): Promise<void> {
    if (saved) this.load.set({ state: 'ready', invoice: saved });
    await this.reload();
  }

  protected async reload(): Promise<void> {
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      this.load.set({ state: 'ready', invoice: await firstValueFrom(this.api.getSupplierInvoice({ path: { id: this.id() } })) });
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  /** UC-PAY-004: the entry is reversed, the stock taken out, the order's quantities given back; the invoice stays as annulled. */
  protected async voidInvoice(i: SupplierInvoiceResponse): Promise<void> {
    const done = await firstValueFrom(
      this.confirm.confirm({
        title: 'purchasing.invoicePage.confirm.title',
        message: 'purchasing.invoicePage.confirm.built',
        warning: 'purchasing.invoicePage.confirm.warning',
        params: { number: i.number, effects: this.voidEffects(i) },
        tone: 'warn',
        confirmLabel: 'purchasing.invoicePage.confirm.confirm',
        icon: 'block',
        reason: { label: 'purchasing.invoicePage.confirm.reason', maxLength: VOID_REASON_LENGTH },
        action: (reason) =>
          firstValueFrom(this.api.voidSupplierInvoice({ path: { id: i.id }, header: { 'If-Match': `"${i.version}"` } }, { reason }))
      })
    );
    if (done) this.toast.success('purchasing.invoicePage.voidedToast');
    // A refusal was said in the confirmation (a 412 or a 409 means the invoice or its stock changed): the page shows what is stored now.
    await this.reload();
  }

  /** What the void does to this invoice, said from the invoice itself (PURCHASING-17): inventory only when a line is stock, the advance and the order only when it has them. */
  private voidEffects(i: SupplierInvoiceResponse): string {
    const parts = [this.translate.instant('purchasing.invoicePage.confirm.effectEntry', { entry: i.entry?.number ?? '' }) as string];
    if ((i.lines ?? []).some((line) => line.kind === 'INVENTARIO' || line.kind === 'IMPORTACION')) {
      parts.push(this.translate.instant('purchasing.invoicePage.confirm.effectStock') as string);
    }
    if (i.advance) {
      parts.push(this.translate.instant('purchasing.invoicePage.confirm.effectAdvance', { advance: i.advance.number }) as string);
    }
    if (i.purchaseOrder) {
      parts.push(this.translate.instant('purchasing.invoicePage.confirm.effectOrder', { order: i.purchaseOrder.number }) as string);
    }
    return parts.length === 1 ? parts[0]! : `${parts.slice(0, -1).join(', ')} y ${parts[parts.length - 1]}`;
  }

  /** UC-PAY-037: "Marcar soporte revisado" for a holder of `supplier_invoice.post`, while the invoice is live. */
  protected canReview(i: SupplierInvoiceResponse): boolean {
    return this.canPost && i.status !== 'ANULADA' && i.status !== 'DESCARTADA';
  }

  protected kilobytes(bytes: number): string {
    return formatQuantity(Math.max(1, Math.round(bytes / 1024)) * 1000);
  }

  /** UC-PAY-037: the support marked reviewed, once, by another person than the recorder. */
  protected async reviewSupport(i: SupplierInvoiceResponse): Promise<void> {
    const done = await firstValueFrom(
      this.confirm.confirm({
        title: 'purchasing.invoicePage.support.confirm.title',
        message: 'purchasing.invoicePage.support.confirm.message',
        params: { number: i.number },
        confirmLabel: 'purchasing.invoicePage.support.confirm.confirm',
        icon: 'fact_check',
        action: () =>
          firstValueFrom(this.api.reviewSupplierInvoiceSupport({ path: { id: i.id }, header: { 'If-Match': `"${i.version}"` } }))
      })
    );
    if (done) this.toast.success('purchasing.invoicePage.support.done');
    await this.reload();
  }

  /** A label of the area, or the raw code when it has none. */
  protected label(key: string, raw: string): string {
    const full = `purchasing.${key}`;
    const text = this.translate.instant(full) as string;
    return text === full ? raw : text;
  }

  private t(key: string, params?: Record<string, unknown>): string {
    return this.translate.instant(`purchasing.${key}`, params) as string;
  }
}
