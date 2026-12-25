import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, inject, input, signal } from '@angular/core';
import { takeUntilDestroyed, toSignal } from '@angular/core/rxjs-interop';
import {
  type AbstractControl,
  FormArray,
  FormControl,
  FormGroup,
  ReactiveFormsModule,
  type ValidationErrors,
  Validators
} from '@angular/forms';
import { BreakpointObserver } from '@angular/cdk/layout';
import { MatDialog } from '@angular/material/dialog';
import { ActivatedRoute, Router } from '@angular/router';
import type { BankAccountResponse, CashSessionResponse, CustomerResponse, SaleNoteResponse, SaleResponse } from '@bba/api';
import { PosApi } from '@bba/api/pos';
import { TreApi } from '@bba/api/tre';
import { CliApi } from '@bba/api/cli';
import { SalApi } from '@bba/api/sal';
import { type ApiError, IdempotencyKey, OriginNav, errorKey, fieldErrorKey, toApiError } from '@bba/core';
import { SessionStore } from '@bba/core';
import { BREAKPOINTS } from '@bba/ui/breakpoints';
import {
  BannerComponent,
  ButtonComponent,
  DateInputComponent,
  ErrorStateComponent,
  FieldComponent,
  InfoTipComponent,
  MoneyInputComponent,
  PageHeaderComponent,
  RadioGroupComponent,
  type RadioOption,
  ReasonComponent,
  type SelectOption,
  SelectComponent,
  SpinnerComponent,
  ToastService,
  dialogSize,
  formatDate,
  formatMoney,
  formatQuantity,
  parseQuantity,
  quantityText,
  todayInGuatemala
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom, map, merge, startWith } from 'rxjs';
import {
  type DraftNoteLine,
  GOODS_OUTCOMES,
  GOODS_REFERENCE_MAX,
  GOODS_REFERENCE_MIN,
  GOODS_WITH_CUSTOMER,
  type GoodsOutcome,
  type NoteGoods,
  type LineInput,
  type LineRoom,
  NOTE_REASON_LENGTH,
  SALE_NOTE_REASONS,
  type SaleNoteReasonKind,
  annulmentFits,
  annulmentReturnsStock,
  cashNoteOffered,
  noteReasonsFor,
  creditNoteOffered,
  type NoteRefund,
  REFERENCE_PATTERN,
  creditTotal,
  estimatedCredit,
  goodsReferenceProblem,
  goodsReferenceRequired,
  lineInputOf,
  linePath,
  lineProblem,
  lineRooms,
  noteBody,
  noteDateMax,
  noteDeadline,
  noteBlockOf,
  noteSplit,
  noteTally,
  returnable,
  roomLines,
  rowOfRefusal,
  saldoRefundOf,
  takesGoodsBack,
  windowClosed
} from '../sale-note-rules';
import { voidable } from '../sale-rules';
import { type CoSignRequest, type CoSignResult, type CoSignStale, CoSignDialog } from '../cosign/cosign-dialog';
import { myOpenSessions } from '../cash/cash-choices';
import { loadBankAccounts, loadCustomers } from '../sales/sale-choices';
import { noteRefusalParams } from './note-errors';
import { type NoteReview, SaleNoteReviewDialog } from './sale-note-review-dialog';
import { SaleFinder } from './sale-finder';

const PAGE_SIZE = 200;

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; customers: readonly CustomerResponse[] };
type Detail =
  | { state: 'idle' }
  | { state: 'loading' }
  | { state: 'error'; error: ApiError }
  | { state: 'ready'; sale: SaleResponse; notes: SaleNoteResponse[] };

/** A failure said above the submit button. */
interface Failure {
  readonly key: string;
  readonly params: Record<string, unknown>;
}

const serverError = (key: string, params: Record<string, unknown> = {}): ValidationErrors => ({ server: { key, params } });

/** A quantity typed as "12", "12.5" or "0.250": at most three decimals, above zero (UC-SAL-036, thousandths on the wire). */
function quantityTyped(control: AbstractControl<string>): ValidationErrors | null {
  const text = (control.value ?? '').trim();
  if (text === '') return null;
  const value = parseQuantity(text);
  return value === null || value < 1 ? serverError('sales.noteForm.quantityInvalid') : null;
}

/** The receipt number's length, as the server counts it (UC-SAL-036 E11); whether it is required follows the refund form. */
function goodsReferenceShape(control: AbstractControl<string>): ValidationErrors | null {
  const problem = goodsReferenceProblem(control.value ?? '');
  if (!problem) return null;
  return { [problem]: { requiredLength: problem === 'minlength' ? GOODS_REFERENCE_MIN : GOODS_REFERENCE_MAX } };
}

function newLine() {
  return new FormGroup({
    quantity: new FormControl('', { nonNullable: true, validators: quantityTyped }),
    amount: new FormControl<number | null>(null, [Validators.min(1)])
  });
}

