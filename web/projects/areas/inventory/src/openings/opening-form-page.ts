import { DOCUMENT } from '@angular/common';
import { ChangeDetectionStrategy, Component, OnInit, computed, inject, signal } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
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
import type { BranchRef, ProductResponse, StockOpeningLineRequest, StockOpeningRequest, StockOpeningResponse } from '@bba/api';
import { CoaApi } from '@bba/api/coa';
import { DimApi } from '@bba/api/dim';
import { InvApi } from '@bba/api/inv';
import { type ApiError, IdempotencyKey, SessionStore, errorKey, fieldErrorKey, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  CardComponent,
  type ComboOption,
  ComboboxComponent,
  ConfirmDialogService,
  DateInputComponent,
  ErrorStateComponent,
  FieldComponent,
  FileUploadComponent,
  MAX_QUANTITY,
  MoneyInputComponent,
  PageHeaderComponent,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  ToastService,
  decodeBytes,
  formatCount,
  formatDate,
  formatMoney,
  formatQuantity,
  parseQuantity,
  todayInGuatemala
} from '@bba/ui';
import { loadBranches, loadDimensionOptions } from '@bba/widgets';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom, startWith } from 'rxjs';
import {
  CSV_TEMPLATE,
  type CellIssue,
  type CsvRow,
  MAX_LINES,
  MAX_VALUE,
  chunks,
  counterAccounts,
  linePath,
  readOpeningCsv,
  requestLines,
  totalOf,
  unitCost
} from './opening-rules';

type Choices =
  | { state: 'loading' }
  | { state: 'error'; error: ApiError }
  | {
      state: 'ready';
      branches: ComboOption[];
      /** Every product of the company, so a CSV names a service or an inactive good as such, not as unknown. */
      products: readonly ProductResponse[];
      /** The active goods a typed line may name. */
      productOptions: ComboOption[];
      accounts: ComboOption[];
      costCenters: ComboOption[];
    };

/** The file chosen: a problem with the whole file, or its rows with each row's problems and the API's word on it. */
type Chosen =
  | { kind: 'none' }
  | { kind: 'problem'; key: string; params: Record<string, unknown> }
  | { kind: 'rows'; name: string; rows: readonly CsvRow[] };

const PAGE_SIZE = 200;
const MAX_FILE_BYTES = 5 * 1024 * 1024;

/** A quantity above zero and within the limit, with at most three decimals (UC-INV-021 E2). */
function lineQuantity(control: AbstractControl<string>): ValidationErrors | null {
  const text = control.value ?? '';
  if (text.trim() === '') return null;
  const value = parseQuantity(text);
  return value === null || value < 1 || value > MAX_QUANTITY
    ? { server: { key: 'inventory.openingForm.quantityInvalid', params: {} } }
    : null;
}

function newLine() {
  return new FormGroup({
    productId: new FormControl<string | null>(null, Validators.required),
    quantity: new FormControl('', { nonNullable: true, validators: [Validators.required, lineQuantity] }),
    value: new FormControl<number | null>(null, [Validators.required, Validators.min(1), Validators.max(MAX_VALUE)])
  });
}

type Line = ReturnType<typeof newLine>;

/**
 * "Nueva carga" (UC-INV-021): the branch, the cut date (not after today), the counter account (an active posting equity account,
 * BR-INV-021) and, for who reads cost centres, a cost centre; then the lines, typed (product, quantity, total value, with the value
 * per unit shown) or read from a CSV in the browser (`codigo`, `cantidad`, `valor`): unknown codes, services, inactive goods and
 * repeated rows are shown on their row before anything is sent, and a file of more than 499 rows is recorded as several loads, one
 * after the other (A3). The entry's preview: the lines' values debited on their goods' inventory accounts, the total credited on
 * the counter account. "Registrar carga" asks for a confirmation and sends each load with its own `Idempotency-Key`, kept on a
 * retry; a refusal puts the API's field errors back on their rows.
 */
