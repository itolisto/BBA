import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { FormArray, FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { PurchaseOrderResponse } from '@bba/api';
import { PurApi } from '@bba/api/pur';
import { errorKey, fieldErrorKey, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  FieldComponent,
  formatMoney,
  formatQuantity,
  MoneyInputComponent,
  quantityText,
  ReasonComponent,
  SelectComponent,
  type SelectOption,
  TableComponent
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { BudgetHintComponent, type HintInput, budgetHints, cellOf, revisedLineHint, vatRateOn } from '@bba/widgets';
import { firstValueFrom, map, merge } from 'rxjs';
import {
  QUOTE_LENGTH,
  REASON_LENGTH,
  type RevisionRow,
  approvalLevel,
  changedRows,
  draftLineAmount,
  packQuantity,
  quoteNeeded,
  rejectedInvoices,
  revisedTotal,
  revisionBody
} from '../order-rules';

export interface RevisionDialogData {
  readonly order: PurchaseOrderResponse;
}

type LineForm = FormGroup<{ quantity: FormControl<string>; unitPrice: FormControl<number | null> }>;

/**
 * "Proponer revisión" (UC-PUR-011, BR-PUR-010): the order's lines with their quantity (in the line's presentation) and price per
 * presentation to change, the rejected invoice that prompts it, the reason and the quote's reference (the order's own by default;
 * required above Q5,000.00, BR-PUR-003). The revised total and its level are shown as typed. Only the changed lines are sent, with
 * the order's version on screen as `If-Match`; a line is never removed and its item never changes. New lines are proposed through
 * the API only (this form changes the existing ones). A refusal is said under the form; a change of the order elsewhere (`412`,
 * `PUR_REVISION_PENDING`, `PUR_ORDER_STATUS_INVALID`) closes the dialog so the page reads the order again.
 */
@Component({
  selector: 'bba-revision-dialog',
  imports: [
    MatDialogTitle,
    MatDialogContent,
    MatDialogActions,
    MatIcon,
    ReactiveFormsModule,
    BannerComponent,
    ButtonComponent,
    FieldComponent,
    MoneyInputComponent,
    SelectComponent,
    TableComponent,
    BudgetHintComponent,
    TranslatePipe,
    ReasonComponent
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ 'purchasing.revision.dialog.title' | translate: { number: order.number } }}</h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        <div class="form-stack">
          <p class="note">{{ 'purchasing.revision.dialog.intro' | translate }}</p>
          <bba-select
            data-testid="revision-invoice"
            [label]="'purchasing.revision.dialog.invoice' | translate"
            [control]="form.controls.invoiceId"
            [options]="invoiceOptions"
          />
          <bba-table data-testid="revision-form-lines" [label]="'purchasing.page.lines' | translate">
            <thead>
              <tr>
                <th scope="col" class="num">{{ 'purchasing.line.no' | translate }}</th>
                <th scope="col" class="item">{{ 'purchasing.line.item' | translate }}</th>
                <th scope="col">{{ 'purchasing.line.quantity' | translate }}</th>
                <th scope="col">{{ 'purchasing.form.price' | translate }}</th>
              </tr>
            </thead>
            <tbody>
              @for (row of lines.controls; track $index; let index = $index) {
                <tr [attr.data-line]="order.lines![index].lineNo">
                  <td class="num">{{ order.lines![index].lineNo }}</td>
                  <th scope="row" class="item">
                    @if (order.lines![index].product; as product) {
                      <span class="mono">{{ product.code }}</span> {{ product.name }}
                    } @else {
                      {{ order.lines![index].description }}
                    }
                    <span class="caption text-secondary">{{ before(index) }}</span>
                    <bba-budget-hint [hint]="hints().get(index)" />
                  </th>
                  <td>
                    <bba-field
                      data-testid="revision-line-quantity"
                      inputMode="decimal"
                      [label]="'purchasing.line.quantity' | translate"
                      [control]="row.controls.quantity"
                      [hint]="presentationHint(index)"
                    />
                  </td>
                  <td>
                    <bba-money-input
                      data-testid="revision-line-price"
                      [label]="'purchasing.form.price' | translate"
                      [control]="row.controls.unitPrice"
                    />
                  </td>
                </tr>
              }
            </tbody>
          </bba-table>
          <p class="total" data-testid="revision-total">
            {{ 'purchasing.revision.dialog.total' | translate: { total: money(total()), level: level(), changed: changedCount() } }}
          </p>
          <bba-field
            data-testid="revision-quote"
            [label]="'purchasing.order.quoteReference' | translate"
            [control]="form.controls.quoteReference"
            [maxLength]="quoteLength"
          />
          @if (quoteMissing()) {
            <bba-banner tone="warning" data-testid="revision-quote-needed">{{ 'purchasing.form.quoteWarning' | translate }}</bba-banner>
          }
          <bba-field
            data-testid="revision-reason"
            [label]="'purchasing.revision.dialog.reason' | translate"
            [control]="form.controls.reason"
            [multiline]="true"
            [rows]="2"
            [maxLength]="reasonLength"
          />
        </div>
        @if (failure(); as failed) {
          <div class="form-error" role="alert" data-testid="revision-failure">
            <mat-icon aria-hidden="true">error</mat-icon>
            <span>{{ failed.key | translate: failed.params }}</span>
          </div>
        }
      </mat-dialog-content>
      <mat-dialog-actions align="end">
        <bba-reason data-testid="revision-reason-line" [text]="blockReason()" />
        <bba-button variant="text" [label]="'purchasing.revision.dialog.cancel' | translate" [disabled]="saving()" (clicked)="cancel()" />
        <bba-button
          type="submit"
          variant="filled"
          icon="send"
          data-testid="confirm-revision"
          [label]="'purchasing.revision.dialog.confirm' | translate"
          [loading]="saving()"
          [disabled]="changedCount() === 0 || !reasonText()"
        />
      </mat-dialog-actions>
    </form>
  `,
  styles: `
    form {
      display: contents;
    }
    .note,
    .total {
      margin: 0;
    }
    .total {
      font-weight: var(--font-weight-semibold);
      font-variant-numeric: tabular-nums;
    }
    .item {
      min-width: 12rem;
      font-weight: var(--font-weight-regular);
    }
    .caption {
      display: block;
      font-size: var(--font-size-caption);
    }
    .form-error {
      margin-top: var(--space-4);
    }
  `
})
export class RevisionDialog {
  private readonly data = inject<RevisionDialogData>(MAT_DIALOG_DATA);
  private readonly dialogRef = inject<MatDialogRef<RevisionDialog, PurchaseOrderResponse | 'reload'>>(MatDialogRef);
  private readonly api = inject(PurApi);
  private readonly translate = inject(TranslateService);

  protected readonly order = this.data.order;
  protected readonly reasonLength = REASON_LENGTH;
  protected readonly quoteLength = QUOTE_LENGTH;
  protected readonly invoiceOptions: SelectOption[] = rejectedInvoices(this.order).map((invoice) => ({
    value: invoice.id,
    label: invoice.number
  }));
  protected readonly lines = new FormArray<LineForm>(
    (this.order.lines ?? []).map(
      (line) =>
        new FormGroup({
          quantity: new FormControl(quantityText(line.quantity), { nonNullable: true, validators: [Validators.required] }),
          unitPrice: new FormControl<number | null>(line.unitPrice, { validators: [Validators.required] })
        })
    )
  );
  protected readonly form = new FormGroup({
    invoiceId: new FormControl<string | null>(this.invoiceOptions[0]?.value ?? null, { validators: [Validators.required] }),
    quoteReference: new FormControl(this.order.quoteReference ?? '', { nonNullable: true }),
    reason: new FormControl('', { nonNullable: true, validators: [Validators.required, Validators.maxLength(REASON_LENGTH)] }),
    lines: this.lines
  });
  private readonly rows = toSignal(
    merge(this.lines.valueChanges, this.form.controls.quoteReference.valueChanges).pipe(map(() => this.read())),
    {
      initialValue: this.read()
    }
  );
  protected readonly reasonText = toSignal(this.form.controls.reason.valueChanges.pipe(map((value) => value.trim())), {
    initialValue: ''
  });
  protected readonly total = computed(() => revisedTotal(this.rows()));
  protected readonly level = computed(() => approvalLevel(this.total()));
  protected readonly changedCount = computed(() => changedRows(this.rows()).length);
  /** Why "Proponer modificación" is not available yet. */
  protected readonly blockReason = computed(() =>
    this.changedCount() === 0
      ? 'purchasing.revision.dialog.blockedChange'
      : !this.reasonText()
        ? 'purchasing.revision.dialog.blockedReason'
        : null
  );
  protected readonly quoteMissing = computed(() => {
    this.rows();
    return quoteNeeded(this.total(), this.form.controls.quoteReference.value);
  });
  /**
   * BR-REP-034 (UC-PUR-011 A2): on each line whose amount rises, the hint of the line's own cell for its whole revised base, in the
   * order date's month, with the order's own reservations left out and what its posted invoices billed there taken off by the server
   * (UC-REP-040 A6). The order's answer names no IVA regime, so the base takes the IVA out (BR-PAY-008).
   */
  private readonly hintInput = computed<HintInput | null>(() => {
    const rate = vatRateOn(this.order.orderDate);
    const rows = this.rows();
    return {
      date: this.order.orderDate,
      document: { type: 'PURCHASE_ORDER', id: this.order.id },
      lines: (this.order.lines ?? []).map((line, index) => {
        const after = draftLineAmount({ quantity: rows[index].quantity, unitPrice: rows[index].unitPrice });
        return revisedLineHint(line.amount, after, cellOf(line.cell), rate);
      })
    };
  });
  protected readonly hints = budgetHints(() => this.hintInput());
  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  /** The order line as it stands: its quantity in its presentation and its price. */
  protected before(index: number): string {
    const line = this.order.lines![index];
    const quantity = packQuantity(line, line.product?.unit ?? '', (key, params) => this.translate.instant(key, params) as string);
    return this.translate.instant('purchasing.revision.dialog.before', { quantity, price: formatMoney(line.unitPrice) }) as string;
  }

  protected presentationHint(index: number): string | null {
    const line = this.order.lines![index];
    if (line.factor === 1) return null;
    return this.translate.instant('purchasing.revision.dialog.inPresentation', {
      presentation: this.translate.instant(`purchasing.presentation.${line.presentation}`),
      factor: line.factor
    }) as string;
  }

  protected cancel(): void {
    if (!this.saving()) this.dialogRef.close();
  }

  protected async save(): Promise<void> {
    if (this.saving()) return;
    this.form.markAllAsTouched();
    const invoiceId = this.form.controls.invoiceId.value;
    if (!invoiceId || this.form.invalid || this.changedCount() === 0) return;
    const body = revisionBody(invoiceId, this.form.controls.reason.value, this.form.controls.quoteReference.value, this.rows());
    this.saving.set(true);
    this.failure.set(null);
    this.dialogRef.disableClose = true;
    try {
      const saved = await firstValueFrom(
        this.api.proposePurchaseOrderRevision({ path: { id: this.order.id }, header: { 'If-Match': `"${this.order.version}"` } }, body)
      );
      this.dialogRef.close(saved);
    } catch (error) {
      const failure = toApiError(error);
      if (['VERSION_CONFLICT', 'PUR_REVISION_PENDING', 'PUR_ORDER_STATUS_INVALID'].includes(failure.code)) {
        this.dialogRef.close('reload');
        return;
      }
      const params = { ...failure.params } as Record<string, unknown>;
      if (failure.code === 'PUR_REVISION_BELOW_BILLED') params['posted'] = formatQuantity(Number(params['posted'] ?? 0));
      const reason = failure.fieldErrors.find((field) => field.field === 'reason');
      if (reason) this.form.controls.reason.setErrors({ server: { key: fieldErrorKey(reason.code), params: reason.params } });
      this.failure.set({ key: errorKey(failure.code), params });
      this.saving.set(false);
      this.dialogRef.disableClose = false;
    }
  }

  private read(): RevisionRow[] {
    return (this.order.lines ?? []).map((line, index) => {
      const row = this.lines.at(index).getRawValue();
      return {
        lineNo: line.lineNo,
        quantity: row.quantity,
        unitPrice: row.unitPrice,
        quantityBefore: line.quantity,
        unitPriceBefore: line.unitPrice
      };
    });
  }
}
