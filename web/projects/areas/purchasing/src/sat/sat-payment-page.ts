import { ChangeDetectionStrategy, Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { Router, RouterLink } from '@angular/router';
import type { SatPaymentResponse } from '@bba/api';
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
  InfoTipComponent,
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
import { SAT_REASON_LENGTH, SAT_REFERENCE_LENGTH, monthOf, monthText, satActionsOf } from '../isr-rules';
import { PAYMENT_TONE, type PaymentActionState, paymentTimeline } from '../payment-rules';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; payment: SatPaymentResponse };

/** Refusals of an approval whose advice the dialog cannot hold: said on the page once the dialog is closed (UC-PAY-021). */
const ADVISED = ['JRN_PERIOD_CLOSED', 'JRN_PERIOD_MISSING'];

/**
 * A payment to SAT's page (UC-PAY-019): the header facts (the month, the bank account and the ledger account it credits, BancaSAT's
 * reference with who completed it and when, the date, the notes), its approval (`bba-stepper`), its entry and reversal, a rejection's
 * or a void's reason and the withholdings it pays, each with its supplier, invoice, base, amount and certificate. "Aprobar" and
 * "Rechazar" (UC-PAY-021, UC-PAY-022) on a pending payment for who holds `payment.approve`, disabled for its preparer (BR-APR-002);
 * "Anular" (UC-PAY-023) on a posted one for who holds `payment.void`, disabled for its preparer (BR-APR-007); "Completar referencia
 * bancaria" or "Cambiar referencia" (UC-PAY-024) on a posted one for who holds `payment_reference.update`. Every action sends the
 * version on screen as `If-Match`; a refusal is said in the dialog, and the page then shows what is stored now.
 */
