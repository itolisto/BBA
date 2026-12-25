import { DOCUMENT } from '@angular/common';
import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, inject, input, signal, viewChild } from '@angular/core';
import { takeUntilDestroyed, toSignal } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { MatDialog } from '@angular/material/dialog';
import { Router, RouterLink } from '@angular/router';
import type {
  AccountLookupResponse,
  BankAccountResponse,
  CashSessionResponse,
  CustomerResponse,
  ProductResponse,
  SaleResponse
} from '@bba/api';
import { CliApi } from '@bba/api/cli';
import { CoaApi } from '@bba/api/coa';
import { DimApi } from '@bba/api/dim';
import { InvApi } from '@bba/api/inv';
import { OrgApi } from '@bba/api/org';
import { PosApi } from '@bba/api/pos';
import { SalApi } from '@bba/api/sal';
import { TreApi } from '@bba/api/tre';
import {
  ActionLock,
  type ApiError,
  IdempotencyKey,
  OriginNav,
  PageLeave,
  type PageLeaveState,
  SessionStore,
  errorKey,
  runFromTrigger,
  toApiError
} from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  CardComponent,
  ConfirmDialogService,
  type ComboOption,
  ComboboxComponent,
  EmptyStateComponent,
  ErrorStateComponent,
  FieldComponent,
  InfoTipComponent,
  MoneyInputComponent,
  PageHeaderComponent,
  ReasonComponent,
  type SelectOption,
  SelectComponent,
  SpinnerComponent,
  ToastService,
  dialogSize,
  formatMoney,
  formatQuantity,
  quantityText,
  todayInGuatemala
} from '@bba/ui';
import {
  NO_DIMENSIONS,
  canLookUpAccounts,
  canLookUpDimensions,
  loadDimensionOptions,
  lookUpAccountsById,
  lookUpAccountsByRole
} from '@bba/widgets';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom, startWith } from 'rxjs';
import {
  type TicketLine,
  addToTicket,
  changeOf,
  counterFieldLabel,
  counterQuantity,
  priceFor,
  stockCovers,
  tenderedCovers
} from '../cash-rules';
import { myOpenSessions } from '../cash/cash-choices';
import { OpenSessionDialog } from '../cash/open-session-dialog';
import { type CoSignRequest, type CoSignResult, type CoSignStale, CoSignDialog } from '../cosign/cosign-dialog';
import {
  type DimensionField,
  FINAL_CONSUMER_LIMIT,
  MAX_SALE_LINES,
  type PreviewAccount,
  segmentDiscount,
  segmentDiscountOf,
  type SegmentRates,
  counterCreditAllowed,
  counterCustomers,
  idFilterOf,
  finalConsumerNotice,
  proposedDimensions,
  receiverOf,
  requiredDimensions,
  PAYMENT_REFERENCE_MAX,
  mixedParts,
  paymentReferenceValid,
  saleBody,
  saleTotals,
  vatRateOn
} from '../sale-rules';
import { loadBankAccounts, loadCustomers, loadProducts } from '../sales/sale-choices';
import { SaleTicketComponent, type TicketIssuer } from '../sales/sale-ticket';
import { FelSimulatedBannerComponent } from '../fel-simulated-banner';

/** The payment forms of the counter (BR-POS-003): "Transferencia" only for `bank.read` (UC-SAL-003 E17). */
type Method = 'CASH' | 'CARD' | 'MIXED' | 'BANK_ACCOUNT' | 'CREDIT';

interface Choices {
  readonly customers: readonly CustomerResponse[];
  readonly customerOptions: ComboOption[];
  readonly products: ReadonlyMap<string, ProductResponse>;
  readonly productOptions: ComboOption[];
  readonly dimensionOptions: Readonly<Record<DimensionField, readonly ComboOption[]>>;
  readonly bankAccounts: readonly BankAccountResponse[];
  /** UC-COA-010: the accounts the preview names, by id: the system roles' (read at the start) and the ones a customer or a bank account names (read at the issue). */
  readonly accounts: ReadonlyMap<string, AccountLookupResponse>;
  readonly roles: ReadonlyMap<string, PreviewAccount>;
}

/** The system roles the counter's entry posts by (BR-SAL-014, BR-POS-003, BR-POS-012): the debit, the IVA, the sales, the cost and the stock. */
const COUNTER_ROLES = ['CASH', 'CARD_RECEIVABLES', 'RECEIVABLES', 'SALES', 'VAT_DEBIT', 'COST_OF_SALES', 'INVENTORY'];

type Load =
  { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; sessions: CashSessionResponse[]; choices: Choices };

/** The counter's customers, as the box offers them: every active one but an INSTITUCIONAL (BR-CLI-013). */
function customerChoices(customers: readonly CustomerResponse[]): Pick<Choices, 'customers' | 'customerOptions'> {
  return {
    customers,
    customerOptions: counterCustomers(customers).map((c) => ({
      value: c.id,
      code: c.code,
      label: `${c.legalName} · ${c.idKind === 'CUI' ? 'CUI' : 'NIT'} ${c.nit}`
    }))
  };
}

/** What the last issue said (UC-SAL-003 A1, A2, the counter's notice). */
interface Issued {
  readonly tone: 'success' | 'warning' | 'danger';
  readonly key: string;
  readonly params: Record<string, unknown>;
  readonly saleId: string;
}

/** BR-SAL-023: a ticket line's co-signature, for the quantity and price it was given for, and who gave it. */
interface TicketProof {
  readonly id: string;
  readonly quantity: number;
  readonly unitPrice: number;
  readonly cosigner: string;
}

