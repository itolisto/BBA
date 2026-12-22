import { ChangeDetectionStrategy, Component, computed, inject, input } from '@angular/core';
import type { SupplierInvoiceResponse } from '@bba/api';
import { PayApi } from '@bba/api/pay';
import { SessionStore } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  CardComponent,
  ConfirmDialogService,
  formatInstant,
  formatMoney,
  formatQuantity,
  ReasonComponent,
  TableComponent,
  ToastService
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { type Observable, firstValueFrom } from 'rxjs';
import { VOID_REASON_LENGTH, type WaitingActions, unitPrice, waitingActionsOf } from '../invoice-rules';

type Difference = NonNullable<SupplierInvoiceResponse['differences']>[number];

/**
 * "Diferencias con la orden" on a waiting supplier invoice's page (UC-PAY-002; UC-PAY-012..015; slice 12c stage 5): its differences
 * with its order as they stand now (per line: the price per base unit ordered and invoiced, the pending and the invoiced base
 * units), its rounds with their steps, and the actions the status, the user and the order allow:
 *
 * - "Autorizar" and "Rechazar diferencia" (`supplier_invoice.approve`) while it is PENDIENTE_AUTORIZACION with the differences its
 *   round was opened on; disabled for its recorder (BR-PAY-022). "Autorizar" also waits while the order's revision is pending
 *   (UC-PAY-012 E9, user decision 2026-12-07 (a)).
 * - "Comparar con la orden" (`supplier_invoice.post`) on a DIFERENCIA_RECHAZADA invoice, or a waiting one whose differences changed
 *   (UC-PAY-014 A2, user decision 2026-12-07 (b)); disabled while the order's revision is pending (E4).
 * - "Descartar" (`supplier_invoice.post`) on either, with a reason (UC-PAY-015).
 *
 * Each sends the version on screen as `If-Match`; a refusal is said in the confirmation and [refresh] makes the page read the
 * invoice again.
 */
