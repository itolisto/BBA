import { ChangeDetectionStrategy, Component, OnInit, computed, inject, input, signal } from '@angular/core';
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
import { Router } from '@angular/router';
import type { ImportFileResponse } from '@bba/api';
import { DimApi } from '@bba/api/dim';
import { InvApi } from '@bba/api/inv';
import { PurApi } from '@bba/api/pur';
import { SupApi } from '@bba/api/sup';
import { type ApiError, IdempotencyKey, OriginNav, type PageOrigin, SessionStore, errorKey, fieldErrorKey, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  type ComboOption,
  ComboboxComponent,
  DateInputComponent,
  ErrorStateComponent,
  FieldComponent,
  PageHeaderComponent,
  SpinnerComponent,
  ToastService,
  formatMoney,
  todayInGuatemala
} from '@bba/ui';
import { loadProducts, productOptions, supplierOptions } from '@bba/widgets';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { carryOrigin } from '../origin-carry';
import { firstValueFrom, startWith } from 'rxjs';
import {
  FIRST_IMPORT_DATE,
  MAX_IMPORT_LINES,
  SHIPMENT_LENGTH,
  draftLinesOf,
  draftLinesProblem,
  draftTotalUsd,
  duplicateProducts,
  importActionsOf,
  importFileBody,
  importFilePatch,
  lineQuantityOf,
  usdCentsOf
} from '../import-rules';
import { fieldPath } from '../order-rules';
import { loadBranchChoices, loadForeignSuppliers } from './import-choices';

type Choices =
  | { state: 'loading' }
  | { state: 'error'; error: ApiError }
  | { state: 'ready'; suppliers: ComboOption[]; branches: ComboOption[]; products: ComboOption[] };

const serverError = (key: string): ValidationErrors => ({ server: { key, params: {} } });

/** A quantity above zero, with at most three decimals (UC-PUR-022 E1). */
function quantityValid(control: AbstractControl<string>): ValidationErrors | null {
  const text = control.value ?? '';
  return text.trim() === '' || lineQuantityOf(text) !== null ? null : serverError('purchasing.imports.form.quantityInvalid');
}

/** An amount in US dollars above zero, with at most two decimals. */
function amountValid(control: AbstractControl<string>): ValidationErrors | null {
  const text = control.value ?? '';
  return text.trim() === '' || usdCentsOf(text) !== null ? null : serverError('purchasing.imports.form.amountInvalid');
}

function newLine() {
  return new FormGroup({
    productId: new FormControl<string | null>(null, Validators.required),
    quantity: new FormControl('', { nonNullable: true, validators: [Validators.required, quantityValid] }),
    amountUsd: new FormControl('', { nonNullable: true, validators: [Validators.required, amountValid] })
  });
}

type Line = ReturnType<typeof newLine>;

/**
 * "Nuevo expediente" (UC-PUR-022, `/compras/importaciones/nuevo`) and "Editar" an open file (UC-PUR-023,
 * `/compras/importaciones/:id/editar`, the same page filled in). A new file: the supplier from abroad (the active ones), the branch
 * that receives the goods, the file's date, the expected arrival, the shipment reference and from 1 to 500 lines (a product once,
 * the quantity and the amount in US dollars), with the total in dollars. An edit changes only the expected arrival, the shipment
 * reference and, while the file holds no DUCA, document or advance, the lines; it sends a merge patch of what changed with the version
 * it loaded as `If-Match`, and a `412` reloads the file and keeps the person's values to save again. One `Idempotency-Key` per new
 * file, renewed after a refusal of the request itself.
 */
