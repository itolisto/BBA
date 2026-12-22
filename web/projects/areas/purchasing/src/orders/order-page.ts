import { DOCUMENT, Location } from '@angular/common';
import { ChangeDetectionStrategy, Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { Router, RouterLink } from '@angular/router';
import type { BudgetCellView, PurchaseOrderResponse } from '@bba/api';
import { PurApi } from '@bba/api/pur';
import { type ApiError, OriginNav, SessionStore, errorKey, toApiError, ActionLock } from '@bba/core';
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
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { BudgetHintComponent, type HintInput, baseOf, budgetHints, cellLabel, cellOf, vatRateOn } from '@bba/widgets';
import { type Observable, firstValueFrom } from 'rxjs';
import { INVOICE_TONE } from '../invoice-rules';
import {
  type ActionState,
  INVOICEABLE,
  ORDER_TONE,
  REASON_LENGTH,
  REVISABLE,
  actionsOf,
  packQuantity,
  quoteNeeded,
  timelineOf
} from '../order-rules';
import { OrderRevisions } from './order-revisions';

/** The statuses of an order that still waits for its approval: the budget hint is for the decision (BR-REP-034). */
const HINTED: readonly string[] = ['BORRADOR', 'PENDIENTE_REVISION', 'PENDIENTE_AUTORIZACION'];

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; order: PurchaseOrderResponse };

/** What the new-order page hands over when the draft was saved but its submission was refused (UC-PUR-003 A1). */
export interface SubmitRefusal {
  readonly code: string;
  readonly params: Record<string, unknown>;
}

/**
 * A purchase order's page (UC-PUR-002): the header facts, the lines with their amounts, the total with IVA, the level and the steps
 * it needs, the timeline of its approval (Carga, Revisión, and Autorización for level 2 and 3) with who and when, a rejection's or
 * a cancellation's reason, and the actions the status, the user's permissions, the level and the round allow (`actionsOf`):
 * Editar, Enviar a revisión and Cancelar for the draft's creator (UC-PUR-004, 005, 009); Revisar and Rechazar pending review
 * (UC-PUR-006, 008); Autorizar and Rechazar pending authorisation (UC-PUR-007, 008); Cancelar orden for an approved one
 * (UC-PUR-009). An action segregation of duties or the level bars is shown disabled with the reason in words under the actions.
 * Every action sends the version on screen as `If-Match`; a refusal (a `412`, a `409`, a `422`) is said in the confirmation and the
 * page then shows what is stored now.
 */