type Line = ReturnType<typeof newLine>;

/**
 * "Nueva nota de crédito" (UC-SAL-036, slice 15d; `/ventas/notas-de-credito-y-debito/nueva`, `?venta=` from a sale's page): the sale (its
 * page names it; from the list or the counter it is found by `bba-note-sale-finder`, V344 N-107; a sale to the consumer final named by
 * the address takes no note and shows why in place of the form, V344:R-74), the reason (devolución, descuento, error,
 * anulación), the date (not before the sale, at most 60 days after it, not in the future, BR-TAX-003), the reason's text, and
 * the sale's lines with what each still allows after the live notes (BR-SAL-044). The refund goes to the sale's balance
 * (`SALDO`, the only form built, BR-SAL-040). What a line takes follows the reason: under `DEVOLUCION` goods take the quantity
 * returned (up to three decimals; the credit is derived by the server at the line's net unit price and shown here as an estimate),
 * services take their amount; under `DESCUENTO` and `ERROR` every line takes its amount, IVA included; `ANULACION` takes no
 * lines: the whole open total is credited and goods go back to stock. Under `DEVOLUCION` "Devolver todo", "Todas" per line and
 * "Limpiar cantidades" fill the quantities (V344 N-109), and the lines, units and credit follow as they are typed; a credit sale's form
 * also says how much lowers the balance and how much would be owed to the customer (BR-SAL-050, as of now). "Solicitar nota" first
 * asks what the note would post (UC-SAL-070) and shows it for review (`SaleNoteReviewDialog`, V344 N-108); "Volver" keeps what was
 * typed, "Solicitar" sends the same body, a cash refund after the supervisor's co-signature of the previewed total. The note is
 * requested with one `Idempotency-Key`, kept after a failure; another person authorises it (UC-SAL-038). A note that takes units
 * back (a quantity typed, or an annulment with goods left) also asks what happened to them and the warehouse's receipt (V344 N-103,
 * UC-SAL-036 E11, required only when the warehouse received them and not on a cash refund); "Quedan unidades con el cliente" is only on screen and stops the form. Both
 * are dropped when the reason changes or no units are left to take back. A debit note's request is not built (UC-SAL-037: the API refuses it until a later
 * stage), so the page has no debit form: an extension point for it is `reasonKind` and `noteBody`. The navy workspace of ADR-0024.
 */
