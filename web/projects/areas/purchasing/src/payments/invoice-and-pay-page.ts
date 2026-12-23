import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl, Validators } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import type {
  BankAccountResponse,
  DteRowResponse,
  SupplierInvoiceRequest,
  SupplierInvoiceResponse,
  SupplierPaymentResponse,
  SupplierResponse
} from '@bba/api';
import { IntApi } from '@bba/api/int';
import { PayApi } from '@bba/api/pay';
import { SupApi } from '@bba/api/sup';
import { TreApi } from '@bba/api/tre';
import { type ApiError, IdempotencyKey, OriginNav, SessionStore, errorKey, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  CardComponent,
  type ComboOption,
  ComboboxComponent,
  DateInputComponent,
  ErrorStateComponent,
  FieldComponent,
  PageHeaderComponent,
  type SelectOption,
  SelectComponent,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  ToastService,
  formatDate,
  formatMoney,
  todayInGuatemala
} from '@bba/ui';
import { InvoiceFormComponent, type InvoicePrefill, loadSuppliers, supplierOptions } from '@bba/widgets';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { carryOrigin } from '../origin-carry';
import { firstValueFrom } from 'rxjs';
import {
  type DteExclusion,
  PAYMENT_METHODS,
  type PaymentMethod,
  REFERENCE_LENGTH,
  defaultMethod,
  dteExclusion,
  dtePrefill,
  methodAllowed,
  paymentBody,
  payingAccounts,
  referenceFault,
  referenceRequired
} from '../payment-rules';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready' };

/** What the person records: a received DTE picked from SAT's base, or a non-FEL document typed with its support. */
type Source = { kind: 'dte'; row: DteRowResponse; prefill: InvoicePrefill } | { kind: 'nofel' };

/** A received DTE of the supplier with the reason it cannot be recorded here, or null when it can. */
interface DteChoice {
  readonly row: DteRowResponse;
  readonly exclusion: DteExclusion | null;
}

/** The recorded invoice and what became of its payment. */
type Outcome =
  | { state: 'paying'; invoice: SupplierInvoiceResponse }
  | { state: 'refused'; invoice: SupplierInvoiceResponse; key: string; params: Record<string, unknown> };

/** At most this many of the supplier's ready DTEs are listed; the rest are a filter away on the supplier's page. */
const DTE_SIZE = 100;

/**
 * "Registrar factura y pagar" (UC-PAY-003 A6, the 14-rest list's A4; slice 14b stage 2, gap G-14, N-13 a): for a holder of
 * `supplier_invoice.post` and `payment.prepare`. The supplier and the payment's bank account, method, reference and date first; then
 * the document: one of the supplier's received DTEs ready to record (UC-INT-008, `LISTA`, under `dte_import.read`; a row of a supplier
 * with an order open for invoicing, an asset supplier's, or one dated after the payment date is shown excluded, "Registrar en
 * Compras"), or "Documento no FEL" typed with its support (a FEL is never typed here). The invoice form records it (UC-PAY-003), then
 * the page prepares its payment for the invoice's balance (UC-PAY-008): two requests. A refused payment leaves the invoice recorded as
 * a payable and says so, with "Reintentar pago" and the payment form.
 */
