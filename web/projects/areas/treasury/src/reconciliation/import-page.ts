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
import { MatIcon } from '@angular/material/icon';
import { Router, RouterLink } from '@angular/router';
import type { BankAccountResponse, BankStatementResponse, ImportLineRequest, ImportStatementRequest } from '@bba/api';
import { TreApi } from '@bba/api/tre';
import { IdempotencyKey, OriginNav, SessionStore, fieldErrorKey, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  CardComponent,
  DateInputComponent,
  ErrorStateComponent,
  FieldComponent,
  FileUploadComponent,
  MoneyInputComponent,
  PageHeaderComponent,
  type SelectOption,
  SelectComponent,
  SpinnerComponent,
  StatusTagComponent,
  SwitchComponent,
  TableComponent,
  ToastService,
  decodeBytes,
  detectDelimiter,
  formatCount,
  formatDate,
  formatMoney,
  parseCsv,
  requestBytes,
  sha256Hex,
  todayInGuatemala
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom, map, merge, startWith } from 'rxjs';
import {
  MAX_CLOSING_BALANCE,
  type Period,
  comparePeriods,
  defaultImportPeriod,
  idFilterOf,
  importablePeriods,
  monthEnd,
  monthStart,
  parseSignedMoney,
  reconciliationError
} from '../reconciliation-rules';
import {
  DATE_FORMATS,
  DESCRIPTION_LENGTH,
  FILE_NAME_LENGTH,
  LINE_REFERENCE_LENGTH,
  MAX_LINES,
  MAX_REQUEST_BYTES,
  MAX_SKIP_ROWS,
  type LineIssue,
  type Preview,
  type PreviewLine,
  type StatementFormat,
  applyFormat,
  columnsOf,
  formatComplete,
  formatRequest,
  guessFormat,
  importable,
  lineRequest,
  totalsOf
} from '../statement-csv';
import { loadAllBankAccounts, periodText } from './shared';

/** A preview line with what the server said about it (a line already imported, E5). */
type Shown = PreviewLine & { readonly duplicate: boolean };

const PREVIEW_PAGE = 100;
/** A bank's CSV of a month is a few hundred kilobytes; 5 MB holds far more than the 3 000 lines one import takes. */
const MAX_FILE_BYTES = 5 * 1024 * 1024;

/** An opening balance or a typed amount: a signed amount within its limit. */
function signedAmount(control: AbstractControl<string>): ValidationErrors | null {
  if (control.value.trim() === '') return null;
  const value = parseSignedMoney(control.value);
  return value !== null && Math.abs(value) <= MAX_CLOSING_BALANCE ? null : { server: { key: 'treasury.import.amountFormat', params: {} } };
}

/** A line typed by hand (UC-TRE-009 A1). */
function manualLine(date: string) {
  return new FormGroup({
    date: new FormControl(date, { nonNullable: true, validators: [Validators.required] }),
    description: new FormControl('', { nonNullable: true, validators: [Validators.maxLength(DESCRIPTION_LENGTH)] }),
    reference: new FormControl('', { nonNullable: true, validators: [Validators.maxLength(LINE_REFERENCE_LENGTH)] }),
    side: new FormControl<string | null>('CREDITO', { validators: [Validators.required] }),
    amount: new FormControl<number | null>(null, { validators: [Validators.required, Validators.min(1)] })
  });
}

