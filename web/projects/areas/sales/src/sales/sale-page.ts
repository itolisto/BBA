import { DOCUMENT } from '@angular/common';
import { ChangeDetectionStrategy, Component, ElementRef, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { MatDialog } from '@angular/material/dialog';
import { Router, RouterLink } from '@angular/router';
import type { CustomerRefundResponse, SaleDimensionRef, SaleNoteResponse, SaleResponse } from '@bba/api';
import { OrgApi } from '@bba/api/org';
import { SalApi } from '@bba/api/sal';
import { type ApiError, IdempotencyKey, OriginNav, SessionStore, toApiError } from '@bba/core';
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
  dialogSize,
  formatDate,
  formatInstant,
  formatMoney,
  formatQuantity,
  todayInGuatemala
} from '@bba/ui';
import { reconciledVoidLink } from '@bba/widgets';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { type Observable, firstValueFrom, map } from 'rxjs';
import { RECEIPT_TONE } from '../receipt-rules';
import { REFUND_TONE } from '../refund-rules';
import { SALE_NOTE_TONE, noteBlockOf, noteDeadline, pageNoteLines, pageNoteOf, standingNoteNumbers, voidBody } from '../sale-note-rules';
import {
  FEL_TONE,
  VOID_REASON_LENGTH,
  balanceCuts,
  collectable,
  dteOf,
  listsRefunds,
  owesAgain,
  paidByCollections,
  voidOffer,
  voidable
} from '../sale-rules';
import { SaleTicketComponent, type TicketIssuer } from './sale-ticket';
import { type VoidSaleDialogData, VoidSaleDialogComponent, type VoidSaleOptions } from './void-sale-dialog';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; sale: SaleResponse };

/** The sale's refunds as read for its card; `more` when they do not fit one page. */
interface SaleRefunds {
  readonly items: readonly CustomerRefundResponse[];
  readonly more: boolean;
}

const NO_REFUNDS: SaleRefunds = { items: [], more: false };

/**
 * A sale's page (UC-SAL-002): its FEL state with the note of each state, the DTE (authorisation, series, number, certification date),
 * the sale's data (customer and receiver, dates, condition and where a cash sale was received, branch and dimensions, IVA), its
 * entries (links for who holds `journal.read`) and, once reversed, the reversals; the lines with discount, base, IVA and, for who
 * holds `stock_cost.read`, the cost; the totals, the balance and the due date. "Anular venta" (UC-SAL-004) for who holds `sale.void`
 * (or `sale.void_till`, only on the till's cash sales `coveredByTill` names, V344:R-74a) while the sale is certified and today is
 * within its cancellation window: a confirmation with a required reason that sends the
 * version on screen as `If-Match` and the sale's `Idempotency-Key`; the API decides, and a refusal is said in the dialog. When the
 * void puts units back (`voidReturnsGoods`) the confirmation is `VoidSaleDialogComponent`, which also asks what happened to the
 * goods (UC-SAL-004 E23); the data of a voided or voiding sale shows the answer.
 * 7b-2: the balance is the total less the posted receipts, "Pagada" at 0; for who holds `receipt.read` the section "Cobros" lists
 * the receipts applied to the sale (links to UC-SAL-008); "Registrar cobro" for `receipt.create` on a certified credit sale with a
 * balance opens UC-SAL-009 with the customer and this sale filled; "Anular venta" is disabled, with the reason said beside it, while a
 * posted receipt applies (UC-SAL-004 E6), read from the balance so it holds for who cannot see the receipts.
 * Slice 15b stage 6 (D9): "Imprimir ticket" prints the sale's ticket (`bba-sale-ticket`) through the browser, as a quote prints;
 * while the ticket is shown the screen is `.no-print` and the ticket `.print-only`, its heading the company's legal name and NIT read
 * once on the first print; the ticket leaves the page when the print dialog closes.
 * A sale to the consumer final takes no note (V344:R-74): who may request one or void says so, with the date it can still be voided
 * and who does it, or only that the term ended.
 * BR-SAL-050: "Por devolver al cliente" while `refundOwed` is above 0, with "Preparar reembolso" (UC-SAL-063). For who holds
 * `customer_refund.read`, a credit sale's card "Reembolsos de la factura" lists its refunds (UC-SAL-060), also once nothing is owed.
 * V344 N-110: with the permission, a note button or "Anular venta" that is not available stays, disabled, with one reason in words
 * under the header (`pageNoteOf`, `voidOffer`); an annulled sale shows none, its state says it. "Saldo" says what lowered it.
 */
