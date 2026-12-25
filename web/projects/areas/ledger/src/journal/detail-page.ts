import { DOCUMENT } from '@angular/common';
import { ChangeDetectionStrategy, Component, OnInit, computed, inject, input, signal, viewChild } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import type { EntryResponse, EntryLineResponse } from '@bba/api';
import { JrnApi } from '@bba/api/jrn';
import { PosApi } from '@bba/api/pos';
import { SalApi } from '@bba/api/sal';
import { type ApiError, OriginNav, SessionStore, safeReturnUrl, toApiError } from '@bba/core';
import {
  ButtonComponent,
  ConfirmDialogService,
  ErrorStateComponent,
  KeyValueComponent,
  type KeyValueItem,
  PageHeaderComponent,
  SpinnerComponent,
  StatusTagComponent,
  SwitchComponent,
  ToastService,
  formatDate,
  formatInstant,
  formatMoney,
  TableComponent
} from '@bba/ui';
import { reconciledVoidLink } from '@bba/widgets';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { groupLines } from './grouped-lines';
import { EntryVoucherComponent } from './voucher';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; entry: EntryResponse };

const REASON_LENGTH = 500;

/**
 * One journal entry with its lines (UC-JRN-003), and the action to void it by a reversal (UC-JRN-004). An entry a module posted for
 * a document (a bank movement, a supplier invoice, a supplier payment; BR-JRN-014) reads its origin with a link to the document's page, and is voided
 * only from there.
 */