/**
 * "Importar estado de cuenta" (UC-TRE-009), a page: the mapping and a preview of up to 3 000 lines are more than a dialog holds
 * (dialogs.md, "more than xl is a page"). The bank account (from the URL), the month (the one after the account's latest statement
 * by default), the opening balance on the account's first statement, and the source:
 *
 * - "Archivo CSV": the file is read in the browser (UTF-8 or Windows-1252, its separator found), mapped through the account's saved
 *   mapping or one proposed from the header's names (date, description, reference, debit and credit or one signed amount, running
 *   balance; date format, decimal separator, rows to skip, header row), and previewed: every line with its date, texts, amount in
 *   integer cents and balance, the lines that do not parse or fall outside the month marked and left out, the count and the total.
 * - "Digitar líneas": each line's date, description, reference, "Crédito" or "Débito" and amount.
 *
 * "Importar" sends the lines as JSON (one `Idempotency-Key` per request; the server saves the mapping as the account's). Lines the
 * account already holds (E5) are marked "Ya importada" and "Omitir las ya importadas e importar las demás" sends again with
 * `skipDuplicates`. More than 3 000 lines are refused here with the advice to split the file by dates: the server counts a line's
 * occurrence within one request (BR-TRE-010), so a file cut in several requests could take equal lines of one day as duplicates.
 */