@Component({
  selector: 'bba-opening-form-page',
  imports: [
    ReactiveFormsModule,
    RouterLink,
    MatIcon,
    PageHeaderComponent,
    ButtonComponent,
    BannerComponent,
    CardComponent,
    ComboboxComponent,
    DateInputComponent,
    FieldComponent,
    FileUploadComponent,
    MoneyInputComponent,
    StatusTagComponent,
    TableComponent,
    SpinnerComponent,
    ErrorStateComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './opening-form-page.html',
  styleUrl: './opening-form-page.scss'
})
export class OpeningFormPage implements OnInit {
  private readonly api = inject(InvApi);
  private readonly coa = inject(CoaApi);
  private readonly dimensions = inject(DimApi);
  private readonly session = inject(SessionStore);
  private readonly router = inject(Router);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  private readonly document = inject(DOCUMENT);

  protected readonly today = todayInGuatemala();
  protected readonly canCostCenter = this.session.can('dimension.read');
  protected readonly maxLines = MAX_LINES;
  protected readonly maxBytes = MAX_FILE_BYTES;
  protected readonly choices = signal<Choices>({ state: 'loading' });
  protected readonly chosen = signal<Chosen>({ kind: 'none' });
  protected readonly saving = signal<{ done: number; of: number } | null>(null);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);
  /** The loads already recorded from a file of several loads, when a later one was refused. */
  protected readonly recorded = signal<StockOpeningResponse[]>([]);
  /** The API's refusal of a CSV row, by its index among the file's sendable rows. */
  protected readonly rowRefusals = signal<ReadonlyMap<number, string>>(new Map());
  /** One key per load of the file (or one for the typed load), kept on a retry; a new file or a success renews it. */
  private keys: IdempotencyKey[] = [new IdempotencyKey()];
  /** The confirmation is open: no second one. Not `saving`, which would take the focus Material gives back on "Cancelar". */
  private asking = false;

  protected readonly branchId = new FormControl<string | null>(null, Validators.required);
  protected readonly cutDate = new FormControl(this.today, { nonNullable: true, validators: Validators.required });
  protected readonly counterAccountId = new FormControl<string | null>(null, Validators.required);
  protected readonly costCenterId = new FormControl<string | null>(null);
  protected readonly lines = new FormArray<Line>([]);
  protected readonly header = new FormGroup({
    branchId: this.branchId,
    cutDate: this.cutDate,
    counterAccountId: this.counterAccountId,
    costCenterId: this.costCenterId
  });

  private readonly lineChanges = toSignal(this.lines.valueChanges.pipe(startWith(null)));
  private readonly counterChanges = toSignal(this.counterAccountId.valueChanges.pipe(startWith(null)));

  /** The rows of the file that will be sent: those with no problem, in file order. */
  protected readonly fileLines = computed<StockOpeningLineRequest[]>(() => {
    const chosen = this.chosen();
    return chosen.kind === 'rows' ? requestLines(chosen.rows) : [];
  });
  protected readonly fileMarked = computed(() => {
    const chosen = this.chosen();
    return chosen.kind === 'rows' ? chosen.rows.filter((row) => row.issues.length > 0).length : 0;
  });
  /** The loads the file becomes (A3): one per 499 rows. */
  protected readonly loadCount = computed(() => (this.chosen().kind === 'rows' ? chunks(this.fileLines()).length : 1));

  /** The entry's preview (UC-INV-021 step 8): how many lines, the total, and the counter account. */
  protected readonly preview = computed(() => {
    this.lineChanges();
    this.counterChanges();
    const fromFile = this.chosen().kind === 'rows';
    const values = fromFile ? this.fileLines().map((line) => line.value) : this.lines.controls.map((row) => row.controls.value.value);
    const choices = this.choices();
    const counter =
      choices.state === 'ready' ? (choices.accounts.find((option) => option.value === this.counterAccountId.value) ?? null) : null;
    return {
      lines: values.filter((value) => value !== null && value > 0).length,
      total: totalOf(values),
      counter: counter ? `${counter.code} ${counter.label}` : null
    };
  });

  ngOnInit(): void {
    void this.start();
  }

  protected async start(): Promise<void> {
    this.choices.set({ state: 'loading' });
    try {
      const [branches, products, accounts, dimensions] = await Promise.all([
        loadBranches(this.api),
        this.loadProducts(),
        this.loadCounterAccounts(),
        this.canCostCenter ? loadDimensionOptions(this.dimensions) : Promise.resolve(null)
      ]);
      this.choices.set({
        state: 'ready',
        branches: branches
          .filter((branch: BranchRef) => branch.active)
          .map((branch) => ({ value: branch.id, code: branch.code, label: branch.name })),
        products,
        productOptions: products
          .filter((product) => product.kind === 'PRODUCTO' && product.active)
          .map((product) => ({ value: product.id, code: product.code, label: `${product.name} (${product.unit})` })),
        accounts,
        costCenters: [...(dimensions?.['cost-centers'] ?? [])]
      });
      if (this.lines.length === 0) this.addLine();
    } catch (error) {
      this.choices.set({ state: 'error', error: toApiError(error) });
    }
  }

  /** Every product of the company, by code: a CSV's code is looked up among them all (UC-INV-001, `product.read`). */
  private async loadProducts(): Promise<ProductResponse[]> {
    const products: ProductResponse[] = [];
    for (let page = 1; ; page++) {
      const answer = await firstValueFrom(this.api.listProducts({ query: { page, size: PAGE_SIZE, sort: 'code' } }));
      products.push(...answer.items);
      if (!answer.page.hasNext) return products;
    }
  }

  /** The counter accounts (BR-INV-021): the active posting accounts of the equity family (UC-COA-006, `account.read`). */
  private async loadCounterAccounts(): Promise<ComboOption[]> {
    const options: ComboOption[] = [];
    for (let page = 1; ; page++) {
      const answer = await firstValueFrom(this.coa.listAccounts({ query: { family: ['EQUITY'], page, size: PAGE_SIZE } }));
      options.push(...counterAccounts(answer.items).map((account) => ({ value: account.id, code: account.code, label: account.name })));
      if (!answer.page.hasNext) return options;
    }
  }

  protected choiceList(name: 'branches' | 'productOptions' | 'accounts' | 'costCenters'): ComboOption[] {
    const choices = this.choices();
    return choices.state === 'ready' ? choices[name] : [];
  }

  protected addLine(): void {
    if (this.lines.length < MAX_LINES) this.lines.push(newLine());
  }

  protected removeLine(index: number): void {
    if (this.lines.length > 1) this.lines.removeAt(index);
  }

  /** A typed line's value per unit (UC-INV-020's `unitCost`, for display), or a dash. */
  protected lineUnitCost(row: Line): string {
    const cost = unitCost(row.controls.value.value, parseQuantity(row.controls.quantity.value));
    return cost === null ? '—' : formatMoney(cost);
  }

  protected rowUnitCost(row: CsvRow): string {
    const cost = unitCost(row.value, row.quantity);
    return cost === null ? '—' : formatMoney(cost);
  }

  protected money(cents: number | null): string {
    return cents === null ? '—' : formatMoney(cents);
  }

  protected quantity(thousandths: number | null): string {
    return thousandths === null ? '—' : formatQuantity(thousandths);
  }

  protected count(value: number): string {
    return formatCount(value);
  }

  protected issueText(issue: CellIssue): string {
    return this.t(`openingForm.issue.${issue.code}`, { column: issue.column, ...(issue.params ?? {}) });
  }

  /** The file's rows, each with its index among the rows sent (its place in the loads; -1 for a row with a problem, not sent). */
  protected readonly fileRows = computed(() => {
    const chosen = this.chosen();
    if (chosen.kind !== 'rows') return [];
    let sent = 0;
    return chosen.rows.map((row) => ({ row, sent: row.issues.length === 0 ? sent++ : -1 }));
  });

  protected back(): void {
    if (!this.saving()) void this.router.navigate(['/inventario/carga-inicial']);
  }

  /** "Descargar plantilla": the header and an example row, made in the browser. */
  protected downloadTemplate(): void {
    const href = URL.createObjectURL(new Blob([CSV_TEMPLATE], { type: 'text/csv;charset=utf-8' }));
    const link = this.document.createElement('a');
    link.href = href;
    link.download = 'plantilla-carga-inicial.csv';
    link.click();
    setTimeout(() => URL.revokeObjectURL(href), 1000);
  }

  /** The file read in the browser (UC-INV-021 step 1): decoded, read by its header, each row checked; nothing is uploaded. */
  protected async fileChosen(file: File): Promise<void> {
    const choices = this.choices();
    if (choices.state !== 'ready' || this.saving()) return;
    this.failure.set(null);
    this.recorded.set([]);
    this.rowRefusals.set(new Map());
    this.header.enable({ emitEvent: false });
    try {
      const read = readOpeningCsv(decodeBytes(new Uint8Array(await file.arrayBuffer())), choices.products);
      if (read.kind === 'empty') this.chosen.set({ kind: 'problem', key: 'inventory.openingForm.emptyFile', params: {} });
      else if (read.kind === 'missing')
        this.chosen.set({ kind: 'problem', key: 'inventory.openingForm.missingColumns', params: { columns: read.columns.join(', ') } });
      else this.chosen.set({ kind: 'rows', name: file.name, rows: read.rows });
    } catch {
      this.chosen.set({ kind: 'problem', key: 'inventory.openingForm.unreadable', params: {} });
    }
    this.keys = chunks(this.fileLines()).map(() => new IdempotencyKey());
  }

  /** "Quitar archivo": back to the typed lines. */
  protected clearFile(): void {
    if (this.saving()) return;
    this.chosen.set({ kind: 'none' });
    this.failure.set(null);
    this.recorded.set([]);
    this.rowRefusals.set(new Map());
    this.header.enable({ emitEvent: false });
    this.keys = [new IdempotencyKey()];
  }

  /** Whether "Registrar carga" may send: the file has rows and none with a problem, or the typed lines are there. */
  protected sendable(): boolean {
    const chosen = this.chosen();
    if (chosen.kind === 'problem') return false;
    if (chosen.kind === 'rows') return this.fileLines().length > 0 && this.fileMarked() === 0;
    return this.lines.length > 0;
  }

  /** "Registrar carga": checks the form, asks for a confirmation, then records the load (or the file's loads, one after the other). */
  protected async save(): Promise<void> {
    if (this.saving() || this.asking) return;
    this.failure.set(null);
    for (const control of [...Object.values(this.header.controls), ...this.lines.controls.flatMap((row) => Object.values(row.controls))]) {
      control.updateValueAndValidity({ emitEvent: false });
    }
    this.header.markAllAsTouched();
    const fromFile = this.chosen().kind === 'rows';
    if (!fromFile) this.lines.markAllAsTouched();
    if (this.header.invalid || (!fromFile && this.lines.invalid) || !this.sendable()) {
      this.failure.set({ key: 'inventory.openingForm.invalid', params: {} });
      return;
    }
    const groups = fromFile ? chunks(this.fileLines()) : [this.typedLines()];
    const done = this.recorded().length;
    const preview = this.preview();
    this.asking = true;
    const confirmed = await firstValueFrom(
      this.confirm.confirm({
        title: 'inventory.openingForm.confirm.title',
        message: groups.length - done > 1 ? 'inventory.openingForm.confirm.messageMany' : 'inventory.openingForm.confirm.message',
        warning: 'inventory.openingForm.confirm.warning',
        params: {
          lines: formatCount(preview.lines),
          total: formatMoney(preview.total),
          date: formatDate(this.cutDate.value),
          loads: groups.length - done
        },
        confirmLabel: 'inventory.openingForm.confirm.confirm',
        icon: 'inventory'
      })
    );
    this.asking = false;
    if (!confirmed) return;
    this.rowRefusals.set(new Map());
    const recorded = [...this.recorded()];
    for (let index = done; index < groups.length; index++) {
      this.saving.set({ done: index + 1, of: groups.length });
      try {
        const opening = await firstValueFrom(
          this.api.createStockOpening({ header: { 'Idempotency-Key': this.keys[index].current() } }, this.body(groups[index], fromFile))
        );
        recorded.push(opening);
        this.recorded.set([...recorded]);
      } catch (error) {
        this.refused(toApiError(error), index * MAX_LINES, fromFile);
        // The file's loads share one branch, date and account: once one is recorded, the rest go with the same data.
        if (recorded.length > 0) this.header.disable({ emitEvent: false });
        this.saving.set(null);
        return;
      }
    }
    this.keys = this.keys.map(() => new IdempotencyKey());
    // Stays locked until the next screen shows.
    try {
      if (recorded.length === 1) {
        this.toast.success('inventory.openingForm.recorded', { number: recorded[0].number });
        await this.router.navigate(['/inventario/carga-inicial', recorded[0].id]);
      } else {
        this.toast.success('inventory.openingForm.recordedMany', { count: recorded.length });
        await this.router.navigate(['/inventario/carga-inicial']);
      }
    } finally {
      this.saving.set(null);
    }
  }

  private typedLines(): StockOpeningLineRequest[] {
    return this.lines.controls.map((row) => ({
      productId: row.controls.productId.value!,
      quantity: parseQuantity(row.controls.quantity.value)!,
      value: row.controls.value.value!
    }));
  }

  private body(lines: StockOpeningLineRequest[], fromFile: boolean): StockOpeningRequest {
    return {
      branchId: this.branchId.value!,
      cutDate: this.cutDate.value,
      counterAccountId: this.counterAccountId.value!,
      costCenterId: this.costCenterId.value,
      source: fromFile ? 'CSV' : 'MANUAL',
      lines
    };
  }

  /**
   * A refused load: the header's field errors under their fields; a line's (a field error on `lines[n]`, or the line a refusal names)
   * on its typed row or, for a file, on its row in the preview ([offset] is the first row of the refused load among those sent).
   */
  private refused(error: ApiError, offset: number, fromFile: boolean): void {
    const onLine = (line: number, field: string, key: string, params: Record<string, unknown>) => {
      if (fromFile) {
        this.rowRefusals.update((map) => new Map(map).set(offset + line, this.translate.instant(key, params) as string));
        return;
      }
      const control = this.lines.at(line)?.get(field === '' ? 'productId' : field);
      if (control) {
        control.setErrors({ server: { key, params } });
        control.markAsTouched();
      }
    };
    for (const item of error.fieldErrors) {
      const { line, field } = linePath(item.field);
      if (line === null) {
        const control = this.header.get(field);
        if (control) {
          control.setErrors({ server: { key: fieldErrorKey(item.code), params: item.params } });
          control.markAsTouched();
        }
      } else {
        onLine(line, field, fieldErrorKey(item.code), { ...item.params });
      }
    }
    const params: Record<string, unknown> = { ...error.params };
    let key = errorKey(error.code);
    if (error.code === 'INV_MOVEMENT_BEFORE_LAST') {
      // E7: the exit of a voided load is dated after this cut date; a reload is dated on or after it (the general text says "hoy").
      key = 'inventory.openingForm.beforeVoided';
      if (typeof params['lastDate'] === 'string') params['lastDate'] = formatDate(params['lastDate']);
    }
    if (error.code === 'INV_OPENING_HAS_MOVEMENTS' && typeof params['line'] === 'number') {
      onLine(params['line'] - 1, 'productId', key, params);
    }
    this.failure.set({ key, params });
  }

  private t(key: string, params?: Record<string, unknown>): string {
    return this.translate.instant(`inventory.${key}`, params) as string;
  }
}
