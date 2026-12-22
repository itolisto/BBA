import { ChangeDetectionStrategy, Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { MatDialog } from '@angular/material/dialog';
import { Router, RouterLink } from '@angular/router';
import type { SupplierInvoiceResponse, SupplierPaymentResponse, SupplierRef, SupplierResponse, SystemAccountResponse } from '@bba/api';
import { CoaApi } from '@bba/api/coa';
import { PayApi } from '@bba/api/pay';
import { SupApi } from '@bba/api/sup';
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
  ReasonComponent,
  StepperComponent,
  type StepperStep,
  SpinnerComponent,
  StatusTagComponent,
  type TabLink,
  TableComponent,
  TabsComponent,
  ToastService,
  dialogSize,
  formatDate,
  formatInstant,
  formatMoney
} from '@bba/ui';
import { bankName } from '@bba/widgets';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { timelineOf } from '../common/round-timeline';
import { DeactivateDialog, type DeactivateDialogData } from './deactivate-dialog';
import { SupplierDialog, type SupplierDialogData } from './supplier-dialog';
import { SupplierDocuments } from './supplier-documents';
import { SupplierDtes } from './supplier-dtes';
import {
  INVOICE_TONE,
  type InvoiceStatus,
  PAYMENT_TONE,
  type PaymentStatus,
  ROUND_TONE,
  STATUS_TONE,
  actionsOf,
  barredReason,
  creditUse,
  missingQualifications,
  payablesRole,
  peopleOf
} from './supplier-rules';
import { runFromTrigger } from '../common/run-from-trigger';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; supplier: SupplierResponse };
type Invoices =
  { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; items: SupplierInvoiceResponse[]; hasNext: boolean };

type Payments =
  { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; items: SupplierPaymentResponse[]; hasNext: boolean };

/** The supplier's latest invoices on its page; the rest are a link away (UC-PAY-001). */
const INVOICES_SHOWN = 10;
/** The supplier's latest payments on its page; the rest are a link away (UC-PAY-006). */
const PAYMENTS_SHOWN = 10;

const REASON_LENGTH = 500;

/**
 * A supplier's page (UC-SUP-002): its data in the form's four groups, the account each role uses (its own or the company's system
 * account), its approval rounds, and the actions its status allows to whoever holds the permission (UC-SUP-004..009). An action
 * that segregation of duties bars the user from is shown disabled with the reason (BR-APR-002); the API decides. Every action
 * sends the version on screen as `If-Match` itself, not the newest the app has seen, so it never applies to data the user did not see.
 * For who may read the supplier invoices (the API answers `payablesBalance`), the section "Facturas / cuentas por pagar": the
 * balance, "Utilizado" against the credit limit, the latest invoices (UC-PAY-001 through the shared client; this area imports no
 * other area's code, only routes to it), "Registrar factura" and "Ver cuentas por pagar" (UC-SUP-002 A2, A3). For who holds
 * `payment.read`, the section "Pagos": the latest payments (UC-PAY-006 filtered by the supplier), "Ver todos los pagos", and
 * "Registrar pago" for who holds `payment.prepare` while the supplier is ACTIVO with a balance above 0 (UC-SUP-002 A4).
 *
 * Since slice T-SUP the page has tabs in `?vista=`: the supplier's data (all of the above), "Documentos" (UC-SUP-020..023) and,
 * for a LOCAL supplier and who holds `dte_import.read`, "DTE SAT recibidos" (UC-SUP-002 A5, UC-INT-008). The origin shows in the
 * general data, and an EXTERIOR supplier's country and foreign tax id in place of the NIT (BR-SUP-022).
 */