/**
 * "Punto de venta" (`/ventas/punto-de-venta`, menu for `sale.create` with `cash.operate`): the fast counter over UC-SAL-003, with no
 * endpoint of its own (A11). The header shows the cashier's open session at the branch (its number, the branch, "Efectivo esperado")
 * with a link to it, and for `sale_note.create` "Devoluciones y notas" opens the credit note's form (UC-SAL-036); with none,
 * "Abrir caja" and nothing else; with sessions at several branches, "Sucursal" chooses (`?sucursal=`).
 * The customer is the consumer final by default, or one of the active customers but an INSTITUCIONAL (T-AR, BR-CLI-013); the condition
 * is Contado, or Crédito for an associate with credit (T-AR, UC-SAL-003 A4; counted in the cashier's session since T-PRICE stage 5). "Buscar producto"
 * by code or name adds the product as it is chosen (a barcode reader types the code and Enter); a product added again adds to its
 * line, re-priced at the summed quantity's tier (BR-INV-006). "Cobrar" opens the payment: Efectivo (default) with "Efectivo recibido"
 * and "Vuelto", Tarjeta, or Transferencia for `bank.read`; "Emitir factura" is disabled while the cash received is below the total.
 * The payment card shows the receiver the sale will carry and, with a discount, the subtotal before it. A sale to the consumer final
 * has one notice (E9): from the limit on a warning, with "Emitir factura" disabled; below it, at payment, a hint that it takes no
 * credit note. Both offer "Identificar al cliente", which reads the customers again and puts the focus in the customer box.
 * The sale is issued at the session's branch, today, with the dimensions proposed as on "Nueva factura" (the customer's defaults,
 * else the sales account's). The answer's FEL state chooses the notice, with the change to give; the ticket starts again. A refusal
 * keeps the ticket. Leaving with lines in the ticket asks first, and is refused while the sale is being sent (`leaveGuard` on the
 * route, `PageLeave`; UC-SAL-003 A11).
 */
