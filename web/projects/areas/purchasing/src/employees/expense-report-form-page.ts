import { ChangeDetectionStrategy, Component, OnInit, computed, inject, input, signal } from '@angular/core';
import { FormArray, FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import type { EmployeeAdvanceResponse } from '@bba/api';
import { CoaApi } from '@bba/api/coa';
import { DimApi } from '@bba/api/dim';
import { InvApi } from '@bba/api/inv';
import { PayApi } from '@bba/api/pay';
import { type ApiError, IdempotencyKey, OriginNav, type PageOrigin, SessionStore, errorKey, fieldErrorKey, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  CardComponent,
  type ComboOption,
  ComboboxComponent,
  DateInputComponent,
  EmptyStateComponent,
  ErrorStateComponent,
  FieldComponent,
  MoneyInputComponent,
  PageHeaderComponent,
  SpinnerComponent,
  ToastService,
  formatDate,
  formatMoney,
  todayInGuatemala
} from '@bba/ui';
import { BudgetHintComponent, type HintInput, budgetHints } from '@bba/widgets';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { carryOrigin } from '../origin-carry';
import { firstValueFrom } from 'rxjs';
import { type DimensionChoices, loadDimensionChoices, loadPostingAccountChoices } from '../account-choices';
import {
  type DraftReceipt,
  EXPENSE_DESCRIPTION_LENGTH,
  EXPENSE_DOCUMENT_REF_LENGTH,
  EXPENSE_ISSUER_LENGTH,
  MAX_EXPENSE_AMOUNT,
  MAX_EXPENSE_LINES,
  balanceLeft,
  expenseReportBody,
  receiptComplete,
  receiptsTotal,
  reportMinDate
} from './expense-rules';

type Load =
  { state: 'loading' } | { state: 'missing' } | { state: 'error'; error: ApiError } | { state: 'ready'; advance: EmployeeAdvanceResponse };

const today = todayInGuatemala();

function receiptGroup() {
  return new FormGroup({
    description: new FormControl('', {
      nonNullable: true,
      validators: [Validators.required, Validators.maxLength(EXPENSE_DESCRIPTION_LENGTH)]
    }),
    documentRef: new FormControl('', {
      nonNullable: true,
      validators: [Validators.required, Validators.maxLength(EXPENSE_DOCUMENT_REF_LENGTH)]
    }),
    documentDate: new FormControl(today, { nonNullable: true, validators: [Validators.required] }),
    issuerName: new FormControl('', { nonNullable: true, validators: [Validators.maxLength(EXPENSE_ISSUER_LENGTH)] }),
    accountId: new FormControl<string | null>(null, { validators: [Validators.required] }),
    branchId: new FormControl<string | null>(null, { validators: [Validators.required] }),
    costCenterId: new FormControl<string | null>(null),
    businessLineId: new FormControl<string | null>(null),
    projectId: new FormControl<string | null>(null),
    amount: new FormControl<number | null>(null, {
      validators: [Validators.required, Validators.min(1), Validators.max(MAX_EXPENSE_AMOUNT)]
    })
  });
}

/**
 * "Nueva liquidación" (UC-PAY-043, `/compras/liquidaciones/nueva?anticipo=<id>`, reached from a paid employee advance's page): the
 * advance it settles, the report's date and the receipts, each with its document, account, branch and optional dimensions. The page
 * shows what the receipts leave of the advance's balance: the report is approved only when they spend it whole (BR-PAY-047), the
 * rest of an advance being settled by supplier invoices that apply it or by a refund first. Zero receipts are allowed (an advance
 * settled only by invoices and a refund).
 */
@Component({
  selector: 'bba-expense-report-form-page',
  imports: [
    RouterLink,
    ReactiveFormsModule,
    PageHeaderComponent,
    ButtonComponent,
    CardComponent,
    BannerComponent,
    ComboboxComponent,
    DateInputComponent,
    EmptyStateComponent,
    FieldComponent,
    MoneyInputComponent,
    SpinnerComponent,
    ErrorStateComponent,
    BudgetHintComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-page-header
      [back]="backLink()"
      [title]="'purchasing.expenseReportForm.title' | translate"
      [subtitle]="'purchasing.expenseReportForm.subtitle' | translate"
    />

    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'purchasing.expenseReportForm.loading' | translate" />
      }
      @case ('missing') {
        <bba-empty-state
          icon="receipt_long"
          [title]="'purchasing.expenseReportForm.missingTitle' | translate"
          [body]="'purchasing.expenseReportForm.missingBody' | translate"
        >
          <a
            class="link"
            data-testid="missing-link"
            [routerLink]="['/compras/anticipos-empleados']"
            [queryParams]="{ estado: 'PAGADO' }"
            [state]="origin.from()"
            >{{ 'purchasing.missing.toAdvances' | translate }}</a
          >
        </bba-empty-state>
      }
      @case ('error') {
        <bba-error-state [error]="$any(load()).error" (retry)="start()" />
      }
      @default {
        @if (advance(); as a) {
          @if (a.status !== 'PAGADO') {
            <bba-banner tone="warning" data-testid="advance-not-paid">{{ 'purchasing.expenseReportForm.notPaid' | translate }}</bba-banner>
          }
          <form class="form-stack" [formGroup]="form" (ngSubmit)="save()" novalidate>
            <bba-card [heading]="'purchasing.expenseReportForm.advance' | translate">
              <dl class="facts" data-testid="advance-facts">
                <div>
                  <dt class="text-caption">{{ 'purchasing.expenseReport.employee' | translate }}</dt>
                  <dd>{{ a.employee.code }} {{ a.employee.name }}</dd>
                </div>
                <div>
                  <dt class="text-caption">{{ 'purchasing.expenseReport.advance' | translate }}</dt>
                  <dd class="mono">{{ a.number }} · {{ date(a.advanceDate) }}</dd>
                </div>
                <div>
                  <dt class="text-caption">{{ 'purchasing.expenseReport.advanceAmount' | translate }}</dt>
                  <dd class="amount">Q {{ money(a.amount) }}</dd>
                </div>
                <div>
                  <dt class="text-caption">{{ 'purchasing.expenseReport.advanceBalance' | translate }}</dt>
                  <dd class="amount" data-testid="advance-balance">Q {{ money(a.balance) }}</dd>
                </div>
              </dl>
              <bba-date-input
                data-testid="report-date"
                [label]="'purchasing.expenseReport.date' | translate"
                [control]="form.controls.reportDate"
                [min]="minDate()"
                [max]="today"
                name="reportDate"
              />
            </bba-card>

            @for (receipt of receipts.controls; track receipt; let i = $index) {
              <bba-card [heading]="'purchasing.expenseReportForm.receipt' | translate: { n: i + 1 }">
                <div class="receipt" [formGroup]="receipt" [attr.data-testid]="'receipt-' + i">
                  <bba-field
                    data-testid="receipt-description"
                    [label]="'purchasing.expenseReport.description' | translate"
                    [control]="receipt.controls.description"
                    [maxLength]="descriptionLength"
                    name="description"
                  />
                  <div class="pair">
                    <bba-field
                      data-testid="receipt-document-ref"
                      [label]="'purchasing.expenseReport.documentRef' | translate"
                      [control]="receipt.controls.documentRef"
                      [maxLength]="documentRefLength"
                      name="documentRef"
                    />
                    <bba-date-input
                      data-testid="receipt-document-date"
                      [label]="'purchasing.expenseReport.documentDate' | translate"
                      [control]="receipt.controls.documentDate"
                      [max]="today"
                      name="documentDate"
                    />
                  </div>
                  <bba-field
                    data-testid="receipt-issuer"
                    [label]="'purchasing.expenseReport.issuer' | translate"
                    [control]="receipt.controls.issuerName"
                    [maxLength]="issuerLength"
                    name="issuerName"
                  />
                  <bba-combobox
                    data-testid="receipt-account"
                    [label]="'purchasing.expenseReport.account' | translate"
                    [control]="receipt.controls.accountId"
                    [options]="accounts()"
                  />
                  <div class="pair">
                    <bba-combobox
                      data-testid="receipt-branch"
                      [label]="'purchasing.expenseReport.branch' | translate"
                      [control]="receipt.controls.branchId"
                      [options]="dimensions().branches"
                    />
                    <bba-money-input
                      data-testid="receipt-amount"
                      [label]="'purchasing.expenseReport.amount' | translate"
                      [control]="receipt.controls.amount"
                      name="amount"
                    />
                  </div>
                  <bba-budget-hint [hint]="hints().get(i)" />
                  <div class="trio">
                    <bba-combobox
                      [label]="'purchasing.expenseReport.costCenter' | translate"
                      [control]="receipt.controls.costCenterId"
                      [options]="dimensions().costCenters"
                    />
                    <bba-combobox
                      [label]="'purchasing.expenseReport.businessLine' | translate"
                      [control]="receipt.controls.businessLineId"
                      [options]="dimensions().businessLines"
                    />
                    <bba-combobox
                      [label]="'purchasing.expenseReport.project' | translate"
                      [control]="receipt.controls.projectId"
                      [options]="dimensions().projects"
                    />
                  </div>
                  <div class="row-actions">
                    <bba-button
                      variant="text"
                      tone="warn"
                      icon="close"
                      data-testid="remove-receipt"
                      [label]="'purchasing.expenseReportForm.remove' | translate"
                      (clicked)="removeReceipt(i)"
                    />
                  </div>
                </div>
              </bba-card>
            }

            <div class="row-actions">
              <bba-button
                variant="outlined"
                icon="add"
                data-testid="add-receipt"
                [disabled]="receipts.length >= maxLines"
                [label]="'purchasing.expenseReportForm.addReceipt' | translate"
                (clicked)="addReceipt()"
              />
            </div>

            <bba-card [heading]="'purchasing.expenseReportForm.summary' | translate">
              <dl class="facts" data-testid="summary">
                <div>
                  <dt class="text-caption">{{ 'purchasing.expenseReport.total' | translate }}</dt>
                  <dd class="amount" data-testid="summary-total">Q {{ money(total()) }}</dd>
                </div>
                <div>
                  <dt class="text-caption">{{ 'purchasing.expenseReportForm.left' | translate }}</dt>
                  <dd class="amount" data-testid="summary-left">Q {{ money(left()) }}</dd>
                </div>
              </dl>
              @if (left() > 0) {
                <bba-banner tone="info" data-testid="left-open">{{
                  'purchasing.expenseReportForm.leftOpen' | translate: { amount: money(left()) }
                }}</bba-banner>
              }
              @if (left() < 0) {
                <bba-banner tone="danger" data-testid="left-above">{{
                  'purchasing.expenseReportForm.leftAbove' | translate: { amount: money(-left()) }
                }}</bba-banner>
              }
            </bba-card>

            @if (failure(); as failure) {
              <bba-banner tone="danger" data-testid="expense-report-error">{{ failure.key | translate: failure.params }}</bba-banner>
            }
            <div class="row-actions">
              <bba-button
                variant="text"
                [label]="'purchasing.expenseReportForm.cancel' | translate"
                [disabled]="saving()"
                (clicked)="back()"
              />
              <bba-button
                type="submit"
                variant="filled"
                icon="send"
                data-testid="expense-report-save"
                [label]="'purchasing.expenseReportForm.save' | translate"
                [loading]="saving()"
                [disabled]="a.status !== 'PAGADO'"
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
    .form-stack,
    .receipt {
      display: flex;
      flex-direction: column;
      gap: var(--space-4);
    }
    .facts {
      display: grid;
      grid-template-columns: repeat(auto-fill, minmax(12rem, 1fr));
      gap: var(--space-3) var(--space-4);
      margin: 0 0 var(--space-4);
    }
    dd {
      margin: 0;
    }
    .amount {
      font-variant-numeric: tabular-nums;
      font-weight: var(--font-weight-semibold);
    }
    .pair,
    .trio {
      display: grid;
      gap: var(--space-3);
      grid-template-columns: 1fr 1fr;
      @include bp.down(xs) {
        grid-template-columns: 1fr;
      }
    }
    .trio {
      grid-template-columns: repeat(3, minmax(0, 1fr));
      @include bp.down(sm) {
        grid-template-columns: 1fr;
      }
    }
    .row-actions {
      display: flex;
      flex-wrap: wrap;
      justify-content: flex-end;
      gap: var(--space-2);
    }
  `
})
export class ExpenseReportFormPage implements OnInit {
  readonly anticipo = input<string | undefined>();

  private readonly api = inject(PayApi);
  private readonly coa = inject(CoaApi);
  private readonly inventory = inject(InvApi);
  private readonly dimensionsApi = inject(DimApi);
  private readonly session = inject(SessionStore);
  private readonly toast = inject(ToastService);
  private readonly router = inject(Router);
  private readonly translate = inject(TranslateService);
  protected readonly origin = inject(OriginNav);
  /** UX-2: back to the page this one was opened from, else the list (read once: the page may rewrite its own query). */
  protected readonly backTo = this.origin.back({
    url: '/compras/liquidaciones',
    label: this.translate.instant('purchasing.expenseReports.title') as string
  });
  /** The link back: where the form was opened from; on a direct link, the record it belongs to, else the list (UX-2). */
  protected readonly backLink = computed<PageOrigin>(() => {
    const id = this.anticipo();
    return this.backTo.fromOrigin || !id
      ? this.backTo
      : { url: '/compras/anticipos-empleados/' + id, label: this.translate.instant('purchasing.origin.employeeAdvance') as string };
  });
  private readonly key = new IdempotencyKey();

  protected readonly today = today;
  protected readonly maxLines = MAX_EXPENSE_LINES;
  protected readonly descriptionLength = EXPENSE_DESCRIPTION_LENGTH;
  protected readonly documentRefLength = EXPENSE_DOCUMENT_REF_LENGTH;
  protected readonly issuerLength = EXPENSE_ISSUER_LENGTH;
  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly accounts = signal<ComboOption[]>([]);
  protected readonly dimensions = signal<DimensionChoices>({ branches: [], costCenters: [], businessLines: [], projects: [] });
  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);
  protected readonly receipts = new FormArray<ReturnType<typeof receiptGroup>>([]);
  protected readonly form = new FormGroup({
    reportDate: new FormControl(today, { nonNullable: true, validators: [Validators.required] }),
    receipts: this.receipts
  });
  /** Bumped on every change of the receipts, so the summary follows what is typed. */
  private readonly changes = signal(0);

  protected readonly advance = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.advance : null;
  });
  protected readonly minDate = computed(() => {
    const a = this.advance();
    return a ? reportMinDate(a) : '2026-01-01';
  });
  private readonly drafts = computed<DraftReceipt[]>(() => {
    this.changes();
    return this.receipts.controls.map((group) => group.getRawValue());
  });
  /**
   * BR-REP-034 (UC-PAY-043 A1): each receipt's own cell (its account and dimensions, as posted) and amount in the report date's month.
   * The report is not saved yet, so it names no document.
   */
  private readonly hintInput = computed<HintInput | null>(() => {
    this.changes();
    return {
      date: this.form.controls.reportDate.value,
      lines: this.drafts().map((receipt) => ({
        amount: receipt.amount ?? null,
        cell: { accountId: receipt.accountId, costCenterId: receipt.costCenterId, businessLineId: receipt.businessLineId }
      }))
    };
  });
  protected readonly hints = budgetHints(() => this.hintInput());
  protected readonly total = computed(() => receiptsTotal(this.drafts()));
  protected readonly left = computed(() => balanceLeft(this.advance()?.balance ?? 0, this.drafts()));

  constructor() {
    this.receipts.valueChanges.subscribe(() => this.changes.update((n) => n + 1));
    this.form.controls.reportDate.valueChanges.subscribe(() => this.changes.update((n) => n + 1));
  }

  ngOnInit(): void {
    void this.start();
  }

  protected async start(): Promise<void> {
    const id = this.anticipo();
    if (!id) {
      this.load.set({ state: 'missing' });
      return;
    }
    this.load.set({ state: 'loading' });
    try {
      const [advance, accounts, dimensions] = await Promise.all([
        firstValueFrom(this.api.getEmployeeAdvance({ path: { id } })),
        this.session.can('account.read') ? loadPostingAccountChoices(this.coa) : Promise.resolve([]),
        loadDimensionChoices(this.inventory, this.dimensionsApi, (code) => this.session.can(code))
      ]);
      this.accounts.set(accounts);
      this.dimensions.set(dimensions);
      this.load.set({ state: 'ready', advance });
      if (this.receipts.length === 0) this.addReceipt();
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  protected addReceipt(): void {
    if (this.receipts.length < MAX_EXPENSE_LINES) {
      const group = receiptGroup();
      const branches = this.dimensions().branches;
      if (branches.length === 1) group.controls.branchId.setValue(branches[0].value);
      this.receipts.push(group);
    }
  }

  protected removeReceipt(index: number): void {
    this.receipts.removeAt(index);
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  protected date(iso: string): string {
    return formatDate(iso);
  }

  /** Cancelar: back to where the form was opened from (UX-2), as the header's link does. */
  protected back(): void {
    void this.router.navigateByUrl(this.backLink().url);
  }

  protected async save(): Promise<void> {
    if (this.saving()) return;
    const advance = this.advance();
    this.form.markAllAsTouched();
    if (!advance || this.form.invalid) return;
    const drafts = this.receipts.controls.map((group) => group.getRawValue());
    if (!drafts.every(receiptComplete)) return;
    this.saving.set(true);
    this.failure.set(null);
    try {
      const saved = await firstValueFrom(
        this.api.createExpenseReport(
          { header: { 'Idempotency-Key': this.key.current() } },
          expenseReportBody(advance.id, this.form.controls.reportDate.value, drafts)
        )
      );
      this.toast.success('purchasing.expenseReportForm.done', { number: saved.number });
      void this.router.navigate(['/compras/liquidaciones', saved.id], carryOrigin(this.backLink()));
    } catch (error) {
      const failure = toApiError(error);
      if (failure.status >= 400 && failure.status < 500 && failure.code !== 'IDEMPOTENCY_IN_PROGRESS') this.key.renew();
      if (failure.fieldErrors.length > 0) {
        const first = failure.fieldErrors[0];
        this.failure.set({ key: fieldErrorKey(first.code), params: first.params });
      } else {
        this.failure.set({ key: errorKey(failure.code), params: this.shaped(failure) });
      }
      this.saving.set(false);
    }
  }

  private shaped(failure: ApiError): Record<string, unknown> {
    const params = { ...failure.params } as Record<string, unknown>;
    for (const name of ['balance', 'total', 'amount', 'receipts']) {
      if (typeof params[name] === 'number') params[name] = formatMoney(params[name] as number);
    }
    return params;
  }
}