@Component({
  selector: 'bba-sale-note-form-page',
  host: { class: 'navy-workspace' },
  imports: [
    ReactiveFormsModule,
    PageHeaderComponent,
    ButtonComponent,
    BannerComponent,
    FieldComponent,
    DateInputComponent,
    MoneyInputComponent,
    SaleFinder,
    RadioGroupComponent,
    SelectComponent,
    SpinnerComponent,
    ErrorStateComponent,
    InfoTipComponent,
    ReasonComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './sale-note-form-page.html',
  styleUrl: './sale-note-form-page.scss'
})
export class SaleNoteFormPage implements OnInit {
  /** The sale whose page opened this one (UC-SAL-036, trigger). */
  readonly venta = input<string | undefined>();

  private readonly api = inject(SalApi);
  private readonly customersApi = inject(CliApi);
  private readonly session = inject(SessionStore);
  private readonly router = inject(Router);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  private readonly destroy = inject(DestroyRef);
  private readonly dialog = inject(MatDialog);
  private readonly treasury = inject(TreApi);
  private readonly pos = inject(PosApi);
  private readonly route = inject(ActivatedRoute);
  private readonly origin = inject(OriginNav);

  private readonly screen = inject(BreakpointObserver);
  /** The label cell of the lines' totals spans the columns shown: the narrower the screen, the fewer (`hide-sm`, `hide-xs`). */
  protected readonly totalSpan = toSignal(
    this.screen
      .observe([BREAKPOINTS.xs, BREAKPOINTS.belowMd])
      .pipe(map(({ breakpoints }) => (breakpoints[BREAKPOINTS.xs] ? 2 : breakpoints[BREAKPOINTS.belowMd] ? 4 : 5))),
    { initialValue: 5 }
  );

  /** Where "Volver" goes (UX-2): the page that opened the form, else the sale it was opened from, else the list of notes. */
  protected readonly back = this.origin.back(
    this.route.snapshot.queryParamMap.get('venta')
      ? {
          url: `/ventas/${this.route.snapshot.queryParamMap.get('venta')}`,
          label: this.translate.instant('sales.noteForm.backSale') as string
        }
      : { url: '/ventas/notas-de-credito-y-debito', label: this.translate.instant('sales.saleNotes.title') as string }
  );

  protected readonly today = todayInGuatemala();
  protected readonly canCustomers = this.session.can('customer.read');
  protected readonly canBanks = this.session.can('bank.read');
  protected readonly canCash = this.session.can('cash.operate');
  /** Slice 15d stage 4 (UC-SAL-036 A1, A2): how a cash sale's note is refunded; a credit sale's is always the balance. */
  protected readonly refundForm = new FormControl<'SALDO' | 'EFECTIVO' | 'BANCO'>('SALDO', { nonNullable: true });
  protected readonly bankAccountId = new FormControl<string | null>(null);
  protected readonly reference = new FormControl('', { nonNullable: true, validators: Validators.pattern(REFERENCE_PATTERN) });
  protected readonly banks = signal<readonly BankAccountResponse[]>([]);
  protected readonly bankOptions = computed<SelectOption[]>(() =>
    this.banks().map((account) => ({ value: account.id, label: `${account.name} · ${account.bankName}` }))
  );
  /** The user's own open cash sessions (UC-POS-001 `mine`), or null before they are read or when the lookup failed (the server decides then). */
  private readonly sessions = signal<readonly CashSessionResponse[] | null>(null);
  protected readonly refundValue = toSignal(this.refundForm.valueChanges, { initialValue: this.refundForm.value });
  /** A cash refund comes out of an open session at the sale's branch (UC-SAL-036 A1, `POS_SESSION_REQUIRED`): none, no cash refund. */
  protected readonly cashMissing = computed(() => {
    const sessions = this.sessions();
    const branch = this.sale()?.branch?.id;
    return this.canCash && sessions !== null && !!branch && !sessions.some((session) => session.branch.id === branch);
  });
  protected readonly refundOptions = computed<SelectOption[]>(() => [
    ...(this.canCash ? [{ value: 'EFECTIVO', label: this.t('refundForm.EFECTIVO'), disabled: this.cashMissing() }] : []),
    ...(this.canBanks ? [{ value: 'BANCO', label: this.t('refundForm.BANCO') }] : [])
  ]);
  /** The lead: a cash refund is authorised by a supervisor as it is sent, any other note by another person. */
  protected readonly subtitle = computed(() =>
    this.isCash() && this.refundValue() === 'EFECTIVO' ? 'sales.noteForm.subtitleCash' : 'sales.noteForm.subtitleOther'
  );
  /** V344 N-103: what happened to the units taken back and the warehouse's receipt; outside `group`, which they follow. */
  protected readonly goodsOutcome = new FormControl<string | null>(null, Validators.required);
  protected readonly goodsReference = new FormControl('', { nonNullable: true, validators: goodsReferenceShape });
  private readonly goodsChoice = toSignal(this.goodsOutcome.valueChanges, { initialValue: this.goodsOutcome.value });
  protected readonly goodsOptions = computed<RadioOption[]>(() => [
    ...GOODS_OUTCOMES.map((value) => ({ value, label: this.t(`goodsOutcome.${value}`) })),
    { value: GOODS_WITH_CUSTOMER, label: this.t('noteForm.goods.withCustomer') }
  ]);
  /** The customer still has units: the form stops (BR-SAL-044). */
  protected readonly withCustomer = computed(() => this.takesBack() && this.goodsChoice() === GOODS_WITH_CUSTOMER);
  protected readonly referenceRequired = computed(() => goodsReferenceRequired(this.refundValue(), this.goodsChoice()));
  /** Why "Solicitar nota" is disabled: the causes the page knows before the server does. */
  protected readonly sendBlock = computed(() => {
    if (this.withCustomer()) return 'sales.noteForm.goods.withCustomerBlock';
    return this.isCash() && this.refundValue() === 'EFECTIVO' && this.cashMissing() ? 'sales.noteForm.noSession' : null;
  });
  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly detail = signal<Detail>({ state: 'idle' });
  protected readonly saving = signal(false);
  protected readonly failure = signal<Failure | null>(null);
  private readonly key = new IdempotencyKey();
  /** Each sent line's row on the page, for the API's `lines[n]` and `params.index`. */
  private sentRows: number[] = [];
  private generation = 0;
  private destroyed = false;

  protected readonly saleId = new FormControl<string | null>(null, Validators.required);
  protected readonly reasonKind = new FormControl<string | null>('DEVOLUCION', Validators.required);
  protected readonly noteDate = new FormControl(this.today, { nonNullable: true, validators: Validators.required });
  protected readonly reason = new FormControl('', {
    nonNullable: true,
    validators: [Validators.required, Validators.maxLength(NOTE_REASON_LENGTH), (c) => (c.value.trim() === '' ? { required: true } : null)]
  });
  protected readonly lines = new FormArray<Line>([]);
  protected readonly group = new FormGroup({
    saleId: this.saleId,
    reasonKind: this.reasonKind,
    noteDate: this.noteDate,
    reason: this.reason,
    lines: this.lines
  });

  protected readonly reasonLength = NOTE_REASON_LENGTH;
  protected readonly formatMoney = formatMoney;
  protected readonly reasonOptions = computed<SelectOption[]>(() =>
    noteReasonsFor(this.sale()?.kind).map((value) => ({ value, label: this.label(`noteReason.${value}`, value) }))
  );

  private readonly groupChanges = toSignal(this.group.valueChanges.pipe(startWith(null)));

  /** `?venta=` names the sale: the finder stays out. */
  protected readonly fixedSale = computed(() => !!this.venta());

  protected readonly sale = computed(() => {
    const detail = this.detail();
    return detail.state === 'ready' ? detail.sale : null;
  });
  /** A sale to the consumer final takes no note (V344:R-74): the page says so and offers no form. */
  protected readonly finalConsumerSale = computed(() => {
    const sale = this.sale();
    return sale?.receiver.idKind === 'CF' ? sale : null;
  });
  /** While that sale can still be voided the page says until when and who does it, as the sale's page does. */
  protected readonly finalConsumerText = computed(() => {
    const sale = this.finalConsumerSale();
    return sale && voidable(sale, this.today) ? 'sales.page.finalConsumer.noNote' : 'sales.noteForm.finalConsumer';
  });
  private readonly notes = computed(() => {
    const detail = this.detail();
    return detail.state === 'ready' ? detail.notes : [];
  });
  protected readonly rooms = computed<LineRoom[]>(() => {
    const sale = this.sale();
    return sale ? lineRooms(roomLines(sale), this.notes()) : [];
  });
  /** The most a note may credit: a credit sale's ceiling (BR-SAL-050), a cash sale's lines' rooms (the server bounds the refund too). */
  protected readonly isCash = computed(() => this.sale()?.condition === 'CONTADO');
  protected readonly open = computed(() => {
    const sale = this.sale();
    if (!sale) return 0;
    if (sale.condition !== 'CONTADO') return sale.creditNoteAvailable ?? 0;
    const rooms = this.rooms().reduce((sum, room) => sum + room.availableAmount, 0);
    // A customer's advance also holds what its applications took (UC-SAL-036 A3): its balance is the ceiling.
    return sale.kind === 'ANTICIPO' ? Math.min(rooms, sale.advanceBalance ?? rooms) : rooms;
  });
  protected readonly dateMin = computed(() => this.sale()?.saleDate ?? null);
  protected readonly dateMax = computed(() => {
    const sale = this.sale();
    return sale ? noteDateMax(sale.saleDate, this.today) : this.today;
  });
  protected readonly deadline = computed(() => {
    const sale = this.sale();
    return sale ? noteDeadline(sale.saleDate) : this.today;
  });
  protected readonly windowPassed = computed(() => {
    const sale = this.sale();
    return !!sale && windowClosed(sale.saleDate, this.today);
  });

  protected readonly isAnnulment = computed(() => {
    this.groupChanges();
    return this.reasonKind.value === 'ANULACION';
  });
  protected readonly drafts = computed<DraftNoteLine[]>(() => {
    this.groupChanges();
    const rooms = this.rooms();
    return this.lines.controls.flatMap((row, index) => {
      const room = rooms[index];
      if (!room) return [];
      const text = row.controls.quantity.value.trim();
      return [
        { saleLineNo: room.lineNo, kind: room.kind, quantity: text === '' ? null : parseQuantity(text), amount: row.controls.amount.value }
      ];
    });
  });
  /** Whether the note takes units back, so the goods are asked about (UC-SAL-036 E11). */
  protected readonly takesBack = computed(() => {
    this.groupChanges();
    return takesGoodsBack(this.rooms(), this.reasonKind.value as SaleNoteReasonKind, this.drafts());
  });
  protected readonly total = computed(() => creditTotal(this.rooms(), this.reasonKind.value as SaleNoteReasonKind, this.drafts()));
  protected readonly annulmentFits = computed(() => annulmentFits(this.rooms(), this.open()));
  protected readonly returnsStock = computed(() => annulmentReturnsStock(this.rooms()));
  protected readonly customers = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.customers : [];
  });
  /** V344 N-109: the lines, units and credit of what is typed now. */
  protected readonly tally = computed(() => noteTally(this.rooms(), this.reasonKind.value as SaleNoteReasonKind, this.drafts()));
  /** "Devolver todo" and "Limpiar cantidades" show while some goods can still come back. */
  protected readonly canReturnAll = computed(() => {
    this.groupChanges();
    return this.reasonKind.value === 'DEVOLUCION' && this.rooms().some(returnable);
  });
  /** How a credit sale's refund form is named: it follows the split, and the balance while nothing is typed (BR-SAL-050). */
  protected readonly saldoRefund = computed(() => saldoRefundOf(this.total(), this.sale()?.balance ?? 0));
  /** BR-SAL-050: what of a credit sale's note lowers the balance and what would be owed to the customer, as of now. */
  protected readonly split = computed(() => {
    const sale = this.sale();
    return sale && sale.condition === 'CREDITO' && this.total() > 0 ? noteSplit(this.total(), sale.balance) : null;
  });
  protected readonly reasonHint = computed(() => {
    this.groupChanges();
    return this.reasonKind.value ? this.t(`noteForm.hint.${this.reasonKind.value}`) : null;
  });
  /** A goods return shows its credit as an estimate: the server derives it at the line's net unit price (UC-SAL-036). */
  protected readonly hasEstimate = computed(() => {
    const kind = this.reasonKind.value as SaleNoteReasonKind;
    const rooms = this.rooms();
    return this.drafts().some(
      (draft, index) => lineInputOf(draft.kind, kind) === 'QUANTITY' && (draft.quantity ?? 0) > 0 && !!rooms[index]
    );
  });

  ngOnInit(): void {
    this.destroy.onDestroy(() => (this.destroyed = true));
    this.saleId.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((id) => void this.selectSale(id));
    this.reasonKind.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe(() => this.reasonChanged());
    // Another outcome or refund form changes whether the receipt is required: what was said of it no longer holds.
    merge(this.goodsOutcome.valueChanges, this.refundForm.valueChanges)
      .pipe(takeUntilDestroyed(this.destroy))
      .subscribe(() => this.goodsReference.updateValueAndValidity());
    // Clearing the quantities leaves nothing to say about the goods.
    this.group.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe(() => {
      if (!this.takesBack()) this.dropGoods();
    });
    void this.start();
  }

  protected async start(): Promise<void> {
    this.load.set({ state: 'loading' });
    const fixed = this.venta();
    try {
      // The customers fill the finder only when no sale is named.
      const [customers, sessions] = await Promise.all([
        this.canCustomers && !fixed ? loadCustomers(this.customersApi) : Promise.resolve([] as CustomerResponse[]),
        this.canCash ? myOpenSessions(this.pos).catch(() => null) : Promise.resolve(null)
      ]);
      this.sessions.set(sessions);
      this.load.set({ state: 'ready', customers });
      if (fixed) this.saleId.setValue(fixed);
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  /** The sale and the notes it already has: the lines' rooms (BR-SAL-044); the form's lines are one per sale line. */
  protected async selectSale(id: string | null): Promise<void> {
    const generation = ++this.generation;
    this.failure.set(null);
    this.lines.clear();
    this.dropGoods();
    if (!id) {
      this.detail.set({ state: 'idle' });
      return;
    }
    this.detail.set({ state: 'loading' });
    try {
      const [sale, notes] = await Promise.all([firstValueFrom(this.api.getSale({ path: { id } })), this.readNotes(id)]);
      if (generation !== this.generation) return;
      if (sale.receiver.idKind === 'CF') {
        this.detail.set({ state: 'ready', sale, notes });
        return;
      }
      for (const _line of sale.lines ?? []) this.lines.push(newLine());
      this.noteDate.setValue(noteDateMax(sale.saleDate, this.today));
      if (!noteReasonsFor(sale.kind).includes(this.reasonKind.value as SaleNoteReasonKind)) this.reasonKind.setValue('DESCUENTO');
      this.detail.set({ state: 'ready', sale, notes });
      this.reference.setValue('');
      this.bankAccountId.setValue(null);
      // The first form the user can use: cash is skipped without an open session at the branch (its reason is said under the select).
      const offered = this.refundOptions();
      this.refundForm.setValue(
        sale.condition !== 'CONTADO'
          ? 'SALDO'
          : (((offered.find((option) => !option.disabled)?.value ?? offered[0]?.value) as 'EFECTIVO' | 'BANCO' | undefined) ?? 'EFECTIVO')
      );
      if (sale.condition === 'CONTADO' && sale.status === 'EMITIDA' && !sale.assetSale) {
        if (this.canBanks) void this.readBanks();
      }
      if (sale.condition === 'CONTADO' && this.refundOptions().length === 0)
        this.failure.set({ key: 'sales.noteForm.noRefundForm', params: {} });
      else if (!creditNoteOffered(sale, true) && !cashNoteOffered(sale, true)) {
        const block = noteBlockOf(sale, 'NCV');
        this.failure.set({ key: block ? `sales.noteFinder.block.${block}` : 'sales.noteForm.saleNotOffered', params: {} });
      }
    } catch (error) {
      if (generation === this.generation) this.detail.set({ state: 'error', error: toApiError(error) });
    }
  }

  /** The sale's notes, every page (the live ones take the lines' room, UC-SAL-036 E6). */
  private async readNotes(saleId: string): Promise<SaleNoteResponse[]> {
    const items: SaleNoteResponse[] = [];
    for (let page = 1; ; page++) {
      const answer = await firstValueFrom(this.api.listSaleNotes({ query: { saleId, sort: 'noteDate', page, size: PAGE_SIZE } }));
      items.push(...answer.items);
      if (!answer.page.hasNext) return items;
    }
  }

  /** Another reason takes another input per line: what was typed under the first does not carry over. */
  private reasonChanged(): void {
    for (const row of this.lines.controls) row.reset({ quantity: '', amount: null }, { emitEvent: false });
    this.dropGoods();
    this.failure.set(null);
    this.group.updateValueAndValidity({ emitEvent: true });
  }

  private dropGoods(): void {
    this.goodsOutcome.reset(null);
    this.goodsReference.reset('');
  }

  /**
   * What the bodies say of the goods: `undefined` when no units come back, null when the answers are incomplete (marked on their
   * fields).
   */
  private goodsOf(): NoteGoods | null | undefined {
    if (!this.takesBack()) return undefined;
    const outcome = this.goodsOutcome;
    const reference = this.goodsReference;
    for (const control of [outcome, reference]) {
      control.updateValueAndValidity();
      control.markAsTouched();
    }
    const text = reference.value.trim();
    if (text === '' && this.referenceRequired()) reference.setErrors({ required: true });
    if (outcome.invalid || reference.invalid || outcome.value === GOODS_WITH_CUSTOMER) return null;
    return { outcome: outcome.value as GoodsOutcome, reference: text };
  }

  /** "Devolver todo": every unit still to take back of each goods line; amounts typed on services stay. */
  protected returnAll(): void {
    this.rooms().forEach((_room, index) => this.returnLine(index));
  }

  /** "Todas": every unit still to take back of the line. */
  protected returnLine(index: number): void {
    const room = this.rooms()[index];
    if (!room || !returnable(room)) return;
    const control = this.lines.at(index).controls.quantity;
    control.setValue(quantityText(room.availableQuantity));
    control.markAsDirty();
  }

  /** "Limpiar cantidades". */
  protected clearQuantities(): void {
    for (const row of this.lines.controls) row.controls.quantity.setValue('');
  }

  protected inputOf(room: LineRoom): LineInput {
    this.groupChanges();
    return lineInputOf(room.kind, this.reasonKind.value as SaleNoteReasonKind);
  }

  protected estimateHint(index: number): string | null {
    const room = this.rooms()[index];
    if (!room) return null;
    const quantity = this.drafts()[index]?.quantity ?? 0;
    return quantity > 0
      ? this.t('noteForm.estimate', { amount: formatMoney(estimatedCredit(room, quantity)) })
      : this.t('noteForm.quantityHint', { max: formatQuantity(room.availableQuantity) });
  }

  protected lineName(lineNo: number): string {
    const line = (this.sale()?.lines ?? []).find((item) => item.lineNo === lineNo);
    if (!line) return '';
    return line.product ? `${line.product.code} ${line.product.name}` : (line.description ?? '');
  }

  protected kindLabel(kind: 'PRODUCTO' | 'SERVICIO'): string {
    return this.label(`noteLineKind.${kind}`, kind);
  }

  protected quantity(thousandths: number): string {
    return formatQuantity(thousandths);
  }

  protected date(iso: string): string {
    return formatDate(iso);
  }

  /** The active bank accounts of a cash sale's bank refund (UC-SAL-036 A2). */
  private async readBanks(): Promise<void> {
    try {
      this.banks.set(await loadBankAccounts(this.treasury));
    } catch {
      this.banks.set([]);
    }
  }

  /** UC-SAL-036 A1: a cash refund at the till asks the supervisor's co-signature, bound to the sale, the form and the total. */
  private cosign(request: CoSignRequest): Promise<CoSignResult | CoSignStale | undefined> {
    return firstValueFrom(
      this.dialog
        .open<CoSignDialog, CoSignRequest, CoSignResult | CoSignStale>(CoSignDialog, {
          ...dialogSize('sm', { look: 'navy' }),
          data: request
        })
        .afterClosed()
    );
  }

  /** The review of what the note would post (V344 N-108): true to request it, anything else goes back to the form. */
  private review(data: NoteReview): Promise<boolean | undefined> {
    return firstValueFrom(
      this.dialog
        .open<SaleNoteReviewDialog, NoteReview, boolean>(SaleNoteReviewDialog, { ...dialogSize('lg', { look: 'navy' }), data })
        .afterClosed()
    );
  }

  /**
   * The refund the bodies name (`undefined` for a credit sale's balance), or null when a cash sale's is not complete. A cash
   * refund's co-signature is asked after the review.
   */
  private refundOf(sale: SaleResponse): NoteRefund | null | undefined {
    if (sale.condition !== 'CONTADO') return undefined;
    const form = this.refundForm.value;
    if (form === 'EFECTIVO') return { form };
    this.bankAccountId.markAsTouched();
    this.reference.markAsTouched();
    const bank = this.bankAccountId.value;
    if (form !== 'BANCO' || !bank || this.reference.value.trim() === '' || this.reference.invalid) return null;
    return { form, bankAccountId: bank, reference: this.reference.value.trim() };
  }

  /**
   * "Solicitar nota": checks the page, shows what the note would post (UC-SAL-070), and once confirmed requests it; another person
   * authorises it (UC-SAL-038). The request sends the body the review was made of.
   */
  protected async save(): Promise<void> {
    if (this.saving() || this.sendBlock()) return;
    const sale = this.sale();
    if (!sale) return;
    this.failure.set(null);
    for (const control of [
      this.reasonKind,
      this.noteDate,
      this.reason,
      ...this.lines.controls.flatMap((row) => Object.values(row.controls))
    ]) {
      control.updateValueAndValidity({ emitEvent: false });
    }
    this.group.markAllAsTouched();
    const goods = this.goodsOf();
    const kind = this.reasonKind.value as SaleNoteReasonKind;
    const rowInvalid = this.lines.controls.some((row) => row.invalid);
    if (this.reasonKind.invalid || this.noteDate.invalid || this.reason.invalid || rowInvalid || goods === null) {
      this.failure.set({ key: 'sales.noteForm.invalid', params: {} });
      return;
    }
    if (this.noteDate.value < sale.saleDate || this.noteDate.value > this.dateMax()) {
      this.noteDate.setErrors(
        serverError('sales.noteForm.dateOutOfRange', { min: formatDate(sale.saleDate), max: formatDate(this.dateMax()) })
      );
      this.failure.set({ key: 'sales.noteForm.invalid', params: {} });
      return;
    }
    const drafts = this.drafts();
    const rooms = this.rooms();
    if (kind === 'ANULACION') {
      if (!this.annulmentFits()) {
        this.failure.set({ key: 'sales.noteForm.annulmentBlocked', params: { open: formatMoney(this.open()) } });
        return;
      }
    } else {
      const { body } = noteBody({ saleId: sale.id, reasonKind: kind, reason: this.reason.value, noteDate: this.noteDate.value }, drafts);
      if ((body.lines ?? []).length === 0) {
        this.failure.set({ key: 'sales.noteForm.noLines', params: {} });
        return;
      }
      let problems = 0;
      drafts.forEach((draft, index) => {
        const room = rooms[index];
        const problem = room ? lineProblem(room, kind, draft.quantity, draft.amount) : null;
        if (!problem) return;
        const row = this.lines.at(index);
        const control = problem.key === 'quantityAbove' ? row.controls.quantity : row.controls.amount;
        const available = problem.key === 'quantityAbove' ? formatQuantity(problem.available) : formatMoney(problem.available);
        control.setErrors(serverError(`sales.noteForm.${problem.key}`, { available }));
        control.markAsTouched();
        problems++;
      });
      if (problems > 0) {
        this.failure.set({ key: 'sales.noteForm.invalid', params: {} });
        return;
      }
    }
    const total = this.total();
    if (total <= 0) {
      this.failure.set({ key: 'sales.noteForm.noLines', params: {} });
      return;
    }
    if (total > this.open()) {
      this.failure.set({ key: 'sales.noteForm.failure.aboveBalance', params: { available: formatMoney(this.open()) } });
      return;
    }
    const refund = this.refundOf(sale);
    if (refund === null) {
      this.failure.set({ key: 'sales.noteForm.refundInvalid', params: {} });
      return;
    }
    const header = { saleId: sale.id, reasonKind: kind, reason: this.reason.value, noteDate: this.noteDate.value };
    const { body, rows } = noteBody({ ...header, refund, goods }, drafts);
    this.sentRows = rows;
    const generation = this.generation;
    // Gone: the user left the page, or chose another sale while the server answered.
    const gone = (): boolean => this.destroyed || generation !== this.generation;
    this.saving.set(true);
    try {
      const posting = await firstValueFrom(this.api.previewSaleCreditNote(body));
      if (gone()) return;
      const confirmed = await this.review({
        posting,
        refundForm: body.refundForm,
        sale: sale.number,
        customer: sale.receiver.name,
        reason: this.label(`noteReason.${kind}`, kind).toLowerCase(),
        goods
      });
      if (!confirmed || gone()) return;
      let request = body;
      if (refund?.form === 'EFECTIVO') {
        // UC-SAL-036 A1: the proof is bound to the sale, the form and the total the review showed.
        const answer = await this.cosign({
          purpose: 'CREDIT_NOTE',
          subject: { saleId: sale.id, refundForm: 'EFECTIVO', total: posting.total },
          summary: this.t('noteForm.cosignSummary', { sale: sale.number, total: formatMoney(posting.total) })
        });
        if (!answer || 'stale' in answer || gone()) return;
        request = { ...body, coSignatureId: answer.id };
      }
      const saved = await firstValueFrom(this.api.requestSaleCreditNote({ header: { 'Idempotency-Key': this.key.current() } }, request));
      this.key.renew();
      this.toast.success('sales.noteForm.done', { number: saved.number, total: formatMoney(saved.total) });
      await this.router.navigate(['/ventas/notas-de-credito-y-debito', saved.id]);
    } catch (error) {
      // A refusal of the preview shows where the request's does.
      if (!gone()) await this.refused(toApiError(error));
    } finally {
      this.saving.set(false);
    }
  }

  /**
   * A refused request: the API's field errors under their fields and lines, the refusals with their figures (the window's deadline,
   * what a line still allows, the reasons a sale takes no note). A line above its room, or a sale that changed meanwhile, reads the
   * notes again so the rooms shown are the ones now; what was typed stays.
   */
  private async refused(error: ApiError): Promise<void> {
    for (const item of error.fieldErrors) {
      const control = this.controlOf(item.field);
      if (control) {
        control.setErrors(serverError(fieldErrorKey(item.code), this.fieldParams(item.params)));
        control.markAsTouched();
      }
    }
    // A refusal about the goods may mean the rooms on screen are old: what comes back is read again (UC-SAL-036 E11).
    if (error.fieldErrors.some((item) => item.field === 'goodsOutcome' || item.field === 'goodsReference')) await this.refreshNotes();
    const say = (key: string, raw: string) => this.label(key, raw);
    const params = noteRefusalParams(error, say);
    switch (error.code) {
      case 'SAL_SALE_NOTE_ABOVE_SALE':
      case 'SAL_SALE_NOTE_RETURN_ABOVE_SOLD': {
        const row = rowOfRefusal(this.sentRows, this.drafts(), error.params);
        if (row !== null) {
          const line = this.lines.at(row);
          const control = error.code === 'SAL_SALE_NOTE_RETURN_ABOVE_SOLD' ? line.controls.quantity : line.controls.amount;
          control.setErrors(
            serverError(
              error.code === 'SAL_SALE_NOTE_RETURN_ABOVE_SOLD' ? 'sales.noteForm.quantityAbove' : 'sales.noteForm.amountAbove',
              params
            )
          );
          control.markAsTouched();
        }
        this.failure.set({ key: errorKey(error.code), params });
        await this.refreshNotes();
        return;
      }
      case 'SAL_SALE_NOTE_WINDOW_CLOSED':
        this.noteDate.setErrors(serverError(errorKey(error.code), params));
        this.noteDate.markAsTouched();
        this.failure.set({ key: errorKey(error.code), params });
        return;
      case 'SAL_SALE_NOTE_REFUND_NOT_ALLOWED':
        this.failure.set(
          error.params['reason'] === 'ABOVE_BALANCE'
            ? { key: 'sales.noteForm.failure.aboveBalance', params }
            : { key: errorKey(error.code), params }
        );
        await this.refreshNotes();
        return;
      case 'SAL_SALE_NOTE_ANNULMENT_TOTAL':
        this.failure.set({ key: 'sales.noteForm.annulmentBlocked', params: { open: params['open'] ?? formatMoney(this.open()) } });
        await this.refreshNotes();
        return;
      default:
        this.failure.set({ key: errorKey(error.code), params });
    }
  }

  /** Reads the sale's notes again (and its balance), leaving the typed values: the rooms shown follow what is stored now. */
  private async refreshNotes(): Promise<void> {
    const sale = this.sale();
    if (!sale) return;
    try {
      const [fresh, notes] = await Promise.all([firstValueFrom(this.api.getSale({ path: { id: sale.id } })), this.readNotes(sale.id)]);
      this.detail.set({ state: 'ready', sale: fresh, notes });
    } catch {
      // The refusal stays said; the next try reads them again.
    }
  }

  /** The control an API field error names (`reason`, `noteDate`, `lines[1].amount`); a line's index maps to its row. */
  private controlOf(path: string): AbstractControl | null {
    if (path === 'goodsOutcome') return this.goodsOutcome;
    if (path === 'goodsReference') return this.goodsReference;
    const { index, field } = linePath(path);
    if (index === null) return field === 'lines' ? null : (this.group.get(field) ?? null);
    const row = this.sentRows[index];
    if (row === undefined || row >= this.lines.length) return null;
    const line = this.lines.at(row);
    return field === 'quantityReturned' ? line.controls.quantity : line.controls.amount;
  }

  private fieldParams(params: Record<string, unknown> | undefined): Record<string, unknown> {
    const shaped = { ...(params ?? {}) };
    for (const name of ['min', 'max']) {
      const value = shaped[name];
      if (typeof value === 'string' && /^\d{4}-\d{2}-\d{2}$/.test(value)) shaped[name] = formatDate(value);
    }
    return shaped;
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
