import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, inject, signal } from '@angular/core';
import { takeUntilDestroyed, toSignal } from '@angular/core/rxjs-interop';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { ReceiptResponse } from '@bba/api';
import { SalApi } from '@bba/api/sal';
import { type ApiError, IdempotencyKey, errorKey, fieldErrorKey, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  ReasonComponent,
  DateInputComponent,
  FieldComponent,
  type KeyValueItem,
  KeyValueComponent,
  type SelectOption,
  SelectComponent,
  SpinnerComponent,
  formatDate,
  formatMoney
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom, startWith } from 'rxjs';
import { REASON_LENGTH, documentWindow, lineWindowEmpty, reconciliationError, returnCandidates } from '../reconciliation-rules';

export interface LineReturnDialogData {
  readonly bankAccountId: string;
  readonly bankAccountName: string;
  readonly lineId: string;
  readonly lineDate: string;
  /** The line's amount, below zero: the bank's debit of the returned cheque. */
  readonly lineAmount: number;
  readonly reference: string;
  readonly description: string;
  readonly min: string;
  readonly max: string;
}

/** What the dialog answers: the receipt and the return's entry, for the page's notice. */
export interface LineReturnResult {
  readonly number: string;
  readonly entry: string;
}

/** The receipts read to find the line's amount (the list has no amount filter): the latest of the account, a page. */
const RECEIPTS = 200;

/**
 * "Registrar cheque devuelto" (UC-SAL-011 A1), from a pending statement line below zero, for who holds `bank.reconcile`,
 * `receipt.read` and `receipt.return`: the treasurer picks the receipt among the account's posted cheque receipts whose amount is the
 * line's (the latest 200 of the account are read, the list filters by account, form and status, not by amount), the date the window's
 * first day (the later of the line's date, the month's first day and the receipt's date), changeable up to the month end or today,
 * whichever is earlier (BR-TRE-015, the line's window), and the reason. The return is matched with the line in the same request. Sends the receipt's version as
 * `If-Match` and one `Idempotency-Key` per body.
 */
