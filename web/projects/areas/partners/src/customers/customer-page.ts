import { ChangeDetectionStrategy, Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { MatDialog } from '@angular/material/dialog';
import { Router, RouterLink } from '@angular/router';
import type {
  ContractLineView,
  CustomerAccountRef,
  CustomerContractView,
  ReceiptResponse,
  CustomerDimensionRef,
  CustomerResponse,
  RoundView,
  SaleResponse,
  SystemAccountResponse
} from '@bba/api';
import { CliApi } from '@bba/api/cli';
import { CoaApi } from '@bba/api/coa';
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
  StepperComponent,
  type StepperStep,
  TableComponent,
  ToastService,
  type StatusTone,
  dialogSize,
  formatDate,
  formatInstant,
  formatMoney,
  formatQuantity,
  todayInGuatemala
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { ROUND_TONE, barredReason, peopleOf } from '../suppliers/supplier-rules';
import { ContractLinesDialog, type ContractLinesDialogData } from './contract-lines-dialog';
import { ContractRateDialog, type ContractRateDialogData } from './contract-rate-dialog';
import { ContractsDialog, type ContractsDialogData } from './contracts-dialog';
import { CustomerDialog, type CustomerDialogData } from './customer-dialog';
import {
  ACCOUNT_ROLES,
  STATUS_TONE,
  actionsOf,
  currentRound,
  missingQualifications,
  owedBack,
  rejectionOf,
  timelineOf
} from './customer-rules';
import { StopDialog, type StopDialogData } from './stop-dialog';
import { CustomerValidateDialog, type ValidateDialogData } from './validate-dialog';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; customer: CustomerResponse };
type Sales = { state: 'loading' } | { state: 'error' } | { state: 'ready'; items: SaleResponse[]; more: boolean };
type Receipts = { state: 'loading' } | { state: 'error' } | { state: 'ready'; items: ReceiptResponse[] };

/** The receipts' tones of components.md, "Status tone table" (Receipt). */
const RECEIPT_TONE: Readonly<Record<ReceiptResponse['status'], StatusTone>> = {
  CONTABILIZADO: 'success',
  ANULADO: 'neutral',
  DEVUELTO: 'warning'
};

/** The FEL states' tones of components.md, "Status tone table" (Sale invoice). */
const FEL_TONE: Readonly<Record<SaleResponse['felStatus'], StatusTone>> = {
  PENDIENTE: 'warning',
  CERTIFICADO: 'success',
  RECHAZADO: 'danger',
  ANULACION_PENDIENTE: 'warning',
  ANULADO: 'neutral'
};

/** The customer's latest sales, and from 7b-2 its latest receipts, on its page (UC-CLI-002 A3). */
const LATEST_SALES = 10;
const LATEST_RECEIPTS = 10;
type Step = 'VALIDATE' | 'APPROVE' | 'REJECT';

const REASON_LENGTH = 500;

/**
 * A customer's page (UC-CLI-002), parallel to the supplier's: its data in the dialog's five sections, the account each role uses
 * (its own, the company's system account, or "No aplica" for the IVA debit of an exempt customer), its approval rounds (each a
 * `bba-stepper`, the newest first), and the actions its status allows to whoever holds the permission (UC-CLI-004..009). An action
 * segregation of duties bars the user from is shown disabled with the reason (BR-APR-002); the API decides. Every action sends the
 * version on screen as `If-Match`. The consumer final has no history ("Creado con la empresa") and only "Editar" (BR-CLI-007).
 * 7b-1 (UC-CLI-002 A3): when the API sends the receivables (`sale.read`), the section "Ventas y cuentas por cobrar" with "Saldo CxC",
 * "Disponible" (a credit customer) and its latest 10 sales, each a link to its page; "Facturar" for `sale.create` on an ACTIVO
 * customer opens the issue page with it chosen. Both are routes of the sales area, never its code. 7b-2: a sale's "Saldo" is net of
 * its receipts, "Pagada" at 0; "Registrar cobro" for `receipt.create` while the customer owes, in any status (BR-SAL-017), and
 * "Antigüedad" (the aging filtered by the customer); for `receipt.read` its latest 10 receipts and "Ver todos los cobros".
 */