@Component({
  selector: 'bba-import-page',
  imports: [
    RouterLink,
    ReactiveFormsModule,
    MatIcon,
    PageHeaderComponent,
    ButtonComponent,
    CardComponent,
    BannerComponent,
    SelectComponent,
    FieldComponent,
    SwitchComponent,
    DateInputComponent,
    MoneyInputComponent,
    FileUploadComponent,
    TableComponent,
    StatusTagComponent,
    SpinnerComponent,
    ErrorStateComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './import-page.html',
  styleUrl: './import-page.scss'
})
export class ImportPage implements OnInit {
  readonly cuenta = input<string | undefined>();
  readonly anio = input<string | undefined>();
  readonly mes = input<string | undefined>();

  private readonly api = inject(TreApi);
  private readonly translate = inject(TranslateService);
  private readonly toast = inject(ToastService);
  private readonly router = inject(Router);
  protected readonly origin = inject(OriginNav);
  /** "Volver a <where the person came from>", the reconciliation list on a direct link (UX-2). */
  protected readonly cameFrom = this.origin.back({
    url: '/tesoreria/conciliacion',
    label: this.translate.instant('treasury.statements.title') as string
  });
  private readonly destroy = inject(DestroyRef);
  private readonly session = inject(SessionStore);
  private key = new IdempotencyKey();

  private readonly today = todayInGuatemala();
  protected readonly canApprove = this.session.can('bank.approve');
  protected readonly maxLines = MAX_LINES;
  protected readonly maxFileBytes = MAX_FILE_BYTES;
  protected readonly loading = signal(true);
  protected readonly loadError = signal<ReturnType<typeof toApiError> | null>(null);
  protected readonly accounts = signal<BankAccountResponse[]>([]);
  protected readonly statements = signal<BankStatementResponse[] | null>(null);
  protected readonly periods = importablePeriods(this.today);

  protected readonly form = new FormGroup({
    account: new FormControl<string | null>(null, { validators: [Validators.required] }),
    period: new FormControl<string | null>(null, { validators: [Validators.required] }),
    source: new FormControl<string | null>('CSV', { validators: [Validators.required] }),
    opening: new FormControl('', { nonNullable: true, validators: [signedAmount] }),
    skipDuplicates: new FormControl(false, { nonNullable: true })
  });
  protected readonly mapping = new FormGroup({
    dateColumn: new FormControl<string | null>(null, { validators: [Validators.required] }),
    descriptionColumn: new FormControl<string | null>(null),
    referenceColumn: new FormControl<string | null>(null),
    amountMode: new FormControl<string | null>('SEPARATE', { validators: [Validators.required] }),
    debitColumn: new FormControl<string | null>(null),
    creditColumn: new FormControl<string | null>(null),
    amountColumn: new FormControl<string | null>(null),
    debitPositive: new FormControl(false, { nonNullable: true }),
    balanceColumn: new FormControl<string | null>(null),
    dateFormat: new FormControl<string | null>('DD/MM/YYYY', { validators: [Validators.required] }),
    decimalSeparator: new FormControl<string | null>('.', { validators: [Validators.required] }),
    skipRows: new FormControl<string | null>('0', { validators: [Validators.required] }),
    headerRow: new FormControl(true, { nonNullable: true })
  });
  protected readonly manual = new FormArray<ReturnType<typeof manualLine>>([]);

  /** The file read: its name, SHA-256 and rows; null until one is chosen. */
  protected readonly file = signal<{ name: string; sha256: string; rows: string[][] } | null>(null);
  protected readonly fileError = signal<string | null>(null);
  protected readonly duplicates = signal<ReadonlySet<number>>(new Set());
  protected readonly previewPage = signal(1);
  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);
  /** E5: lines the account already holds; "Omitir las ya importadas" sends again skipping them. */
  protected readonly duplicateCount = signal(0);

  private readonly value = toSignal(
    this.form.valueChanges.pipe(
      startWith(this.form.getRawValue()),
      map(() => this.form.getRawValue())
    ),
    {
      initialValue: this.form.getRawValue()
    }
  );
  private readonly mappingValue = toSignal(
    this.mapping.valueChanges.pipe(
      startWith(this.mapping.getRawValue()),
      map(() => this.mapping.getRawValue())
    ),
    { initialValue: this.mapping.getRawValue() }
  );
  private readonly manualValue = toSignal(
    this.manual.valueChanges.pipe(
      startWith(null),
      map(() => this.manual.getRawValue())
    ),
    {
      initialValue: this.manual.getRawValue()
    }
  );

  protected readonly account = computed(() => this.accounts().find((account) => account.id === this.value().account) ?? null);
  protected readonly period = computed<Period | null>(() => {
    const value = this.value().period;
    return value ? { year: Number(value.slice(0, 4)), month: Number(value.slice(5, 7)) } : null;
  });
  protected readonly accountOptions = computed<SelectOption[]>(() =>
    this.accounts()
      // E11: an inactive account that never had a movement takes no statement.
      .filter((account) => account.active || account.hasMovements)
      .map((account) => ({ value: account.id, label: `${account.name} · ${account.bankName}` }))
  );
  protected readonly periodOptions: SelectOption[] = this.periods.map((period) => ({
    value: this.periodValue(period),
    label: periodText(this.translate, period)
  }));
  protected readonly sourceOptions: SelectOption[] = [
    { value: 'CSV', label: this.t('import.sourceCsv') },
    { value: 'MANUAL', label: this.t('import.sourceManual') }
  ];
  protected readonly amountModes: SelectOption[] = [
    { value: 'SEPARATE', label: this.t('import.amountSeparate') },
    { value: 'SIGNED', label: this.t('import.amountSigned') }
  ];
  protected readonly dateFormats: SelectOption[] = DATE_FORMATS.map((value) => ({ value, label: value }));
  protected readonly separators: SelectOption[] = [
    { value: '.', label: this.t('import.separatorPoint') },
    { value: ',', label: this.t('import.separatorComma') }
  ];
  protected readonly skipOptions: SelectOption[] = Array.from({ length: 11 }, (_, i) => ({ value: String(i), label: String(i) }));
  protected readonly sideOptions: SelectOption[] = [
    { value: 'CREDITO', label: this.t('import.credit') },
    { value: 'DEBITO', label: this.t('import.debit') }
  ];

  /** The account's live statement of the month chosen, if any. */
  protected readonly existing = computed(() => {
    const period = this.period();
    return period ? (this.statements()?.find((s) => s.year === period.year && s.month === period.month) ?? null) : null;
  });
  /** The account's first statement: the bank's opening balance is asked (UC-TRE-009 step 1). */
  protected readonly first = computed(() => this.statements() !== null && this.statements()!.length === 0);
  /** E8, E7 said before sending: a month before the account's first statement, or one whose previous month is missing. */
  protected readonly monthProblem = computed<{ key: string; params: Record<string, unknown> } | null>(() => {
    const period = this.period();
    const statements = this.statements();
    if (!period || !statements || statements.length === 0) return null;
    if (this.existing()?.status === 'CERRADO') {
      return {
        key: this.canApprove ? 'treasury.import.closedApprover' : 'treasury.import.closed',
        params: { period: periodText(this.translate, period) }
      };
    }
    const earliest = [...statements].sort(comparePeriods)[0];
    if (comparePeriods(period, earliest) < 0)
      return { key: 'treasury.import.beforeFirst', params: { period: periodText(this.translate, earliest) } };
    return null;
  });

  protected readonly columns = computed(() => {
    const file = this.file();
    const value = this.mappingValue();
    return file ? columnsOf(file.rows, Number(value.skipRows ?? 0), value.headerRow, (n) => this.t('import.column', { n })) : [];
  });
  protected readonly columnOptions = computed<SelectOption[]>(() =>
    this.columns().map((name, i) => ({ value: String(i + 1), label: `${i + 1} · ${name}` }))
  );
  protected readonly format = computed<Partial<StatementFormat>>(() => {
    const value = this.mappingValue();
    const column = (text: string | null) => (text ? Number(text) : null);
    const signed = value.amountMode === 'SIGNED';
    return {
      dateColumn: column(value.dateColumn) ?? undefined,
      descriptionColumn: column(value.descriptionColumn),
      referenceColumn: column(value.referenceColumn),
      ...(signed
        ? { amountColumn: column(value.amountColumn), debitPositive: value.debitPositive }
        : { debitColumn: column(value.debitColumn), creditColumn: column(value.creditColumn) }),
      balanceColumn: column(value.balanceColumn),
      dateFormat: (value.dateFormat ?? undefined) as StatementFormat['dateFormat'],
      decimalSeparator: (value.decimalSeparator ?? undefined) as StatementFormat['decimalSeparator'],
      skipRows: Number(value.skipRows ?? 0),
      headerRow: value.headerRow
    };
  });
  protected readonly formatReady = computed(() => formatComplete(this.format()));

  protected readonly preview = computed<Preview | null>(() => {
    const file = this.file();
    const period = this.period();
    const format = this.format();
    if (!file || !period || !formatComplete(format)) return null;
    return applyFormat(file.rows, format, period.year, period.month, (n) => this.t('import.column', { n }));
  });
  protected readonly shown = computed<Shown[]>(() => {
    const preview = this.preview();
    if (!preview) return [];
    const sent = importable(preview.lines);
    const duplicates = this.duplicates();
    const duplicateRows = new Set([...duplicates].map((index) => sent[index]?.row));
    return preview.lines.map((line) => ({ ...line, duplicate: duplicateRows.has(line.row) }));
  });
  protected readonly previewRows = computed(() => {
    const start = (this.previewPage() - 1) * PREVIEW_PAGE;
    return this.shown().slice(start, start + PREVIEW_PAGE);
  });
  protected readonly previewHasNext = computed(() => this.previewPage() * PREVIEW_PAGE < this.shown().length);

  /** The lines that go to the API, from the file or typed, and their count and total. */
  protected readonly lines = computed<ImportLineRequest[]>(() => {
    if (this.value().source === 'MANUAL') {
      this.manualValue();
      return this.manual.controls
        .filter((line) => line.valid)
        .map((line) => {
          const value = line.getRawValue();
          return lineRequest({
            date: value.date,
            description: value.description.trim(),
            reference: value.reference.trim(),
            amount: value.side === 'DEBITO' ? -value.amount! : value.amount!,
            balance: null
          });
        });
    }
    const preview = this.preview();
    return preview ? importable(preview.lines).map(lineRequest) : [];
  });
  protected readonly totals = computed(() => totalsOf(this.lines()));
  protected readonly marked = computed(
    () => (this.preview()?.lines.length ?? 0) - (this.preview() ? importable(this.preview()!.lines).length : 0)
  );
  protected readonly tooMany = computed(() => this.lines().length > MAX_LINES);
  /** Within the line cap but above the body the API takes (long, accented descriptions): split as for too many lines. */
  protected readonly tooLarge = computed(() => !this.tooMany() && requestBytes(this.lines()) > MAX_REQUEST_BYTES);

  ngOnInit(): void {
    const { account, period, source } = this.form.controls;
    account.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((id) => {
      void this.router.navigate([], { queryParams: { cuenta: id }, queryParamsHandling: 'merge', replaceUrl: true });
      void this.loadStatements(id, null);
    });
    merge(period.valueChanges, source.valueChanges)
      .pipe(takeUntilDestroyed(this.destroy))
      .subscribe(() => {
        this.duplicates.set(new Set());
        this.duplicateCount.set(0);
        this.failure.set(null);
        this.previewPage.set(1);
      });
    period.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe(() => this.resetManualDates());
    this.mapping.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe(() => {
      this.duplicates.set(new Set());
      this.duplicateCount.set(0);
      this.previewPage.set(1);
    });
    this.manual.push(manualLine(this.today));
    void this.loadAccounts();
  }

  protected periodValue(period: Period): string {
    return `${period.year}-${String(period.month).padStart(2, '0')}`;
  }

  protected money(cents: number | null | undefined): string {
    return cents === null || cents === undefined ? '—' : formatMoney(cents);
  }

  protected count(value: number): string {
    return formatCount(value);
  }

  protected date(iso: string | null): string {
    return iso ? formatDate(iso) : '—';
  }

  protected issueLabel(issue: LineIssue): string {
    return this.t(`import.issue.${issue}`);
  }

  protected monthMin(): string | null {
    const period = this.period();
    return period ? monthStart(period) : null;
  }

  protected monthMax(): string | null {
    const period = this.period();
    if (!period) return null;
    const end = monthEnd(period);
    return end < this.today ? end : this.today;
  }

  protected addLine(): void {
    const period = this.period();
    const date = period && this.periodValue(period) !== this.today.slice(0, 7) ? monthStart(period) : this.today;
    this.manual.push(manualLine(date));
  }

  protected removeLine(index: number): void {
    if (this.manual.length > 1) this.manual.removeAt(index);
  }

  private resetManualDates(): void {
    const period = this.period();
    if (!period) return;
    const date = this.periodValue(period) === this.today.slice(0, 7) ? this.today : monthStart(period);
    for (const line of this.manual.controls)
      if (!line.controls.date.value.startsWith(this.periodValue(period))) line.controls.date.setValue(date);
  }

  protected previewGo(page: number): void {
    this.previewPage.set(page);
  }

  protected cancel(): void {
    if (this.cameFrom.fromOrigin) {
      void this.router.navigateByUrl(this.cameFrom.url);
      return;
    }
    const id = this.form.controls.account.value;
    void this.router.navigate(['/tesoreria/conciliacion'], { queryParams: id ? { cuenta: id } : {} });
  }

  /** The file read in the browser: decoded, split by its separator, hashed; a mapping proposed when the account has none. */
  protected async fileChosen(file: File): Promise<void> {
    this.fileError.set(null);
    this.duplicates.set(new Set());
    this.duplicateCount.set(0);
    try {
      const bytes = new Uint8Array(await file.arrayBuffer());
      const text = decodeBytes(bytes);
      const rows = parseCsv(text, detectDelimiter(text));
      if (rows.length === 0) {
        this.fileError.set('treasury.import.emptyFile');
        this.file.set(null);
        return;
      }
      const sha256 = await sha256Hex(bytes);
      this.file.set({ name: file.name.slice(0, FILE_NAME_LENGTH), sha256, rows });
      const id = this.form.controls.account.value;
      if (!this.accounts().find((account) => account.id === id)?.statementFormat) this.proposeMapping(rows);
    } catch {
      this.fileError.set('treasury.import.unreadable');
      this.file.set(null);
    }
  }

  /** A mapping from the header's names, the first row taken as the header when it has no date in the first column. */
  private proposeMapping(rows: string[][]): void {
    const skip = Number(this.mapping.controls.skipRows.value ?? 0);
    const header = rows[skip] ?? [];
    const guess = guessFormat(header);
    const text = (value: number | null | undefined) => (value ? String(value) : null);
    this.mapping.patchValue({
      headerRow: Object.keys(guess).length > 0,
      dateColumn: text(guess.dateColumn),
      descriptionColumn: text(guess.descriptionColumn),
      referenceColumn: text(guess.referenceColumn),
      amountMode: guess.amountColumn ? 'SIGNED' : 'SEPARATE',
      debitColumn: text(guess.debitColumn),
      creditColumn: text(guess.creditColumn),
      amountColumn: text(guess.amountColumn),
      balanceColumn: text(guess.balanceColumn)
    });
  }

  /** The account's saved mapping (UC-TRE-002 `statementFormat`), the next import's starting point. */
  private applySavedMapping(account: BankAccountResponse | null): void {
    const saved = account?.statementFormat;
    if (!saved) return;
    const text = (value: number | null | undefined) => (value ? String(value) : null);
    this.mapping.patchValue({
      dateColumn: text(saved.dateColumn),
      descriptionColumn: text(saved.descriptionColumn),
      referenceColumn: text(saved.referenceColumn),
      amountMode: saved.amountColumn ? 'SIGNED' : 'SEPARATE',
      debitColumn: text(saved.debitColumn),
      creditColumn: text(saved.creditColumn),
      amountColumn: text(saved.amountColumn),
      debitPositive: !!saved.debitPositive,
      balanceColumn: text(saved.balanceColumn),
      dateFormat: saved.dateFormat,
      decimalSeparator: saved.decimalSeparator,
      skipRows: String(Math.min(saved.skipRows ?? 0, MAX_SKIP_ROWS)),
      headerRow: !!saved.headerRow
    });
  }

  protected retryLoad(): void {
    void this.loadAccounts();
  }

  private async loadAccounts(): Promise<void> {
    this.loading.set(true);
    this.loadError.set(null);
    try {
      this.accounts.set(await loadAllBankAccounts(this.api));
      const wanted = idFilterOf(this.cuenta());
      const id = wanted && this.accountOptions().some((option) => option.value === wanted) ? wanted : null;
      this.form.controls.account.setValue(id, { emitEvent: false });
      // The computed reads of the form see the account at once; the account's own subscription (the URL) is not needed here.
      this.form.updateValueAndValidity();
      if (id) await this.loadStatements(id, this.urlPeriod());
    } catch (error) {
      this.loadError.set(toApiError(error));
    } finally {
      this.loading.set(false);
    }
  }

  private urlPeriod(): Period | null {
    const year = Number(this.anio());
    const month = Number(this.mes());
    if (!Number.isInteger(year) || !Number.isInteger(month) || month < 1 || month > 12) return null;
    const period = { year, month };
    return this.periods.some((p) => comparePeriods(p, period) === 0) ? period : null;
  }

  /** The account's live statements (UC-TRE-010), for its first statement, its months and the default month. */
  private async loadStatements(id: string | null, wanted: Period | null): Promise<void> {
    this.statements.set(null);
    this.applySavedMapping(this.accounts().find((account) => account.id === id) ?? null);
    if (!id) return;
    try {
      const answer = await firstValueFrom(this.api.listBankStatements({ query: { bankAccountId: id, size: 200 } }));
      if (this.form.controls.account.value !== id) return;
      this.statements.set(answer.items);
      const latest = answer.items.length > 0 ? [...answer.items].sort((a, b) => comparePeriods(b, a))[0] : null;
      this.form.controls.period.setValue(this.periodValue(wanted ?? defaultImportPeriod(latest, this.today)));
    } catch {
      this.statements.set([]);
    }
  }

  /** "Omitir las ya importadas e importar las demás" (A3): the same lines with `skipDuplicates`, another request. */
  protected async skipAndImport(): Promise<void> {
    this.form.controls.skipDuplicates.setValue(true);
    await this.save();
  }

  /**
   * "Sin movimientos" (A5, BR-TRE-009 as revised in slice 13b): the month typed in with no line, the bank showing nothing; the typed
   * rows on screen are not sent. Only a typed statement may be empty, never one from a file.
   */
  protected async saveEmpty(): Promise<void> {
    await this.save(true);
  }

  protected async save(empty = false): Promise<void> {
    if (this.saving()) return;
    this.form.markAllAsTouched();
    if (!empty) this.manual.markAllAsTouched();
    const value = this.form.getRawValue();
    const account = this.account();
    const period = this.period();
    if (!account || !period || this.form.invalid || this.monthProblem()) return;
    if (!empty && (this.tooMany() || this.tooLarge())) return;
    const csv = !empty && value.source === 'CSV';
    if (csv && (!this.file() || !this.formatReady())) return;
    if (!csv && !empty && this.manual.invalid) return;
    const lines = empty ? [] : this.lines();
    if (!empty && lines.length === 0) {
      this.failure.set({ key: 'treasury.import.noLines', params: {} });
      return;
    }
    const opening = value.opening.trim() === '' ? null : parseSignedMoney(value.opening);
    if (this.first() && opening === null) {
      this.form.controls.opening.setErrors({ server: { key: 'treasury.import.openingRequired', params: {} } });
      this.form.controls.opening.markAsTouched();
      return;
    }
    const file = this.file();
    const body: ImportStatementRequest = {
      year: period.year,
      month: period.month,
      source: csv ? 'CSV' : 'MANUAL',
      ...(csv && file ? { fileName: file.name, fileSha256: file.sha256, format: formatRequest(this.format() as StatementFormat) } : {}),
      ...(this.first() && opening !== null ? { openingBalance: opening } : {}),
      ...(value.skipDuplicates ? { skipDuplicates: true } : {}),
      lines
    };
    this.saving.set(true);
    this.failure.set(null);
    try {
      const answer = await firstValueFrom(
        this.api.importBankStatement({ path: { id: account.id }, header: { 'Idempotency-Key': this.key.current() } }, body)
      );
      const imported = answer.import?.imported ?? lines.length;
      const skipped = answer.import?.skipped.length ?? 0;
      this.toast.success(empty ? 'treasury.import.doneEmpty' : skipped > 0 ? 'treasury.import.doneSkipped' : 'treasury.import.done', {
        count: imported,
        skipped,
        period: periodText(this.translate, period)
      });
      void this.router.navigate(['/tesoreria/conciliacion', answer.id]);
    } catch (error) {
      const failure = toApiError(error);
      // A refused request stored nothing; the next one is another request (A3: a new key).
      this.key = new IdempotencyKey();
      if (failure.code === 'TRE_STATEMENT_LINE_DUPLICATE') {
        const indexes = Array.isArray(failure.params['indexes']) ? (failure.params['indexes'] as number[]) : [];
        if (csv) this.duplicates.set(new Set(indexes));
        this.duplicateCount.set(Number(failure.params['count'] ?? indexes.length));
      } else if (failure.fieldErrors.length > 0) {
        const first = failure.fieldErrors[0];
        if (first.field === 'openingBalance')
          this.form.controls.opening.setErrors({ server: { key: fieldErrorKey(first.code), params: first.params } });
        this.failure.set({
          key: 'treasury.import.fieldError',
          params: { field: first.field, error: this.translate.instant(fieldErrorKey(first.code), first.params) }
        });
      } else {
        this.failure.set(reconciliationError(failure));
      }
    } finally {
      this.saving.set(false);
    }
  }

  private t(key: string, params?: Record<string, unknown>): string {
    return this.translate.instant(`treasury.${key}`, params) as string;
  }
}
