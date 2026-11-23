import { ChangeDetectionStrategy, Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { Router, RouterLink } from '@angular/router';
import { PayApi, type SupplierInvoiceResponse } from '@bba/api';
import { type ApiError, SessionStore, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  CardComponent,
  ConfirmDialogService,
  ErrorStateComponent,
  type KeyValueItem,
  KeyValueComponent,
  PageHeaderComponent,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  ToastService,
  formatDate,
  formatInstant,
  formatMoney,
  formatQuantity
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { INVOICE_TONE, VOID_REASON_LENGTH } from '../invoice-rules';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; invoice: SupplierInvoiceResponse };

/**
 * A supplier invoice's page (UC-PAY-002): the header facts (supplier, DTE, dates, branch and the other dimensions, IVA credit), the
 * lines with their amount, base and IVA, the totals, the balance and due date, its entry (a link for who holds `journal.read`) and
 * the order it bills (a link for who holds `purchase_order.read`); once voided, the reason, who and when, and the reversal.
 * "Anular factura" (UC-PAY-004) for who holds `supplier_invoice.void` while it is `CONTABILIZADA`: a confirmation with a required
 * reason that sends the version on screen as `If-Match`; a refusal (`PAY_STOCK_MOVED`, a closed period, a `412`) is said in the
 * confirmation with its details, and the page then shows what is stored now.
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
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'purchasing.invoicePage.loading' | translate" />
      }
      @case ('error') {
        <bba-page-header [title]="'purchasing.invoices.title' | translate">
          <div actions>
            <bba-button variant="text" icon="arrow_back" [label]="'purchasing.invoicePage.back' | translate" (clicked)="back()" />
          </div>
        </bba-page-header>
        <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
      }
      @default {
        @if (invoice(); as i) {
          <bba-page-header
            [title]="i.number"
            [subtitle]="
              'purchasing.invoicePage.subtitle' | translate: { dte: i.dteSeries + '-' + i.dteNumber, supplier: i.supplier.legalName }
            "
          >
            <div meta>
              <bba-status-tag data-testid="invoice-status" [tone]="tone()" [label]="statusLabel(i.status)" />
            </div>
            <div actions class="header-actions">
              <bba-button variant="text" icon="arrow_back" [label]="'purchasing.invoicePage.back' | translate" (clicked)="back()" />
              @if (canVoid && i.status === 'CONTABILIZADA') {
                <bba-button
                  variant="outlined"
                  tone="warn"
                  icon="block"
                  data-testid="void-invoice"
                  [label]="'purchasing.invoicePage.void' | translate"
                  (clicked)="voidInvoice(i)"
                />
              }
            </div>
          </bba-page-header>

          @if (i.status === 'ANULADA') {
            <bba-banner tone="info" data-testid="voided-note">{{
              'purchasing.invoicePage.voided'
                | translate: { date: instant(i.voidedAt ?? ''), name: i.voidedBy?.name ?? '', reason: i.voidReason ?? '' }
            }}</bba-banner>
          }

          <div class="sections">
            <bba-card [heading]="'purchasing.invoicePage.data' | translate">
              <bba-key-value data-testid="invoice-data" [items]="data()" />
            </bba-card>
            <bba-card [heading]="'purchasing.invoicePage.accounting' | translate">
              <dl class="facts">
                <div>
                  <dt class="text-caption">{{ 'purchasing.invoice.entry' | translate }}</dt>
                  <dd>
                    @if (canJournal) {
                      <a class="mono link" data-testid="entry-link" [routerLink]="['/contabilidad/partidas', i.entry.id]">{{
                        i.entry.number
                      }}</a>
                    } @else {
                      <span class="mono" data-testid="entry-number">{{ i.entry.number }}</span>
                    }
                    <span class="text-secondary"> · {{ entryStatusLabel(i.entry.status) }}</span>
                  </dd>
                </div>
                @if (i.reversal; as reversal) {
                  <div>
                    <dt class="text-caption">{{ 'purchasing.invoicePage.reversal' | translate }}</dt>
                    <dd>
                      @if (canJournal) {
                        <a class="mono link" data-testid="reversal-link" [routerLink]="['/contabilidad/partidas', reversal.id]">{{
                          reversal.number
                        }}</a>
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
                        <a class="mono link" data-testid="order-link" [routerLink]="['/compras/ordenes', order.id]">{{ order.number }}</a>
                      } @else {
                        <span class="mono" data-testid="order-number">{{ order.number }}</span>
                      }
                    } @else {
                      <span data-testid="order-number">{{ 'purchasing.invoice.direct' | translate }}</span>
                    }
                  </dd>
                </div>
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
                      @if (line.orderLineNo) {
                        <span class="description text-secondary text-caption">{{
                          'purchasing.invoiceLine.orderLine' | translate: { line: line.orderLineNo }
                        }}</span>
                      }
                    </th>
                    <td class="num cell-nowrap">{{ quantity(line.quantity) }} {{ line.product?.unit ?? '' }}</td>
                    <td class="num cell-nowrap">{{ money(line.unitPrice) }}</td>
                    <td class="num cell-nowrap" data-testid="line-amount">{{ money(line.amount) }}</td>
                    <td class="num cell-nowrap" data-testid="line-base">{{ money(line.base) }}</td>
                    <td class="num cell-nowrap" data-testid="line-vat">{{ money(line.vat) }}</td>
                  </tr>
                }
              </tbody>
              <tfoot>
                <tr class="totals">
                  <th scope="row" colspan="5">{{ 'purchasing.invoicePage.totals' | translate }}</th>
                  <td class="num cell-nowrap" data-testid="invoice-total">Q {{ money(i.total) }}</td>
                  <td class="num cell-nowrap" data-testid="invoice-base">Q {{ money(i.base) }}</td>
                  <td class="num cell-nowrap" data-testid="invoice-vat">Q {{ money(i.vat) }}</td>
                </tr>
              </tfoot>
            </bba-table>
          </bba-card>

          <p class="text-secondary text-caption trail" data-testid="trail">
            {{ 'purchasing.invoicePage.trail' | translate: { name: i.recordedBy.name ?? '', created: instant(i.createdAt) } }}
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
    .link {
      color: var(--text-primary);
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
    .trail {
      margin: 0;
    }
  `
})
export class InvoicePage {
  readonly id = input.required<string>();

  private readonly api = inject(PayApi);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  private readonly router = inject(Router);
  private readonly session = inject(SessionStore);

  protected readonly canVoid = this.session.can('supplier_invoice.void');
  protected readonly canJournal = this.session.can('journal.read');
  protected readonly canOrders = this.session.can('purchase_order.read');
  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly invoice = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.invoice : null;
  });
  protected readonly tone = computed(() => {
    const i = this.invoice();
    return i ? (INVOICE_TONE[i.status] ?? 'neutral') : 'neutral';
  });

  protected readonly data = computed<KeyValueItem[]>(() => {
    const i = this.invoice()!;
    const ref = (value: { code: string; name: string; active: boolean } | null | undefined) =>
      value ? `${value.code} ${value.name}${value.active ? '' : ` (${this.t('page.inactive').toLowerCase()})`}` : null;
    return [
      { label: this.t('invoice.supplier'), value: `${i.supplier.code} ${i.supplier.legalName} · NIT ${i.supplier.nit}` },
      { label: this.t('invoice.dte'), value: `${i.dteSeries}-${i.dteNumber}`, mono: true },
      { label: this.t('invoice.authorization'), value: i.dteAuthorization ?? null, mono: true },
      { label: this.t('invoice.date'), value: formatDate(i.invoiceDate) },
      { label: this.t('invoice.stockDate'), value: formatDate(i.stockDate) },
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

  protected entryStatusLabel(status: string): string {
    return this.label(`entryStatus.${status}`, status);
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

  protected back(): void {
    void this.router.navigate(['/compras/facturas']);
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
        message: i.purchaseOrder ? 'purchasing.invoicePage.confirm.messageOrder' : 'purchasing.invoicePage.confirm.message',
        warning: 'purchasing.invoicePage.confirm.warning',
        params: { number: i.number, entry: i.entry.number, order: i.purchaseOrder?.number ?? '' },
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
