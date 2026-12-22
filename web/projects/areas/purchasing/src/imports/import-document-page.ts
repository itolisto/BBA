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
import { Router } from '@angular/router';
import type { ImportFileResponse, ImportFileSummary, SupplierInvoiceResponse } from '@bba/api';
import { DimApi } from '@bba/api/dim';
import { InvApi } from '@bba/api/inv';
import { PayApi } from '@bba/api/pay';
import { PurApi } from '@bba/api/pur';
import { SupApi } from '@bba/api/sup';
import {
  type ApiError,
  IdempotencyKey,
  OriginNav,
  type PageOrigin,
  SessionStore,
  errorKey,
  fieldErrorKey,
  sendToStore,
  toApiError
} from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  ComboboxComponent,
  type ComboOption,
  ConfirmDialogService,
  DateInputComponent,
  ErrorStateComponent,
  FieldComponent,
  FileUploadComponent,
  formatDate,
  formatMoney,
  InfoTipComponent,
  PageHeaderComponent,
  SelectComponent,
  type SelectOption,
  SpinnerComponent,
  ToastService,
  todayInGuatemala
} from '@bba/ui';
import {
  DTE_LENGTH,
  DTE_PATTERN,
  INVOICE_NOTES_LENGTH,
  SUPPORT_EXTENSIONS,
  SUPPORT_MAX,
  SUPPORT_TYPES,
  loadDimensionOptions,
  loadProducts,
  productOptions,
  supplierOptions,
  supportTypeAllowed
} from '@bba/widgets';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { carryOrigin } from '../origin-carry';
import { firstValueFrom, startWith } from 'rxjs';
import {
  FIRST_IMPORT_DATE,
  MAX_DOCUMENT_LINES,
  COST_RUBROS,
  MERCHANDISE,
  RUBROS,
  documentLineAmount,
  documentTotalUsd,
  appliableAdvances,
  importDocumentBody,
  lineQuantityOf,
  merchandiseProducts,
  merchandiseWaitsForDuca,
  usdCentsOf
} from '../import-rules';
import { fieldPath } from '../order-rules';
import { loadBranchChoices, loadForeignSuppliers } from './import-choices';

type Choices =
  | { state: 'loading' }
  | { state: 'error'; error: ApiError }
  | { state: 'ready'; suppliers: ComboOption[]; branches: ComboOption[]; products: ComboOption[] };

interface Support {
  readonly id: string;
  readonly name: string;
  readonly url: string | null;
}

const serverError = (key: string): ValidationErrors => ({ server: { key, params: {} } });

function quantityValid(control: AbstractControl<string>): ValidationErrors | null {
  const text = control.value ?? '';
  return text.trim() === '' || lineQuantityOf(text) !== null ? null : serverError('purchasing.imports.document.quantityInvalid');
}

function priceValid(control: AbstractControl<string>): ValidationErrors | null {
  const text = control.value ?? '';
  return text.trim() === '' || usdCentsOf(text) !== null ? null : serverError('purchasing.imports.document.priceInvalid');
}

function dteText(control: AbstractControl<string>): ValidationErrors | null {
  const text = (control.value ?? '').trim();
  return text === '' || DTE_PATTERN.test(text) ? null : serverError('widgets.invoiceForm.dteInvalid');
}

function newLine() {
  return new FormGroup({
    rubro: new FormControl<string | null>(MERCHANDISE, Validators.required),
    productId: new FormControl<string | null>(null, Validators.required),
    quantity: new FormControl('1', { nonNullable: true, validators: [Validators.required, quantityValid] }),
    unitPrice: new FormControl('', { nonNullable: true, validators: [Validators.required, priceValid] })
  });
}

type Line = ReturnType<typeof newLine>;

/**
 * "Documento de importación" (UC-PAY-003 as revised by slices 16b and 16c; `/compras/importaciones/documento`, `?expediente=` from a
 * file's page): the invoice of a supplier from abroad, in US dollars, a non-FEL document with its support (BR-PAY-041) and no IVA
 * credit. Every line is an import line (`IMPORTACION`) with its rubro: the merchandise names its product, a cost names none. The
 * document may belong to one of the supplier's import files (`importFileId`; a closed file takes a cost only, at its own branch, which
 * posts its own entry and never changes the close, BR-PUR-024): its merchandise is then limited to the file's
 * products and waits for the file's DUCA, which fixes its rate (BR-PUR-022); a cost is recorded at any time. The document posts in
 * quetzales at the stored rate of its date (the API answers when there is none, `PAY_RATE_MISSING`); the web shows dollars only.
 * One `Idempotency-Key` per document: a failure keeps it.
 */