@Component({
  selector: 'bba-sale-page',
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
    SaleTicketComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  // The ticket leaves the page once the print dialog closes, so the screen prints as itself again (Ctrl+P).
  host: { '(window:afterprint)': 'afterPrint()' },
  template: `
    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'sales.page.loading' | translate" />
      }
      @case ('error') {
        <bba-page-header [title]="'sales.list.title' | translate" [back]="backTarget" />
        <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
      }
      @default {
        @if (sale(); as s) {
          <div class="screen" [class.no-print]="ticketShown()">
            <bba-page-header
              [title]="s.number"
              [subtitle]="'sales.page.subtitle' | translate: { receiver: s.receiver.name, date: date(s.saleDate) }"
              [back]="backTarget"
            >
              <div meta class="tags">
                <bba-status-tag data-testid="sale-status" [tone]="tone()" [label]="label('felStatus.' + s.felStatus, s.felStatus)" />
                @if (s.kind === 'ANTICIPO') {
                  <!-- Slice 14f (UC-SAL-002, A18): a customer's advance with its own invoice. -->
                  <bba-status-tag data-testid="sale-kind" tone="info" [label]="'sales.page.advanceTag' | translate" />
                }
                @if (paid()) {
                  <bba-status-tag data-testid="sale-paid" tone="info" [label]="'sales.paid' | translate" />
                }
              </div>
              <div actions class="header-actions">
                <bba-button
                  variant="outlined"
                  icon="print"
                  data-testid="print-ticket"
                  [label]="'sales.ticket.print' | translate"
                  [disabled]="printing()"
                  (clicked)="printTicket()"
                />
                @if (canCollect && collectableNow()) {
                  <bba-button
                    variant="filled"
                    icon="paid"
                    data-testid="collect-sale"
                    [label]="'sales.page.collect' | translate"
                    (clicked)="collect(s)"
                  />
                }
                @if (creditButton().state !== 'hidden') {
                  <bba-button
                    variant="outlined"
                    icon="swap_horiz"
                    data-testid="create-credit-note"
                    [label]="'sales.page.creditNote' | translate"
                    [disabled]="creditButton().state !== 'ready'"
                    (clicked)="creditNote(s)"
                  />
                }
                @if (debitButton().state !== 'hidden') {
                  <bba-button
                    variant="outlined"
                    icon="receipt"
                    data-testid="create-debit-note"
                    [label]="'sales.page.debitNote' | translate"
                    [disabled]="debitButton().state !== 'ready'"
                    (clicked)="debitNote(s)"
                  />
                }
                @if (offer() !== 'none') {
                  <bba-button
                    variant="outlined"
                    tone="warn"
                    icon="block"
                    data-testid="void-sale"
                    [label]="'sales.page.void' | translate"
                    [disabled]="offer() !== 'ready'"
                    (clicked)="voidSale(s)"
                  />
                }
              </div>
            </bba-page-header>
            <!-- V344 N-110: why an action is disabled, in words under the header; one reason each, the most final first. -->
            @for (line of noteLines(); track line.testid) {
              <div class="note" [attr.data-testid]="line.testid">
                <bba-reason [text]="line.text" [params]="line.params" [tone]="line.tone" />
              </div>
            }
            @if (voiding()) {
              <div class="note" data-testid="actions-blocked"><bba-reason text="sales.page.voiding" /></div>
            }
            @switch (offer()) {
              @case ('window') {
                <div class="note" data-testid="window-closed">
                  <bba-reason
                    [text]="creditRoute() ? 'sales.page.windowClosed' : 'sales.page.windowClosedNoNote'"
                    [params]="{ date: date(s.voidableUntil!) }"
                  />
                </div>
              }
              @case ('issuer') {
                <!-- UC-SAL-004 E15 (BR-APR-007): the issuer cannot void it; said in words beside the action (UX-1). -->
                <div class="note" data-testid="void-barred"><bba-reason text="sales.page.voidBarred" /></div>
              }
              @case ('uncertified') {
                <div class="note" data-testid="void-blocked"><bba-reason text="sales.page.voidUncertified" /></div>
              }
              @case ('notes') {
                <div class="note" data-testid="void-blocked">
                  <bba-reason text="sales.page.voidNotes" [params]="{ numbers: standingNotes().join(', ') }" />
                </div>
              }
              @case ('withheld') {
                <!-- UC-SAL-004 E6: a receipt withheld its IVA; the reason is said in words, never only in a tooltip. -->
                <div class="note" data-testid="void-blocked"><bba-reason text="sales.page.voidWithheld" /></div>
              }
              @case ('abono') {
                <div class="note" data-testid="void-blocked"><bba-reason text="sales.page.voidAbono" /></div>
              }
            }
            @if (s.quote; as quote) {
              <!-- 15a (UC-SAL-003 A13): the quote the sale converted. -->
              <p class="text-secondary note" data-testid="sale-quote">
                {{ 'sales.page.fromQuote' | translate }}
                <a class="mono" data-testid="sale-quote-link" [routerLink]="['/ventas/cotizaciones', quote.id]" [state]="origin.from()">{{
                  quote.number
                }}</a>
              </p>
            }

            @switch (s.felStatus) {
              @case ('PENDIENTE') {
                <bba-banner tone="warning" data-testid="state-note">{{ 'sales.page.note.PENDIENTE' | translate }}</bba-banner>
              }
              @case ('RECHAZADO') {
                <bba-banner tone="danger" data-testid="state-note">{{
                  'sales.page.note.RECHAZADO' | translate: { code: s.fel.rejectCode ?? '—' }
                }}</bba-banner>
              }
              @case ('ANULACION_PENDIENTE') {
                <bba-banner tone="warning" data-testid="state-note">{{
                  'sales.page.note.ANULACION_PENDIENTE' | translate: { reason: s.voidReason ?? '' }
                }}</bba-banner>
              }
              @case ('ANULADO') {
                <bba-banner tone="info" data-testid="state-note">{{
                  'sales.page.note.ANULADO'
                    | translate: { date: instant(s.voidedAt), name: s.voidedBy?.name ?? '—', reason: s.voidReason ?? '' }
                }}</bba-banner>
                @if (owing()) {
                  <!-- UC-SAL-009 A9 (BR-SAL-050): a voided sale whose refunded cheque was returned. -->
                  <bba-banner tone="warning" data-testid="voided-owes">{{
                    'sales.page.voidedOwes' | translate: { amount: money(s.balance) }
                  }}</bba-banner>
                }
              }
              @case ('CERTIFICADO') {
                @if (s.fel.cancelRefusalCode) {
                  <bba-banner tone="warning" data-testid="refusal-note">{{
                    (isFinalConsumer(s) ? 'sales.page.finalConsumer.cancelRefused' : 'sales.page.note.cancelRefused')
                      | translate: { code: s.fel.cancelRefusalCode }
                  }}</bba-banner>
                }
                @if (isFinalConsumer(s)) {
                  <!-- V344:R-74: no note for the consumer final; the void, its date and who does it, or only that the term ended. -->
                  @if (explainsFinalConsumer && s.voidableUntil) {
                    <div class="note" data-testid="final-consumer">
                      <bba-reason
                        [text]="voidableNow() ? 'sales.page.finalConsumer.noNote' : 'sales.page.finalConsumer.windowClosed'"
                        [params]="{ date: date(s.voidableUntil) }"
                      />
                    </div>
                  }
                }
              }
            }

            <div class="sections">
              <bba-card [heading]="'sales.page.dte' | translate">
                <bba-key-value data-testid="sale-dte" [items]="dteFacts()" />
              </bba-card>
              <bba-card [heading]="'sales.page.data' | translate">
                <bba-key-value data-testid="sale-data" [items]="data()" />
                @if (canCustomers) {
                  <a
                    class="link customer-link"
                    data-testid="customer-link"
                    [routerLink]="['/socios/clientes', s.customer.id]"
                    [state]="origin.from()"
                    >{{ 'sales.page.openCustomer' | translate: { code: s.customer.code } }}</a
                  >
                }
                @if (s.cashSession && canSession()) {
                  <a
                    class="link customer-link"
                    data-testid="session-link"
                    [routerLink]="['/ventas/caja', s.cashSession.id]"
                    [state]="origin.from()"
                    >{{ 'sales.page.openSession' | translate: { number: s.cashSession.number } }}</a
                  >
                }
              </bba-card>
              <bba-card [heading]="'sales.page.accounting' | translate">
                <dl class="facts">
                  <div>
                    <dt class="text-caption">{{ 'sales.sale.entry' | translate }}</dt>
                    <dd>
                      @if (canJournal) {
                        <a
                          class="mono link"
                          data-testid="entry-link"
                          [routerLink]="['/contabilidad/partidas', s.entry.id]"
                          [state]="origin.from()"
                          [queryParams]="returnTo('entry-link')"
                          >{{ s.entry.number }}</a
                        >
                      } @else {
                        <span class="mono" data-testid="entry-number">{{ s.entry.number }}</span>
                      }
                      <span class="text-secondary"> · {{ label('entryStatus.' + s.entry.status, s.entry.status) }}</span>
                    </dd>
                  </div>
                  @if (s.costEntry; as cost) {
                    <div>
                      <dt class="text-caption">{{ 'sales.sale.costEntry' | translate }}</dt>
                      <dd>
                        @if (canJournal) {
                          <a
                            class="mono link"
                            data-testid="cost-entry-link"
                            [routerLink]="['/contabilidad/partidas', cost.id]"
                            [state]="origin.from()"
                            [queryParams]="returnTo('cost-entry-link')"
                            >{{ cost.number }}</a
                          >
                        } @else {
                          <span class="mono" data-testid="cost-entry-number">{{ cost.number }}</span>
                        }
                        <span class="text-secondary"> · {{ label('entryStatus.' + cost.status, cost.status) }}</span>
                      </dd>
                    </div>
                  }
                  @for (reversal of reversals(); track reversal.id) {
                    <div>
                      <dt class="text-caption">{{ 'sales.page.' + reversal.kind | translate }}</dt>
                      <dd>
                        @if (canJournal) {
                          <a
                            class="mono link"
                            data-testid="reversal-link"
                            [routerLink]="['/contabilidad/partidas', reversal.id]"
                            [state]="origin.from()"
                            [queryParams]="returnTo('reversal-link')"
                            >{{ reversal.number }}</a
                          >
                        } @else {
                          <span class="mono" data-testid="reversal-number">{{ reversal.number }}</span>
                        }
                      </dd>
                    </div>
                  }
                  <div>
                    <dt class="text-caption">{{ 'sales.sale.total' | translate }}</dt>
                    <dd class="amount" data-testid="sale-total">Q {{ money(s.total) }}</dd>
                  </div>
                  @if (s.kind === 'ANTICIPO' && s.advanceBalance !== null && s.advanceBalance !== undefined) {
                    <div>
                      <dt class="text-caption">{{ 'sales.page.advanceBalance' | translate }}</dt>
                      <dd class="amount" data-testid="advance-balance">Q {{ money(s.advanceBalance) }}</dd>
                    </div>
                  }
                  @if (s.refundOwed > 0) {
                    <!-- UC-SAL-060, UC-SAL-063 (BR-SAL-050): what is owed back to the customer on this sale. -->
                    <div>
                      <dt class="text-caption">{{ 'sales.page.refundOwed' | translate }}</dt>
                      <dd class="amount" data-testid="refund-owed">Q {{ money(s.refundOwed) }}</dd>
                      @if (canPrepareRefund) {
                        <dd>
                          <a
                            class="link"
                            data-testid="prepare-refund-link"
                            routerLink="/ventas/reembolsos/nuevo"
                            [queryParams]="{ venta: s.id }"
                            [state]="origin.from()"
                            >{{ 'sales.page.prepareRefund' | translate }}</a
                          >
                        </dd>
                      }
                    </div>
                  }
                  @if (s.condition === 'CREDITO') {
                    <div>
                      <dt class="text-caption">{{ 'sales.sale.balance' | translate }}</dt>
                      <dd class="amount" data-testid="sale-balance">
                        Q {{ money(s.balance) }}
                        @if (paid()) {
                          <span class="text-secondary paid-word"> · {{ 'sales.paid' | translate }}</span>
                        }
                      </dd>
                      @if (cutSources()) {
                        <dd class="text-secondary text-caption" data-testid="balance-cuts">
                          {{ 'sales.page.lowered' | translate: { sources: cutSources() } }}
                        </dd>
                      }
                    </div>
                    <div>
                      <dt class="text-caption">{{ 'sales.sale.dueDate' | translate }}</dt>
                      <dd data-testid="due-date">{{ date(s.dueDate) }}</dd>
                    </div>
                  }
                </dl>
              </bba-card>
            </div>

            @if (notes().length > 0) {
              <!-- Slice 15d (UC-SAL-035): the sale's notes, each linking to its page. -->
              <bba-card data-testid="sale-notes" [heading]="'sales.page.notes' | translate">
                <bba-table [label]="'sales.page.notes' | translate">
                  <thead>
                    <tr>
                      <th scope="col">{{ 'sales.saleNote.number' | translate }}</th>
                      <th scope="col" class="hide-xs">{{ 'sales.saleNote.type' | translate }}</th>
                      <th scope="col">{{ 'sales.saleNote.status' | translate }}</th>
                      <th scope="col" class="num">{{ 'sales.saleNote.total' | translate }}</th>
                    </tr>
                  </thead>
                  <tbody>
                    @for (note of notes(); track note.id) {
                      <tr [attr.data-number]="note.number">
                        <th scope="row" class="cell-nowrap">
                          <a
                            class="mono link"
                            data-testid="sale-note-link"
                            [routerLink]="['/ventas/notas-de-credito-y-debito', note.id]"
                            [state]="origin.from()"
                            >{{ note.number }}</a
                          >
                        </th>
                        <td class="hide-xs">{{ label('saleNoteType.' + note.type, note.type) }}</td>
                        <td>
                          <bba-status-tag [tone]="noteTone(note.status)" [label]="label('saleNoteStatus.' + note.status, note.status)" />
                        </td>
                        <td class="num cell-nowrap">{{ money(note.total) }}</td>
                      </tr>
                    }
                  </tbody>
                </bba-table>
              </bba-card>
            }

            @if (refunds().items.length > 0) {
              <!-- UC-SAL-060: the sale's refunds, each linking to its page; they stay listed once nothing is owed. -->
              <bba-card data-testid="sale-refunds" [heading]="'sales.page.refunds' | translate">
                <bba-table [label]="'sales.page.refunds' | translate">
                  <thead>
                    <tr>
                      <th scope="col">{{ 'sales.customerRefunds.number' | translate }}</th>
                      <th scope="col" class="hide-xs">{{ 'sales.customerRefunds.date' | translate }}</th>
                      <th scope="col" class="hide-xs">{{ 'sales.customerRefunds.method' | translate }}</th>
                      <th scope="col" class="num">{{ 'sales.customerRefunds.amount' | translate }}</th>
                      <th scope="col">{{ 'sales.customerRefunds.status' | translate }}</th>
                    </tr>
                  </thead>
                  <tbody>
                    @for (refund of refunds().items; track refund.id) {
                      <tr [attr.data-number]="refund.number">
                        <th scope="row" class="cell-nowrap">
                          <a
                            class="mono link"
                            data-testid="sale-refund-link"
                            [routerLink]="['/ventas/reembolsos', refund.id]"
                            [state]="origin.from()"
                            >{{ refund.number }}</a
                          >
                        </th>
                        <td class="cell-nowrap hide-xs">{{ date(refund.refundDate) }}</td>
                        <td class="hide-xs">{{ label('customerRefundMethod.' + refund.method, refund.method) }}</td>
                        <td class="num cell-nowrap" data-testid="sale-refund-amount">{{ money(refund.amount) }}</td>
                        <td>
                          <bba-status-tag
                            data-testid="sale-refund-status"
                            [tone]="refundTone(refund.status)"
                            [label]="label('customerRefundStatus.' + refund.status, refund.status)"
                          />
                        </td>
                      </tr>
                    }
                  </tbody>
                </bba-table>
                @if (refunds().more) {
                  <a
                    class="link all-refunds"
                    data-testid="sale-refunds-link"
                    routerLink="/ventas/reembolsos"
                    [queryParams]="{ venta: s.id }"
                    [state]="origin.from()"
                    >{{ 'sales.page.saleRefunds' | translate }}</a
                  >
                }
              </bba-card>
            }

            @if (s.receipts; as receipts) {
              <!-- 7b-2: the receipts applied to the sale, for who holds receipt.read (the API sends null otherwise). -->
              <bba-card data-testid="sale-receipts" [heading]="'sales.page.receipts' | translate">
                @if (receipts.length === 0) {
                  <p class="text-secondary note" data-testid="no-receipts">{{ 'sales.page.noReceipts' | translate }}</p>
                } @else {
                  <bba-table [label]="'sales.page.receiptsCaption' | translate">
                    <thead>
                      <tr>
                        <th scope="col">{{ 'sales.receipt.number' | translate }}</th>
                        <th scope="col" class="hide-xs">{{ 'sales.receipt.date' | translate }}</th>
                        <th scope="col" class="hide-xs">{{ 'sales.receipt.form' | translate }}</th>
                        <th scope="col" class="hide-xs">{{ 'sales.receipt.reference' | translate }}</th>
                        <th scope="col" class="num">{{ 'sales.receipt.applied' | translate }}</th>
                        <th scope="col">{{ 'sales.receipt.status' | translate }}</th>
                      </tr>
                    </thead>
                    <tbody>
                      @for (receipt of receipts; track receipt.id) {
                        <tr [attr.data-number]="receipt.number">
                          <th scope="row" class="cell-nowrap receipt">
                            <a
                              class="mono link"
                              data-testid="receipt-link"
                              [routerLink]="['/ventas/cobros', receipt.id]"
                              [state]="origin.from()"
                              >{{ receipt.number }}</a
                            >
                          </th>
                          <td class="cell-nowrap hide-xs">{{ date(receipt.receiptDate) }}</td>
                          <td class="hide-xs">{{ label('receiptForm.' + receipt.form, receipt.form) }}</td>
                          <td class="mono hide-xs">{{ receipt.reference ?? '—' }}</td>
                          <td class="num cell-nowrap" data-testid="receipt-amount">{{ money(receipt.amount) }}</td>
                          <td>
                            <bba-status-tag
                              data-testid="receipt-status"
                              [tone]="receiptTone(receipt.status)"
                              [label]="label('receiptStatus.' + receipt.status, receipt.status)"
                            />
                          </td>
                        </tr>
                      }
                    </tbody>
                  </bba-table>
                }
              </bba-card>
            }

            @if (s.kind === 'ANTICIPO' || (s.advanceApplications ?? []).length > 0) {
              <!--
                Slice 14f (UC-SAL-002): a sale's "Anticipos aplicados", each advance with its amount, base and IVA; an advance's sales
                that apply it, each with its status (a voided one no longer takes its balance).
              -->
              <bba-card
                data-testid="sale-advance-applications"
                [heading]="(s.kind === 'ANTICIPO' ? 'sales.page.advanceAppliedBy' : 'sales.page.advancesApplied') | translate"
              >
                @if ((s.advanceApplications ?? []).length === 0) {
                  <p class="text-secondary note" data-testid="no-advance-applications">
                    {{ 'sales.page.noAdvanceApplications' | translate }}
                  </p>
                } @else {
                  <bba-table [label]="(s.kind === 'ANTICIPO' ? 'sales.page.advanceAppliedBy' : 'sales.page.advancesApplied') | translate">
                    <thead>
                      <tr>
                        <th scope="col">{{ 'sales.page.applicationNumber' | translate }}</th>
                        <th scope="col" class="hide-xs">{{ 'sales.page.applicationDate' | translate }}</th>
                        <th scope="col" class="hide-xs">{{ 'sales.page.applicationStatus' | translate }}</th>
                        <th scope="col" class="num">{{ 'sales.page.applicationAmount' | translate }}</th>
                        <th scope="col" class="num hide-xs">{{ 'sales.page.applicationBase' | translate }}</th>
                        <th scope="col" class="num hide-xs">{{ 'sales.page.applicationVat' | translate }}</th>
                      </tr>
                    </thead>
                    <tbody>
                      @for (application of s.advanceApplications ?? []; track application.saleId) {
                        <tr [attr.data-number]="application.number">
                          <th scope="row" class="cell-nowrap receipt">
                            <a
                              class="mono link"
                              data-testid="application-link"
                              [routerLink]="['/ventas', application.saleId]"
                              [state]="origin.from()"
                              >{{ application.number }}</a
                            >
                          </th>
                          <td class="cell-nowrap hide-xs">{{ date(application.saleDate) }}</td>
                          <td class="hide-xs">{{ label('saleStatus.' + application.status, application.status) }}</td>
                          <td class="num cell-nowrap" data-testid="application-amount">{{ money(application.amount) }}</td>
                          <td class="num cell-nowrap hide-xs" data-testid="application-base">{{ money(application.base) }}</td>
                          <td class="num cell-nowrap hide-xs" data-testid="application-vat">{{ money(application.vat) }}</td>
                        </tr>
                      }
                    </tbody>
                  </bba-table>
                }
              </bba-card>
            }

            <bba-card [heading]="'sales.page.lines' | translate">
              <bba-table data-testid="sale-lines" [label]="'sales.page.lines' | translate">
                <thead>
                  <tr>
                    <th scope="col" class="num">{{ 'sales.line.no' | translate }}</th>
                    <th scope="col" class="item">{{ 'sales.line.product' | translate }}</th>
                    <th scope="col" class="num">{{ 'sales.line.quantity' | translate }}</th>
                    <th scope="col" class="num">{{ 'sales.line.unitPrice' | translate }}</th>
                    <th scope="col" class="num">{{ 'sales.line.amount' | translate }}</th>
                    <th scope="col" class="num">{{ 'sales.line.discount' | translate }}</th>
                    @if (showAdvanceShare()) {
                      <th scope="col" class="num">{{ 'sales.line.advanceShare' | translate }}</th>
                    }
                    <th scope="col" class="num">{{ 'sales.line.base' | translate }}</th>
                    <th scope="col" class="num">{{ 'sales.line.vat' | translate }}</th>
                    @if (showCost()) {
                      <th scope="col" class="num">{{ 'sales.line.cost' | translate }}</th>
                    }
                  </tr>
                </thead>
                <tbody>
                  @for (line of s.lines ?? []; track line.lineNo) {
                    <tr [attr.data-line]="line.lineNo">
                      <td class="num">{{ line.lineNo }}</td>
                      <th scope="row" class="item">
                        @if (line.product; as product) {
                          <span class="mono">{{ product.code }}</span> {{ product.name }}
                          @if (product.kind === 'SERVICIO') {
                            <bba-status-tag class="kind" tone="info" [label]="'sales.line.service' | translate" />
                          }
                        } @else if (line.fixedAsset; as asset) {
                          <span class="mono" data-testid="line-asset-code">{{ asset.code }}</span> {{ asset.description }}
                          <bba-status-tag class="kind" tone="info" [label]="'sales.line.fixedAsset' | translate" />
                        }
                        @if (line.description) {
                          <span class="description text-secondary">{{ line.description }}</span>
                        }
                        @if (line.unitPrice !== line.listPrice) {
                          <span class="description text-secondary text-caption" data-testid="list-price">{{
                            'sales.line.listPrice' | translate: { price: money(line.listPrice) }
                          }}</span>
                        }
                        @if (line.priceAuthorization; as authorized) {
                          <span class="description text-secondary text-caption" data-testid="price-authorization">{{
                            'sales.page.authorizedBy'
                              | translate
                                : {
                                    name: authorized.cosigner.name ?? '—',
                                    reason: authorized.reason,
                                    when: instant(authorized.authorizedAt)
                                  }
                          }}</span>
                        }
                      </th>
                      <td class="num cell-nowrap">{{ quantity(line.quantity) }} {{ line.product?.unit ?? '' }}</td>
                      <td class="num cell-nowrap">{{ money(line.unitPrice) }}</td>
                      <td class="num cell-nowrap" data-testid="line-amount">{{ money(line.amount) }}</td>
                      <td class="num cell-nowrap" data-testid="line-discount">{{ money(line.discount) }}</td>
                      @if (showAdvanceShare()) {
                        <td class="num cell-nowrap" data-testid="line-advance-share">{{ money(line.advanceShare) }}</td>
                      }
                      <td class="num cell-nowrap" data-testid="line-base">{{ money(line.base) }}</td>
                      <td class="num cell-nowrap" data-testid="line-vat">{{ money(line.vat) }}</td>
                      @if (showCost()) {
                        <td class="num cell-nowrap" data-testid="line-cost">
                          {{ line.cost === null || line.cost === undefined ? '—' : money(line.cost) }}
                        </td>
                      }
                    </tr>
                  }
                </tbody>
              </bba-table>
              <dl class="totals" data-testid="sale-totals">
                <div>
                  <dt>{{ 'sales.totals.subtotal' | translate }}</dt>
                  <dd data-testid="total-subtotal">Q {{ money(s.subtotal) }}</dd>
                </div>
                <div>
                  <dt>
                    {{
                      s.discountKind === 'SEGMENT' && s.discountSegment
                        ? ('sales.totals.discountSegment.' + s.discountSegment | translate: { rate: rateBp(s.segmentRate) })
                        : s.discountKind === 'ASSOCIATE'
                          ? ('sales.totals.discountAssociate' | translate: { rate: rateBp(s.associateRate) })
                          : ('sales.totals.discount' | translate)
                    }}
                  </dt>
                  <dd data-testid="total-discount">Q {{ money(s.discount) }}</dd>
                </div>
                @if (s.discountAuthorization; as authorized) {
                  <div>
                    <dt class="text-secondary text-caption">{{ 'sales.page.discountAuthorization' | translate }}</dt>
                    <dd class="text-secondary text-caption" data-testid="discount-authorization">
                      {{
                        'sales.page.authorizedBy'
                          | translate
                            : { name: authorized.cosigner.name ?? '—', reason: authorized.reason, when: instant(authorized.authorizedAt) }
                      }}
                    </dd>
                  </div>
                }
                <div>
                  <dt>{{ 'sales.totals.base' | translate }}</dt>
                  <dd data-testid="total-base">Q {{ money(s.base) }}</dd>
                </div>
                <div class="sub">
                  <dt>{{ 'sales.totals.goods' | translate }}</dt>
                  <dd data-testid="total-goods">Q {{ money(s.goodsBase) }}</dd>
                </div>
                <div class="sub">
                  <dt>{{ 'sales.totals.services' | translate }}</dt>
                  <dd data-testid="total-services">Q {{ money(s.servicesBase) }}</dd>
                </div>
                <div>
                  <dt>{{ (s.vatExempt ? 'sales.totals.vatExempt' : 'sales.totals.vat') | translate: { rate: rate(s.vatRate) } }}</dt>
                  <dd data-testid="total-vat">Q {{ money(s.vat) }}</dd>
                </div>
                @if (s.advanceApplied > 0) {
                  <div>
                    <dt>{{ 'sales.totals.advanceApplied' | translate }}</dt>
                    <dd data-testid="total-advance-applied">− Q {{ money(s.advanceApplied) }}</dd>
                  </div>
                }
                <div class="grand">
                  <dt>{{ 'sales.totals.total' | translate }}</dt>
                  <dd data-testid="total-total">Q {{ money(s.total) }}</dd>
                </div>
              </dl>
            </bba-card>

            <p class="text-secondary text-caption trail" data-testid="trail">
              {{ 'sales.page.trail' | translate: { name: s.issuedBy.name ?? '—', created: instant(s.createdAt) } }}
              @if (s.voidRequestedAt) {
                {{ 'sales.page.voidTrail' | translate: { name: s.voidRequestedBy?.name ?? '—', when: instant(s.voidRequestedAt) } }}
              }
            </p>
          </div>
          @if (ticketShown()) {
            <bba-sale-ticket [sale]="s" [issuer]="issuer()" />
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
    .screen {
      display: contents;
    }
    .tags {
      display: flex;
      flex-wrap: wrap;
      gap: var(--space-1);
    }
    .receipt {
      font-weight: var(--font-weight-regular);
    }
    .paid-word {
      font-weight: var(--font-weight-regular);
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
    .customer-link {
      display: inline-block;
      margin-top: var(--space-3);
    }
    .all-refunds {
      display: inline-block;
      margin-top: var(--space-3);
    }
    .item {
      min-width: 14rem;
    }
    tbody .item {
      font-weight: var(--font-weight-regular);
    }
    .kind {
      display: inline-block;
      margin-left: var(--space-1);
    }
    .description {
      display: block;
    }
    .totals {
      display: grid;
      grid-template-columns: minmax(0, 1fr) auto;
      row-gap: var(--space-1);
      max-width: 24rem;
      margin: var(--space-4) 0 0 auto;
      @include bp.down(xs) {
        max-width: none;
      }
    }
    .totals div {
      display: contents;
    }
    .totals dt {
      color: var(--text-secondary);
    }
    .totals dd {
      padding-left: var(--space-4);
      text-align: right;
      font-variant-numeric: tabular-nums;
      color: var(--text-primary);
    }
    .totals .sub dt {
      padding-left: var(--space-4);
      font-size: var(--font-size-caption);
    }
    .totals .sub dd {
      font-size: var(--font-size-caption);
      color: var(--text-secondary);
    }
    .totals .grand dt,
    .totals .grand dd {
      font-weight: var(--font-weight-semibold);
      color: var(--text-primary);
      border-top: 2px solid var(--text-primary);
      padding-top: var(--space-1);
    }
    .trail,
    .note {
      margin: 0;
    }
  `
})
export class SalePage {
  readonly id = input.required<string>();
  /** `?foco=<testid>`, set by the way back from an entry (UC-SAL-002 A4): the link that opened it takes the focus once the page has loaded. */
  readonly foco = input<string | undefined>();

