import { ChangeDetectionStrategy, Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { MatIcon } from '@angular/material/icon';
import { Router, RouterLink } from '@angular/router';
import type { QuoteResponse } from '@bba/api';
import { SalApi } from '@bba/api/sal';
import { type ApiError, OriginNav, SessionStore, toApiError } from '@bba/core';
import {
  ButtonComponent,
  CardComponent,
  ConfirmDialogService,
  ErrorStateComponent,
  type KeyValueItem,
  KeyValueComponent,
  PrintHeaderComponent,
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
import { CANCEL_REASON_LENGTH, QUOTE_TONE, quoteOpen } from '../quote-rules';
import { FEL_TONE } from '../sale-rules';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; quote: QuoteResponse };

/**
 * A quote's page (UC-SAL-021): its state as read today, the party (a customer with its code and NIT, or a prospect with its NIT and
 * contact), the dates and validity, the branch, the lines with discount, base and IVA, the totals, the notes, and the sales that
 * named it (links). "Imprimir / PDF" (A1) prints the quote with the browser's print layout, letter portrait, without the rail.
 * While the quote is open and no live sale names it (BR-SAL-030, BR-SAL-031), for who holds `sale.create`: "Editar" (UC-SAL-023),
 * "Convertir a venta" (UC-SAL-003 A13, the issue page with the quote's content) and "Anular" (UC-SAL-024: a reason, the version on
 * screen as `If-Match`; a refusal is said in the dialog). A cancelled quote shows who cancelled it, when and why.
 */
@Component({
  selector: 'bba-quote-page',
  imports: [
    RouterLink,
    MatIcon,
    PrintHeaderComponent,
    ButtonComponent,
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
        <bba-spinner [label]="'sales.quotePage.loading' | translate" />
      }
      @case ('error') {
        <a class="back link no-print" data-testid="page-back" [routerLink]="backTree">
          <mat-icon aria-hidden="true">arrow_back</mat-icon>{{ 'ui.pageHeader.backTo' | translate: { label: backTarget.label } }}
        </a>
        <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
      }
      @default {
        @if (quote(); as q) {
          <a class="back link no-print" data-testid="page-back" [routerLink]="backTree">
            <mat-icon aria-hidden="true">arrow_back</mat-icon>{{ 'ui.pageHeader.backTo' | translate: { label: backTarget.label } }}
          </a>
          <bba-print-header
            [title]="('sales.quotePage.printTitle' | translate) + ' ' + q.number"
            [subtitle]="'sales.quotePage.subtitle' | translate: { party: partyName(q), date: date(q.quoteDate) }"
            [cut]="'sales.quotePage.printCut' | translate: { date: date(q.quoteDate), until: date(q.validUntil) }"
          >
            <ng-container actions>
              @if (canWrite && open()) {
                <bba-button
                  variant="outlined"
                  icon="edit"
                  data-testid="edit-quote"
                  [label]="'sales.quotePage.edit' | translate"
                  (clicked)="edit(q)"
                />
                <bba-button
                  variant="outlined"
                  icon="block"
                  data-testid="cancel-quote"
                  [label]="'sales.quotePage.cancel' | translate"
                  (clicked)="cancel(q)"
                />
                <bba-button
                  variant="filled"
                  icon="sell"
                  data-testid="convert-quote"
                  [label]="'sales.quotePage.convert' | translate"
                  (clicked)="convert(q)"
                />
              }
            </ng-container>
          </bba-print-header>

          <div class="tags">
            <bba-status-tag data-testid="quote-status" [tone]="tone(q.status)" [label]="label('quoteStatus.' + q.status, q.status)" />
          </div>
          @if (q.status === 'ANULADA') {
            <p class="note" data-testid="quote-cancelled">
              {{
                'sales.quotePage.cancelledNote'
                  | translate: { name: q.cancelledBy?.name ?? '—', when: instant(q.cancelledAt), reason: q.cancelReason ?? '' }
              }}
            </p>
          } @else if (q.sale; as sale) {
            <p class="note" data-testid="quote-converted">
              {{ 'sales.quotePage.convertedNote' | translate }}
              <a class="mono link cell-nowrap" data-testid="quote-sale-link" [routerLink]="['/ventas', sale.id]" [state]="origin.from()">{{
                sale.number
              }}</a>
            </p>
          } @else if (q.status === 'VENCIDA') {
            <p class="note text-secondary" data-testid="quote-expired">
              {{ 'sales.quotePage.expiredNote' | translate: { date: date(q.validUntil) } }}
            </p>
          }

          <div class="grid">
            <bba-card [heading]="'sales.quotePage.party' | translate" data-testid="quote-party">
              <bba-key-value [items]="partyItems()" />
            </bba-card>
            <bba-card [heading]="'sales.quotePage.data' | translate" data-testid="quote-data">
              <bba-key-value [items]="dataItems()" />
            </bba-card>
          </div>

          <bba-table data-testid="quote-lines" [label]="'sales.page.lines' | translate">
            <thead>
              <tr>
                <th scope="col" class="num">{{ 'sales.line.no' | translate }}</th>
                <th scope="col">{{ 'sales.line.product' | translate }}</th>
                <th scope="col" class="num">{{ 'sales.line.quantity' | translate }}</th>
                <th scope="col" class="num">{{ 'sales.line.unitPrice' | translate }}</th>
                <th scope="col" class="num hide-xs">{{ 'sales.line.discount' | translate }}</th>
                <th scope="col" class="num hide-xs">{{ 'sales.line.base' | translate }}</th>
                <th scope="col" class="num hide-xs">{{ 'sales.line.vat' | translate }}</th>
                <th scope="col" class="num">{{ 'sales.line.amount' | translate }}</th>
              </tr>
            </thead>
            <tbody>
              @for (line of q.lines ?? []; track line.lineNo) {
                <tr [attr.data-line]="line.lineNo">
                  <td class="num">{{ line.lineNo }}</td>
                  <td>
                    <span class="block"
                      ><span class="mono">{{ line.product.code }}</span> {{ line.product.name }}</span
                    >
                    @if (line.description) {
                      <span class="caption text-secondary">{{ line.description }}</span>
                    }
                  </td>
                  <td class="num cell-nowrap">{{ quantity(line.quantity) }} {{ line.product.unit }}</td>
                  <td class="num cell-nowrap">{{ money(line.unitPrice) }}</td>
                  <td class="num cell-nowrap hide-xs">{{ money(line.discount) }}</td>
                  <td class="num cell-nowrap hide-xs">{{ money(line.base) }}</td>
                  <td class="num cell-nowrap hide-xs">{{ money(line.vat) }}</td>
                  <td class="num cell-nowrap">{{ money(line.amount) }}</td>
                </tr>
              }
            </tbody>
          </bba-table>

          <div class="closing">
            <div class="notes">
              @if (q.notes) {
                <h2 class="heading">{{ 'sales.sale.notes' | translate }}</h2>
                <p class="pre" data-testid="quote-notes">{{ q.notes }}</p>
              }
              <p class="text-secondary validity" data-testid="quote-validity">
                {{ 'sales.quotePage.validity' | translate: { days: q.validityDays, date: date(q.validUntil) } }}
              </p>
            </div>
            <dl class="totals" data-testid="quote-totals">
              <div>
                <dt>{{ 'sales.totals.subtotal' | translate }}</dt>
                <dd>Q {{ money(q.subtotal) }}</dd>
              </div>
              <div>
                <dt>{{ 'sales.totals.discount' | translate }}</dt>
                <dd data-testid="quote-discount">Q {{ money(q.discount) }}</dd>
              </div>
              <div>
                <dt>{{ 'sales.totals.base' | translate }}</dt>
                <dd>Q {{ money(q.base) }}</dd>
              </div>
              <div>
                <dt>{{ (q.vatExempt ? 'sales.totals.vatExempt' : 'sales.totals.vat') | translate: { rate: rate(q.vatRate) } }}</dt>
                <dd>Q {{ money(q.vat) }}</dd>
              </div>
              <div class="grand">
                <dt>{{ 'sales.totals.total' | translate }}</dt>
                <dd data-testid="quote-total">Q {{ money(q.total) }}</dd>
              </div>
            </dl>
          </div>

          @if ((q.sales ?? []).length > 0) {
            <bba-card class="no-print" [heading]="'sales.quotePage.sales' | translate" data-testid="quote-sales">
              <ul class="sales">
                @for (sale of q.sales ?? []; track sale.id) {
                  <li>
                    <a class="mono link cell-nowrap" [routerLink]="['/ventas', sale.id]" [state]="origin.from()">{{ sale.number }}</a>
                    <span class="text-secondary">{{ date(sale.saleDate) }} · Q {{ money(sale.total) }}</span>
                    <bba-status-tag [tone]="felTone(sale.felStatus)" [label]="label('felStatus.' + sale.felStatus, sale.felStatus)" />
                  </li>
                }
              </ul>
            </bba-card>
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
    .tags {
      display: flex;
      gap: var(--space-2);
    }
    .note {
      margin: 0;
    }
    .grid {
      display: grid;
      grid-template-columns: repeat(2, minmax(0, 1fr));
      gap: var(--space-4);
      @include bp.down(sm) {
        grid-template-columns: minmax(0, 1fr);
      }
    }
    .block,
    .caption {
      display: block;
    }
    .caption {
      font-size: var(--font-size-caption);
    }
    .back {
      display: inline-flex;
      align-items: center;
      gap: var(--space-1);
      align-self: flex-start;
    }
    .closing {
      display: flex;
      flex-wrap: wrap;
      justify-content: space-between;
      gap: var(--space-4);
    }
    .notes {
      flex: 1 1 20rem;
    }
    .heading {
      margin: 0 0 var(--space-1);
      font-size: var(--font-size-body);
      font-weight: var(--font-weight-semibold);
    }
    .pre {
      margin: 0 0 var(--space-2);
      white-space: pre-line;
    }
    .validity {
      margin: 0;
    }
    .totals {
      flex: 0 1 20rem;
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
    .sales {
      margin: 0;
      padding: 0;
      list-style: none;
      display: flex;
      flex-direction: column;
      gap: var(--space-2);
    }
    .sales li {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: var(--space-2);
    }
  `
})
export class QuotePage {
  readonly id = input.required<string>();

  private readonly api = inject(SalApi);
  private readonly router = inject(Router);
  private readonly session = inject(SessionStore);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  protected readonly origin = inject(OriginNav);
  /** UX-2: back to the page that opened the quote (the list, a sale), else to the quotes. Read once. */
  protected readonly backTarget = this.origin.back({
    url: '/ventas/cotizaciones',
    label: this.translate.instant('sales.quotes.title') as string
  });
  protected readonly backTree = this.router.parseUrl(this.backTarget.url);

  protected readonly canWrite = this.session.can('sale.create');
  protected readonly load = signal<Load>({ state: 'loading' });
  private generation = 0;

  protected readonly quote = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.quote : null;
  });
  protected readonly open = computed(() => {
    const q = this.quote();
    return !!q && quoteOpen(q);
  });

  protected readonly partyItems = computed<KeyValueItem[]>(() => {
    const q = this.quote();
    if (!q) return [];
    if (q.customer) {
      return [
        { label: this.t('quote.customer'), value: `${q.customer.legalName} (${q.customer.code})` },
        { label: this.t('quote.nit'), value: q.customer.nit }
      ];
    }
    return [
      { label: this.t('quote.prospect'), value: q.prospect?.name ?? '—' },
      { label: this.t('quote.nit'), value: q.prospect?.nit ?? this.t('quote.noNit') },
      { label: this.t('quote.contact'), value: q.prospect?.contact ?? '—' }
    ];
  });

  protected readonly dataItems = computed<KeyValueItem[]>(() => {
    const q = this.quote();
    if (!q) return [];
    return [
      { label: this.t('quote.date'), value: formatDate(q.quoteDate) },
      { label: this.t('quote.validUntil'), value: formatDate(q.validUntil) },
      { label: this.t('sale.branch'), value: `${q.branch.code} · ${q.branch.name}` },
      { label: this.t('quote.quotedBy'), value: q.quotedBy?.name ?? '—' }
    ];
  });

  constructor() {
    effect(() => {
      this.id();
      untracked(() => void this.reload());
    });
  }

  protected tone(status: QuoteResponse['status']) {
    return QUOTE_TONE[status] ?? 'neutral';
  }

  protected felTone(status: string) {
    return FEL_TONE[status as keyof typeof FEL_TONE] ?? 'neutral';
  }

  protected partyName(q: QuoteResponse): string {
    return q.customer?.legalName ?? q.prospect?.name ?? '—';
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  protected quantity(thousandths: number): string {
    return formatQuantity(thousandths);
  }

  protected date(iso: string): string {
    return formatDate(iso);
  }

  protected instant(iso: string | null | undefined): string {
    return iso ? formatInstant(iso) : '—';
  }

  /** The IVA rate in hundredths of a percent as the totals' label shows it ("12"). */
  protected rate(hundredths: number): string {
    return formatQuantity(hundredths * 10);
  }

  protected edit(q: QuoteResponse): void {
    void this.router.navigate(['/ventas/cotizaciones', q.id, 'editar'], { state: this.origin.from() });
  }

  protected convert(q: QuoteResponse): void {
    void this.router.navigate(['/ventas/nueva'], { queryParams: { cotizacion: q.id }, state: this.origin.from() });
  }

  protected async reload(): Promise<void> {
    const generation = ++this.generation;
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      const quote = await firstValueFrom(this.api.getQuote({ path: { id: this.id() } }));
      if (generation === this.generation) this.load.set({ state: 'ready', quote });
    } catch (error) {
      if (generation === this.generation) this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  /** UC-SAL-024: a required reason; the version on screen as `If-Match`; a refusal (converted meanwhile, a 412) is said in the dialog. */
  protected async cancel(q: QuoteResponse): Promise<void> {
    const done = await firstValueFrom(
      this.confirm.confirm({
        title: 'sales.quotePage.confirm.title',
        message: 'sales.quotePage.confirm.message',
        warning: 'sales.quotePage.confirm.warning',
        params: { number: q.number },
        tone: 'warn',
        confirmLabel: 'sales.quotePage.confirm.confirm',
        icon: 'block',
        reason: { label: 'sales.quotePage.confirm.reason', maxLength: CANCEL_REASON_LENGTH },
        action: (reason) =>
          firstValueFrom(this.api.cancelQuote({ path: { id: q.id }, header: { 'If-Match': `"${q.version}"` } }, { reason }))
      })
    );
    await this.reload();
    if (done) this.toast.success('sales.quotePage.cancelledToast', { number: q.number });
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