@Component({
  selector: 'bba-sat-payment-page',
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
    InfoTipComponent,
    ReasonComponent
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'purchasing.satPage.loading' | translate" />
      }
      @case ('error') {
        <bba-page-header [back]="backTo" [title]="'purchasing.sat.title' | translate" />
        <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
      }
      @default {
        @if (payment(); as p) {
          <bba-page-header
            [back]="backTo"
            [title]="p.number"
            [subtitle]="
              p.kind === 'IMPUESTO'
                ? ('purchasing.satPage.subtitleTax'
                  | translate: { type: taxTypeLabel(p.taxType), month: monthLabel(p.periodMonth), date: date(p.paymentDate) })
                : ('purchasing.satPage.subtitle' | translate: { month: monthLabel(p.periodMonth), date: date(p.paymentDate) })
            "
          >
            <div meta>
              <bba-status-tag data-testid="sat-status" [tone]="tone()" [label]="statusLabel(p.status)" />
            </div>
          </bba-page-header>

          @if (advice(); as advised) {
            <bba-banner tone="warning" data-testid="refusal-advice">{{ advised.key | translate: advised.params }}</bba-banner>
          }
          @if (p.status === 'RECHAZADO') {
            <bba-banner tone="danger" data-testid="rejection">{{
              'purchasing.satPage.rejected'
                | translate: { reason: p.round.rejectionReason ?? '', name: p.decidedBy?.name ?? '', date: instant(p.decidedAt ?? '') }
            }}</bba-banner>
          }
          @if (p.status === 'ANULADO') {
            <bba-banner tone="info" data-testid="voided-note">{{
              'purchasing.satPage.voided'
                | translate
                  : {
                      date: instant(p.voidedAt ?? ''),
                      name: p.voidedBy?.name ?? '',
                      reason: p.voidReason ?? '',
                      reversal: p.reversal?.number ?? ''
                    }
            }}</bba-banner>
          }
          @if (p.status === 'CONTABILIZADO' && !p.reference) {
            <bba-banner tone="warning" data-testid="no-reference">{{ 'purchasing.satPage.noReference' | translate }}</bba-banner>
          }

          @if (anyAction()) {
            <div class="actions" data-testid="sat-actions">
              @if (actions().approve.show) {
                <bba-button
                  variant="filled"
                  icon="check_circle"
                  data-testid="approve"
                  [label]="'purchasing.satPage.approve' | translate"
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
                  [label]="'purchasing.satPage.reject' | translate"
                  [disabled]="barred(actions().reject)"
                  (clicked)="reject(p)"
                />
              }
              @if (actions().void.show) {
                <bba-button
                  variant="outlined"
                  tone="warn"
                  icon="block"
                  data-testid="void-payment"
                  [label]="'purchasing.satPage.void' | translate"
                  [disabled]="barred(actions().void)"
                  (clicked)="voidPayment(p)"
                />
              }
              @if (actions().reference) {
                <bba-button
                  variant="outlined"
                  icon="edit"
                  data-testid="complete-reference"
                  [label]="(p.reference ? 'purchasing.satPage.changeReference' : 'purchasing.satPage.completeReference') | translate"
                  (clicked)="reference(p)"
                />
                @if (!p.reference) {
                  <bba-info-tip text="purchasing.satPage.referenceTip" [topic]="'purchasing.sat.reference' | translate" />
                }
              }
            </div>
            @if (barredNote(); as key) {
              <bba-reason data-testid="barred" [text]="key" />
            }
          }

          <div class="sections">
            <bba-card [heading]="'purchasing.satPage.data' | translate">
              <bba-key-value data-testid="sat-data" [items]="data()" />
            </bba-card>
            <div class="column">
              <bba-card [heading]="'purchasing.satPage.approval' | translate">
                <bba-stepper data-testid="timeline" [label]="'purchasing.satPage.timeline' | translate" [steps]="timeline()" />
              </bba-card>
              <bba-card [heading]="'purchasing.satPage.accounting' | translate">
                <dl class="facts">
                  <div>
                    <dt class="text-caption">{{ 'purchasing.sat.entry' | translate }}</dt>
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
                        <span class="text-secondary" data-testid="no-entry">{{ 'purchasing.satPage.noEntry' | translate }}</span>
                      }
                    </dd>
                  </div>
                  @if (p.reversal; as reversal) {
                    <div>
                      <dt class="text-caption">{{ 'purchasing.satPage.reversal' | translate }}</dt>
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
                    <dt class="text-caption">{{ 'purchasing.sat.total' | translate }}</dt>
                    <dd class="amount" data-testid="sat-total">Q {{ money(p.total) }}</dd>
                  </div>
                  <div>
                    <dt class="text-caption">{{ 'purchasing.sat.lines' | translate }}</dt>
                    <dd data-testid="sat-line-count">{{ p.lineCount }}</dd>
                  </div>
                </dl>
              </bba-card>
            </div>
          </div>

          @if (p.kind === 'IMPUESTO' || p.kind === 'DUCA') {
            <!-- UC-PAY-019 as revised (slice 14h): another tax's one line, the account its entry debits; a DUCA's too (slice 16f). -->
            <bba-card [heading]="'purchasing.satPage.taxLine' | translate">
              <bba-key-value data-testid="sat-tax-line" [items]="taxLine()" />
            </bba-card>
          } @else {
            <bba-card [heading]="'purchasing.satPage.lines' | translate">
              <bba-table data-testid="sat-lines" [label]="'purchasing.satPage.lines' | translate">
                <thead>
                  <tr>
                    <th scope="col">{{ 'purchasing.isr.supplierColumn' | translate }}</th>
                    <th scope="col" class="hide-xs">{{ 'purchasing.isr.nit' | translate }}</th>
                    <th scope="col">{{ 'purchasing.isr.invoice' | translate }}</th>
                    <th scope="col" class="hide-xs">{{ 'purchasing.isr.payment' | translate }}</th>
                    <th scope="col" class="hide-xs">{{ 'purchasing.isr.date' | translate }}</th>
                    <th scope="col" class="num hide-xs">{{ 'purchasing.isr.base' | translate }}</th>
                    <th scope="col" class="num">{{ 'purchasing.isr.amount' | translate }}</th>
                    <th scope="col" class="hide-xs">{{ 'purchasing.isr.certificate' | translate }}</th>
                  </tr>
                </thead>
                <tbody>
                  @for (line of withholdingLines(); track line.lineNo) {
                    <tr [attr.data-line]="line.lineNo" [attr.data-invoice]="line.withholding.invoice.number">
                      <th scope="row" class="supplier-cell">{{ line.withholding.supplier.legalName }}</th>
                      <td class="mono hide-xs">{{ line.withholding.supplier.nit ?? '—' }}</td>
                      <td class="mono cell-nowrap">
                        @if (canInvoices) {
                          <a
                            class="link"
                            data-testid="invoice-link"
                            [routerLink]="['/compras/facturas', line.withholding.invoice.id]"
                            [state]="origin.from()"
                            >{{ line.withholding.invoice.number }}</a
                          >
                        } @else {
                          {{ line.withholding.invoice.number }}
                        }
                      </td>
                      <td class="mono cell-nowrap hide-xs">
                        @if (line.withholding.paymentNumber && line.withholding.paymentId) {
                          <a
                            class="link"
                            data-testid="payment-link"
                            [routerLink]="['/compras/pagos', line.withholding.paymentId]"
                            [state]="origin.from()"
                            >{{ line.withholding.paymentNumber }}</a
                          >
                        } @else {
                          {{ line.withholding.paymentNumber ?? ('purchasing.isr.atApplication' | translate) }}
                        }
                      </td>
                      <td class="cell-nowrap hide-xs">{{ date(line.withholding.withholdingDate) }}</td>
                      <td class="num cell-nowrap hide-xs">{{ money(line.withholding.base) }}</td>
                      <td class="num cell-nowrap" data-testid="line-amount">{{ money(line.amount) }}</td>
                      <td class="mono hide-xs" data-testid="line-certificate">{{ line.withholding.certificateNumber ?? '—' }}</td>
                    </tr>
                  }
                </tbody>
                <tfoot>
                  <tr class="totals">
                    <th scope="row" colspan="2" class="total-label">{{ 'purchasing.sat.total' | translate }}</th>
                    <td class="hide-xs" colspan="4"></td>
                    <td class="num cell-nowrap" data-testid="lines-total">Q {{ money(p.total) }}</td>
                    <td class="hide-xs"></td>
                  </tr>
                </tfoot>
              </bba-table>
            </bba-card>
          }

          <p class="text-secondary text-caption trail" data-testid="trail">
            {{ 'purchasing.satPage.trail' | translate: { name: p.preparedBy.name ?? '', created: instant(p.createdAt) } }}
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
    .supplier-cell {
      font-weight: var(--font-weight-regular);
    }
    .totals th,
    .totals td {
      font-weight: var(--font-weight-semibold);
      background: var(--bg-sunken);
    }
    .total-label {
      text-align: left;
    }
  `
})
export class SatPaymentPage {
  readonly id = input.required<string>();

  private readonly api = inject(PayApi);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  protected readonly origin = inject(OriginNav);
  /** UX-2: back to the page this one was opened from, else the list (read once: the page may rewrite its own query). */
  protected readonly backTo = this.origin.back({
    url: '/compras/pagos-sat',
    label: this.translate.instant('purchasing.sat.title') as string
  });
  private readonly router = inject(Router);
  private readonly session = inject(SessionStore);

  protected readonly canJournal = this.session.can('journal.read');
  protected readonly canInvoices = this.session.can('supplier_invoice.read');
  protected readonly load = signal<Load>({ state: 'loading' });
  /** The advice of the last refused approval, said once under the header. */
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
  protected readonly actions = computed(() => satActionsOf(this.payment()!, this.me(), (permission) => this.session.can(permission)));
  protected readonly anyAction = computed(() => {
    const a = this.actions();
    return a.approve.show || a.reject.show || a.void.show || a.reference;
  });
  /** The reason the preparer is barred, said once under the actions: deciding (BR-APR-002) or voiding (BR-APR-007). */
  protected readonly barredNote = computed(() => {
    const a = this.actions();
    if ([a.approve, a.reject].some((action) => action.show && action.barred !== null)) return 'purchasing.satPage.barred';
    return a.void.show && a.void.barred !== null ? 'purchasing.satPage.voidBarred' : null;
  });

  protected readonly data = computed<KeyValueItem[]>(() => {
    const p = this.payment()!;
    const bank = p.bankAccount;
    return [
      { label: this.t('sat.kindColumn'), value: this.label(`satKind.${p.kind}`, p.kind) },
      ...(p.taxType ? [{ label: this.t('satForm.taxType'), value: this.label(`satTaxType.${p.taxType}`, p.taxType) }] : []),
      { label: this.t(p.kind === 'IMPUESTO' ? 'satForm.taxMonth' : 'sat.monthColumn'), value: monthText(monthOf(p.periodMonth)) },
      {
        label: this.t('sat.bankAccountColumn'),
        value: `${bank.name} · ${bank.bankName} ${bank.accountNumber}${bank.active ? '' : ` (${this.t('page.inactive').toLowerCase()})`}`
      },
      { label: this.t('payment.ledgerAccount'), value: `${p.bankLedgerAccount.code} ${p.bankLedgerAccount.name}` },
      { label: this.t('payment.method'), value: this.label(`method.${p.method}`, p.method) },
      {
        // One "Referencia BancaSAT": who completed it and when go beside it, not in a second field.
        label: this.t('sat.reference'),
        value: p.reference
          ? p.referenceSetAt
            ? `${p.reference} · ${this.t('satPage.referenceBy', { name: p.referenceSetBy?.name ?? '', when: formatInstant(p.referenceSetAt) })}`
            : p.reference
          : null
      },
      { label: this.t('payment.date'), value: formatDate(p.paymentDate) },
      { label: this.t('order.currency'), value: p.currency },
      { label: this.t('order.notes'), value: p.notes ?? null }
    ];
  });

  protected taxTypeLabel(code: string | null | undefined): string {
    return code ? this.label(`satTaxType.${code}`, code) : '';
  }

  /** A payment of withholdings' lines, each with its withholding (UC-PAY-019). */
  protected readonly withholdingLines = computed(() =>
    (this.payment()?.lines ?? []).flatMap((line) => (line.withholding ? [{ ...line, withholding: line.withholding }] : []))
  );

  /** Another tax's one line: the account its entry debits and the amount (UC-PAY-019 as revised, BR-PAY-030). */
  protected readonly taxLine = computed<KeyValueItem[]>(() => {
    const line = this.payment()?.lines?.[0];
    const duca = line?.duca;
    return [
      ...(duca
        ? [
            { label: this.t('satForm.duca'), value: duca.ducaNumber, mono: true },
            { label: this.t('satPage.ducaFile'), value: duca.fileNumber, mono: true }
          ]
        : []),
      { label: this.t('satForm.account'), value: line?.account ? `${line.account.code} ${line.account.name}` : null },
      { label: this.t('sat.total'), value: line ? `Q ${formatMoney(line.amount)}` : null }
    ];
  });

  protected readonly timeline = computed<StepperStep[]>(() =>
    paymentTimeline(this.payment()!, {
      prepared: this.t('paymentPage.stagePrepared'),
      approval: this.t('paymentPage.stageApproval'),
      by: (name, when) => this.t('page.stepBy', { name: name ?? this.t('page.unknownUser'), when: when ? formatInstant(when) : '' }),
      waiting: this.t('satPage.waiting')
    })
  );

  constructor() {
    effect(() => {
      this.id();
      untracked(() => void this.reload());
    });
  }

  protected barred(action: PaymentActionState): boolean {
    return action.show && action.barred !== null;
  }

  protected statusLabel(status: string): string {
    return this.label(`paymentStatus.${status}`, status);
  }

  protected entryStatusLabel(status: string): string {
    return this.label(`entryStatus.${status}`, status);
  }

  protected monthLabel(iso: string): string {
    return monthText(monthOf(iso));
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

  protected async reload(): Promise<void> {
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      this.load.set({ state: 'ready', payment: await firstValueFrom(this.api.getSatPayment({ path: { id: this.id() } })) });
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  /** UC-PAY-021: the confirmation names the month, the total and the bank account, and says the payment posts now. */
  protected approve(p: SatPaymentResponse): Promise<void> {
    return this.run(
      {
        title: 'purchasing.satPage.confirm.approve.title',
        message: 'purchasing.satPage.confirm.approve.message',
        warning: 'purchasing.satPage.confirm.approve.warning',
        params: this.params(p),
        confirmLabel: 'purchasing.satPage.confirm.approve.confirm',
        icon: 'check_circle',
        action: () => this.api.approveSatPayment({ path: { id: p.id }, header: { 'If-Match': `"${p.version}"` } })
      },
      (saved) => ({ key: 'purchasing.satPage.done.approved', params: { number: saved.number, entry: saved.entry?.number ?? '' } })
    );
  }

  /** UC-PAY-022: a required reason; the withholdings are pending to SAT again. */
  protected reject(p: SatPaymentResponse): Promise<void> {
    return this.run(
      {
        title: 'purchasing.satPage.confirm.reject.title',
        message: 'purchasing.satPage.confirm.reject.message',
        params: this.params(p),
        tone: 'warn',
        confirmLabel: 'purchasing.satPage.confirm.reject.confirm',
        icon: 'cancel',
        reason: { label: 'purchasing.satPage.confirm.reject.reason', maxLength: SAT_REASON_LENGTH },
        action: (reason) =>
          this.api.rejectSatPayment({ path: { id: p.id }, header: { 'If-Match': `"${p.version}"` } }, { reason: reason.trim() })
      },
      () => ({ key: 'purchasing.satPage.done.rejected', params: {} })
    );
  }

  /** UC-PAY-023: the entry is reversed and the withholdings are pending to SAT again; the payment stays as annulled. */
  protected voidPayment(p: SatPaymentResponse): Promise<void> {
    return this.run(
      {
        title: 'purchasing.satPage.confirm.void.title',
        message: 'purchasing.satPage.confirm.void.message',
        warning: 'purchasing.satPage.confirm.void.warning',
        params: { ...this.params(p), entry: p.entry?.number ?? '' },
        tone: 'warn',
        confirmLabel: 'purchasing.satPage.confirm.void.confirm',
        icon: 'block',
        reason: { label: 'purchasing.satPage.confirm.void.reason', maxLength: SAT_REASON_LENGTH },
        // 10a (BR-TRE-013): a void refused because its entry is reconciled in a closed month links to that month's reconciliation.
        errorLink: reconciledVoidLink(this.session.can('bank.read')),
        action: (reason) =>
          this.api.voidSatPayment({ path: { id: p.id }, header: { 'If-Match': `"${p.version}"` } }, { reason: reason.trim() })
      },
      () => ({ key: 'purchasing.satPage.done.voided', params: {} })
    );
  }

  /** UC-PAY-024: BancaSAT's reference typed on one line; until its entry is matched in a bank reconciliation it can be changed. */
  protected reference(p: SatPaymentResponse): Promise<void> {
    return this.run(
      {
        title: p.reference ? 'purchasing.satPage.confirm.reference.titleChange' : 'purchasing.satPage.confirm.reference.title',
        message: p.reference ? 'purchasing.satPage.confirm.reference.messageChange' : 'purchasing.satPage.confirm.reference.message',
        params: { ...this.params(p), current: p.reference ?? '' },
        confirmLabel: 'purchasing.satPage.confirm.reference.confirm',
        icon: 'edit',
        reason: { label: 'purchasing.satPage.confirm.reference.label', maxLength: SAT_REFERENCE_LENGTH, singleLine: true },
        action: (text) =>
          this.api.updateSatPaymentBankReference(
            { path: { id: p.id }, header: { 'If-Match': `"${p.version}"` } },
            { reference: text.trim() }
          )
      },
      (saved) => ({ key: 'purchasing.satPage.done.reference', params: { reference: saved.reference ?? '' } })
    );
  }

  /**
   * Confirms and runs an action: the confirmation runs the request and says a refusal inline; afterwards the page says the advice a
   * refusal needs and shows what is stored now (after a `412` or a `409` it is the payment someone else changed).
   */
  private async run(
    options: Omit<Parameters<ConfirmDialogService['confirm']>[0], 'action' | 'errorParams'> & {
      action: (reason: string) => Observable<SatPaymentResponse>;
    },
    done: (saved: SatPaymentResponse) => { key: string; params: Record<string, unknown> }
  ): Promise<void> {
    const answer: { saved: SatPaymentResponse | null; refused: ApiError | null } = { saved: null, refused: null };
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
      this.advice.set({ key: `purchasing.satPage.advice.${answer.refused.code}`, params: this.refusalParams(answer.refused) });
    }
    await this.reload();
  }

  /** A refusal's params as its text shows them: statuses in words, cents as money. */
  private refusalParams(error: ApiError): Record<string, unknown> {
    const params = { ...error.params } as Record<string, unknown>;
    if (typeof params['status'] === 'string') params['status'] = this.statusLabel(params['status']);
    for (const name of ['total', 'amount']) {
      if (typeof params[name] === 'number') params[name] = formatMoney(params[name] as number);
    }
    if (error.code === 'JRN_PERIOD_CLOSED' && typeof params['month'] === 'number') {
      params['period'] = `${String(params['month']).padStart(2, '0')}/${String(params['year'] ?? '')}`;
    }
    return params;
  }

  private params(p: SatPaymentResponse): Record<string, unknown> {
    return {
      number: p.number,
      month: monthText(monthOf(p.periodMonth)),
      total: formatMoney(p.total),
      count: p.lineCount,
      bank: p.bankAccount.name,
      date: formatDate(p.paymentDate)
    };
  }

  private label(key: string, raw: string): string {
    const full = `purchasing.${key}`;
    const text = this.translate.instant(full) as string;
    return text === full ? raw : text;
  }

  private t(key: string, params?: Record<string, unknown>): string {
    return this.translate.instant(`purchasing.${key}`, params) as string;
  }
}