@Component({
  selector: 'bba-invoice-and-pay-page',
  imports: [
    RouterLink,
    BannerComponent,
    ButtonComponent,
    CardComponent,
    ComboboxComponent,
    DateInputComponent,
    ErrorStateComponent,
    FieldComponent,
    InvoiceFormComponent,
    PageHeaderComponent,
    SelectComponent,
    SpinnerComponent,
    StatusTagComponent,
    TableComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-page-header
      [back]="backTo"
      [title]="'purchasing.invoiceAndPay.title' | translate"
      [subtitle]="'purchasing.invoiceAndPay.subtitle' | translate"
    />

    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'purchasing.invoiceAndPay.loading' | translate" />
      }
      @case ('error') {
        <bba-error-state [error]="$any(load()).error" (retry)="start()" />
      }
      @default {
        @if (outcome(); as done) {
          @if (done.state === 'refused') {
            <bba-banner tone="warning" data-testid="payment-refused">
              {{
                'purchasing.invoiceAndPay.refused' | translate: { number: done.invoice.number, reason: (done.key | translate: done.params) }
              }}
            </bba-banner>
            <div class="actions">
              <a
                class="link"
                data-testid="recorded-invoice"
                [routerLink]="['/compras/facturas', done.invoice.id]"
                [state]="origin.from()"
                >{{ done.invoice.number }}</a
              >
              <bba-button
                variant="filled"
                icon="refresh"
                data-testid="retry-payment"
                [label]="'purchasing.invoiceAndPay.retry' | translate"
                [loading]="paying()"
                (clicked)="pay(done.invoice)"
              />
              <bba-button
                variant="outlined"
                icon="paid"
                data-testid="payment-form"
                [label]="'purchasing.invoiceAndPay.paymentForm' | translate"
                (clicked)="paymentForm(done.invoice)"
              />
            </div>
          } @else {
            <bba-spinner [label]="'purchasing.invoiceAndPay.paying' | translate: { number: done.invoice.number }" />
          }
        } @else {
          <bba-card [heading]="'purchasing.invoiceAndPay.payment' | translate">
            <div class="form-row pay-row">
              <bba-combobox
                class="supplier"
                data-testid="pay-supplier"
                [label]="'purchasing.invoiceAndPay.supplier' | translate"
                [control]="supplierId"
                [options]="supplierChoices()"
              />
              <bba-select
                data-testid="pay-bank"
                [label]="'purchasing.invoiceAndPay.bank' | translate"
                [control]="bankAccountId"
                [options]="bankOptions()"
              />
              <bba-select
                data-testid="pay-method"
                [label]="'purchasing.invoiceAndPay.method' | translate"
                [control]="method"
                [options]="methodOptions()"
              />
              <bba-field
                data-testid="pay-reference"
                [label]="'purchasing.invoiceAndPay.reference' | translate"
                [control]="reference"
                [maxLength]="referenceLength"
                [hint]="(referenceOptional() ? 'purchasing.invoiceAndPay.referenceLater' : '') | translate"
                name="reference"
              />
              <bba-date-input
                data-testid="pay-date"
                [label]="'purchasing.invoiceAndPay.date' | translate"
                [control]="paymentDate"
                [max]="today"
                name="paymentDate"
              />
            </div>
          </bba-card>

          @if (supplier(); as s) {
            @if (!source()) {
              <bba-card [heading]="'purchasing.invoiceAndPay.document' | translate">
                @if (canDtes) {
                  @if (dtesFailure(); as failure) {
                    <bba-error-state [error]="failure" (retry)="reloadDtes()" />
                  } @else if (dtesLoading()) {
                    <bba-spinner [label]="'purchasing.invoiceAndPay.dtesLoading' | translate" />
                  } @else if (dtes().length === 0) {
                    <p class="text-secondary" data-testid="no-dtes">{{ 'purchasing.invoiceAndPay.noDtes' | translate }}</p>
                  } @else {
                    <bba-table data-testid="pay-dtes" [label]="'purchasing.invoiceAndPay.dtes' | translate">
                      <thead>
                        <tr>
                          <th scope="col">{{ 'purchasing.invoiceAndPay.dte' | translate }}</th>
                          <th scope="col">{{ 'purchasing.invoiceAndPay.issued' | translate }}</th>
                          <th scope="col" class="num">{{ 'purchasing.invoiceAndPay.total' | translate }}</th>
                          <th scope="col">
                            <span class="visually-hidden">{{ 'purchasing.invoiceAndPay.action' | translate }}</span>
                          </th>
                        </tr>
                      </thead>
                      <tbody>
                        @for (choice of dtes(); track choice.row.id) {
                          <tr [attr.data-testid]="'pay-dte-' + choice.row.series + '-' + choice.row.number">
                            <td class="mono">{{ choice.row.dteType }} {{ choice.row.series }}-{{ choice.row.number }}</td>
                            <td>{{ date(choice.row.issueDate) }}</td>
                            <td class="num">Q {{ money(choice.row.total) }}</td>
                            <td>
                              @if (choice.exclusion; as why) {
                                <bba-status-tag
                                  tone="neutral"
                                  data-testid="dte-excluded"
                                  [label]="'purchasing.invoiceAndPay.excluded.' + why | translate"
                                />
                              } @else {
                                <bba-button
                                  variant="text"
                                  icon="task_alt"
                                  data-testid="use-dte"
                                  [label]="'purchasing.invoiceAndPay.use' | translate"
                                  (clicked)="useDte(choice.row, s)"
                                />
                              }
                            </td>
                          </tr>
                        }
                      </tbody>
                    </bba-table>
                  }
                }
                <div class="actions">
                  <bba-button
                    variant="outlined"
                    icon="description"
                    data-testid="use-nofel"
                    [label]="'purchasing.invoiceAndPay.nonFel' | translate"
                    (clicked)="useNonFel()"
                  />
                  <span class="text-secondary">{{ 'purchasing.invoiceAndPay.nonFelHint' | translate }}</span>
                </div>
              </bba-card>
            } @else {
              <div class="actions">
                <bba-button
                  variant="text"
                  icon="undo"
                  data-testid="change-document"
                  [label]="'purchasing.invoiceAndPay.change' | translate"
                  (clicked)="source.set(null)"
                />
              </div>
              @if (dateRefused()) {
                <bba-banner tone="warning" data-testid="date-after-payment">{{
                  'purchasing.invoiceAndPay.dateAfterPayment' | translate
                }}</bba-banner>
              }
              @if (paymentReady()) {
                @switch (source()!.kind) {
                  @case ('dte') {
                    <bba-invoice-form
                      [prefill]="$any(source()).prefill"
                      [expected]="$any(source()).row.total"
                      [direct]="true"
                      [submit]="record"
                    />
                  }
                  @default {
                    <bba-invoice-form [supplier]="s.id" [nonFel]="true" [direct]="true" [submit]="record" />
                  }
                }
              } @else {
                <bba-banner tone="info" data-testid="payment-incomplete">{{
                  'purchasing.invoiceAndPay.paymentFirst' | translate
                }}</bba-banner>
              }
            }
          }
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
      align-items: center;
      gap: var(--space-3);
      margin-top: var(--space-3);
    }
    /* The supplier takes a row of its own; bank, method, reference and date wrap beneath it instead of running off the card. */
    .pay-row {
      display: grid;
      grid-template-columns: repeat(auto-fit, minmax(min(11rem, 100%), 1fr));
      align-items: start;
    }
    .pay-row .supplier {
      grid-column: 1 / -1;
    }
  `
})
export class InvoiceAndPayPage implements OnInit {
  private readonly payApi = inject(PayApi);
  private readonly suppliersApi = inject(SupApi);
  private readonly treasury = inject(TreApi);
  private readonly integrations = inject(IntApi);
  private readonly session = inject(SessionStore);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  protected readonly origin = inject(OriginNav);
  /** UX-2: back to the page this one was opened from, else the list (read once: the page may rewrite its own query). */
  protected readonly backTo = this.origin.back({
    url: '/compras/pagos',
    label: this.translate.instant('purchasing.payments.title') as string
  });
  private readonly router = inject(Router);
  private readonly destroy = inject(DestroyRef);

  protected readonly today = todayInGuatemala();
  protected readonly referenceLength = REFERENCE_LENGTH;
  protected readonly canDtes = this.session.can('dte_import.read');
  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly suppliers = signal<readonly SupplierResponse[]>([]);
  protected readonly supplierChoices = signal<ComboOption[]>([]);
  protected readonly banks = signal<readonly BankAccountResponse[]>([]);
  protected readonly dtes = signal<readonly DteChoice[]>([]);
  protected readonly dtesLoading = signal(false);
  protected readonly dtesFailure = signal<ApiError | null>(null);
  /** A document dated after the payment date is not recorded here: its payment would be refused (UC-PAY-008 E2). */
  protected readonly dateRefused = signal(false);
  protected readonly source = signal<Source | null>(null);
  protected readonly outcome = signal<Outcome | null>(null);
  protected readonly paying = signal(false);
  private readonly payKey = new IdempotencyKey();

  protected readonly supplierId = new FormControl<string | null>(null, Validators.required);
  protected readonly bankAccountId = new FormControl<string | null>(null, Validators.required);
  protected readonly method = new FormControl<PaymentMethod | null>(null, Validators.required);
  protected readonly reference = new FormControl('', { nonNullable: true });
  protected readonly paymentDate = new FormControl(this.today, { nonNullable: true, validators: Validators.required });

  private readonly tick = signal(0);
  protected readonly supplier = computed(() => {
    this.tick();
    return this.suppliers().find((item) => item.id === this.supplierId.value) ?? null;
  });
  protected readonly bankOptions = computed<SelectOption[]>(() =>
    this.banks().map((bank) => ({ value: bank.id, label: `${bank.name} · ${bank.accountNumber}` }))
  );
  protected readonly methodOptions = computed<SelectOption[]>(() => {
    const supplier = this.supplier();
    return PAYMENT_METHODS.filter((method) => methodAllowed(method, supplier?.bankVerified ?? false)).map((method) => ({
      value: method,
      label: this.translate.instant(`purchasing.method.${method}`) as string
    }));
  });
  protected readonly referenceOptional = computed(() => {
    this.tick();
    return !referenceRequired(this.method.value);
  });
  /** The payment's fields are complete and well formed: the invoice form shows only then, so the record is followed by its payment. */
  protected readonly paymentReady = computed(() => {
    this.tick();
    const reference = this.reference.value.trim();
    return (
      !!this.bankAccountId.value &&
      !!this.method.value &&
      !!this.paymentDate.value &&
      (reference !== '' || !referenceRequired(this.method.value)) &&
      referenceFault(this.method.value, reference) === null
    );
  });

  ngOnInit(): void {
    for (const control of [this.bankAccountId, this.method, this.reference, this.paymentDate]) {
      control.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe(() => this.tick.update((n) => n + 1));
    }
    this.supplierId.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe(() => {
      this.tick.update((n) => n + 1);
      this.source.set(null);
      const supplier = this.supplier();
      if (supplier) this.method.setValue(defaultMethod(supplier));
      void this.loadDtes();
    });
    // The DTEs dated after the payment date are excluded (V231 "Emisión posterior a la fecha del pago"): read again on a change.
    this.paymentDate.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe(() => this.classify());
    void this.start();
  }

  protected async start(): Promise<void> {
    this.load.set({ state: 'loading' });
    try {
      const [suppliers, banks] = await Promise.all([loadSuppliers(this.suppliersApi, 'ACTIVO'), this.loadBanks()]);
      // A supplier from abroad's invoices wait for slice 16 (BR-SUP-022): only the local ones.
      const local = suppliers.filter((supplier) => supplier.origin === 'LOCAL');
      this.suppliers.set(local);
      this.supplierChoices.set(supplierOptions(local));
      this.banks.set(banks);
      if (banks.length === 1) this.bankAccountId.setValue(banks[0].id);
      this.load.set({ state: 'ready' });
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  private async loadBanks(): Promise<BankAccountResponse[]> {
    const items: BankAccountResponse[] = [];
    for (let page = 1; ; page++) {
      const answer = await firstValueFrom(this.treasury.listBankAccounts({ query: { page, size: 200 } }));
      items.push(...answer.items);
      if (!answer.page.hasNext) return payingAccounts(items);
    }
  }

  /** UC-INT-008: the supplier's DTEs `LISTA` and `CON_OC` (shown excluded), newest first; none without `dte_import.read` or a NIT. */
  private rows: readonly DteRowResponse[] = [];

  private async loadDtes(): Promise<void> {
    this.rows = [];
    this.dtes.set([]);
    this.dtesFailure.set(null);
    const supplier = this.supplier();
    if (!this.canDtes || !supplier?.nit) return;
    this.dtesLoading.set(true);
    try {
      const answer = await firstValueFrom(
        this.integrations.listReceivedDtes({
          query: { nit: supplier.nit, status: ['LISTA', 'CON_OC'], size: DTE_SIZE, sort: '-issueDate' }
        })
      );
      if (this.supplierId.value !== supplier.id) return;
      this.rows = answer.items;
      this.classify();
    } catch (error) {
      this.rows = [];
      this.dtes.set([]);
      this.dtesFailure.set(toApiError(error));
    } finally {
      this.dtesLoading.set(false);
    }
  }

  protected reloadDtes(): void {
    void this.loadDtes();
  }

  private classify(): void {
    const supplier = this.supplier();
    if (!supplier) return;
    this.dtes.set(this.rows.map((row) => ({ row, exclusion: dteExclusion(row, supplier, this.paymentDate.value) })));
  }

  protected useDte(row: DteRowResponse, supplier: SupplierResponse): void {
    this.source.set({ kind: 'dte', row, prefill: dtePrefill(row, supplier.id) });
  }

  protected useNonFel(): void {
    this.source.set({ kind: 'nofel' });
  }

  /** UC-PAY-003 through the form; then the payment (UC-PAY-008), whose refusal leaves the invoice recorded. */
  protected readonly record = async (body: SupplierInvoiceRequest, key: string): Promise<void> => {
    // Checked before the record, which cannot be undone here: a document dated after the payment date is paid from Compras later.
    this.dateRefused.set(body.invoiceDate > this.paymentDate.value);
    if (this.dateRefused()) return;
    const saved = await firstValueFrom(this.payApi.recordSupplierInvoice({ header: { 'Idempotency-Key': key } }, body));
    if (!saved.entry) {
      // A waiting invoice (UC-PAY-003 A5) is not paid until its differences are authorised: its page says why.
      this.toast.success('widgets.invoiceForm.waiting', { number: saved.number, count: saved.differences?.length ?? 0 });
      await this.router.navigate(['/compras/facturas', saved.id], carryOrigin(this.backTo));
      return;
    }
    if (saved.balance === 0) {
      // Slice 14c-1 (BR-PAY-032): an advance paid the whole invoice, so there is nothing left to pay; its page shows the application.
      this.toast.success('purchasing.invoiceAndPay.paidByAdvance', { number: saved.number, advance: saved.advance?.number ?? '' });
      await this.router.navigate(['/compras/facturas', saved.id], carryOrigin(this.backTo));
      return;
    }
    this.payKey.renew();
    await this.pay(saved);
  };

  /** UC-PAY-008 for the invoice's balance, with the ISR its supplier's mode suggests (BR-PAY-026); "Reintentar pago" sends it again. */
  protected async pay(invoice: SupplierInvoiceResponse): Promise<void> {
    if (this.paying()) return;
    this.paying.set(true);
    if (this.outcome()?.state !== 'refused') this.outcome.set({ state: 'paying', invoice });
    const { body } = paymentBody(
      {
        supplierId: invoice.supplier.id,
        bankAccountId: this.bankAccountId.value!,
        method: this.method.value!,
        reference: this.reference.value,
        paymentDate: this.paymentDate.value,
        notes: ''
      },
      [{ invoiceId: invoice.id, amount: invoice.balance, ...(invoice.isr ? { isrAmount: invoice.isr.suggested } : {}) }]
    );
    let saved: SupplierPaymentResponse;
    try {
      saved = await firstValueFrom(this.payApi.prepareSupplierPayment({ header: { 'Idempotency-Key': this.payKey.current() } }, body));
    } catch (error) {
      const refusal = toApiError(error);
      this.outcome.set({ state: 'refused', invoice, key: errorKey(refusal.code), params: { ...refusal.params } });
      this.paying.set(false);
      return;
    }
    this.payKey.renew();
    this.toast.success('purchasing.invoiceAndPay.done', { invoice: invoice.number, payment: saved.number });
    try {
      await this.router.navigate(['/compras/pagos', saved.id], carryOrigin(this.backTo));
    } finally {
      this.paying.set(false);
    }
  }

  protected paymentForm(invoice: SupplierInvoiceResponse): void {
    void this.origin.open(this.router.createUrlTree(['/compras/pagos/nuevo'], { queryParams: { proveedor: invoice.supplier.id } }));
  }

  protected date(iso: string): string {
    return formatDate(iso);
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }
}