  private readonly api = inject(SalApi);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly dialog = inject(MatDialog);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  private readonly router = inject(Router);
  private readonly session = inject(SessionStore);
  private readonly org = inject(OrgApi);
  private readonly document = inject(DOCUMENT);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);
  private readonly origin = inject(OriginNav);
  /** UX-2: "Volver a <the page that opened the sale>" (the list with its filters, a cash session, the aging's list), else the sales list. Read once. */
  protected readonly backTarget = this.origin.back({ url: '/ventas', label: this.translate.instant('sales.list.title') as string });

  protected readonly canVoid = this.session.can('sale.void');
  protected readonly canJournal = this.session.can('journal.read');
  protected readonly canCustomers = this.session.can('customer.read');
  protected readonly canCollect = this.session.can('receipt.create');
  protected readonly canRefunds = this.session.can('customer_refund.read');
  /** UC-SAL-063: preparing also chooses a bank account, so it needs `bank.read`. */
  protected readonly canPrepareRefund = this.session.can('customer_refund.prepare') && this.session.can('bank.read');
  protected readonly canNote = this.session.can('sale_note.create');
  /** `sale.void_till` (V344:R-74a): "Anular venta" on the till's cash sales to the consumer final of an open cash session. */
  private readonly canVoidTill = this.session.can('sale.void_till');
  /** Who is told why a sale to the consumer final takes no note and how it is corrected. */
  protected readonly explainsFinalConsumer = this.canNote || this.canVoid || this.canVoidTill;
  /** Slice 15d: the sale's fiscal notes (UC-SAL-035), read after the sale; a failure leaves the section out. */
  protected readonly notes = signal<readonly SaleNoteResponse[]>([]);
  /** UC-SAL-060: read after the sale, for a credit sale and `customer_refund.read`; a failure leaves the card out. */
  protected readonly refunds = signal<SaleRefunds>(NO_REFUNDS);
  protected readonly load = signal<Load>({ state: 'loading' });
  /** The ticket's heading (slice 15b stage 6): the company's name in the system until its profile is read on the first print. */
  private readonly company = signal<TicketIssuer | null>(null);
  protected readonly issuer = computed<TicketIssuer>(() => this.company() ?? { name: this.session.me()?.tenant?.name ?? '', nit: null });
  /** The `Idempotency-Key` of this sale's void: one per intention, renewed once it succeeds or the page turns to another sale. */
  private readonly voidKey = new IdempotencyKey();
  protected readonly printing = signal(false);
  /** The ticket is in the page from "Imprimir ticket" until the print dialog closes (`afterprint`). */
  protected readonly ticketShown = signal(false);
  protected readonly sale = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.sale : null;
  });
  protected readonly tone = computed(() => {
    const s = this.sale();
    return s ? (FEL_TONE[s.felStatus] ?? 'neutral') : 'neutral';
  });
  protected readonly voidableNow = computed(() => {
    const s = this.sale();
    return !!s && voidable(s, todayInGuatemala());
  });
  /** 7b-2: "Pagada" (a live credit sale collected in full). */
  protected readonly paid = computed(() => {
    const s = this.sale();
    return !!s && paidByCollections(s);
  });
  /** What lowered the balance, in words ("cobros, notas de crédito"), or "" when nothing shows it. */
  protected readonly cutSources = computed(() => {
    const s = this.sale();
    return s
      ? balanceCuts(s, this.notes())
          .map((cut) => this.t(`page.loweredBy.${cut}`))
          .join(', ')
      : '';
  });
  /** V344 N-110: the two note buttons, hidden, offered or disabled with a reason (`pageNoteOf`). */
  protected readonly creditButton = computed(() => this.noteButton('NCV'));
  protected readonly debitButton = computed(() => this.noteButton('NDV'));
  protected readonly noteLines = computed(() => {
    const s = this.sale();
    if (!s) return [];
    return pageNoteLines(this.creditButton(), this.debitButton()).map(({ what, reason }) => ({
      testid: reason === 'LATE' ? 'note-late' : { credit: 'credit-note-blocked', debit: 'debit-note-blocked', both: 'notes-blocked' }[what],
      text: `sales.page.noteReason.${reason}`,
      params: { what: this.t(`page.noteWhat.${what}`), date: formatDate(noteDeadline(s.saleDate)) },
      tone: reason === 'LATE' ? ('warning' as const) : ('default' as const)
    }));
  });
  /** A cancellation waits for the certifier: said once for every action the person sees. */
  protected readonly voiding = computed(
    () =>
      this.offer() === 'voiding' ||
      [this.creditButton(), this.debitButton()].some((note) => note.state === 'blocked' && note.block === 'VOIDING')
  );
  protected readonly standingNotes = computed(() => standingNoteNumbers(this.notes()));
  /** Past its term, whether a credit note is still the route (never advised on a sale that takes none). */
  protected readonly creditRoute = computed(() => {
    const s = this.sale();
    return !!s && noteBlockOf(s, 'NCV') === null;
  });
  /** 7d: the session's page opens for `cash.read`, or for its own cashier (the sale's issuer) with `cash.operate`. */
  protected readonly canSession = computed(() => this.session.can('cash.read') || (this.session.can('cash.operate') && this.issuedByMe()));
  protected readonly issuedByMe = computed(() => {
    const me = this.session.me()?.user.id ?? null;
    return me !== null && this.sale()?.createdBy === me;
  });
  /** "Anular venta": hidden, offered, or disabled with its reason (`voidOffer`). */
  protected readonly offer = computed(() => {
    const s = this.sale();
    if (!s) return 'none';
    const voider = { all: this.canVoid, till: this.canVoidTill, userId: this.session.me()?.user.id ?? null };
    return voidOffer(s, voider, todayInGuatemala(), this.standingNotes().length > 0);
  });
  protected readonly owing = computed(() => {
    const s = this.sale();
    return !!s && owesAgain(s);
  });
  /** UC-SAL-002 (7b-2): "Registrar cobro" on a certified credit sale with a balance, or a voided one that owes again. */
  protected readonly collectableNow = computed(() => {
    const s = this.sale();
    return !!s && collectable(s);
  });
  /** The cost column only when the API sends a cost (`stock_cost.read`) on some line. */
  protected readonly showCost = computed(() => (this.sale()?.lines ?? []).some((line) => line.cost !== null && line.cost !== undefined));
  /** Slice 14f (A19): the lines' advance share, only on a sale that applies advances. */
  protected readonly showAdvanceShare = computed(() => (this.sale()?.advanceApplied ?? 0) > 0);
  protected readonly reversals = computed(() => {
    const s = this.sale();
    if (!s) return [];
    return [
      ...(s.reversal ? [{ ...s.reversal, kind: 'reversal' }] : []),
      ...(s.costReversal ? [{ ...s.costReversal, kind: 'costReversal' }] : [])
    ];
  });

  protected readonly dteFacts = computed<KeyValueItem[]>(() => {
    const s = this.sale()!;
    return [
      { label: this.t('dte.type'), value: 'FACT', mono: true },
      { label: this.t('dte.uuid'), value: s.fel.uuid ?? null, mono: true },
      { label: this.t('dte.series'), value: s.fel.series ?? null, mono: true },
      { label: this.t('dte.number'), value: s.fel.number ?? null, mono: true },
      { label: this.t('dte.certifiedAt'), value: s.fel.certifiedAt ? formatInstant(s.fel.certifiedAt) : null },
      ...(s.fel.rejectCode ? [{ label: this.t('dte.rejectCode'), value: s.fel.rejectCode, mono: true }] : []),
      ...(s.fel.cancelledAt ? [{ label: this.t('dte.cancelledAt'), value: formatInstant(s.fel.cancelledAt) }] : []),
      ...(s.voidableUntil ? [{ label: this.t('dte.voidableUntil'), value: formatDate(s.voidableUntil) }] : [])
    ];
  });

  protected readonly data = computed<KeyValueItem[]>(() => {
    const s = this.sale()!;
    const ref = (value: SaleDimensionRef | null | undefined) =>
      value ? `${value.code} ${value.name}${value.active ? '' : ` (${this.t('page.inactive')})`}` : null;
    return [
      // Slice 14f (UC-SAL-002): "Venta" or "Anticipo".
      { label: this.t('page.kind'), value: this.label(`kind.${s.kind}`, s.kind) },
      { label: this.t('sale.customer'), value: `${s.customer.code} ${s.customer.legalName}` },
      { label: this.t('sale.receiver'), value: `${s.receiver.name} · ${s.receiver.idKind === 'CUI' ? 'CUI' : 'NIT'} ${s.receiver.nit}` },
      { label: this.t('sale.date'), value: formatDate(s.saleDate) },
      { label: this.t('sale.stockDate'), value: formatDate(s.stockDate) },
      { label: this.t('sale.condition'), value: this.label(`condition.${s.condition}`, s.condition) },
      ...(s.receivedIn
        ? [
            {
              label: this.t('sale.receivedIn'),
              // Without bank.read the API names no account (UC-SAL-002): the kind alone.
              value: s.receivedIn.bankAccount
                ? `${s.receivedIn.bankAccount.name} · ${s.receivedIn.bankAccount.bankName}`
                : this.t(`receivedIn.${s.receivedIn.kind}`)
            }
          ]
        : []),
      // Slice 15b stage 3 (BR-POS-012): a mixed sale's two parts.
      ...(s.receivedIn?.cashAmount !== null && s.receivedIn?.cashAmount !== undefined
        ? [
            { label: this.t('sale.cashPart'), value: `Q ${formatMoney(s.receivedIn.cashAmount)}` },
            { label: this.t('sale.cardPart'), value: `Q ${formatMoney(s.receivedIn.cardAmount ?? 0)}` }
          ]
        : []),
      // 7d (UC-SAL-002, TC-POS-002-07): the cash session that counts a sale in "Caja" or by card, the cash tendered and the change.
      ...(s.cashSession ? [{ label: this.t('sale.cashSession'), value: s.cashSession.number, mono: true }] : []),
      ...(s.cashTendered !== null && s.cashTendered !== undefined
        ? [
            { label: this.t('sale.cashTendered'), value: `Q ${formatMoney(s.cashTendered)}` },
            { label: this.t('sale.change'), value: s.change === null || s.change === undefined ? null : `Q ${formatMoney(s.change)}` }
          ]
        : []),
      // Slice 15b (BR-POS-011): the card voucher's authorisation or the transfer's reference.
      ...(s.paymentReference ? [{ label: this.t('sale.paymentReference'), value: s.paymentReference, mono: true }] : []),
      { label: this.t('sale.branch'), value: ref(s.branch) },
      { label: this.t('sale.costCenter'), value: ref(s.costCenter) },
      { label: this.t('sale.businessLine'), value: ref(s.businessLine) },
      { label: this.t('sale.project'), value: ref(s.project) },
      // Slice 21b (BR-BIL-012): the service contract the sale names, from batch billing or typed on "Nueva factura".
      ...(s.contract ? [{ label: this.t('sale.contract'), value: s.contract.reference, mono: true }] : []),
      // UC-SAL-004 E23: what a voided or voiding sale's request said of the goods.
      ...(s.goodsOutcome
        ? [{ label: this.t('saleNote.goodsOutcome'), value: this.label(`goodsOutcome.${s.goodsOutcome}`, s.goodsOutcome) }]
        : []),
      ...(s.goodsReference ? [{ label: this.t('saleNote.goodsReference'), value: s.goodsReference, mono: true }] : []),
      {
        label: this.t('sale.vat'),
        value: s.vatExempt
          ? this.t('page.vatExempt', { document: s.exemptionDocument ?? '—' })
          : this.t('page.vatRate', { rate: this.rate(s.vatRate) })
      },
      { label: this.t('sale.currency'), value: s.currency },
      { label: this.t('sale.notes'), value: s.notes ?? null }
    ];
  });

  constructor() {
    effect(() => {
      this.id();
      this.voidKey.renew();
      untracked(() => void this.reload());
    });
  }

  protected date(iso: string): string {
    return formatDate(iso);
  }

  /** The ticket leaves the page when the print dialog closes, and the focus goes back to "Imprimir ticket" (UC-SAL-002 A3). */
  protected afterPrint(): void {
    this.ticketShown.set(false);
    this.focus('print-ticket');
  }

  /** Back from an entry: the link that opened it takes the focus, and the parameter goes so a reload does not repeat it. */
  private focusReturned(): void {
    const target = this.foco();
    if (!target) return;
    void this.router.navigate([], { queryParams: { foco: null }, queryParamsHandling: 'merge', replaceUrl: true });
    this.focus(target);
  }

  /** Focuses the control under `data-testid` [testid] after the next render: a link, or the button inside a `bba-button`. */
  private focus(testid: string): void {
    setTimeout(() => {
      const element = this.host.nativeElement.querySelector<HTMLElement>(`[data-testid="${testid}"]`);
      (element?.matches('a, button') ? element : element?.querySelector<HTMLElement>('button'))?.focus();
    });
  }

  /** "Imprimir ticket" (D9): the legal name and NIT read once (a refusal keeps the name in the system), then the browser's print. */
  protected async printTicket(): Promise<void> {
    if (this.printing()) return;
    this.printing.set(true);
    try {
      if (!this.company()) {
        try {
          const company = await firstValueFrom(this.org.getCompany());
          this.company.set({ name: company.legalName ?? this.issuer().name, nit: company.nit ?? null });
        } catch {
          // The heading keeps the company's name in the system.
        }
      }
      this.ticketShown.set(true);
      // The ticket and the heading just read are on paper after the next task.
      await new Promise((resolve) => setTimeout(resolve));
      this.document.defaultView?.print();
    } finally {
      this.printing.set(false);
      this.focus('print-ticket');
    }
  }

  protected instant(iso: string | null | undefined): string {
    return iso ? formatInstant(iso) : '';
  }

  /** A rate in basis points as "5" or "7.5" (percent), the associate's (BR-SAL-024). */
  protected rateBp(bp: number | null | undefined): string {
    return bp === null || bp === undefined ? '—' : formatQuantity(bp * 10);
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  protected quantity(thousandths: number): string {
    return formatQuantity(thousandths);
  }

  /** Basis points as a percentage (1200 → "12"). */
  protected rate(bp: number): string {
    return formatQuantity(bp * 10);
  }

  /** The sale's own address with the link to give the focus back to, for an entry's "Regresar al comprobante" (UC-JRN-003 A2). */
  protected returnTo(focus: string): { volver: string } {
    return { volver: `/ventas/${this.id()}?foco=${focus}` };
  }

  protected receiptTone(status: keyof typeof RECEIPT_TONE) {
    return RECEIPT_TONE[status] ?? 'neutral';
  }

  /** UC-SAL-009 A1: the receipt page with the customer chosen and this sale's balance filled. */
  protected collect(s: SaleResponse): void {
    void this.router.navigate(['/ventas/cobros/nuevo'], {
      queryParams: { cliente: s.customer.id, venta: s.id },
      state: this.origin.from()
    });
  }

  /** UC-SAL-036: the credit note's request form with this sale chosen. */
  protected creditNote(s: SaleResponse): void {
    void this.router.navigate(['/ventas/notas-de-credito-y-debito/nueva'], { queryParams: { venta: s.id }, state: this.origin.from() });
  }

  /** UC-SAL-037: the debit note's request form with this sale chosen. */
  protected debitNote(s: SaleResponse): void {
    void this.router.navigate(['/ventas/notas-de-credito-y-debito/nueva-debito'], {
      queryParams: { venta: s.id },
      state: this.origin.from()
    });
  }

  private noteButton(type: SaleNoteResponse['type']) {
    const s = this.sale();
    return s ? pageNoteOf(s, type, this.canNote, todayInGuatemala()) : ({ state: 'hidden' } as const);
  }

  protected isFinalConsumer(s: SaleResponse): boolean {
    return s.receiver.idKind === 'CF';
  }

  protected refundTone(status: CustomerRefundResponse['status']) {
    return REFUND_TONE[status] ?? 'neutral';
  }

  protected noteTone(status: SaleNoteResponse['status']) {
    return SALE_NOTE_TONE[status] ?? 'neutral';
  }

  protected async reload(): Promise<void> {
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    // Read with the sale, so no button shows before the notes that bar it; a failure leaves them out and the API decides.
    const notes = firstValueFrom(this.api.listSaleNotes({ query: { saleId: this.id(), sort: 'noteDate', page: 1, size: 50 } })).then(
      (answer) => answer.items,
      () => []
    );
    try {
      const sale = await firstValueFrom(this.api.getSale({ path: { id: this.id() } }));
      const refunds = await this.readRefunds(sale);
      this.notes.set(await notes);
      this.refunds.set(refunds);
      this.load.set({ state: 'ready', sale });
      this.focusReturned();
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  private async readRefunds(sale: SaleResponse): Promise<SaleRefunds> {
    if (!listsRefunds(sale, this.canRefunds)) return NO_REFUNDS;
    return firstValueFrom(this.api.listCustomerRefunds({ query: { saleId: sale.id, sort: 'refundDate', page: 1, size: 50 } })).then(
      (answer) => ({ items: answer.items, more: answer.page.hasNext }),
      () => NO_REFUNDS
    );
  }

  /**
   * UC-SAL-004: the DTE is cancelled at SAT through the certifier, then the entries are reversed and the stock comes back; the sale
   * stays as annulled. One key for this sale's void, kept after a failure, a second confirmation included.
   */
  protected async voidSale(s: SaleResponse): Promise<void> {
    // UC-SAL-004 A7: what was collected on it is owed to the customer once it is voided.
    const owed = s.voidWouldOwe ?? 0;
    const options: VoidSaleOptions = {
      title: 'sales.page.confirm.title',
      // The stock comes back for every PRODUCTO line, with or without a cost entry (a cost of 0 posts none, BR-SAL-015).
      message: s.costEntry
        ? 'sales.page.confirm.messageCost'
        : s.assetSale
          ? 'sales.page.confirm.messageAsset'
          : (s.lines ?? []).some((line) => line.product?.kind === 'PRODUCTO')
            ? 'sales.page.confirm.messageStock'
            : 'sales.page.confirm.message',
      warning: owed > 0 ? 'sales.page.confirm.warningOwed' : 'sales.page.confirm.warning',
      params: {
        amount: formatMoney(owed),
        number: s.number,
        dte: dteOf(s) ?? '—',
        entry: s.entry.number,
        cost: s.costEntry?.number ?? '',
        until: s.voidableUntil ? formatDate(s.voidableUntil) : '—'
      },
      confirmLabel: 'sales.page.confirm.confirm',
      icon: 'block',
      reason: { label: 'sales.page.confirm.reason', maxLength: VOID_REASON_LENGTH },
      // 10a (BR-TRE-013): a void refused because its entry is reconciled in a closed month links to that month's reconciliation.
      errorLink: reconciledVoidLink(this.session.can('bank.read')),
      // E6 says why in `reason`; the same code without it (a debit note with a receipt) keeps its general text.
      errorKey: (error) => (error.code === 'SAL_HAS_COLLECTIONS' && error.params['reason'] ? 'sales.page.hasCollectionsRefusal' : null),
      errorParams: (error) => ({
        ...error.params,
        ...(typeof error.params['until'] === 'string' ? { until: formatDate(error.params['until'] as string) } : {})
      }),
      action: async (reason, goods) => {
        try {
          await firstValueFrom(
            this.api.voidSale(
              { path: { id: s.id }, header: { 'If-Match': `"${s.version}"`, 'Idempotency-Key': this.voidKey.current() } },
              voidBody(reason, goods)
            )
          );
        } catch (error) {
          // A refused cancellation committed the void's first step under this key (E12): the key's stored answer is that step's
          // (`ANULACION_PENDIENTE`, E11), so a second confirmation must be a new request, never its replay.
          // write-lock-ignore: this refusal comes after the server stored the key with the first step (E12), so it is spent
          if (toApiError(error).code === 'SAL_FEL_CANCEL_REFUSED') this.voidKey.renew();
          throw error;
        }
      },
      refresh: () => this.reload()
    };
    const done = await firstValueFrom(
      // V344:N-103b: a void that puts units back also asks what happened to them, in its own dialog.
      s.voidReturnsGoods
        ? this.openGoodsVoid(s, options)
        : this.confirm.confirm({ ...options, tone: 'warn', action: (reason) => options.action(reason), refresh: options.refresh })
    );
    // A refusal was said in the dialog (a 412, a refused cancellation, a closed period): the page shows what is stored now, and the
    // notice follows the sale as it is now, not the answer, which may be a replay of the void's first step.
    if (done) this.voidKey.renew();
    else await this.reload();
    const now = this.sale();
    if (!done || !now) return;
    if (now.felStatus === 'ANULADO') this.toast.success('sales.page.voidedToast', { number: now.number });
    else if (now.felStatus === 'ANULACION_PENDIENTE') this.toast.success('sales.page.voidPendingToast', { number: now.number });
  }

  private openGoodsVoid(sale: SaleResponse, options: VoidSaleOptions): Observable<boolean> {
    // As the confirmation does: asked on a navy-workspace screen, the dialog wears the navy look (dialogs.md).
    const look = this.document.querySelector('.navy-workspace, .navy-dialog') ? 'navy' : 'default';
    return this.dialog
      .open<VoidSaleDialogComponent, VoidSaleDialogData, boolean>(VoidSaleDialogComponent, {
        ...dialogSize('md', { look }),
        data: { sale, options }
      })
      .afterClosed()
      .pipe(map((answer) => answer === true));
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
