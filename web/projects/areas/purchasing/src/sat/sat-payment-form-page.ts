import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, inject, input, signal } from '@angular/core';
import { takeUntilDestroyed, toSignal } from '@angular/core/rxjs-interop';
import { FormControl, FormGroup, ReactiveFormsModule, type ValidationErrors, Validators } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import type { BankAccountResponse, IsrPendingMonth, IsrWithholdingResponse, SatPayableDuca, SatPaymentTypeView } from '@bba/api';
import { PayApi } from '@bba/api/pay';
import { TreApi } from '@bba/api/tre';
import { type ApiError, IdempotencyKey, OriginNav, SessionStore, errorKey, fieldErrorKey, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  ConfirmDialogService,
  DateInputComponent,
  EmptyStateComponent,
  ErrorStateComponent,
  FieldComponent,
  formatDate,
  formatMoney,
  MoneyInputComponent,
  PageHeaderComponent,
  ReasonComponent,
  SelectComponent,
  type SelectOption,
  SpinnerComponent,
  TableComponent,
  ToastService,
  todayInGuatemala
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { carryOrigin } from '../origin-carry';
import { firstValueFrom, startWith } from 'rxjs';
import {
  FIRST_SAT_DATE,
  SAT_NOTES_LENGTH,
  SAT_PREVIEW_ROWS,
  SAT_KINDS,
  SAT_REFERENCE_LENGTH,
  chosenMonth,
  defaultTaxMonth,
  monthChoices,
  minimumSatDate,
  monthFilterOf,
  monthOf,
  monthText,
  referenceTextFault,
  satBody,
  satDucaBody,
  satTaxBody
} from '../isr-rules';

const PAGE_SIZE = 200;

interface Choices {
  readonly months: readonly IsrPendingMonth[];
  readonly banks: readonly BankAccountResponse[];
}

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; choices: Choices };
type Withholdings =
  { state: 'idle' } | { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; rows: IsrWithholdingResponse[] };
type Ducas = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; items: SatPayableDuca[] };
type TaxTypes = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; items: SatPaymentTypeView[] };

const serverError = (key: string, params: Record<string, unknown> = {}): ValidationErrors => ({ server: { key, params } });

/**
 * "Nuevo pago a SAT" (UC-PAY-020, `/compras/pagos-sat/nuevo?mes=YYYY-MM`): the treasurer chooses one of the months that has pending
 * ISR withholdings (the one "Pagar a SAT" named when it comes from "Retenciones ISR"), sees the month's withholdings and the total
 * and the count the API will check (BR-PAY-027), the bank account (active, in GTQ), BancaSAT as the only method, an optional
 * reference, the date (today; not before the latest withholding) and notes. "Enviar a aprobación" asks first, then prepares the
 * payment with one `Idempotency-Key` per body. A month that changed meanwhile (`PAY_SAT_TOTAL_CHANGED`, `PAY_SAT_NOTHING_PENDING`)
 * is read again and said.
 *
 * Since slice 14h "Qué se paga" also offers "Otros impuestos" (UC-PAY-020 A1, BR-PAY-030): the tax type in force on the payment date
 * and its month, the amount typed, and the account to debit, the type's own by default or another tax role's (UC-PAY-026); no
 * withholding is shown.
 */