@Component({
  selector: 'bba-invoice-differences',
  imports: [BannerComponent, ButtonComponent, CardComponent, TableComponent, TranslatePipe, ReasonComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @let i = invoice();
    <bba-card data-testid="invoice-differences" [heading]="'purchasing.differences.heading' | translate">
      <div class="stack">
        @if (i.status === 'PENDIENTE_AUTORIZACION') {
          <p class="note" data-testid="waiting-note">{{ 'purchasing.differences.pending' | translate }}</p>
        } @else {
          <p class="note" data-testid="waiting-note">{{ 'purchasing.differences.rejected' | translate }}</p>
        }
        @if (i.orderPendingRevision; as revision) {
          <bba-banner tone="info" data-testid="waiting-revision">{{
            'purchasing.differences.underRevision' | translate: { order: i.purchaseOrder?.number ?? '', revision: revision }
          }}</bba-banner>
        }
        @if (i.differencesChanged) {
          <bba-banner tone="warning" data-testid="waiting-changed">{{ 'purchasing.differences.changed' | translate }}</bba-banner>
        }
        @if (differences().length === 0) {
          <p class="note" data-testid="no-differences">{{ 'purchasing.differences.none' | translate }}</p>
        } @else {
          <bba-table data-testid="difference-lines" [label]="'purchasing.differences.heading' | translate">
            <thead>
              <tr>
                <th scope="col" class="num">{{ 'purchasing.line.no' | translate }}</th>
                <th scope="col">{{ 'purchasing.differences.kind' | translate }}</th>
                <th scope="col" class="item">{{ 'purchasing.line.item' | translate }}</th>
                <th scope="col" class="num">{{ 'purchasing.differences.orderedPrice' | translate }}</th>
                <th scope="col" class="num">{{ 'purchasing.differences.invoicedPrice' | translate }}</th>
                <th scope="col" class="num">{{ 'purchasing.differences.pendingUnits' | translate }}</th>
                <th scope="col" class="num">{{ 'purchasing.differences.invoicedUnits' | translate }}</th>
              </tr>
            </thead>
            <tbody>
              @for (d of differences(); track $index) {
                <tr [attr.data-line]="d.lineNo" [attr.data-kind]="d.kind">
                  <td class="num">{{ d.lineNo ?? '—' }}</td>
                  <td class="cell-nowrap" data-testid="difference-kind">{{ label('differenceKind.' + d.kind, d.kind) }}</td>
                  <th scope="row" class="item">{{ item(d) }}</th>
                  <td class="num cell-nowrap" data-testid="ordered-price">{{ price(d.orderedUnitPrice, d.orderedFactor) }}</td>
                  <td class="num cell-nowrap" data-testid="invoiced-price">{{ price(d.invoicedUnitPrice, d.invoicedFactor) }}</td>
                  <td class="num cell-nowrap" data-testid="pending-units">{{ units(d.pending) }}</td>
                  <td class="num cell-nowrap" data-testid="invoiced-units">{{ units(d.invoiced) }}</td>
                </tr>
              }
            </tbody>
          </bba-table>
        }

        @if (anyAction()) {
          <div class="actions" data-testid="waiting-actions">
            @if (actions().authorize.show) {
              <bba-button
                variant="filled"
                icon="verified"
                data-testid="authorize-invoice"
                [label]="'purchasing.differences.authorize' | translate"
                [disabled]="actions().authorize.disabled !== null"
                (clicked)="authorize()"
              />
            }
            @if (actions().compare.show) {
              <bba-button
                variant="filled"
                icon="rule"
                data-testid="compare-invoice"
                [label]="'purchasing.differences.compare' | translate"
                [disabled]="actions().compare.disabled !== null"
                (clicked)="compare()"
              />
            }
            @if (actions().reject.show) {
              <bba-button
                variant="outlined"
                tone="warn"
                icon="cancel"
                data-testid="reject-difference"
                [label]="'purchasing.differences.reject' | translate"
                [disabled]="actions().reject.disabled !== null"
                (clicked)="reject()"
              />
            }
            @if (actions().discard.show) {
              <bba-button
                variant="text"
                tone="warn"
                icon="playlist_remove"
                data-testid="discard-invoice"
                [label]="'purchasing.differences.discard' | translate"
                (clicked)="discard()"
              />
            }
          </div>
          @for (key of notes(); track key) {
            <bba-reason data-testid="waiting-barred" [text]="key" />
          }
        }

        @if (rounds().length > 0) {
          <div>
            <h3 class="subheading">{{ 'purchasing.differences.rounds' | translate }}</h3>
            <ul class="rounds" data-testid="invoice-rounds">
              @for (round of rounds(); track round.number) {
                <li [attr.data-round]="round.number">
                  <strong>{{ 'purchasing.differences.round' | translate: { number: round.number } }}</strong>
                  · <span data-testid="round-status">{{ label('roundStatus.' + round.status, round.status) }}</span>
                  @for (step of round.steps; track $index) {
                    <span class="step text-secondary"
                      >{{ label('stepKind.' + step.kind, step.kind) }}: {{ step.actor.name ?? '' }} ·
                      {{ instant(step.occurredAt) }}
                      @if (step.reason) {
                        · {{ 'purchasing.differences.reason' | translate: { reason: step.reason } }}
                      }
                    </span>
                  }
                </li>
              }
            </ul>
          </div>
        }
      </div>
    </bba-card>
  `,
  styles: `
    .stack {
      display: flex;
      flex-direction: column;
      gap: var(--space-3);
    }
    .note,
    .subheading {
      margin: 0;
    }
    .subheading {
      font-size: var(--font-size-body);
      font-weight: var(--font-weight-semibold);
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
    .rounds {
      margin: var(--space-2) 0 0;
      padding-left: var(--space-4);
      display: flex;
      flex-direction: column;
      gap: var(--space-2);
    }
    .step {
      display: block;
    }
  `
})
export class InvoiceDifferences {
  readonly invoice = input.required<SupplierInvoiceResponse>();
  /** The page's read of the invoice, run after an action or a refusal. */
  readonly refresh = input.required<() => Promise<void>>();

  private readonly api = inject(PayApi);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  private readonly session = inject(SessionStore);

  protected readonly differences = computed(() => this.invoice().differences ?? []);
  protected readonly rounds = computed(() => this.invoice().rounds ?? []);
  protected readonly actions = computed<WaitingActions>(() =>
    waitingActionsOf(this.invoice(), this.session.me()?.user.id ?? null, (permission) => this.session.can(permission))
  );
  protected readonly anyAction = computed(() => Object.values(this.actions()).some((action) => action.show));
  /** Why a shown action is disabled, each reason once. */
  protected readonly notes = computed(() => {
    const keys = Object.values(this.actions())
      .filter((action) => action.show && action.disabled !== null)
      .map((action) => `purchasing.differences.disabled.${action.disabled}`);
    return [...new Set(keys)];
  });

  protected item(d: Difference): string {
    // OPEN_ORDER_NOT_BILLED: a bulk-recorded DTE names no order line.
    if (d.lineNo === null || d.lineNo === undefined) return this.t('differences.noOrder');
    const line = this.invoice().lines?.find((l) => l.lineNo === d.lineNo);
    if (!line) return '';
    return line.product ? `${line.product.code} ${line.product.name}` : (line.description ?? '');
  }

  /**
   * BR-PUR-009: the price per presentation, IVA included, with its units and the price per unit rounded to the cent for the eye.
   * The comparison is exact (price × the other's factor), so the rounded figures alone may read alike; the presentation's price
   * is shown first.
   */
  protected price(cents: number | null | undefined, factor: number | null | undefined): string {
    const perUnit = unitPrice(cents, factor);
    if (perUnit === null || cents == null || factor == null) return '—';
    if (factor === 1) return formatMoney(cents);
    return this.t('differences.perPresentation', { price: formatMoney(cents), factor, unit: formatMoney(perUnit) });
  }

  protected units(thousandths: number | null | undefined): string {
    return thousandths === null || thousandths === undefined ? '—' : formatQuantity(thousandths);
  }

  protected instant(iso: string): string {
    return formatInstant(iso);
  }

  /** UC-PAY-012: posts it now, the entry dated the invoice date and the stock today. */
  protected authorize(): Promise<void> {
    const i = this.invoice();
    return this.run(
      {
        title: 'purchasing.differences.confirm.authorize.title',
        message: 'purchasing.differences.confirm.authorize.message',
        confirmLabel: 'purchasing.differences.authorize',
        icon: 'verified',
        tone: 'default'
      },
      // write-lock-ignore: the callback runs as the `action` of run()'s confirmation
      () => this.api.authorizeSupplierInvoice({ path: { id: i.id }, header: { 'If-Match': `"${i.version}"` } }),
      (saved) => ['purchasing.differences.done.authorized', { number: saved.number, entry: saved.entry?.number ?? '' }]
    );
  }

  /** UC-PAY-013: a reason; it waits for the order's revision. */
  protected reject(): Promise<void> {
    const i = this.invoice();
    return this.run(
      {
        title: 'purchasing.differences.confirm.reject.title',
        message: 'purchasing.differences.confirm.reject.message',
        confirmLabel: 'purchasing.differences.reject',
        icon: 'cancel',
        tone: 'warn',
        reason: { label: 'purchasing.differences.confirm.reject.reason', maxLength: VOID_REASON_LENGTH }
      },
      (reason) =>
        // write-lock-ignore: the callback runs as the `action` of run()'s confirmation
        this.api.rejectSupplierInvoiceDifference(
          { path: { id: i.id }, header: { 'If-Match': `"${i.version}"` } },
          { reason: reason.trim() }
        ),
      () => ['purchasing.differences.done.rejected', {}]
    );
  }

  /** UC-PAY-014: it posts when it now matches the order, or waits in a new round. */
  protected compare(): Promise<void> {
    const i = this.invoice();
    return this.run(
      {
        title: 'purchasing.differences.confirm.compare.title',
        message: 'purchasing.differences.confirm.compare.message',
        confirmLabel: 'purchasing.differences.compare',
        icon: 'rule',
        tone: 'default'
      },
      // write-lock-ignore: the callback runs as the `action` of run()'s confirmation
      () => this.api.compareSupplierInvoice({ path: { id: i.id }, header: { 'If-Match': `"${i.version}"` } }),
      (saved) =>
        saved.status === 'CONTABILIZADA'
          ? ['purchasing.differences.done.comparedPosted', { number: saved.number, entry: saved.entry?.number ?? '' }]
          : ['purchasing.differences.done.comparedWaiting', { number: saved.number }]
    );
  }

  /** UC-PAY-015: a reason; nothing posts, the number stays and the DTE is freed. */
  protected discard(): Promise<void> {
    const i = this.invoice();
    return this.run(
      {
        title: 'purchasing.differences.confirm.discard.title',
        message: 'purchasing.differences.confirm.discard.message',
        confirmLabel: 'purchasing.differences.discard',
        icon: 'playlist_remove',
        tone: 'warn',
        reason: { label: 'purchasing.differences.confirm.discard.reason', maxLength: VOID_REASON_LENGTH }
      },
      (reason) =>
        // write-lock-ignore: the callback runs as the `action` of run()'s confirmation
        this.api.discardSupplierInvoice({ path: { id: i.id }, header: { 'If-Match': `"${i.version}"` } }, { reason: reason.trim() }),
      (saved) => ['purchasing.differences.done.discarded', { number: saved.number }]
    );
  }

  private async run(
    options: {
      title: string;
      message: string;
      confirmLabel: string;
      icon: string;
      tone: 'default' | 'warn';
      reason?: { label: string; maxLength: number };
    },
    request: (reason: string) => Observable<SupplierInvoiceResponse>,
    done: (saved: SupplierInvoiceResponse) => [string, Record<string, unknown>]
  ): Promise<void> {
    const i = this.invoice();
    const answer: { saved: SupplierInvoiceResponse | null } = { saved: null };
    const confirmed = await firstValueFrom(
      this.confirm.confirm({
        ...options,
        params: { number: i.number, order: i.purchaseOrder?.number ?? '', count: this.differences().length },
        action: async (reason) => {
          answer.saved = await firstValueFrom(request(reason));
        },
        refresh: () => this.refresh()()
      })
    );
    if (confirmed && answer.saved) {
      const [key, params] = done(answer.saved);
      this.toast.success(key, params);
    } else {
      // A refusal was said in the confirmation (the differences changed, the order's revision, a 412): read it again.
      await this.refresh()();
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