@Component({
  selector: 'bba-import-form-page',
  imports: [
    ReactiveFormsModule,
    PageHeaderComponent,
    ButtonComponent,
    FieldComponent,
    DateInputComponent,
    ComboboxComponent,
    BannerComponent,
    SpinnerComponent,
    ErrorStateComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-page-header [back]="backLink()" [title]="title()" [subtitle]="'purchasing.imports.form.subtitle' | translate" />

    @switch (choices().state) {
      @case ('loading') {
        <bba-spinner [label]="'purchasing.imports.form.loading' | translate" />
      }
      @case ('error') {
        <bba-error-state [error]="$any(choices()).error" (retry)="start()" />
      }
      @default {
        @if (conflict()) {
          <bba-banner tone="warning" data-testid="conflict">{{ 'purchasing.imports.form.conflict' | translate }}</bba-banner>
        }
        @if (existing(); as file) {
          @if (file.status !== 'ABIERTO') {
            <bba-banner tone="warning" data-testid="not-open">{{ 'purchasing.imports.form.notOpen' | translate }}</bba-banner>
          }
        }
        <form class="form-stack" [formGroup]="form" (ngSubmit)="save()" novalidate>
          <section class="header" [attr.aria-label]="'purchasing.imports.form.header' | translate">
            <div class="form-row">
              @if (editing()) {
                <p class="fixed" data-testid="import-fixed">
                  <span class="text-caption text-secondary">{{ 'purchasing.imports.supplier' | translate }}</span>
                  <span>{{ existing()?.supplierCode }} {{ existing()?.supplierName }}</span>
                  <span class="text-caption text-secondary">{{ 'purchasing.imports.branch' | translate }}</span>
                  <span>{{ existing()?.branchCode }}</span>
                </p>
              } @else {
                <bba-combobox
                  class="supplier"
                  data-testid="import-supplier"
                  [label]="'purchasing.imports.supplier' | translate"
                  [control]="supplierId"
                  [options]="list('suppliers')"
                  [hint]="'purchasing.imports.form.supplierHint' | translate"
                />
                <bba-combobox
                  class="branch"
                  data-testid="import-branch"
                  [label]="'purchasing.imports.branch' | translate"
                  [control]="branchId"
                  [options]="list('branches')"
                />
                <bba-date-input
                  class="date"
                  data-testid="import-file-date"
                  [label]="'purchasing.imports.fileDate' | translate"
                  [control]="fileDate"
                  [min]="firstDate"
                  [max]="today"
                  name="fileDate"
                />
              }
            </div>
            <div class="form-row">
              <bba-date-input
                class="date"
                data-testid="import-eta"
                [label]="'purchasing.imports.eta' | translate"
                [control]="eta"
                [min]="firstDate"
                [hint]="'purchasing.imports.form.optional' | translate"
                name="eta"
              />
              <bba-field
                class="shipment"
                data-testid="import-shipment"
                [label]="'purchasing.imports.shipmentRef' | translate"
                [control]="shipmentRef"
                [maxLength]="shipmentLength"
                [hint]="'purchasing.imports.form.shipmentHint' | translate"
                name="shipmentRef"
              />
            </div>
          </section>

          @if (linesEditable()) {
            <div class="table-wrap">
              <table class="data-table lines" data-testid="import-form-lines">
                <caption class="sr-only">
                  {{
                    'purchasing.imports.lines' | translate
                  }}
                </caption>
                <thead>
                  <tr>
                    <th scope="col" class="num col-no">{{ 'purchasing.imports.line.no' | translate }}</th>
                    <th scope="col" class="col-item">{{ 'purchasing.imports.line.product' | translate }}</th>
                    <th scope="col" class="num col-quantity">{{ 'purchasing.imports.line.quantity' | translate }}</th>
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
                        <bba-combobox
                          data-testid="line-product"
                          [label]="'purchasing.imports.line.product' | translate"
                          [control]="row.controls.productId"
                          [options]="list('products')"
                        />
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
                          data-testid="line-amount"
                          [label]="'purchasing.imports.line.amountUsd' | translate"
                          [control]="row.controls.amountUsd"
                          [hint]="'purchasing.imports.form.amountHint' | translate"
                          inputMode="decimal"
                        />
                      </td>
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
                    <th scope="row" colspan="3">{{ 'purchasing.imports.totalUsd' | translate }}</th>
                    <td class="num cell-nowrap" data-testid="import-form-total">US$ {{ money(total()) }}</td>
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
            </div>
          } @else {
            <bba-banner tone="info" data-testid="lines-locked">{{ 'purchasing.imports.form.linesLocked' | translate }}</bba-banner>
          }

          @if (failure(); as failed) {
            <div class="form-error" role="alert" data-testid="form-error">{{ failed.key | translate: failed.params }}</div>
          }

          <div class="submit">
            <bba-button variant="text" [label]="'purchasing.imports.form.cancel' | translate" [disabled]="saving()" (clicked)="back()" />
            <bba-button
              variant="filled"
              type="submit"
              icon="check"
              data-testid="import-save"
              [label]="(editing() ? 'purchasing.imports.form.saveChanges' : 'purchasing.imports.form.save') | translate"
              [loading]="saving()"
              [disabled]="saving() || (existing() !== null && existing()!.status !== 'ABIERTO')"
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
    .header .branch,
    .header .shipment {
      flex: 1 1 14rem;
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
    .fixed {
      display: flex;
      flex-wrap: wrap;
      align-items: baseline;
      gap: var(--space-2) var(--space-3);
      margin: 0;
    }
    .lines td {
      vertical-align: top;
    }
    .lines {
      table-layout: fixed;
      min-width: 44rem;
    }
    .lines .col-no {
      width: 3rem;
    }
    .lines .col-item {
      width: 45%;
    }
    .lines .col-quantity {
      width: 20%;
    }
    .lines .col-amount {
      width: 25%;
    }
    .lines .col-actions {
      width: 4rem;
    }
    .line-no {
      padding-top: var(--space-4);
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
      gap: var(--space-3);
    }
    .submit {
      display: flex;
      justify-content: flex-end;
      flex-wrap: wrap;
      gap: var(--space-2);
    }
  `
})
export class ImportFormPage implements OnInit {
  /** The file's id when editing (`/compras/importaciones/:id/editar`). */
  readonly id = input<string | undefined>();

  private readonly api = inject(PurApi);
  private readonly suppliersApi = inject(SupApi);
  private readonly inventory = inject(InvApi);
  private readonly dimensions = inject(DimApi);
  private readonly session = inject(SessionStore);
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
    const id = this.existing()?.id;
    return this.backTo.fromOrigin || !id
      ? this.backTo
      : { url: '/compras/importaciones/' + id, label: this.translate.instant('purchasing.origin.importFile') as string };
  });

  protected readonly today = todayInGuatemala();
  protected readonly firstDate = FIRST_IMPORT_DATE;
  protected readonly maxLines = MAX_IMPORT_LINES;
  protected readonly shipmentLength = SHIPMENT_LENGTH;
  protected readonly choices = signal<Choices>({ state: 'loading' });
  /** The file being edited, as last read; its version is the `If-Match` of the save. */
  protected readonly existing = signal<ImportFileResponse | null>(null);
  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);
  protected readonly conflict = signal(false);
  protected readonly editing = computed(() => this.id() !== undefined);
  private readonly key = new IdempotencyKey();

  protected readonly supplierId = new FormControl<string | null>(null, Validators.required);
  protected readonly branchId = new FormControl<string | null>(null, Validators.required);
  protected readonly fileDate = new FormControl(this.today, { nonNullable: true, validators: Validators.required });
  protected readonly eta = new FormControl('', { nonNullable: true });
  protected readonly shipmentRef = new FormControl('', { nonNullable: true, validators: Validators.maxLength(SHIPMENT_LENGTH) });
  protected readonly lines = new FormArray<Line>([]);
  protected readonly form = new FormGroup({
    supplierId: this.supplierId,
    branchId: this.branchId,
    fileDate: this.fileDate,
    eta: this.eta,
    shipmentRef: this.shipmentRef,
    lines: this.lines
  });
  private readonly lineChanges = toSignal(this.lines.valueChanges.pipe(startWith(null)));

  /** The lines are changed only on a new file and on an open one that holds nothing (UC-PUR-023). */
  protected readonly linesEditable = computed(() => {
    const file = this.existing();
    return file === null || importActionsOf(file, () => true).editLines;
  });
  protected readonly total = computed(() => {
    this.lineChanges();
    return draftTotalUsd(this.draftLines());
  });
  protected readonly title = computed(() => {
    const file = this.existing();
    return file ? file.number : this.t('imports.form.title');
  });

  ngOnInit(): void {
    void this.start();
  }

  /** Loads the choices; an edit then fills the form with the file. */
  protected async start(): Promise<void> {
    this.choices.set({ state: 'loading' });
    try {
      const editing = this.id();
      const [suppliers, branches, products, file] = await Promise.all([
        editing || !this.session.can('supplier.read') ? Promise.resolve([]) : loadForeignSuppliers(this.suppliersApi, true),
        editing ? Promise.resolve([]) : loadBranchChoices(this.session, this.inventory, this.dimensions),
        this.session.can('product.read') ? loadProducts(this.inventory) : Promise.resolve([]),
        editing ? firstValueFrom(this.api.getImportFile({ path: { id: editing } })) : Promise.resolve(null)
      ]);
      let productChoices = productOptions(products);
      for (const line of file?.lines ?? []) {
        // A product no longer offered (inactive or not for purchase since) stays shown on its line; the API names the refusal on save.
        if (!productChoices.some((option) => option.value === line.productId)) {
          productChoices = [...productChoices, { value: line.productId, code: line.productCode, label: line.productName }];
        }
      }
      this.choices.set({ state: 'ready', suppliers: supplierOptions(suppliers), branches, products: productChoices });
      if (file) this.fill(file);
      else if (this.lines.length === 0) this.addLine();
    } catch (error) {
      this.choices.set({ state: 'error', error: toApiError(error) });
    }
  }

  private fill(file: ImportFileResponse): void {
    this.existing.set(file);
    this.eta.setValue(file.eta ?? '');
    this.shipmentRef.setValue(file.shipmentRef ?? '');
    this.lines.clear();
    for (const line of draftLinesOf(file)) {
      const row = this.addLine();
      row.patchValue(line);
    }
    // The fixed header controls of an edit are not part of what is sent or checked.
    for (const control of [this.supplierId, this.branchId, this.fileDate]) control.disable({ emitEvent: false });
  }

  protected list(name: 'suppliers' | 'branches' | 'products'): ComboOption[] {
    const choices = this.choices();
    return choices.state === 'ready' ? choices[name] : [];
  }

  protected addLine(): Line {
    const row = newLine();
    if (this.lines.length < MAX_IMPORT_LINES) this.lines.push(row);
    return row;
  }

  protected removeLine(index: number): void {
    if (this.lines.length > 1) this.lines.removeAt(index);
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  /** Cancelar: back to where the form was opened from (UX-2), as the header's link does. */
  protected back(): void {
    void this.router.navigateByUrl(this.backLink().url);
  }

  private draftLines() {
    return this.lines.controls.map((row) => row.getRawValue());
  }

  /** "Guardar": the new file, or the patch of what changed. */
  protected async save(): Promise<void> {
    if (this.saving()) return;
    this.failure.set(null);
    this.conflict.set(false);
    for (const control of [...Object.values(this.form.controls), ...this.lines.controls.flatMap((row) => Object.values(row.controls))]) {
      if (control !== this.lines) control.updateValueAndValidity({ emitEvent: false });
    }
    this.form.updateValueAndValidity({ emitEvent: false });
    this.form.markAllAsTouched();
    const draft = this.draftLines();
    if (this.linesEditable()) {
      const problem = draftLinesProblem(draft);
      if (problem === 'DUPLICATE_PRODUCT') {
        const twice = duplicateProducts(draft);
        for (const row of this.lines.controls) {
          const product = row.controls.productId.value;
          if (product && twice.has(product)) {
            row.controls.productId.setErrors(serverError('purchasing.imports.form.productTwice'));
            row.controls.productId.markAsTouched();
          }
        }
      }
    }
    if (this.form.invalid) {
      this.failure.set({ key: 'purchasing.imports.form.invalid', params: {} });
      return;
    }
    const file = this.existing();
    const values = this.form.getRawValue();
    this.saving.set(true);
    try {
      if (file) {
        const patch = importFilePatch(file, {
          eta: values.eta,
          shipmentRef: values.shipmentRef,
          // Lines the person cannot change are sent as they are stored, so no patch carries them.
          lines: this.linesEditable() ? values.lines : draftLinesOf(file)
        });
        if (patch === null) {
          this.back();
          return;
        }
        const saved = await firstValueFrom(
          this.api.updateImportFile({ path: { id: file.id }, header: { 'If-Match': `"${file.version}"` } }, patch)
        );
        this.toast.success('purchasing.imports.done.updated', { number: saved.number });
        void this.router.navigate(['/compras/importaciones', saved.id], carryOrigin(this.backLink()));
        return;
      }
      const saved = await firstValueFrom(
        this.api.createImportFile(
          { header: { 'Idempotency-Key': this.key.current() } },
          importFileBody({
            supplierId: values.supplierId!,
            branchId: values.branchId!,
            fileDate: values.fileDate,
            eta: values.eta,
            shipmentRef: values.shipmentRef,
            lines: values.lines
          })
        )
      );
      this.key.renew();
      this.toast.success('purchasing.imports.done.created', { number: saved.number });
      void this.router.navigate(['/compras/importaciones', saved.id], carryOrigin(this.backLink()));
    } catch (error) {
      await this.refused(toApiError(error));
    } finally {
      this.saving.set(false);
    }
  }

  /** A refusal: a field error under its field or line, a stale version reloading the file, any other above the button. */
  private async refused(error: ApiError): Promise<void> {
    if (error.status >= 400 && error.status < 500 && error.code !== 'IDEMPOTENCY_IN_PROGRESS' && !this.existing()) this.key.renew();
    for (const item of error.fieldErrors) {
      const { line, field } = fieldPath(item.field);
      const control = line === null ? this.form.get(field) : this.lines.at(line)?.get(field === '' ? 'amountUsd' : field);
      if (control) {
        control.setErrors(serverError(fieldErrorKey(item.code)));
        control.markAsTouched();
      }
    }
    const file = this.existing();
    if (file && ['VERSION_CONFLICT', 'PUR_IMPORT_STATUS_INVALID', 'PUR_IMPORT_NOT_EMPTY'].includes(error.code)) {
      // The file changed meanwhile: its new version and state are read; what the person typed stays to be reviewed and saved again.
      try {
        const fresh = await firstValueFrom(this.api.getImportFile({ path: { id: file.id } }));
        this.existing.set(fresh);
      } catch {
        // The page keeps the version it had; the next save is refused again with the same code.
      }
      if (error.code === 'VERSION_CONFLICT') this.conflict.set(true);
      else this.failure.set({ key: errorKey(error.code), params: error.params });
      return;
    }
    this.failure.set({ key: errorKey(error.code), params: error.params });
  }

  private t(key: string): string {
    return this.translate.instant(`purchasing.${key}`) as string;
  }
}