@Component({
  selector: 'bba-sat-payment-form-page',
  imports: [
    ReactiveFormsModule,
    RouterLink,
    PageHeaderComponent,
    ButtonComponent,
    BannerComponent,
    FieldComponent,
    DateInputComponent,
    MoneyInputComponent,
    SelectComponent,
    TableComponent,
    SpinnerComponent,
    ErrorStateComponent,
    EmptyStateComponent,
    TranslatePipe,
    ReasonComponent
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-page-header
      [back]="backTo"
      [title]="'purchasing.satForm.title' | translate"
      [subtitle]="'purchasing.satForm.subtitle' | translate"
    />

    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'purchasing.satForm.loading' | translate" />
      }
      @case ('error') {
        <bba-error-state [error]="$any(load()).error" (retry)="start()" />
      }
      @default {
        @if (choices()?.banks?.length === 0) {
          <!-- UC-PAY-020 A: nothing can be sent without an active bank account. -->
          <bba-banner tone="warning" data-testid="no-bank">{{ 'purchasing.satForm.noBankAccount' | translate }}</bba-banner>
        } @else {
          <form class="form-stack" [formGroup]="form" (ngSubmit)="save()" novalidate>
            <section class="header" [attr.aria-label]="'purchasing.satForm.header' | translate">
              <div class="form-row">
                <bba-select
                  class="kind"
                  data-testid="sat-kind"
                  [label]="'purchasing.satForm.kind' | translate"
                  [control]="kind"
                  [options]="kindOptions()"
                />
                @if (isTax()) {
                  <bba-select
                    class="tax-type"
                    data-testid="sat-tax-type"
                    [label]="'purchasing.satForm.taxType' | translate"
                    [control]="taxType"
                    [options]="taxTypeOptions()"
                  />
                  <bba-select
                    class="month"
                    data-testid="sat-tax-month"
                    [label]="'purchasing.satForm.taxMonth' | translate"
                    [control]="taxMonth"
                    [options]="taxMonthOptions"
                  />
                } @else if (isDuca()) {
                  <bba-select
                    class="duca"
                    data-testid="sat-duca"
                    [label]="'purchasing.satForm.duca' | translate"
                    [hint]="'purchasing.satForm.ducaHint' | translate"
                    [control]="ducaId"
                    [options]="ducaOptions()"
                  />
                } @else if (choices()?.months?.length) {
                  <bba-select
                    class="month"
                    data-testid="sat-month"
                    [label]="'purchasing.satForm.month' | translate"
                    [control]="monthControl"
                    [options]="monthOptions()"
                  />
                }
              </div>
              @if (monthNotOver()) {
                <bba-banner tone="warning" data-testid="month-not-over">{{ 'purchasing.satForm.monthNotOver' | translate }}</bba-banner>
              }
              @if (isDuca()) {
                @if (ducas().state === 'error') {
                  <bba-error-state [compact]="true" [error]="$any(ducas()).error" (retry)="loadDucas()" />
                } @else if (ducas().state === 'ready' && ducaOptions().length === 0) {
                  <p class="text-secondary note" data-testid="no-ducas">{{ 'purchasing.satForm.noDucas' | translate }}</p>
                } @else if (selectedDuca(); as picked) {
                  <p class="text-secondary note" data-testid="duca-total">
                    {{
                      'purchasing.satForm.ducaTotal'
                        | translate: { file: picked.fileNumber, total: money(picked.total), account: picked.account.code }
                    }}
                  </p>
                }
              }
              @if (isTax()) {
                <div class="form-row">
                  <bba-money-input
                    class="amount"
                    data-testid="sat-amount"
                    name="amount"
                    [label]="'purchasing.satForm.amount' | translate"
                    [control]="amount"
                  />
                  <bba-select
                    class="account"
                    data-testid="sat-account"
                    [label]="'purchasing.satForm.account' | translate"
                    [hint]="'purchasing.satForm.accountHint' | translate"
                    [control]="accountId"
                    [options]="accountOptions()"
                  />
                </div>
                @if (taxTypes().state === 'error') {
                  <bba-error-state [compact]="true" [error]="$any(taxTypes()).error" (retry)="loadTypes()" />
                }
              }
              <div class="form-row">
                <bba-select
                  class="bank"
                  data-testid="sat-bank"
                  [label]="'purchasing.sat.bankAccount' | translate"
                  [control]="bankAccountId"
                  [options]="bankOptions()"
                />
              </div>
              <div class="form-row">
                <bba-field
                  class="method"
                  data-testid="sat-method"
                  [label]="'purchasing.payment.method' | translate"
                  [control]="method"
                  name="method"
                />
                <bba-field
                  class="reference"
                  data-testid="sat-reference"
                  [label]="'purchasing.satForm.reference' | translate"
                  [hint]="'purchasing.satForm.referenceHint' | translate"
                  [control]="reference"
                  [maxLength]="referenceLength"
                  name="reference"
                />
                <bba-date-input
                  class="date"
                  data-testid="sat-date"
                  [label]="'purchasing.satForm.date' | translate"
                  [control]="paymentDate"
                  [min]="isTax() ? firstDate : isDuca() ? ducaMinDate() : minDate()"
                  [max]="today"
                  name="paymentDate"
                />
              </div>
              <bba-field
                data-testid="sat-notes"
                [label]="'purchasing.order.notes' | translate"
                [control]="notes"
                [multiline]="true"
                [rows]="2"
                [maxLength]="notesLength"
                name="notes"
              />
            </section>

            @if (isTax()) {
              <!-- UC-PAY-020 A1: another tax names no withholding. -->
            } @else if (isDuca()) {
              <!-- UC-PAY-020 A2: a DUCA's payment names its DUCA, no withholding. -->
            } @else if (choices()?.months?.length === 0) {
              <bba-empty-state
                icon="request_quote"
                data-testid="nothing-pending"
                [title]="'purchasing.satForm.nothingTitle' | translate"
                [body]="'purchasing.satForm.nothingBody' | translate"
              />
            } @else {
              @switch (withholdings().state) {
                @case ('idle') {
                  <p class="text-secondary note" data-testid="choose-month">{{ 'purchasing.satForm.chooseMonth' | translate }}</p>
                }
                @case ('loading') {
                  <bba-spinner [label]="'purchasing.satForm.loadingRows' | translate" />
                }
                @case ('error') {
                  <bba-error-state [compact]="true" [error]="$any(withholdings()).error" (retry)="loadRows()" />
                }
                @default {
                  <bba-table data-testid="sat-withholdings" [label]="'purchasing.satForm.rows' | translate">
                    <thead>
                      <tr>
                        <th scope="col">{{ 'purchasing.isr.date' | translate }}</th>
                        <th scope="col">{{ 'purchasing.isr.supplierColumn' | translate }}</th>
                        <th scope="col" class="hide-xs">{{ 'purchasing.isr.invoice' | translate }}</th>
                        <th scope="col" class="hide-xs">{{ 'purchasing.isr.payment' | translate }}</th>
                        <th scope="col" class="num">{{ 'purchasing.isr.amount' | translate }}</th>
                      </tr>
                    </thead>
                    <tbody>
                      @for (row of rows(); track row.id) {
                        <tr [attr.data-invoice]="row.invoice.number">
                          <td class="cell-nowrap">{{ date(row.withholdingDate) }}</td>
                          <th scope="row" class="supplier-cell">{{ row.supplier.legalName }}</th>
                          <td class="mono hide-xs">{{ row.invoice.number }}</td>
                          <td class="mono hide-xs">{{ row.paymentNumber ?? ('purchasing.isr.atApplication' | translate) }}</td>
                          <td class="num cell-nowrap">{{ money(row.amount) }}</td>
                        </tr>
                      }
                    </tbody>
                    <tfoot>
                      <tr class="totals">
                        <th scope="row" colspan="4">{{ 'purchasing.satForm.total' | translate: { count: month()?.count ?? 0 } }}</th>
                        <td class="num cell-nowrap" data-testid="form-total">Q {{ money(month()?.total ?? 0) }}</td>
                      </tr>
                    </tfoot>
                  </bba-table>
                  @if (truncated()) {
                    <p class="text-secondary note" data-testid="rows-truncated">
                      {{ 'purchasing.satForm.truncated' | translate: { shown: previewRows, count: month()?.count ?? 0 } }}
                    </p>
                  }
                }
              }
            }

            @if (failure(); as failed) {
              <div class="form-error" role="alert" data-testid="form-error">
                <span>{{ failed.key | translate: failed.params }}</span>
                @if (failed.link; as link) {
                  <a class="link" data-testid="failure-link" [routerLink]="link.route" [queryParams]="link.query" [state]="origin.from()">{{
                    link.label | translate
                  }}</a>
                }
              </div>
            }

            <div class="submit">
              <bba-reason data-testid="send-reason" [text]="blockReason()" />
              <bba-button
                variant="filled"
                type="submit"
                icon="send"
                data-testid="send-sat-payment"
                [label]="'purchasing.satForm.send' | translate"
                [loading]="saving()"
                [disabled]="saving() || (!isTax() && !isDuca() && !month())"
              />
            </div>
          </form>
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
    .header {
      display: flex;
      flex-direction: column;
      gap: var(--space-4);
    }
    .form-row {
      display: flex;
      flex-wrap: wrap;
      gap: var(--space-4);
    }
    .month,
    .bank,
    .kind,
    .tax-type,
    .duca,
    .account {
      flex: 1 1 16rem;
    }
    .amount {
      flex: 0 1 14rem;
    }
    .method {
      flex: 0 1 12rem;
    }
    .reference {
      flex: 1 1 14rem;
    }
    .date {
      flex: 0 0 10rem;
    }
    // A phone stacks the row (.form-row is a column there), where a flex basis would become a height.
    .form-row > * {
      @include bp.down(xs) {
        flex: 0 0 auto;
      }
    }
    .note {
      margin: 0;
    }
    .supplier-cell {
      font-weight: var(--font-weight-regular);
    }
    .totals th,
    .totals td {
      font-weight: var(--font-weight-semibold);
      background: var(--bg-sunken);
    }
    .form-error {
      display: flex;
      flex-wrap: wrap;
      gap: var(--space-2) var(--space-4);
    }
    .submit {
      display: flex;
      align-items: center;
      justify-content: flex-end;
    }
  `
})
export class SatPaymentFormPage implements OnInit {
  /** The month "Pagar a SAT" named (UC-PAY-020 step 1), `YYYY-MM`. */
  readonly mes = input<string | undefined>();
  /** The DUCA "Pagar a SAT" of an import file's page named (UC-PAY-020 A2): the kind opens on `DUCA` with it chosen. */
  readonly duca = input<string | undefined>();

  private readonly api = inject(PayApi);
  private readonly treasury = inject(TreApi);
  private readonly session = inject(SessionStore);
  private readonly router = inject(Router);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly toast = inject(ToastService);
  private readonly destroy = inject(DestroyRef);
  private readonly translate = inject(TranslateService);
  protected readonly origin = inject(OriginNav);
  /** UX-2: back to the page this one was opened from, else the list (read once: the page may rewrite its own query). */
  protected readonly backTo = this.origin.back({
    url: '/compras/pagos-sat',
    label: this.translate.instant('purchasing.sat.title') as string
  });

  protected readonly today = todayInGuatemala();
  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly withholdings = signal<Withholdings>({ state: 'idle' });
  /** UC-PAY-026: the tax types in force on the payment date with their accounts, read when "Otros impuestos" is chosen. */
  protected readonly taxTypes = signal<TaxTypes>({ state: 'loading' });
  /** UC-PAY-070: the live DUCAs no payment holds, read when "DUCA de importación" is chosen. */
  protected readonly ducas = signal<Ducas>({ state: 'loading' });
  protected readonly saving = signal(false);
  protected readonly failure = signal<{
    key: string;
    params: Record<string, unknown>;
    link?: { route: string[]; query: Record<string, string>; label: string };
  } | null>(null);
  private readonly key = new IdempotencyKey();
  /** The body the key was last sent with: another body is another intention, with a new key. */
  private sentBody: string | null = null;

  protected readonly kind = new FormControl<string | null>('ISR_RETENCIONES');
  protected readonly monthControl = new FormControl<string | null>(null);
  protected readonly taxType = new FormControl<string | null>(null);
  protected readonly taxMonth = new FormControl<string | null>(defaultTaxMonth(this.today));
  protected readonly amount = new FormControl<number | null>(null);
  protected readonly ducaId = new FormControl<string | null>(null);
  /** The account to debit: the type's own until the user picks another tax role's (BR-PAY-030). */
  protected readonly accountId = new FormControl<string | null>(null);
  protected readonly bankAccountId = new FormControl<string | null>(null, Validators.required);
  protected readonly method = new FormControl({ value: 'BancaSAT', disabled: true }, { nonNullable: true });
  protected readonly reference = new FormControl('', {
    nonNullable: true,
    validators: [
      Validators.maxLength(SAT_REFERENCE_LENGTH),
      (control) => (referenceTextFault(control.value ?? '') ? serverError('purchasing.satForm.referenceInvalid') : null)
    ]
  });
  protected readonly paymentDate = new FormControl(this.today, { nonNullable: true, validators: Validators.required });
  protected readonly notes = new FormControl('', { nonNullable: true, validators: Validators.maxLength(SAT_NOTES_LENGTH) });
  protected readonly form = new FormGroup({
    bankAccountId: this.bankAccountId,
    reference: this.reference,
    paymentDate: this.paymentDate,
    notes: this.notes
  });

  protected readonly referenceLength = SAT_REFERENCE_LENGTH;
  protected readonly notesLength = SAT_NOTES_LENGTH;
  protected readonly previewRows = SAT_PREVIEW_ROWS;
  protected readonly firstDate = FIRST_SAT_DATE;
  protected readonly taxMonthOptions = monthChoices(this.today);

  private readonly kindChanges = toSignal(this.kind.valueChanges.pipe(startWith(this.kind.value)));
  protected readonly isTax = computed(() => this.kindChanges() === 'IMPUESTO');
  protected readonly isDuca = computed(() => this.kindChanges() === 'DUCA');
  private readonly ducaChanges = toSignal(this.ducaId.valueChanges.pipe(startWith(null)));
  protected readonly ducaOptions = computed<SelectOption[]>(() => {
    const state = this.ducas();
    return state.state === 'ready'
      ? state.items.map((item) => ({ value: item.id, label: `${item.ducaNumber} · ${item.fileNumber} · ${formatMoney(item.total)}` }))
      : [];
  });
  protected readonly selectedDuca = computed(() => {
    this.ducaChanges();
    const state = this.ducas();
    return state.state === 'ready' ? (state.items.find((item) => item.id === this.ducaId.value) ?? null) : null;
  });
  protected readonly ducaMinDate = computed(() => this.selectedDuca()?.ducaDate ?? FIRST_SAT_DATE);
  protected readonly kindOptions = computed<SelectOption[]>(() =>
    SAT_KINDS.map((kind) => ({ value: kind, label: this.translate.instant(`purchasing.satKind.${kind}`) as string }))
  );
  private readonly taxItems = computed(() => {
    const state = this.taxTypes();
    return state.state === 'ready' ? state.items.filter((item) => item.kind === 'IMPUESTO') : [];
  });
  protected readonly taxTypeOptions = computed<SelectOption[]>(() =>
    this.taxItems().map((item) => ({
      value: item.taxType!,
      label: this.translate.instant(`purchasing.satTaxType.${item.taxType}`) as string,
      disabled: !item.account
    }))
  );
  /** The tax roles' accounts, each once (two roles may name the same account). */
  protected readonly accountOptions = computed<SelectOption[]>(() => {
    const seen = new Set<string>();
    const options: SelectOption[] = [];
    for (const item of this.taxItems()) {
      if (!item.account || seen.has(item.account.id)) continue;
      seen.add(item.account.id);
      options.push({ value: item.account.id, label: `${item.account.code} · ${item.account.name}` });
    }
    return options;
  });

  private readonly monthChanges = toSignal(this.monthControl.valueChanges.pipe(startWith(null)));

  protected readonly choices = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.choices : null;
  });

  /** The months with pending withholdings, with how many and how much (the summary of UC-PAY-016, whatever the filters). */
  protected readonly monthOptions = computed<SelectOption[]>(() =>
    (this.choices()?.months ?? []).map((item) => ({
      value: monthOf(item.month),
      label: `${monthText(monthOf(item.month))} · Q ${formatMoney(item.total)}`
    }))
  );
  protected readonly bankOptions = computed<SelectOption[]>(() =>
    (this.choices()?.banks ?? []).map((bank) => ({ value: bank.id, label: `${bank.name} · ${bank.bankName} ${bank.accountNumber}` }))
  );

  /** The chosen month with its total and count: what the API checks the body against (BR-PAY-027). */
  /** The chosen month is the current one, which has not ended: withholdings recorded later will go in another payment (GAP-TREASURY-05). */
  protected readonly monthNotOver = computed(() => {
    this.monthChanges();
    return !this.isTax() && !this.isDuca() && this.monthControl.value === monthOf(this.today);
  });
  /** Why "Enviar a aprobación" is not available yet: no month with pending withholdings chosen. */
  protected readonly blockReason = computed(() =>
    !this.isTax() && !this.isDuca() && !this.month() ? 'purchasing.satForm.blockedMonth' : null
  );
  protected readonly month = computed(() => {
    this.monthChanges();
    const value = this.monthControl.value;
    return this.choices()?.months.find((item) => monthOf(item.month) === value) ?? null;
  });
  protected readonly rows = computed(() => {
    const state = this.withholdings();
    return state.state === 'ready' ? state.rows : [];
  });
  protected readonly truncated = computed(() => (this.month()?.count ?? 0) > this.rows().length);
  protected readonly minDate = computed(() => minimumSatDate(this.rows().map((row) => row.withholdingDate)));

  ngOnInit(): void {
    this.monthControl.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe(() => {
      this.failure.set(null);
      void this.loadRows();
    });
    this.kind.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((kind) => {
      this.failure.set(null);
      if (kind === 'IMPUESTO') void this.loadTypes();
      if (kind === 'DUCA') void this.loadDucas();
    });
    // The types in force are the payment date's; the type's own account follows the type.
    this.paymentDate.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe(() => {
      if (this.isTax()) void this.loadTypes();
    });
    this.taxType.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((code) => {
      const own = this.taxItems().find((item) => item.taxType === code)?.account?.id ?? null;
      this.accountId.setValue(own);
    });
    void this.start();
  }

  /** Reads the months with pending withholdings and the paying bank accounts; the month asked for (or the oldest) is chosen. */
  protected async start(): Promise<void> {
    this.load.set({ state: 'loading' });
    try {
      const [list, banks] = await Promise.all([
        firstValueFrom(this.api.listIsrWithholdings({ query: { status: ['PENDIENTE_SAT'], size: 1 } })),
        this.payingBanks()
      ]);
      this.load.set({ state: 'ready', choices: { months: list.summary.months, banks } });
      if (banks.length > 0 && this.bankAccountId.value === null) this.bankAccountId.setValue(banks[0].id);
      const month = chosenMonth(monthFilterOf(this.mes()), list.summary.months);
      if (month) this.monthControl.setValue(month);
      else this.monthControl.setValue(null);
      // "Pagar a SAT" of a DUCA: the page opens on that kind with the DUCA chosen.
      if (this.duca() && this.kind.value !== 'DUCA') {
        this.kind.setValue('DUCA'); // its subscription reads the DUCAs
      }
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  /** Every active bank account in GTQ; none without `bank.read`, and the page then says there is none. */
  private async payingBanks(): Promise<BankAccountResponse[]> {
    if (!this.session.can('bank.read')) return [];
    const items: BankAccountResponse[] = [];
    for (let page = 1; ; page++) {
      const answer = await firstValueFrom(this.treasury.listBankAccounts({ query: { page, size: PAGE_SIZE, active: true } }));
      items.push(...answer.items.filter((account) => account.active && account.currency === 'GTQ'));
      if (!answer.page.hasNext) return items;
    }
  }

  /** UC-PAY-026: the tax types in force on the payment date; the first one with an account is chosen when none is. */
  protected async loadTypes(): Promise<void> {
    const date = this.paymentDate.value;
    this.taxTypes.set({ state: 'loading' });
    try {
      const answer = await firstValueFrom(this.api.listSatPaymentTypes({ query: { date } }));
      if (this.paymentDate.value !== date) return;
      this.taxTypes.set({ state: 'ready', items: answer.items });
      const current = answer.items.find((item) => item.kind === 'IMPUESTO' && item.taxType === this.taxType.value);
      if (!current) {
        this.taxType.setValue(answer.items.find((item) => item.kind === 'IMPUESTO' && item.account)?.taxType ?? null);
      }
    } catch (error) {
      if (this.paymentDate.value === date) this.taxTypes.set({ state: 'error', error: toApiError(error) });
    }
  }

  /** UC-PAY-070: the DUCAs a payment may pay; the one asked for, or the only one, is chosen when none is. */
  protected async loadDucas(): Promise<void> {
    this.ducas.set({ state: 'loading' });
    try {
      const answer = await firstValueFrom(this.api.listSatPayableDucas());
      this.ducas.set({ state: 'ready', items: answer.items });
      const asked = this.duca();
      const current = answer.items.find((item) => item.id === this.ducaId.value);
      if (!current) {
        this.ducaId.setValue(answer.items.find((item) => item.id === asked)?.id ?? (answer.items.length === 1 ? answer.items[0].id : null));
      }
    } catch (error) {
      this.ducas.set({ state: 'error', error: toApiError(error) });
    }
  }

  /** The month's pending withholdings, oldest first, at most one API page; the total and the count are the summary's. */
  protected async loadRows(): Promise<void> {
    const month = this.monthControl.value;
    if (!month) {
      this.withholdings.set({ state: 'idle' });
      return;
    }
    this.withholdings.set({ state: 'loading' });
    try {
      const answer = await firstValueFrom(
        this.api.listIsrWithholdings({
          query: { month, status: ['PENDIENTE_SAT'], sort: 'withholdingDate', page: 1, size: SAT_PREVIEW_ROWS }
        })
      );
      if (this.monthControl.value === month) this.withholdings.set({ state: 'ready', rows: answer.items });
    } catch (error) {
      if (this.monthControl.value === month) this.withholdings.set({ state: 'error', error: toApiError(error) });
    }
  }

  protected date(iso: string): string {
    return formatDate(iso);
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  /** "Enviar a aprobación": checks the form, asks (the payment goes to a finance manager), then prepares it. */
  protected async save(): Promise<void> {
    if (this.saving()) return;
    this.failure.set(null);
    for (const control of Object.values(this.form.controls)) control.updateValueAndValidity({ emitEvent: false });
    this.form.markAllAsTouched();
    if (this.isTax()) {
      await this.saveTax();
      return;
    }
    if (this.isDuca()) {
      await this.saveDuca();
      return;
    }
    const month = this.month();
    if (this.form.invalid || !month) {
      this.failure.set({ key: 'purchasing.form.invalid', params: {} });
      return;
    }
    if (this.paymentDate.value < this.minDate()) {
      this.paymentDate.setErrors(serverError('purchasing.satForm.dateBeforeWithholding', { date: formatDate(this.minDate()) }));
      this.failure.set({ key: 'purchasing.form.invalid', params: {} });
      return;
    }
    if (this.paymentDate.value < FIRST_SAT_DATE) {
      this.paymentDate.setErrors(serverError('purchasing.satForm.dateBeforeWithholding', { date: formatDate(FIRST_SAT_DATE) }));
      return;
    }
    const bank = this.choices()?.banks.find((item) => item.id === this.bankAccountId.value);
    this.saving.set(true);
    const confirmed = await firstValueFrom(
      this.confirm.confirm({
        title: 'purchasing.satForm.confirm.title',
        message: 'purchasing.satForm.confirm.message',
        warning: 'purchasing.satForm.confirm.warning',
        params: { month: monthText(monthOf(month.month)), total: formatMoney(month.total), count: month.count, bank: bank?.name ?? '' },
        confirmLabel: 'purchasing.satForm.confirm.confirm',
        icon: 'send'
      })
    );
    if (!confirmed) {
      this.saving.set(false);
      return;
    }
    const body = satBody({
      month: monthOf(month.month),
      bankAccountId: this.bankAccountId.value!,
      paymentDate: this.paymentDate.value,
      total: month.total,
      count: month.count,
      reference: this.reference.value,
      notes: this.notes.value
    });
    await this.send(JSON.stringify(body), body);
  }

  /** "Enviar a aprobación" for a DUCA (UC-PAY-020 A2): the DUCA required, the date not before its own, then asked, then prepared. */
  private async saveDuca(): Promise<void> {
    const picked = this.selectedDuca();
    this.ducaId.markAsTouched();
    if (!picked) this.ducaId.setErrors({ required: true });
    if (this.form.invalid || !picked) {
      this.failure.set({ key: 'purchasing.form.invalid', params: {} });
      return;
    }
    if (this.paymentDate.value < picked.ducaDate) {
      this.paymentDate.setErrors(serverError('purchasing.satForm.dateBeforeWithholding', { date: formatDate(picked.ducaDate) }));
      this.failure.set({ key: 'purchasing.form.invalid', params: {} });
      return;
    }
    const bank = this.choices()?.banks.find((item) => item.id === this.bankAccountId.value);
    this.saving.set(true);
    const confirmed = await firstValueFrom(
      this.confirm.confirm({
        title: 'purchasing.satForm.confirmDuca.title',
        message: 'purchasing.satForm.confirmDuca.message',
        warning: 'purchasing.satForm.confirmDuca.warning',
        params: { duca: picked.ducaNumber, file: picked.fileNumber, total: formatMoney(picked.total), bank: bank?.name ?? '' },
        confirmLabel: 'purchasing.satForm.confirm.confirm',
        icon: 'send'
      })
    );
    if (!confirmed) {
      this.saving.set(false);
      return;
    }
    const body = satDucaBody({
      ducaId: picked.id,
      bankAccountId: this.bankAccountId.value!,
      paymentDate: this.paymentDate.value,
      reference: this.reference.value,
      notes: this.notes.value
    });
    await this.send(JSON.stringify(body), body);
  }

  /** "Enviar a aprobación" for another tax (UC-PAY-020 A1): type, month and amount required, then asked, then prepared. */
  private async saveTax(): Promise<void> {
    const required = [this.taxType, this.taxMonth, this.amount];
    for (const control of required) {
      control.markAsTouched();
      if (control.value === null || control.value === '') control.setErrors({ required: true });
    }
    if (this.form.invalid || required.some((control) => control.invalid)) {
      this.failure.set({ key: 'purchasing.form.invalid', params: {} });
      return;
    }
    if (this.amount.value! <= 0) {
      this.amount.setErrors(serverError('purchasing.satForm.amountPositive'));
      this.failure.set({ key: 'purchasing.form.invalid', params: {} });
      return;
    }
    if (this.paymentDate.value < FIRST_SAT_DATE) {
      this.paymentDate.setErrors(serverError('purchasing.satForm.dateBeforeWithholding', { date: formatDate(FIRST_SAT_DATE) }));
      this.failure.set({ key: 'purchasing.form.invalid', params: {} });
      return;
    }
    if (this.taxMonth.value! > this.paymentDate.value.slice(0, 7)) {
      this.taxMonth.setErrors(serverError('purchasing.satForm.monthAfterPayment'));
      this.failure.set({ key: 'purchasing.form.invalid', params: {} });
      return;
    }
    const bank = this.choices()?.banks.find((item) => item.id === this.bankAccountId.value);
    const type = this.taxItems().find((item) => item.taxType === this.taxType.value);
    const own = type?.account?.id ?? null;
    this.saving.set(true);
    const confirmed = await firstValueFrom(
      this.confirm.confirm({
        title: 'purchasing.satForm.confirmTax.title',
        message: 'purchasing.satForm.confirmTax.message',
        warning: 'purchasing.satForm.confirmTax.warning',
        params: {
          type: this.translate.instant(`purchasing.satTaxType.${this.taxType.value}`) as string,
          month: monthText(this.taxMonth.value!),
          total: formatMoney(this.amount.value!),
          bank: bank?.name ?? ''
        },
        confirmLabel: 'purchasing.satForm.confirm.confirm',
        icon: 'send'
      })
    );
    if (!confirmed) {
      this.saving.set(false);
      return;
    }
    const body = satTaxBody({
      taxType: this.taxType.value!,
      month: this.taxMonth.value!,
      bankAccountId: this.bankAccountId.value!,
      paymentDate: this.paymentDate.value,
      amount: this.amount.value!,
      // The type's own account is not sent: the server resolves it, and a choice is audited as one (BR-PAY-030).
      accountId: this.accountId.value && this.accountId.value !== own ? this.accountId.value : null,
      reference: this.reference.value,
      notes: this.notes.value
    });
    await this.send(JSON.stringify(body), body);
  }

  /** Sends [body] with one key per body, then opens the payment, or says the refusal. */
  private async send(text: string, body: Parameters<PayApi['prepareSatPayment']>[1]): Promise<void> {
    if (this.sentBody !== null && this.sentBody !== text) this.key.renew();
    this.sentBody = text;
    try {
      const saved = await firstValueFrom(this.api.prepareSatPayment({ header: { 'Idempotency-Key': this.key.current() } }, body));
      this.key.renew();
      this.sentBody = null;
      this.toast.success('purchasing.satForm.done', { number: saved.number });
      void this.router.navigate(['/compras/pagos-sat', saved.id], carryOrigin(this.backTo));
    } catch (error) {
      await this.refused(toApiError(error));
    } finally {
      this.saving.set(false);
    }
  }

  /** A refused preparation: field errors under their fields; a month that changed is read again (UC-PAY-020 E4, E5). */
  private async refused(error: ApiError): Promise<void> {
    for (const item of error.fieldErrors) {
      const control =
        item.field === 'month'
          ? this.isTax()
            ? this.taxMonth
            : this.monthControl
          : ((
              { taxType: this.taxType, amount: this.amount, accountId: this.accountId, ducaId: this.ducaId } as Record<string, FormControl>
            )[item.field] ?? this.form.get(item.field));
      if (control) {
        control.setErrors(serverError(fieldErrorKey(item.code), item.params));
        control.markAsTouched();
      }
    }
    const params = { ...error.params } as Record<string, unknown>;
    switch (error.code) {
      case 'PAY_SAT_TOTAL_CHANGED':
      case 'PAY_SAT_NOTHING_PENDING': {
        // Reading the month again chooses it again, which clears a failure: it is said after.
        await this.start();
        this.failure.set({ key: errorKey(error.code), params });
        return;
      }
      case 'PAY_SAT_ACCOUNT_NOT_ALLOWED':
      case 'PAY_SYSTEM_ACCOUNT_MISSING':
      case 'PAY_SAT_TAX_TYPE_UNKNOWN':
        // A role or a type changed since the page read them: read them again, then say it.
        await this.loadTypes();
        this.failure.set({ key: errorKey(error.code), params });
        return;
      case 'PUR_DUCA_PAID':
      case 'PUR_DUCA_STATUS_INVALID':
        // The DUCA was paid or voided since the page read it: read them again, then say it.
        await this.loadDucas();
        this.failure.set({ key: errorKey(error.code), params });
        return;
      case 'PAY_SAT_REFERENCE_DUPLICATE':
        this.reference.setErrors(serverError('purchasing.satForm.referenceUsed'));
        this.reference.markAsTouched();
        this.failure.set(
          params['payment']
            ? {
                key: errorKey(error.code),
                params,
                link: {
                  route: ['/compras/pagos-sat'],
                  query: { q: String(params['payment']), estado: 'todos' },
                  label: 'purchasing.satForm.seePayment'
                }
              }
            : { key: 'purchasing.satForm.referenceUsedNow', params: {} }
        );
        return;
      default:
        this.failure.set({ key: errorKey(error.code), params });
    }
  }
}