@Component({
  selector: 'bba-import-document-page',
  imports: [
    ReactiveFormsModule,
    PageHeaderComponent,
    ButtonComponent,
    FieldComponent,
    DateInputComponent,
    ComboboxComponent,
    SelectComponent,
    FileUploadComponent,
    BannerComponent,
    SpinnerComponent,
    ErrorStateComponent,
    TranslatePipe,
    InfoTipComponent
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-page-header
      [back]="backLink()"
      [title]="'purchasing.imports.document.title' | translate"
      [subtitle]="'purchasing.imports.document.subtitle' | translate"
    />

    @switch (choices().state) {
      @case ('loading') {
        <bba-spinner [label]="'purchasing.imports.document.loading' | translate" />
      }
      @case ('error') {
        <bba-error-state [error]="$any(choices()).error" (retry)="start()" />
      }
      @default {
        <form class="form-stack" [formGroup]="form" (ngSubmit)="save()" novalidate>
          <section class="header" [attr.aria-label]="'purchasing.imports.document.header' | translate">
            <div class="form-row">
              <bba-combobox
                class="supplier"
                data-testid="document-supplier"
                [label]="'purchasing.imports.supplier' | translate"
                [control]="supplierId"
                [options]="list('suppliers')"
                [hint]="'purchasing.imports.document.supplierHint' | translate"
              />
              <bba-select
                class="file"
                data-testid="document-import-file"
                [label]="'purchasing.imports.document.importFile' | translate"
                [control]="importFileId"
                [options]="fileOptions()"
                [emptyLabel]="'purchasing.imports.document.noFile' | translate"
                [hint]="'purchasing.imports.document.importFileHint' | translate"
              />
            </div>
            @if (advanceOptions().length > 0) {
              <div class="form-row">
                <bba-select
                  class="file"
                  data-testid="document-advance"
                  [label]="'purchasing.imports.document.advance' | translate"
                  [control]="advanceId"
                  [options]="advanceOptions()"
                  [emptyLabel]="'purchasing.imports.document.noAdvance' | translate"
                  [hint]="'purchasing.imports.document.advanceHint' | translate"
                />
              </div>
            }
            @if (afterClose()) {
              <div class="form-row">
                <bba-combobox
                  class="branch"
                  data-testid="document-cost-center"
                  [label]="'purchasing.imports.document.costCenter' | translate"
                  [control]="costCenterId"
                  [options]="costCenterOptions()"
                  [hint]="'purchasing.imports.document.dimensionsHint' | translate"
                />
                <bba-combobox
                  class="branch"
                  data-testid="document-business-line"
                  [label]="'purchasing.imports.document.businessLine' | translate"
                  [control]="businessLineId"
                  [options]="businessLineOptions()"
                />
              </div>
            }
            <div class="form-row">
              <bba-combobox
                class="branch"
                data-testid="document-branch"
                [label]="'purchasing.imports.branch' | translate"
                [control]="branchId"
                [options]="branchChoices()"
              />
              <bba-field
                class="dte"
                data-testid="document-series"
                [label]="'purchasing.imports.document.series' | translate"
                [hint]="'purchasing.imports.document.invoiceHint' | translate"
                [control]="dteSeries"
                [maxLength]="dteLength"
                name="dteSeries"
              />
              <bba-field
                class="dte"
                data-testid="document-number"
                [label]="'purchasing.imports.document.number' | translate"
                [hint]="'purchasing.imports.document.invoiceHint' | translate"
                [control]="dteNumber"
                [maxLength]="dteLength"
                name="dteNumber"
              />
              <bba-date-input
                class="date"
                data-testid="document-date"
                [label]="'purchasing.imports.document.date' | translate"
                [control]="invoiceDate"
                [min]="firstDate"
                [max]="today"
                name="invoiceDate"
              />
            </div>
            <div class="support" data-testid="invoice-support">
              @if (support(); as attached) {
                <p class="support-file">
                  <span class="text-caption">{{ 'widgets.invoiceForm.support.label' | translate }}</span>
                  <span data-testid="support-name">{{ attached.name }}</span>
                  @if (attached.url) {
                    <a class="link" target="_blank" rel="noopener" [href]="attached.url">{{
                      'widgets.invoiceForm.support.see' | translate
                    }}</a>
                  }
                  <bba-button
                    variant="text"
                    icon="close"
                    data-testid="support-remove"
                    [label]="'widgets.invoiceForm.support.remove' | translate"
                    (clicked)="removeSupport()"
                  />
                </p>
              } @else {
                <bba-file-upload
                  data-testid="support-file"
                  [label]="'widgets.invoiceForm.support.label' | translate"
                  [hint]="(supportBusy() ? 'widgets.invoiceForm.support.sending' : 'widgets.invoiceForm.support.hint') | translate"
                  [accept]="supportAccept"
                  [extensions]="supportExtensions"
                  [maxBytes]="supportMax"
                  [disabled]="supportBusy()"
                  (fileChange)="supportChosen($event)"
                />
              }
              @if (supportFailure(); as key) {
                <p class="form-error" role="alert" data-testid="support-error">{{ key | translate }}</p>
              }
            </div>
            <bba-field
              data-testid="document-notes"
              [label]="'purchasing.imports.document.notes' | translate"
              [control]="notes"
              [multiline]="true"
              [rows]="2"
              [maxLength]="notesLength"
              name="notes"
            />
          </section>

          @if (waitsForDuca()) {
            <bba-banner tone="warning" data-testid="duca-warning">{{ 'purchasing.imports.document.waitsForDuca' | translate }}</bba-banner>
          }

          <div class="table-wrap">
            <table class="data-table lines" data-testid="document-lines">
              <caption class="sr-only">
                {{
                  'purchasing.imports.document.lines' | translate
                }}
              </caption>
              <thead>
                <tr>
                  <th scope="col" class="num col-no">{{ 'purchasing.imports.line.no' | translate }}</th>
                  <th scope="col" class="col-rubro">
                    {{ 'purchasing.imports.rubro.name' | translate
                    }}<bba-info-tip text="purchasing.imports.rubro.tip" [topic]="'purchasing.imports.rubro.name' | translate" />
                  </th>
                  <th scope="col" class="col-item">{{ 'purchasing.imports.line.product' | translate }}</th>
                  <th scope="col" class="num col-quantity">{{ 'purchasing.imports.line.quantity' | translate }}</th>
                  <th scope="col" class="num col-price">{{ 'purchasing.imports.document.unitPrice' | translate }}</th>
                  <th scope="col" class="num col-amount">{{ 'purchasing.imports.line.amountUsd' | translate }}</th>
                  <th scope="col" class="actions col-actions">
                    <span class="sr-only">{{ 'purchasing.imports.form.lineActions' | translate }}</span>
                  </th>
                </tr>
              </thead>
              <tbody>
                @for (row of lines.controls; track row; let index = $index) {
                  <tr [attr.data-line]="index + 1">
                    <td class="num line-no">{{ index + 1 }}</td>
                    <td>
                      <bba-select
                        data-testid="line-rubro"
                        [label]="'purchasing.imports.rubro.name' | translate"
                        [control]="row.controls.rubro"
                        [options]="rubroChoices()"
                      />
                    </td>
                    <td>
                      @if (row.controls.rubro.value === merchandise) {
                        <bba-combobox
                          data-testid="line-product"
                          [label]="'purchasing.imports.line.product' | translate"
                          [control]="row.controls.productId"
                          [options]="productChoices()"
                        />
                      } @else {
                        <span class="text-secondary line-none">{{ 'purchasing.imports.document.costNoProduct' | translate }}</span>
                      }
                    </td>
                    <td>
                      <bba-field
                        data-testid="line-quantity"
                        [label]="'purchasing.imports.line.quantity' | translate"
                        [control]="row.controls.quantity"
                        inputMode="decimal"
                      />
                    </td>
                    <td>
                      <bba-field
                        data-testid="line-price"
                        [label]="'purchasing.imports.document.unitPrice' | translate"
                        [control]="row.controls.unitPrice"
                        [hint]="'purchasing.imports.form.amountHint' | translate"
                        inputMode="decimal"
                      />
                    </td>
                    <td class="num amount" data-testid="line-amount">{{ amount(index) }}</td>
                    <td class="actions">
                      <bba-button
                        variant="icon"
                        icon="close"
                        data-testid="remove-line"
                        [ariaLabel]="'purchasing.imports.form.removeLine' | translate: { line: index + 1 }"
                        [disabled]="lines.length <= 1"
                        (clicked)="removeLine(index)"
                      />
                    </td>
                  </tr>
                }
              </tbody>
              <tfoot>
                <tr class="totals">
                  <th scope="row" colspan="5">{{ 'purchasing.imports.document.totalUsd' | translate }}</th>
                  <td class="num cell-nowrap" data-testid="document-total">US$ {{ money(total()) }}</td>
                  <td></td>
                </tr>
              </tfoot>
            </table>
          </div>
          <div class="below">
            <bba-button
              variant="text"
              icon="add"
              data-testid="add-line"
              [label]="'purchasing.imports.form.addLine' | translate"
              [disabled]="lines.length >= maxLines"
              (clicked)="addLine()"
            />
            <p class="text-secondary text-caption note">{{ 'purchasing.imports.document.rateNote' | translate }}</p>
          </div>

          @if (failure(); as failed) {
            <div class="form-error" role="alert" data-testid="form-error">{{ failed.key | translate: failed.params }}</div>
          }

          <div class="submit">
            <bba-button variant="text" [label]="'purchasing.imports.form.cancel' | translate" [disabled]="saving()" (clicked)="back()" />
            <bba-button
              variant="filled"
              type="submit"
              icon="task_alt"
              data-testid="document-save"
              [label]="'purchasing.imports.document.save' | translate"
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
    .header .supplier {
      flex: 1 1 22rem;
    }
    .header .file,
    .header .branch {
      flex: 1 1 16rem;
    }
    .header .dte {
      flex: 0 1 11rem;
    }
    .header .date {
      flex: 0 0 11rem;
      @include bp.down(xs) {
        flex: 1 1 100%;
      }
    }
    .header .form-row > * {
      @include bp.down(xs) {
        flex: 0 0 auto;
      }
    }
    .support-file {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: var(--space-2);
      margin: 0;
    }
    .lines td {
      vertical-align: top;
    }
    .lines {
      table-layout: fixed;
      min-width: 60rem;
    }
    .lines .col-no {
      width: 3rem;
    }
    .lines .col-rubro {
      width: 17%;
    }
    .lines .col-item {
      width: 25%;
    }
    .lines .col-quantity {
      width: 12%;
    }
    .lines .col-price {
      width: 15%;
    }
    .lines .col-amount {
      width: 14%;
    }
    .lines .col-actions {
      width: 4rem;
    }
    .line-no,
    .amount,
    .line-none {
      padding-top: var(--space-4);
    }
    .line-none {
      display: block;
    }
    .amount {
      font-variant-numeric: tabular-nums;
      white-space: nowrap;
    }
    .totals th,
    .totals td {
      font-weight: var(--font-weight-semibold);
      background: var(--bg-sunken);
      font-variant-numeric: tabular-nums;
    }
    .below {
      display: flex;
      align-items: flex-start;
      justify-content: space-between;
      gap: var(--space-3);
      flex-wrap: wrap;
    }
    .note {
      margin: 0;
    }
    .submit {
      display: flex;
      justify-content: flex-end;
      flex-wrap: wrap;
      gap: var(--space-2);
    }
  `
})
export class ImportDocumentPage implements OnInit {
  /** The file the document belongs to, from its page's "Registrar documento". */
  readonly expediente = input<string | undefined>();

  private readonly api = inject(PurApi);
  private readonly payments = inject(PayApi);
  private readonly suppliersApi = inject(SupApi);
  private readonly inventory = inject(InvApi);
  private readonly dimensions = inject(DimApi);
  private readonly session = inject(SessionStore);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly router = inject(Router);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  protected readonly origin = inject(OriginNav);
  /** UX-2: back to the page this one was opened from, else the list (read once: the page may rewrite its own query). */
  protected readonly backTo = this.origin.back({
    url: '/compras/importaciones',
    label: this.translate.instant('purchasing.imports.title') as string
  });
  /** The link back: where the form was opened from; on a direct link, the record it belongs to, else the list (UX-2). */
  protected readonly backLink = computed<PageOrigin>(() => {
    const id = this.expediente();
    return this.backTo.fromOrigin || !id
      ? this.backTo
      : { url: '/compras/importaciones/' + id, label: this.translate.instant('purchasing.origin.importFile') as string };
  });
  private readonly destroy = inject(DestroyRef);

  protected readonly today = todayInGuatemala();
  protected readonly firstDate = FIRST_IMPORT_DATE;
  protected readonly maxLines = MAX_DOCUMENT_LINES;
  protected readonly dteLength = DTE_LENGTH;
  protected readonly notesLength = INVOICE_NOTES_LENGTH;
  protected readonly merchandise = MERCHANDISE;
  protected readonly supportAccept = SUPPORT_TYPES.join(',');
  protected readonly supportExtensions = SUPPORT_EXTENSIONS;
  protected readonly supportMax = SUPPORT_MAX;
  protected readonly rubroOptions: SelectOption[] = RUBROS.map((rubro) => ({ value: rubro, label: this.t(`rubro.${rubro}`) }));
  protected readonly choices = signal<Choices>({ state: 'loading' });
  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);
  protected readonly support = signal<Support | null>(null);
  protected readonly supportBusy = signal(false);
  protected readonly supportFailure = signal<string | null>(null);
  /** The supplier's open import files (for who holds `import_file.read`) and the one chosen, read whole for its products and rate. */
  protected readonly openFiles = signal<readonly ImportFileSummary[]>([]);
  protected readonly chosenFile = signal<ImportFileResponse | null>(null);
  private readonly key = new IdempotencyKey();

  protected readonly supplierId = new FormControl<string | null>(null, Validators.required);
  protected readonly importFileId = new FormControl<string | null>(null);
  protected readonly advanceId = new FormControl<string | null>(null);
  protected readonly branchId = new FormControl<string | null>(null, Validators.required);
  protected readonly costCenterId = new FormControl<string | null>(null);
  protected readonly businessLineId = new FormControl<string | null>(null);
  protected readonly costCenterOptions = signal<ComboOption[]>([]);
  protected readonly businessLineOptions = signal<ComboOption[]>([]);
  protected readonly dteSeries = new FormControl('', {
    nonNullable: true,
    validators: [Validators.required, Validators.maxLength(DTE_LENGTH), dteText]
  });
  protected readonly dteNumber = new FormControl('', {
    nonNullable: true,
    validators: [Validators.required, Validators.maxLength(DTE_LENGTH), dteText]
  });
  protected readonly invoiceDate = new FormControl(this.today, { nonNullable: true, validators: Validators.required });
  protected readonly notes = new FormControl('', { nonNullable: true, validators: Validators.maxLength(INVOICE_NOTES_LENGTH) });
  protected readonly lines = new FormArray<Line>([]);
  protected readonly form = new FormGroup({
    supplierId: this.supplierId,
    importFileId: this.importFileId,
    advanceId: this.advanceId,
    branchId: this.branchId,
    dteSeries: this.dteSeries,
    dteNumber: this.dteNumber,
    invoiceDate: this.invoiceDate,
    notes: this.notes,
    lines: this.lines
  });
  private readonly lineChanges = toSignal(this.lines.valueChanges.pipe(startWith(null)));

  protected readonly fileOptions = computed<SelectOption[]>(() =>
    this.openFiles().map((file) => ({
      value: file.id,
      label: `${file.number}${file.shipmentRef ? ` · ${file.shipmentRef}` : ''}${file.status === 'CERRADO' ? ` · ${this.t('imports.states.CERRADO')}` : ''}`
    }))
  );
  /** The file's attached advances still holding a balance, for the document to apply (slice 16f-a). */
  protected readonly advanceOptions = computed<SelectOption[]>(() =>
    appliableAdvances(this.chosenFile()).map((advance) => ({ value: advance.advanceId, label: advance.number }))
  );
  /** BR-PUR-024: a closed file takes a cost only, at its own branch; the close never changes. */
  protected readonly afterClose = computed(() => this.chosenFile()?.status === 'CERRADO');
  protected readonly rubroChoices = computed(() =>
    this.afterClose() ? this.rubroOptions.filter((option) => option.value !== MERCHANDISE) : this.rubroOptions
  );
  protected readonly branchChoices = computed(() => {
    const file = this.chosenFile();
    const branches = this.list('branches');
    return file?.status === 'CERRADO' ? branches.filter((option) => option.value === file.branchId) : branches;
  });
  /** BR-PUR-022: with a file chosen the merchandise is one of its products. */
  protected readonly productChoices = computed(() => {
    const choices = this.choices();
    return choices.state === 'ready' ? merchandiseProducts(choices.products, this.chosenFile()) : [];
  });
  protected readonly total = computed(() => {
    this.lineChanges();
    return documentTotalUsd(this.draftLines());
  });
  protected readonly waitsForDuca = computed(() => {
    this.lineChanges();
    return merchandiseWaitsForDuca(this.chosenFile(), this.draftLines());
  });

  ngOnInit(): void {
    this.supplierId.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((id) => void this.supplierChanged(id));
    this.importFileId.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((id) => void this.fileChanged(id));
    void this.start();
  }

  protected async start(): Promise<void> {
    this.choices.set({ state: 'loading' });
    try {
      const [suppliers, branches, products] = await Promise.all([
        this.session.can('supplier.read') ? loadForeignSuppliers(this.suppliersApi, true) : Promise.resolve([]),
        loadBranchChoices(this.session, this.inventory, this.dimensions),
        this.session.can('product.read') ? loadProducts(this.inventory) : Promise.resolve([])
      ]);
      this.choices.set({ state: 'ready', suppliers: supplierOptions(suppliers), branches, products: productOptions(products) });
      await this.loadDimensions();
      if (this.lines.length === 0) this.addLine();
      await this.prefill();
    } catch (error) {
      this.choices.set({ state: 'error', error: toApiError(error) });
    }
  }

  /** The cost centres and business lines a cost after a file's close may name (BR-PUR-024): for who reads the dimensions. */
  private async loadDimensions(): Promise<void> {
    if (!this.session.can('dimension.read')) return;
    try {
      const options = await loadDimensionOptions(this.dimensions);
      this.costCenterOptions.set([...(options['cost-centers'] ?? [])]);
      this.businessLineOptions.set([...(options['business-lines'] ?? [])]);
    } catch {
      // The pickers stay empty: the document may still go with the account's own refusal.
    }
  }

  /** `?expediente=`: the file's supplier, the file and its branch are chosen; the document is then of that file. */
  private async prefill(): Promise<void> {
    const id = this.expediente();
    if (!id || !this.session.can('import_file.read')) return;
    try {
      const file = await firstValueFrom(this.api.getImportFile({ path: { id } }));
      if (file.status !== 'ABIERTO' && file.status !== 'CERRADO') return;
      this.supplierId.setValue(file.supplierId, { emitEvent: false });
      await this.supplierChanged(file.supplierId, file);
      this.importFileId.setValue(file.id, { emitEvent: false });
      this.chosenFile.set(file);
      if (this.list('branches').some((option) => option.value === file.branchId)) this.branchId.setValue(file.branchId);
    } catch {
      // The form opens empty: the person picks the supplier and the file.
    }
  }

  /** The supplier's open files are read; the file and the support of the previous supplier go. */
  private async supplierChanged(id: string | null, keep: ImportFileResponse | null = null): Promise<void> {
    this.support.set(null);
    this.supportFailure.set(null);
    if (!keep) {
      this.importFileId.setValue(null, { emitEvent: false });
      this.chosenFile.set(null);
    }
    this.openFiles.set([]);
    if (!id || !this.session.can('import_file.read')) return;
    try {
      const answer = await firstValueFrom(
        this.api.listImportFiles({ query: { supplierId: id, status: ['ABIERTO', 'CERRADO'], sort: '-fileDate', size: 100 } })
      );
      if (this.supplierId.value === id) this.openFiles.set(answer.items);
    } catch {
      this.openFiles.set([]);
    }
  }

  /** A file chosen: read whole for its products and its rate; its branch is offered. */
  private async fileChanged(id: string | null): Promise<void> {
    this.chosenFile.set(null);
    this.advanceId.setValue(null);
    for (const row of this.lines.controls) {
      if (row.controls.rubro.value === MERCHANDISE) row.controls.productId.setValue(null);
    }
    if (!id) return;
    try {
      const file = await firstValueFrom(this.api.getImportFile({ path: { id } }));
      if (this.importFileId.value !== id) return;
      this.chosenFile.set(file);
      if (file.status === 'CERRADO') {
        // A cost after the close: no merchandise, at the file's branch (BR-PUR-024).
        for (const row of this.lines.controls) {
          if (row.controls.rubro.value === MERCHANDISE) row.controls.rubro.setValue(COST_RUBROS[0]);
        }
        if (this.list('branches').some((option) => option.value === file.branchId)) this.branchId.setValue(file.branchId);
      } else if (!this.branchId.value && this.list('branches').some((option) => option.value === file.branchId))
        this.branchId.setValue(file.branchId);
    } catch (error) {
      const failure = toApiError(error);
      this.failure.set({ key: errorKey(failure.code), params: failure.params });
    }
  }

  protected list(name: 'suppliers' | 'branches' | 'products'): ComboOption[] {
    const choices = this.choices();
    return choices.state === 'ready' ? choices[name] : [];
  }

  protected addLine(): Line {
    const row = newLine();
    // A closed file takes no merchandise (BR-PUR-024): a new line starts as a cost.
    if (this.afterClose()) row.controls.rubro.setValue(COST_RUBROS[0]);
    // A cost names no product (BR-PUR-016): the field is dropped and not required.
    row.controls.rubro.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((rubro) => {
      const goods = rubro === MERCHANDISE;
      row.controls.productId.setValue(null);
      row.controls.productId.setValidators(goods ? Validators.required : null);
      row.controls.productId.updateValueAndValidity();
    });
    if (this.lines.length < MAX_DOCUMENT_LINES) this.lines.push(row);
    return row;
  }

  protected removeLine(index: number): void {
    if (this.lines.length > 1) this.lines.removeAt(index);
  }

  protected amount(index: number): string {
    const row = this.lines.at(index);
    const cents = row ? documentLineAmount({ quantity: row.controls.quantity.value, unitPriceUsd: row.controls.unitPrice.value }) : null;
    return cents === null ? '—' : `US$ ${formatMoney(cents)}`;
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  /** Cancelar: back to where the form was opened from (UX-2), as the header's link does. */
  protected back(): void {
    void this.router.navigateByUrl(this.backLink().url);
  }

  private draftLines() {
    return this.lines.controls.map((row) => {
      const value = row.getRawValue();
      return {
        rubro: value.rubro as (typeof RUBROS)[number] | null,
        productId: value.productId,
        quantity: value.quantity,
        unitPriceUsd: value.unitPrice
      };
    });
  }

  /** UC-PAY-035, UC-PAY-036: the picked support asked for, sent to the store and confirmed for the supplier. */
  protected async supportChosen(file: File): Promise<void> {
    if (this.supportBusy()) return;
    this.supportFailure.set(null);
    const supplier = this.supplierId.value;
    if (!supplier) {
      this.supportFailure.set('widgets.invoiceForm.support.noSupplier');
      return;
    }
    if (!supportTypeAllowed(file.type)) {
      this.supportFailure.set('widgets.invoiceForm.support.wrongType');
      return;
    }
    this.supportBusy.set(true);
    try {
      const upload = await firstValueFrom(
        this.payments.askInvoiceSupportUpload(
          { path: { id: supplier } },
          { file: { contentType: file.type as (typeof SUPPORT_TYPES)[number], size: file.size } }
        )
      );
      try {
        await sendToStore(upload.file.url, upload.file.headers, file);
      } catch {
        this.supportFailure.set('widgets.invoiceForm.support.sendFailed');
        return;
      }
      const confirmed = await firstValueFrom(this.payments.confirmInvoiceSupport({ path: { uploadId: upload.uploadId } }));
      this.support.set({ id: confirmed.id, name: file.name, url: confirmed.download?.url ?? null });
    } catch (error) {
      this.supportFailure.set(errorKey(toApiError(error).code));
    } finally {
      this.supportBusy.set(false);
    }
  }

  protected removeSupport(): void {
    this.support.set(null);
    this.supportFailure.set(null);
  }

  /** "Contabilizar": checks the form, asks (the document posts at once), then records it. */
  protected async save(): Promise<void> {
    if (this.saving()) return;
    this.failure.set(null);
    for (const control of [...Object.values(this.form.controls), ...this.lines.controls.flatMap((row) => Object.values(row.controls))]) {
      if (control !== this.lines) control.updateValueAndValidity({ emitEvent: false });
    }
    this.form.updateValueAndValidity({ emitEvent: false });
    this.form.markAllAsTouched();
    if (this.form.invalid) {
      this.failure.set({ key: 'purchasing.imports.document.invalid', params: {} });
      return;
    }
    if (!this.support()) {
      this.supportFailure.set('widgets.invoiceForm.support.required');
      return;
    }
    const supplier = this.list('suppliers').find((option) => option.value === this.supplierId.value);
    this.saving.set(true);
    const confirmed = await firstValueFrom(
      this.confirm.confirm({
        title: 'purchasing.imports.document.confirm.title',
        message: 'purchasing.imports.document.confirm.message',
        warning: 'purchasing.imports.document.confirm.warning',
        params: {
          document: `${this.dteSeries.value.trim()}-${this.dteNumber.value.trim()}`,
          supplier: supplier?.label ?? '',
          total: formatMoney(this.total()),
          date: formatDate(this.invoiceDate.value)
        },
        confirmLabel: 'purchasing.imports.document.confirm.confirm',
        icon: 'task_alt'
      })
    );
    if (!confirmed) {
      this.saving.set(false);
      return;
    }
    const value = this.form.getRawValue();
    let saved: SupplierInvoiceResponse;
    try {
      saved = await firstValueFrom(
        this.payments.recordSupplierInvoice(
          { header: { 'Idempotency-Key': this.key.current() } },
          importDocumentBody({
            supplierId: value.supplierId!,
            branchId: value.branchId!,
            importFileId: value.importFileId,
            advanceId: value.advanceId,
            dteSeries: value.dteSeries,
            dteNumber: value.dteNumber,
            invoiceDate: value.invoiceDate,
            notes: value.notes,
            supportFileId: this.support()?.id ?? null,
            costCenterId: this.afterClose() ? this.costCenterId.value : null,
            businessLineId: this.afterClose() ? this.businessLineId.value : null,
            lines: this.draftLines()
          })
        )
      );
    } catch (error) {
      this.refused(toApiError(error));
      this.saving.set(false);
      return;
    }
    this.key.renew();
    this.toast.success('purchasing.imports.document.done', { number: saved.number, entry: saved.entry?.number ?? '' });
    try {
      await this.router.navigate(['/compras/facturas', saved.id], carryOrigin(this.backLink()));
    } finally {
      this.saving.set(false);
    }
  }

  /** A refusal: field errors under their fields and lines; the rate's and the DUCA's own wording; any other above the button. */
  private refused(error: ApiError): void {
    for (const item of error.fieldErrors) {
      const { line, field } = fieldPath(item.field);
      const control = line === null ? this.form.get(field) : this.lines.at(line)?.get(field === '' ? 'unitPrice' : field);
      if (control) {
        control.setErrors(serverError(fieldErrorKey(item.code)));
        control.markAsTouched();
      }
    }
    const params = error.params;
    switch (error.code) {
      case 'PAY_RATE_MISSING':
        this.failure.set({
          key: 'purchasing.imports.document.rateMissing',
          params: { date: typeof params['date'] === 'string' ? formatDate(params['date']) : '' }
        });
        return;
      case 'PUR_IMPORT_RATE_MISSING':
        this.failure.set({ key: 'purchasing.imports.document.ducaMissing', params: {} });
        return;
      case 'PAY_SUPPORT_NOT_ALLOWED':
        this.support.set(null);
        this.failure.set({ key: `widgets.invoiceForm.support.reason.${String(params['reason'])}`, params: {} });
        return;
      default:
        this.failure.set({ key: errorKey(error.code), params });
    }
  }

  private t(key: string): string {
    return this.translate.instant(`purchasing.${key}`) as string;
  }
}
