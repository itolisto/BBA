import { ChangeDetectionStrategy, Component, OnInit, computed, inject, input, signal, viewChild } from '@angular/core';
import { Router } from '@angular/router';
import type { DteRowResponse, SupplierInvoiceRequest } from '@bba/api';
import { IntApi } from '@bba/api/int';
import { PayApi } from '@bba/api/pay';
import { type ApiError, OriginNav, type PageOrigin, SessionStore, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  CardComponent,
  ErrorStateComponent,
  KeyValueComponent,
  PageHeaderComponent,
  SpinnerComponent,
  ToastService,
  formatDate,
  formatMoney
} from '@bba/ui';
import {
  type InvoiceFormFailure,
  InvoiceFormComponent,
  type InvoicePrefill,
  type InvoicePrefillLine,
  type InvoiceRefusal
} from '@bba/widgets';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { MAX_PREFILL_LINES, dteFacts, idOf, ifMatch, invoicePrefill, xmlPrefillLines } from '../dte-rules';

type Load =
  | { state: 'loading' }
  | { state: 'error'; error: ApiError }
  | { state: 'gone' }
  | { state: 'noSupplier' }
  | {
      state: 'ready';
      row: DteRowResponse;
      prefill: InvoicePrefill;
      /** The XML's lines for the form, offered on "Usar el detalle del XML" when an order is prefilled. */
      lines: InvoicePrefillLine[] | null;
      /** The row has more lines than an invoice takes: the one direct line instead. */
      tooMany: boolean;
    };

const PAGE = 200;

/** The fields of an `INT_ROW_MISMATCH` (E4) whose expected value is cents or a date. */
const MONEY_FIELDS = new Set(['total', 'idp']);
const DATE_FIELDS = new Set(['invoiceDate']);

/**
 * "Registrar DTE como factura" (UC-INT-004, `/integraciones/dte-recibidos/{id}/filas/{rowId}/registrar`): the row's DTE above the
 * invoice form of UC-PAY-003 (`@bba/widgets`), prefilled from the row: the supplier its NIT names, the series, number, authorisation
 * and date, "Crédito fiscal IVA" as the regime and the DTE allow (never for an `FPEQ` nor when SAT's file gives the IVA as 0,
 * `vatCreditOf`), read-only; for a `CON_OC` row with one
 * suggested order that order picked, with several the suggested ones first in "Facturar una OC"; otherwise one `GASTO` line of the
 * DTE's total on the supplier's debit account. The form's total is shown against the DTE's and "Contabilizar" waits until they agree.
 * It records through `POST …/rows/{rowId}/record` with the row's version and one `Idempotency-Key`, says the invoice's and its
 * entry's numbers and returns to the batch. A row that is no longer recordable (E3) or changed since (E5) returns to the batch
 * with the reason; the other refusals are the form's (a DTE authorisation already on a live invoice, `PAY_DUPLICATE_AUTHORIZATION`,
 * with the invoice's link for `supplier_invoice.read`). A reader who cannot see the row's supplier (no `supplier.read`,
 * UseCase-INT.md "Visibility") is told so instead of the form.
 */
