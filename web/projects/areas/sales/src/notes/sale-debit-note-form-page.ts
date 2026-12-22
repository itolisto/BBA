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
import { ActivatedRoute, Router } from '@angular/router';
import type { CustomerResponse, SaleResponse } from '@bba/api';
import { CliApi } from '@bba/api/cli';
import { SalApi } from '@bba/api/sal';
import { type ApiError, IdempotencyKey, OriginNav, SessionStore, errorKey, fieldErrorKey, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  type ComboOption,
  ComboboxComponent,
  ConfirmDialogService,
  DateInputComponent,
  ErrorStateComponent,
  FieldComponent,
  InfoTipComponent,
  MoneyInputComponent,
  PageHeaderComponent,
  type SelectOption,
  SelectComponent,
  SpinnerComponent,
  ToastService,
  formatDate,
  formatMoney,
  todayInGuatemala
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom, startWith } from 'rxjs';
import {
  DEBIT_NOTE_REASONS,
  type DraftDebitLine,
  NOTE_REASON_LENGTH,
  debitBody,
  debitNoteOffered,
  debitTotal,
  debitableLines,
  linePath,
  noteDateMax,
  noteDeadline,
  windowClosed
} from '../sale-note-rules';
import { loadCustomers } from '../sales/sale-choices';
import { noteRefusalParams } from './note-errors';

const PAGE_SIZE = 200;

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; customers: readonly CustomerResponse[] };
type Detail = { state: 'idle' } | { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; sale: SaleResponse };

/** A failure said above the submit button. */
interface Failure {
  readonly key: string;
  readonly params: Record<string, unknown>;
}

const serverError = (key: string, params: Record<string, unknown> = {}): ValidationErrors => ({ server: { key, params } });

/**
 * "Nueva nota de débito" (UC-SAL-037, slice 15d stage 5; `/ventas/notas-de-credito-y-debito/nueva-debito`, `?venta=` from a sale's
 * page): the sale (a certified one, cash or credit, that is no advance, asset sale or consumer final's), the reason (error or
 * adjustment), the date (not before the sale, at most 60 days after it, BR-TAX-003), the reason's text and an amount, IVA included,
 * on each of the sale's lines that carries a credit. A debit note has no cap against the sale (it raises what is owed, BR-SAL-044
 * as revised) and no refund form; another person authorises it (UC-SAL-038 A1) and it is then collected by receipts. The note is
 * requested with one `Idempotency-Key` per body. The navy workspace of ADR-0024.
 */
