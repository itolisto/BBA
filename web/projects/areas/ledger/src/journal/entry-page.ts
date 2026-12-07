import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, inject, signal } from '@angular/core';
import { takeUntilDestroyed, toSignal } from '@angular/core/rxjs-interop';
import { FormArray, FormControl, FormGroup, ReactiveFormsModule } from '@angular/forms';
import { Router } from '@angular/router';
import type { AccountResponse } from '@bba/api';
import { CoaApi } from '@bba/api/coa';
import { DimApi } from '@bba/api/dim';
import { JrnApi } from '@bba/api/jrn';
import { type ApiError, IdempotencyKey, SessionStore, errorKey, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  type ComboOption,
  ComboboxComponent,
  DateInputComponent,
  ErrorStateComponent,
  FieldComponent,
  MoneyInputComponent,
  PageHeaderComponent,
  SpinnerComponent,
  ToastService,
  formatMoney,
  todayInGuatemala
} from '@bba/ui';
import { TranslatePipe } from '@ngx-translate/core';
import { firstValueFrom, startWith } from 'rxjs';
import { type DimensionOptions, NO_DIMENSIONS, loadDimensionOptions } from '@bba/widgets';
import { type DraftLine, type RequiredDimension, summarize } from './entry-math';

type Accounts =
  | { state: 'loading' }
  | { state: 'error'; error: ApiError }
  | { state: 'ready'; options: ComboOption[]; rules: ReadonlyMap<string, AccountRule>; dimensions: DimensionOptions };

/** What an account asks of its lines (BR-JRN-013) and gives them (BR-DIM-002): the required kinds and the active defaults. */
interface AccountRule {
  readonly requires: readonly RequiredDimension[];
  readonly defaults: Readonly<Partial<Record<RequiredDimension, string>>>;
}

const PAGE_SIZE = 200;
const MIN_ROWS = 2;
const MAX_LINES = 500;
const TEXT_LENGTH = 200;
/** The longest reference UC-JRN-001 accepts. */
const REFERENCE_LENGTH = 30;

function newRow() {
  return new FormGroup({
    accountId: new FormControl<string | null>(null),
    description: new FormControl('', { nonNullable: true }),
    debit: new FormControl<number | null>(null),
    credit: new FormControl<number | null>(null),
    costCenterId: new FormControl<string | null>(null),
    businessLineId: new FormControl<string | null>(null),
    projectId: new FormControl<string | null>(null)
  });
}

type Row = ReturnType<typeof newRow>;

function ruleOf(account: AccountResponse): AccountRule {
  const requires: RequiredDimension[] = [];
  if (account.requireCostCenter) requires.push('costCenterId');
  if (account.requireBusinessLine) requires.push('businessLineId');
  if (account.requireProject) requires.push('projectId');
  const defaults: Partial<Record<RequiredDimension, string>> = {};
  // Only an active default is prefilled (BR-DIM-002); one that became inactive is left for the user to choose.
  if (account.defaultCostCenter?.active) defaults.costCenterId = account.defaultCostCenter.id;
  if (account.defaultBusinessLine?.active) defaults.businessLineId = account.defaultBusinessLine.id;
  if (account.defaultProject?.active) defaults.projectId = account.defaultProject.id;
  return { requires, defaults };
}

/**
 * A manual journal entry (UC-JRN-001): the date, a concept, a reference, and the lines. The running totals and the difference are always on screen
 * and "Contabilizar" is enabled only when the entry can be sent; the API checks everything again. One `Idempotency-Key` belongs to the
 * entry on screen and survives retries; it is replaced after a success.
 */
