import { ChangeDetectionStrategy, Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { MatDialog } from '@angular/material/dialog';
import { RouterLink } from '@angular/router';
import type { BillLineView, BillResponse } from '@bba/api';
import { BilApi } from '@bba/api/bil';
import { ActionLock, type ApiError, OriginNav, SessionStore, errorKey, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  CardComponent,
  ConfirmDialogService,
  ErrorStateComponent,
  InfoTipComponent,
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
  formatMoney
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import {
  BILLING_REASON,
  BILL_TONE,
  type BillStatus,
  EXTRA_TONE,
  type ExtraStatus,
  authoredBy,
  billOpen,
  hoursText,
  rateMoved
} from '../billing-rules';
import { BATCH_BILLING_ROUTE } from './batch-billing-page';
import { CorrectDialog, type CorrectDialogData, type CorrectDialogResult } from './correct-dialog';
import { runFromTrigger } from '../run-from-trigger';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; bill: BillResponse };

/**
 * A pre-invoice's page (UC-BIL-006, A1): its status, period, invoice date, batch, total, who generated, changed and reviewed it;
 * per line "Contratadas", "Verificadas" (with "de ellas relevo"), "Facturables", "Tarifa" (marked "Tarifa cambió: Q …" when the rate
 * in force at the period's end moved since, `rateNow`) and "Monto", the correction's reason under its line; the extras it bills.
 * The actions its status and the reader's codes allow: "Corregir" (UC-BIL-007), "Reconstruir" (UC-BIL-008) and "Descartar"
 * (UC-BIL-011) for `billing.prepare` while it is a draft or reviewed; "Revisar" (UC-BIL-009 A1) for `billing.review` on a draft,
 * barred with its reason to whoever generated or changed it (BR-BIL-009); a refused review is said as the page's error. "Emitir"
 * (UC-BIL-010) for `billing.emit` on a reviewed one: its sale is made and certified; a refusal is said the same way.
 */
@Component({
  selector: 'bba-billing-bill-page',
  imports: [
    RouterLink,
    PageHeaderComponent,
    BannerComponent,
    ButtonComponent,
    InfoTipComponent,
    ReasonComponent,
    CardComponent,
    KeyValueComponent,
    StatusTagComponent,
    TableComponent,
    SpinnerComponent,
    ErrorStateComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'sales.billing.bill.loading' | translate" />
      }
      @case ('error') {
        <bba-page-header [title]="'sales.billing.title' | translate" [back]="backTarget" />
        <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
      }
      @default {
        @if (bill(); as b) {
          <bba-page-header
            [title]="'sales.billing.bill.title' | translate: { contract: b.contract.reference }"
            [subtitle]="
              'sales.billing.bill.subtitle'
                | translate: { customer: b.customer.legalName, from: date(b.periodStart), to: date(b.periodEnd) }
            "
            [back]="backTarget"
          >
            <div meta class="tags">
              <bba-status-tag data-testid="bill-status" [tone]="tone(b.status)" [label]="label('billStatus.' + b.status, b.status)" />
            </div>
            <div actions class="actions">
              @if (canPrepare && open()) {
                <bba-button
                  variant="outlined"
                  icon="edit"
                  data-testid="correct-bill"
                  [label]="'sales.billing.bill.correct' | translate"
                  [disabled]="correctLock.running()"
                  (clicked)="correct(b)"
                />
                <bba-button
                  variant="outlined"
                  icon="restart_alt"
                  data-testid="rebuild-bill"
                  [label]="'sales.billing.bill.rebuild' | translate"
                  [disabled]="correctLock.running()"
                  (clicked)="rebuild(b)"
                />
                <bba-button
                  variant="outlined"
                  tone="warn"
                  icon="block"
                  data-testid="discard-bill"
                  [label]="'sales.billing.bill.discard' | translate"
                  [disabled]="correctLock.running()"
                  (clicked)="discard(b)"
                />
              }
              @if (canEmit && b.status === 'REVISADA') {
                <bba-button
                  variant="filled"
                  icon="receipt_long"
                  data-testid="emit-bill"
                  [label]="'sales.billing.bill.emit' | translate"
                  [disabled]="correctLock.running()"
                  [loading]="emitting()"
                  (clicked)="emit(b)"
                />
              }
              @if (canReview && b.status === 'BORRADOR') {
                <bba-button
                  variant="filled"
                  icon="task_alt"
                  data-testid="review-bill"
                  [label]="'sales.billing.bill.review' | translate"
                  [disabled]="mine() || correctLock.running()"
                  [loading]="reviewing()"
                  (clicked)="review(b)"
                />
              }
            </div>
          </bba-page-header>

          @if (canReview && b.status === 'BORRADOR' && mine()) {
            <div class="barred" data-testid="review-barred"><bba-reason text="sales.billing.bill.reviewBarred" /></div>
          }
          @if (pageError(); as failed) {
            <bba-banner tone="danger" data-testid="bill-error">{{ failed.key | translate: failed.params }}</bba-banner>
          }

          <div class="grid">
            <bba-card [heading]="'sales.billing.bill.data' | translate" data-testid="bill-data">
              <bba-key-value [items]="dataItems()" />
            </bba-card>
            <bba-card [heading]="'sales.billing.bill.trail' | translate" data-testid="bill-trail">
              <bba-key-value [items]="trailItems()" />
            </bba-card>
          </div>

          <bba-table data-testid="bill-lines" [label]="'sales.billing.bill.lines' | translate">
            <thead>
              <tr>
                <th scope="col">{{ 'sales.billing.bill.concept' | translate }}</th>
                <th scope="col" class="num">{{ 'sales.billing.hours.contracted' | translate }}</th>
                <th scope="col" class="num">{{ 'sales.billing.hours.verified' | translate }}</th>
                <th scope="col" class="num">
                  {{ 'sales.billing.hours.billable' | translate
                  }}<bba-info-tip text="sales.billing.bill.tip.billable" [topic]="'sales.billing.hours.billable' | translate" />
                </th>
                <th scope="col" class="num">{{ 'sales.billing.bill.rate' | translate }}</th>
                <th scope="col" class="num">{{ 'sales.billing.bill.amount' | translate }}</th>
              </tr>
            </thead>
            <tbody>
              @for (line of b.lines ?? []; track line.lineNo) {
                <tr data-testid="bill-line" [attr.data-line]="line.contractLine.number" [attr.data-kind]="line.kind">
                  <th scope="row">
                    <span class="block">
                      <span class="mono">{{ line.contractLine.number }}</span> {{ line.contractLine.description ?? '' }}
                    </span>
                    <span class="sub">{{ 'sales.billing.lineKind.' + line.kind | translate }}</span>
                    @if (line.kind === 'ADICIONAL' && line.extraHours !== null && line.extraHours !== undefined) {
                      <span class="sub">{{ 'sales.billing.bill.extrasAsked' | translate: { hours: hours(line.extraHours) } }}</span>
                    }
                    @if (line.correctionReason) {
                      <span class="sub" data-testid="line-reason">{{
                        'sales.billing.bill.reasonOf' | translate: { reason: line.correctionReason }
                      }}</span>
                    }
                  </th>
                  <td class="num" data-testid="line-contracted">{{ maybeHours(line.contractedHours) }}</td>
                  <td class="num" data-testid="line-verified">
                    {{ maybeHours(line.verifiedHours) }}
                    @if (line.reliefHours) {
                      <span class="sub" data-testid="line-relief">{{
                        'sales.billing.bill.reliefOf' | translate: { hours: hours(line.reliefHours) }
                      }}</span>
                    }
                    @if (verifiedMoved(line)) {
                      <span class="sub" data-testid="line-verified-now">{{
                        'sales.billing.bill.verifiedNow' | translate: { hours: hours(line.verifiedHoursNow!) }
                      }}</span>
                    }
                  </td>
                  <td class="num" data-testid="line-billable">
                    {{ hours(line.billableHours) }}
                    @if (line.kind === 'RENTA') {
                      <span class="sub">{{ 'sales.billing.bill.units' | translate }}</span>
                    }
                  </td>
                  <td class="num cell-nowrap" data-testid="line-rate">
                    {{ money(line.rate) }}
                    @if (rateMoved(line)) {
                      <span class="block">
                        <bba-status-tag
                          data-testid="line-rate-moved"
                          tone="warning"
                          [label]="
                            line.rateNow === null || line.rateNow === undefined
                              ? ('sales.billing.bill.rateGone' | translate)
                              : ('sales.billing.bill.rateMoved' | translate: { amount: money(line.rateNow) })
                          "
                        />
                      </span>
                    }
                  </td>
                  <td class="num cell-nowrap" data-testid="line-amount">{{ money(line.amount) }}</td>
                </tr>
              }
            </tbody>
          </bba-table>

          <dl class="totals" data-testid="bill-totals">
            <div>
              <dt>{{ 'sales.totals.base' | translate }}</dt>
              <dd>Q {{ money(b.base) }}</dd>
            </div>
            <div>
              <dt>{{ 'sales.billing.bill.vat' | translate }}</dt>
              <dd>Q {{ money(b.vat) }}</dd>
            </div>
            <div class="grand">
              <dt>{{ 'sales.totals.total' | translate }}</dt>
              <dd data-testid="bill-total">Q {{ money(b.total) }}</dd>
            </div>
          </dl>

          @if ((b.extras ?? []).length > 0) {
            <bba-card [heading]="'sales.billing.bill.extras' | translate" data-testid="bill-extras">
              <bba-table [label]="'sales.billing.bill.extras' | translate">
                <thead>
                  <tr>
                    <th scope="col">{{ 'sales.billing.extras.workDate' | translate }}</th>
                    <th scope="col">{{ 'sales.billing.extras.post' | translate }}</th>
                    <th scope="col" class="num">{{ 'sales.billing.extras.hours' | translate }}</th>
                    <th scope="col">{{ 'sales.billing.extras.reference' | translate }}</th>
                    <th scope="col">{{ 'sales.billing.status' | translate }}</th>
                  </tr>
                </thead>
                <tbody>
                  @for (extra of b.extras ?? []; track extra.id) {
                    <tr data-testid="bill-extra" [attr.data-reference]="extra.reference">
                      <td class="cell-nowrap">{{ date(extra.workDate) }}</td>
                      <td>{{ extra.line.number }} {{ extra.line.description ?? '' }}</td>
                      <td class="num">{{ hours(extra.hours) }}</td>
                      <td>{{ extra.reference }}</td>
                      <td>
                        <bba-status-tag [tone]="extraTone(extra.status)" [label]="label('extraStatus.' + extra.status, extra.status)" />
                      </td>
                    </tr>
                  }
                </tbody>
              </bba-table>
            </bba-card>
          }

          @if (b.sale; as sale) {
            <p class="note" data-testid="bill-sale">
              {{ 'sales.billing.bill.sale' | translate }}
              @if (sale.number && canReadSales) {
                <a class="mono link" [routerLink]="['/ventas', sale.id]" [state]="origin.from()">{{ sale.number }}</a>
              } @else {
                <span class="mono">{{ sale.number ?? '—' }}</span>
              }
            </p>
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
    .actions {
      display: flex;
      flex-wrap: wrap;
      gap: var(--space-2);
    }
    .tags {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: var(--space-2);
    }
    .grid {
      display: grid;
      grid-template-columns: repeat(2, minmax(0, 1fr));
      gap: var(--space-4);
      @include bp.down(sm) {
        grid-template-columns: minmax(0, 1fr);
      }
    }
    .block {
      display: block;
    }
    .sub {
      display: block;
      color: var(--text-secondary);
      font-size: var(--font-size-caption);
      font-weight: var(--font-weight-regular);
    }
    .num {
      text-align: end;
      font-variant-numeric: tabular-nums;
    }
    .totals {
      align-self: flex-end;
      min-width: min(20rem, 100%);
      margin: 0;
      display: flex;
      flex-direction: column;
      gap: var(--space-1);
    }
    .totals div {
      display: flex;
      justify-content: space-between;
      gap: var(--space-4);
    }
    .totals dd {
      margin: 0;
      font-variant-numeric: tabular-nums;
    }
    .totals .grand {
      padding-top: var(--space-1);
      border-top: 1px solid var(--border);
      font-weight: var(--font-weight-semibold);
    }
    .note {
      margin: 0;
    }
  `
})
export class BillPage {
  readonly id = input.required<string>();

  private readonly api = inject(BilApi);
  private readonly session = inject(SessionStore);
  private readonly dialog = inject(MatDialog);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  protected readonly origin = inject(OriginNav);
  /** UX-2: back to the page that opened the pre-invoice (the pre-invoices' list with its filters), else to its tab. Read once. */
  protected readonly backTarget = this.origin.back({
    url: `${BATCH_BILLING_ROUTE}?vista=pre-facturas`,
    label: this.translate.instant('sales.billing.title') as string
  });

  protected readonly canPrepare = this.session.can('billing.prepare');
  protected readonly canReview = this.session.can('billing.review');
  protected readonly canEmit = this.session.can('billing.emit');
  protected readonly canReadSales = this.session.can('sale.read');
  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly pageError = signal<{ key: string; params: Record<string, unknown> } | null>(null);
  /** One press at a time from the question on; the button locks from the request on, so "Cancelar" gives it the focus back. */
  private readonly askLock = new ActionLock();
  private readonly reviewLock = new ActionLock();
  private readonly emitLock = new ActionLock();
  protected readonly correctLock = new ActionLock();
  protected readonly reviewing = this.reviewLock.running;
  protected readonly emitting = this.emitLock.running;
  private generation = 0;

  protected readonly bill = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.bill : null;
  });
  protected readonly open = computed(() => {
    const bill = this.bill();
    return !!bill && billOpen(bill);
  });
  protected readonly mine = computed(() => {
    const bill = this.bill();
    return !!bill && authoredBy(bill, this.session.me()?.user.id);
  });

  protected readonly dataItems = computed<KeyValueItem[]>(() => {
    const b = this.bill();
    if (!b) return [];
    return [
      { label: this.t('customer'), value: `${b.customer.legalName} (${b.customer.code})` },
      { label: this.t('bill.nit'), value: b.customer.nit ?? null, mono: true },
      { label: this.t('contract'), value: `${b.contract.reference} · ${b.contract.unit}` },
      { label: this.t('period'), value: `${formatDate(b.periodStart)} – ${formatDate(b.periodEnd)}` },
      { label: this.t('invoiceDate'), value: formatDate(b.invoiceDate) },
      { label: this.t('bills.batch'), value: b.batch.number, mono: true },
      { label: this.t('description'), value: b.description },
      { label: this.t('total'), value: `Q ${formatMoney(b.total)}` }
    ];
  });

  protected readonly trailItems = computed<KeyValueItem[]>(() => {
    const b = this.bill();
    if (!b) return [];
    const items: KeyValueItem[] = [
      { label: this.t('bill.generatedBy'), value: b.generatedBy.name ?? '—' },
      { label: this.t('bill.changedBy'), value: b.changedBy.length > 0 ? b.changedBy.map((p) => p.name ?? '—').join(', ') : null },
      {
        label: this.t('bill.reviewedBy'),
        value: b.reviewedBy ? `${b.reviewedBy.name ?? '—'}${b.reviewedAt ? ` · ${formatInstant(b.reviewedAt)}` : ''}` : null
      }
    ];
    if (b.discardReason) items.push({ label: this.t('bill.discardReason'), value: b.discardReason });
    return items;
  });

  constructor() {
    effect(() => {
      this.id();
      untracked(() => {
        this.pageError.set(null);
        void this.reload();
      });
    });
  }

  protected tone(status: string) {
    return BILL_TONE[status as BillStatus] ?? 'neutral';
  }

  protected extraTone(status: string) {
    return EXTRA_TONE[status as ExtraStatus] ?? 'neutral';
  }

  protected rateMoved(line: BillLineView): boolean {
    return rateMoved(line);
  }

  protected verifiedMoved(line: BillLineView): boolean {
    return line.verifiedHoursNow !== null && line.verifiedHoursNow !== undefined && line.verifiedHoursNow !== line.verifiedHours;
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  protected hours(thousandths: number): string {
    return hoursText(thousandths);
  }

  protected maybeHours(thousandths: number | null | undefined): string {
    return thousandths === null || thousandths === undefined ? '—' : hoursText(thousandths);
  }

  protected date(iso: string): string {
    return formatDate(iso);
  }

  protected async reload(): Promise<void> {
    const generation = ++this.generation;
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      const bill = await firstValueFrom(this.api.getBillingBill({ path: { id: this.id() } }));
      if (generation === this.generation) this.load.set({ state: 'ready', bill });
    } catch (error) {
      if (generation === this.generation) this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  /** UC-BIL-007: the dialog answers the corrected pre-invoice, or a conflict when it changed meanwhile (read again and said). */
  protected async correct(bill: BillResponse): Promise<void> {
    await runFromTrigger(this.correctLock, async () => {
      const data: CorrectDialogData = { bill };
      const result = await firstValueFrom(
        this.dialog.open<CorrectDialog, CorrectDialogData, CorrectDialogResult>(CorrectDialog, { ...dialogSize('md'), data }).afterClosed()
      );
      if (!result) return;
      if (result === 'conflict') {
        this.pageError.set({ key: errorKey('VERSION_CONFLICT'), params: {} });
        await this.reload();
        return;
      }
      this.pageError.set(null);
      this.load.set({ state: 'ready', bill: result });
      this.toast.success('sales.billing.bill.corrected');
    });
  }

  /** UC-BIL-008: computed again from the hours, rates and extras of now; the corrections dropped and the review cleared. */
  protected async rebuild(bill: BillResponse): Promise<void> {
    const done = await firstValueFrom(
      this.confirm.confirm({
        title: 'sales.billing.bill.rebuildTitle',
        message: 'sales.billing.bill.rebuildMessage',
        params: { contract: bill.contract.reference },
        confirmLabel: 'sales.billing.bill.rebuildConfirm',
        icon: 'restart_alt',
        action: () => this.api.rebuildBillingBill({ path: { id: bill.id }, header: { 'If-Match': `"${bill.version}"` } }),
        refresh: () => this.reload()
      })
    );
    if (done) {
      this.pageError.set(null);
      this.toast.success('sales.billing.bill.rebuilt');
    } else await this.reload();
  }

  /** UC-BIL-011: a reason of 5 to 200 characters; its extras go back to pending and the period may be billed again. */
  protected async discard(bill: BillResponse): Promise<void> {
    const done = await firstValueFrom(
      this.confirm.confirm({
        title: 'sales.billing.bill.discardTitle',
        message: 'sales.billing.bill.discardMessage',
        warning: 'sales.billing.bill.discardWarning',
        params: { contract: bill.contract.reference },
        tone: 'warn',
        confirmLabel: 'sales.billing.bill.discardConfirm',
        icon: 'block',
        reason: { label: 'sales.billing.reason', maxLength: BILLING_REASON.max, singleLine: true },
        action: (reason) =>
          this.api.discardBillingBill({ path: { id: bill.id }, header: { 'If-Match': `"${bill.version}"` } }, { reason: reason.trim() }),
        refresh: () => this.reload()
      })
    );
    if (done) {
      this.pageError.set(null);
      this.toast.success('sales.billing.bill.discarded');
    } else await this.reload();
  }

  /** UC-BIL-009 A1: this pre-invoice alone, with the version on screen; a refused result is the page's error, not a toast. */
  protected async review(bill: BillResponse): Promise<void> {
    await this.askLock.run(async () => {
      const confirmed = await firstValueFrom(
        this.confirm.confirm({
          title: 'sales.billing.bill.reviewTitle',
          message: 'sales.billing.bill.reviewMessage',
          params: { contract: bill.contract.reference, total: formatMoney(bill.total) },
          confirmLabel: 'sales.billing.bill.reviewConfirm',
          icon: 'task_alt'
        })
      );
      if (!confirmed) return;
      await this.reviewLock.run(async () => {
        this.pageError.set(null);
        try {
          const answer = await firstValueFrom(this.api.reviewBillingBills({ bills: [{ id: bill.id, version: bill.version }] }));
          const result = answer.results.find((item) => item.id === bill.id);
          if (result?.error) this.pageError.set({ key: errorKey(result.error.code), params: result.error.params });
          else this.toast.success('sales.billing.bill.reviewed');
        } catch (error) {
          const failure = toApiError(error);
          this.pageError.set({ key: errorKey(failure.code), params: failure.params });
        }
        await this.reload();
      });
    });
  }

  /** UC-BIL-010: this pre-invoice alone, with the version on screen; a refused result is the page's error, not a toast. */
  protected async emit(bill: BillResponse): Promise<void> {
    await this.askLock.run(async () => {
      const confirmed = await firstValueFrom(
        this.confirm.confirm({
          title: 'sales.billing.bill.emitTitle',
          message: 'sales.billing.bill.emitMessage',
          params: { contract: bill.contract.reference, total: formatMoney(bill.total) },
          confirmLabel: 'sales.billing.bill.emitConfirm',
          icon: 'receipt_long'
        })
      );
      if (!confirmed) return;
      await this.emitLock.run(async () => {
        this.pageError.set(null);
        try {
          const answer = await firstValueFrom(this.api.emitBillingBills({ bills: [{ id: bill.id, version: bill.version }] }));
          const result = answer.results.find((item) => item.id === bill.id);
          if (result?.error) this.pageError.set({ key: errorKey(result.error.code), params: result.error.params });
          else this.toast.success('sales.billing.bill.emitted', { number: result?.sale?.number ?? '' });
        } catch (error) {
          const failure = toApiError(error);
          this.pageError.set({ key: errorKey(failure.code), params: failure.params });
        }
        await this.reload();
      });
    });
  }

  /** A label of the billing texts, or the raw code when it has none. */
  protected label(key: string, raw: string): string {
    const full = `sales.billing.${key}`;
    const text = this.translate.instant(full) as string;
    return text === full ? raw : text;
  }

  private t(key: string): string {
    return this.translate.instant(`sales.billing.${key}`) as string;
  }
}