@Component({
  selector: 'bba-customer-page',
  // V231's navy workspace (ADR-0024, 1i): the Cuentas por cobrar workspace, as the suppliers'.
  host: { class: 'navy-workspace' },
  imports: [
    RouterLink,
    PageHeaderComponent,
    ButtonComponent,
    CardComponent,
    KeyValueComponent,
    BannerComponent,
    StatusTagComponent,
    StepperComponent,
    ReasonComponent,
    TableComponent,
    SpinnerComponent,
    ErrorStateComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'partners.customers.page.loading' | translate" />
      }
      @case ('error') {
        <bba-page-header [title]="'partners.customers.list.title' | translate" [back]="backTo" />
        <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
      }
      @default {
        @if (customer(); as c) {
          <bba-page-header [title]="c.legalName" [subtitle]="c.code + (c.idKind === 'CUI' ? ' · CUI ' : ' · NIT ') + c.nit" [back]="backTo">
            <div meta>
              <bba-status-tag data-testid="customer-status" [tone]="statusTone()" [label]="'partners.status.' + c.status | translate" />
              @if (c.finalConsumer) {
                <bba-status-tag data-testid="final-consumer" tone="info" [label]="'partners.customers.finalConsumer' | translate" />
              }
            </div>
          </bba-page-header>

          @if (c.status === 'RECHAZADO' && rejection()) {
            <bba-banner tone="danger" data-testid="rejection">{{
              'partners.page.rejected' | translate: { reason: rejection() }
            }}</bba-banner>
          }
          @if (c.stopReason && (c.status === 'INACTIVO' || c.status === 'BLOQUEADO')) {
            <bba-banner tone="warning" data-testid="stop-reason">
              {{ 'partners.page.stopped.' + c.status | translate: { date: stoppedOn(), reason: c.stopReason } }}
            </bba-banner>
          }
          @if (c.finalConsumer) {
            <bba-banner tone="info" data-testid="final-consumer-note">{{
              'partners.customers.page.finalConsumerNote' | translate
            }}</bba-banner>
          }

          <div class="actions" data-testid="customer-actions">
            @if (c.status === 'ACTIVO' && can('sale.create')) {
              <bba-button
                variant="filled"
                icon="sell"
                data-testid="invoice-customer"
                [label]="'partners.customers.invoice' | translate"
                (clicked)="invoice()"
              />
            }
            @if (can('customer.update')) {
              <bba-button
                variant="outlined"
                icon="edit"
                data-testid="edit"
                [label]="(c.status === 'RECHAZADO' ? 'partners.page.resubmit' : 'partners.page.edit') | translate"
                [disabled]="acting.running()"
                (clicked)="edit()"
              />
            }
            @if (actions().validate && can('customer.review')) {
              <bba-button
                variant="filled"
                icon="fact_check"
                data-testid="validate"
                [label]="'partners.page.validate' | translate"
                [disabled]="acting.running() || !!barred('VALIDATE') || missing().length > 0"
                (clicked)="validate()"
              />
            }
            @if (actions().approve && can('customer.approve')) {
              <bba-button
                variant="filled"
                icon="verified"
                data-testid="approve"
                [label]="'partners.page.approve' | translate"
                [disabled]="acting.running() || !!barred('APPROVE') || missing().length > 0"
                (clicked)="approve()"
              />
            }
            @if (actions().reject && can(c.status === 'PENDIENTE_VALIDACION' ? 'customer.review' : 'customer.approve')) {
              <bba-button
                variant="outlined"
                tone="warn"
                icon="close"
                data-testid="reject"
                [label]="'partners.page.reject' | translate"
                [disabled]="acting.running() || !!barred('REJECT')"
                (clicked)="reject()"
              />
            }
            @if (actions().stop && can('customer.block')) {
              <bba-button
                variant="outlined"
                tone="warn"
                icon="block"
                data-testid="stop"
                [label]="'partners.page.deactivate' | translate"
                [disabled]="acting.running()"
                (clicked)="stop()"
              />
            }
            @if (actions().reactivate && can('customer.block')) {
              <bba-button
                variant="outlined"
                icon="restart_alt"
                data-testid="reactivate"
                [label]="'partners.page.reactivate' | translate"
                [disabled]="acting.running()"
                (clicked)="reactivate()"
              />
            }
          </div>
          <!-- UX-1: why Validar / Aprobar is disabled, beside them: segregation of duties first, then what is missing. -->
          <bba-reason data-testid="barred" [text]="barredNote() ?? decisionReason()" />
          @if ((actions().validate || actions().approve) && missing().length > 0) {
            <bba-banner tone="info" data-testid="missing">
              <strong>{{ 'partners.page.missingTitle' | translate }}:</strong>
              @for (item of missing(); track item; let last = $last) {
                {{ 'partners.customers.missing.' + item | translate }}{{ last ? '.' : ',' }}
              }
              @if (can('customer.update')) {
                <bba-button
                  variant="text"
                  icon="edit"
                  data-testid="missing-edit"
                  [label]="'partners.page.edit' | translate"
                  [disabled]="acting.running()"
                  (clicked)="edit()"
                />
              }
            </bba-banner>
          }

          <div class="sections">
            <bba-card [heading]="'partners.page.general' | translate">
              <bba-key-value data-testid="general" [items]="general()" />
            </bba-card>
            <bba-card [heading]="'partners.page.fiscal' | translate">
              <bba-key-value data-testid="fiscal" [items]="fiscal()" />
            </bba-card>
            <bba-card [heading]="'partners.page.accounting' | translate">
              <bba-key-value data-testid="accounts" [items]="accounting()" />
            </bba-card>
            <bba-card [heading]="'partners.customers.sections.credit' | translate">
              <bba-key-value data-testid="credit" [items]="credit()" />
            </bba-card>
            <bba-card [heading]="'partners.customers.sections.dimensions' | translate">
              <bba-key-value data-testid="dimensions" [items]="dimensions()" />
            </bba-card>
          </div>

          @if (c.receivablesBalance !== null && c.receivablesBalance !== undefined) {
            <bba-card data-testid="customer-sales" [heading]="'partners.customers.sales.title' | translate">
              <dl class="facts">
                <div>
                  <dt class="text-caption">{{ 'partners.customers.sales.balance' | translate }}</dt>
                  <dd class="amount" data-testid="receivables-balance">Q {{ money(c.receivablesBalance) }}</dd>
                </div>
                @if (owedBack(c); as owed) {
                  <!-- BR-SAL-050: owed back on its sales, apart from the balance; the link is a route of the sales area. -->
                  <div>
                    <dt class="text-caption">{{ 'partners.customers.sales.refundsOwed' | translate }}</dt>
                    <dd class="amount" data-testid="refunds-owed">Q {{ money(owed) }}</dd>
                    @if (can('customer_refund.read')) {
                      <dd>
                        <a
                          class="link"
                          data-testid="customer-refunds-link"
                          routerLink="/ventas/reembolsos"
                          [queryParams]="{ vista: 'porReembolsar', cliente: c.id }"
                          [state]="origin.from()"
                          >{{ 'partners.customers.sales.refunds' | translate }}</a
                        >
                      </dd>
                    }
                  </div>
                }
                @if (c.creditEnabled) {
                  <div>
                    <dt class="text-caption">{{ 'partners.customers.sales.available' | translate }}</dt>
                    <dd class="amount" data-testid="receivables-available">Q {{ money(availableCredit(c)) }}</dd>
                  </div>
                  <div>
                    <dt class="text-caption">{{ 'partners.customers.fields.creditLimit' | translate }}</dt>
                    <dd class="amount">Q {{ money(c.creditLimit) }}</dd>
                  </div>
                }
              </dl>
              @if (can('receipt.create') || can('sale.read')) {
                <!-- 7b-2 (UC-CLI-002 A3): routes of the sales area, never its code. -->
                <div class="section-actions">
                  @if (can('receipt.create') && c.receivablesBalance > 0) {
                    <bba-button
                      variant="outlined"
                      icon="paid"
                      data-testid="collect-customer"
                      [label]="'partners.customers.sales.collect' | translate"
                      (clicked)="collect()"
                    />
                  }
                  @if (can('sale.read')) {
                    <a
                      class="link"
                      data-testid="customer-aging"
                      [routerLink]="['/ventas/cuentas-por-cobrar']"
                      [queryParams]="{ cliente: c.id }"
                      [state]="origin.from()"
                      >{{ 'partners.customers.sales.aging' | translate }}</a
                    >
                  }
                  @if (can('sale.read') && can('receipt.read')) {
                    <!-- UC-SAL-025: the customer's statement of account, a route of the sales area. -->
                    <a
                      class="link"
                      data-testid="customer-statement"
                      [routerLink]="['/ventas/estado-de-cuenta']"
                      [queryParams]="{ cliente: c.id }"
                      [state]="origin.from()"
                      >{{ 'partners.customers.sales.statement' | translate }}</a
                    >
                  }
                </div>
              }
              @if (can('sale.read')) {
                @switch (sales().state) {
                  @case ('loading') {
                    <p class="text-secondary none">{{ 'partners.customers.sales.loading' | translate }}</p>
                  }
                  @case ('error') {
                    <p class="text-secondary none" data-testid="sales-error">{{ 'partners.customers.sales.error' | translate }}</p>
                  }
                  @default {
                    @if ($any(sales()).items.length === 0) {
                      <p class="text-secondary none" data-testid="no-sales">{{ 'partners.customers.sales.none' | translate }}</p>
                    } @else {
                      <bba-table data-testid="latest-sales" [label]="'partners.customers.sales.latest' | translate">
                        <thead>
                          <tr>
                            <th scope="col">{{ 'partners.customers.sales.number' | translate }}</th>
                            <th scope="col" class="hide-xs">{{ 'partners.customers.sales.date' | translate }}</th>
                            <th scope="col" class="hide-xs">{{ 'partners.customers.sales.condition' | translate }}</th>
                            <th scope="col" class="num">{{ 'partners.customers.sales.total' | translate }}</th>
                            <th scope="col" class="num hide-xs">{{ 'partners.customers.sales.saleBalance' | translate }}</th>
                            <th scope="col">{{ 'partners.customers.sales.felStatus' | translate }}</th>
                          </tr>
                        </thead>
                        <tbody>
                          @for (sale of $any(sales()).items; track sale.id) {
                            <tr [attr.data-number]="sale.number">
                              <th scope="row" class="cell-nowrap">
                                <a class="mono link" data-testid="sale-link" [routerLink]="['/ventas', sale.id]" [state]="origin.from()">{{
                                  sale.number
                                }}</a>
                              </th>
                              <td class="cell-nowrap hide-xs">{{ date(sale.saleDate) }}</td>
                              <td class="hide-xs">{{ label('customers.sales.conditionValue.' + sale.condition, sale.condition) }}</td>
                              <td class="num cell-nowrap">{{ money(sale.total) }}</td>
                              <td class="num cell-nowrap hide-xs" data-testid="sale-balance">{{ money(sale.balance) }}</td>
                              <td>
                                <div class="tags">
                                  <bba-status-tag
                                    [tone]="felTone(sale.felStatus)"
                                    [label]="label('customers.sales.fel.' + sale.felStatus, sale.felStatus)"
                                  />
                                  @if (paid(sale)) {
                                    <bba-status-tag
                                      data-testid="sale-paid"
                                      tone="info"
                                      [label]="'partners.customers.sales.paid' | translate"
                                    />
                                  }
                                </div>
                              </td>
                            </tr>
                          }
                        </tbody>
                      </bba-table>
                    }
                    <a class="link all-sales" data-testid="all-sales" [routerLink]="['/ventas']" [queryParams]="{ cliente: c.id }">{{
                      'partners.customers.sales.all' | translate
                    }}</a>
                  }
                }
              }
              @if (can('receipt.read')) {
                <h3 class="text-card-heading receipts-heading">{{ 'partners.customers.receipts.title' | translate }}</h3>
                @switch (receipts().state) {
                  @case ('loading') {
                    <p class="text-secondary none">{{ 'partners.customers.receipts.loading' | translate }}</p>
                  }
                  @case ('error') {
                    <p class="text-secondary none" data-testid="receipts-error">{{ 'partners.customers.receipts.error' | translate }}</p>
                  }
                  @default {
                    @if ($any(receipts()).items.length === 0) {
                      <p class="text-secondary none" data-testid="no-receipts">{{ 'partners.customers.receipts.none' | translate }}</p>
                    } @else {
                      <bba-table data-testid="latest-receipts" [label]="'partners.customers.receipts.latest' | translate">
                        <thead>
                          <tr>
                            <th scope="col">{{ 'partners.customers.receipts.number' | translate }}</th>
                            <th scope="col" class="hide-xs">{{ 'partners.customers.receipts.date' | translate }}</th>
                            <th scope="col" class="hide-xs">{{ 'partners.customers.receipts.form' | translate }}</th>
                            <th scope="col" class="hide-xs">{{ 'partners.customers.receipts.reference' | translate }}</th>
                            <th scope="col" class="num">{{ 'partners.customers.receipts.amount' | translate }}</th>
                            <th scope="col">{{ 'partners.customers.receipts.status' | translate }}</th>
                          </tr>
                        </thead>
                        <tbody>
                          @for (receipt of $any(receipts()).items; track receipt.id) {
                            <tr [attr.data-number]="receipt.number">
                              <th scope="row" class="cell-nowrap">
                                <a
                                  class="mono link"
                                  data-testid="receipt-link"
                                  [routerLink]="['/ventas/cobros', receipt.id]"
                                  [state]="origin.from()"
                                  >{{ receipt.number }}</a
                                >
                              </th>
                              <td class="cell-nowrap hide-xs">{{ date(receipt.receiptDate) }}</td>
                              <td class="hide-xs">{{ label('customers.receipts.formValue.' + receipt.form, receipt.form) }}</td>
                              <td class="mono hide-xs">{{ receipt.reference ?? '—' }}</td>
                              <td class="num cell-nowrap">{{ money(receipt.amount) }}</td>
                              <td>
                                <bba-status-tag
                                  [tone]="receiptTone(receipt.status)"
                                  [label]="label('customers.receipts.statusValue.' + receipt.status, receipt.status)"
                                />
                              </td>
                            </tr>
                          }
                        </tbody>
                      </bba-table>
                    }
                    <a
                      class="link all-sales"
                      data-testid="all-receipts"
                      [routerLink]="['/ventas/cobros']"
                      [queryParams]="{ cliente: c.id }"
                      [state]="origin.from()"
                      >{{ 'partners.customers.receipts.all' | translate }}</a
                    >
                  }
                }
              }
            </bba-card>
          }

          @if (c.segment === 'INSTITUCIONAL' || (c.contracts ?? []).length > 0) {
            <bba-card data-testid="contracts" [heading]="'partners.contracts.title' | translate">
              @if (canEditContracts()) {
                <div class="card-actions">
                  <bba-button
                    data-testid="edit-contracts"
                    icon="edit"
                    [label]="'partners.contracts.edit' | translate"
                    [disabled]="acting.running()"
                    (clicked)="editContracts()"
                  />
                </div>
              }
              @if ((c.contracts ?? []).length === 0) {
                <p class="text-secondary none" data-testid="contracts-empty">{{ 'partners.contracts.none' | translate }}</p>
              } @else {
                <bba-table [label]="'partners.contracts.title' | translate">
                  <thead>
                    <tr>
                      <th scope="col">{{ 'partners.contracts.reference' | translate }}</th>
                      <th scope="col">{{ 'partners.contracts.businessLine' | translate }}</th>
                      <th scope="col">{{ 'partners.contracts.unit' | translate }}</th>
                      <th scope="col">{{ 'partners.contracts.validFrom' | translate }}</th>
                      <th scope="col">{{ 'partners.contracts.validTo' | translate }}</th>
                      <th scope="col">{{ 'partners.contracts.frequency' | translate }}</th>
                      <th scope="col">{{ 'partners.contracts.branch' | translate }}</th>
                      <th scope="col">{{ 'partners.contracts.project' | translate }}</th>
                    </tr>
                  </thead>
                  <tbody>
                    @for (contract of c.contracts ?? []; track contract.id) {
                      <tr data-testid="contract" [attr.data-reference]="contract.reference">
                        <th scope="row" class="mono">{{ contract.reference }}</th>
                        <td>
                          {{ contract.businessLine ? contract.businessLine.code + ' · ' + contract.businessLine.name : '—' }}
                        </td>
                        <td>{{ contract.unit }}</td>
                        <td>{{ contract.validFrom ? date(contract.validFrom) : '—' }}</td>
                        <td>
                          {{ contract.validTo ? date(contract.validTo) : '—' }}
                          @if (contract.ended) {
                            <bba-status-tag tone="neutral" [label]="'partners.contracts.ended' | translate" />
                          }
                        </td>
                        <td>{{ contract.frequency ? ('partners.contracts.frequencies.' + contract.frequency | translate) : '—' }}</td>
                        <td>{{ contract.branch ? contract.branch.code + ' · ' + contract.branch.name : '—' }}</td>
                        <td>{{ contract.project ? contract.project.code + ' · ' + contract.project.name : '—' }}</td>
                      </tr>
                    }
                  </tbody>
                </bba-table>
                @for (contract of c.contracts ?? []; track contract.id) {
                  <section class="contract-lines" data-testid="contract-lines" [attr.data-reference]="contract.reference">
                    <div class="lines-head">
                      <h3>{{ 'partners.contracts.lines.title' | translate: { reference: contract.reference } }}</h3>
                      @if (canEditContracts() && !contract.ended) {
                        <bba-button
                          data-testid="edit-lines"
                          icon="edit"
                          [label]="'partners.contracts.lines.edit' | translate"
                          [disabled]="acting.running()"
                          (clicked)="editLines(contract)"
                        />
                      }
                    </div>
                    @if (contract.lines.length === 0) {
                      <p class="text-secondary none">{{ 'partners.contracts.lines.none' | translate }}</p>
                    } @else {
                      <bba-table [label]="'partners.contracts.lines.title' | translate: { reference: contract.reference }">
                        <thead>
                          <tr>
                            <th scope="col" class="num">{{ 'partners.contracts.lines.number' | translate }}</th>
                            <th scope="col">{{ 'partners.contracts.lines.kind' | translate }}</th>
                            <th scope="col">{{ 'partners.contracts.lines.service' | translate }}</th>
                            <th scope="col">{{ 'partners.contracts.lines.schedule' | translate }}</th>
                            <th scope="col" class="num">{{ 'partners.contracts.lines.amount' | translate }}</th>
                            <th scope="col" class="num">{{ 'partners.contracts.lines.rate' | translate }}</th>
                            <th scope="col">
                              <span class="visually-hidden">{{ 'partners.contracts.lines.actions' | translate }}</span>
                            </th>
                          </tr>
                        </thead>
                        <tbody>
                          @for (line of contract.lines; track line.id) {
                            <tr data-testid="contract-line-row" [attr.data-number]="line.number">
                              <th scope="row" class="num mono">{{ line.number }}</th>
                              <td>
                                {{ 'partners.contracts.lines.kinds.' + line.kind | translate }}
                                @if (line.ended) {
                                  <bba-status-tag tone="neutral" [label]="'partners.contracts.ended' | translate" />
                                }
                              </td>
                              <td>
                                <span class="mono">{{ line.product.code }}</span> · {{ line.product.name }}
                                @if (line.description) {
                                  <span class="text-secondary"> — {{ line.description }}</span>
                                }
                              </td>
                              <td>{{ line.schedule ?? '—' }}</td>
                              <td class="num">
                                {{
                                  line.kind === 'PUESTO'
                                    ? ('partners.contracts.lines.hours' | translate: { hours: quantity(line.monthlyHours) })
                                    : quantity(line.quantity)
                                }}
                              </td>
                              <td class="num" data-testid="line-rate">
                                {{ line.rate ? money(line.rate.rate) : '—' }}
                                @if (line.upcoming.length > 0) {
                                  <span class="text-secondary upcoming">
                                    {{
                                      'partners.contracts.lines.upcoming'
                                        | translate: { rate: money(line.upcoming[0].rate), date: date(line.upcoming[0].validFrom) }
                                    }}
                                  </span>
                                }
                              </td>
                              <td>
                                @if (canSetRates() && !line.ended && !contract.ended) {
                                  <bba-button
                                    variant="text"
                                    icon="sell"
                                    data-testid="new-rate"
                                    [label]="'partners.contracts.rates.new' | translate"
                                    [disabled]="acting.running()"
                                    (clicked)="newRate(contract, line)"
                                  />
                                }
                              </td>
                            </tr>
                          }
                        </tbody>
                      </bba-table>
                    }
                  </section>
                }
              }
              @if (c.segment !== 'INSTITUCIONAL') {
                <p class="text-secondary" data-testid="contracts-kept">{{ 'partners.contracts.kept' | translate }}</p>
              }
            </bba-card>
          }

          <bba-card [heading]="'partners.page.history' | translate">
            @if (c.finalConsumer) {
              <p class="text-secondary none" data-testid="history-none">{{ 'partners.customers.page.createdWithCompany' | translate }}</p>
            } @else {
              <ol class="rounds" data-testid="history">
                @for (round of rounds(); track round.number) {
                  <li class="round" [attr.data-round]="round.number">
                    <div class="round-head">
                      <span class="text-card-heading">{{ 'partners.round.title' | translate: { number: round.number } }}</span>
                      <bba-status-tag [tone]="roundTone(round.status)" [label]="'partners.round.status.' + round.status | translate" />
                    </div>
                    <bba-stepper [label]="'partners.round.title' | translate: { number: round.number }" [steps]="round.steps" />
                  </li>
                }
              </ol>
            }
          </bba-card>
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
    [meta] {
      display: flex;
      flex-wrap: wrap;
      gap: var(--space-2);
    }
    .actions {
      display: flex;
      flex-wrap: wrap;
      gap: var(--space-2);
    }
    .none {
      margin: 0;
    }
    .contract-lines {
      margin-top: var(--space-4);
    }
    .lines-head {
      display: flex;
      align-items: center;
      justify-content: space-between;
      gap: var(--space-3);
      margin-bottom: var(--space-2);
    }
    .lines-head h3 {
      margin: 0;
      font-size: var(--font-size-subheading);
      font-weight: var(--font-weight-semibold);
    }
    .upcoming {
      display: block;
      font-size: var(--font-size-small);
    }
    .card-actions {
      display: flex;
      justify-content: flex-end;
      margin-bottom: var(--space-3);
    }
    .sections {
      display: grid;
      grid-template-columns: repeat(auto-fill, minmax(min(22rem, 100%), 1fr));
      gap: var(--space-4);
    }
    .facts {
      display: grid;
      grid-template-columns: repeat(auto-fill, minmax(10rem, 1fr));
      gap: var(--space-3) var(--space-4);
      margin: 0 0 var(--space-4);
    }
    dd {
      margin: 0;
    }
    .amount {
      font-variant-numeric: tabular-nums;
      font-weight: var(--font-weight-semibold);
    }
    .all-sales {
      display: inline-block;
      margin-top: var(--space-3);
    }
    .section-actions {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: var(--space-3);
      margin-bottom: var(--space-4);
    }
    .receipts-heading {
      margin: var(--space-5) 0 var(--space-2);
    }
    .tags {
      display: flex;
      flex-wrap: wrap;
      gap: var(--space-1);
    }
    .rounds {
      list-style: none;
      margin: 0;
      padding: 0;
      display: flex;
      flex-direction: column;
      gap: var(--space-4);
    }
    .round-head {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: var(--space-2);
      margin-bottom: var(--space-2);
    }
  `
})
export class CustomerPage {
  readonly id = input.required<string>();

  private readonly api = inject(CliApi);
  private readonly salesApi = inject(SalApi);
  private readonly coa = inject(CoaApi);
  private readonly dialog = inject(MatDialog);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  private readonly router = inject(Router);
  protected readonly origin = inject(OriginNav);
  private readonly session = inject(SessionStore);
  protected readonly owedBack = owedBack;
  /** UX-2: back to the page the customer was opened from, else the customer list. */
  protected readonly backTo = this.origin.back({
    url: '/socios/clientes',
    label: this.translate.instant('partners.customers.list.title') as string
  });

  protected readonly load = signal<Load>({ state: 'loading' });
  /** A write behind a dialog runs until the page shows what is stored: meanwhile every write of the page waits (GEN-10). */
  protected readonly acting = new ActionLock();
  protected readonly sales = signal<Sales>({ state: 'loading' });
  protected readonly receipts = signal<Receipts>({ state: 'loading' });
  private readonly systemAccounts = signal<SystemAccountResponse[] | null>(null);
  protected readonly customer = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.customer : null;
  });
  protected readonly statusTone = computed(() => STATUS_TONE[this.customer()!.status] ?? 'neutral');
  protected readonly actions = computed(() => actionsOf(this.customer()!));
  /** UC-CLI-015: an institutional customer under review or active, for `customer.update` (E3, E5). */
  protected readonly canEditContracts = computed(() => {
    const c = this.customer()!;
    return (
      this.session.can('customer.update') &&
      c.segment === 'INSTITUCIONAL' &&
      ['PENDIENTE_VALIDACION', 'PENDIENTE_APROBACION', 'ACTIVO'].includes(c.status)
    );
  });
  protected readonly missing = computed(() => missingQualifications(this.customer()!, todayInGuatemala()));
  private readonly people = computed(() => peopleOf(currentRound(this.customer()!)));
  private readonly me = computed(() => this.session.me()?.user.id ?? null);
  protected readonly rejection = computed(() => rejectionOf(this.customer()!));
  /** Why Validar and Aprobar are disabled when segregation of duties is not the cause: what the customer still lacks (UX-1). */
  protected readonly decisionReason = computed(() => {
    const a = this.actions();
    const shown = (a.validate && this.can('customer.review')) || (a.approve && this.can('customer.approve'));
    return shown && this.missing().length > 0 ? 'partners.customers.blockedMissing' : null;
  });
  /** The first reason the user is barred from an action the page shows, said once under the actions. */
  protected readonly barredNote = computed(() => {
    const a = this.actions();
    const steps: Step[] = [];
    if (a.validate && this.can('customer.review')) steps.push('VALIDATE');
    if (a.approve && this.can('customer.approve')) steps.push('APPROVE');
    for (const step of steps) {
      const reason = this.barred(step);
      if (reason) return `partners.customers.barred.${reason}`;
    }
    return null;
  });

  /** Each round, newest first, as its stepper shows it. */
  protected readonly rounds = computed(() =>
    (this.customer()!.rounds ?? []).map((round: RoundView) => ({
      number: round.number,
      status: round.status,
      steps: timelineOf(round).map<StepperStep>((item) => ({
        label: this.t(`timeline.${item.kind}`),
        state: item.state,
        detail: item.occurredAt
          ? this.t('timeline.by', { name: item.actor ?? this.t('round.unknownUser'), when: formatInstant(item.occurredAt) })
          : null,
        note: item.reason ? this.t('round.reason', { reason: item.reason }) : null
      }))
    }))
  );

  protected readonly general = computed<KeyValueItem[]>(() => {
    const c = this.customer()!;
    return [
      { label: this.t('fields.legalName'), value: c.legalName },
      { label: this.t('fields.tradeName'), value: c.tradeName ?? null },
      // T-AR (BR-CLI-013): the segment and, when it has one, the employee code; the NIT or, for a person, the CUI (BR-CLI-002).
      { label: this.t('customers.fields.segment'), value: this.label(`customers.segment.${c.segment}`, c.segment) },
      ...(c.employeeCode ? [{ label: this.t('customers.fields.employeeCode'), value: c.employeeCode, mono: true }] : []),
      { label: this.t(c.idKind === 'CUI' ? 'customers.fields.cui' : 'fields.nit'), value: c.nit, mono: true },
      { label: this.t('fields.contactName'), value: c.contactName ?? null },
      { label: this.t('fields.email'), value: c.email ?? null },
      { label: this.t('fields.phone'), value: c.phone ?? null },
      { label: this.t('fields.address'), value: c.address ?? null }
    ];
  });
  protected readonly credit = computed<KeyValueItem[]>(() => {
    const c = this.customer()!;
    return [
      { label: this.t('customers.fields.creditMode'), value: this.t(`customers.creditMode.${c.creditEnabled ? 'CREDIT' : 'CASH'}`) },
      ...(c.creditEnabled
        ? [
            { label: this.t('customers.fields.creditLimit'), value: `Q ${formatMoney(c.creditLimit)}` },
            { label: this.t('fields.creditDays'), value: String(c.creditDays) }
          ]
        : [])
    ];
  });
  protected readonly fiscal = computed<KeyValueItem[]>(() => {
    const c = this.customer()!;
    return [
      { label: this.t('customers.fields.customerType'), value: this.label(`customers.type.${c.customerType}`, c.customerType) },
      { label: this.t('customers.fields.vatCondition'), value: this.t(`customers.vatMode.${c.vatExempt ? 'EXEMPT' : 'SUBJECT'}`) },
      ...(c.vatExempt
        ? [
            { label: this.t('customers.fields.exemptionDocument'), value: c.exemptionDocument ?? null },
            {
              label: this.t('customers.fields.exemptionValidUntil'),
              value: c.exemptionValidUntil ? formatDate(c.exemptionValidUntil) : null
            }
          ]
        : []),
      // Slice 14f stage 4 (BR-CLI-017): only an agent's receipts carry the IVA it withheld (UC-SAL-009 A6).
      {
        label: this.t('customers.fields.vatWithholdingAgent'),
        value: this.t(c.vatWithholdingAgent ? 'page.yes' : 'page.no')
      },
      { label: this.t('customers.fields.fiscalVerified'), value: this.t(c.fiscalVerified ? 'page.yes' : 'page.no') }
    ];
  });
  protected readonly accounting = computed<KeyValueItem[]>(() => {
    const c = this.customer()!;
    return ACCOUNT_ROLES.map((account) => ({
      label: this.t(`customers.fields.${account.ref}`),
      value:
        account.ref === 'vatDebitAccount' && c.vatExempt
          ? this.t('customers.page.notApplicable')
          : this.account(c[account.ref], account.role)
    }));
  });
  protected readonly dimensions = computed<KeyValueItem[]>(() => {
    const c = this.customer()!;
    const ref = (value: CustomerDimensionRef | null | undefined): string => (value ? `${value.code} ${value.name}` : this.t('page.none'));
    return [
      { label: this.t('customers.fields.defaultBranch'), value: ref(c.defaultBranch) },
      { label: this.t('customers.fields.costCenter'), value: ref(c.costCenter) },
      { label: this.t('customers.fields.businessLine'), value: ref(c.businessLine) },
      { label: this.t('customers.fields.project'), value: ref(c.project) }
    ];
  });

  constructor() {
    effect(() => {
      this.id();
      untracked(() => void this.reload());
    });
    if (this.session.can('account.read')) void this.loadSystemAccounts();
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  protected date(iso: string): string {
    return formatDate(iso);
  }

  protected felTone(status: SaleResponse['felStatus']): StatusTone {
    return FEL_TONE[status] ?? 'neutral';
  }

  protected receiptTone(status: ReceiptResponse['status']): StatusTone {
    return RECEIPT_TONE[status] ?? 'neutral';
  }

  /** "Pagada" (7b-2): a live credit sale collected in full (BR-SAL-017). */
  protected paid(sale: SaleResponse): boolean {
    return sale.status === 'EMITIDA' && sale.condition === 'CREDITO' && sale.balance === 0;
  }

  /** UC-SAL-009 A1 (7b-2): the receipt page with this customer chosen. */
  protected collect(): void {
    void this.origin.open(this.router.createUrlTree(['/ventas/cobros/nuevo'], { queryParams: { cliente: this.id() } }));
  }

  /** A credit customer's limit less its balance, never below 0 (UC-CLI-002 A3). */
  protected availableCredit(c: CustomerResponse): number {
    return Math.max(0, c.creditLimit - (c.receivablesBalance ?? 0));
  }

  /** UC-SAL-003 trigger: the issue page with this customer chosen. */
  protected invoice(): void {
    void this.origin.open(this.router.createUrlTree(['/ventas/nueva'], { queryParams: { cliente: this.id() } }));
  }

  /** The customer's latest sales through UC-SAL-001 (`sale.read`); a failure says so in the section and leaves the rest. */
  private async loadSales(): Promise<void> {
    if (!this.session.can('sale.read')) return;
    try {
      const answer = await firstValueFrom(this.salesApi.listSales({ query: { customerId: this.id(), size: LATEST_SALES } }));
      this.sales.set({ state: 'ready', items: answer.items, more: answer.page.hasNext });
    } catch {
      this.sales.set({ state: 'error' });
    }
  }

  /** The customer's latest receipts through UC-SAL-007 (`receipt.read`, 7b-2); a failure says so in the section. */
  private async loadReceipts(): Promise<void> {
    if (!this.session.can('receipt.read')) return;
    try {
      const answer = await firstValueFrom(this.salesApi.listReceipts({ query: { customerId: this.id(), size: LATEST_RECEIPTS } }));
      this.receipts.set({ state: 'ready', items: answer.items });
    } catch {
      this.receipts.set({ state: 'error' });
    }
  }

  protected can(permission: string): boolean {
    return this.session.can(permission);
  }

  protected barred(step: Step): string | null {
    return barredReason(step, this.me(), this.people());
  }

  protected roundTone(status: keyof typeof ROUND_TONE) {
    return ROUND_TONE[status] ?? 'neutral';
  }

  protected stoppedOn(): string {
    const at = this.customer()?.stoppedAt;
    return at ? formatDate(at.slice(0, 10)) : '';
  }

  protected async reload(): Promise<void> {
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      const customer = await firstValueFrom(this.api.getCustomer({ path: { id: this.id() } }));
      this.load.set({ state: 'ready', customer });
      void this.loadSales();
      void this.loadReceipts();
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  /** UC-CLI-004. */
  protected edit(): Promise<void> {
    return runFromTrigger(this.acting, async () => {
      const customer = this.customer()!;
      const saved = await firstValueFrom(
        this.dialog
          .open<CustomerDialog, CustomerDialogData, CustomerResponse>(CustomerDialog, {
            ...dialogSize(customer.finalConsumer ? 'md' : 'lg', { look: 'navy' }),
            data: { customer },
            autoFocus: 'first-tabbable'
          })
          .afterClosed()
      );
      if (!saved) {
        // A refused save may have reloaded the customer inside the dialog (412): the page shows what is stored now.
        await this.reload();
        return;
      }
      this.toast.success(
        saved.status === 'PENDIENTE_VALIDACION' && saved.round?.number !== customer.round?.number
          ? 'partners.customers.dialog.savedToReview'
          : 'partners.customers.dialog.saved'
      );
      await this.reload();
    });
  }

  /** UC-CLI-005: the confirmation lists the credit terms, the exemption and the accounts the customer will use, one per line (PARTNERS-05). */
  protected validate(): Promise<void> {
    return runFromTrigger(this.acting, async () => {
      const c = this.customer()!;
      const accounts = Object.fromEntries(this.accounting().map((item, index) => [ACCOUNT_ROLES[index].ref, item.value]));
      const items: KeyValueItem[] = [
        {
          label: this.t('customers.fields.credit'),
          value: c.creditEnabled
            ? this.t('customers.creditValue', { amount: formatMoney(c.creditLimit), days: c.creditDays })
            : this.t('customers.cash')
        },
        {
          label: this.t('customers.fields.vatCondition'),
          value: c.vatExempt
            ? this.t('customers.confirm.exempt', {
                document: c.exemptionDocument ?? '',
                until: c.exemptionValidUntil ? formatDate(c.exemptionValidUntil) : ''
              })
            : this.t('customers.vatMode.SUBJECT')
        },
        { label: this.t('customers.confirm.receivables'), value: accounts['receivablesAccount'] },
        { label: this.t('customers.confirm.sales'), value: accounts['salesAccount'] },
        { label: this.t('customers.confirm.vatDebit'), value: accounts['vatDebitAccount'] }
      ];
      const saved = await firstValueFrom(
        this.dialog
          .open<CustomerValidateDialog, ValidateDialogData, CustomerResponse>(CustomerValidateDialog, {
            ...dialogSize('md', { look: 'navy' }),
            data: { customer: c, items }
          })
          .afterClosed()
      );
      if (!saved) {
        // A refusal is shown in the dialog; a stale customer is reloaded either way.
        await this.reload();
        return;
      }
      this.toast.success('partners.customers.done.validated');
      await this.reload();
    });
  }

  /** UC-CLI-006. */
  protected approve(): Promise<void> {
    return this.confirmAndRun('approve', 'partners.customers.done.approved', {}, (id, ifMatch) =>
      // write-lock-ignore: the callback runs as the `action` of confirmAndRun's confirmation
      this.api.approveCustomer({ path: { id }, header: { 'If-Match': ifMatch } })
    );
  }

  /** UC-CLI-007: a required reason. */
  protected async reject(): Promise<void> {
    const c = this.customer()!;
    const done = await firstValueFrom(
      this.confirm.confirm({
        title: 'partners.page.confirm.reject.title',
        message: 'partners.page.confirm.reject.message',
        params: { name: c.legalName },
        tone: 'warn',
        confirmLabel: 'partners.page.confirm.reject.confirm',
        icon: 'close',
        reason: { label: 'partners.page.confirm.reject.reason', maxLength: REASON_LENGTH },
        action: (reason) =>
          firstValueFrom(this.api.rejectCustomer({ path: { id: c.id }, header: { 'If-Match': `"${c.version}"` } }, { reason })),
        refresh: () => this.reload()
      })
    );
    if (!done) {
      await this.reload();
      return;
    }
    this.toast.success('partners.customers.done.rejected');
  }

  /** UC-CLI-023: a contract's posts and rentals saved in place. */
  protected editLines(contract: CustomerContractView): Promise<void> {
    return runFromTrigger(this.acting, async () => {
      const customer = this.customer()!;
      const saved = await firstValueFrom(
        this.dialog
          .open<ContractLinesDialog, ContractLinesDialogData, boolean>(ContractLinesDialog, {
            ...dialogSize('lg', { look: 'navy' }),
            data: { customer, contract },
            autoFocus: 'first-tabbable'
          })
          .afterClosed()
      );
      if (saved) this.toast.success('partners.contracts.lines.saved');
      await this.reload();
    });
  }

  /** UC-CLI-024: a line's rate from a date (with `sale_price.update`). */
  protected newRate(contract: CustomerContractView, line: ContractLineView): Promise<void> {
    return runFromTrigger(this.acting, async () => {
      const customer = this.customer()!;
      const saved = await firstValueFrom(
        this.dialog
          .open<ContractRateDialog, ContractRateDialogData, boolean>(ContractRateDialog, {
            ...dialogSize('sm', { look: 'navy' }),
            data: { customerId: customer.id, contract, line },
            autoFocus: 'first-tabbable'
          })
          .afterClosed()
      );
      if (saved) this.toast.success('partners.contracts.rates.saved');
      await this.reload();
    });
  }

  /** UC-CLI-024 needs `sale_price.update` besides `customer.update`. */
  protected canSetRates(): boolean {
    return this.canEditContracts() && this.session.can('sale_price.update');
  }

  protected quantity(thousandths: number | null | undefined): string {
    return thousandths === null || thousandths === undefined ? '—' : formatQuantity(thousandths);
  }

  /** UC-CLI-015: the contracts saved in place; the customer's status and round stay as they are. */
  protected editContracts(): Promise<void> {
    return runFromTrigger(this.acting, async () => {
      const customer = this.customer()!;
      const saved = await firstValueFrom(
        this.dialog
          .open<ContractsDialog, ContractsDialogData, CustomerResponse>(ContractsDialog, {
            ...dialogSize('lg', { look: 'navy' }),
            data: { customer },
            autoFocus: 'first-tabbable'
          })
          .afterClosed()
      );
      if (!saved) {
        await this.reload();
        return;
      }
      this.toast.success('partners.contracts.saved');
      await this.reload();
    });
  }

  /** UC-CLI-008. */
  protected stop(): Promise<void> {
    return runFromTrigger(this.acting, async () => {
      const c = this.customer()!;
      const saved = await firstValueFrom(
        this.dialog
          .open<StopDialog, StopDialogData, CustomerResponse>(StopDialog, { ...dialogSize('md', { look: 'navy' }), data: { customer: c } })
          .afterClosed()
      );
      if (!saved) return;
      this.toast.success(`partners.customers.done.${saved.status}`);
      await this.reload();
    });
  }

  /** UC-CLI-009: a blocked customer goes back to review. */
  protected async reactivate(): Promise<void> {
    const c = this.customer()!;
    const done = await firstValueFrom(
      this.confirm.confirm({
        title: 'partners.page.confirm.reactivate.title',
        message: `partners.customers.confirm.reactivate.${c.status}`,
        params: { name: c.legalName },
        confirmLabel: 'partners.page.confirm.reactivate.confirm',
        icon: 'restart_alt',
        action: () => firstValueFrom(this.api.reactivateCustomer({ path: { id: c.id }, header: { 'If-Match': `"${c.version}"` } })),
        refresh: () => this.reload()
      })
    );
    if (!done) {
      await this.reload();
      return;
    }
    this.toast.success(c.status === 'BLOQUEADO' ? 'partners.customers.done.toReview' : 'partners.customers.done.reactivated');
  }

  private async confirmAndRun(
    step: 'validate' | 'approve',
    done: string,
    params: Record<string, unknown>,
    run: (id: string, ifMatch: string) => ReturnType<CliApi['validateCustomer']>
  ): Promise<void> {
    const c = this.customer()!;
    const confirmed = await firstValueFrom(
      this.confirm.confirm({
        title: `partners.page.confirm.${step}.title`,
        message: `partners.customers.confirm.${step}`,
        params: { name: c.legalName, ...params },
        confirmLabel: `partners.page.confirm.${step}.confirm`,
        icon: step === 'validate' ? 'fact_check' : 'verified',
        action: () => firstValueFrom(run(c.id, `"${c.version}"`)),
        refresh: () => this.reload()
      })
    );
    if (!confirmed) {
      // A refusal is shown in the dialog; a stale customer is reloaded either way.
      await this.reload();
      return;
    }
    this.toast.success(done);
  }

  /** The customer's own account, or the system account of [role] that applies when it has none (BR-COA-007, UC-CLI-002 A1). */
  private account(own: CustomerAccountRef | null | undefined, role: string): string {
    if (own) return `${own.code} ${own.name}`;
    const system = this.systemAccounts();
    if (system === null) return this.t('page.systemAccountUnnamed');
    const account = system.find((item) => item.role === role)?.account;
    return account ? this.t('page.systemAccount', { code: account.code, name: account.name }) : this.t('page.noSystemAccount');
  }

  /** A label, or the raw code when the catalogue has none (web/CLAUDE.md, "an enum value without a label shows its raw code"). */
  protected label(key: string, raw: string): string {
    const text = this.t(key);
    return text === `partners.${key}` ? raw : text;
  }

  private t(key: string, params?: Record<string, unknown>): string {
    return this.translate.instant(`partners.${key}`, params) as string;
  }

  private async loadSystemAccounts(): Promise<void> {
    try {
      this.systemAccounts.set((await firstValueFrom(this.coa.listSystemAccounts())).items);
    } catch {
      this.systemAccounts.set(null);
    }
  }
}
