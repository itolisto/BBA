import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, inject, signal } from '@angular/core';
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
import { Router } from '@angular/router';
import type { AccountResponse, CustomerResponse } from '@bba/api';
import { CliApi } from '@bba/api/cli';
import { CoaApi } from '@bba/api/coa';
import { DimApi } from '@bba/api/dim';
import { SalApi } from '@bba/api/sal';
import { type ApiError, IdempotencyKey, OriginNav, SessionStore, errorKey, fieldErrorKey, toApiError } from '@bba/core';
import {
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
  ReasonComponent,
  type SelectOption,
  SelectComponent,
  SpinnerComponent,
  ToastService,
  formatDate,
  formatMoney,
  todayInGuatemala
} from '@bba/ui';
import { NO_DIMENSIONS, type DimensionOptions, canLookUpDimensions, loadDimensionOptions } from '@bba/widgets';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom, startWith } from 'rxjs';
import {
  CUSTOMER_NOTE_KINDS,
  CUSTOMER_NOTE_REASON_LENGTH,
  type CustomerNoteKind,
  FIRST_NOTE_DATE,
  MAX_NOTE_AMOUNT,
  MAX_NOTE_DOCUMENTS,
  type OpenDocument,
  abonoSummary,
  minimumNoteDate,
  noteApplicationPath,
  noteRequestBody,
  rowOfApplication,
  sortDocuments,
  spreadOverDocuments
} from '../customer-note-rules';
import { loadAccounts, loadCustomers } from '../sales/sale-choices';
import { noteRefusalParams } from './note-errors';