@Component({
  selector: 'bba-supplier-page',
  imports: [
    RouterLink,
    PageHeaderComponent,
    ButtonComponent,
    TableComponent,
    TabsComponent,
    CardComponent,
    KeyValueComponent,
    SupplierDocuments,
    SupplierDtes,
    BannerComponent,
    StatusTagComponent,
    StepperComponent,
    ReasonComponent,
    SpinnerComponent,
    ErrorStateComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'partners.page.loading' | translate" />
      }
      @case ('error') {
        <bba-page-header [title]="'partners.list.title' | translate" [back]="backTo" />
        <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
      }
      @default {
        @if (supplier(); as s) {
          <bba-page-header [title]="s.legalName" [subtitle]="subtitle()" [back]="backTo">
            <div meta>
              <bba-status-tag data-testid="supplier-status" [tone]="statusTone()" [label]="'partners.status.' + s.status | translate" />
            </div>
          </bba-page-header>

          @if (s.status === 'RECHAZADO' && rejection()) {
            <bba-banner tone="danger" data-testid="rejection">{{
              'partners.page.rejected' | translate: { reason: rejection() }
            }}</bba-banner>
          }
          @if (s.stopReason && (s.status === 'INACTIVO' || s.status === 'BLOQUEADO')) {
            <bba-banner tone="warning" data-testid="stop-reason">
              {{ 'partners.page.stopped.' + s.status | translate: { date: stoppedOn(), reason: s.stopReason } }}
            </bba-banner>
          }

          <div class="actions" data-testid="supplier-actions">
            @if (can('supplier.update')) {
              <bba-button
                variant="outlined"
                icon="edit"
                data-testid="edit"
                [label]="(s.status === 'RECHAZADO' ? 'partners.page.resubmit' : 'partners.page.edit') | translate"
                [disabled]="acting.running()"
                (clicked)="edit()"
              />
            }
            @if (actions().validate && can('supplier.review')) {
              <bba-button
                variant="filled"
                icon="fact_check"
                data-testid="validate"
                [label]="'partners.page.validate' | translate"
                [disabled]="acting.running() || !!barred('VALIDATE') || missing().length > 0"
                (clicked)="validate()"
              />
            }
            @if (actions().approve && can('supplier.approve')) {
              <bba-button
                variant="filled"
                icon="verified"
                data-testid="approve"
                [label]="'partners.page.approve' | translate"
                [disabled]="acting.running() || !!barred('APPROVE') || missing().length > 0"
                (clicked)="approve()"
              />
            }
            @if (actions().reject && can(s.status === 'PENDIENTE_VALIDACION' ? 'supplier.review' : 'supplier.approve')) {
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
            @if (actions().deactivate && can('supplier.block')) {
              <bba-button
                variant="outlined"
                tone="warn"
                icon="block"
                data-testid="deactivate"
                [label]="'partners.page.deactivate' | translate"
                [disabled]="acting.running()"
                (clicked)="deactivate()"
              />
            }
            @if (actions().reactivate && can('supplier.block')) {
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
          <!-- UX-1: why Validar / Aprobar is disabled, in words beside them: segregation of duties first, then what is missing. -->
          <bba-reason data-testid="barred" [text]="barredNote() ?? decisionReason()" />
          @if ((actions().validate || actions().approve) && missing().length > 0) {
            <bba-banner tone="info" data-testid="missing">
              <strong>{{ 'partners.page.missingTitle' | translate }}:</strong>
              @for (item of missing(); track item; let last = $last) {
                {{ 'partners.page.missing.' + item | translate }}{{ last ? '.' : ',' }}
              }
              @if (can('supplier.update')) {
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

          <bba-tabs [label]="'partners.page.tabs.label' | translate" [tabs]="tabs()">
            @switch (view()) {
              @case ('documents') {
                <bba-supplier-documents [supplier]="s" [lock]="acting" [refreshSupplier]="refresh" />
              }
              @case ('dtes') {
                <bba-supplier-dtes [nit]="s.nit!" />
              }
              @default {
                <div class="sections">
                  <bba-card [heading]="'partners.page.general' | translate">
                    <bba-key-value [items]="general()" />
                  </bba-card>
                  <bba-card [heading]="'partners.page.fiscal' | translate">
                    <bba-key-value [items]="fiscal()" />
                  </bba-card>
                  <bba-card [heading]="'partners.page.accounting' | translate">
                    <bba-key-value data-testid="accounts" [items]="accounting()" />
                  </bba-card>
                  <bba-card [heading]="'partners.page.credit' | translate">
                    <bba-key-value [items]="credit()" />
                  </bba-card>
                </div>

                @if (s.payablesBalance != null) {
                  <bba-card data-testid="payables-section" [heading]="'partners.payables.title' | translate">
                    <div class="payables-head">
                      <dl class="facts">
                        <div class="fact">
                          <dt class="text-caption">{{ 'partners.payables.balance' | translate }}</dt>
                          <dd class="figure" data-testid="payables-balance">Q {{ money(s.payablesBalance) }}</dd>
                        </div>
                        <div class="fact">
                          <dt class="text-caption">{{ 'partners.payables.used' | translate }}</dt>
                          <dd data-testid="credit-used">
                            @switch (use().kind) {
                              @case ('unlimited') {
                                {{ 'partners.payables.unlimited' | translate }}
                              }
                              @case ('foreign') {
                                {{ 'partners.payables.foreign' | translate }}
                              }
                              @default {
                                {{
                                  'partners.payables.usedValue'
                                    | translate
                                      : { balance: money(s.payablesBalance), limit: money(s.creditLimit), percent: $any(use()).percent }
                                }}
                                @if ($any(use()).over) {
                                  <bba-status-tag tone="danger" data-testid="over-limit" [label]="'partners.payables.over' | translate" />
                                }
                              }
                            }
                          </dd>
                        </div>
                      </dl>
                      <div class="actions">
                        @if (can('supplier_invoice.post') && s.status === 'ACTIVO') {
                          <bba-button
                            variant="outlined"
                            icon="add"
                            data-testid="record-invoice"
                            [label]="'partners.payables.record' | translate"
                            (clicked)="recordInvoice()"
                          />
                        }
                        @if (can('payment.read')) {
                          <bba-button
                            variant="text"
                            icon="request_quote"
                            data-testid="open-payables"
                            [label]="'partners.payables.openPayables' | translate"
                            (clicked)="openPayables()"
                          />
                        }
                        @if (can('supplier_invoice.read') && can('payment.read')) {
                          <bba-button
                            variant="text"
                            icon="list_alt"
                            data-testid="supplier-statement"
                            [label]="'partners.payables.statement' | translate"
                            (clicked)="openStatement()"
                          />
                        }
                      </div>
                    </div>

                    @switch (can('supplier_invoice.read') ? invoices().state : 'hidden') {
                      @case ('hidden') {}
                      @case ('loading') {
                        <bba-spinner [label]="'partners.payables.loading' | translate" />
                      }
                      @case ('error') {
                        <bba-error-state [compact]="true" [error]="$any(invoices()).error" (retry)="loadInvoices()" />
                      }
                      @default {
                        @if ($any(invoices()).items.length === 0) {
                          <p class="text-secondary none" data-testid="no-invoices">{{ 'partners.payables.none' | translate }}</p>
                        } @else {
                          <bba-table data-testid="supplier-invoices" [label]="'partners.payables.invoices' | translate">
                            <thead>
                              <tr>
                                <th scope="col">{{ 'partners.payables.number' | translate }}</th>
                                <th scope="col" class="hide-xs">{{ 'partners.payables.date' | translate }}</th>
                                <th scope="col" class="hide-xs">{{ 'partners.payables.dte' | translate }}</th>
                                <th scope="col" class="num">{{ 'partners.payables.total' | translate }}</th>
                                <th scope="col" class="num">{{ 'partners.payables.invoiceBalance' | translate }}</th>
                                <th scope="col">{{ 'partners.payables.status' | translate }}</th>
                                <th scope="col" class="hide-xs">{{ 'partners.payables.entry' | translate }}</th>
                              </tr>
                            </thead>
                            <tbody>
                              @for (invoice of $any(invoices()).items; track invoice.id) {
                                <tr [attr.data-number]="invoice.number">
                                  <th scope="row" class="cell-nowrap">
                                    <a
                                      class="mono link"
                                      data-testid="invoice-link"
                                      [routerLink]="['/compras/facturas', invoice.id]"
                                      [state]="origin.from()"
                                      >{{ invoice.number }}</a
                                    >
                                  </th>
                                  <td class="cell-nowrap hide-xs">{{ day(invoice.invoiceDate) }}</td>
                                  <td class="mono cell-nowrap hide-xs">{{ invoice.dteSeries }}-{{ invoice.dteNumber }}</td>
                                  <td class="num cell-nowrap">{{ money(invoice.total) }}</td>
                                  <td class="num cell-nowrap">{{ money(invoice.balance) }}</td>
                                  <td>
                                    <bba-status-tag
                                      [tone]="invoiceTone(invoice.status)"
                                      [label]="'partners.payables.invoiceStatus.' + invoice.status | translate"
                                    />
                                  </td>
                                  <td class="cell-nowrap hide-xs">
                                    @if (invoice.entry; as entry) {
                                      @if (can('journal.read')) {
                                        <a class="mono link" [routerLink]="['/contabilidad/partidas', entry.id]" [state]="origin.from()">{{
                                          entry.number
                                        }}</a>
                                      } @else {
                                        <span class="mono">{{ entry.number }}</span>
                                      }
                                    } @else {
                                      <span class="text-secondary">—</span>
                                    }
                                  </td>
                                </tr>
                              }
                            </tbody>
                          </bba-table>
                          <div>
                            <bba-button
                              variant="text"
                              icon="receipt_long"
                              data-testid="all-invoices"
                              [label]="'partners.payables.all' | translate"
                              (clicked)="openInvoices()"
                            />
                          </div>
                        }
                      }
                    }
                  </bba-card>
                }

                @if (can('payment.read')) {
                  <bba-card data-testid="payments-section" [heading]="'partners.payments.title' | translate">
                    @if (canPay()) {
                      <div class="payments-head">
                        <bba-button
                          variant="outlined"
                          icon="paid"
                          data-testid="record-payment"
                          [label]="'partners.payments.record' | translate"
                          (clicked)="recordPayment()"
                        />
                      </div>
                    }
                    @switch (payments().state) {
                      @case ('loading') {
                        <bba-spinner [label]="'partners.payments.loading' | translate" />
                      }
                      @case ('error') {
                        <bba-error-state [compact]="true" [error]="$any(payments()).error" (retry)="loadPayments()" />
                      }
                      @default {
                        @if ($any(payments()).items.length === 0) {
                          <p class="text-secondary none" data-testid="no-payments">{{ 'partners.payments.none' | translate }}</p>
                        } @else {
                          <bba-table data-testid="supplier-payments" [label]="'partners.payments.title' | translate">
                            <thead>
                              <tr>
                                <th scope="col" class="hide-xs">{{ 'partners.payments.date' | translate }}</th>
                                <th scope="col">{{ 'partners.payments.number' | translate }}</th>
                                <th scope="col" class="hide-xs">{{ 'partners.payments.method' | translate }}</th>
                                <th scope="col" class="hide-xs">{{ 'partners.payments.reference' | translate }}</th>
                                <th scope="col" class="num">{{ 'partners.payments.total' | translate }}</th>
                                <th scope="col">{{ 'partners.payments.status' | translate }}</th>
                                <th scope="col" class="hide-xs">{{ 'partners.payments.entry' | translate }}</th>
                              </tr>
                            </thead>
                            <tbody>
                              @for (payment of $any(payments()).items; track payment.id) {
                                <tr [attr.data-number]="payment.number">
                                  <td class="cell-nowrap hide-xs">{{ day(payment.paymentDate) }}</td>
                                  <th scope="row" class="cell-nowrap">
                                    <a
                                      class="mono link"
                                      data-testid="payment-link"
                                      [routerLink]="['/compras/pagos', payment.id]"
                                      [state]="origin.from()"
                                      >{{ payment.number }}</a
                                    >
                                  </th>
                                  <td class="hide-xs">{{ 'partners.payments.methods.' + payment.method | translate }}</td>
                                  <td class="mono hide-xs">{{ payment.reference }}</td>
                                  <td class="num cell-nowrap">{{ money(payment.total) }}</td>
                                  <td>
                                    <bba-status-tag
                                      data-testid="payment-status"
                                      [tone]="paymentTone(payment.status)"
                                      [label]="'partners.payments.statusLabel.' + payment.status | translate"
                                    />
                                  </td>
                                  <td class="cell-nowrap hide-xs">
                                    @if (payment.entry; as entry) {
                                      @if (can('journal.read')) {
                                        <a class="mono link" [routerLink]="['/contabilidad/partidas', entry.id]" [state]="origin.from()">{{
                                          entry.number
                                        }}</a>
                                      } @else {
                                        <span class="mono">{{ entry.number }}</span>
                                      }
                                    } @else {
                                      <span class="text-secondary">—</span>
                                    }
                                  </td>
                                </tr>
                              }
                            </tbody>
                          </bba-table>
                        }
                        <div>
                          <bba-button
                            variant="text"
                            icon="list_alt"
                            data-testid="all-payments"
                            [label]="'partners.payments.all' | translate"
                            (clicked)="openPayments()"
                          />
                        </div>
                      }
                    }
                  </bba-card>
                }

                <bba-card [heading]="'partners.page.history' | translate">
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
                </bba-card>
              }
            }
          </bba-tabs>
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
      grid-template-columns: repeat(auto-fill, minmax(22rem, 1fr));
      gap: var(--space-4);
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
    .payables-head {
      display: flex;
      flex-wrap: wrap;
      align-items: flex-start;
      justify-content: space-between;
      gap: var(--space-3) var(--space-4);
      margin-bottom: var(--space-3);
    }
    .facts {
      display: flex;
      flex-wrap: wrap;
      gap: var(--space-3) var(--space-6);
      margin: 0;
    }
    .fact dd {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: var(--space-2);
      margin: 0;
    }
    .figure {
      font-size: var(--font-size-subheading);
      font-weight: var(--font-weight-semibold);
      font-variant-numeric: tabular-nums;
    }
    .none {
      margin: 0;
    }
    .payments-head {
      display: flex;
      justify-content: flex-end;
      margin-bottom: var(--space-3);
    }
  `
})
export class SupplierPage {
  readonly id = input.required<string>();
  /** The tab, in the query string: none (the data), `documentos` or `dte-sat`. */
  readonly vista = input<string | undefined>();

  private readonly api = inject(SupApi);
  private readonly coa = inject(CoaApi);
  private readonly pay = inject(PayApi);
  private readonly dialog = inject(MatDialog);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  private readonly router = inject(Router);
  protected readonly origin = inject(OriginNav);
  private readonly session = inject(SessionStore);
  /** UX-2: back to the page the supplier was opened from, else the supplier list. */
  protected readonly backTo = this.origin.back({
    url: '/socios/proveedores',
    label: this.translate.instant('partners.list.title') as string
  });

  protected readonly load = signal<Load>({ state: 'loading' });
  /** A write behind a dialog runs until the page shows what is stored: meanwhile every write of the page waits (GEN-10). */
  protected readonly acting = new ActionLock();
  protected readonly refresh = (): Promise<void> => this.reload();
  protected readonly invoices = signal<Invoices>({ state: 'loading' });
  protected readonly payments = signal<Payments>({ state: 'loading' });
  private readonly systemAccounts = signal<SystemAccountResponse[] | null>(null);
  protected readonly supplier = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.supplier : null;
  });
  protected readonly statusTone = computed(() => STATUS_TONE[this.supplier()!.status]);
  protected readonly use = computed(() => {
    const s = this.supplier()!;
    return creditUse(s.payablesBalance ?? 0, s.creditLimit, s.currency);
  });
  protected readonly actions = computed(() => actionsOf(this.supplier()!.status));
  /** UC-SUP-002 A4: "Registrar pago" for who prepares payments, on an ACTIVO supplier with a balance above 0 (UC-PAY-008 E6). */
  protected readonly canPay = computed(() => {
    const s = this.supplier()!;
    return this.can('payment.prepare') && s.status === 'ACTIVO' && (s.payablesBalance ?? 0) > 0;
  });
  protected readonly missing = computed(() => missingQualifications(this.supplier()!));
  private readonly people = computed(() => {
    const s = this.supplier()!;
    return peopleOf(s.rounds?.find((round) => round.number === s.round.number));
  });
  private readonly me = computed(() => this.session.me()?.user.id ?? null);
  protected readonly rejection = computed(() => {
    const s = this.supplier()!;
    return s.rounds?.find((round) => round.number === s.round.number)?.steps.find((step) => step.kind === 'REJECT')?.reason ?? null;
  });
  /** Each round, newest first, as its stepper shows it (the customer's page shows the same). */
  protected readonly rounds = computed(() =>
    (this.supplier()!.rounds ?? []).map((round) => ({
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
  /** Why Validar and Aprobar are disabled when segregation of duties is not the cause: what the supplier still lacks (UX-1). */
  protected readonly decisionReason = computed(() => {
    const a = this.actions();
    const shown = (a.validate && this.can('supplier.review')) || (a.approve && this.can('supplier.approve'));
    return shown && this.missing().length > 0 ? 'partners.page.blockedMissing' : null;
  });
  /** The first reason the user is barred from an action the page shows, said once under the actions. */
  protected readonly barredNote = computed(() => {
    const a = this.actions();
    const steps: ('VALIDATE' | 'APPROVE' | 'REJECT')[] = [];
    if (a.validate && this.can('supplier.review')) steps.push('VALIDATE');
    if (a.approve && this.can('supplier.approve')) steps.push('APPROVE');
    for (const step of steps) {
      const reason = this.barred(step);
      if (reason) return `partners.page.barred.${reason}`;
    }
    return null;
  });

  /** "PRV-2026-000001 · NIT 4587123-6", or the country and foreign tax id of an EXTERIOR supplier (BR-SUP-022). */
  protected readonly subtitle = computed(() => {
    const s = this.supplier()!;
    return s.origin === 'EXTERIOR' ? `${s.code} · ${s.country} ${s.foreignTaxId ?? ''}` : `${s.code} · NIT ${s.nit ?? ''}`;
  });
  /** UC-SUP-002 A5: the received DTEs only for a LOCAL supplier (it has a NIT) and who holds `dte_import.read`. */
  private readonly dtesShown = computed(() => {
    const s = this.supplier();
    return !!s && s.origin === 'LOCAL' && !!s.nit && this.session.can('dte_import.read');
  });
  protected readonly view = computed<'data' | 'documents' | 'dtes'>(() => {
    const vista = this.vista();
    if (vista === 'documentos') return 'documents';
    if (vista === 'dte-sat' && this.dtesShown()) return 'dtes';
    return 'data';
  });
  protected readonly tabs = computed<TabLink[]>(() => {
    const route = `/socios/proveedores/${this.id()}`;
    const view = this.view();
    return [
      { id: 'data', label: this.t('page.tabs.data'), route, queryParams: { vista: null }, active: view === 'data' },
      { id: 'documents', label: this.t('page.tabs.documents'), route, queryParams: { vista: 'documentos' }, active: view === 'documents' },
      ...(this.dtesShown()
        ? [{ id: 'dtes', label: this.t('page.tabs.dtes'), route, queryParams: { vista: 'dte-sat' }, active: view === 'dtes' }]
        : [])
    ];
  });

  protected readonly general = computed<KeyValueItem[]>(() => {
    const s = this.supplier()!;
    const ids: KeyValueItem[] =
      s.origin === 'EXTERIOR'
        ? [
            { label: this.t('fields.country'), value: s.country, mono: true },
            { label: this.t('fields.foreignTaxId'), value: s.foreignTaxId ?? null, mono: true }
          ]
        : [{ label: this.t('fields.nit'), value: s.nit ?? null, mono: true }];
    return [
      { label: this.t('fields.origin'), value: this.t(`codes.origin.${s.origin}`) },
      { label: this.t('fields.tradeName'), value: s.tradeName ?? null },
      ...ids,
      { label: this.t('fields.products'), value: s.products ?? null },
      { label: this.t('fields.description'), value: s.description ?? null },
      { label: this.t('fields.contactName'), value: s.contactName ?? null },
      { label: this.t('fields.email'), value: s.email ?? null },
      { label: this.t('fields.phone'), value: s.phone ?? null },
      { label: this.t('fields.address'), value: s.address ?? null }
    ];
  });
  protected readonly fiscal = computed<KeyValueItem[]>(() => {
    const s = this.supplier()!;
    return [
      { label: this.t('fields.isrRegime'), value: this.t(`codes.isrRegime.${s.isrRegime}`) },
      { label: this.t('fields.vatRegime'), value: this.t(`codes.vatRegime.${s.vatRegime}`) },
      { label: this.t('fields.isrWithholdingMode'), value: this.t(`codes.isrWithholdingMode.${s.isrWithholdingMode}`) },
      { label: this.t('fields.isrPaidDirectly'), value: this.yesNo(s.isrPaidDirectly) },
      { label: this.t('fields.fiscalVerified'), value: this.yesNo(s.fiscalVerified) },
      { label: this.t('fields.legalDocsReviewed'), value: this.yesNo(s.legalDocsReviewed) },
      { label: this.t('fields.dueDiligenceDone'), value: this.yesNo(s.dueDiligenceDone) },
      { label: this.t('fields.conflictOfInterestReviewed'), value: this.yesNo(s.conflictOfInterestReviewed) }
    ];
  });
  protected readonly accounting = computed<KeyValueItem[]>(() => {
    const s = this.supplier()!;
    return [
      { label: this.t('fields.usualPurchaseType'), value: this.t(`codes.usualPurchaseType.${s.usualPurchaseType}`) },
      {
        label: this.t('fields.suggestedCostCenter'),
        value: s.suggestedCostCenter ? this.refText(s.suggestedCostCenter) : this.t('page.none')
      },
      {
        label: this.t('fields.debitAccount'),
        value: this.account(s.debitAccount, s.usualPurchaseType === 'INVENTARIO' ? 'INVENTORY' : null)
      },
      { label: this.t('fields.vatCreditAccount'), value: this.account(s.vatCreditAccount, 'VAT_CREDIT') },
      { label: this.t('fields.payablesAccount'), value: this.account(s.payablesAccount, payablesRole(s.origin)) },
      { label: this.t('fields.isrWithheldAccount'), value: this.account(s.isrWithheldAccount, 'ISR_WITHHELD') },
      { label: this.t('fields.paymentAccount'), value: this.account(s.paymentAccount, 'BANK') }
    ];
  });
  protected readonly credit = computed<KeyValueItem[]>(() => {
    const s = this.supplier()!;
    return [
      { label: this.t('fields.creditLimit'), value: `${s.currency === 'USD' ? 'US$' : 'Q'}${formatMoney(s.creditLimit)}` },
      { label: this.t('fields.creditDays'), value: String(s.creditDays) },
      { label: this.t('fields.currency'), value: this.t(`codes.currency.${s.currency}`) },
      { label: this.t('fields.paymentMethod'), value: this.t(`codes.paymentMethod.${s.paymentMethod}`) },
      { label: this.t('fields.bankName'), value: this.bank(s) },
      { label: this.t('fields.bankAccountType'), value: this.t(`codes.bankAccountType.${s.bankAccountType}`) },
      { label: this.t('fields.bankAccountNumber'), value: s.bankAccountNumber ?? null, mono: true },
      { label: this.t('fields.beneficiary'), value: s.beneficiary ?? null },
      { label: this.t('fields.bankVerified'), value: this.yesNo(s.bankVerified) }
    ];
  });

  constructor() {
    effect(() => {
      this.id();
      untracked(() => void this.reload());
    });
    if (this.session.can('account.read')) void this.loadSystemAccounts();
  }

  protected can(permission: string): boolean {
    return this.session.can(permission);
  }

  protected barred(step: 'VALIDATE' | 'APPROVE' | 'REJECT'): string | null {
    return barredReason(step, this.me(), this.people());
  }

  protected roundTone(status: keyof typeof ROUND_TONE) {
    return ROUND_TONE[status];
  }

  protected instant(iso: string): string {
    return formatInstant(iso);
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  protected day(iso: string): string {
    return formatDate(iso);
  }

  protected invoiceTone(status: InvoiceStatus) {
    return INVOICE_TONE[status];
  }

  /** UC-SUP-002 A3: the record page with this supplier chosen (UC-PAY-003). */
  protected recordInvoice(): void {
    this.go(['/compras/facturas/nueva']);
  }

  protected paymentTone(status: PaymentStatus) {
    return PAYMENT_TONE[status] ?? 'neutral';
  }

  /** UC-SUP-002 A4: the prepare page with this supplier chosen (UC-PAY-008 A1). */
  protected recordPayment(): void {
    this.go(['/compras/pagos/nuevo']);
  }

  /** Every payment of this supplier (UC-PAY-006 with the supplier). */
  protected openPayments(): void {
    this.go(['/compras/pagos']);
  }

  /** The supplier's latest payments, for who may read them (UC-SUP-002 step 2, 6c-2). */
  protected async loadPayments(): Promise<void> {
    this.payments.set({ state: 'loading' });
    const id = this.id();
    try {
      const answer = await firstValueFrom(this.pay.listSupplierPayments({ query: { supplierId: id, size: PAYMENTS_SHOWN } }));
      if (id === this.id()) this.payments.set({ state: 'ready', items: answer.items, hasNext: answer.page.hasNext });
    } catch (error) {
      if (id === this.id()) this.payments.set({ state: 'error', error: toApiError(error) });
    }
  }

  /** UC-SUP-002 A3: the payables report filtered to this supplier (UC-PAY-005 A2). */
  protected openPayables(): void {
    this.go(['/compras/cuentas-por-pagar']);
  }

  /** UC-PAY-030: the supplier's statement of account, a route of the purchasing area. */
  protected openStatement(): void {
    this.go(['/compras/estado-de-cuenta']);
  }

  /** Every invoice of this supplier (UC-PAY-001 with the supplier). */
  protected openInvoices(): void {
    this.go(['/compras/facturas']);
  }

  /** The supplier's latest invoices, for who may read them (UC-SUP-002 step 2). */
  protected async loadInvoices(): Promise<void> {
    this.invoices.set({ state: 'loading' });
    const id = this.id();
    try {
      const answer = await firstValueFrom(this.pay.listSupplierInvoices({ query: { supplierId: id, size: INVOICES_SHOWN } }));
      if (id === this.id()) this.invoices.set({ state: 'ready', items: answer.items, hasNext: answer.page.hasNext });
    } catch (error) {
      if (id === this.id()) this.invoices.set({ state: 'error', error: toApiError(error) });
    }
  }

  /** A route of another area with this supplier chosen; this page is its origin (UX-2). */
  private go(commands: string[]): void {
    void this.origin.open(this.router.createUrlTree(commands, { queryParams: { proveedor: this.id() } }));
  }

  protected stoppedOn(): string {
    const at = this.supplier()?.stoppedAt;
    return at ? formatDate(at.slice(0, 10)) : '';
  }

  protected async reload(): Promise<void> {
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      const supplier = await firstValueFrom(this.api.getSupplier({ path: { id: this.id() } }));
      this.load.set({ state: 'ready', supplier });
      // The API shows the balance only to who may read the invoices (UC-SUP-002 A2): then the page reads them too.
      if (supplier.payablesBalance != null && this.session.can('supplier_invoice.read')) void this.loadInvoices();
      if (this.session.can('payment.read')) void this.loadPayments();
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  /** UC-SUP-004. */
  protected edit(): Promise<void> {
    return runFromTrigger(this.acting, async () => {
      const supplier = this.supplier()!;
      const saved = await firstValueFrom(
        this.dialog
          .open<SupplierDialog, SupplierDialogData, SupplierResponse>(SupplierDialog, {
            ...dialogSize('lg'),
            data: { supplier },
            autoFocus: 'first-tabbable'
          })
          .afterClosed()
      );
      if (!saved) {
        // A refused save may have reloaded the supplier inside the dialog (412): the page shows what is stored now.
        await this.reload();
        return;
      }
      this.toast.success(
        saved.status === 'PENDIENTE_VALIDACION' && saved.round.number !== supplier.round.number
          ? 'partners.dialog.savedToReview'
          : 'partners.dialog.saved'
      );
      await this.reload();
    });
  }

  /** UC-SUP-005. */
  protected validate(): Promise<void> {
    return this.confirmAndRun('validate', 'partners.page.done.validated', (id, ifMatch) =>
      // write-lock-ignore: the callback runs as the `action` of confirmAndRun's confirmation
      this.api.validateSupplier({ path: { id }, header: { 'If-Match': ifMatch } })
    );
  }

  /** UC-SUP-006. */
  protected approve(): Promise<void> {
    return this.confirmAndRun('approve', 'partners.page.done.approved', (id, ifMatch) =>
      // write-lock-ignore: the callback runs as the `action` of confirmAndRun's confirmation
      this.api.approveSupplier({ path: { id }, header: { 'If-Match': ifMatch } })
    );
  }

  /** UC-SUP-007: a required reason. */
  protected async reject(): Promise<void> {
    const s = this.supplier()!;
    const done = await firstValueFrom(
      this.confirm.confirm({
        title: 'partners.page.confirm.reject.title',
        message: 'partners.page.confirm.reject.message',
        params: { name: s.legalName },
        tone: 'warn',
        confirmLabel: 'partners.page.confirm.reject.confirm',
        icon: 'close',
        reason: { label: 'partners.page.confirm.reject.reason', maxLength: REASON_LENGTH },
        action: (reason) =>
          firstValueFrom(this.api.rejectSupplier({ path: { id: s.id }, header: { 'If-Match': `"${s.version}"` } }, { reason })),
        refresh: () => this.reload()
      })
    );
    if (!done) return;
    this.toast.success('partners.page.done.rejected');
  }

  /** UC-SUP-008. */
  protected deactivate(): Promise<void> {
    return runFromTrigger(this.acting, async () => {
      const s = this.supplier()!;
      const saved = await firstValueFrom(
        this.dialog
          .open<DeactivateDialog, DeactivateDialogData, SupplierResponse>(DeactivateDialog, {
            ...dialogSize('md'),
            data: { supplier: s }
          })
          .afterClosed()
      );
      if (!saved) return;
      this.toast.success(`partners.page.done.${saved.status}`);
      await this.reload();
    });
  }

  /** UC-SUP-009: a blocked supplier goes back to review. */
  protected async reactivate(): Promise<void> {
    const s = this.supplier()!;
    const done = await firstValueFrom(
      this.confirm.confirm({
        title: 'partners.page.confirm.reactivate.title',
        message: `partners.page.confirm.reactivate.${s.status}`,
        params: { name: s.legalName },
        confirmLabel: 'partners.page.confirm.reactivate.confirm',
        icon: 'restart_alt',
        action: () => firstValueFrom(this.api.reactivateSupplier({ path: { id: s.id }, header: { 'If-Match': `"${s.version}"` } })),
        refresh: () => this.reload()
      })
    );
    if (!done) return;
    this.toast.success(s.status === 'BLOQUEADO' ? 'partners.page.done.toReview' : 'partners.page.done.reactivated');
  }

  private async confirmAndRun(
    step: 'validate' | 'approve',
    done: string,
    run: (id: string, ifMatch: string) => ReturnType<SupApi['validateSupplier']>
  ): Promise<void> {
    const s = this.supplier()!;
    const confirmed = await firstValueFrom(
      this.confirm.confirm({
        title: `partners.page.confirm.${step}.title`,
        message: `partners.page.confirm.${step}.message`,
        params: { name: s.legalName },
        confirmLabel: `partners.page.confirm.${step}.confirm`,
        icon: step === 'validate' ? 'fact_check' : 'verified',
        action: () => firstValueFrom(run(s.id, `"${s.version}"`)),
        refresh: () => this.reload()
      })
    );
    if (!confirmed) {
      // A refusal is shown in the dialog; a stale supplier is reloaded either way.
      await this.reload();
      return;
    }
    this.toast.success(done);
  }

  /** The supplier's own account, or the system account of [role] that applies when it has none (BR-SUP-006). */
  private account(own: SupplierRef | null | undefined, role: string | null): string {
    if (own) return this.refText(own);
    if (role === null) return this.t('page.none');
    const system = this.systemAccounts();
    if (system === null) return this.t('page.systemAccountUnnamed');
    const account = system.find((item) => item.role === role)?.account;
    return account ? this.t('page.systemAccount', { code: account.code, name: account.name }) : this.t('page.noSystemAccount');
  }

  /** One bank line (PARTNERS-11): the list's name, with the typed one only when it differs. */
  private bank(s: SupplierResponse): string | null {
    const list = s.bankCode ? bankName(s.bankCode) : null;
    const typed = s.bankName?.trim() || null;
    if (list && typed && typed.toLowerCase() !== list.toLowerCase()) return this.t('fields.bankRegisteredAs', { list, typed });
    return list ?? typed;
  }

  private refText(ref: SupplierRef): string {
    return `${ref.code} ${ref.name}`;
  }

  private yesNo(value: boolean): string {
    return this.t(value ? 'page.yes' : 'page.no');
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