@Component({
  selector: 'bba-sale-debit-note-form-page',
  host: { class: 'navy-workspace' },
  imports: [
    ReactiveFormsModule,
    PageHeaderComponent,
    ButtonComponent,
    BannerComponent,
    FieldComponent,
    DateInputComponent,
    MoneyInputComponent,
    ComboboxComponent,
    SelectComponent,
    SpinnerComponent,
    ErrorStateComponent,
    InfoTipComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './sale-debit-note-form-page.html',
  styleUrl: './sale-note-form-page.scss'
})
export class SaleDebitNoteFormPage implements OnInit {
  /** The sale whose page opened this one (UC-SAL-037, trigger). */
  readonly venta = input<string | undefined>();

  private readonly api = inject(SalApi);
  private readonly customersApi = inject(CliApi);
  private readonly session = inject(SessionStore);
  private readonly router = inject(Router);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  private readonly destroy = inject(DestroyRef);
  private readonly route = inject(ActivatedRoute);
  private readonly origin = inject(OriginNav);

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
  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly detail = signal<Detail>({ state: 'idle' });
  protected readonly sales = signal<readonly SaleResponse[]>([]);
  protected readonly saving = signal(false);
  protected readonly failure = signal<Failure | null>(null);
  private readonly key = new IdempotencyKey();
  /** The body the key was last sent with: another body is another intention, with a new key. */
  private sentBody: string | null = null;
  /** Each sent line's row on the page, for the API's `lines[n]`. */
  private sentRows: number[] = [];
  private generation = 0;

  protected readonly customerId = new FormControl<string | null>(null);
  protected readonly saleId = new FormControl<string | null>(null, Validators.required);
  protected readonly reasonKind = new FormControl<string | null>('ERROR', Validators.required);
  protected readonly noteDate = new FormControl(this.today, { nonNullable: true, validators: Validators.required });
  protected readonly reason = new FormControl('', {
    nonNullable: true,
    validators: [Validators.required, Validators.maxLength(NOTE_REASON_LENGTH), (c) => (c.value.trim() === '' ? { required: true } : null)]
  });
  protected readonly lines = new FormArray<FormControl<number | null>>([]);
  protected readonly group = new FormGroup({
    customerId: this.customerId,
    saleId: this.saleId,
    reasonKind: this.reasonKind,
    noteDate: this.noteDate,
    reason: this.reason,
    lines: this.lines
  });

  protected readonly reasonLength = NOTE_REASON_LENGTH;
  protected readonly formatMoney = formatMoney;
  protected readonly reasonOptions: SelectOption[] = DEBIT_NOTE_REASONS.map((value) => ({
    value,
    label: this.label(`noteReason.${value}`, value)
  }));

  private readonly groupChanges = toSignal(this.group.valueChanges.pipe(startWith(null)));

  /** `?venta=` names the sale: the pickers stay out. */
  protected readonly fixedSale = computed(() => !!this.venta());
  protected readonly customerOptions = computed<ComboOption[]>(() => {
    const load = this.load();
    return load.state === 'ready'
      ? load.customers.map((customer) => ({ value: customer.id, code: customer.code, label: customer.legalName }))
      : [];
  });
  protected readonly saleOptions = computed<SelectOption[]>(() =>
    this.sales().map((sale) => ({
      value: sale.id,
      label: this.t('noteForm.debitSaleOption', { number: sale.number, date: formatDate(sale.saleDate), total: formatMoney(sale.total) })
    }))
  );
  protected readonly saleHint = computed(() =>
    !this.canCustomers || this.customerId.value
      ? this.sales().length === 0 && this.customerId.value
        ? this.t('noteForm.noDebitSales')
        : null
      : null
  );
  protected readonly sale = computed(() => {
    const detail = this.detail();
    return detail.state === 'ready' ? detail.sale : null;
  });
  /** The sale's lines that carry a credit: one input each, in order. */
  protected readonly rows = computed(() => {
    const sale = this.sale();
    return sale ? debitableLines(sale) : [];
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
  protected readonly drafts = computed<DraftDebitLine[]>(() => {
    this.groupChanges();
    const rows = this.rows();
    return this.lines.controls.flatMap((control, index) =>
      rows[index] ? [{ saleLineNo: rows[index].lineNo, amount: control.value }] : []
    );
  });
  protected readonly total = computed(() => debitTotal(this.drafts()));

  ngOnInit(): void {
    this.customerId.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((id) => void this.loadSales(id));
    this.saleId.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((id) => void this.selectSale(id));
    void this.start();
  }

  protected async start(): Promise<void> {
    this.load.set({ state: 'loading' });
    const fixed = this.venta();
    try {
      const customers = this.canCustomers && !fixed ? await loadCustomers(this.customersApi) : [];
      this.load.set({ state: 'ready', customers });
      if (fixed) this.saleId.setValue(fixed);
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  /** The customer's certified sales a debit note may charge, every page (UC-SAL-037 E3). */
  private async loadSales(customer: string | null): Promise<void> {
    this.sales.set([]);
    this.saleId.setValue(null);
    if (!customer) return;
    try {
      const items: SaleResponse[] = [];
      for (let page = 1; ; page++) {
        const answer = await firstValueFrom(
          this.api.listSales({
            query: { customerId: customer, status: ['EMITIDA'], felStatus: ['CERTIFICADO'], sort: '-saleDate', page, size: PAGE_SIZE }
          })
        );
        items.push(...answer.items);
        if (!answer.page.hasNext) break;
      }
      if (this.customerId.value === customer) this.sales.set(items.filter((sale) => debitNoteOffered(sale, true)));
    } catch (error) {
      this.failure.set({ key: errorKey(toApiError(error).code), params: {} });
    }
  }

  protected async selectSale(id: string | null): Promise<void> {
    const generation = ++this.generation;
    this.failure.set(null);
    this.lines.clear();
    if (!id) {
      this.detail.set({ state: 'idle' });
      return;
    }
    this.detail.set({ state: 'loading' });
    try {
      const sale = await firstValueFrom(this.api.getSale({ path: { id } }));
      if (generation !== this.generation) return;
      for (const _line of debitableLines(sale)) this.lines.push(new FormControl<number | null>(null, [Validators.min(1)]));
      this.noteDate.setValue(noteDateMax(sale.saleDate, this.today));
      this.detail.set({ state: 'ready', sale });
      if (!debitNoteOffered(sale, true)) this.failure.set({ key: 'sales.noteForm.debitNotOffered', params: {} });
    } catch (error) {
      if (generation === this.generation) this.detail.set({ state: 'error', error: toApiError(error) });
    }
  }

  protected lineName(lineNo: number): string {
    const line = (this.sale()?.lines ?? []).find((item) => item.lineNo === lineNo);
    if (!line) return '';
    return line.product ? `${line.product.code} ${line.product.name}` : (line.description ?? '');
  }

  protected date(iso: string): string {
    return formatDate(iso);
  }

  protected async save(): Promise<void> {
    this.failure.set(null);
    this.group.markAllAsTouched();
    const sale = this.sale();
    if (!sale || this.saving()) return;
    if (this.group.invalid) {
      this.failure.set({ key: 'sales.noteForm.invalid', params: {} });
      return;
    }
    const { body, rows } = debitBody(
      {
        saleId: sale.id,
        reasonKind: this.reasonKind.value as 'ERROR' | 'AJUSTE',
        reason: this.reason.value,
        noteDate: this.noteDate.value
      },
      this.drafts()
    );
    if (body.lines.length === 0) {
      this.failure.set({ key: 'sales.noteForm.noLines', params: {} });
      return;
    }
    this.saving.set(true);
    const confirmed = await firstValueFrom(
      this.confirm.confirm({
        title: 'sales.noteForm.debitConfirm.title',
        message: 'sales.noteForm.debitConfirm.message',
        warning: 'sales.noteForm.debitConfirm.warning',
        params: {
          sale: sale.number,
          customer: sale.receiver.name,
          total: formatMoney(this.total()),
          reason: this.label(`noteReason.${body.reasonKind}`, body.reasonKind).toLowerCase()
        },
        confirmLabel: 'sales.noteForm.debitConfirm.confirm',
        icon: 'send'
      })
    );
    if (!confirmed) {
      this.saving.set(false);
      return;
    }
    const text = JSON.stringify(body);
    if (this.sentBody !== null && this.sentBody !== text) this.key.renew();
    this.sentBody = text;
    this.sentRows = rows;
    try {
      const saved = await firstValueFrom(this.api.requestSaleDebitNote({ header: { 'Idempotency-Key': this.key.current() } }, body));
      this.key.renew();
      this.sentBody = null;
      this.toast.success('sales.noteForm.debitDone', { number: saved.number, total: formatMoney(saved.total) });
      void this.router.navigate(['/ventas/notas-de-credito-y-debito', saved.id]);
    } catch (error) {
      this.refused(toApiError(error));
    } finally {
      this.saving.set(false);
    }
  }

  /** A refused request: the API's field errors under their fields and lines, the refusals with their figures. */
  private refused(error: ApiError): void {
    for (const item of error.fieldErrors) {
      const control = this.controlOf(item.field);
      if (control) {
        control.setErrors(serverError(fieldErrorKey(item.code), item.params ?? {}));
        control.markAsTouched();
      }
    }
    const params = noteRefusalParams(error, (key, raw) => this.label(key, raw));
    if (error.code === 'SAL_SALE_NOTE_WINDOW_CLOSED') {
      this.noteDate.setErrors(serverError(errorKey(error.code), params));
      this.noteDate.markAsTouched();
    }
    this.failure.set({ key: errorKey(error.code), params });
  }

  /** The control an API field error names (`reason`, `noteDate`, `lines[1].amount`); a line's index maps to its row. */
  private controlOf(path: string): AbstractControl | null {
    const { index, field } = linePath(path);
    if (index === null) return field === 'lines' ? null : (this.group.get(field) ?? null);
    const row = this.sentRows[index];
    return row === undefined || row >= this.lines.length ? null : this.lines.at(row);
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