@Component({
  selector: 'bba-line-return-dialog',
  imports: [
    MatDialogTitle,
    MatDialogContent,
    MatDialogActions,
    MatIcon,
    ReactiveFormsModule,
    BannerComponent,
    ButtonComponent,
    ReasonComponent,
    DateInputComponent,
    FieldComponent,
    KeyValueComponent,
    SelectComponent,
    SpinnerComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ 'treasury.lineReturn.title' | translate }}</h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        <div class="form-stack">
          <bba-key-value data-testid="line-return-line" [items]="facts" />
          @if (afterToday) {
            <bba-banner tone="warning" data-testid="line-after-today">{{
              'treasury.lineWindow.afterToday' | translate: { date: lineDateText }
            }}</bba-banner>
          }
          @if (receipts() === null) {
            <bba-spinner [label]="'treasury.lineReturn.loading' | translate" />
          } @else {
            <bba-select
              data-testid="line-return-receipt"
              [label]="'treasury.lineReturn.receipt' | translate"
              [control]="form.controls.receiptId"
              [options]="options()"
              [hint]="receiptsHint()"
            />
          }
          @if (receipt(); as picked) {
            <p class="text-secondary note" data-testid="line-return-sales">
              {{ 'treasury.lineReturn.reopens' | translate: { count: picked.applicationCount, customer: picked.customer.legalName } }}
            </p>
            <div class="grid">
              <bba-date-input
                data-testid="line-return-date"
                [label]="'treasury.lineReturn.date' | translate"
                [control]="form.controls.date"
                [min]="window()?.min ?? data.min"
                [max]="window()?.max ?? data.max"
                name="date"
              />
            </div>
            <bba-field
              data-testid="line-return-reason"
              [label]="'treasury.lineReturn.reason' | translate"
              [control]="form.controls.reason"
              [multiline]="true"
              [rows]="2"
              [maxLength]="reasonLength"
              name="reason"
            />
            <p class="text-secondary text-caption note">{{ 'treasury.lineReturn.note' | translate }}</p>
          }
        </div>
        @if (failure(); as failed) {
          <div class="form-error" role="alert" data-testid="line-return-failure">
            <mat-icon aria-hidden="true">error</mat-icon>
            <span>{{ failed.key | translate: failed.params }}</span>
          </div>
        }
      </mat-dialog-content>
      <mat-dialog-actions align="end">
        <bba-reason data-testid="save-block" [text]="block()" />
        <bba-button variant="text" [label]="'treasury.dialog.cancel' | translate" [disabled]="saving()" (clicked)="cancel()" />
        <bba-button
          type="submit"
          variant="filled"
          icon="undo"
          data-testid="save-line-return"
          [label]="'treasury.lineReturn.save' | translate"
          [loading]="saving()"
          [disabled]="!ready()"
        />
      </mat-dialog-actions>
    </form>
  `,
  styles: `
    form {
      display: contents;
    }
    .grid {
      display: grid;
      grid-template-columns: repeat(auto-fill, minmax(min(12rem, 100%), 1fr));
      gap: var(--space-3) var(--space-4);
    }
    .note {
      margin: 0;
    }
    .form-error {
      margin-top: var(--space-4);
    }
  `
})
export class LineReturnDialog implements OnInit {
  protected readonly data = inject<LineReturnDialogData>(MAT_DIALOG_DATA);
  private readonly dialogRef = inject<MatDialogRef<LineReturnDialog, LineReturnResult>>(MatDialogRef);
  private readonly sal = inject(SalApi);
  private readonly translate = inject(TranslateService);
  private readonly destroy = inject(DestroyRef);
  private readonly key = new IdempotencyKey();
  private sentBody: string | null = null;

  protected readonly reasonLength = REASON_LENGTH;
  /** BR-TRE-015: a line dated after today has an empty window; the dialog says so and records nothing until that day. */
  protected readonly afterToday = lineWindowEmpty(this.data);
  protected readonly lineDateText = formatDate(this.data.lineDate);
  protected readonly facts: KeyValueItem[] = [
    { label: this.t('lineCorrection.bankAccount'), value: this.data.bankAccountName },
    { label: this.t('settlementDialog.lineDate'), value: formatDate(this.data.lineDate) },
    { label: this.t('lineCorrection.lineAmount'), value: `Q ${formatMoney(this.data.lineAmount)}` },
    {
      label: this.t('statement.description'),
      value: [this.data.description, this.data.reference].filter((text) => !!text).join(' · ') || null
    }
  ];

  protected readonly form = new FormGroup({
    receiptId: new FormControl<string | null>(null, Validators.required),
    date: new FormControl(this.data.min, { nonNullable: true, validators: [Validators.required] }),
    reason: new FormControl('', { nonNullable: true, validators: [Validators.required, Validators.maxLength(REASON_LENGTH)] })
  });
  private readonly values = toSignal(this.form.valueChanges.pipe(startWith(null)), { initialValue: null });

  protected readonly receipts = signal<ReceiptResponse[] | null>(null);
  protected readonly receiptsHint = signal<string | null>(null);
  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);

  protected readonly options = computed<SelectOption[]>(() =>
    (this.receipts() ?? []).map((receipt) => ({
      value: receipt.id,
      label: [
        receipt.number,
        receipt.customer.legalName,
        receipt.reference ? `${this.t('lineReturn.cheque')} ${receipt.reference}` : null,
        formatDate(receipt.receiptDate)
      ]
        .filter((part) => !!part)
        .join(' · ')
    }))
  );
  protected readonly receipt = computed(() => {
    this.values();
    const id = this.form.controls.receiptId.value;
    return (this.receipts() ?? []).find((receipt) => receipt.id === id) ?? null;
  });
  /** UC-SAL-011 E8: from the later of the window start and the receipt's date, to the window's end (the month end or today). */
  protected readonly window = computed(() => {
    const receipt = this.receipt();
    return receipt ? documentWindow({ min: this.data.min, max: this.data.max }, receipt.receiptDate) : null;
  });
  /** Why "save" waits (states.md, "Disabled with a reason"): the first thing missing. */
  protected readonly block = computed<string | null>(() => {
    this.values();
    if (!this.receipt()) return 'treasury.dialog.block.pick';
    if (this.form.controls.reason.value.trim() === '') return 'treasury.dialog.block.reason';
    return null;
  });
  protected readonly ready = computed(() => {
    this.values();
    return !!this.receipt() && this.window() !== null && this.form.controls.reason.value.trim() !== '';
  });

  ngOnInit(): void {
    this.form.controls.receiptId.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((id) => {
      const picked = (this.receipts() ?? []).find((receipt) => receipt.id === id);
      const window = picked ? documentWindow({ min: this.data.min, max: this.data.max }, picked.receiptDate) : null;
      if (window) this.form.controls.date.setValue(window.min);
      this.failure.set(null);
    });
    void this.loadReceipts();
  }

  protected cancel(): void {
    if (!this.saving()) this.dialogRef.close();
  }

  /** UC-SAL-007: the account's posted cheque receipts, the latest first; those of the line's amount are offered. */
  private async loadReceipts(): Promise<void> {
    this.receipts.set(null);
    try {
      const page = await firstValueFrom(
        this.sal.listReceipts({
          query: {
            bankAccountId: this.data.bankAccountId,
            form: ['CHEQUE'],
            status: ['CONTABILIZADO'],
            to: this.data.max,
            sort: '-receiptDate',
            size: RECEIPTS
          }
        })
      );
      const found = returnCandidates(page.items, this.data.lineAmount);
      this.receipts.set(found);
      if (found.length === 1) this.form.controls.receiptId.setValue(found[0].id);
      if (found.length === 0) {
        this.receiptsHint.set(
          this.translate.instant(page.page.hasNext ? 'treasury.lineReturn.noneInLatest' : 'treasury.lineReturn.none', {
            amount: formatMoney(-this.data.lineAmount),
            count: RECEIPTS
          }) as string
        );
      } else if (page.page.hasNext) {
        this.receiptsHint.set(this.translate.instant('treasury.lineReturn.latestOnly', { count: RECEIPTS }) as string);
      } else {
        this.receiptsHint.set(null);
      }
    } catch (error) {
      this.receipts.set([]);
      this.failure.set({ key: errorKey(toApiError(error).code), params: {} });
    }
  }

  protected async save(): Promise<void> {
    if (this.saving() || !this.ready()) return;
    const receipt = this.receipt();
    if (!receipt) return;
    this.form.markAllAsTouched();
    if (this.form.invalid) return;
    const value = this.form.getRawValue();
    const body = { reason: value.reason.trim(), statementLineId: this.data.lineId, date: value.date };
    const text = JSON.stringify({ ...body, receipt: receipt.id });
    if (this.sentBody !== null && this.sentBody !== text) this.key.renew();
    this.sentBody = text;
    this.saving.set(true);
    this.failure.set(null);
    this.dialogRef.disableClose = true;
    try {
      const saved = await firstValueFrom(
        this.sal.returnReceipt(
          { path: { id: receipt.id }, header: { 'If-Match': `"${receipt.version}"`, 'Idempotency-Key': this.key.current() } },
          body
        )
      );
      this.dialogRef.close({ number: saved.number, entry: saved.return?.entry.number ?? '—' });
    } catch (error) {
      await this.refused(toApiError(error));
      this.saving.set(false);
      this.dialogRef.disableClose = false;
    }
  }

  private async refused(failure: ApiError): Promise<void> {
    const params = { ...failure.params } as Record<string, unknown>;
    switch (failure.code) {
      case 'SAL_RECEIPT_STATUS_INVALID':
      case 'VERSION_CONFLICT':
        // E5, E6: the receipt was voided or returned elsewhere since the list was read: read it again and say so.
        await this.loadReceipts();
        this.failure.set({ key: 'treasury.lineReturn.changed', params: {} });
        return;
      case 'TRE_LINE_AMOUNT_MISMATCH':
        this.failure.set({ key: 'treasury.lineReturn.amountMismatch', params: { amount: formatMoney(Number(params['amount'] ?? 0)) } });
        return;
      case 'JRN_PERIOD_CLOSED':
        this.failure.set({
          key: 'treasury.lineReturn.periodClosed',
          params: { month: String(params['month'] ?? '').padStart(2, '0'), year: params['year'] ?? '' }
        });
        return;
      default:
        if (failure.fieldErrors.length > 0) {
          for (const field of failure.fieldErrors) {
            const control = this.form.get(field.field);
            const date = field.field === 'date' && field.code === 'OUT_OF_RANGE';
            control?.setErrors({
              server: {
                key: date ? 'treasury.lineCorrection.dateOutOfRange' : fieldErrorKey(field.code),
                params: date
                  ? {
                      min: formatDate(String(field.params['min'] ?? this.data.min)),
                      max: formatDate(String(field.params['max'] ?? this.data.max))
                    }
                  : field.params
              }
            });
            control?.markAsTouched();
          }
          this.failure.set({ key: 'treasury.lineCorrection.invalid', params: {} });
          return;
        }
        this.failure.set(reconciliationError(failure));
    }
  }

  private t(key: string): string {
    return this.translate.instant(`treasury.${key}`) as string;
  }
}