@Component({
  selector: 'bba-entry-page',
  imports: [
    ReactiveFormsModule,
    PageHeaderComponent,
    ButtonComponent,
    FieldComponent,
    DateInputComponent,
    MoneyInputComponent,
    ComboboxComponent,
    BannerComponent,
    SpinnerComponent,
    ErrorStateComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './entry-page.html',
  styleUrl: './entry-page.scss'
})
export class EntryPage implements OnInit {
  private readonly coa = inject(CoaApi);
  private readonly dimensionsApi = inject(DimApi);
  protected readonly session = inject(SessionStore);
  private readonly journal = inject(JrnApi);
  private readonly router = inject(Router);
  private readonly toast = inject(ToastService);
  private readonly destroy = inject(DestroyRef);

  protected readonly accounts = signal<Accounts>({ state: 'loading' });
  protected readonly date = new FormControl(todayInGuatemala(), { nonNullable: true });
  protected readonly concept = new FormControl('', { nonNullable: true });
  protected readonly reference = new FormControl('', { nonNullable: true });
  /** The entry's branch, sent on each line (the prototype's "Sucursal / Agencia", once per entry). */
  protected readonly branch = new FormControl<string | null>(null);
  protected readonly rows = new FormArray<Row>([]);
  protected readonly form = new FormGroup({
    date: this.date,
    concept: this.concept,
    reference: this.reference,
    branch: this.branch,
    rows: this.rows
  });
  protected readonly posting = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);
  protected readonly posted = signal<{ id: string; number: string } | null>(null);
  private readonly key = new IdempotencyKey();

  private readonly changes = toSignal(this.rows.valueChanges.pipe(startWith(null)));
  private readonly dateChanges = toSignal(this.date.valueChanges.pipe(startWith(this.date.value)), { initialValue: this.date.value });

  protected readonly summary = computed(() => {
    this.changes();
    const lines: DraftLine[] = this.rows.controls.map((row) => row.getRawValue());
    const rules = this.rules();
    return summarize(lines, /^\d{4}-\d{2}-\d{2}$/.test(this.dateChanges()) && !this.date.errors, (id) => rules.get(id)?.requires ?? []);
  });

  /** The three pickers of each line, in the order of the prototype's columns (L9016). */
  protected readonly lineDimensions = [
    { field: 'costCenterId', kind: 'cost-centers', label: 'ledger.entry.costCenter' },
    { field: 'businessLineId', kind: 'business-lines', label: 'ledger.entry.businessLine' },
    { field: 'projectId', kind: 'projects', label: 'ledger.entry.project' }
  ] as const;

  protected formatMoney = formatMoney;
  protected readonly textLength = TEXT_LENGTH;
  protected readonly referenceLength = REFERENCE_LENGTH;

  constructor() {
    this.addRow();
    this.addRow();
  }

  ngOnInit(): void {
    void this.loadAccounts();
    // Dropping the failure when the user changes anything: it described the entry as it was.
    this.rows.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe(() => this.failure.set(null));
  }

  /** The whole chart (two pages today), narrowed in the browser to what a line can use (UC-JRN-001 steps 6 and 7; the API checks too). */
  protected async loadAccounts(): Promise<void> {
    this.accounts.set({ state: 'loading' });
    try {
      const options: ComboOption[] = [];
      const rules = new Map<string, AccountRule>();
      // The values for the pickers come with the accounts; a user who may not read them posts without them (UC-DIM-001 E1).
      const dimensions = this.session.can('dimension.read') ? loadDimensionOptions(this.dimensionsApi) : Promise.resolve(NO_DIMENSIONS);
      for (let page = 1; ; page++) {
        const answer = await firstValueFrom(this.coa.listAccounts({ query: { page, size: PAGE_SIZE } }));
        for (const account of answer.items) {
          if (account.role !== 'POSTING' || account.status !== 'ACTIVE') continue;
          options.push({ value: account.id, code: account.code, label: account.name });
          rules.set(account.id, ruleOf(account));
        }
        if (!answer.page.hasNext) break;
      }
      this.accounts.set({ state: 'ready', options, rules, dimensions: await dimensions });
    } catch (error) {
      this.accounts.set({ state: 'error', error: toApiError(error) });
    }
  }

  protected addRow(): void {
    if (this.rows.length >= MAX_LINES) return;
    const row = newRow();
    // Picking an account fills the line's empty dimensions with the account's active defaults (BR-DIM-002, UC-JRN-001 step 1).
    row.controls.accountId.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((id) => {
      const defaults = id ? this.rules().get(id)?.defaults : undefined;
      if (!defaults) return;
      for (const field of ['costCenterId', 'businessLineId', 'projectId'] as const) {
        const value = defaults[field];
        if (value && !row.controls[field].value) row.controls[field].setValue(value);
      }
    });
    this.rows.push(row);
  }

  private rules(): ReadonlyMap<string, AccountRule> {
    const accounts = this.accounts();
    return accounts.state === 'ready' ? accounts.rules : new Map();
  }

  /** The active values of a kind for the pickers. */
  protected dimensionOptions(kind: keyof DimensionOptions): readonly ComboOption[] {
    const accounts = this.accounts();
    return accounts.state === 'ready' ? accounts.dimensions[kind] : [];
  }

  /** Whether the account of [row] requires [field] (BR-JRN-013), so the screen marks it. */
  protected required(row: Row, field: RequiredDimension): boolean {
    const id = row.controls.accountId.value;
    return !!id && (this.rules().get(id)?.requires.includes(field) ?? false);
  }

  protected removeRow(index: number): void {
    if (this.rows.length > MIN_ROWS) this.rows.removeAt(index);
  }

  protected options(): ComboOption[] {
    const accounts = this.accounts();
    return accounts.state === 'ready' ? accounts.options : [];
  }

  protected problem(index: number): string | null {
    const problem = this.summary().problems.get(index);
    return problem ? `ledger.entry.problem.${problem}` : null;
  }

  protected async post(): Promise<void> {
    if (this.posting() || !this.summary().canPost) return;
    this.posting.set(true);
    this.failure.set(null);
    const concept = this.concept.value.trim();
    const reference = this.reference.value.trim();
    try {
      const entry = await firstValueFrom(
        this.journal.postJournalEntry(
          { header: { 'Idempotency-Key': this.key.current() } },
          {
            date: this.date.value,
            concept: concept === '' ? null : concept,
            reference: reference === '' ? null : reference,
            lines: this.rows.controls
              .map((row) => row.getRawValue())
              .filter((row) => row.accountId !== null || row.debit || row.credit)
              .map((row) => {
                const description = row.description.trim();
                return {
                  accountId: row.accountId as string,
                  description: description === '' ? null : description,
                  debit: row.debit ?? 0,
                  credit: row.credit ?? 0,
                  branchId: this.branch.value,
                  costCenterId: row.costCenterId,
                  businessLineId: row.businessLineId,
                  projectId: row.projectId
                };
              })
          }
        )
      );
      this.key.renew();
      this.posted.set({ id: entry.id, number: entry.number });
      this.toast.success('ledger.entry.posted', { number: entry.number });
    } catch (error) {
      const failure = toApiError(error);
      const dateError = failure.fieldErrors.find((item) => item.field === 'date');
      if (dateError) this.date.setErrors({ server: { key: `core.fieldErrors.${dateError.code}`, params: dateError.params } });
      this.failure.set({ key: errorKey(failure.code), params: failure.params as Record<string, unknown> });
      // A value made inactive while the entry was on screen: the pickers are read again (UC-JRN-001 E18).
      if (failure.code === 'JRN_LINE_DIMENSION_INACTIVE') void this.loadAccounts();
    } finally {
      this.posting.set(false);
    }
  }

  /** "Nueva partida": a clean form and a new key. */
  protected another(): void {
    this.posted.set(null);
    this.rows.clear();
    this.addRow();
    this.addRow();
    this.concept.reset('');
    this.reference.reset('');
    this.key.renew();
  }

  protected open(id: string): void {
    void this.router.navigate(['/contabilidad/partidas', id]);
  }

  protected list(): void {
    void this.router.navigate(['/contabilidad/partidas']);
  }
}