@Component({
  selector: 'bba-counter-page',
  imports: [
    RouterLink,
    PageHeaderComponent,
    ButtonComponent,
    CardComponent,
    BannerComponent,
    ComboboxComponent,
    FieldComponent,
    InfoTipComponent,
    MoneyInputComponent,
    ReasonComponent,
    SaleTicketComponent,
    FelSimulatedBannerComponent,
    SelectComponent,
    SpinnerComponent,
    ErrorStateComponent,
    EmptyStateComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: { '(window:afterprint)': 'afterPrint()' },
  templateUrl: './counter-page.html',
  styleUrl: './counter-page.scss'
})
export class CounterPage implements OnInit {
  readonly sucursal = input<string | undefined>();

  private readonly sales = inject(SalApi);
  private readonly pos = inject(PosApi);
  private readonly customersApi = inject(CliApi);
  private readonly inventory = inject(InvApi);
  private readonly dimensions = inject(DimApi);
  private readonly coa = inject(CoaApi);
  private readonly treasury = inject(TreApi);
  private readonly dialog = inject(MatDialog);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly router = inject(Router);
  private readonly org = inject(OrgApi);
  private readonly document = inject(DOCUMENT);
  protected readonly origin = inject(OriginNav);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  private readonly store = inject(SessionStore);
  private readonly destroy = inject(DestroyRef);
  private readonly pageLeave = inject(PageLeave);
  private readonly key = new IdempotencyKey();

  protected readonly canBanks = this.store.can('bank.read');
  /** UC-SAL-036: the way from the counter to a new credit note ("Devoluciones y notas"). */
  protected readonly canNote = this.store.can('sale_note.create');
  /**
   * G-43 (V231's "Revisar para publicar"): a line's "Revisar precio" opens "Fijación de precios" for the session's branch and the
   * line's product, for who may set a price and sees costs (`sale_price.update` and `stock_cost.read`, ADR-0024 1h) and may open the
   * page (`product.read`, its route's guard).
   */
  protected readonly canReviewPrice =
    this.store.can('sale_price.update') && this.store.can('stock_cost.read') && this.store.can('product.read');
  /** P2 (7d parity check): the stock at the session's branch, shown and checked at add for `stock.read` (CAJERO holds it). */
  protected readonly canStock = this.store.can('stock.read');
  /** Bumped when a product's detail arrives, so the ticket's stock lines follow. */
  private readonly detailsRead = signal(0);
  protected readonly maxLines = MAX_SALE_LINES;
  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly ticket = signal<TicketLine[]>([]);
  protected readonly paying = signal(false);
  /** One "Emitir factura" at a time, from the press on, the repriced question included. */
  private readonly askLock = new ActionLock();
  /** The button and the ticket, from the account lookup on: not during the question, so "Cancelar" gives the button its focus back. */
  private readonly issueLock = new ActionLock();
  protected readonly saving = this.issueLock.running;
  /** What leaving the counter would cost now (UC-SAL-003 A11): a chosen customer with no lines is not a ticket. */
  private readonly leaveState = computed<PageLeaveState>(() => {
    const count = this.ticket().length;
    if (count === 0) return { kind: 'free' };
    if (this.saving()) return { kind: 'busy', message: 'sales.counter.leave.busy' };
    return {
      kind: 'open',
      title: 'sales.counter.leave.title',
      message: 'sales.counter.leave.message',
      confirmLabel: 'sales.counter.leave.confirm',
      cancelLabel: 'sales.counter.leave.stay',
      params: { count }
    };
  });
  /** "Identificar al cliente": one read of the customers at a time. */
  private readonly identifyLock = new ActionLock();
  protected readonly identifying = this.identifyLock.running;
  private readonly customerBox = viewChild<ComboboxComponent>('customerBox');
  /** A new customer is requested in "Clientes" (UC-CLI-003), which the cashier profile may not do. */
  protected readonly canRequestCustomer = this.store.can('customer.create');
  protected readonly finalConsumerLimit = formatMoney(FINAL_CONSUMER_LIMIT);
  /** "Abrir caja", from the press until the sessions are read again (GEN-10). */
  protected readonly openLock = new ActionLock();
  protected readonly issued = signal<Issued | null>(null);
  /** The sale last issued, for "Imprimir ticket" in the success banner (GAP-SALES-06). */
  protected readonly lastSale = signal<SaleResponse | null>(null);
  private readonly company = signal<TicketIssuer | null>(null);
  protected readonly issuer = computed<TicketIssuer>(() => this.company() ?? { name: this.store.me()?.tenant?.name ?? '', nit: null });
  protected readonly printing = signal(false);
  /** The ticket is in the page from "Imprimir ticket" until the print dialog closes (`afterprint`). */
  protected readonly ticketShown = signal(false);
  /** "Emitir factura" was pressed with the cash short: the error shows even if the field was never typed in. */
  private readonly attempted = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown>; link?: { route: string[]; label: string } } | null>(
    null
  );
  /** Each product's detail (its price tiers), read once when it is first added. */
  private readonly details = new Map<string, ProductResponse>();
  /** Slice 12d (UC-INV-023): a product's own price at a branch, by `branch|product`; null when the tiers apply there. */
  private readonly branchPrices = new Map<string, number | null>();
  /**
   * N-18 (T-PRICE): the ticket's totals before and after the server refused a line at a list price that moved, and the ticket was
   * read again; the next "Emitir factura" asks the cashier to charge the new total first (UC-SAL-003 A11, step 4).
   */
  private readonly repriced = signal<{ before: number; after: number } | null>(null);
  /** BR-SAL-024: the company's discount rate of each segment (UC-INV-027); null until read (or without `product.read`). */
  private readonly rates = signal<SegmentRates | null>(null);
  /**
   * BR-SAL-023: the supervisor's proof of a ticket line priced off its list price, by product; good only while the line keeps the
   * quantity and the price it was given for (adding more of the product puts the list price back).
   */
  private readonly proofs = signal<ReadonlyMap<string, TicketProof>>(new Map());
  private readonly chosenBranch = signal<string | null>(null);

  protected readonly branch = new FormControl<string | null>(null);
  protected readonly customerId = new FormControl<string | null>(null);
  protected readonly productId = new FormControl<string | null>(null);
  protected readonly quantity = new FormControl('1', { nonNullable: true });
  protected readonly method = new FormControl<string | null>('CASH');
  protected readonly tendered = new FormControl<number | null>(null);
  protected readonly bankAccountId = new FormControl<string | null>(null);
  /** Slice 15b (BR-POS-011): the card voucher's authorisation or the transfer's reference. */
  protected readonly reference = new FormControl('', { nonNullable: true });
  protected readonly referenceMax = PAYMENT_REFERENCE_MAX;
  /** Slice 15b stage 3 (BR-POS-012): "Mixto": the cash typed; the card part is the rest of the total, shown, never typed. */
  protected readonly mixedCash = new FormControl<number | null>(null);

  protected readonly methodValue = toSignal(this.method.valueChanges.pipe(startWith(this.method.value)), { initialValue: 'CASH' });
  private readonly tenderedValue = toSignal(this.tendered.valueChanges.pipe(startWith(null)), { initialValue: null });
  private readonly mixedCashValue = toSignal(this.mixedCash.valueChanges.pipe(startWith(null)), { initialValue: null });
  private readonly customerValue = toSignal(this.customerId.valueChanges.pipe(startWith(null)), { initialValue: null });

  protected readonly choices = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.choices : null;
  });
  protected readonly sessions = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.sessions : [];
  });
  /** The session the counter sells in: the chosen branch's, else the first; the sale's branch is always the session's. */
  protected readonly session = computed(() => {
    const sessions = this.sessions();
    const wanted = this.chosenBranch() ?? idFilterOf(this.sucursal());
    return sessions.find((session) => session.branch.id === wanted) ?? sessions[0] ?? null;
  });
  protected readonly branchOptions = computed<SelectOption[]>(() =>
    this.sessions().map((session) => ({ value: session.branch.id, label: `${session.branch.code} ${session.branch.name}` }))
  );
  protected readonly methodOptions = computed<SelectOption[]>(() => [
    { value: 'CASH', label: this.t('counter.method.CASH') },
    { value: 'CARD', label: this.t('counter.method.CARD') },
    { value: 'MIXED', label: this.t('counter.method.MIXED') },
    ...(this.canBanks ? [{ value: 'BANK_ACCOUNT', label: this.t('counter.method.BANK_ACCOUNT') }] : []),
    ...(this.creditOffered() ? [{ value: 'CREDIT', label: this.t('counter.method.CREDIT') }] : [])
  ]);
  protected readonly bankOptions = computed<SelectOption[]>(() =>
    (this.choices()?.bankAccounts ?? []).map((account) => ({ value: account.id, label: `${account.name} · ${account.bankName}` }))
  );

  protected readonly customer = computed(() => {
    this.customerValue();
    const id = this.customerId.value;
    return this.choices()?.customers.find((item) => item.id === id) ?? null;
  });

  /** The ticket's lines as the page shows them, with the totals (IVA included) of UC-SAL-003's rules. */
  protected readonly summary = computed(() => {
    const choices = this.choices();
    const lines = this.ticket();
    const rate = vatRateOn(todayInGuatemala());
    const product = (id: string) => choices?.products.get(id) ?? null;
    const draft = lines.map((line) => ({
      kind: product(line.productId)?.kind ?? null,
      quantity: quantityText(line.quantity),
      unitPrice: line.unitPrice
    }));
    const exempt = this.customer()?.vatExempt ?? false;
    const plain = saleTotals(draft, 0, exempt, rate);
    // BR-SAL-024: "Ahorro socio" or "Ahorro empleado" on a sale counted in the session; the server computes it.
    const saving = this.segmentSaving();
    const totals = saving ? saleTotals(draft, segmentDiscount(plain.subtotal, saving.rateBp), exempt, rate) : plain;
    return {
      totals,
      rate,
      rows: lines.map((line, index) => ({
        line,
        product: product(line.productId),
        amount: totals.lines[index]?.amount ?? null,
        authorized: this.proofOf(line)?.cosigner ?? null
      })),
      units: lines.reduce((sum, line) => sum + line.quantity, 0)
    };
  });

  protected readonly total = computed(() => this.summary().totals.total);
  protected readonly receiver = computed(() => receiverOf(this.customer()));
  protected readonly finalNotice = computed(() =>
    finalConsumerNotice(this.customer()?.finalConsumer ?? false, this.total(), this.paying())
  );
  protected readonly overLimit = computed(() => this.finalNotice() === 'limit');
  /**
   * T-AR (BR-SAL-004 as revised, BR-CLI-013): "Crédito" at the counter only for an associate (`SOCIO`) with credit enabled, as V231's
   * till; a credit sale counted in the cashier's session (T-PRICE stage 5, BR-POS-004), collected by receipt.
   */
  protected readonly creditOffered = computed(() => counterCreditAllowed(this.customer()));
  /**
   * BR-SAL-024, BR-POS-004 (T-PRICE stage 5): the segment discount of this sale, from its customer's segment and how it is paid: a
   * SOCIO's or an EMPLEADO's in Caja or by card, and a SOCIO's credit sale (counted in the session too). The counter offers no
   * INSTITUCIONAL customer, whose discount is on any sale (the Ventas invoice, `sale-form-page`).
   */
  protected readonly segmentSaving = computed(() => {
    const method = this.methodValue();
    const counted = method === 'CASH' || method === 'CARD' || method === 'MIXED' || method === 'CREDIT';
    return segmentDiscountOf(this.customer()?.segment, counted, this.rates());
  });
  protected savingRateText(): string {
    const saving = this.segmentSaving();
    return saving === null ? '—' : formatQuantity(saving.rateBp * 10);
  }
  protected readonly cashMethod = computed(() => this.methodValue() === 'CASH');
  /** Slice 15b stage 3 (BR-POS-012): the card part of "Mixto", the total less the cash typed; null until both are above 0. */
  protected readonly mixed = computed(() => (this.methodValue() === 'MIXED' ? mixedParts(this.total(), this.mixedCashValue()) : null));
  protected readonly change = computed(() => (this.cashMethod() ? changeOf(this.tenderedValue(), this.total()) : null));
  /** TC-POS-003-11: "Emitir factura" waits until the cash received covers the total. */
  protected readonly short = computed(() => this.cashMethod() && !tenderedCovers(this.tenderedValue(), this.total()));
  /** The cash error shows once the cashier typed an amount or pressed "Emitir factura", never before (GAP-SALES-06). */
  protected readonly showShort = computed(() => this.short() && (this.tenderedValue() !== null || this.attempted()));
  /** P4 (7d parity check): "Emitir factura" says why it waits while no customer is chosen; never a silent click. */
  protected readonly noCustomer = computed(() => this.customer() === null);

  ngOnInit(): void {
    this.destroy.onDestroy(this.pageLeave.hold(this.leaveState));
    this.branch.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => {
      this.chosenBranch.set(value);
      // Slice 12d (BR-INV-024): prices are per branch, so the ticket takes the new branch's list prices.
      void this.reprice();
      void this.router.navigate([], { queryParams: { sucursal: value }, queryParamsHandling: 'merge', replaceUrl: true });
    });
    // Choosing a product (or a reader's code and Enter) adds it to the ticket at once.
    this.productId.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((id) => {
      if (id) void this.add(id);
    });
    // A customer who is offered no credit takes the counter back to cash.
    this.customerId.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe(() => {
      if (this.method.value === 'CREDIT' && !this.creditOffered()) this.method.setValue('CASH');
    });
    this.method.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => {
      if (value !== 'BANK_ACCOUNT') this.bankAccountId.setValue(null, { emitEvent: false });
      else if (!this.bankAccountId.value && this.bankOptions().length === 1) this.bankAccountId.setValue(this.bankOptions()[0].value);
    });
    void this.start();
  }

  /** The user's open sessions and the choices; the consumer final is the default customer (BR-CLI-007). */
  protected async start(): Promise<void> {
    this.load.set({ state: 'loading' });
    try {
      // UC-COA-010: one request for the roles the entry posts by; the accounts a customer or a bank account names are asked at the issue.
      const canAccounts = canLookUpAccounts((code) => this.store.can(code));
      const [sessions, customers, products, dimensions, roleAccountList, banks] = await Promise.all([
        myOpenSessions(this.pos),
        loadCustomers(this.customersApi, 'ACTIVO'),
        this.store.can('product.read') ? loadProducts(this.inventory) : Promise.resolve([]),
        canLookUpDimensions((code) => this.store.can(code)) ? loadDimensionOptions(this.dimensions) : Promise.resolve(NO_DIMENSIONS),
        canAccounts ? lookUpAccountsByRole(this.coa, COUNTER_ROLES) : Promise.resolve([]),
        this.canBanks ? loadBankAccounts(this.treasury).catch(() => []) : Promise.resolve([])
      ]);
      if (this.store.can('product.read')) {
        this.rates.set(await firstValueFrom(this.inventory.getPriceSettings()).catch(() => null));
      }
      const roleAccounts = new Map<string, PreviewAccount>();
      for (const account of roleAccountList) {
        for (const role of account.systemRoles) roleAccounts.set(role, { id: account.id, code: account.code, name: account.name });
      }
      this.load.set({
        state: 'ready',
        sessions,
        choices: {
          ...customerChoices(customers),
          products: new Map(products.map((product) => [product.id, product])),
          productOptions: products.map((product) => ({
            value: product.id,
            code: product.code,
            label: `${product.name} (${product.unit})`
          })),
          dimensionOptions: {
            costCenterId: dimensions['cost-centers'],
            businessLineId: dimensions['business-lines'],
            projectId: dimensions.projects
          },
          bankAccounts: banks,
          accounts: new Map(roleAccountList.map((account) => [account.id, account])),
          roles: roleAccounts
        }
      });
      this.branch.setValue(this.session()?.branch.id ?? null, { emitEvent: false });
      if (!this.customerId.value) this.customerId.setValue(customers.find((c) => c.finalConsumer)?.id ?? null);
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  /** The sessions again (after an issue the expected cash moved; a refusal may say the session closed). */
  private async refreshSessions(): Promise<void> {
    const load = this.load();
    if (load.state !== 'ready') return;
    try {
      this.load.set({ ...load, sessions: await myOpenSessions(this.pos) });
    } catch {
      // The header keeps the figures it had; the next issue reads them again.
    }
  }

  protected async openSession(): Promise<void> {
    await runFromTrigger(this.openLock, async () => {
      const opened = await firstValueFrom(
        this.dialog.open<OpenSessionDialog, null, CashSessionResponse>(OpenSessionDialog, { ...dialogSize('sm'), data: null }).afterClosed()
      );
      if (!opened) return;
      this.toast.success('sales.cash.open.done', { number: opened.number, float: formatMoney(opened.openingFloat) });
      this.chosenBranch.set(opened.branch.id);
      await this.refreshSessions();
      this.branch.setValue(opened.branch.id, { emitEvent: false });
    });
  }

  /** Adds the product with "Cantidad" (1 by default), at its tier price (BR-INV-006), then clears the search for the next one. */
  private async add(id: string): Promise<void> {
    // After the choice's own emission has reached every listener: the search box empties only once the combobox has taken the
    // choice, or it would show the product again (a product already read adds without waiting for anything).
    await Promise.resolve();
    const quantity = counterQuantity(this.quantity.value);
    if (quantity === null) {
      this.failure.set({ key: 'sales.counter.quantityInvalid', params: {} });
      this.productId.setValue(null);
      return;
    }
    if (!this.details.has(id)) {
      try {
        this.details.set(id, await firstValueFrom(this.inventory.getProduct({ path: { id } })));
        this.detailsRead.update((n) => n + 1);
      } catch {
        // Without the detail the list's base price is used; the server takes the tier price anyway (UC-SAL-003 A9).
      }
    }
    const product = this.choices()?.products.get(id);
    const detail = this.details.get(id);
    const branchPrice = await this.branchPrice(id, product?.code);
    const lines = this.ticket();
    const summed = (lines.find((line) => line.productId === id)?.quantity ?? 0) + quantity;
    const available = this.stockAt(id);
    if (!lines.some((line) => line.productId === id) && lines.length >= MAX_SALE_LINES) {
      this.failure.set({ key: 'sales.counter.tooManyLines', params: { max: MAX_SALE_LINES } });
    } else if (!stockCovers(available, summed)) {
      // P2, the prototype's L10886: refused at add; the server still decides at the issue (INV_INSUFFICIENT_STOCK).
      this.failure.set({
        key: 'sales.counter.noStock',
        params: { product: product?.name ?? detail?.name ?? '', available: formatQuantity(available ?? 0) }
      });
    } else {
      this.ticket.set(addToTicket(lines, id, quantity, priceFor(detail?.priceTiers, detail?.basePrice ?? product?.basePrice, branchPrice)));
      this.failure.set(null);
      this.issued.set(null);
    }
    // Emitted, so the search box empties for the next product (a null choice adds nothing).
    this.productId.setValue(null);
    this.quantity.setValue('1');
  }

  /**
   * Slice 12d (UC-INV-023): the product's own price at the session's branch, read once; null when the tiers apply there or it cannot
   * be read (the server prices the line anyway, UC-SAL-003 A9).
   */
  private async branchPrice(id: string, code: string | undefined): Promise<number | null> {
    const branchId = this.session()?.branch.id;
    if (!branchId || !code || !this.store.can('product.read')) return null;
    const key = `${branchId}|${id}`;
    if (!this.branchPrices.has(key)) {
      try {
        const list = await firstValueFrom(this.inventory.listSalePrices({ query: { branchId, q: code, size: 20 } }));
        const item = list.items.find((entry) => entry.product.id === id);
        this.branchPrices.set(key, item?.source === 'BRANCH' ? item.listPrice : null);
      } catch {
        return null;
      }
    }
    return this.branchPrices.get(key) ?? null;
  }

  /**
   * The stock of a goods product at the session's branch (its detail's `stock`, UC-INV-002), for `stock.read`; null when unknown
   * (no detail yet, a service, no permission), which the page does not check.
   */
  protected stockAt(id: string): number | null {
    this.detailsRead();
    const detail = this.details.get(id);
    const branch = this.session()?.branch.id;
    if (!this.canStock || !detail || detail.kind !== 'PRODUCTO' || !detail.stock || !branch) return null;
    return detail.stock.find((item) => item.branch.id === branch)?.quantity ?? 0;
  }

  /** P1: Enter with a text two products match and no code equals: the list stays open for the choice. */
  protected ambiguous(): void {
    this.failure.set({ key: 'sales.counter.ambiguous', params: {} });
  }

  /** P4: a customer box left empty falls back to the consumer final (BR-CLI-007), as after an issue. */
  protected customerLeft(): void {
    const final = this.choices()?.customers.find((c) => c.finalConsumer)?.id ?? null;
    if (this.customerId.value === null && final) this.customerId.setValue(final);
  }

  /**
   * "Identificar al cliente" (UC-SAL-003 E9, A11): the active customers read again, so one approved since the counter opened is
   * there, then the customer box with its text selected. The choice itself is the cashier's; the ticket is not touched.
   */
  protected async identifyCustomer(): Promise<void> {
    await this.identifyLock.run(async () => {
      try {
        const customers = await loadCustomers(this.customersApi, 'ACTIVO');
        this.load.update((load) =>
          load.state === 'ready' ? { ...load, choices: { ...load.choices, ...customerChoices(customers) } } : load
        );
      } catch (error) {
        const failed = toApiError(error);
        this.failure.set({ key: errorKey(failed.code), params: failed.params });
      }
      this.customerBox()?.focus();
    });
  }

  /** The proof a ticket line still carries, or null. */
  private proofOf(line: TicketLine): TicketProof | null {
    const proof = this.proofs().get(line.productId);
    return proof && proof.quantity === line.quantity && proof.unitPrice === line.unitPrice ? proof : null;
  }

  /** The line's list price at the session's branch now (BR-INV-024), as `add` prices it. */
  private async listPriceOf(line: TicketLine): Promise<number | null> {
    const product = this.choices()?.products.get(line.productId);
    const detail = this.details.get(line.productId);
    const branchPrice = await this.branchPrice(line.productId, product?.code);
    return priceFor(detail?.priceTiers, detail?.basePrice ?? product?.basePrice, branchPrice)(line.quantity);
  }

  /** Every ticket line at its list price again (another branch, or a proof refused), the proofs dropped. */
  private async reprice(productId?: string): Promise<void> {
    const lines = this.ticket();
    const priced = await Promise.all(
      lines.map(async (line) =>
        productId && line.productId !== productId ? line : { ...line, unitPrice: (await this.listPriceOf(line)) ?? line.unitPrice }
      )
    );
    this.ticket.set(priced);
    this.proofs.update((map) => {
      const next = new Map(map);
      for (const line of priced) if (!productId || line.productId === productId) next.delete(line.productId);
      return next;
    });
  }

  /**
   * N-18 (T-PRICE): every ticket line read again at the branch's list price now, its cached branch price and tiers dropped. A line
   * that still carries its supervisor's proof keeps its price, but the [refused] product's proof is dropped with its price.
   */
  private async rereadTicket(refused?: string): Promise<void> {
    const branch = this.session()?.branch.id;
    for (const line of this.ticket()) {
      this.branchPrices.delete(`${branch}|${line.productId}`);
      this.details.delete(line.productId);
    }
    const priced = await Promise.all(
      this.ticket().map(async (line) =>
        line.productId !== refused && this.proofOf(line) !== null
          ? line
          : { ...line, unitPrice: (await this.listPriceOf(line)) ?? line.unitPrice }
      )
    );
    this.ticket.set(priced);
    if (refused) {
      this.proofs.update((map) => {
        const next = new Map(map);
        next.delete(refused);
        return next;
      });
    }
  }

  /**
   * "Cambiar precio" (slice 12d, BR-SAL-023, c-66 a): the supervisor types the new price, their email, password and a reason on
   * the cashier's screen; the line then carries the proof. Its list price is the branch's (UC-INV-023).
   */
  /**
   * G-43: the pricing page in a new tab (`?sucursal=&q=<code>&producto=<id>`, its "Listas de precios" with the product's "Fijar
   * precio" open, the dialog showing the cost and margins), so the ticket stays as it is here. The sale keeps its own price: a line off the list price still needs the
   * co-signature (c-66 a), and once a new price is published, the issue's stale-list refusal reads the ticket again (N-18).
   */
  protected reviewPrice(productId: string, code: string | undefined): void {
    const branchId = this.session()?.branch.id;
    if (!branchId) return;
    const url = this.router.serializeUrl(
      this.router.createUrlTree(['/inventario/precios'], {
        queryParams: { sucursal: branchId, ...(code ? { q: code } : {}), producto: productId }
      })
    );
    window.open(url, '_blank', 'noopener');
  }

  protected async changePrice(index: number): Promise<void> {
    const line = this.ticket()[index];
    const session = this.session();
    const customer = this.customer();
    if (!line || !session) return;
    if (!customer) {
      this.failure.set({ key: 'sales.counter.chooseCustomer', params: {} });
      return;
    }
    const listPrice = (await this.listPriceOf(line)) ?? line.unitPrice;
    const product = this.choices()?.products.get(line.productId);
    const answer = await firstValueFrom(
      this.dialog
        .open<CoSignDialog, CoSignRequest, CoSignResult | CoSignStale>(CoSignDialog, {
          ...dialogSize('sm'),
          data: {
            purpose: 'PRICE_OVERRIDE',
            subject: { branchId: session.branch.id, customerId: customer.id, productId: line.productId, quantity: line.quantity },
            summary: this.t('counter.changePriceSummary', {
              product: product ? `${product.code} ${product.name}` : '',
              quantity: formatQuantity(line.quantity),
              list: formatMoney(listPrice)
            }),
            askPrice: { listPrice }
          }
        })
        .afterClosed()
    );
    if (!answer || 'stale' in answer || answer.unitPrice === undefined) return;
    const unitPrice = answer.unitPrice;
    // The ticket may have moved while the dialog was open: the proof binds this quantity only.
    this.ticket.update((lines) =>
      lines.map((item) => (item.productId === line.productId && item.quantity === line.quantity ? { ...item, unitPrice } : item))
    );
    this.proofs.update((map) =>
      new Map(map).set(line.productId, { id: answer.id, quantity: line.quantity, unitPrice, cosigner: answer.cosigner.name })
    );
    this.failure.set(null);
  }

  protected remove(index: number): void {
    this.ticket.update((lines) => lines.filter((_, at) => at !== index));
    if (this.ticket().length === 0) this.paying.set(false);
  }

  /** P3 (7d parity check, the prototype's L10955): emptying a ticket with lines asks first (destructive-actions.md). */
  protected async clear(): Promise<void> {
    const count = this.ticket().length;
    if (count > 0) {
      const sure = await firstValueFrom(
        this.confirm.confirm({
          title: 'sales.counter.clearTitle',
          message: 'sales.counter.clearMessage',
          params: { count },
          tone: 'warn',
          confirmLabel: 'sales.counter.clearConfirm',
          icon: 'restart_alt'
        })
      );
      if (!sure) return;
    }
    this.ticket.set([]);
    this.paying.set(false);
    this.failure.set(null);
    this.repriced.set(null);
    this.tendered.setValue(null);
    this.attempted.set(false);
    // The form is reset: the next ticket is a new intention (this page is never left, so the key would otherwise stay).
    this.key.renew();
  }

  protected pay(): void {
    if (this.ticket().length === 0) {
      this.failure.set({ key: 'sales.counter.emptyTicket', params: {} });
      return;
    }
    this.failure.set(null);
    this.paying.set(true);
  }

  protected backToTicket(): void {
    this.paying.set(false);
  }

  protected money(cents: number | null | undefined): string {
    return cents === null || cents === undefined ? '—' : formatMoney(cents);
  }

  protected quantityOf(thousandths: number): string {
    return formatQuantity(thousandths);
  }

  /** "Emitir factura": UC-SAL-003 at the session's branch with the dimensions proposed as on "Nueva factura". */
  protected async issue(): Promise<void> {
    await this.askLock.run(() => this.checkAndIssue());
  }

  private async checkAndIssue(): Promise<void> {
    const session = this.session();
    const choices = this.choices();
    const customer = this.customer();
    if (!session || !choices) return;
    if (!customer) {
      this.failure.set({ key: 'sales.counter.chooseCustomer', params: {} });
      return;
    }
    if (this.overLimit()) return; // the button is disabled and its reason says why (E9)
    const method = (this.method.value ?? 'CASH') as Method;
    if (method === 'CASH' && this.short()) {
      this.attempted.set(true);
      this.tendered.markAsTouched();
      return;
    }
    if (method === 'BANK_ACCOUNT' && !this.bankAccountId.value) {
      this.failure.set({ key: 'sales.counter.chooseBank', params: {} });
      return;
    }
    if (method === 'MIXED' && !this.mixed()) {
      this.mixedCash.markAsTouched();
      this.failure.set({ key: 'sales.form.mixedInvalid', params: {} });
      return;
    }
    if ((method === 'CARD' || method === 'MIXED' || method === 'BANK_ACCOUNT') && !paymentReferenceValid(this.reference.value)) {
      this.reference.markAsTouched();
      const key = this.reference.value.trim() ? 'sales.form.referenceInvalid' : 'sales.form.referenceRequired';
      this.failure.set({ key, params: {} });
      return;
    }
    // N-18: after the ticket was read again at new list prices, the cashier confirms the new total before charging it.
    // A ticket changed since (a line added, removed or its quantity changed) has been looked at again: no question then.
    const changed = this.repriced();
    if (changed && changed.after !== this.total()) this.repriced.set(null);
    if (changed && changed.after === this.total()) {
      const sure = await firstValueFrom(
        this.confirm.confirm({
          title: 'sales.counter.repricedTitle',
          message: 'sales.counter.repricedMessage',
          params: { before: formatMoney(changed.before), after: formatMoney(changed.after) },
          confirmLabel: 'sales.counter.repricedConfirm',
          icon: 'paid'
        })
      );
      if (!sure) return;
      this.repriced.set(null);
    }
    await this.issueLock.run(async () => {
      try {
        await this.loadNamedAccounts(customer, method);
      } catch (error) {
        // A lookup that is refused or fails is said, never read as "no account" (BR-AUTH-017).
        await this.refused(toApiError(error));
        return;
      }
      const dims = this.dimensionsFor(customer, method);
      if (dims.missing.length > 0) {
        this.failure.set({
          key: 'sales.counter.dimensionsMissing',
          params: { dimensions: dims.missing.map((field) => this.t(`counter.dimension.${field}`)).join(', ') },
          link: { route: ['/ventas/nueva'], label: 'sales.counter.goToInvoice' }
        });
        return;
      }
      const body = saleBody(
        {
          customerId: customer.id,
          saleDate: todayInGuatemala(),
          branchId: session.branch.id,
          ...dims.values,
          condition: method === 'CREDIT' ? 'CREDITO' : 'CONTADO',
          bankAccountId: method === 'BANK_ACCOUNT' ? this.bankAccountId.value : null,
          card: method === 'CARD',
          cashTendered: method === 'CASH' ? this.tendered.value : null,
          paymentReference: method === 'CARD' || method === 'MIXED' || method === 'BANK_ACCOUNT' ? this.reference.value : null,
          mixed: method === 'MIXED' ? this.mixed() : null,
          discount: 0,
          notes: ''
        },
        this.ticket().map((line) => ({
          productId: line.productId,
          description: '',
          quantity: quantityText(line.quantity),
          unitPrice: line.unitPrice,
          priceCosignatureId: this.proofOf(line)?.id ?? null
        }))
      );
      this.failure.set(null);
      try {
        const sale = await firstValueFrom(this.sales.issueSale({ header: { 'Idempotency-Key': this.key.current() } }, body));
        this.key.renew();
        this.issued.set(this.notice(sale));
        this.lastSale.set(sale);
        this.attempted.set(false);
        this.ticket.set([]);
        this.proofs.set(new Map());
        this.repriced.set(null);
        this.paying.set(false);
        this.tendered.setValue(null);
        this.reference.setValue('');
        this.mixedCash.setValue(null);
        this.method.setValue('CASH');
        this.customerId.setValue(choices.customers.find((c) => c.finalConsumer)?.id ?? null);
        await this.refreshSessions();
      } catch (error) {
        await this.refused(toApiError(error));
      }
    });
  }

  /**
   * UC-COA-010 A2: the accounts the entry's preview takes from the customer (`salesAccount`, `receivablesAccount`, `vatDebitAccount`) and,
   * for a bank receipt, from the chosen bank account (`ledgerAccount`), with their flags and default dimensions, in one request by id.
   * Those already read (a role's account, an earlier issue) are not asked again.
   */
  private async loadNamedAccounts(customer: CustomerResponse, method: Method): Promise<void> {
    const choices = this.choices();
    if (!choices || !canLookUpAccounts((code) => this.store.can(code))) return;
    const bank = method === 'BANK_ACCOUNT' ? choices.bankAccounts.find((account) => account.id === this.bankAccountId.value) : null;
    const named = [customer.salesAccount, customer.receivablesAccount, customer.vatDebitAccount, bank?.ledgerAccount];
    const missing = named.flatMap((account) => (account && !choices.accounts.has(account.id) ? [account.id] : []));
    if (missing.length === 0) return;
    const found = await lookUpAccountsById(this.coa, missing);
    const load = this.load();
    if (load.state !== 'ready') return;
    const accounts = new Map(load.choices.accounts);
    for (const account of found) accounts.set(account.id, account);
    this.load.set({ ...load, choices: { ...load.choices, accounts } });
  }

  /** The cost centre, business line and project proposed (BR-DIM-002, as "Nueva factura"), and those an account requires but none gives. */
  private dimensionsFor(customer: CustomerResponse, method: Method) {
    const choices = this.choices()!;
    const salesRef = customer.salesAccount ?? choices.roles.get('SALES') ?? null;
    const salesAccount = salesRef ? (choices.accounts.get(salesRef.id) ?? null) : null;
    const values = proposedDimensions(customer, salesAccount, (field, id) =>
      choices.dimensionOptions[field].some((option) => option.value === id)
    );
    const role = (name: string) => choices.roles.get(name) ?? null;
    const bank = method === 'BANK_ACCOUNT' ? choices.bankAccounts.find((account) => account.id === this.bankAccountId.value) : null;
    const debit = bank
      ? bank.ledgerAccount
      : method === 'CREDIT'
        ? (customer.receivablesAccount ?? role('RECEIVABLES'))
        : method === 'CARD'
          ? role('CARD_RECEIVABLES')
          : role('CASH');
    const vat = customer.vatDebitAccount ?? role('VAT_DEBIT');
    const goods = this.ticket().some((line) => choices.products.get(line.productId)?.kind === 'PRODUCTO');
    const posted = [
      debit,
      // Slice 15b stage 3 (BR-POS-012): "Mixto" debits Caja (above) and the card part on CARD_RECEIVABLES's account.
      method === 'MIXED' ? role('CARD_RECEIVABLES') : null,
      salesRef,
      this.summary().totals.vat > 0 ? vat : null,
      goods ? role('COST_OF_SALES') : null,
      goods ? role('INVENTORY') : null
    ];
    const required = requiredDimensions(posted.map((account) => (account ? (choices.accounts.get(account.id) ?? null) : null)));
    return { values, missing: [...required].filter((field) => !values[field]) };
  }

  /** UC-SAL-003 steps 15, A1 and A2 at the counter: "Se emitió la factura {VTA}: {estado FEL}.", with the change to give. */
  /** Prints the last sale's ticket through the browser, as the sale's page does (slice 15b stage 6). */
  protected async printTicket(): Promise<void> {
    if (this.printing() || !this.lastSale()) return;
    this.printing.set(true);
    try {
      if (!this.company()) {
        try {
          const company = await firstValueFrom(this.org.getCompany());
          this.company.set({ name: company.legalName ?? this.issuer().name, nit: company.nit ?? null });
        } catch {
          // The heading keeps the company's name in the system.
        }
      }
      this.ticketShown.set(true);
      // The ticket and the heading just read are on paper after the next task.
      await new Promise((resolve) => setTimeout(resolve));
      this.document.defaultView?.print();
    } finally {
      this.printing.set(false);
    }
  }

  /** The ticket leaves the page when the print dialog closes. */
  protected afterPrint(): void {
    this.ticketShown.set(false);
  }

  private notice(sale: SaleResponse): Issued {
    const change = sale.change ?? null;
    const params = { number: sale.number, code: sale.fel.rejectCode ?? '—', change: change === null ? '' : formatMoney(change) };
    const withChange = change !== null && change > 0;
    switch (sale.felStatus) {
      case 'CERTIFICADO':
        return {
          tone: 'success',
          key: withChange ? 'sales.counter.done.CERTIFICADO_CHANGE' : 'sales.counter.done.CERTIFICADO',
          params,
          saleId: sale.id
        };
      case 'RECHAZADO':
        return { tone: 'danger', key: 'sales.counter.done.RECHAZADO', params, saleId: sale.id };
      default:
        return {
          tone: 'warning',
          key: withChange ? 'sales.counter.done.PENDIENTE_CHANGE' : 'sales.counter.done.PENDIENTE',
          params,
          saleId: sale.id
        };
    }
  }

  private async refused(error: ApiError): Promise<void> {
    const params = { ...error.params } as Record<string, unknown>;
    switch (error.code) {
      case 'SAL_PRICE_COSIGNATURE_REQUIRED':
      case 'SAL_LIST_PRICE_CHANGED': {
        // E21, E23 (slice 12d): the line goes back to the list price the server has; "Cambiar precio" asks the supervisor again.
        // N-18 (T-PRICE): every other line is read again too, and a total that moved is shown and confirmed before charging.
        const before = this.total();
        const line = typeof params['lineNo'] === 'number' ? this.ticket()[(params['lineNo'] as number) - 1] : undefined;
        await this.rereadTicket(line?.productId);
        if (line) {
          if (typeof params['listPrice'] === 'number') {
            const listPrice = params['listPrice'] as number;
            this.ticket.update((lines) =>
              lines.map((item) => (item.productId === line.productId ? { ...item, unitPrice: listPrice } : item))
            );
          }
        }
        const after = this.total();
        if (after !== before) {
          this.repriced.set({ before, after });
          this.failure.set({ key: 'sales.counter.listPriceChanged', params: { before: formatMoney(before), after: formatMoney(after) } });
          return;
        }
        this.failure.set({
          key: errorKey(error.code),
          params: { ...params, listPrice: typeof params['listPrice'] === 'number' ? formatMoney(params['listPrice']) : params['listPrice'] }
        });
        return;
      }
      case 'SAL_COSIGNATURE_INVALID':
        // E22: a proof used, expired or for other values: the ticket back at its list prices.
        await this.reprice();
        this.failure.set({ key: errorKey(error.code), params });
        return;
      case 'POS_SESSION_REQUIRED':
        // E18: the session was closed meanwhile (another tab): the header shows what is open now.
        this.failure.set({ key: errorKey(error.code), params, link: { route: ['/ventas/caja'], label: 'sales.counter.goToDesk' } });
        await this.refreshSessions();
        return;
      case 'SAL_SYSTEM_ACCOUNT_MISSING':
        this.failure.set({
          key: errorKey(error.code),
          params: { role: this.roleLabel(String(params['role'] ?? '')) },
          ...(this.store.can('account.update')
            ? { link: { route: ['/contabilidad/cuentas-del-sistema'], label: 'sales.form.systemAccounts' } }
            : {})
        });
        return;
      case 'INV_INSUFFICIENT_STOCK':
        this.failure.set({
          key: errorKey(error.code),
          params: {
            ...params,
            available: typeof params['available'] === 'number' ? formatQuantity(params['available']) : params['available']
          }
        });
        return;
      case 'SAL_CREDIT_LIMIT_EXCEEDED':
        this.failure.set({
          key: errorKey(error.code),
          params: {
            limit: typeof params['limit'] === 'number' ? formatMoney(params['limit']) : params['limit'],
            balance: typeof params['balance'] === 'number' ? formatMoney(params['balance']) : params['balance'],
            total: typeof params['total'] === 'number' ? formatMoney(params['total']) : params['total']
          }
        });
        return;
      case 'SAL_CREDIT_NOT_ALLOWED':
        this.failure.set({ key: params['reason'] === 'SEGMENT' ? 'sales.form.creditSegment' : errorKey(error.code), params });
        return;
      case 'SAL_MIXED_SUM_MISMATCH': {
        // E27 (slice 15b stage 3): the server's total differs from the ticket's: the cashier types the cash part again.
        const money = (name: string) => (typeof params[name] === 'number' ? formatMoney(params[name] as number) : params[name]);
        this.failure.set({
          key: errorKey(error.code),
          params: { total: money('total'), cashAmount: money('cashAmount'), cardAmount: money('cardAmount') }
        });
        return;
      }
      case 'SAL_FINAL_CONSUMER_LIMIT':
        this.failure.set({
          key: errorKey(error.code),
          params: {
            limit: typeof params['limit'] === 'number' ? formatMoney(params['limit']) : params['limit'],
            total: typeof params['total'] === 'number' ? formatMoney(params['total']) : params['total']
          }
        });
        return;
      default:
        if (error.fieldErrors.length > 0) {
          const first = error.fieldErrors[0];
          if (first.field === 'cashTendered' && first.code === 'OUT_OF_RANGE') {
            this.failure.set({ key: 'sales.counter.tenderedBelow', params: { total: this.money(this.total()) } });
            return;
          }
          // P6: the refused field by its label, never its wire path.
          const label = counterFieldLabel(first.field);
          this.failure.set(
            label
              ? { key: 'sales.counter.refusedField', params: { field: this.t(`counter.field.${label}`) } }
              : { key: 'sales.counter.refusedGeneric', params: {} }
          );
          return;
        }
        this.failure.set({ key: errorKey(error.code), params });
    }
  }

  private roleLabel(role: string): string {
    const key = `sales.role.${role}`;
    const text = this.translate.instant(key) as string;
    return text === key ? role : text;
  }

  protected t(key: string, params?: Record<string, unknown>): string {
    return this.translate.instant(`sales.${key}`, params) as string;
  }
}