const PAGE_SIZE = 200;
/** A posted cargo's balance is read one note at a time (the list leaves it out): at most this many are read, ten at once. */
const MAX_CARGOS = 100;

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready' };
type Documents = { state: 'idle' } | { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready' };

interface Failure {
  readonly key: string;
  readonly params: Record<string, unknown>;
}

const serverError = (key: string, params: Record<string, unknown> = {}): ValidationErrors => ({ server: { key, params } });

function newLine() {
  return new FormGroup({ amount: new FormControl<number | null>(null, [Validators.min(1)]) });
}

type Line = ReturnType<typeof newLine>;

/**
 * "Nueva nota" (UC-SAL-029, slice 15c; `/ventas/notas-de-cargo-y-abono/nueva`): a cargo raises what the customer owes (an interest, a
 * fee, a charge the invoices left out) against a counter account; an abono lowers it, and is applied to the customer's open
 * documents (credit sales and posted cargos, the oldest due date first, up to 50) each for up to its balance, the lines adding up to
 * the abono's amount (BR-SAL-036). The date is not before the documents it lowers; the branch is required, the other dimensions
 * only where the counter account asks for them. The note is requested with one `Idempotency-Key` per body and another person
 * approves it (UC-SAL-030). The fee of a returned cheque is requested from the receipt's page, not here (UC-SAL-029 A1).
 * The navy workspace of ADR-0024.
 */
@Component({
  selector: 'bba-customer-note-form-page',
  host: { class: 'navy-workspace' },
  imports: [
    ReactiveFormsModule,
    PageHeaderComponent,
    ButtonComponent,
    FieldComponent,
    DateInputComponent,
    MoneyInputComponent,
    ComboboxComponent,
    SelectComponent,
    SpinnerComponent,
    ErrorStateComponent,
    InfoTipComponent,
    ReasonComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-page-header
      [title]="'sales.customerNoteForm.title' | translate"
      [subtitle]="'sales.customerNoteForm.subtitle' | translate"
      [back]="back"
    />

    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'sales.customerNoteForm.loading' | translate" />
      }
      @case ('error') {
        <bba-error-state [error]="$any(load()).error" (retry)="start()" />
      }
      @default {
        <form class="form-stack" [formGroup]="group" (ngSubmit)="save()" novalidate>
          <section class="header" [attr.aria-label]="'sales.customerNoteForm.header' | translate">
            <div class="form-row">
              <bba-select
                class="kind"
                data-testid="note-kind"
                [label]="'sales.customerNoteForm.kind' | translate"
                [control]="kind"
                [options]="kindOptions"
                [hint]="'sales.customerNoteForm.hint.' + (kind.value ?? 'CARGO') | translate"
              />
              <bba-combobox
                class="customer"
                data-testid="note-customer"
                [label]="'sales.customerNoteForm.customer' | translate"
                [control]="customerId"
                [options]="customerOptions()"
              />
              <bba-date-input
                class="date"
                data-testid="note-date"
                [label]="'sales.customerNoteForm.date' | translate"
                [control]="noteDate"
                [min]="dateMin()"
                [max]="today"
                name="noteDate"
              />
            </div>
            <div class="form-row">
              <bba-money-input
                class="amount"
                data-testid="note-amount"
                [label]="'sales.customerNoteForm.amount' | translate"
                [control]="amount"
                name="amount"
              />
              <div class="account with-tip">
                <bba-combobox
                  data-testid="note-account"
                  [label]="'sales.customerNoteForm.account' | translate"
                  [control]="counterAccountId"
                  [options]="accountOptions()"
                />
                <bba-info-tip
                  [text]="'sales.customerNoteForm.accountHint.' + (kind.value ?? 'CARGO')"
                  [topic]="'sales.customerNoteForm.account' | translate"
                />
              </div>
            </div>
            <div class="form-row">
              <bba-select
                class="dimension"
                data-testid="note-branch"
                [label]="'sales.customerNoteForm.branch' | translate"
                [control]="branchId"
                [options]="dimensionSelect('branches')"
              />
              <bba-select
                class="dimension"
                data-testid="note-cost-center"
                [label]="'sales.customerNoteForm.costCenter' | translate"
                [control]="costCenterId"
                [options]="dimensionSelect('cost-centers')"
                [emptyLabel]="'sales.customerNoteForm.noDimension' | translate"
              />
              <bba-select
                class="dimension"
                data-testid="note-business-line"
                [label]="'sales.customerNoteForm.businessLine' | translate"
                [control]="businessLineId"
                [options]="dimensionSelect('business-lines')"
                [emptyLabel]="'sales.customerNoteForm.noDimension' | translate"
              />
              <bba-select
                class="dimension"
                data-testid="note-project"
                [label]="'sales.customerNoteForm.project' | translate"
                [control]="projectId"
                [options]="dimensionSelect('projects')"
                [emptyLabel]="'sales.customerNoteForm.noDimension' | translate"
              />
            </div>
            <div class="form-row">
              <bba-field
                class="reason"
                data-testid="note-reason"
                [label]="'sales.customerNoteForm.reason' | translate"
                [control]="reason"
                [multiline]="true"
                [maxLength]="reasonLength"
                name="reason"
              />
            </div>
          </section>

          @if (isAbono()) {
            <section class="documents" [attr.aria-label]="'sales.customerNoteForm.documents' | translate">
              <div class="documents-head">
                <h2 class="text-card-heading">{{ 'sales.customerNoteForm.documents' | translate }}</h2>
                @if (documents().length > 0) {
                  <div class="spread-row">
                    <bba-reason
                      data-testid="spread-blocked"
                      [text]="amount.value && amount.value > 0 ? null : 'sales.customerNoteForm.spreadNeedsAmount'"
                    />
                    <bba-button
                      variant="outlined"
                      size="sm"
                      icon="balance"
                      data-testid="spread"
                      [label]="'sales.customerNoteForm.spread' | translate"
                      [disabled]="!(amount.value && amount.value > 0)"
                      (clicked)="spread()"
                    />
                  </div>
                }
              </div>
              @switch (docs().state) {
                @case ('idle') {
                  <p class="text-secondary note" data-testid="choose-customer">{{ 'sales.customerNoteForm.chooseCustomer' | translate }}</p>
                }
                @case ('loading') {
                  <bba-spinner [label]="'sales.customerNoteForm.loadingDocuments' | translate" />
                }
                @case ('error') {
                  <bba-error-state [compact]="true" [error]="$any(docs()).error" (retry)="loadDocuments(customerId.value)" />
                }
                @default {
                  @if (documents().length === 0) {
                    <p class="text-secondary note" data-testid="no-documents">{{ 'sales.customerNoteForm.noDocuments' | translate }}</p>
                  } @else {
                    <div class="table-wrap">
                      <table class="data-table lines" data-testid="note-documents">
                        <caption class="sr-only">
                          {{
                            'sales.customerNoteForm.documents' | translate
                          }}
                        </caption>
                        <thead>
                          <tr>
                            <th scope="col" class="col-doc">{{ 'sales.customerNoteForm.document' | translate }}</th>
                            <th scope="col" class="col-date hide-xs">{{ 'sales.customerNoteForm.dueDate' | translate }}</th>
                            <th scope="col" class="num col-figure hide-xs">{{ 'sales.customerNoteForm.total' | translate }}</th>
                            <th scope="col" class="num col-figure">{{ 'sales.customerNoteForm.balance' | translate }}</th>
                            <th scope="col" class="col-amount">{{ 'sales.customerNoteForm.apply' | translate }}</th>
                          </tr>
                        </thead>
                        <tbody>
                          @for (row of lines.controls; track $index; let i = $index) {
                            @if (documents()[i]; as doc) {
                              <tr [attr.data-number]="doc.number" [attr.data-type]="doc.type">
                                <th scope="row" class="invoice">
                                  <span class="mono strong">{{ doc.number }}</span>
                                  <span class="caption text-secondary"
                                    >{{ label('documentType.' + doc.type, doc.type) }} · {{ date(doc.date) }}</span
                                  >
                                </th>
                                <td class="cell-nowrap figure hide-xs">{{ date(doc.dueDate) }}</td>
                                <td class="num figure hide-xs">{{ money(doc.total) }}</td>
                                <td class="num figure" data-testid="doc-balance">{{ money(doc.balance) }}</td>
                                <td>
                                  <bba-money-input
                                    data-testid="doc-amount"
                                    [label]="'sales.customerNoteForm.apply' | translate"
                                    [ariaLabel]="'sales.customerNoteForm.applyTo' | translate: { number: doc.number }"
                                    [control]="row.controls.amount"
                                  />
                                </td>
                              </tr>
                            }
                          }
                        </tbody>
                        <tfoot>
                          <tr class="totals">
                            <th scope="row" colspan="4">{{ 'sales.customerNoteForm.applied' | translate }}</th>
                            <td class="num cell-nowrap" data-testid="applied-total">Q {{ money(summary().applied) }}</td>
                          </tr>
                          <tr class="totals">
                            <th scope="row" colspan="4">{{ 'sales.customerNoteForm.unapplied' | translate }}</th>
                            <td class="num cell-nowrap" data-testid="unapplied-total">Q {{ money(summary().unapplied) }}</td>
                          </tr>
                        </tfoot>
                      </table>
                    </div>
                  }
                }
              }
            </section>
          }

          @if (failure(); as failed) {
            <div class="form-error" role="alert" data-testid="form-error">
              <span>{{ failed.key | translate: failed.params }}</span>
            </div>
          }

          <div class="submit">
            <bba-button
              variant="filled"
              type="submit"
              icon="send"
              data-testid="send-note"
              [label]="'sales.customerNoteForm.send' | translate"
              [loading]="saving()"
              [disabled]="saving()"
            />
          </div>
        </form>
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
      gap: var(--space-3);
    }
    .header .form-row {
      flex-wrap: wrap;
    }
    .header .kind {
      flex: 1 1 14rem;
    }
    .header .customer {
      flex: 2 1 22rem;
    }
    .header .date {
      flex: 0 0 11rem;
      @include bp.down(xs) {
        flex: 1 1 100%;
      }
    }
    .header .amount {
      flex: 1 1 12rem;
    }
    .header .account {
      flex: 3 1 22rem;
    }
    .with-tip {
      display: flex;
      align-items: flex-start;
      gap: var(--space-1);
    }
    .with-tip > bba-combobox {
      flex: 1 1 auto;
      min-width: 0;
    }
    .with-tip > bba-info-tip {
      margin-block-start: var(--space-2);
    }
    .spread-row {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: var(--space-2);
    }
    .header .dimension {
      flex: 1 1 12rem;
    }
    .header .reason {
      flex: 1 1 100%;
    }
    // A phone stacks the row (\`.form-row\` is a column there), where a flex basis would become a height.
    .header .form-row > * {
      @include bp.down(xs) {
        flex: 0 0 auto;
      }
    }
    .documents {
      display: flex;
      flex-direction: column;
      gap: var(--space-2);
    }
    .documents-head {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      justify-content: space-between;
      gap: var(--space-2);
    }
    .documents-head h2 {
      margin: 0;
    }
    .note {
      margin: 0;
    }
    .lines {
      table-layout: fixed;
      min-width: 44rem;
    }
    .lines td,
    .lines th {
      vertical-align: top;
    }
    .lines .col-doc {
      width: 30%;
    }
    .lines .col-date {
      width: 14%;
    }
    .lines .col-figure {
      width: 15%;
    }
    .lines .col-amount {
      width: 26%;
    }
    .lines thead th {
      white-space: normal;
    }
    .invoice {
      font-weight: var(--font-weight-regular);
    }
    .strong {
      font-weight: var(--font-weight-semibold);
    }
    .caption {
      display: block;
      font-size: var(--font-size-caption);
    }
    .figure {
      padding-top: var(--space-4);
      font-variant-numeric: tabular-nums;
      white-space: nowrap;
    }
    .totals th,
    .totals td {
      font-weight: var(--font-weight-semibold);
      background: var(--bg-sunken);
    }
    .totals th {
      text-align: right;
    }
    .form-error {
      display: flex;
      flex-wrap: wrap;
      gap: var(--space-2);
    }
    .submit {
      display: flex;
      justify-content: flex-end;
      flex-wrap: wrap;
      gap: var(--space-2);
    }
  `
})
export class CustomerNoteFormPage implements OnInit {
  private readonly api = inject(SalApi);
  private readonly customersApi = inject(CliApi);
  private readonly accountsApi = inject(CoaApi);
  private readonly dimensionsApi = inject(DimApi);
  private readonly session = inject(SessionStore);
  private readonly router = inject(Router);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  private readonly destroy = inject(DestroyRef);
  private readonly origin = inject(OriginNav);

  /** Where "Volver" goes (UX-2): the page that opened the form, else the list of notes. */
  protected readonly back = this.origin.back({
    url: '/ventas/notas-de-cargo-y-abono',
    label: this.translate.instant('sales.customerNotes.title') as string
  });

  protected readonly today = todayInGuatemala();
  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly docs = signal<Documents>({ state: 'idle' });
  protected readonly documents = signal<readonly OpenDocument[]>([]);
  protected readonly customers = signal<readonly CustomerResponse[]>([]);
  protected readonly accounts = signal<readonly AccountResponse[]>([]);
  protected readonly dimensions = signal<DimensionOptions>(NO_DIMENSIONS);
  protected readonly saving = signal(false);
  protected readonly failure = signal<Failure | null>(null);
  private readonly key = new IdempotencyKey();
  /** The body the key was last sent with: another body is another intention, with a new key. */
  private sentBody: string | null = null;
  /** Each sent application's row on the page, for the API's `applications[n]` and `params.line`. */
  private sentRows: number[] = [];
  private generation = 0;

  protected readonly kind = new FormControl<string | null>('CARGO', Validators.required);
  protected readonly customerId = new FormControl<string | null>(null, Validators.required);
  protected readonly noteDate = new FormControl(this.today, { nonNullable: true, validators: Validators.required });
  protected readonly amount = new FormControl<number | null>(null, [
    Validators.required,
    Validators.min(1),
    Validators.max(MAX_NOTE_AMOUNT)
  ]);
  protected readonly counterAccountId = new FormControl<string | null>(null, Validators.required);
  protected readonly branchId = new FormControl<string | null>(null, Validators.required);
  protected readonly costCenterId = new FormControl<string | null>(null);
  protected readonly businessLineId = new FormControl<string | null>(null);
  protected readonly projectId = new FormControl<string | null>(null);
  protected readonly reason = new FormControl('', {
    nonNullable: true,
    validators: [
      Validators.required,
      Validators.maxLength(CUSTOMER_NOTE_REASON_LENGTH),
      (c) => (c.value.trim() === '' ? { required: true } : null)
    ]
  });
  protected readonly lines = new FormArray<Line>([]);
  protected readonly group = new FormGroup({
    kind: this.kind,
    customerId: this.customerId,
    noteDate: this.noteDate,
    amount: this.amount,
    counterAccountId: this.counterAccountId,
    branchId: this.branchId,
    costCenterId: this.costCenterId,
    businessLineId: this.businessLineId,
    projectId: this.projectId,
    reason: this.reason,
    lines: this.lines
  });

  protected readonly reasonLength = CUSTOMER_NOTE_REASON_LENGTH;
  protected readonly kindOptions: SelectOption[] = CUSTOMER_NOTE_KINDS.map((value) => ({
    value,
    label: this.label(`customerNoteKind.${value}`, value)
  }));
  private readonly groupChanges = toSignal(this.group.valueChanges.pipe(startWith(null)));

  protected readonly isAbono = computed(() => {
    this.groupChanges();
    return this.kind.value === 'ABONO';
  });
  protected readonly customerOptions = computed<ComboOption[]>(() =>
    this.customers().map((customer) => ({ value: customer.id, code: customer.code, label: customer.legalName }))
  );
  /** The posting accounts in use; the API refuses the ones a note may not touch (a system role, a bank account). */
  protected readonly accountOptions = computed<ComboOption[]>(() =>
    this.accounts()
      .filter((account) => account.role === 'POSTING' && account.status === 'ACTIVE')
      .map((account) => ({ value: account.id, code: account.code, label: account.name }))
  );
  protected readonly summary = computed(() => {
    this.groupChanges();
    return abonoSummary(
      this.amount.value,
      this.lines.controls.map((row) => row.controls.amount.value)
    );
  });
  protected readonly dateMin = computed(() => {
    this.groupChanges();
    const chosen = this.documents().filter((_doc, index) => (this.lines.at(index)?.controls.amount.value ?? 0) > 0);
    return minimumNoteDate(chosen.map((doc) => doc.date));
  });

  ngOnInit(): void {
    this.customerId.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((id) => void this.loadDocuments(id));
    this.kind.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe(() => {
      this.failure.set(null);
      void this.loadDocuments(this.customerId.value);
    });
    void this.start();
  }

  protected async start(): Promise<void> {
    this.load.set({ state: 'loading' });
    try {
      const [customers, accounts, dimensions] = await Promise.all([
        this.session.can('customer.read') ? loadCustomers(this.customersApi, 'ACTIVO') : Promise.resolve([] as CustomerResponse[]),
        this.session.can('account.read') ? loadAccounts(this.accountsApi) : Promise.resolve([] as AccountResponse[]),
        canLookUpDimensions((code) => this.session.can(code)) ? loadDimensionOptions(this.dimensionsApi) : Promise.resolve(NO_DIMENSIONS)
      ]);
      this.customers.set(customers);
      this.accounts.set(accounts);
      this.dimensions.set(dimensions);
      this.load.set({ state: 'ready' });
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  protected dimensionSelect(kind: keyof DimensionOptions): SelectOption[] {
    return this.dimensions()[kind].map((option) => ({ value: option.value, label: `${option.code ?? ''} ${option.label}`.trim() }));
  }

  /**
   * The documents an abono may lower, oldest due date first: the customer's credit sales with a balance and its posted cargos with
   * one (the list leaves a cargo's balance out, so each is read; at most 100). A cargo needs `receipt.read`, as the note's page does.
   */
  protected async loadDocuments(customer: string | null): Promise<void> {
    const generation = ++this.generation;
    this.documents.set([]);
    this.lines.clear();
    if (this.kind.value !== 'ABONO' || !customer) {
      this.docs.set({ state: 'idle' });
      return;
    }
    this.docs.set({ state: 'loading' });
    try {
      const found: OpenDocument[] = [];
      for (let page = 1; ; page++) {
        const answer = await firstValueFrom(
          this.api.listSales({ query: { customerId: customer, open: true, sort: 'dueDate', page, size: PAGE_SIZE } })
        );
        for (const sale of answer.items) {
          if (sale.balance > 0)
            found.push({
              type: 'SALE',
              id: sale.id,
              number: sale.number,
              date: sale.saleDate,
              dueDate: sale.dueDate,
              total: sale.total,
              balance: sale.balance
            });
        }
        if (!answer.page.hasNext) break;
      }
      const cargos = (
        await firstValueFrom(
          this.api.listCustomerNotes({
            query: { customerId: customer, kind: 'CARGO', status: ['CONTABILIZADA'], sort: 'noteDate', page: 1, size: MAX_CARGOS }
          })
        )
      ).items;
      for (let start = 0; start < cargos.length; start += 10) {
        const read = await Promise.all(
          cargos.slice(start, start + 10).map((cargo) => firstValueFrom(this.api.getCustomerNote({ path: { id: cargo.id } })))
        );
        for (const cargo of read) {
          if ((cargo.balance ?? 0) > 0) {
            found.push({
              type: 'CUSTOMER_NOTE',
              id: cargo.id,
              number: cargo.number,
              date: cargo.noteDate,
              dueDate: cargo.dueDate ?? cargo.noteDate,
              total: cargo.amount,
              balance: cargo.balance ?? 0
            });
          }
        }
      }
      if (generation !== this.generation) return;
      const sorted = sortDocuments(found);
      this.documents.set(sorted);
      for (const _doc of sorted) this.lines.push(newLine());
      this.docs.set({ state: 'ready' });
    } catch (error) {
      if (generation === this.generation) this.docs.set({ state: 'error', error: toApiError(error) });
    }
  }

  /** The amount typed spread over the documents, oldest due date first (UC-SAL-029 main flow); the lines stay editable. */
  protected spread(): void {
    const documents = this.documents();
    const spread = spreadOverDocuments(this.amount.value, documents);
    if (spread === null) {
      this.failure.set({
        key: 'sales.customerNoteForm.cannotSpread',
        params: { open: formatMoney(documents.reduce((sum, doc) => sum + doc.balance, 0)) }
      });
      return;
    }
    this.failure.set(null);
    this.lines.controls.forEach((row, index) => row.controls.amount.setValue(spread[index] ?? null));
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  protected date(iso: string): string {
    return formatDate(iso);
  }

  /** "Solicitar nota": checks the page, asks, then requests it; another person approves it (UC-SAL-030). */
  protected async save(): Promise<void> {
    if (this.saving()) return;
    this.failure.set(null);
    this.group.markAllAsTouched();
    const abono = this.kind.value === 'ABONO';
    const header = [this.customerId, this.noteDate, this.amount, this.counterAccountId, this.branchId, this.reason];
    if (header.some((control) => control.invalid) || this.lines.controls.some((row) => row.invalid)) {
      this.failure.set({ key: 'sales.customerNoteForm.invalid', params: {} });
      return;
    }
    if (this.noteDate.value < FIRST_NOTE_DATE || this.noteDate.value > this.today) {
      this.noteDate.setErrors(
        serverError('sales.customerNoteForm.dateOutOfRange', { min: formatDate(FIRST_NOTE_DATE), max: formatDate(this.today) })
      );
      this.failure.set({ key: 'sales.customerNoteForm.invalid', params: {} });
      return;
    }
    const kind = this.kind.value as CustomerNoteKind;
    const documents = this.documents();
    const draft = documents.map((document, index) => ({ document, amount: this.lines.at(index).controls.amount.value }));
    const { body, rows } = noteRequestBody(
      {
        kind,
        customerId: this.customerId.value!,
        noteDate: this.noteDate.value,
        branchId: this.branchId.value!,
        costCenterId: this.costCenterId.value,
        businessLineId: this.businessLineId.value,
        projectId: this.projectId.value,
        amount: this.amount.value!,
        counterAccountId: this.counterAccountId.value!,
        reason: this.reason.value
      },
      draft
    );
    if (abono) {
      const summary = this.summary();
      if (rows.length === 0) {
        this.failure.set({ key: 'sales.customerNoteForm.noDocumentsChosen', params: {} });
        return;
      }
      if (rows.length > MAX_NOTE_DOCUMENTS) {
        this.failure.set({ key: 'sales.customerNoteForm.tooManyDocuments', params: { max: MAX_NOTE_DOCUMENTS } });
        return;
      }
      if (summary.unapplied !== 0) {
        this.failure.set({
          key: 'sales.customerNoteForm.notApplied',
          params: { applied: formatMoney(summary.applied), amount: formatMoney(this.amount.value!) }
        });
        return;
      }
      let problems = 0;
      draft.forEach((line, index) => {
        if (line.amount !== null && line.amount > line.document.balance) {
          const control = this.lines.at(index).controls.amount;
          control.setErrors(serverError('sales.customerNoteForm.aboveBalance', { available: formatMoney(line.document.balance) }));
          control.markAsTouched();
          problems++;
        }
      });
      if (problems > 0) {
        this.failure.set({ key: 'sales.customerNoteForm.invalid', params: {} });
        return;
      }
    }
    this.saving.set(true);
    const customer = this.customers().find((item) => item.id === this.customerId.value);
    const confirmed = await firstValueFrom(
      this.confirm.confirm({
        title: 'sales.customerNoteForm.confirm.title',
        message: abono ? 'sales.customerNoteForm.confirm.messageAbono' : 'sales.customerNoteForm.confirm.messageCargo',
        warning: 'sales.customerNoteForm.confirm.warning',
        params: { customer: customer?.legalName ?? '', amount: formatMoney(this.amount.value!), count: rows.length },
        confirmLabel: 'sales.customerNoteForm.confirm.confirm',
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
      const saved = await firstValueFrom(this.api.requestCustomerNote({ header: { 'Idempotency-Key': this.key.current() } }, body));
      this.key.renew();
      this.sentBody = null;
      this.toast.success('sales.customerNoteForm.done', { number: saved.number, amount: formatMoney(saved.amount) });
      void this.router.navigate(['/ventas/notas-de-cargo-y-abono', saved.id]);
    } catch (error) {
      await this.refused(toApiError(error));
    } finally {
      this.saving.set(false);
    }
  }

  /**
   * A refused request: the API's field errors under their fields and lines; a document that no longer holds its amount (its balance
   * moved meanwhile) is said on its line and the documents are read again.
   */
  private async refused(error: ApiError): Promise<void> {
    for (const item of error.fieldErrors) {
      const control = this.controlOf(item.field);
      if (control) {
        control.setErrors(serverError(fieldErrorKey(item.code), this.fieldParams(item.params)));
        control.markAsTouched();
      }
    }
    const params = noteRefusalParams(error, (key, raw) => this.label(key, raw));
    const row = rowOfApplication(this.sentRows, error.params['line']);
    if (row !== null && row < this.lines.length && /ABOVE|BALANCE|DOCUMENT/.test(error.code)) {
      const control = this.lines.at(row).controls.amount;
      control.setErrors(serverError(errorKey(error.code), params));
      control.markAsTouched();
    }
    this.failure.set({ key: errorKey(error.code), params });
    if (/BALANCE|DOCUMENT|ABOVE/.test(error.code)) await this.loadDocuments(this.customerId.value);
  }

  /** The control an API field error names (`reason`, `noteDate`, `applications[1].amount`); an application's index maps to its row. */
  private controlOf(path: string): AbstractControl | null {
    const { index, field } = noteApplicationPath(path);
    if (index === null) return field === 'applications' ? null : (this.group.get(field) ?? null);
    const row = this.sentRows[index];
    return row === undefined || row >= this.lines.length ? null : this.lines.at(row).controls.amount;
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
}
