import { ChangeDetectionStrategy, Component, computed, inject, input } from '@angular/core';
import { MatDialog } from '@angular/material/dialog';
import { RouterLink } from '@angular/router';
import type { OrderRevisionView, PurchaseOrderResponse } from '@bba/api';
import { PurApi } from '@bba/api/pur';
import { OriginNav, SessionStore, ActionLock } from '@bba/core';
import {
  ButtonComponent,
  CardComponent,
  ConfirmDialogService,
  dialogSize,
  formatInstant,
  formatMoney,
  formatQuantity,
  ReasonComponent,
  StatusTagComponent,
  StepperComponent,
  type StepperStep,
  TableComponent,
  ToastService
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { type Observable, firstValueFrom } from 'rxjs';
import {
  type ActionState,
  REASON_LENGTH,
  REVISION_TONE,
  type RevisionActions,
  canProposeRevision,
  revisionActionsOf,
  timelineOf
} from '../order-rules';
import { BudgetHintComponent, type HintInput, budgetHints, cellOf, revisedLineHint, vatRateOn } from '@bba/widgets';
import { RevisionDialog, type RevisionDialogData } from './revision-dialog';
import { runFromTrigger } from '../run-from-trigger';

/**
 * "Revisiones" on an approved order's page (UC-PUR-002, UC-PUR-011..015; BR-PUR-010; slice 12c stage 5): "Proponer revisión" for
 * who holds `purchase_order.create` while an invoice of the order has its difference rejected and no revision is pending; each
 * revision, newest first, with its status, reason, invoice, revised total and level, the timeline of its round, and its lines
 * before and after; on the pending one, "Revisar", "Autorizar" and "Rechazar" as an order's round (R3, BR-APR-002), and "Retirar"
 * for its proposer. Each action sends the revision's own version as `If-Match` and answers the order, which [refresh] shows.
 */
@Component({
  selector: 'bba-order-revisions',
  imports: [
    RouterLink,
    ButtonComponent,
    BudgetHintComponent,
    CardComponent,
    StatusTagComponent,
    StepperComponent,
    TableComponent,
    TranslatePipe,
    ReasonComponent
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-card data-testid="order-revisions" [heading]="'purchasing.revision.heading' | translate">
      <div class="stack">
        @if (order().pendingRevision; as pending) {
          <p class="note" data-testid="revision-held">{{ 'purchasing.revision.held' | translate: { number: pending } }}</p>
        }
        @if (canPropose()) {
          <div>
            <bba-button
              variant="outlined"
              icon="edit"
              data-testid="propose-revision"
              [label]="'purchasing.revision.propose' | translate"
              [disabled]="lock().running()"
              (clicked)="propose()"
            />
          </div>
        }
        @if (revisions().length === 0) {
          <p class="text-secondary note" data-testid="no-revisions">{{ 'purchasing.revision.none' | translate }}</p>
        }
        @for (revision of revisions(); track revision.number) {
          <section class="revision" [attr.data-revision]="revision.number">
            <div class="head">
              <h3 class="title">{{ 'purchasing.revision.title' | translate: { number: revision.number } }}</h3>
              <bba-status-tag
                data-testid="revision-status"
                [tone]="tone(revision)"
                [label]="label('revisionStatus.' + revision.status, revision.status)"
              />
            </div>
            <p class="note">
              {{ 'purchasing.revision.summary' | translate: summary(revision) }}
              @if (canInvoices) {
                <a
                  class="mono link"
                  data-testid="revision-invoice"
                  [routerLink]="['/compras/facturas', revision.invoice.id]"
                  [state]="origin.from()"
                  >{{ revision.invoice.number }}</a
                >
              } @else {
                <span class="mono">{{ revision.invoice.number }}</span>
              }
            </p>
            <p class="note text-secondary">{{ 'purchasing.revision.reason' | translate: { reason: revision.reason } }}</p>
            <bba-stepper [label]="'purchasing.revision.timeline' | translate" [steps]="timeline(revision)" />
            <bba-table data-testid="revision-lines" [label]="'purchasing.revision.lines' | translate: { number: revision.number }">
              <thead>
                <tr>
                  <th scope="col" class="num">{{ 'purchasing.line.no' | translate }}</th>
                  <th scope="col" class="item">{{ 'purchasing.line.item' | translate }}</th>
                  <th scope="col" class="num">{{ 'purchasing.revision.quantityBefore' | translate }}</th>
                  <th scope="col" class="num">{{ 'purchasing.revision.quantityAfter' | translate }}</th>
                  <th scope="col" class="num">{{ 'purchasing.revision.priceBefore' | translate }}</th>
                  <th scope="col" class="num">{{ 'purchasing.revision.priceAfter' | translate }}</th>
                </tr>
              </thead>
              <tbody>
                @for (line of revision.lines; track line.lineNo) {
                  <tr [attr.data-line]="line.lineNo" [class.changed]="lineChanged(line)">
                    <td class="num">{{ line.lineNo }}</td>
                    <th scope="row" class="item">
                      @if (line.product; as product) {
                        <span class="mono">{{ product.code }}</span> {{ product.name }}
                      } @else {
                        {{ line.description }}
                      }
                      @if (line.baseQuantityBefore === null || line.baseQuantityBefore === undefined) {
                        <span class="text-secondary text-caption"> · {{ 'purchasing.revision.newLine' | translate }}</span>
                      }
                      @if (revision.number === pendingNumber()) {
                        <bba-budget-hint [hint]="hints().get($index)" />
                      }
                    </th>
                    <td class="num cell-nowrap">{{ before(line.baseQuantityBefore) }}</td>
                    <td class="num cell-nowrap" data-testid="revision-quantity">{{ quantity(line.baseQuantity) }}</td>
                    <td class="num cell-nowrap">{{ priceBefore(line.unitPriceBefore) }}</td>
                    <td class="num cell-nowrap" data-testid="revision-price">{{ money(line.unitPrice) }}</td>
                  </tr>
                }
              </tbody>
            </bba-table>
            @if (actionsOf(revision); as a) {
              @if (a.review.show || a.approve.show || a.reject.show || a.withdraw.show) {
                <div class="actions" data-testid="revision-actions">
                  @if (a.review.show) {
                    <bba-button
                      variant="filled"
                      icon="fact_check"
                      data-testid="revision-review"
                      [label]="'purchasing.page.review' | translate"
                      [disabled]="lock().running() || barred(a.review)"
                      (clicked)="review(revision)"
                    />
                  }
                  @if (a.approve.show) {
                    <bba-button
                      variant="filled"
                      icon="verified"
                      data-testid="revision-approve"
                      [label]="'purchasing.page.approve' | translate"
                      [disabled]="lock().running() || barred(a.approve)"
                      (clicked)="approve(revision)"
                    />
                  }
                  @if (a.reject.show) {
                    <bba-button
                      variant="outlined"
                      tone="warn"
                      icon="cancel"
                      data-testid="revision-reject"
                      [label]="'purchasing.page.reject' | translate"
                      [disabled]="lock().running() || barred(a.reject)"
                      (clicked)="reject(revision)"
                    />
                  }
                  @if (a.withdraw.show) {
                    <bba-button
                      variant="text"
                      icon="undo"
                      data-testid="revision-withdraw"
                      [label]="'purchasing.revision.withdraw' | translate"
                      [disabled]="lock().running()"
                      (clicked)="withdraw(revision)"
                    />
                  }
                </div>
                @if (barredNote(a); as key) {
                  <bba-reason data-testid="revision-barred" [text]="key" />
                }
              }
            }
          </section>
        }
      </div>
    </bba-card>
  `,
  styles: `
    .stack,
    .revision {
      display: flex;
      flex-direction: column;
      gap: var(--space-3);
    }
    .revision + .revision {
      border-top: 1px solid var(--border);
      padding-top: var(--space-3);
    }
    .head {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: var(--space-2);
    }
    .title {
      margin: 0;
      font-size: var(--font-size-body);
      font-weight: var(--font-weight-semibold);
    }
    .note {
      margin: 0;
    }
    .actions {
      display: flex;
      flex-wrap: wrap;
      gap: var(--space-2);
    }
    .item {
      min-width: 12rem;
      font-weight: var(--font-weight-regular);
    }
    .changed td,
    .changed th {
      font-weight: var(--font-weight-semibold);
    }
  `
})
export class OrderRevisions {
  readonly order = input.required<PurchaseOrderResponse>();
  /** The page's lock: a proposal and the order's own actions must not overlap. */
  readonly lock = input.required<ActionLock>();
  /** Shows the order an action answered, if any, then reads it again. */
  readonly refresh = input.required<(saved: PurchaseOrderResponse | null) => Promise<void>>();

  private readonly api = inject(PurApi);
  protected readonly origin = inject(OriginNav);
  private readonly dialog = inject(MatDialog);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  private readonly session = inject(SessionStore);

  protected readonly canInvoices = this.session.can('supplier_invoice.read');
  protected readonly revisions = computed(() => this.order().revisions ?? []);
  protected readonly pendingNumber = computed(() => this.order().pendingRevision ?? null);
  /**
   * BR-REP-034 (UC-PUR-011 A2): the pending revision's lines whose amount rises get the hint of their own cell for their whole
   * revised base, less what the order's posted invoices billed there (the server's, UC-REP-040 A6; the lines of a revision answer
   * their `cell`, BR-PUR-027).
   */
  private readonly hintInput = computed<HintInput | null>(() => {
    const order = this.order();
    const pending = (order.revisions ?? []).find((revision) => revision.number === order.pendingRevision);
    if (!pending) return null;
    const rate = vatRateOn(order.orderDate);
    return {
      date: order.orderDate,
      document: { type: 'PURCHASE_ORDER', id: order.id },
      lines: pending.lines.map((line) => {
        const before = (order.lines ?? []).find((item) => item.lineNo === line.lineNo)?.amount ?? 0;
        return revisedLineHint(before, line.amount, cellOf(line.cell), rate);
      })
    };
  });
  protected readonly hints = budgetHints(() => this.hintInput());
  protected readonly canPropose = computed(() => canProposeRevision(this.order(), (permission) => this.session.can(permission)));

  protected actionsOf(revision: OrderRevisionView): RevisionActions {
    return revisionActionsOf(revision, this.session.me()?.user.id ?? null, (permission) => this.session.can(permission));
  }

  protected barred(action: ActionState): boolean {
    return action.show && action.barred !== null;
  }

  protected barredNote(a: RevisionActions): string | null {
    for (const action of [a.review, a.approve, a.reject]) {
      if (action.show && action.barred) return `purchasing.revision.barred.${action.barred}`;
    }
    return null;
  }

  protected tone(revision: OrderRevisionView) {
    return REVISION_TONE[revision.status] ?? 'neutral';
  }

  protected summary(revision: OrderRevisionView): Record<string, unknown> {
    return {
      total: formatMoney(revision.total),
      level: revision.approvalLevel,
      name: revision.creator.name ?? this.t('page.unknownUser'),
      when: formatInstant(revision.createdAt)
    };
  }

  /** The revision's round as the order's timeline shows a round (Carga, then its one or two steps). */
  protected timeline(revision: OrderRevisionView): StepperStep[] {
    // A revision's statuses are an order's, but for RETIRADA: its round ended without a decision, as a cancelled order's.
    return timelineOf({
      status: revision.status === 'RETIRADA' ? 'CANCELADA' : revision.status,
      approvalLevel: revision.approvalLevel,
      rounds: revision.rounds
    }).map((view) => ({
      label: this.t(`stage.${view.stage}`),
      state: view.state,
      detail: view.step
        ? this.t('page.stepBy', { name: view.step.actor.name ?? this.t('page.unknownUser'), when: formatInstant(view.step.occurredAt) })
        : null,
      note: view.state === 'rejected' ? (view.step?.reason ?? null) : null
    }));
  }

  protected lineChanged(line: OrderRevisionView['lines'][number]): boolean {
    return line.baseQuantityBefore == null || line.baseQuantityBefore !== line.baseQuantity || line.unitPriceBefore !== line.unitPrice;
  }

  protected before(thousandths: number | null | undefined): string {
    return thousandths == null ? '—' : formatQuantity(thousandths);
  }

  protected priceBefore(cents: number | null | undefined): string {
    return cents == null ? '—' : formatMoney(cents);
  }

  protected quantity(thousandths: number): string {
    return formatQuantity(thousandths);
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  /** UC-PUR-011: the form in a dialog; the order it answers is shown. */
  protected propose(): Promise<void> {
    return runFromTrigger(this.lock(), async () => {
      const saved = await firstValueFrom(
        this.dialog
          .open<RevisionDialog, RevisionDialogData, PurchaseOrderResponse | 'reload'>(RevisionDialog, {
            ...dialogSize('lg'),
            data: { order: this.order() }
          })
          .afterClosed()
      );
      if (saved === 'reload') await this.refresh()(null);
      else if (saved) {
        this.toast.success('purchasing.revision.done.proposed', { number: saved.pendingRevision ?? '' });
        await this.refresh()(saved);
      }
    });
  }

  /** UC-PUR-012: approves a level-1 revision, or validates a level-3 one. */
  protected review(revision: OrderRevisionView): Promise<void> {
    return this.run(revision, 'review', revision.round?.stepCount === 1 ? 'approves' : 'passes', (header) =>
      // write-lock-ignore: the callback runs as the `action` of run()'s confirmation
      this.api.reviewPurchaseOrderRevision({ path: { id: this.order().id, number: String(revision.number) }, header })
    );
  }

  /** UC-PUR-013: applies the revision to the order. */
  protected approve(revision: OrderRevisionView): Promise<void> {
    return this.run(revision, 'approve', 'message', (header) =>
      // write-lock-ignore: the callback runs as the `action` of run()'s confirmation
      this.api.approvePurchaseOrderRevision({ path: { id: this.order().id, number: String(revision.number) }, header })
    );
  }

  /** UC-PUR-014: a reason; the order stays as it was. */
  protected reject(revision: OrderRevisionView): Promise<void> {
    return this.run(revision, 'reject', 'message', (header, reason) =>
      // write-lock-ignore: the callback runs as the `action` of run()'s confirmation
      this.api.rejectPurchaseOrderRevision(
        { path: { id: this.order().id, number: String(revision.number) }, header },
        { reason: reason.trim() }
      )
    );
  }

  /** UC-PUR-015: its proposer only; the order stays as it was. */
  protected withdraw(revision: OrderRevisionView): Promise<void> {
    return this.run(revision, 'withdraw', 'message', (header) =>
      // write-lock-ignore: the callback runs as the `action` of run()'s confirmation
      this.api.withdrawPurchaseOrderRevision({ path: { id: this.order().id, number: String(revision.number) }, header })
    );
  }

  private async run(
    revision: OrderRevisionView,
    action: 'review' | 'approve' | 'reject' | 'withdraw',
    message: string,
    request: (header: { 'If-Match': string }, reason: string) => Observable<PurchaseOrderResponse>
  ): Promise<void> {
    const answer: { saved: PurchaseOrderResponse | null } = { saved: null };
    const warn = action === 'reject' || action === 'withdraw';
    const confirmed = await firstValueFrom(
      this.confirm.confirm({
        title: `purchasing.revision.confirm.${action}.title`,
        message: `purchasing.revision.confirm.${action}.${message}`,
        params: { number: revision.number, order: this.order().number, ...this.summary(revision) },
        tone: warn ? 'warn' : 'default',
        confirmLabel: `purchasing.revision.confirm.${action}.confirm`,
        icon: action === 'review' ? 'fact_check' : action === 'approve' ? 'verified' : action === 'reject' ? 'cancel' : 'undo',
        ...(action === 'reject' ? { reason: { label: 'purchasing.revision.confirm.reject.reason', maxLength: REASON_LENGTH } } : {}),
        action: async (reason) => {
          answer.saved = await firstValueFrom(request({ 'If-Match': `"${revision.version}"` }, reason));
        },
        refresh: () => this.refresh()(null)
      })
    );
    if (!confirmed && !answer.saved) {
      // Dismissed, or refused (said in the confirmation: a 412 or a 409, the revision or the order changed): read it again.
      await this.refresh()(null);
    } else if (answer.saved) {
      const saved = answer.saved;
      const now = saved.revisions?.find((r) => r.number === revision.number)?.status ?? '';
      this.toast.success(`purchasing.revision.done.${action}`, {
        number: revision.number,
        status: this.label('revisionStatus.' + now, now)
      });
    }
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