@Component({
  selector: 'bba-entry-detail-page',
  imports: [
    TableComponent,
    PageHeaderComponent,
    ButtonComponent,
    SpinnerComponent,
    ErrorStateComponent,
    StatusTagComponent,
    KeyValueComponent,
    SwitchComponent,
    EntryVoucherComponent,
    RouterLink,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  // The voucher leaves the page once the print dialog closes, so the screen prints as itself again (Ctrl+P); on paper it is landscape.
  host: { '(window:afterprint)': 'voucherShown.set(false)', '[class.print-landscape]': 'voucherShown()' },
  templateUrl: './detail-page.html',
  styleUrl: './detail-page.scss'
})
export class EntryDetailPage implements OnInit {
  /** The id in the route. */
  readonly id = input.required<string>();
  /** `?imprimir=1`, from the posting banner's "Imprimir": the voucher prints once the entry has loaded (UC-JRN-001 A4). */
  readonly imprimir = input<string | undefined>();
  /** `?volver=`, a path inside the app (UC-JRN-003 A2): where "Regresar al comprobante" goes. Anything else is ignored. */
  readonly volver = input<string | undefined>();
  protected readonly returnUrl = computed(() => {
    const value = this.volver();
    return value && safeReturnUrl(value) === value ? value : null;
  });

  private readonly api = inject(JrnApi);
  private readonly pos = inject(PosApi);
  private readonly sal = inject(SalApi);
  private readonly router = inject(Router);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  private readonly document = inject(DOCUMENT);
  protected readonly session = inject(SessionStore);
  protected readonly origin = inject(OriginNav);
  /** "Volver a <where the entry was opened from>" (UX-2): the Libro diario with its range, a document, the register; the register on a direct link. */
  protected readonly backOrigin = this.origin.back({
    url: '/contabilidad/partidas',
    label: this.translate.instant('ledger.register.title') as string
  });
  protected readonly ledgerRoute = '/reportes/libro-mayor';

  protected readonly load = signal<Load>({ state: 'loading' });
  /**
   * The session that holds a cash deposit's entry (UC-POS-001 `depositId`, P14 of the 7d fix round) or a deposit correction's
   * (`correctionId`, the 10a-2 fix round), once found.
   */
  private readonly depositSession = signal<string | null>(null);
  /** 10a-2: the receipt whose cheque's return the entry posts, found by the entry's reference (the REC number). */
  private readonly returnReceipt = signal<string | null>(null);
  protected formatMoney = formatMoney;
  /** The voucher is in the page from "Imprimir" until the print dialog closes (`afterprint`). */
  protected readonly voucherShown = signal(false);
  protected readonly printing = signal(false);
  private readonly voucher = viewChild(EntryVoucherComponent);
  /** The reversal's number of a voided entry, for the voucher: the entry's answer holds only its id. */
  protected readonly reversalNumber = signal<string | null>(null);
  /**
   * N-21 c (T-PRICE, V231's consolidated view): "Agrupar por cuenta" sums the lines of one account, side and dimensions, on screen and
   * so in the print; the stored entry keeps its lines (BR-JRN-002).
   */
  protected readonly grouped = new FormControl(false, { nonNullable: true });
  private readonly groupedOn = toSignal(this.grouped.valueChanges, { initialValue: false });
  protected readonly groupedRows = computed(() => {
    const state = this.load();
    return state.state === 'ready' && this.groupedOn() ? groupLines(state.entry.lines) : null;
  });

  /** A line's dimension values (UC-JRN-003 step 4), in the order branch, cost centre, business line, project. */
  protected dimensionsOf(line: EntryLineResponse): { key: string; code: string; name: string }[] {
    const dims = [
      ['ledger.detail.branch', line.branch],
      ['ledger.detail.costCenter', line.costCenter],
      ['ledger.detail.businessLine', line.businessLine],
      ['ledger.detail.project', line.project]
    ] as const;
    return dims.flatMap(([key, value]) => (value ? [{ key, code: value.code, name: value.name }] : []));
  }

  protected readonly facts = computed<KeyValueItem[]>(() => {
    const state = this.load();
    if (state.state !== 'ready') return [];
    const entry = state.entry;
    const t = (key: string): string => this.translate.instant(key) as string;
    return [
      { label: t('ledger.detail.date'), value: formatDate(entry.date) },
      { label: t('ledger.detail.concept'), value: entry.concept ?? null },
      ...(entry.origin === 'REVERSAL' ? [] : [{ label: t('ledger.detail.reference'), value: entry.reference ?? null }]),
      { label: t('ledger.detail.type'), value: t(`ledger.entryType.${entry.type}`) },
      // BR-JRN-017 (slice 12e): the entry's partner, informative; the API sends its code and name to a reader of its kind only.
      ...(entry.partner
        ? [
            {
              label: t('ledger.detail.partner'),
              value: `${entry.partner.name ?? entry.partner.code ?? entry.partner.id} · ${t(`ledger.partnerKind.${entry.partner.kind}`)}`
            }
          ]
        : []),
      { label: t('ledger.detail.total'), value: formatMoney(entry.total) },
      { label: t('ledger.detail.lineCount'), value: String(entry.lineCount) },
      { label: t('ledger.detail.postedAt'), value: formatInstant(entry.createdAt) },
      ...(entry.voidReason ? [{ label: t('ledger.detail.voidReason'), value: entry.voidReason ?? null }] : [])
    ];
  });

  ngOnInit(): void {
    void this.reload();
  }

  protected async reload(): Promise<void> {
    this.load.set({ state: 'loading' });
    try {
      const entry = await firstValueFrom(this.api.getJournalEntry({ path: { id: this.id() } }));
      this.depositSession.set(null);
      this.returnReceipt.set(null);
      this.reversalNumber.set(null);
      this.load.set({ state: 'ready', entry });
      void this.findDepositSession(entry);
      void this.findReturnReceipt(entry);
      // The posting banner's "Imprimir" arrives with `?imprimir=1`: print once, then drop the parameter.
      if (this.imprimir() === '1') {
        void this.router.navigate([], { queryParams: { imprimir: null }, queryParamsHandling: 'merge', replaceUrl: true });
        void this.printVoucher();
      }
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  /**
   * "Imprimir" (UC-JRN-003 A1, BR-JRN-023): the reversal's number of a voided entry and the company's legal name and NIT are read,
   * the voucher takes the page's place in print, and the browser prints it.
   */
  protected async printVoucher(): Promise<void> {
    const state = this.load();
    if (state.state !== 'ready' || this.printing()) return;
    this.printing.set(true);
    try {
      if (state.entry.reversedBy && this.reversalNumber() === null) {
        try {
          this.reversalNumber.set((await firstValueFrom(this.api.getJournalEntry({ path: { id: state.entry.reversedBy } }))).number);
        } catch {
          // The voucher then names the reason only.
        }
      }
      this.voucherShown.set(true);
      await new Promise((resolve) => setTimeout(resolve));
      await this.voucher()?.ready();
      // The voucher and its heading are on paper after the next task.
      await new Promise((resolve) => setTimeout(resolve));
      this.document.defaultView?.print();
    } finally {
      this.printing.set(false);
    }
  }

  protected canVoid(entry: EntryResponse): boolean {
    return entry.status === 'POSTED' && entry.origin === 'MANUAL' && !entry.document && this.session.can('journal.void');
  }

  /** BR-APR-007 (UC-JRN-004 E11): whoever posted a manual entry cannot void it; the button shows disabled with the reason. */
  protected postedByMe(entry: EntryResponse): boolean {
    const me = this.session.me()?.user.id ?? null;
    return me !== null && entry.createdBy === me;
  }

  /** The page of the document the entry belongs to (UC-JRN-003 step 4), or null when the entry has none or the user cannot read it. */
  protected documentRoute(entry: EntryResponse): string[] | null {
    const document = entry.document;
    if (!document) return null;
    if (document.type === 'BANK_MOVEMENT') return this.session.can('bank.read') ? ['/tesoreria/movimientos', document.id] : null;
    // 10a: a card settlement's entry names the settlement (UC-TRE-017, `bank.read`).
    if (document.type === 'CARD_SETTLEMENT') return this.session.can('bank.read') ? ['/tesoreria/liquidaciones', document.id] : null;
    // Slice 19a stage 4: a depreciation run's entry opens "Depreciación" (UC-AST-008, `fixed_asset.read`), which lists the runs.
    if (document.type === 'DEPRECIATION_RUN') return this.session.can('fixed_asset.read') ? ['/activos-fijos/depreciacion'] : null;
    // Slice 19b: a write-off's entry opens the history of "Traslados y bajas" (UC-AST-012, `fixed_asset.read`).
    if (document.type === 'FIXED_ASSET_MOVEMENT')
      return this.session.can('fixed_asset.read') ? ['/activos-fijos/movimientos', 'historial'] : null;
    if (document.type === 'SUPPLIER_INVOICE') return this.session.can('supplier_invoice.read') ? ['/compras/facturas', document.id] : null;
    if (document.type === 'SUPPLIER_PAYMENT') return this.session.can('payment.read') ? ['/compras/pagos', document.id] : null;
    // Slice 14a: a payment to SAT's entry names the payment (UC-PAY-019, `payment.read`).
    if (document.type === 'SAT_PAYMENT') return this.session.can('payment.read') ? ['/compras/pagos-sat', document.id] : null;
    if (document.type === 'SALE') return this.session.can('sale.read') ? ['/ventas', document.id] : null;
    if (document.type === 'RECEIPT') return this.session.can('receipt.read') ? ['/ventas/cobros', document.id] : null;
    // T-REF 5b: a refund's entry names the refund (UC-SAL-061, `customer_refund.read`).
    if (document.type === 'CUSTOMER_REFUND') return this.session.can('customer_refund.read') ? ['/ventas/reembolsos', document.id] : null;
    // Slice 12f: an opening load's entry names the load (UC-INV-020, `stock_cost.read`).
    if (document.type === 'STOCK_OPENING') return this.session.can('stock_cost.read') ? ['/inventario/carga-inicial', document.id] : null;
    // Slice 17-adj: an approved stock adjustment's entry names the adjustment (UC-INV-031, `stock_adjustment.read`).
    if (document.type === 'STOCK_ADJUSTMENT')
      return this.session.can('stock_adjustment.read') ? ['/inventario/ajustes', document.id] : null;
    // Slice 16d: an import file's close entry names the file (UC-PUR-021, `import_file.read`).
    if (document.type === 'IMPORT_FILE') return this.session.can('import_file.read') ? ['/compras/importaciones', document.id] : null;
    // 7d: a session's close names the session (UC-POS-002: every session for `cash.read`, one's own for `cash.operate`; the API
    // decides). A deposit's entry names the deposit: the session that holds it is asked of UC-POS-001 (`depositId`, fix round P14).
    if (document.type === 'CASH_SESSION') return this.readsCash() ? ['/ventas/caja', document.id] : null;
    // 10a-2 fix round: a deposit correction's entry names the correction; its session is asked of UC-POS-001 (`correctionId`).
    if (document.type === 'CASH_DEPOSIT' || document.type === 'CASH_DEPOSIT_CORRECTION') {
      const session = this.depositSession();
      return session ? ['/ventas/caja', session] : null;
    }
    // Slice 15b stage 5: a cashier's shortage repayment opens "Faltantes de cajeros" (UC-POS-018: every repayment for `cash.read`,
    // one's own for `cash.operate`; the API decides), which lists the repayments.
    if (document.type === 'CASH_SHORTAGE_REPAYMENT') return this.readsCash() ? ['/ventas/caja/faltantes'] : null;
    // 10a-2: a cheque's return links to its receipt (UC-SAL-008, `receipt.read`).
    if (document.type === 'RECEIPT_RETURN') {
      const receipt = this.returnReceipt();
      return receipt ? ['/ventas/cobros', receipt] : null;
    }
    return null;
  }

  /**
   * 10a-2: the receipt of a cheque's return, for `receipt.read`: the return's entry carries the receipt's number as its reference
   * (UC-SAL-011 step 6); the receipt found by it is taken only when its returns name this entry's document.
   */
  private async findReturnReceipt(entry: EntryResponse): Promise<void> {
    if (entry.document?.type !== 'RECEIPT_RETURN' || !entry.reference || !this.session.can('receipt.read')) return;
    const returnId = entry.document.id;
    try {
      const page = await firstValueFrom(this.sal.listReceipts({ query: { q: entry.reference.slice(0, 50), size: 5 } }));
      for (const item of page.items.filter((receipt) => receipt.number === entry.reference)) {
        const receipt = await firstValueFrom(this.sal.getReceipt({ path: { id: item.id } }));
        if ((receipt.returns ?? []).some((one) => one.id === returnId)) {
          this.returnReceipt.set(receipt.id);
          return;
        }
      }
    } catch {
      // Without the receipt the label stays without a link.
    }
  }

  private readsCash(): boolean {
    return this.session.can('cash.read') || this.session.can('cash.operate');
  }

  /**
   * P14: the session of a deposit's entry, and since the 10a-2 fix round of a deposit correction's, for who may read it (a cashier
   * finds only their own); none leaves the label unlinked.
   */
  private async findDepositSession(entry: EntryResponse): Promise<void> {
    const document = entry.document;
    if (!document || !this.readsCash()) return;
    const query =
      document.type === 'CASH_DEPOSIT'
        ? { depositId: document.id }
        : document.type === 'CASH_DEPOSIT_CORRECTION'
          ? { correctionId: document.id }
          : null;
    if (!query) return;
    try {
      const page = await firstValueFrom(this.pos.listCashSessions({ query }));
      this.depositSession.set(page.items.length === 1 ? page.items[0].id : null);
    } catch {
      // Without the session the label stays without a link.
    }
  }

  /** The document's label: a sale's cost entry reads "Costo de venta" (UC-JRN-003 step 4), every other by its type. */
  protected documentLabel(document: NonNullable<EntryResponse['document']>): string {
    return document.type === 'SALE' && document.purpose === 'COST'
      ? 'ledger.documentType.SALE_COST'
      : 'ledger.documentType.' + document.type;
  }

  protected voidEntry(entry: EntryResponse): void {
    this.confirm
      .confirm({
        title: 'ledger.detail.voidTitle',
        message: 'ledger.detail.voidMessage',
        warning: 'ledger.detail.voidWarning',
        params: { number: entry.number },
        tone: 'warn',
        confirmLabel: 'ledger.detail.void',
        icon: 'block',
        reason: { label: 'ledger.detail.reason', maxLength: REASON_LENGTH },
        // UC-JRN-004 A3 (ADR-0021): a manual entry's reversal may be dated later, in an open period; by default the entry's own date.
        date: {
          label: 'ledger.detail.reversalDate',
          initial: entry.date,
          min: entry.date,
          hint: 'ledger.detail.reversalDateHint'
        },
        // 10a (BR-TRE-013): a void refused because its entry is reconciled in a closed month links to that month's reconciliation.
        errorLink: reconciledVoidLink(this.session.can('bank.read')),
        action: (reason, date) =>
          firstValueFrom(
            this.api.voidJournalEntry({ path: { id: entry.id } }, { reason, reversalDate: date === entry.date ? null : date })
          ),
        refresh: () => this.reload()
      })
      .subscribe((done) => {
        if (done) this.toast.success('ledger.detail.voided', { number: entry.number });
        // On a refusal the dialog showed the code; the page shows the truth.
        else void this.reload();
      });
  }

  /** The Libro mayor of an account for the entry's month (LED-05): `?cuenta=<id>&desde=<first day>&hasta=<last day>`. */
  protected ledgerParams(accountId: string, date: string): Record<string, string> {
    const [year, month] = date.split('-').map(Number);
    const last = new Date(Date.UTC(year, month, 0)).getUTCDate();
    const mm = String(month).padStart(2, '0');
    return { cuenta: accountId, desde: `${year}-${mm}-01`, hasta: `${year}-${mm}-${String(last).padStart(2, '0')}` };
  }

  protected goTo(id: string): void {
    void this.router
      .navigate(['/contabilidad/partidas', id], { queryParams: this.returnUrl() ? { volver: this.returnUrl() } : {} })
      .then(() => this.reload());
  }

  protected back(): void {
    void this.router.navigateByUrl(this.returnUrl() ?? '/contabilidad/partidas');
  }
}