@Component({
  selector: 'bba-order-page',
  imports: [
    RouterLink,
    PageHeaderComponent,
    ButtonComponent,
    CardComponent,
    KeyValueComponent,
    BannerComponent,
    InfoTipComponent,
    StatusTagComponent,
    StepperComponent,
    TableComponent,
    SpinnerComponent,
    ErrorStateComponent,
    OrderRevisions,
    BudgetHintComponent,
    TranslatePipe,
    ReasonComponent
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'purchasing.page.loading' | translate" />
      }
      @case ('error') {
        <bba-page-header [back]="backTo" [title]="'purchasing.list.title' | translate" />
        <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
      }
      @default {
        @if (order(); as o) {
          <bba-page-header
            [back]="backTo"
            [title]="o.number"
            [subtitle]="'purchasing.page.subtitle' | translate: { supplier: o.supplier.legalName, date: date(o.orderDate) }"
          >
            <div meta>
              <bba-status-tag data-testid="order-status" [tone]="tone()" [label]="statusLabel(o.status)" />
            </div>
          </bba-page-header>

          @if (refusal(); as refused) {
            <bba-banner tone="warning" data-testid="submit-refused">{{
              'purchasing.page.submitRefused' | translate: { reason: (refused.key | translate: refused.params) }
            }}</bba-banner>
          }
          @if (o.status === 'RECHAZADA' && o.round?.rejectionReason) {
            <bba-banner tone="danger" data-testid="rejection">{{
              'purchasing.page.rejected' | translate: { reason: o.round.rejectionReason }
            }}</bba-banner>
          }
          @if (o.pendingRevision != null) {
            <bba-banner tone="info" data-testid="pending-revision">
              {{ 'purchasing.page.pendingRevision' | translate: { number: o.pendingRevision } }}
              <bba-button
                variant="text"
                data-testid="to-revision"
                [label]="'purchasing.page.toRevision' | translate"
                (clicked)="toRevisions()"
              />
            </bba-banner>
          }
          @if (o.status === 'CANCELADA') {
            <bba-banner tone="info" data-testid="cancellation">{{
              'purchasing.page.cancelled'
                | translate: { date: instant(o.cancelledAt ?? ''), name: o.cancelledBy?.name ?? '', reason: o.cancelReason ?? '' }
            }}</bba-banner>
          }

          @if (canInvoice()) {
            <div class="actions">
              <bba-button
                variant="filled"
                icon="receipt"
                data-testid="record-invoice"
                [label]="'purchasing.page.recordInvoice' | translate"
                (clicked)="recordInvoice(o)"
              />
            </div>
          }

          @if (anyAction()) {
            <div class="actions" data-testid="order-actions">
              @if (actions().review.show) {
                <bba-button
                  variant="filled"
                  icon="fact_check"
                  data-testid="review"
                  [label]="'purchasing.page.review' | translate"
                  [disabled]="acting.running() || barred(actions().review)"
                  (clicked)="review(o)"
                />
              }
              @if (actions().approve.show) {
                <bba-button
                  variant="filled"
                  icon="verified"
                  data-testid="approve"
                  [label]="'purchasing.page.approve' | translate"
                  [disabled]="acting.running() || barred(actions().approve)"
                  (clicked)="approve(o)"
                />
              }
              @if (actions().submit.show) {
                <bba-button
                  variant="filled"
                  icon="send"
                  data-testid="submit"
                  [label]="'purchasing.page.submit' | translate"
                  [disabled]="acting.running()"
                  (clicked)="submit(o)"
                />
              }
              @if (actions().edit.show) {
                <bba-button
                  variant="outlined"
                  icon="edit"
                  data-testid="edit"
                  [label]="'purchasing.page.edit' | translate"
                  (clicked)="edit(o)"
                />
              }
              @if (actions().reject.show) {
                <bba-button
                  variant="outlined"
                  tone="warn"
                  icon="cancel"
                  data-testid="reject"
                  [label]="'purchasing.page.reject' | translate"
                  [disabled]="acting.running() || barred(actions().reject)"
                  (clicked)="reject(o)"
                />
              }
              @if (actions().cancel.show) {
                <bba-button
                  variant="outlined"
                  tone="warn"
                  icon="block"
                  data-testid="cancel"
                  [label]="(o.status === 'BORRADOR' ? 'purchasing.page.cancel' : 'purchasing.page.cancelApproved') | translate"
                  [disabled]="acting.running()"
                  (clicked)="cancel(o)"
                />
              }
            </div>
            @if (barredNote(); as key) {
              <bba-reason data-testid="barred" [text]="key" />
            }
          }

          <div class="sections">
            <bba-card [heading]="'purchasing.page.approval' | translate">
              <div class="approval">
                <p class="level" data-testid="order-level">
                  <strong>{{ 'purchasing.level.label' | translate: { level: o.approvalLevel } }}</strong>
                  {{ 'purchasing.level.' + o.approvalLevel | translate }}
                </p>
                <bba-stepper data-testid="timeline" [label]="'purchasing.page.timeline' | translate" [steps]="timeline()" />
              </div>
            </bba-card>
            <bba-card [heading]="'purchasing.page.data' | translate">
              <bba-key-value data-testid="order-data" [items]="data()" />
              @if (canSupplier) {
                <p class="partner-link no-print">
                  <a
                    class="link"
                    data-testid="supplier-page-link"
                    [routerLink]="['/socios/proveedores', o.supplier.id]"
                    [state]="origin.from()"
                    >{{ 'purchasing.links.supplier' | translate }}</a
                  >
                </p>
              }
            </bba-card>
          </div>

          <bba-card [heading]="'purchasing.page.lines' | translate">
            <bba-table data-testid="order-lines" [label]="'purchasing.page.lines' | translate">
              <thead>
                <tr>
                  <th scope="col" class="num">{{ 'purchasing.line.no' | translate }}</th>
                  <th scope="col">{{ 'purchasing.line.kind' | translate }}</th>
                  <th scope="col" class="item">{{ 'purchasing.line.item' | translate }}</th>
                  <th scope="col" class="num">{{ 'purchasing.line.quantity' | translate }}</th>
                  <th scope="col" class="num">{{ 'purchasing.line.unitPrice' | translate }}</th>
                  <th scope="col" class="num">{{ 'purchasing.line.amount' | translate }}</th>
                  @if (invoiced()) {
                    <th scope="col" class="num">{{ 'purchasing.line.invoiced' | translate }}</th>
                  }
                  @if (held()) {
                    <th scope="col" class="num">
                      {{ 'purchasing.line.held' | translate
                      }}<bba-info-tip text="purchasing.line.heldTip" [topic]="'purchasing.line.held' | translate" />
                    </th>
                  }
                </tr>
              </thead>
              <tbody>
                @for (line of o.lines ?? []; track line.lineNo) {
                  <tr [attr.data-line]="line.lineNo">
                    <td class="num">{{ line.lineNo }}</td>
                    <td class="cell-nowrap">{{ kindLabel(line.kind) }}</td>
                    <th scope="row" class="item">
                      @if (line.product; as product) {
                        <span class="mono">{{ product.code }}</span> {{ product.name }}
                        @if (!product.active) {
                          <bba-status-tag data-testid="inactive-product" tone="neutral" [label]="'purchasing.page.inactive' | translate" />
                        }
                      }
                      @if (line.description) {
                        <span class="description" [class.text-secondary]="!!line.product">{{ line.description }}</span>
                      }
                      <span class="cell text-caption text-secondary" data-testid="line-cell">
                        {{ 'purchasing.line.cell' | translate }}: {{ cellText(line.cell) }}
                      </span>
                      <bba-budget-hint [hint]="hints().get(line.lineNo - 1)" />
                    </th>
                    <td class="num cell-nowrap" data-testid="line-quantity">{{ lineQuantity(line) }}</td>
                    <td class="num cell-nowrap">{{ money(line.unitPrice) }}</td>
                    <td class="num cell-nowrap" data-testid="line-amount">{{ money(line.amount) }}</td>
                    @if (invoiced()) {
                      <td class="num cell-nowrap" data-testid="line-invoiced">{{ quantity(line.invoicedQuantity) }}</td>
                    }
                    @if (held()) {
                      <td class="num cell-nowrap" data-testid="line-held">{{ quantity(line.heldQuantity) }}</td>
                    }
                  </tr>
                }
              </tbody>
              <tfoot>
                <tr class="totals">
                  <th scope="row" colspan="5">{{ 'purchasing.page.totalIva' | translate }}</th>
                  <td class="num cell-nowrap" data-testid="order-total">Q {{ money(o.total) }}</td>
                  @if (invoiced()) {
                    <td></td>
                  }
                  @if (held()) {
                    <td></td>
                  }
                </tr>
              </tfoot>
            </bba-table>
          </bba-card>

          @if (revisable()) {
            <bba-order-revisions [order]="o" [lock]="acting" [refresh]="revised" />
          }

          @if (o.invoices?.length) {
            <bba-card [heading]="'purchasing.page.invoices' | translate">
              <bba-table data-testid="order-invoices" [label]="'purchasing.page.invoices' | translate">
                <thead>
                  <tr>
                    <th scope="col">{{ 'purchasing.invoice.number' | translate }}</th>
                    <th scope="col">{{ 'purchasing.invoice.date' | translate }}</th>
                    <th scope="col">{{ 'purchasing.invoice.dte' | translate }}</th>
                    <th scope="col" class="num">{{ 'purchasing.invoice.total' | translate }}</th>
                    <th scope="col">{{ 'purchasing.invoice.status' | translate }}</th>
                  </tr>
                </thead>
                <tbody>
                  @for (invoice of o.invoices; track invoice.id) {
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
                      <td class="cell-nowrap">{{ date(invoice.invoiceDate) }}</td>
                      <td class="mono cell-nowrap">{{ invoice.dteSeries }}-{{ invoice.dteNumber }}</td>
                      <td class="num cell-nowrap">{{ money(invoice.total) }}</td>
                      <td>
                        <bba-status-tag
                          data-testid="invoice-status"
                          [tone]="invoiceTone(invoice.status)"
                          [label]="invoiceStatusLabel(invoice.status)"
                        />
                      </td>
                    </tr>
                  }
                </tbody>
              </bba-table>
            </bba-card>
          }

          <p class="text-secondary text-caption trail" data-testid="trail">
            {{ 'purchasing.page.trail' | translate: { name: o.creator.name ?? '', created: instant(o.createdAt) } }}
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
    .cell {
      display: block;
    }
    .actions {
      display: flex;
      flex-wrap: wrap;
      gap: var(--space-2);
    }
    .barred,
    .trail,
    .level {
      margin: 0;
    }
    .sections {
      display: grid;
      grid-template-columns: repeat(auto-fill, minmax(min(26rem, 100%), 1fr));
      gap: var(--space-4);
    }
    .approval {
      display: flex;
      flex-direction: column;
      gap: var(--space-3);
    }
    .item {
      min-width: 14rem;
    }
    tbody .item {
      font-weight: var(--font-weight-regular);
    }
    .item bba-status-tag {
      margin-left: var(--space-2);
    }
    .description {
      display: block;
    }
    .totals th,
    .totals td {
      font-weight: var(--font-weight-semibold);
      background: var(--bg-sunken);
    }
  `
})
export class OrderPage {
  readonly id = input.required<string>();

  private readonly api = inject(PurApi);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  protected readonly origin = inject(OriginNav);
  /** UX-2: back to the page this one was opened from, else the list (read once: the page may rewrite its own query). */
  protected readonly backTo = this.origin.back({
    url: '/compras/ordenes',
    label: this.translate.instant('purchasing.list.title') as string
  });
  private readonly router = inject(Router);
  private readonly session = inject(SessionStore);
  private readonly document = inject(DOCUMENT);
  protected readonly canSupplier = this.session.can('supplier.read');

  /** A write behind a dialog runs until the page shows what is stored: meanwhile every write of the page waits (GEN-10). */
  protected readonly acting = new ActionLock();
  protected readonly load = signal<Load>({ state: 'loading' });
  /** UC-PUR-003 A1: the reason a submission right after the save was refused, said once on arrival. */
  protected readonly refusal = signal<{ key: string; params: Record<string, unknown> } | null>(null);
  protected readonly order = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.order : null;
  });
  protected cellText(cell: BudgetCellView): string {
    return cellLabel(cell, this.t('cell.unassigned'));
  }
  protected readonly tone = computed(() => {
    const o = this.order();
    return o ? (ORDER_TONE[o.status] ?? 'neutral') : 'neutral';
  });
  private readonly me = computed(() => this.session.me()?.user.id ?? null);
  protected readonly actions = computed(() => actionsOf(this.order()!, this.me(), (permission) => this.session.can(permission)));
  protected readonly canInvoices = this.session.can('supplier_invoice.read');
  /**
   * BR-REP-034 (UC-PUR-002 A2): an order still waiting for its approval asks the budget hint for each line's own cell (the API's,
   * BR-PUR-027), with the order's own reservations left out. The answer names no IVA regime, so the base takes the IVA out (BR-PAY-008).
   */
  private readonly hintInput = computed<HintInput | null>(() => {
    const o = this.order();
    if (!o || !HINTED.includes(o.status)) return null;
    const rate = vatRateOn(o.orderDate);
    return {
      date: o.orderDate,
      document: { type: 'PURCHASE_ORDER', id: o.id },
      lines: (o.lines ?? []).map((line) => ({ amount: baseOf(line.amount, true, rate), cell: cellOf(line.cell) }))
    };
  });
  protected readonly hints = budgetHints(() => this.hintInput());
  /** UC-PUR-002, UC-PAY-003 A1: "Registrar factura" on an order an invoice may bill, for who records invoices. */
  protected readonly canInvoice = computed(() => {
    const o = this.order();
    // Not while a revision is pending: the order is held (UC-PAY-003 E20, BR-PUR-010); "Revisiones" says why.
    return !!o && INVOICEABLE.includes(o.status) && o.pendingRevision == null && this.session.can('supplier_invoice.post');
  });
  /** "Facturado" per line once the order is past its approval (BR-PUR-004). */
  protected readonly invoiced = computed(() => {
    const o = this.order();
    return !!o && (INVOICEABLE.includes(o.status) || o.status === 'FACTURADA' || (o.invoices?.length ?? 0) > 0);
  });
  /** "Retenido" per line while a waiting invoice holds part of the order (BR-PAY-021; slice 12c stage 5). */
  /** The banner's link: scrolls to the modification card (PURCHASING-10). */
  protected toRevisions(): void {
    this.document.querySelector('[data-testid="order-revisions"]')?.scrollIntoView({ block: 'start' });
  }

  protected readonly held = computed(() => (this.order()?.lines ?? []).some((line) => line.heldQuantity > 0));
  /** "Revisiones" on a revisable order, or one that has had revisions (BR-PUR-010). */
  protected readonly revisable = computed(() => {
    const o = this.order();
    return !!o && (REVISABLE.includes(o.status) || (o.revisions?.length ?? 0) > 0);
  });
  protected readonly anyAction = computed(() => Object.values(this.actions()).some((action) => action.show));
  /** The first reason the user is barred from an action the page shows, said once under the actions. */
  protected readonly barredNote = computed(() => {
    const a = this.actions();
    for (const action of [a.review, a.approve, a.reject]) {
      if (action.show && action.barred) return `purchasing.page.barred.${action.barred}`;
    }
    return null;
  });

  protected readonly data = computed<KeyValueItem[]>(() => {
    const o = this.order()!;
    const ref = (value: { code: string; name: string; active: boolean } | null | undefined) =>
      value ? `${value.code} ${value.name}${value.active ? '' : ` (${this.t('page.inactive').toLowerCase()})`}` : null;
    return [
      { label: this.t('order.supplier'), value: `${o.supplier.code} ${o.supplier.legalName} · NIT ${o.supplier.nit}` },
      { label: this.t('order.orderDate'), value: formatDate(o.orderDate) },
      { label: this.t('order.requiredDate'), value: formatDate(o.requiredDate) },
      { label: this.t('order.branch'), value: ref(o.branch) },
      { label: this.t('order.costCenter'), value: ref(o.costCenter) },
      { label: this.t('order.businessLine'), value: ref(o.businessLine) },
      { label: this.t('order.quoteReference'), value: o.quoteReference ?? null },
      { label: this.t('order.notes'), value: o.notes ?? null },
      { label: this.t('order.currency'), value: o.currency },
      { label: this.t('order.creator'), value: o.creator.name ?? null }
    ];
  });

  protected readonly timeline = computed<StepperStep[]>(() => {
    const o = this.order()!;
    return timelineOf(o).map((view) => ({
      label: this.t(`stage.${view.stage}`),
      state: view.state,
      detail: view.step
        ? this.t('page.stepBy', { name: view.step.actor.name ?? this.t('page.unknownUser'), when: formatInstant(view.step.occurredAt) })
        : view.state === 'current'
          ? this.t(`waiting.${view.stage}${view.stage === 'authorisation' ? o.approvalLevel : ''}`)
          : null,
      note: view.state === 'rejected' ? (view.step?.reason ?? null) : null
    }));
  });

  constructor() {
    const state = inject(Location).getState() as { submitRefusal?: SubmitRefusal } | null;
    if (state?.submitRefusal) this.refusal.set({ key: errorKey(state.submitRefusal.code), params: state.submitRefusal.params });
    effect(() => {
      this.id();
      untracked(() => void this.reload());
    });
  }

  protected barred(action: ActionState): boolean {
    return action.show && action.barred !== null;
  }

  protected statusLabel(status: string): string {
    return this.label(`status.${status}`, status);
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

  protected invoiceTone(status: keyof typeof INVOICE_TONE) {
    return INVOICE_TONE[status] ?? 'neutral';
  }

  protected invoiceStatusLabel(status: string): string {
    return this.label(`invoiceStatus.${status}`, status);
  }

  /** Opens the record page with the order chosen (UC-PAY-003 A1). */
  protected recordInvoice(o: PurchaseOrderResponse): void {
    void this.origin.open(this.router.createUrlTree(['/compras/facturas/nueva'], { queryParams: { proveedor: o.supplier.id, oc: o.id } }));
  }

  protected edit(o: PurchaseOrderResponse): void {
    void this.origin.open(this.router.createUrlTree(['/compras/ordenes', o.id, 'editar']));
  }

  /** A revision's action answered the order, or was refused: show what it answered, then what is stored now. */
  protected readonly revised = async (saved: PurchaseOrderResponse | null): Promise<void> => {
    if (saved) this.load.set({ state: 'ready', order: saved });
    await this.reload();
  };

  protected async reload(): Promise<void> {
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      this.load.set({ state: 'ready', order: await firstValueFrom(this.api.getPurchaseOrder({ path: { id: this.id() } })) });
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  /** UC-PUR-005: the confirmation shows the total, the level and who acts next, and warns when the quote is missing. */
  protected submit(o: PurchaseOrderResponse): Promise<void> {
    return this.run(
      {
        title: 'purchasing.confirm.submit.title',
        message: 'purchasing.confirm.submit.message',
        ...(quoteNeeded(o.total, o.quoteReference ?? '') ? { warning: 'purchasing.confirm.submit.quote' } : {}),
        params: this.params(o),
        confirmLabel: 'purchasing.confirm.submit.confirm',
        icon: 'send',
        action: () => this.api.submitPurchaseOrder({ path: { id: o.id }, header: { 'If-Match': `"${o.version}"` } })
      },
      () => 'purchasing.done.submitted'
    );
  }

  /** UC-PUR-006: the review of a one-step round (level 1) approves the order; of a two-step round, it goes on to authorisation. */
  protected review(o: PurchaseOrderResponse): Promise<void> {
    return this.run(
      {
        title: 'purchasing.confirm.review.title',
        message: o.round?.stepCount === 1 ? 'purchasing.confirm.review.approves' : 'purchasing.confirm.review.passes',
        params: this.params(o),
        confirmLabel: 'purchasing.confirm.review.confirm',
        icon: 'fact_check',
        action: () => this.api.reviewPurchaseOrder({ path: { id: o.id }, header: { 'If-Match': `"${o.version}"` } })
      },
      (saved) => (saved.status === 'APROBADA' ? 'purchasing.done.approvedByReview' : 'purchasing.done.toAuthorisation')
    );
  }

  /** UC-PUR-007. */
  protected approve(o: PurchaseOrderResponse): Promise<void> {
    return this.run(
      {
        title: 'purchasing.confirm.approve.title',
        message: 'purchasing.confirm.approve.message',
        params: this.params(o),
        confirmLabel: 'purchasing.confirm.approve.confirm',
        icon: 'verified',
        action: () => this.api.approvePurchaseOrder({ path: { id: o.id }, header: { 'If-Match': `"${o.version}"` } })
      },
      () => 'purchasing.done.approved'
    );
  }

  /** UC-PUR-008: a required reason; the order is terminal afterwards. */
  protected reject(o: PurchaseOrderResponse): Promise<void> {
    return this.run(
      {
        title: 'purchasing.confirm.reject.title',
        message: 'purchasing.confirm.reject.message',
        params: this.params(o),
        tone: 'warn',
        confirmLabel: 'purchasing.confirm.reject.confirm',
        icon: 'cancel',
        reason: { label: 'purchasing.confirm.reject.reason', maxLength: REASON_LENGTH },
        action: (reason) =>
          this.api.rejectPurchaseOrder({ path: { id: o.id }, header: { 'If-Match': `"${o.version}"` } }, { reason: reason.trim() })
      },
      () => 'purchasing.done.rejected'
    );
  }

  /** UC-PUR-009: a draft by its creator, or an approved order; the number is kept. The dismiss button reads "Conservar orden". */
  protected cancel(o: PurchaseOrderResponse): Promise<void> {
    return this.run(
      {
        title: 'purchasing.confirm.cancel.title',
        message: 'purchasing.confirm.cancel.message',
        params: this.params(o),
        tone: 'warn',
        confirmLabel: 'purchasing.confirm.cancel.confirm',
        cancelLabel: 'purchasing.confirm.cancel.keep',
        icon: 'block',
        reason: { label: 'purchasing.confirm.cancel.reason', maxLength: REASON_LENGTH },
        action: (reason) =>
          this.api.cancelPurchaseOrder({ path: { id: o.id }, header: { 'If-Match': `"${o.version}"` } }, { reason: reason.trim() })
      },
      () => 'purchasing.done.cancelled'
    );
  }

  /**
   * Confirms and runs an action: the confirmation runs the request and says a refusal inline; afterwards the page shows what is
   * stored now (after a `412` or a `409` it is the order someone else changed).
   */
  private async run(
    options: Omit<Parameters<ConfirmDialogService['confirm']>[0], 'action'> & {
      action: (reason: string) => Observable<PurchaseOrderResponse>;
    },
    done: (saved: PurchaseOrderResponse) => string
  ): Promise<void> {
    const answer: { saved: PurchaseOrderResponse | null } = { saved: null };
    const confirmed = await firstValueFrom(
      this.confirm.confirm({
        ...options,
        action: async (reason) => {
          answer.saved = await firstValueFrom(options.action(reason));
        },
        refresh: () => this.reload()
      })
    );
    this.refusal.set(null);
    if (confirmed && answer.saved) {
      this.toast.success(done(answer.saved));
      this.load.set({ state: 'ready', order: answer.saved });
    } else {
      await this.reload();
    }
  }

  private params(o: PurchaseOrderResponse): Record<string, unknown> {
    return {
      number: o.number,
      supplier: o.supplier.legalName,
      total: formatMoney(o.total),
      level: o.approvalLevel,
      steps: this.t(`level.${o.approvalLevel}`)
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