@Component({
  selector: 'bba-dte-record-page',
  imports: [
    PageHeaderComponent,
    ButtonComponent,
    BannerComponent,
    CardComponent,
    KeyValueComponent,
    SpinnerComponent,
    ErrorStateComponent,
    InvoiceFormComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-page-header
      [title]="'integrations.record.title' | translate"
      [subtitle]="'integrations.record.subtitle' | translate"
      [back]="backTarget()"
    />

    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'integrations.record.loading' | translate" />
      }
      @case ('error') {
        <bba-error-state [error]="$any(load()).error" (retry)="start()" />
      }
      @case ('gone') {
        <bba-banner tone="warning" data-testid="record-gone">{{ 'integrations.record.gone' | translate }}</bba-banner>
      }
      @case ('noSupplier') {
        <bba-banner tone="warning" data-testid="record-no-supplier">{{ 'integrations.record.noSupplier' | translate }}</bba-banner>
      }
      @default {
        @if (ready(); as r) {
          <bba-card [heading]="'integrations.record.dte' | translate">
            <bba-key-value data-testid="record-dte" [items]="facts()" />
            @if (r.tooMany) {
              <p class="text-secondary note" data-testid="record-too-many-lines">
                {{ 'integrations.record.tooManyLines' | translate: { count: r.row.lineCount, max: maxLines } }}
              </p>
            }
            @if (r.lines && r.row.orders.length > 0) {
              <div class="note">
                <bba-button
                  variant="outlined"
                  icon="list_alt"
                  data-testid="record-use-lines"
                  [label]="'integrations.record.useLines' | translate"
                  (clicked)="useLines(r.lines)"
                />
              </div>
            }
            @if (r.row.orders.length > 1) {
              <p class="text-secondary note" data-testid="record-orders">
                {{ 'integrations.record.severalOrders' | translate: { count: r.row.orders.length } }}
              </p>
            }
          </bba-card>
          <bba-invoice-form [prefill]="r.prefill" [expected]="r.row.total" [submit]="submit" [refusal]="refusal" />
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
    .note {
      margin: var(--space-2) 0 0;
    }
  `
})
export class RecordPage implements OnInit {
  readonly id = input<string | undefined>();
  readonly rowId = input<string | undefined>();

  private readonly api = inject(IntApi);
  private readonly invoices = inject(PayApi);
  private readonly router = inject(Router);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  protected readonly origin = inject(OriginNav);
  private readonly cameFrom = this.origin.back({
    url: '/integraciones/dte-recibidos',
    label: this.translate.instant('integrations.batchPage.title') as string
  });
  private readonly session = inject(SessionStore);
  private readonly form = viewChild(InvoiceFormComponent);
  protected readonly maxLines = MAX_PREFILL_LINES;

  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly ready = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load : null;
  });
  protected readonly facts = computed(() => {
    const ready = this.ready();
    return ready ? dteFacts(ready.row, (key) => this.t(key)) : [];
  });

  ngOnInit(): void {
    void this.start();
  }

  /** The row, among the batch's recordable ones (`LISTA`, `CON_OC`), read page by page: a batch holds at most 2 000. */
  protected async start(): Promise<void> {
    const batchId = idOf(this.id());
    const rowId = idOf(this.rowId());
    this.load.set({ state: 'loading' });
    if (!batchId || !rowId) {
      this.load.set({ state: 'gone' });
      return;
    }
    try {
      for (let page = 1; ; page++) {
        const answer = await firstValueFrom(
          this.api.getDteBatch({
            path: { id: batchId },
            query: { status: ['LISTA', 'CON_OC'], sort: 'position', page, size: PAGE }
          })
        );
        const row = answer.rows?.items.find((item) => item.id === rowId);
        if (row) {
          const prefill = invoicePrefill(row);
          // A recordable row names its supplier; without it here the reader cannot see suppliers (the API leaves it out).
          if (!prefill) this.load.set({ state: this.session.can('supplier.read') ? 'gone' : 'noSupplier' });
          else await this.ready_(batchId, row, prefill);
          return;
        }
        if (!answer.rows?.page.hasNext) break;
      }
      this.load.set({ state: 'gone' });
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  /**
   * UC-INT-004 revision 17-rest: a row with lines from its XML prefills the form with them (UC-INT-011's answer) in place of the one
   * direct line; with an order prefilled (A1) they are offered on "Usar el detalle del XML". Without `product.read` the lines are not
   * read and the form keeps the direct line.
   */
  private async ready_(batchId: string, row: DteRowResponse, prefill: InvoicePrefill): Promise<void> {
    let lines: InvoicePrefillLine[] | null = null;
    let tooMany = false;
    if ((row.lineCount ?? 0) > 0 && this.session.can('product.read')) {
      const answer = await firstValueFrom(this.api.listDteRowLines({ path: { id: batchId, rowId: row.id } }));
      lines = xmlPrefillLines(row, answer.items);
      tooMany = lines === null && answer.items.length > 0;
    }
    this.load.set({ state: 'ready', row, prefill: prefill.order ? prefill : { ...prefill, lines }, lines, tooMany });
  }

  protected useLines(lines: InvoicePrefillLine[]): void {
    this.form()?.useLines(lines);
  }

  /** Records the row as its invoice, then reads the invoice for its entry's number (the row's answer names the invoice only). */
  protected readonly submit = async (body: SupplierInvoiceRequest, key: string): Promise<void> => {
    const ready = this.ready();
    const batchId = this.id();
    if (!ready || !batchId) return;
    // write-lock-ignore: only the invoice form calls this, and it holds its saving lock from the first press until this resolves.
    const saved = await firstValueFrom(
      this.api.recordDteRow(
        { path: { id: batchId, rowId: ready.row.id }, header: { 'If-Match': ifMatch(ready.row.version), 'Idempotency-Key': key } },
        body
      )
    );
    const invoice = saved.invoice;
    let entry = '';
    if (invoice) {
      try {
        entry = (await firstValueFrom(this.invoices.getSupplierInvoice({ path: { id: invoice.id } }))).entry?.number ?? '';
      } catch {
        entry = '';
      }
    }
    this.toast.success(entry ? 'integrations.record.done' : 'integrations.record.doneNoEntry', { number: invoice?.number ?? '', entry });
    await this.router.navigate(['/integraciones/dte-recibidos', batchId]);
  };

  /**
   * E3 and E5: the row cannot be recorded now, or changed since; back to the batch, read again, with the reason. E4: the field
   * that differs from the DTE and the DTE's value.
   */
  protected readonly refusal: InvoiceRefusal = (error: ApiError): InvoiceFormFailure | 'handled' | null => {
    switch (error.code) {
      case 'INT_ROW_STATUS_INVALID': {
        const status = String(error.params['status'] ?? '');
        this.toast.error('integrations.record.notRecordable', { status: this.label(`status.${status}`, status) });
        this.back();
        return 'handled';
      }
      case 'VERSION_CONFLICT':
        this.toast.error('integrations.record.conflict');
        this.back();
        return 'handled';
      case 'INT_ROW_MISMATCH': {
        const field = String(error.params['field'] ?? '');
        const raw = error.params['expected'];
        const expected =
          raw === null || raw === undefined
            ? this.t('record.mismatchNone')
            : field === 'supplierId'
              ? this.t('record.mismatchSupplier')
              : MONEY_FIELDS.has(field) && typeof raw === 'number'
                ? `Q ${formatMoney(raw)}`
                : DATE_FIELDS.has(field) && typeof raw === 'string'
                  ? formatDate(raw)
                  : typeof raw === 'boolean'
                    ? this.t(raw ? 'common.yes' : 'common.no')
                    : String(raw);
        return { key: 'integrations.record.mismatch', params: { field: this.label(`record.field.${field}`, field), expected } };
      }
      default:
        return null;
    }
  };

  /** "Volver a Lote de DTE recibidos": the batch the row is in (the page is opened from it, so the batch with its filters). */
  protected readonly backTarget = computed<PageOrigin>(() =>
    this.cameFrom.fromOrigin ? this.cameFrom : { url: `/integraciones/dte-recibidos/${this.id()}`, label: this.cameFrom.label }
  );

  protected back(): void {
    void this.router.navigateByUrl(this.backTarget().url);
  }

  private t(key: string, params?: Record<string, unknown>): string {
    return this.translate.instant(`integrations.${key}`, params) as string;
  }

  private label(key: string, raw: string): string {
    const full = `integrations.${key}`;
    const text = this.translate.instant(full) as string;
    return text === full ? raw : text;
  }
}
